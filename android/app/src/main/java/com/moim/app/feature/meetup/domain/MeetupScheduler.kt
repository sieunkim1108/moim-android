package com.moim.app.feature.meetup.domain

import com.moim.app.core.model.Availability
import com.moim.app.feature.meetup.domain.model.MeetupCandidate
import com.moim.app.feature.meetup.domain.model.MeetupMember
import com.moim.app.feature.meetup.domain.model.TimeRange
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import kotlin.math.abs

/**
 * 사용자가 고르는 시간대 칩. 고르면 시작 시각이 이 범위 안인 칸만 추천한다 (from 이상 ~ to 미만에 시작).
 * center에 가까울수록 조금 더 좋다.
 */
enum class TimeOfDay(val from: LocalTime, val to: LocalTime, val center: LocalTime) {
    EVENING(LocalTime.of(17, 0), LocalTime.of(20, 0), LocalTime.of(18, 0)),
    AFTERNOON(LocalTime.of(13, 0), LocalTime.of(17, 0), LocalTime.of(15, 0)),
    MORNING(LocalTime.of(9, 0), LocalTime.of(12, 0), LocalTime.of(10, 0)),
    ;

    /** 시작이 from 이상, to 미만 (오후 칩에 5시 시작이 끼면 "오후 5~9시"처럼 저녁 후보가 섞여서 to는 뺀다) */
    fun contains(start: LocalTime): Boolean = !start.isBefore(from) && start.isBefore(to)

    companion object {
        /** 대화에서 말한 시각이 어느 시간대인지: "2시에 보자" → 오후, "10시" → 오전, "7시" → 저녁 */
        fun of(time: LocalTime): TimeOfDay = when {
            time.isBefore(LocalTime.NOON) -> MORNING
            time.isBefore(LocalTime.of(17, 0)) -> AFTERNOON
            else -> EVENING
        }
    }
}

/**
 * 모임 시간 계산 (규칙: 점수 계산은 코드 알고리즘이, AI는 설명만).
 * 하루를 오전 9시 ~ 오후 10시, 30분 칸으로 나눠서 각 칸에 누가 비는지 센다.
 *
 * 점수 = 비는 사람 수 × 10000   ← 가장 중요 (한 명 더 오는 게 무엇보다 우선)
 *      − 시간대 감점              ← 선호 시간대 밖이면 크게, 안이면 아주 조금
 *      − 쉬는 시간 감점            ← 앞뒤 일정과 30분 안 되게 붙어 있으면
 * 감점은 아무리 커도 한 사람 몫(10000)보다 작게 설계했다.
 */
object MeetupScheduler {
    val DAY_START: LocalTime = LocalTime.of(9, 0)
    val DAY_END: LocalTime = LocalTime.of(22, 0)
    private const val STEP_MINUTES = 30L

    private const val PERSON_WEIGHT = 10_000L

    /** 시간대 칩을 안 골랐을 때(null) 쓰는 선호 범위: 오후 1시~6시 시작, 가운데 3시. 밖이어도 후보는 된다 (감점만) */
    private val DEFAULT_FROM: LocalTime = LocalTime.of(13, 0)
    private val DEFAULT_TO: LocalTime = LocalTime.of(18, 0)
    private val DEFAULT_CENTER: LocalTime = LocalTime.of(15, 0)

    /** 이 시각 넘어서 끝나면 늦은 밤이라 추가 감점 */
    private val LATE: LocalTime = LocalTime.of(21, 0)

    /** 앞뒤 일정과 이만큼은 떨어져 있어야 이동·휴식이 된다 (분) */
    const val BUFFER_MINUTES = 30L

    /** 같은 날 추천끼리 시작 시각은 최소 1시간 (길면 소요 시간의 절반) 떨어지게 */
    private const val MIN_START_GAP_MINUTES = 60L
    private const val BUFFER_PENALTY_PER_MINUTE = 10L // 한 사람당 최대 300점 감점

    /** start~end 동안 일정이 하나도 안 겹치는 사람들 */
    fun freeMembers(members: List<MeetupMember>, date: LocalDate, start: LocalTime, end: LocalTime): List<MeetupMember> =
        members.filter { member ->
            member.busy.none { it.date == date && it.start < end && start < it.end }
        }

    /** 그날 전원이 비는 시간대 (30분 칸을 이어 붙인 것) */
    fun commonFreeRanges(members: List<MeetupMember>, date: LocalDate): List<TimeRange> {
        val ranges = mutableListOf<TimeRange>()
        var rangeStart: LocalTime? = null
        var t = DAY_START
        while (t < DAY_END) {
            val next = t.plusMinutes(STEP_MINUTES)
            val allFree = freeMembers(members, date, t, next).size == members.size
            if (allFree && rangeStart == null) rangeStart = t
            if (!allFree && rangeStart != null) {
                ranges += TimeRange(rangeStart, t)
                rangeStart = null
            }
            t = next
        }
        if (rangeStart != null) ranges += TimeRange(rangeStart, DAY_END)
        return ranges
    }

    /** 그날 durationMinutes 길이로 잡을 수 있는 가장 좋은 칸 (사람 수 → 선호 시간 순) */
    fun bestSlotOn(
        members: List<MeetupMember>,
        date: LocalDate,
        durationMinutes: Long,
        notBefore: LocalDateTime? = null,
        timeOfDay: TimeOfDay? = null, // 고르면 그 시간대에 시작하는 칸만
    ): MeetupCandidate? {
        var best: MeetupCandidate? = null
        var bestScore = Long.MIN_VALUE
        var start = DAY_START
        while (!start.plusMinutes(durationMinutes).isAfter(DAY_END)) {
            val end = start.plusMinutes(durationMinutes)
            if (isAllowed(date, start, notBefore, timeOfDay)) {
                val free = freeMembers(members, date, start, end)
                val score = score(date, start, end, free, timeOfDay)
                if (free.isNotEmpty() && score > bestScore) {
                    bestScore = score
                    best = MeetupCandidate(date, start, end, free.map { it.id }, members.size)
                }
            }
            if (end == DAY_END) break
            start = start.plusMinutes(STEP_MINUTES)
        }
        return best
    }

    /**
     * 사용자가 고른 하루 안에서 추천 시간 limit개.
     * 좋은 칸(사람 많은 순 → 선호 시간)부터 고르되, 이미 고른 칸과 시작 시각이 너무 가까우면 건너뛴다
     * (3:00, 3:30처럼 거의 같은 후보가 나란히 나오지 않게).
     * 예전에는 "시간이 겹치면 건너뛰기"였는데, 시간대 칩(오후 1~5시)에 2시간 반짜리면
     * 겹치지 않는 칸이 하나뿐이라 후보가 1개만 나왔다 → "시작 간격"으로 바꿨다.
     */
    fun slotsOn(
        members: List<MeetupMember>,
        date: LocalDate,
        durationMinutes: Long,
        notBefore: LocalDateTime? = null,
        limit: Int = 3,
        timeOfDay: TimeOfDay? = null,
    ): List<MeetupCandidate> {
        val all = mutableListOf<Pair<Long, MeetupCandidate>>()
        var start = DAY_START
        while (!start.plusMinutes(durationMinutes).isAfter(DAY_END)) {
            val end = start.plusMinutes(durationMinutes)
            if (isAllowed(date, start, notBefore, timeOfDay)) {
                val free = freeMembers(members, date, start, end)
                if (free.isNotEmpty()) {
                    all += score(date, start, end, free, timeOfDay) to MeetupCandidate(date, start, end, free.map { it.id }, members.size)
                }
            }
            if (end == DAY_END) break
            start = start.plusMinutes(STEP_MINUTES)
        }
        val picked = mutableListOf<MeetupCandidate>()
        for ((_, c) in all.sortedByDescending { it.first }) {
            val gap = maxOf(MIN_START_GAP_MINUTES, durationMinutes / 2)
            if (picked.none { abs(minutesBetween(it.start, c.start)) < gap }) picked += c
            if (picked.size == limit) break
        }
        return picked
    }

    /**
     * 달력 색: 전원 가능 / 일부 가능(절반 이상) / 시간 겹침 / 미입력(지난 날)
     */
    fun dayAvailability(
        members: List<MeetupMember>,
        date: LocalDate,
        durationMinutes: Long,
        today: LocalDate,
        timeOfDay: TimeOfDay? = null,
    ): Availability {
        if (date.isBefore(today) || members.isEmpty()) return Availability.UNKNOWN
        val best = bestSlotOn(members, date, durationMinutes, timeOfDay = timeOfDay) ?: return Availability.NONE
        return when {
            best.isEveryone -> Availability.ALL
            best.availableCount * 2 >= members.size -> Availability.SOME
            else -> Availability.NONE
        }
    }

    /** 여러 날짜 중 추천 시간 limit개 (하루에 하나씩, 사람 많은 순 → 선호 시간 → 빠른 날짜) */
    fun recommend(
        members: List<MeetupMember>,
        dates: List<LocalDate>,
        durationMinutes: Long,
        now: LocalDateTime,
        limit: Int = 3,
        timeOfDay: TimeOfDay? = null,
    ): List<MeetupCandidate> =
        dates.filter { !it.isBefore(now.toLocalDate()) }
            .mapNotNull { bestSlotOn(members, it, durationMinutes, notBefore = now, timeOfDay = timeOfDay) }
            .sortedWith(
                compareByDescending<MeetupCandidate> { c ->
                    score(c.date, c.start, c.end, members.filter { it.id in c.availableMemberIds }, timeOfDay)
                }.thenBy { it.date },
            )
            .take(limit)

    /** 희망 소요시간 슬라이더 범위 (30분 ~ 4시간+) */
    const val MIN_DURATION_MINUTES = 30L
    const val MAX_DURATION_MINUTES = 240L

    /** 슬라이더 값을 30분 단위로 맞추고 범위 안으로 자른다 */
    fun snapDuration(minutes: Long): Long {
        val rounded = ((minutes + STEP_MINUTES / 2) / STEP_MINUTES) * STEP_MINUTES
        return rounded.coerceIn(MIN_DURATION_MINUTES, MAX_DURATION_MINUTES)
    }

    /** 전원 가능 시간대 중 가장 긴 것을 30분 단위로 내림 (최대 4시간). 30분 미만이면 null */
    fun recommendedDuration(commonFree: List<TimeRange>): Long? {
        val longest = commonFree.maxOfOrNull { it.minutes } ?: return null
        val floored = (longest / STEP_MINUTES) * STEP_MINUTES
        return if (floored < MIN_DURATION_MINUTES) null else floored.coerceAtMost(MAX_DURATION_MINUTES)
    }

    // ---------- 점수 ----------

    /** 후보로 볼 수 있는 칸인가: 지난 시간이 아니고, 시간대 칩을 골랐으면 그 범위에서 시작 */
    private fun isAllowed(date: LocalDate, start: LocalTime, notBefore: LocalDateTime?, timeOfDay: TimeOfDay?): Boolean =
        (notBefore == null || date.atTime(start).isAfter(notBefore)) && (timeOfDay == null || timeOfDay.contains(start))

    /** 한 칸의 점수. 비는 사람들(free)만 보고 계산한다 */
    internal fun score(date: LocalDate, start: LocalTime, end: LocalTime, free: List<MeetupMember>, timeOfDay: TimeOfDay? = null): Long =
        free.size * PERSON_WEIGHT - timePenalty(date, start, end, timeOfDay) - bufferPenalty(date, start, end, free)

    /**
     * 시간대 감점.
     * - 선호 범위 안: 가운데에서 먼 만큼 아주 조금 (최대 수십 점)
     *   (칩을 골랐으면 그 칩의 범위·가운데, 아니면 오후 1시~6시·가운데 3시)
     * - 범위 밖 (칩을 안 골랐을 때만 생김): 벗어난 분 × 2 (아침 9시 시작이면 480점)
     * - 밤 9시 넘어서 끝나면: 넘은 분 × 3 추가
     */
    internal fun timePenalty(date: LocalDate, start: LocalTime, end: LocalTime, timeOfDay: TimeOfDay? = null): Long {
        val from = timeOfDay?.from ?: DEFAULT_FROM
        val to = timeOfDay?.to ?: DEFAULT_TO
        val center = timeOfDay?.center ?: DEFAULT_CENTER
        val outside = when {
            start.isBefore(from) -> minutesBetween(start, from)
            start.isAfter(to) -> minutesBetween(to, start)
            else -> 0L
        }
        val inside = if (outside == 0L) abs(minutesBetween(center, start)) / 5 else 0L
        val late = if (end.isAfter(LATE)) minutesBetween(LATE, end) * 3 else 0L
        return outside * 2 + inside + late
    }

    /**
     * 쉬는 시간 감점: 비는 사람마다 "바로 앞 일정 끝 ~ 모임 시작", "모임 끝 ~ 바로 다음 일정 시작" 중
     * 짧은 쪽이 30분보다 모자란 만큼 × 10. (딱 붙어 있으면 한 사람당 300점)
     * 앞뒤로 일정이 없으면 감점 없음.
     */
    internal fun bufferPenalty(date: LocalDate, start: LocalTime, end: LocalTime, free: List<MeetupMember>): Long =
        free.sumOf { member ->
            val blocks = member.busy.filter { it.date == date }
            val before = blocks.filter { !it.end.isAfter(start) }.maxOfOrNull { it.end }
                ?.let { minutesBetween(it, start) } ?: BUFFER_MINUTES
            val after = blocks.filter { !it.start.isBefore(end) }.minOfOrNull { it.start }
                ?.let { minutesBetween(end, it) } ?: BUFFER_MINUTES
            val gap = minOf(before, after, BUFFER_MINUTES)
            (BUFFER_MINUTES - gap) * BUFFER_PENALTY_PER_MINUTE
        }

    private fun minutesBetween(a: LocalTime, b: LocalTime): Long =
        java.time.Duration.between(a, b).toMinutes()
}
