package com.moim.app.feature.meetup.domain

import com.moim.app.core.model.Availability
import com.moim.app.feature.meetup.domain.model.BusyBlock
import com.moim.app.feature.meetup.domain.model.MeetupMember
import com.moim.app.feature.meetup.domain.model.TimeRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

class MeetupSchedulerTest {

    private val day = LocalDate.of(2026, 11, 12)
    private fun t(h: Int, m: Int = 0) = LocalTime.of(h, m)
    private fun busy(from: Int, to: Int, date: LocalDate = day) = BusyBlock(date, t(from), t(to), "수업")

    private val me = MeetupMember("me", "나", true, listOf(busy(9, 12), busy(17, 22)))
    private val sieun = MeetupMember("s", "시은", false, listOf(busy(9, 13)))
    private val jiwon = MeetupMember("j", "지원", false, listOf(busy(12, 15)))

    @Test
    fun commonFreeRangeIsIntersection() {
        // 나: 12~17 비움, 시은: 13~ 비움, 지원: 15~ 비움 → 15~17
        val ranges = MeetupScheduler.commonFreeRanges(listOf(me, sieun, jiwon), day)
        assertEquals(listOf(TimeRange(t(15), t(17))), ranges)
    }

    @Test
    fun bestSlotPrefersEveryone() {
        val best = MeetupScheduler.bestSlotOn(listOf(me, sieun, jiwon), day, 120)!!
        assertEquals(t(15), best.start)
        assertEquals(t(17), best.end)
        assertTrue(best.isEveryone)
    }

    @Test
    fun dayAvailabilityLevels() {
        val today = day
        assertEquals(Availability.ALL, MeetupScheduler.dayAvailability(listOf(me, sieun, jiwon), day, 120, today))
        // 3시간짜리는 전원 불가 → 2명 이상 가능하면 일부 가능
        assertEquals(Availability.SOME, MeetupScheduler.dayAvailability(listOf(me, sieun, jiwon), day, 180, today))
        assertEquals(Availability.UNKNOWN, MeetupScheduler.dayAvailability(listOf(me), day.minusDays(1), 60, today))
    }

    @Test
    fun recommendSkipsPastTimesAndSortsByPeople() {
        val tomorrow = day.plusDays(1)
        val now = LocalDateTime.of(day, t(16)) // 오늘 15~17 슬롯은 이미 지남
        val result = MeetupScheduler.recommend(listOf(me, sieun, jiwon), listOf(day, tomorrow), 120, now)
        // 내일은 아무 일정이 없으니 전원 가능, 오후 3시 시작이 선호
        assertEquals(tomorrow, result.first().date)
        assertEquals(t(15), result.first().start)
        assertTrue(result.first().isEveryone)
    }

    @Test
    fun snapDuration_roundsTo30MinutesWithinRange() {
        assertEquals(30L, MeetupScheduler.snapDuration(10))
        assertEquals(60L, MeetupScheduler.snapDuration(50))
        assertEquals(90L, MeetupScheduler.snapDuration(89))
        assertEquals(240L, MeetupScheduler.snapDuration(300))
    }

    @Test
    fun recommendedDuration_isLongestCommonFreeFloored() {
        val ranges = listOf(
            TimeRange(LocalTime.of(10, 0), LocalTime.of(11, 0)),
            TimeRange(LocalTime.of(15, 0), LocalTime.of(17, 20)), // 2시간 20분 → 2시간
        )
        assertEquals(120L, MeetupScheduler.recommendedDuration(ranges))
        assertEquals(240L, MeetupScheduler.recommendedDuration(listOf(TimeRange(LocalTime.of(9, 0), LocalTime.of(22, 0)))))
        assertNull(MeetupScheduler.recommendedDuration(listOf(TimeRange(LocalTime.of(9, 0), LocalTime.of(9, 20)))))
        assertNull(MeetupScheduler.recommendedDuration(emptyList()))
    }

    // ---------- 고른 날 안에서 추천 ----------

    @Test
    fun slotsOnStayInChosenDayAndDontOverlap() {
        // 시은만: 9~13 바쁨 → 13시 이후 아무 때나 가능
        val slots = MeetupScheduler.slotsOn(listOf(sieun), day, 120)
        assertEquals(3, slots.size)
        assertTrue(slots.all { it.date == day })
        // 시작 시각이 서로 1시간 이상 떨어져 있다
        for (a in slots) for (b in slots) if (a !== b) assertTrue(kotlin.math.abs(java.time.Duration.between(a.start, b.start).toMinutes()) >= 60)
        assertEquals(t(15), slots.first().start) // 선호 시간(오후 3시)이 1순위
    }

    @Test
    fun slotsOnPutsEveryoneFirst() {
        val slots = MeetupScheduler.slotsOn(listOf(me, sieun, jiwon), day, 120)
        assertTrue(slots.first().isEveryone) // 전원 가능한 15~17이 맨 앞
        assertEquals(t(15), slots.first().start)
    }

    @Test
    fun slotsOnSkipsPastTimes() {
        val slots = MeetupScheduler.slotsOn(listOf(sieun), day, 60, notBefore = day.atTime(20, 0))
        assertTrue(slots.all { it.start > t(20) })
    }

    // ---------- 쉬는 시간 / 시간대 ----------

    @Test
    fun avoidsStartingRightAfterAnotherSchedule() {
        // 12~15시 일정 → 15:00 시작은 쉬는 시간 0분, 15:30 시작이 더 좋다
        val member = MeetupMember("a", "에이", true, listOf(busy(12, 15)))
        val best = MeetupScheduler.bestSlotOn(listOf(member), day, 60)!!
        assertEquals(t(15, 30), best.start)
    }

    @Test
    fun backToBackIsStillPossibleWhenItIsTheOnlyTimeForEveryone() {
        // 쉬는 시간보다 "한 명 더"가 우선: 전원 가능한 15~17이 딱 붙어 있어도 1순위
        val best = MeetupScheduler.bestSlotOn(listOf(me, sieun, jiwon), day, 120)!!
        assertTrue(best.isEveryone)
    }

    @Test
    fun avoidsEarlyMorningAndLateNight() {
        val free = MeetupMember("a", "에이", true, emptyList())
        val slots = MeetupScheduler.slotsOn(listOf(free), day, 120) // 목요일, 일정 없음
        assertEquals(t(15), slots.first().start)
        assertTrue(slots.none { it.start < t(11) || it.end > t(21) })
    }

    // ---------- 시간대 칩 ----------

    private val freeAllDay = MeetupMember("a", "에이", true, emptyList())

    @Test
    fun eveningChipRecommendsOnlyEvening() {
        val slots = MeetupScheduler.slotsOn(listOf(freeAllDay), day, 120, timeOfDay = TimeOfDay.EVENING)
        assertTrue(slots.isNotEmpty())
        assertTrue(slots.all { TimeOfDay.EVENING.contains(it.start) })
        assertEquals(t(18), slots.first().start) // 저녁 6시가 1순위
    }

    @Test
    fun morningChipRecommendsMorning() {
        val best = MeetupScheduler.bestSlotOn(listOf(freeAllDay), day, 120, timeOfDay = TimeOfDay.MORNING)!!
        assertEquals(t(10), best.start)
    }

    @Test
    fun chipIsStrict_noEveningSlotWhenEveryoneBusyInEvening() {
        val busyEvening = MeetupMember("a", "에이", true, listOf(busy(17, 22)))
        assertTrue(MeetupScheduler.slotsOn(listOf(busyEvening), day, 60, timeOfDay = TimeOfDay.EVENING).isEmpty())
    }

    @Test
    fun penaltiesNeverOutweighOnePerson() {
        // 최악의 시간대 + 딱 붙은 일정이어도 감점이 한 사람 몫보다 작다
        val worst = MeetupScheduler.timePenalty(day, t(9), t(22)) +
            MeetupScheduler.bufferPenalty(day, t(9), t(22), listOf(me, sieun, jiwon))
        assertTrue(worst < 10_000L)
    }

    @Test
    fun narrowChipWithLongMeetingStillGivesSeveralOptions() {
        // 오후 칩(1~5시 시작) + 2시간 30분: 예전 규칙(겹치면 제외)으로는 1개뿐이었다
        val slots = MeetupScheduler.slotsOn(listOf(freeAllDay), day, 150, timeOfDay = TimeOfDay.AFTERNOON)
        assertEquals(3, slots.size)
        assertTrue(slots.all { TimeOfDay.AFTERNOON.contains(it.start) })
    }

    @Test
    fun timeOfDayFromSpokenTime() {
        assertEquals(TimeOfDay.AFTERNOON, TimeOfDay.of(t(14))) // "2시에 보자" (오후 2시로 해석된 뒤)
        assertEquals(TimeOfDay.MORNING, TimeOfDay.of(t(10)))
        assertEquals(TimeOfDay.EVENING, TimeOfDay.of(t(19)))
    }
}
