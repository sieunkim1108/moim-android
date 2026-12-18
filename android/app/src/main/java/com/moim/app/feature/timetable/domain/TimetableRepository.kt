package com.moim.app.feature.timetable.domain

import kotlinx.coroutines.flow.Flow

/**
 * 수업 시간표 저장소. 약속·일정(ScheduleRepository)과 따로 둔다.
 * → 캘린더와 알림은 ScheduleRepository만 보므로 수업이 뜨지 않는다.
 */
interface TimetableRepository {
    /** 내 시간표들 (학기마다 하나) */
    fun observeTimetables(): Flow<List<Timetable>>

    /** 같은 학기 시간표가 있으면 통째로 바꾼다 */
    suspend fun replace(timetable: Timetable): Result<Unit>
}
