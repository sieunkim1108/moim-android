package com.moim.app.core.model

import com.moim.app.ui.component.overlapText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class ScheduleOverlapTest {

    private fun at(h: Int, m: Int = 0) = LocalDateTime.of(2026, 12, 10, h, m)

    // 기존 일정: 오후 2~3시 팀플 회의
    private val meeting = Schedule("m", "팀플 회의", ScheduleType.APPOINTMENT, at(14), at(15))

    @Test
    fun partlyOverlapping_isConflict() {
        // 2시 30분~3시 30분 → 회의와 30분 겹침
        assertEquals(listOf(meeting), ScheduleOverlap.find(at(14, 30), at(15, 30), listOf(meeting)))
    }

    @Test
    fun touchingEdges_isNotConflict() {
        // 3~4시는 회의가 끝나자마자 시작 → 겹치지 않음
        assertTrue(ScheduleOverlap.find(at(15), at(16), listOf(meeting)).isEmpty())
        assertTrue(ScheduleOverlap.find(at(13), at(14), listOf(meeting)).isEmpty())
    }

    @Test
    fun deadlinesAndAllDay_areIgnored() {
        val deadline = Schedule("d", "과제 마감", ScheduleType.ASSIGNMENT, at(14, 30), at(14, 30), isDeadline = true)
        val allDay = Schedule("a", "축제", ScheduleType.APPOINTMENT, at(0), at(23, 59), allDay = true)
        assertTrue(ScheduleOverlap.find(at(14), at(15), listOf(deadline, allDay)).isEmpty())
        // 새로 넣는 쪽이 마감(시작=끝)이어도 검사 안 함
        assertTrue(ScheduleOverlap.find(at(14, 30), at(14, 30), listOf(meeting)).isEmpty())
    }

    @Test
    fun scheduleBeingEdited_isNotConflictWithItself() {
        // 회의를 2시 30분~3시 30분으로 옮기는 중 → 원래 자기 자신과는 겹친다고 하면 안 됨
        val moved = meeting.copy(startAt = at(14, 30), endAt = at(15, 30))
        assertTrue(ScheduleOverlap.find(moved, listOf(meeting)).isEmpty())
    }

    @Test
    fun duplicatedMultiDayEntries_areCountedOnce_andSortedByStart() {
        val lunch = Schedule("l", "점심 약속", ScheduleType.APPOINTMENT, at(12), at(14, 30))
        val result = ScheduleOverlap.find(at(13), at(16), listOf(meeting, lunch, meeting))
        assertEquals(listOf("l", "m"), result.map { it.id })
    }

    @Test
    fun warningText() {
        assertEquals("'팀플 회의'(오후 2:00~3:00) 일정과 시간이 겹쳐요", overlapText(listOf(meeting)))
        val lunch = Schedule("l", "점심 약속", ScheduleType.APPOINTMENT, at(12), at(14, 30))
        assertEquals("'점심 약속'(오후 12:00~2:30) 외 1개 일정과 시간이 겹쳐요", overlapText(listOf(lunch, meeting)))
    }
}
