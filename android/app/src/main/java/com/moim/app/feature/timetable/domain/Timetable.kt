package com.moim.app.feature.timetable.domain

import com.moim.app.core.model.Schedule
import com.moim.app.core.model.ScheduleSource
import com.moim.app.core.model.ScheduleType
import com.moim.app.core.model.Visibility
import com.moim.app.feature.calendar.domain.AcademicCalendar
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.TemporalAdjusters

/** 매주 같은 요일·시간에 있는 수업 한 칸 */
data class TimetableClass(
    val title: String,
    val day: DayOfWeek,
    val start: LocalTime,
    val end: LocalTime,
    val location: String? = null,
)

/** 한 학기 시간표. [endsOn](종강일)까지만 수업이 있는 것으로 본다 */
data class Timetable(
    val semester: Semester,
    val endsOn: LocalDate,
    val classes: List<TimetableClass>,
)

/** 학기. 종강일은 학교·과목마다 달라서 사용자가 직접 입력한다 */
data class Semester(val year: Int, val term: Int) {
    /** DB에 저장하는 이름. 예: 2026-2 */
    val id: String get() = "$year-$term"

    val startsOn: LocalDate get() = LocalDate.of(year, if (term == 1) 3 else 9, 1)

    /** 종강일로 고를 수 있는 마지막 날 (다음 학기가 시작하기 전날) */
    val lastDay: LocalDate get() = next().startsOn.minusDays(1)

    fun next(): Semester = if (term == 1) Semester(year, 2) else Semester(year + 1, 1)

    companion object {
        /** 오늘이 학기 중이면 이번 학기, 방학이면 다가오는 학기 */
        fun of(today: LocalDate): Semester {
            AcademicCalendar.weekOf(today)?.let { return Semester(today.year, it.semester) }
            return when {
                today.monthValue < 3 -> Semester(today.year, 1)
                today.monthValue < 9 -> Semester(today.year, 2)
                else -> Semester(today.year + 1, 1)
            }
        }

        fun parse(id: String): Semester? {
            val (year, term) = id.split("-").map { it.toIntOrNull() }.takeIf { it.size == 2 } ?: return null
            return if (year != null && (term == 1 || term == 2)) Semester(year, term) else null
        }
    }
}

/** [from]부터 [until]까지의 수업을 날짜가 있는 일정으로 펼친다 (저장하지 않고, 눈송이와 겹침 경고에만 쓴다) */
fun Timetable.toSchedules(from: LocalDate, until: LocalDate): List<Schedule> {
    val first = maxOf(from, semester.startsOn)
    val last = minOf(until, endsOn)
    return classes.flatMap { c ->
        generateSequence(first.with(TemporalAdjusters.nextOrSame(c.day))) { it.plusWeeks(1) }
            .takeWhile { !it.isAfter(last) }
            .map { date ->
                Schedule(
                    id = "class-${c.day.value}-${c.start}-$date",
                    title = c.title,
                    type = ScheduleType.CLASS,
                    startAt = date.atTime(c.start),
                    endAt = date.atTime(c.end),
                    visibility = Visibility.PRIVATE,
                    source = ScheduleSource.TIMETABLE,
                    location = c.location,
                )
            }
    }.sortedBy { it.startAt }
}

/** 사진을 보냈을 때 눈송이가 띄우는 빠른 답장. 누르면 시간표 등록 시트가 열린다 */
const val TIMETABLE_REPLY = "시간표로 등록"
