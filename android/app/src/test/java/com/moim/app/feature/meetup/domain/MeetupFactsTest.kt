package com.moim.app.feature.meetup.domain

import com.moim.app.feature.meetup.domain.model.BusyBlock
import com.moim.app.feature.meetup.domain.model.MeetupCandidate
import com.moim.app.feature.meetup.domain.model.MeetupMember
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

class MeetupFactsTest {

    private val thu = LocalDate.of(2026, 12, 3)
    private val sat = LocalDate.of(2026, 12, 5)
    private fun t(h: Int, m: Int = 0) = LocalTime.of(h, m)

    private val me = MeetupMember("me", "나", true, listOf(BusyBlock(thu, t(15), t(17, 30), "비밀 수업")))
    private val sieun = MeetupMember("s", "김시은", false, listOf(BusyBlock(thu, t(21), t(22), null)))
    private val jiwon = MeetupMember("j", "이지원", false, emptyList())
    private val members = listOf(me, sieun, jiwon)

    private fun candidate(date: LocalDate, free: List<MeetupMember>) =
        MeetupCandidate(date, t(18), t(20), free.map { it.id }, members.size)

    @Test
    fun weekdayCandidateHasGapsAndNoTitles() {
        val notes = MeetupFacts.notes(candidate(thu, members), members)
        assertTrue(notes.first().startsWith("목요일(평일)"))
        assertTrue("3명 전원 가능" in notes)
        assertTrue("이날 일정이 하나도 없는 사람: 1명" in notes)
        assertTrue("앞 일정이 끝나고 시작까지 가장 짧은 간격: 30분" in notes)
        assertTrue("앞 일정 끝나고 1시간 안에 바로 이어지는 사람: 1명" in notes)
        assertTrue("끝난 뒤 다음 일정까지 가장 짧은 여유: 1시간" in notes)
        assertFalse(notes.any { "비밀 수업" in it }) // 일정 제목은 절대 안 보낸다
        assertTrue(notes.size <= 10) // 서버 max_length
    }

    @Test
    fun differentCandidatesGetDifferentFacts() {
        val weekday = MeetupFacts.notes(candidate(thu, listOf(me, jiwon)), members)
        val weekend = MeetupFacts.notes(candidate(sat, members), members)
        assertTrue("안 되는 사람: 김시은" in weekday)
        assertTrue(weekend.first().startsWith("토요일(주말)"))
        assertTrue("가능한 3명 모두 이날 다른 일정이 없음" in weekend)
        assertNotEquals(weekday, weekend)
    }
}
