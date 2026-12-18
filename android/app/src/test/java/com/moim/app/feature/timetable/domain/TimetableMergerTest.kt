package com.moim.app.feature.timetable.domain

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.DayOfWeek.MONDAY
import java.time.DayOfWeek.THURSDAY
import java.time.DayOfWeek.TUESDAY
import java.time.DayOfWeek.WEDNESDAY
import java.time.LocalTime

class TimetableMergerTest {

    private fun read(title: String, day: java.time.DayOfWeek, start: String, end: String, room: String? = null) =
        TimetableClass(title, day, LocalTime.parse(start), LocalTime.parse(end), room)

    @Test
    fun keepsTitleFromAiAndTimeFromPixels() {
        val result = TimetableMerger.merge(
            listOf(read("운영체제", TUESDAY, "13:15", "14:45", "명신관413"), read("머신러닝", THURSDAY, "15:00", "16:30")),
            listOf(GridBlock(1, 270, 345), GridBlock(3, 360, 435)),
        )
        assertEquals(
            listOf(read("운영체제", TUESDAY, "13:30", "14:45", "명신관413"), read("머신러닝", THURSDAY, "15:00", "16:15")),
            result,
        )
    }

    @Test
    fun findsTopHourWhenTableStartsAtEight() {
        val result = TimetableMerger.merge(listOf(read("채플", WEDNESDAY, "08:00", "09:00")), listOf(GridBlock(2, 0, 50)))
        assertEquals(listOf(read("채플", WEDNESDAY, "08:00", "08:50")), result)
    }

    @Test
    fun fixesWrongDayAndAddsMissedBlock() {
        val result = TimetableMerger.merge(
            listOf(read("빅데이터처리", MONDAY, "15:00", "16:15"), read("머신러닝", WEDNESDAY, "10:30", "11:45")), // 머신러닝은 사실 화요일
            listOf(GridBlock(0, 360, 435), GridBlock(1, 90, 165), GridBlock(3, 270, 345)),
        )
        assertEquals(
            listOf(
                read("빅데이터처리", MONDAY, "15:00", "16:15"),
                read("머신러닝", TUESDAY, "10:30", "11:45"),
                read(TimetableMerger.UNKNOWN_TITLE, THURSDAY, "13:30", "14:45"),
            ),
            result,
        )
    }

    @Test
    fun usesAiResultWhenGridIsMissingOrWrong() {
        val ai = listOf(read("운영체제", TUESDAY, "13:30", "14:45"), read("머신러닝", TUESDAY, "15:00", "16:15"))
        assertEquals(ai, TimetableMerger.merge(ai, emptyList()))
        assertEquals(ai, TimetableMerger.merge(ai, listOf(GridBlock(1, 0, 30)))) // 시각이 크게 어긋남
    }
}
