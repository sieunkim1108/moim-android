package com.moim.app.feature.timetable.data

import com.moim.app.feature.timetable.domain.Timetable
import com.moim.app.feature.timetable.domain.TimetableRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

/** 메모리에만 저장하는 목업 시간표 저장소 (앱을 끄면 초기화) */
@Singleton
class FakeTimetableRepository @Inject constructor() : TimetableRepository {
    private val timetables = MutableStateFlow<List<Timetable>>(emptyList())

    override fun observeTimetables(): Flow<List<Timetable>> = timetables.asStateFlow()

    override suspend fun replace(timetable: Timetable): Result<Unit> {
        timetables.update { list -> list.filterNot { it.semester == timetable.semester } + timetable }
        return Result.success(Unit)
    }
}
