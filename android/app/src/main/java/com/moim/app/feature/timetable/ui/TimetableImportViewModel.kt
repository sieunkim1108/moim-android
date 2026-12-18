package com.moim.app.feature.timetable.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.moim.app.feature.timetable.data.TimetableReader
import com.moim.app.feature.timetable.data.TimetableReading
import com.moim.app.feature.timetable.domain.Semester
import com.moim.app.feature.timetable.domain.Timetable
import com.moim.app.feature.timetable.domain.TimetableClass
import com.moim.app.feature.timetable.domain.TimetableRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.LocalDate
import javax.inject.Inject

enum class ImportStep { READING, READY, NOT_TIMETABLE, SERVER_ERROR }

/** 시간표 등록 시트 상태 */
data class TimetableImportUiState(
    val today: LocalDate,
    val step: ImportStep = ImportStep.READING,
    val classes: List<TimetableClass> = emptyList(),
    val semester: Semester = Semester.of(today),
    val endsOn: LocalDate? = null, // 종강일. 사용자가 고르기 전에는 null
    val isSaving: Boolean = false,
    val saveFailed: Boolean = false,
) {
    val semesters: List<Semester> get() = Semester.of(today).let { listOf(it, it.next()) }

    /** 종강일로 고를 수 있는 날: 오늘(아직 시작 전인 학기면 개강일)부터 다음 학기 전날까지 */
    val endRange: ClosedRange<LocalDate> get() = maxOf(today, semester.startsOn)..semester.lastDay

    val canSave: Boolean get() = step == ImportStep.READY && classes.isNotEmpty() && endsOn != null && !isSaving
}

/** 흐름: 사진 읽기 → 사용자가 수업·학기·종강일 확인 → [등록하기] → 저장 */
@HiltViewModel
class TimetableImportViewModel @Inject constructor(
    private val reader: TimetableReader,
    private val repository: TimetableRepository,
    private val clock: Clock,
) : ViewModel() {

    private val _uiState = MutableStateFlow(TimetableImportUiState(today = LocalDate.now(clock)))
    val uiState: StateFlow<TimetableImportUiState> = _uiState.asStateFlow()

    private var photo: String? = null
    private var reading: Job? = null

    /** 시트가 열릴 때. 화면을 돌려서 다시 불린 것이면 읽던 것을 이어 간다 */
    fun onOpen(photoUri: String) {
        if (photo == photoUri) return
        photo = photoUri
        onRetry()
    }

    fun onRetry() {
        val uri = photo ?: return
        reading?.cancel()
        _uiState.value = TimetableImportUiState(today = LocalDate.now(clock))
        reading = viewModelScope.launch {
            val result = reader.read(uri)
            _uiState.update {
                when (result) {
                    is TimetableReading.Success -> it.copy(step = ImportStep.READY, classes = result.classes)
                    TimetableReading.NotTimetable -> it.copy(step = ImportStep.NOT_TIMETABLE)
                    TimetableReading.ServerError -> it.copy(step = ImportStep.SERVER_ERROR)
                }
            }
        }
    }

    /** 시트를 닫으면 처음 상태로 (같은 사진을 다시 열면 새로 읽는다) */
    fun onClose() {
        reading?.cancel()
        photo = null
    }

    fun onRemove(classes: List<TimetableClass>) = _uiState.update { it.copy(classes = it.classes - classes.toSet()) }

    /** 학기를 바꾸면 종강일은 다시 고른다 */
    fun onSemesterSelect(semester: Semester) = _uiState.update {
        if (it.semester == semester) it else it.copy(semester = semester, endsOn = null)
    }

    fun onEndDateSelect(date: LocalDate) = _uiState.update { if (date in it.endRange) it.copy(endsOn = date) else it }

    fun onSave(onSaved: (Timetable) -> Unit) {
        val state = _uiState.value
        val endsOn = state.endsOn
        if (!state.canSave || endsOn == null) return
        val timetable = Timetable(state.semester, endsOn, state.classes)
        _uiState.update { it.copy(isSaving = true, saveFailed = false) }
        viewModelScope.launch {
            repository.replace(timetable)
                .onSuccess { onSaved(timetable) }
                .onFailure { _uiState.update { it.copy(isSaving = false, saveFailed = true) } }
        }
    }
}
