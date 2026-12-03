package com.moim.app.feature.meetup.domain.model

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * 바쁜 시간 한 칸.
 * label이 null이면 비공개 일정 (친구에게는 내용 없이 "비공개"로만 보임)
 */
data class BusyBlock(
    val date: LocalDate,
    val start: LocalTime,
    val end: LocalTime,
    val label: String?,
)

/** 모임 참여자 한 명과 그 사람의 바쁜 시간 */
data class MeetupMember(
    val id: String,
    val name: String,
    val isMe: Boolean,
    val busy: List<BusyBlock>,
)

data class TimeRange(val start: LocalTime, val end: LocalTime) {
    val minutes: Long get() = java.time.Duration.between(start, end).toMinutes()
}

/** 알고리즘이 고른 추천 시간 하나 */
data class MeetupCandidate(
    val date: LocalDate,
    val start: LocalTime,
    val end: LocalTime,
    val availableMemberIds: List<String>,
    val totalMembers: Int,
) {
    val availableCount: Int get() = availableMemberIds.size
    val isEveryone: Boolean get() = availableCount == totalMembers
}

/**
 * 단톡방 모임 시간 투표 하나 (meetups + meetup_candidates + meetup_votes).
 * 확정되면 [confirmedOptionId]가 채워지고 더 이상 투표할 수 없다.
 */
data class MeetupVote(
    val id: String,
    val roomId: String,
    val title: String,
    val createdByMe: Boolean, // 만든 사람만 [확정하기] 버튼이 보인다
    val options: List<VoteOption>,
    val confirmedOptionId: String? = null,
    val isCancelled: Boolean = false, // 만든 사람이 취소한 투표 (카드는 남고 더 못 누른다)
) {
    val isConfirmed: Boolean get() = confirmedOptionId != null

    /** 아직 투표·확정·취소할 수 있는 상태 */
    val isOpen: Boolean get() = !isConfirmed && !isCancelled

    /** 표를 가장 많이 받은 후보 (같으면 먼저 나온 것). 아무도 투표 안 했으면 null */
    val leadingOption: VoteOption? get() = options.maxByOrNull { it.voterIds.size }?.takeIf { it.voterIds.isNotEmpty() }
}

/** 투표 후보 시간 하나와 거기에 투표한 사람들 */
data class VoteOption(
    val id: String,
    val start: LocalDateTime,
    val end: LocalDateTime,
    val reason: String?,
    val voterIds: Set<String>,
    val votedByMe: Boolean,
)
