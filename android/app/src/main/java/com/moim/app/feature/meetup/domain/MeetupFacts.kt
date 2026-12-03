package com.moim.app.feature.meetup.domain

import com.moim.app.feature.meetup.domain.model.MeetupCandidate
import com.moim.app.feature.meetup.domain.model.MeetupMember
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalTime
import java.time.format.TextStyle
import java.util.Locale

/**
 * 추천 후보 하나에 대해 "일정 데이터로 확인되는 사실"만 짧은 문장으로 모은다.
 * AI 서버(/meetup/explain)에 notes로 보내서, Claude가 후보마다 다른 이유를 쓸 수 있게 한다.
 * (예전에는 "모두 가능" 한 줄만 보내서 세 후보 설명이 다 똑같았다)
 * 다른 사람 일정의 제목·내용은 넣지 않는다. 시간 간격과 사람 수만.
 */
object MeetupFacts {
    /** 서버 schemas.py MeetupCandidateIn.notes max_length=10 */
    private const val MAX_NOTES = 8
    private const val NEAR_MINUTES = 60L

    fun notes(c: MeetupCandidate, members: List<MeetupMember>): List<String> = buildList {
        val day = c.date.dayOfWeek
        val weekend = day == DayOfWeek.SATURDAY || day == DayOfWeek.SUNDAY
        add("${day.getDisplayName(TextStyle.FULL, Locale.KOREAN)}(${if (weekend) "주말" else "평일"}), ${timeOfDayWord(c.start)} 시작")

        val free = members.filter { it.id in c.availableMemberIds }
        val missing = members.filter { it.id !in c.availableMemberIds }
        add(if (missing.isEmpty()) "${members.size}명 전원 가능" else "안 되는 사람: ${missing.joinToString { it.name }}")
        if (free.isEmpty()) return@buildList

        val dayBlocks = free.map { m -> m.busy.filter { it.date == c.date } }

        val noSchedule = dayBlocks.count { it.isEmpty() }
        if (noSchedule == free.size) {
            add("가능한 ${free.size}명 모두 이날 다른 일정이 없음")
            return@buildList
        }
        if (noSchedule > 0) add("이날 일정이 하나도 없는 사람: ${noSchedule}명")

        // 앞 일정이 끝나고 모임 시작까지
        val gapsBefore = dayBlocks.mapNotNull { blocks ->
            blocks.filter { !it.end.isAfter(c.start) }.maxOfOrNull { it.end }?.let { minutes(it, c.start) }
        }
        if (gapsBefore.isNotEmpty()) {
            add("앞 일정이 끝나고 시작까지 가장 짧은 간격: ${duration(gapsBefore.min())}")
            val near = gapsBefore.count { it <= NEAR_MINUTES }
            if (near > 0) add("앞 일정 끝나고 1시간 안에 바로 이어지는 사람: ${near}명")
        } else {
            add("모임 전에 이날 일정이 있는 사람 없음")
        }

        // 모임이 끝나고 다음 일정까지
        val gapsAfter = dayBlocks.mapNotNull { blocks ->
            blocks.filter { !it.start.isBefore(c.end) }.minOfOrNull { it.start }?.let { minutes(c.end, it) }
        }
        if (gapsAfter.isNotEmpty()) {
            add("끝난 뒤 다음 일정까지 가장 짧은 여유: ${duration(gapsAfter.min())}")
        } else {
            add("끝난 뒤 이날 다른 일정 있는 사람 없음")
        }
    }.take(MAX_NOTES)

    private fun timeOfDayWord(t: LocalTime): String = when {
        t.hour < 12 -> "오전"
        t.hour < 17 -> "오후"
        else -> "저녁"
    }

    private fun minutes(a: LocalTime, b: LocalTime): Long = Duration.between(a, b).toMinutes()

    /** 90 → "1시간 30분", 30 → "30분", 120 → "2시간" */
    private fun duration(min: Long): String {
        val h = min / 60
        val m = min % 60
        return when {
            h == 0L -> "${m}분"
            m == 0L -> "${h}시간"
            else -> "${h}시간 ${m}분"
        }
    }
}
