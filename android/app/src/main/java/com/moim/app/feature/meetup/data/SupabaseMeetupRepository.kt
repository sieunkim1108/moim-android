package com.moim.app.feature.meetup.data

import android.util.Log
import com.moim.app.core.data.ScheduleRepository
import com.moim.app.core.supabase.fromDbTime
import com.moim.app.core.supabase.toDbTime
import com.moim.app.feature.meetup.domain.MeetupRepository
import com.moim.app.feature.meetup.domain.model.BusyBlock
import com.moim.app.feature.meetup.domain.model.MeetupCandidate
import com.moim.app.feature.meetup.domain.model.MeetupMember
import com.moim.app.feature.meetup.domain.model.MeetupVote
import com.moim.app.feature.meetup.domain.model.VoteOption
import io.github.jan.supabase.postgrest.query.Order
import io.github.jan.supabase.realtime.PostgresAction
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.postgresChangeFlow
import io.github.jan.supabase.realtime.realtime
import io.github.jan.supabase.postgrest.query.filter.FilterOperator
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import java.util.UUID
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.mapLatest
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Clock
import java.time.Duration
import java.time.LocalDateTime
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Supabase 모임 저장소.
 * - 바쁜 시간: room_busy_blocks() 함수. 같은 방 멤버의 시간만 오고, 제목은 공개 범위가 허락할 때만 온다
 *   (비공개·다른 방 그룹공개 일정은 label = null → 화면에 🔒).
 * - 확정: meetups·meetup_candidates에 기록한 뒤 confirm_meetup() 함수가
 *   멤버 전원 캘린더에 모임 일정 + 전날 알림 + 눈송이 확정 메시지를 한 번에(트랜잭션) 넣는다.
 */
@Singleton
class SupabaseMeetupRepository @Inject constructor(
    private val supabase: SupabaseClient,
    private val scheduleRepository: ScheduleRepository,
    private val clock: Clock,
) : MeetupRepository {

    /** 내 일정이 바뀌면(새로 등록 등) 바쁜 시간을 다시 받는다 */
    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observeMembers(roomId: String): Flow<List<MeetupMember>> =
        scheduleRepository.observeSchedules().mapLatest { load(roomId) }

    private suspend fun load(roomId: String): List<MeetupMember> {
        val myId = supabase.auth.currentUserOrNull()?.id
        val now = LocalDateTime.now(clock)
        val members = supabase.postgrest.rpc("room_member_profiles", buildJsonObject { put("p_room", roomId) })
            .decodeList<MemberRow>()
        val blocks = supabase.postgrest.rpc(
            "room_busy_blocks",
            buildJsonObject {
                put("p_room", roomId)
                put("p_from", now.toLocalDate().atStartOfDay().toDbTime())
                put("p_to", now.plusDays(SEARCH_DAYS).toDbTime())
            },
        ).decodeList<BusyRow>().groupBy { it.userId }

        return members.map { m ->
            MeetupMember(
                id = m.id,
                name = m.name,
                isMe = m.id == myId,
                busy = blocks[m.id].orEmpty().mapNotNull { it.toBlock() },
            )
        }
    }

    override suspend fun confirm(roomId: String, title: String, candidate: MeetupCandidate, reason: String): Result<Unit> = runCatching {
        val me = supabase.auth.currentUserOrNull()?.id ?: error("로그인이 필요해요")
        val minutes = Duration.between(candidate.start, candidate.end).toMinutes().toInt().coerceIn(30, 240)
        val meetup = supabase.from("meetups").insert(
            MeetupInsert(
                roomId = roomId,
                title = title,
                periodStart = candidate.date.toString(),
                periodEnd = candidate.date.toString(),
                durationMin = minutes,
                createdBy = me,
            ),
        ) { select() }.decodeSingle<IdRow>()
        val saved = supabase.from("meetup_candidates").insert(
            CandidateInsert(
                meetupId = meetup.id,
                startAt = candidate.date.atTime(candidate.start).toDbTime(),
                endAt = candidate.date.atTime(candidate.end).toDbTime(),
                // 점수는 알고리즘(MeetupScheduler)이 정한 순서를 그대로: 가능 인원 비율
                score = candidate.availableCount.toDouble() / candidate.totalMembers.coerceAtLeast(1),
                availableCount = candidate.availableCount,
                reason = reason.ifBlank { null },
            ),
        ) { select() }.decodeSingle<IdRow>()
        supabase.postgrest.rpc(
            "confirm_meetup",
            buildJsonObject {
                put("p_meetup", meetup.id)
                put("p_candidate", saved.id)
            },
        )
        Unit
    }

    // ---------- 투표 ----------

    /**
     * 이 방의 투표들. 처음에 한 번 읽고,
     * 누가 투표/취소하거나(meetup_votes) 투표가 생기거나 확정되면(meetups) 다시 읽는다.
     */
    override fun observeVotes(roomId: String): Flow<List<MeetupVote>> = channelFlow {
        send(loadVotes(roomId))
        val channel = supabase.channel("votes-$roomId-${UUID.randomUUID()}")
        val voteChanges = channel.postgresChangeFlow<PostgresAction>(schema = "public") { table = "meetup_votes" }
        val meetupChanges = channel.postgresChangeFlow<PostgresAction>(schema = "public") {
            table = "meetups"
            filter("room_id", FilterOperator.EQ, roomId)
        }
        launch { merge(voteChanges, meetupChanges).collect { send(loadVotes(roomId)) } }
        channel.subscribe()
        try {
            awaitCancellation()
        } finally {
            withContext(NonCancellable) { supabase.realtime.removeChannel(channel) }
        }
    }

    private suspend fun loadVotes(roomId: String): List<MeetupVote> = runCatching {
        val me = supabase.auth.currentUserOrNull()?.id
        val meetups = supabase.from("meetups")
            .select { filter { eq("room_id", roomId) }; order("created_at", Order.ASCENDING) }
            .decodeList<MeetupRow>()
        if (meetups.isEmpty()) return@runCatching emptyList()

        val candidates = supabase.from("meetup_candidates")
            .select { filter { isIn("meetup_id", meetups.map { it.id }) }; order("start_at", Order.ASCENDING) }
            .decodeList<CandidateRow>()
        val votes = if (candidates.isEmpty()) emptyList() else supabase.from("meetup_votes")
            .select { filter { isIn("candidate_id", candidates.map { it.id }) } }
            .decodeList<VoteRow>()
        val votersByCandidate = votes.groupBy({ it.candidateId }, { it.userId })

        meetups.map { m ->
            MeetupVote(
                id = m.id,
                roomId = m.roomId,
                title = m.title,
                createdByMe = m.createdBy == me,
                confirmedOptionId = m.confirmedCandidateId,
                isCancelled = m.status == "cancelled",
                options = candidates.filter { it.meetupId == m.id }.map { c ->
                    val voters = votersByCandidate[c.id].orEmpty().toSet()
                    VoteOption(
                        id = c.id,
                        start = c.startAt.fromDbTime(),
                        end = c.endAt.fromDbTime(),
                        reason = c.reason,
                        voterIds = voters,
                        votedByMe = me in voters,
                    )
                },
            )
        }
    }.getOrDefault(emptyList())

    /** 모임·후보·투표 카드를 create_meetup_vote 함수 하나로 (중간에 실패하면 전부 취소) */
    override suspend fun createVote(
        roomId: String,
        title: String,
        candidates: List<MeetupCandidate>,
        reasons: List<String>,
    ): Result<String> = runCatching {
        val payload = buildJsonArray {
            candidates.forEachIndexed { i, c ->
                add(
                    buildJsonObject {
                        put("start_at", c.date.atTime(c.start).toDbTime())
                        put("end_at", c.date.atTime(c.end).toDbTime())
                        put("score", c.availableCount.toDouble() / c.totalMembers.coerceAtLeast(1))
                        put("available_count", c.availableCount)
                        put("reason", reasons.getOrNull(i).orEmpty())
                    },
                )
            }
        }
        supabase.postgrest.rpc(
            "create_meetup_vote",
            buildJsonObject {
                put("p_room", roomId)
                put("p_title", title)
                put("p_candidates", payload)
            },
        ).decodeAs<String>()
    }.onFailure { Log.e(TAG, "투표 만들기 실패", it) } // Logcat에서 "MoimMeetup"으로 검색

    override suspend fun setVote(optionId: String, vote: Boolean): Result<Unit> = runCatching {
        val me = supabase.auth.currentUserOrNull()?.id ?: error("로그인이 필요해요")
        if (vote) {
            supabase.from("meetup_votes").insert(VoteRow(candidateId = optionId, userId = me))
        } else {
            supabase.from("meetup_votes").delete {
                filter {
                    eq("candidate_id", optionId)
                    eq("user_id", me)
                }
            }
        }
        Unit
    }.onFailure { Log.e(TAG, "투표하기 실패", it) }

    /** 확정은 원래 있던 confirm_meetup 함수: 멤버 전원 캘린더 + 전날 알림 + 확정 메시지 */
    override suspend fun confirmVote(meetupId: String, optionId: String): Result<Unit> = runCatching {
        supabase.postgrest.rpc(
            "confirm_meetup",
            buildJsonObject {
                put("p_meetup", meetupId)
                put("p_candidate", optionId)
            },
        )
        Unit
    }.onFailure { Log.e(TAG, "투표 확정 실패", it) }

    /** cancel_meetup_vote 함수: 만든 사람만, 진행 중인 투표만 (서버에서 다시 검사) */
    override suspend fun cancelVote(meetupId: String): Result<Unit> = runCatching {
        supabase.postgrest.rpc("cancel_meetup_vote", buildJsonObject { put("p_meetup", meetupId) })
        Unit
    }.onFailure { Log.e(TAG, "투표 취소 실패", it) }

    private companion object {
        const val TAG = "MoimMeetup"
        const val SEARCH_DAYS = 31L
    }
}

@Serializable
private data class MemberRow(val id: String, val name: String)

@Serializable
private data class BusyRow(
    @SerialName("user_id") val userId: String,
    @SerialName("start_at") val startAt: String,
    @SerialName("end_at") val endAt: String,
    val label: String? = null,
) {
    /** 하루 안에 끝나는 일정만 (밤을 넘기는 일정은 화면 타임라인에서 다루지 않는다) */
    fun toBlock(): BusyBlock? {
        val start = startAt.fromDbTime()
        val end = endAt.fromDbTime()
        if (start.toLocalDate() != end.toLocalDate()) return null
        return BusyBlock(date = start.toLocalDate(), start = start.toLocalTime(), end = end.toLocalTime(), label = label)
    }
}

@Serializable
private data class IdRow(val id: String)

@Serializable
private data class MeetupInsert(
    @SerialName("room_id") val roomId: String,
    val title: String,
    @SerialName("period_start") val periodStart: String,
    @SerialName("period_end") val periodEnd: String,
    @SerialName("duration_min") val durationMin: Int,
    @SerialName("created_by") val createdBy: String,
)

@Serializable
private data class CandidateInsert(
    @SerialName("meetup_id") val meetupId: String,
    @SerialName("start_at") val startAt: String,
    @SerialName("end_at") val endAt: String,
    val score: Double,
    @SerialName("available_count") val availableCount: Int,
    val reason: String?,
)

@Serializable
private data class MeetupRow(
    val id: String,
    @SerialName("room_id") val roomId: String,
    val title: String,
    @SerialName("created_by") val createdBy: String,
    @SerialName("confirmed_candidate_id") val confirmedCandidateId: String? = null,
    val status: String = "voting", // voting / confirmed / cancelled
)

@Serializable
private data class CandidateRow(
    val id: String,
    @SerialName("meetup_id") val meetupId: String,
    @SerialName("start_at") val startAt: String,
    @SerialName("end_at") val endAt: String,
    val reason: String? = null,
)

@Serializable
private data class VoteRow(
    @SerialName("candidate_id") val candidateId: String,
    @SerialName("user_id") val userId: String,
)
