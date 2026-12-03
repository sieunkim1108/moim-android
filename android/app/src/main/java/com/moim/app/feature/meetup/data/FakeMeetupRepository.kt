package com.moim.app.feature.meetup.data

import com.moim.app.core.data.FriendRepository
import com.moim.app.core.data.ScheduleRepository
import com.moim.app.core.model.Schedule
import com.moim.app.core.model.ScheduleSource
import com.moim.app.core.model.ScheduleType
import com.moim.app.core.model.Visibility
import com.moim.app.feature.dm.domain.DmRepository
import com.moim.app.feature.dm.domain.model.RoomMessage
import com.moim.app.feature.meetup.domain.MeetupRepository
import com.moim.app.feature.meetup.domain.model.BusyBlock
import com.moim.app.feature.meetup.domain.model.MeetupCandidate
import com.moim.app.feature.meetup.domain.model.MeetupMember
import com.moim.app.feature.dm.data.FakeDmRepository
import com.moim.app.feature.meetup.domain.model.MeetupVote
import com.moim.app.feature.meetup.domain.model.VoteOption
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import javax.inject.Singleton
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import java.time.Clock
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import javax.inject.Inject

/**
 * 방 참여자 → 각자의 일정 → 바쁜 시간으로 바꾼다.
 * 나: 내 일정 전체 / 친구: 친구 일정 (비공개는 이미 내용이 지워져 옴)
 * Supabase에서는 SupabaseMeetupRepository가 서버 함수(room_busy_blocks)로 바쁜 시간만 받는다.
 */
@Singleton
class FakeMeetupRepository @Inject constructor(
    private val dmRepository: DmRepository,
    private val scheduleRepository: ScheduleRepository,
    private val friendRepository: FriendRepository,
    private val clock: Clock,
) : MeetupRepository {

    /** 목업: 내 캘린더에만 넣고 방에 눈송이 안내를 남긴다 */
    override suspend fun confirm(roomId: String, title: String, candidate: MeetupCandidate, reason: String): Result<Unit> {
        val schedule = Schedule(
            id = UUID.randomUUID().toString(),
            title = title,
            type = ScheduleType.MEETUP,
            startAt = candidate.date.atTime(candidate.start),
            endAt = candidate.date.atTime(candidate.end),
            visibility = Visibility.FRIENDS,
            source = ScheduleSource.MEETUP,
            reminderDaysBefore = listOf(1),
        )
        return scheduleRepository.addSchedules(listOf(schedule)).onSuccess {
            val day = candidate.date.format(DateTimeFormatter.ofPattern("M월 d일 (E)", Locale.KOREAN))
            val time = DateTimeFormatter.ofPattern("a h시", Locale.KOREAN)
            val text = "📅 $day ${candidate.start.format(time)} ~ ${candidate.end.format(time)} 모임으로 정했어! 캘린더에 넣어 뒀어 💙"
            dmRepository.postBotMessages(roomId, listOf(RoomMessage.Bot(UUID.randomUUID().toString(), LocalDateTime.now(clock), text)))
        }
    }

    // ---------- 투표 (목업: 메모리에만 저장, 나 혼자 투표) ----------

    private val votes = MutableStateFlow<List<MeetupVote>>(emptyList())

    override fun observeVotes(roomId: String): Flow<List<MeetupVote>> =
        votes.map { list -> list.filter { it.roomId == roomId } }

    override suspend fun createVote(
        roomId: String,
        title: String,
        candidates: List<MeetupCandidate>,
        reasons: List<String>,
    ): Result<String> {
        if (votes.value.any { it.roomId == roomId && it.isOpen }) {
            return Result.failure(IllegalStateException("이미 진행 중인 투표가 있어요"))
        }
        val vote = MeetupVote(
            id = UUID.randomUUID().toString(),
            roomId = roomId,
            title = title,
            createdByMe = true,
            options = candidates.mapIndexed { i, c ->
                VoteOption(
                    id = UUID.randomUUID().toString(),
                    start = c.date.atTime(c.start),
                    end = c.date.atTime(c.end),
                    reason = reasons.getOrNull(i),
                    voterIds = emptySet(),
                    votedByMe = false,
                )
            },
        )
        votes.update { it + vote }
        dmRepository.postBotMessages(
            roomId,
            listOf(RoomMessage.MeetupVote(UUID.randomUUID().toString(), LocalDateTime.now(clock), vote.id)),
        )
        return Result.success(vote.id)
    }

    override suspend fun setVote(optionId: String, vote: Boolean): Result<Unit> {
        votes.update { list ->
            list.map { v ->
                v.copy(
                    options = v.options.map { o ->
                        if (o.id != optionId) o
                        else o.copy(
                            voterIds = if (vote) o.voterIds + ME else o.voterIds - ME,
                            votedByMe = vote,
                        )
                    },
                )
            }
        }
        return Result.success(Unit)
    }

    override suspend fun confirmVote(meetupId: String, optionId: String): Result<Unit> {
        val vote = votes.value.firstOrNull { it.id == meetupId } ?: return Result.failure(NoSuchElementException())
        val option = vote.options.firstOrNull { it.id == optionId } ?: return Result.failure(NoSuchElementException())
        val candidate = MeetupCandidate(
            date = option.start.toLocalDate(),
            start = option.start.toLocalTime(),
            end = option.end.toLocalTime(),
            availableMemberIds = option.voterIds.toList(),
            totalMembers = option.voterIds.size,
        )
        return confirm(vote.roomId, vote.title, candidate, option.reason.orEmpty()).onSuccess {
            votes.update { list -> list.map { if (it.id == meetupId) it.copy(confirmedOptionId = optionId) else it } }
        }
    }

    override suspend fun cancelVote(meetupId: String): Result<Unit> {
        if (votes.value.none { it.id == meetupId && it.isOpen }) return Result.failure(IllegalStateException("진행 중인 투표가 아니에요"))
        votes.update { list -> list.map { if (it.id == meetupId) it.copy(isCancelled = true) else it } }
        return Result.success(Unit)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observeMembers(roomId: String): Flow<List<MeetupMember>> =
        dmRepository.observeRoom(roomId).flatMapLatest { room ->
            if (room == null) return@flatMapLatest flowOf(emptyList())
            val flows = room.members.map { member ->
                val schedules = if (member.isMe) {
                    scheduleRepository.observeSchedules()
                } else {
                    friendRepository.observeFriendSchedules(member.id)
                }
                combine(schedules, flowOf(member)) { list, m ->
                    MeetupMember(id = m.id, name = m.name, isMe = m.isMe, busy = list.toBusyBlocks(m.isMe, roomId))
                }
            }
            combine(flows) { it.toList() }
        }

    /** 마감 일정(과제 23:59 등)은 시간을 차지하지 않으니 뺀다 */
    private fun List<Schedule>.toBusyBlocks(isMe: Boolean, roomId: String): List<BusyBlock> =
        filter { !it.isDeadline && !it.allDay && it.startAt.toLocalDate() == it.endAt.toLocalDate() }
            .map {
                // 비공개 + 이 방에 공개하지 않은 그룹공개 일정은 제목 없이 바쁨만 보인다
                val hidden = !isMe && (
                    it.visibility == Visibility.PRIVATE ||
                        (it.visibility == Visibility.GROUP && roomId !in it.sharedRoomIds)
                    )
                BusyBlock(
                    date = it.startAt.toLocalDate(),
                    start = it.startAt.toLocalTime(),
                    end = it.endAt.toLocalTime(),
                    label = if (hidden) null else it.title,
                )
            }
}

private const val ME = FakeDmRepository.ME_ID
