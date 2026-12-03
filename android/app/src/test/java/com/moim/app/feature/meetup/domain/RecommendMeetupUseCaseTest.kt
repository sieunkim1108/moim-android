package com.moim.app.feature.meetup.domain

import com.moim.app.feature.meetup.data.FakeMeetupExplainer
import com.moim.app.feature.meetup.domain.model.MeetupMember
import com.moim.app.feature.meetup.domain.usecase.RecommendMeetupUseCase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId

class RecommendMeetupUseCaseTest {
    // 2026-12-03 (목) 12:00, 서울
    private val zone = ZoneId.of("Asia/Seoul")
    private val clock = Clock.fixed(LocalDate.of(2026, 12, 3).atTime(12, 0).atZone(zone).toInstant(), zone)
    private val recommend = RecommendMeetupUseCase(FakeMeetupExplainer(), clock)
    private val members = listOf(MeetupMember("a", "나", true, emptyList()), MeetupMember("b", "김시은", false, emptyList()))

    @Test
    fun singleDayGivesSeveralSlotsThatDay() = runBlocking {
        val sat = LocalDate.of(2026, 12, 5)
        val result = recommend(members, period = sat..sat)
        assertTrue("투표하려면 2개 이상", result.size >= 2)
        assertTrue(result.all { it.candidate.date == sat })
    }

    @Test
    fun weekPeriodStaysInsideTheWeek() = runBlocking {
        val week = LocalDate.of(2026, 12, 14)..LocalDate.of(2026, 12, 20)
        val result = recommend(members, period = week)
        assertEquals(3, result.size)
        assertTrue(result.all { it.candidate.date in week })
    }
}
