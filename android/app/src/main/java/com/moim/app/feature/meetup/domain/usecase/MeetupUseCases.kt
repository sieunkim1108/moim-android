package com.moim.app.feature.meetup.domain.usecase

import com.moim.app.feature.meetup.domain.MeetupExplainer
import com.moim.app.feature.meetup.domain.MeetupRepository
import com.moim.app.feature.meetup.domain.MeetupScheduler
import com.moim.app.feature.meetup.domain.model.MeetupCandidate
import com.moim.app.feature.meetup.domain.model.MeetupMember
import com.moim.app.feature.meetup.domain.model.MeetupVote
import com.moim.app.feature.meetup.domain.model.VoteOption
import kotlinx.coroutines.flow.Flow
import java.time.Clock
import java.time.LocalDateTime
import javax.inject.Inject

class ObserveMeetupMembersUseCase @Inject constructor(private val repository: MeetupRepository) {
    operator fun invoke(roomId: String): Flow<List<MeetupMember>> = repository.observeMembers(roomId)
}

/** 추천 시간 + 설명 한 쌍 */
data class ExplainedCandidate(val candidate: MeetupCandidate, val reason: String)

/** 앞으로 days일 중 추천 시간 3개를 고르고(알고리즘) 설명을 붙인다(AI) */
class RecommendMeetupUseCase @Inject constructor(
    private val explainer: MeetupExplainer,
    private val clock: Clock,
) {
    suspend operator fun invoke(
        members: List<MeetupMember>,
        durationMinutes: Long = DEFAULT_DURATION_MINUTES,
        days: Int = 14,
    ): List<ExplainedCandidate> {
        val now = LocalDateTime.now(clock)
        val dates = (0 until days).map { now.toLocalDate().plusDays(it.toLong()) }
        val candidates = MeetupScheduler.recommend(members, dates, durationMinutes, now)
        val reasons = runCatching { explainer.explain(candidates, members) }.getOrDefault(emptyList())
        return candidates.mapIndexed { i, c -> ExplainedCandidate(c, reasons.getOrElse(i) { "" }) }
    }

    companion object {
        const val DEFAULT_DURATION_MINUTES = 120L
    }
}

/**
 * [이 시간으로 모임 만들기]: 사용자가 직접 확정했을 때만 캘린더에 저장하고 방에 안내를 남긴다.
 * 실제 저장 방식은 저장소가 정한다 (목업: 내 캘린더만 / Supabase: 서버 함수가 멤버 전원 캘린더에).
 */
class ConfirmMeetupUseCase @Inject constructor(
    private val repository: MeetupRepository,
) {
    suspend operator fun invoke(roomId: String, roomTitle: String, candidate: MeetupCandidate, reason: String = ""): Result<Unit> =
        repository.confirm(roomId, "$roomTitle 모임", candidate, reason)
}

// ---------- 투표 ----------

class ObserveMeetupVotesUseCase @Inject constructor(private val repository: MeetupRepository) {
    operator fun invoke(roomId: String): Flow<List<MeetupVote>> = repository.observeVotes(roomId)
}

/**
 * 눈송이 추천 카드의 후보들로 투표 만들기.
 * - 후보가 2개는 있어야 고를 의미가 있다 (1개면 그냥 확정하면 됨)
 * - 최대 [MAX_OPTIONS]개까지만 (너무 많으면 고르기 힘들다)
 * - 제목은 "방이름 모임" (확정하면 이 제목으로 캘린더에 들어간다)
 */
class CreateMeetupVoteUseCase @Inject constructor(private val repository: MeetupRepository) {
    suspend operator fun invoke(roomId: String, roomTitle: String, suggestions: List<ExplainedCandidate>): Result<String> {
        val picked = suggestions.distinctBy { Triple(it.candidate.date, it.candidate.start, it.candidate.end) }.take(MAX_OPTIONS)
        if (picked.size < MIN_OPTIONS) return Result.failure(NotEnoughOptions())
        return repository.createVote(
            roomId = roomId,
            title = "$roomTitle 모임",
            candidates = picked.map { it.candidate },
            reasons = picked.map { it.reason },
        )
    }

    class NotEnoughOptions : IllegalArgumentException("후보 시간이 2개 이상 있어야 투표를 만들 수 있어요")

    companion object {
        const val MIN_OPTIONS = 2
        const val MAX_OPTIONS = 3
    }
}

/** 후보 한 칸을 누르면 투표 ↔ 취소. 확정된 투표는 바꿀 수 없다. */
class ToggleMeetupVoteUseCase @Inject constructor(private val repository: MeetupRepository) {
    suspend operator fun invoke(vote: MeetupVote, option: VoteOption): Result<Unit> {
        if (vote.isConfirmed) return Result.failure(IllegalStateException("이미 확정된 투표예요"))
        return repository.setVote(option.id, vote = !option.votedByMe)
    }
}

/** 투표를 끝내고 표를 가장 많이 받은 시간으로 확정 (만든 사람만) */
class ConfirmMeetupVoteUseCase @Inject constructor(private val repository: MeetupRepository) {
    suspend operator fun invoke(vote: MeetupVote): Result<Unit> {
        if (vote.isConfirmed) return Result.failure(IllegalStateException("이미 확정된 투표예요"))
        if (!vote.createdByMe) return Result.failure(IllegalStateException("투표를 만든 사람만 확정할 수 있어요"))
        val option = vote.leadingOption ?: return Result.failure(IllegalStateException("아직 아무도 투표하지 않았어요"))
        return repository.confirmVote(vote.id, option.id)
    }
}
