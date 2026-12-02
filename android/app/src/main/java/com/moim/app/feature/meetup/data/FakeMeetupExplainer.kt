package com.moim.app.feature.meetup.data

import com.moim.app.feature.meetup.domain.MeetupExplainer
import com.moim.app.feature.meetup.domain.model.MeetupCandidate
import com.moim.app.feature.meetup.domain.model.MeetupMember
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalTime
import javax.inject.Inject

/**
 * AI 설명 흉내: 규칙으로 문장을 만든다 (서버 AI 연결 전까지).
 * 원칙: 실제 일정 데이터로 확인할 수 있는 말만 한다.
 * (예전 문장 "모두 수업이 끝난 직후라 순헌관/도서관 이동이 편해요"는 확인 안 된 추측이라 뺐다)
 */
class FakeMeetupExplainer @Inject constructor() : MeetupExplainer {
    override suspend fun explain(candidates: List<MeetupCandidate>, members: List<MeetupMember>): List<String> =
        candidates.map { explainOne(it, members) }

    internal fun explainOne(c: MeetupCandidate, members: List<MeetupMember>): String {
        val missing = members.filter { it.id !in c.availableMemberIds }.map { it.name.takeLast(2) }
        if (missing.isNotEmpty()) return "${missing.joinToString()} 님은 이 시간에 일정이 있어서 조율이 필요해요."

        val dayBlocks = members.map { m -> m.busy.filter { it.date == c.date } }
        val allEmptyDay = dayBlocks.all { it.isEmpty() }
        // 바로 앞 일정이 모임 시작 1시간 안에 끝나는 사람 수 (= 진짜 "끝나고 바로")
        val rightAfter = dayBlocks.count { blocks ->
            blocks.any { !it.end.isAfter(c.start) && Duration.between(it.end, c.start).toMinutes() <= 60 }
        }
        // 모임 끝나고 다음 일정까지 가장 짧은 여유 (일정이 없으면 밤 10시까지)
        val gapAfter = dayBlocks.minOf { blocks ->
            val next = blocks.filter { !it.start.isBefore(c.end) }.minOfOrNull { it.start } ?: LocalTime.of(22, 0)
            Duration.between(c.end, next).toMinutes()
        }
        val weekend = c.date.dayOfWeek == DayOfWeek.SATURDAY || c.date.dayOfWeek == DayOfWeek.SUNDAY

        return when {
            allEmptyDay -> "이날은 ${members.size}명 모두 등록된 일정이 없어요."
            rightAfter == members.size -> "${members.size}명 모두 앞 일정이 끝나고 1시간 안이라 이어서 만나기 좋아요."
            gapAfter >= 120 -> "${members.size}명 모두 비고, 끝난 뒤에도 2시간 이상 다음 일정이 없어요."
            weekend -> "주말이고 ${members.size}명 모두 이 시간에 일정이 없어요."
            c.start >= LocalTime.of(17, 0) -> "${members.size}명 모두 비는 저녁 시간이에요."
            else -> "${members.size}명 모두 이 시간에 다른 일정이 없어요."
        }
    }
}
