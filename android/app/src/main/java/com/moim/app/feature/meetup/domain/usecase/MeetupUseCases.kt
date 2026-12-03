package com.moim.app.feature.meetup.domain.usecase

import com.moim.app.feature.meetup.domain.MeetupExplainer
import com.moim.app.feature.meetup.domain.MeetupRepository
import com.moim.app.feature.meetup.domain.MeetupScheduler
import com.moim.app.feature.meetup.domain.TimeOfDay
import com.moim.app.feature.meetup.domain.model.MeetupCandidate
import com.moim.app.feature.meetup.domain.model.MeetupMember
import com.moim.app.feature.meetup.domain.model.MeetupVote
import com.moim.app.feature.meetup.domain.model.VoteOption
import kotlinx.coroutines.flow.Flow
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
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
        onDate: LocalDate? = null, // 사용자가 달력에서 고른 날. 있으면 그날 안에서만 추천
        timeOfDay: TimeOfDay? = DEFAULT_TIME_OF_DAY, // 시간대 칩 (null = 하루 전체)
        period: ClosedRange<LocalDate>? = null, // 단체방에서 AI가 알아낸 기간 ("다음 주 중에"). 없으면 오늘부터 days일
    ): List<ExplainedCandidate> {
        val now = LocalDateTime.now(clock)
        // 기간이 하루뿐이면("토요일에 보자") 하루에 하나씩 고르는 대신 그날 안에서 여러 개 (투표하려면 2개 이상 필요)
        val singleDay = period?.takeIf { it.start == it.endInclusive && !it.start.isBefore(now.toLocalDate()) }?.start
        val day = onDate ?: singleDay
        val candidates = if (day != null) {
            MeetupScheduler.slotsOn(members, day, durationMinutes, notBefore = now, timeOfDay = timeOfDay)
        } else {
            val today = now.toLocalDate()
            val periodDates = period?.let { p ->
                val from = maxOf(p.start, today)
                val to = minOf(p.endInclusive, today.plusDays(MAX_PERIOD_DAYS))
                generateSequence(from) { it.plusDays(1) }.takeWhile { !it.isAfter(to) }.toList()
            }
            // 기간이 이미 지났거나 비어 있으면 기본(오늘부터 days일)으로
            val dates = periodDates?.takeIf { it.isNotEmpty() } ?: (0 until days).map { today.plusDays(it.toLong()) }
            MeetupScheduler.recommend(members, dates, durationMinutes, now, timeOfDay = timeOfDay)
        }
        val reasons = runCatching { explainer.explain(candidates, members) }.getOrDefault(emptyList())
        return candidates.mapIndexed { i, c -> ExplainedCandidate(c, reasons.getOrElse(i) { "" }) }
    }

    companion object {
        const val DEFAULT_DURATION_MINUTES = 120L

        /** AI가 말한 기간이 너무 길어도 오늘부터 최대 이만큼만 본다 */
        const val MAX_PERIOD_DAYS = 30L

        /** 약속은 보통 저녁에 잡으니 기본은 저녁 (사용자가 칩으로 바꿀 수 있다) */
        val DEFAULT_TIME_OF_DAY = TimeOfDay.EVENING
    }
}

/**
 * [이 시간으로 모임 만들기]: 사용자가 직접 확정했을 때만 캘린더에 저장하고 방에 안내를 남긴다.
 * 실제 저장 방식은 저장소가 정한다 (목업: 내 캘린더만 / Supabase: 서버 함수가 멤버 전원 캘린더에).
 */
class ConfirmMeetupUseCase @Inject constructor(
    private val repository: MeetupRepository,
) {
    /** [meetupTitle]: 단체방에서 AI가 알아낸 모임 이름 (예: 팀플 회의). 없으면 "방이름 모임" */
    suspend operator fun invoke(
        roomId: String,
        roomTitle: String,
        candidate: MeetupCandidate,
        reason: String = "",
        meetupTitle: String? = null,
    ): Result<Unit> =
        repository.confirm(roomId, meetupTitle?.takeIf { it.isNotBlank() } ?: "$roomTitle 모임", candidate, reason)
}

/**
 * "내일 7시 모이자"처럼 누가 정한 시간: 그 시간([durationMinutes] 동안)에 누가 되는지 세고(알고리즘)
 * 한 줄 설명을 붙인다(AI, 실패하면 규칙 문장). 다른 시간을 고르지 않는다.
 */
class CheckProposedTimeUseCase @Inject constructor(
    private val explainer: MeetupExplainer,
) {
    suspend operator fun invoke(
        members: List<MeetupMember>,
        at: LocalDateTime,
        durationMinutes: Long = RecommendMeetupUseCase.DEFAULT_DURATION_MINUTES,
    ): ExplainedCandidate {
        val date = at.toLocalDate()
        val endAt = at.plusMinutes(durationMinutes)
        // 자정을 넘기면 그날 23:59까지로 자른다 (일정 한 칸은 하루 안에서만 비교)
        val end = if (endAt.toLocalDate() == date) endAt.toLocalTime() else LocalTime.of(23, 59)
        val free = MeetupScheduler.freeMembers(members, date, at.toLocalTime(), end)
        val candidate = MeetupCandidate(date, at.toLocalTime(), end, free.map { it.id }, members.size)
        val reason = runCatching { explainer.explain(listOf(candidate), members).firstOrNull() }.getOrNull().orEmpty()
        return ExplainedCandidate(candidate, reason)
    }
}

// ---------- 투표 ----------

class ObserveMeetupVotesUseCase @Inject constructor(private val repository: MeetupRepository) {
    operator fun invoke(roomId: String): Flow<List<MeetupVote>> = repository.observeVotes(roomId)
}

/**
 * 눈송이 추천 카드의 후보들로 투표 만들기.
 * - 후보가 2개는 있어야 고를 의미가 있다 (1개면 그냥 확정하면 됨)
 * - 최대 [MAX_OPTIONS]개까지만 (너무 많으면 고르기 힘들다)
 * - 제목은 단체방에서 AI가 알아낸 모임 이름([meetupTitle], 예: "팀플 회의"), 없으면 "방이름 모임"
 *   (확정하면 이 제목으로 캘린더에 들어간다)
 */
class CreateMeetupVoteUseCase @Inject constructor(private val repository: MeetupRepository) {
    suspend operator fun invoke(
        roomId: String,
        roomTitle: String,
        suggestions: List<ExplainedCandidate>,
        meetupTitle: String? = null,
    ): Result<String> {
        val picked = suggestions.distinctBy { Triple(it.candidate.date, it.candidate.start, it.candidate.end) }.take(MAX_OPTIONS)
        if (picked.size < MIN_OPTIONS) return Result.failure(NotEnoughOptions())
        return repository.createVote(
            roomId = roomId,
            title = meetupTitle?.takeIf { it.isNotBlank() } ?: "$roomTitle 모임",
            candidates = picked.map { it.candidate },
            reasons = picked.map { it.reason },
        )
    }

    class NotEnoughOptions : IllegalArgumentException("후보 시간이 2개 이상 있어야 투표를 만들 수 있어요")

    companion object {
        const val MIN_OPTIONS = 2
        const val MAX_OPTIONS = 5 // 추천 3개 + 직접 고른 시간 2개 (DB 함수도 2~5개)
    }
}

/** 후보 한 칸을 누르면 투표 ↔ 취소. 확정된 투표는 바꿀 수 없다. */
class ToggleMeetupVoteUseCase @Inject constructor(private val repository: MeetupRepository) {
    suspend operator fun invoke(vote: MeetupVote, option: VoteOption): Result<Unit> {
        if (!vote.isOpen) return Result.failure(IllegalStateException("끝난 투표예요"))
        return repository.setVote(option.id, vote = !option.votedByMe)
    }
}

/** 진행 중인 투표 취소 (만든 사람만). 한 방에 투표가 하나뿐이라, 잘못 올렸으면 취소하고 새로 올린다 */
class CancelMeetupVoteUseCase @Inject constructor(private val repository: MeetupRepository) {
    suspend operator fun invoke(vote: MeetupVote): Result<Unit> {
        if (!vote.isOpen) return Result.failure(IllegalStateException("끝난 투표예요"))
        if (!vote.createdByMe) return Result.failure(IllegalStateException("투표를 만든 사람만 취소할 수 있어요"))
        return repository.cancelVote(vote.id)
    }
}

/** 투표를 끝내고 표를 가장 많이 받은 시간으로 확정 (만든 사람만) */
class ConfirmMeetupVoteUseCase @Inject constructor(private val repository: MeetupRepository) {
    suspend operator fun invoke(vote: MeetupVote): Result<Unit> {
        if (!vote.isOpen) return Result.failure(IllegalStateException("끝난 투표예요"))
        if (!vote.createdByMe) return Result.failure(IllegalStateException("투표를 만든 사람만 확정할 수 있어요"))
        val option = vote.leadingOption ?: return Result.failure(IllegalStateException("아직 아무도 투표하지 않았어요"))
        return repository.confirmVote(vote.id, option.id)
    }
}
