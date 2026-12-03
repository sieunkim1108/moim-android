package com.moim.app.feature.meetup.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

/** 기준: 2026-12-03 (목) 오후 4시 */
class MeetupTimeParserTest {

    private val now = LocalDateTime.of(2026, 12, 3, 16, 0)
    private val tomorrow = LocalDate.of(2026, 12, 4)

    private fun parse(text: String, intent: MeetupIntentResult = MeetupIntentResult()) =
        MeetupTimeParser.apply(intent, text, now)

    @Test
    fun dateAndTimeBecomeProposal() {
        assertEquals(tomorrow.atTime(19, 0), parse("내일 7시 모이자").proposedAt) // 오전/오후 없이 7시 = 오후
        assertEquals(tomorrow.atTime(15, 0), parse("내일 3시에 모임 있어").proposedAt)
    }

    @Test
    fun timeOnlyMeansTodayIfStillAhead() {
        assertEquals(now.toLocalDate().atTime(19, 0), parse("7시에 보자").proposedAt)
        assertNull(parse("오후 2시에 보자").proposedAt) // 이미 지났으면 추측하지 않는다
    }

    @Test
    fun dateOnlyNarrowsRecommendation() {
        val result = parse("토요일에 보자")
        assertNull(result.proposedAt)
        assertEquals(LocalDate.of(2026, 12, 5)..LocalDate.of(2026, 12, 5), result.period)
    }

    @Test
    fun noDateOrTimeKeepsAiResult() {
        val ai = MeetupIntentResult(title = "팀플 회의", periodStart = LocalDate.of(2026, 12, 7), periodEnd = LocalDate.of(2026, 12, 11))
        assertEquals(ai, parse("다음 주 중에 팀플 회의 하자", ai))
        assertNull(parse("만나자").proposedAt)
    }
}
