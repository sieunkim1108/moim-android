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
        // 코드가 못 알아보는 기간("다음 달 초")은 AI가 준 값을 그대로 쓴다
        val ai = MeetupIntentResult(title = "팀플 회의", periodStart = LocalDate.of(2027, 1, 4), periodEnd = LocalDate.of(2027, 1, 8))
        assertEquals(ai, parse("다음 달 초에 팀플 회의 하자", ai))
        assertNull(parse("만나자").proposedAt)
    }

    @Test
    fun weekExpressionsBecomePeriods() {
        assertEquals(LocalDate.of(2026, 12, 14)..LocalDate.of(2026, 12, 20), parse("2주 뒤에 만나자").period)
        assertEquals(LocalDate.of(2026, 12, 7)..LocalDate.of(2026, 12, 13), parse("다음 주에 회의 하자").period)
        assertEquals(LocalDate.of(2026, 12, 5)..LocalDate.of(2026, 12, 6), parse("이번 주말에 보자").period)
        // 이번 주는 오늘부터
        assertEquals(LocalDate.of(2026, 12, 3)..LocalDate.of(2026, 12, 6), parse("이번 주에 한 번 보자").period)
    }

    @Test
    fun weekWithTimeButNoDayIsNotGuessed() {
        val result = parse("다음 주 7시에 보자")
        assertNull(result.proposedAt) // 오늘 7시로 짐작하지 않는다
        assertEquals(LocalDate.of(2026, 12, 7)..LocalDate.of(2026, 12, 13), result.period)
        assertEquals(LocalDate.of(2026, 12, 17).atTime(19, 0), parse("2주 뒤 7시에 보자").proposedAt)
    }

    @Test
    fun codePeriodOverridesAi() {
        // AI가 "2주 뒤"를 "오늘부터 2주 동안"으로 잘못 줘도 코드가 다시 계산한다
        val ai = MeetupIntentResult(periodStart = now.toLocalDate(), periodEnd = LocalDate.of(2026, 12, 17))
        assertEquals(LocalDate.of(2026, 12, 14)..LocalDate.of(2026, 12, 20), parse("2주 뒤에 만나자", ai).period)
    }

    @Test
    fun aiWinsWhenCodePicksTheWrongPeriod() {
        // 코드는 "다음 주"라는 글자만 보지만, AI는 "다음 주는 말고"를 이해한다 → 안 겹치면 AI
        val ai = MeetupIntentResult(periodStart = LocalDate.of(2026, 12, 14), periodEnd = LocalDate.of(2026, 12, 20))
        assertEquals(LocalDate.of(2026, 12, 14)..LocalDate.of(2026, 12, 20), parse("다음 주는 말고 그다음 주에 보자", ai).period)
    }

    @Test
    fun dayMustBeInsideTheSaidPeriod() {
        // 코드는 '토요일'만 보고 이번 주 토요일(12/5)로 읽지만, "다음 주"(12/7~13) 밖이라 버린다
        // → 기간 안에 있는 AI의 12일(토)을 쓴다: 12일 오후 2시 확인 카드
        val ai = MeetupIntentResult(periodStart = LocalDate.of(2026, 12, 12), periodEnd = LocalDate.of(2026, 12, 12))
        assertEquals(LocalDate.of(2026, 12, 12).atTime(14, 0), parse("다음 주 12일 토요일 2시 어때", ai).proposedAt)
    }
}
