package com.moim.app.feature.timetable.data

import android.util.Log
import com.moim.app.feature.timetable.domain.Semester
import com.moim.app.feature.timetable.domain.Timetable
import com.moim.app.feature.timetable.domain.TimetableClass
import com.moim.app.feature.timetable.domain.TimetableRepository
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.onStart
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Supabase timetable_classes 테이블을 쓰는 시간표 저장소.
 * RLS 정책상 내 수업만 보인다. 친구에게는 모임 조율 함수(room_busy_blocks)가 '[수업]'으로만 내보낸다.
 */
@Singleton
class SupabaseTimetableRepository @Inject constructor(
    private val supabase: SupabaseClient,
) : TimetableRepository {

    private val cache = MutableStateFlow<List<Timetable>>(emptyList())

    override fun observeTimetables(): Flow<List<Timetable>> = cache.onStart { refresh() }

    /** replace_timetable 함수: 지우고 새로 넣기를 한 번에 (중간에 실패하면 예전 시간표가 그대로 남는다) */
    override suspend fun replace(timetable: Timetable): Result<Unit> = runCatching {
        supabase.postgrest.rpc(
            "replace_timetable",
            buildJsonObject {
                put("p_semester", timetable.semester.id)
                put("p_starts_on", timetable.semester.startsOn.toString())
                put("p_ends_on", timetable.endsOn.toString())
                put(
                    "p_classes",
                    buildJsonArray {
                        timetable.classes.forEach { c ->
                            add(
                                buildJsonObject {
                                    put("title", c.title)
                                    put("day_of_week", c.day.value)
                                    put("start_time", c.start.toString())
                                    put("end_time", c.end.toString())
                                    put("location", c.location)
                                },
                            )
                        }
                    },
                )
            },
        )
        refresh()
    }.onFailure { Log.e(TAG, "시간표 저장 실패", it) }

    private suspend fun refresh() {
        runCatching { supabase.from("timetable_classes").select().decodeList<ClassRow>().toTimetables() }
            .onSuccess { cache.value = it }
            .onFailure { Log.w(TAG, "시간표 불러오기 실패", it) }
    }

    private companion object {
        const val TAG = "MoimTimetable"
    }
}

@Serializable
private data class ClassRow(
    val semester: String,
    val title: String,
    @SerialName("day_of_week") val dayOfWeek: Int,
    @SerialName("start_time") val startTime: String,
    @SerialName("end_time") val endTime: String,
    val location: String? = null,
    @SerialName("ends_on") val endsOn: String,
)

private fun List<ClassRow>.toTimetables(): List<Timetable> =
    groupBy { it.semester to it.endsOn }.mapNotNull { (key, rows) ->
        val semester = Semester.parse(key.first) ?: return@mapNotNull null
        Timetable(
            semester = semester,
            endsOn = LocalDate.parse(key.second),
            classes = rows.map {
                TimetableClass(it.title, DayOfWeek.of(it.dayOfWeek), LocalTime.parse(it.startTime), LocalTime.parse(it.endTime), it.location)
            },
        )
    }
