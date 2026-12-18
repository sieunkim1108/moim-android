package com.moim.app.feature.timetable.domain

import com.moim.app.core.model.ScheduleSource
import com.moim.app.core.model.ScheduleType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime

class TimetableTest {

    private val timetable = Timetable(
        semester = Semester(2026, 2),
        endsOn = LocalDate.of(2026, 12, 21), // 월요일
        classes = listOf(
            TimetableClass("프로그래밍언어론", DayOfWeek.MONDAY, LocalTime.of(10, 30), LocalTime.of(11, 45), "프라임관104"),
            TimetableClass("머신러닝", DayOfWeek.TUESDAY, LocalTime.of(15, 0), LocalTime.of(16, 15)),
        ),
    )

    @Test
    fun classesStopAtEndOfSemester() {
        val list = timetable.toSchedules(LocalDate.of(2026, 12, 14), LocalDate.of(2027, 1, 31))
        assertEquals(
            listOf("2026-12-14T10:30", "2026-12-15T15:00", "2026-12-21T10:30"), // 12/22(화)부터는 없음
            list.map { it.startAt.toString() },
        )
        assertTrue(list.all { it.type == ScheduleType.CLASS && it.source == ScheduleSource.TIMETABLE })
        assertEquals(list.size, list.map { it.id }.toSet().size)
    }

    @Test
    fun noClassesBeforeSemesterStartsOrAfterItEnds() {
        assertEquals("2026-09-01", timetable.toSchedules(LocalDate.of(2026, 8, 1), LocalDate.of(2026, 9, 5)).single().startAt.toLocalDate().toString())
        assertTrue(timetable.toSchedules(LocalDate.of(2026, 12, 22), LocalDate.of(2027, 2, 20)).isEmpty())
    }

    @Test
    fun picksCurrentSemesterOrNextOneDuringVacation() {
        assertEquals(Semester(2026, 2), Semester.of(LocalDate.of(2026, 12, 18)))
        assertEquals(Semester(2027, 1), Semester.of(LocalDate.of(2026, 12, 28)))
        assertEquals(Semester(2027, 1), Semester.of(LocalDate.of(2027, 1, 10)))
        assertEquals(Semester(2027, 1), Semester.of(LocalDate.of(2027, 4, 1)))
        assertEquals(Semester(2027, 2), Semester.of(LocalDate.of(2027, 7, 15)))
    }

    @Test
    fun semesterIdRoundTrips() {
        assertEquals("2026-2", Semester(2026, 2).id)
        assertEquals(Semester(2026, 2), Semester.parse("2026-2"))
        assertNull(Semester.parse("2026"))
        assertNull(Semester.parse("2026-3"))
        assertEquals(LocalDate.of(2027, 2, 28), Semester(2026, 2).lastDay)
        assertEquals(LocalDate.of(2027, 8, 31), Semester(2027, 1).lastDay)
    }
}
