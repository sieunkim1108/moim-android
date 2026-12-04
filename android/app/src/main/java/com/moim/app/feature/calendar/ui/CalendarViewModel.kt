package com.moim.app.feature.calendar.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.moim.app.core.model.Friend
import com.moim.app.core.model.ReminderChoices
import com.moim.app.core.model.Schedule
import com.moim.app.core.model.ScheduleOverlap
import com.moim.app.core.model.ScheduleType
import com.moim.app.core.model.ShareGroup
import com.moim.app.core.model.Visibility
import com.moim.app.feature.auth.domain.usecase.ObserveCurrentUserUseCase
import com.moim.app.feature.calendar.domain.usecase.AddScheduleUseCase
import com.moim.app.feature.calendar.domain.usecase.DeleteScheduleUseCase
import com.moim.app.feature.calendar.domain.usecase.NewSchedule
import com.moim.app.feature.calendar.domain.usecase.ObserveFriendsUseCase
import com.moim.app.feature.calendar.domain.usecase.ObserveSchedulesByDateUseCase
import com.moim.app.feature.calendar.domain.usecase.ObserveShareGroupsUseCase
import com.moim.app.feature.calendar.domain.usecase.UpdateScheduleUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import javax.inject.Inject

/** 일정 등록·수정 바텀시트 입력값 */
data class AddScheduleForm(
    val editing: Schedule? = null, // null이면 새 일정, 있으면 이 일정을 수정
    val title: String = "",
    val type: ScheduleType = ScheduleType.APPOINTMENT,
    val date: LocalDate,
    val time: LocalTime = LocalTime.of(14, 0),
    val durationMinutes: Long = 60, // 소요 시간 (과제는 마감이라 안 씀)
    val location: String = "",
    val reminderDays: Set<Int> = setOf(1),
    val reminderTouched: Boolean = false, // 사용자가 알림 칩을 직접 눌렀으면 true → 유형을 바꿔도 그대로 둔다
    val visibility: Visibility = Visibility.FRIENDS,
    val sharedRoomIds: Set<String> = emptySet(), // 그룹공개일 때 고른 단체방
    val showTitleError: Boolean = false,
    val showGroupError: Boolean = false,
    val isSaving: Boolean = false,
) {
    val isEditing: Boolean get() = editing != null

    /** 알림 시점 칩: 모든 유형에서 당일/1일/3일/7일 전 (프로필 알림 설정과 같은 선택지) */
    val reminderOptions: List<Int> get() = ReminderChoices.all

    /** 과제는 마감 시각만 있어서 소요 시간 칸을 숨긴다 */
    val hasDuration: Boolean get() = type != ScheduleType.ASSIGNMENT
}

/** 캘린더 화면 상태 */
data class CalendarUiState(
    val today: LocalDate,
    val selectedDate: LocalDate,
    val visibleMonth: YearMonth,
    val myName: String = "",
    val myAvatarUrl: String? = null,
    val friends: List<Friend> = emptyList(),
    val shareGroups: List<ShareGroup> = emptyList(), // 그룹공개 때 고를 단체방
    val selectedFriendId: String? = null, // null이면 내 캘린더
    val isEditMode: Boolean = false,
    val schedulesByDate: Map<LocalDate, List<Schedule>> = emptyMap(),
    val form: AddScheduleForm? = null, // null이면 바텀시트 닫힘
    val message: CalendarMessage? = null,
) {
    val selectedSchedules: List<Schedule> get() = schedulesByDate[selectedDate].orEmpty()

    /** 바텀시트에서 고른 시간과 겹치는 내 일정 (과제 마감은 시간을 차지하지 않아 검사 안 함) */
    val formConflicts: List<Schedule>
        get() {
            val f = form ?: return emptyList()
            if (selectedFriendId != null || !f.hasDuration) return emptyList()
            val start = f.date.atTime(f.time)
            return ScheduleOverlap.find(start, start.plusMinutes(f.durationMinutes), schedulesByDate.values.flatten(), excludeId = f.editing?.id)
        }
    val selectedFriend: Friend? get() = friends.firstOrNull { it.id == selectedFriendId }
    val isMyCalendar: Boolean get() = selectedFriendId == null
}

/** 화면 아래 잠깐 뜨는 안내 */
enum class CalendarMessage { SAVED, UPDATED, SAVE_FAILED, DELETED }

/** 화면 쪽에서만 바뀌는 상태 (일정 목록 제외) */
private data class LocalState(
    val selectedDate: LocalDate,
    val visibleMonth: YearMonth,
    val selectedFriendId: String? = null,
    val isEditMode: Boolean = false,
    val form: AddScheduleForm? = null,
    val message: CalendarMessage? = null,
)

@HiltViewModel
class CalendarViewModel @Inject constructor(
    observeSchedulesByDate: ObserveSchedulesByDateUseCase,
    observeFriends: ObserveFriendsUseCase,
    observeCurrentUser: ObserveCurrentUserUseCase,
    observeShareGroups: ObserveShareGroupsUseCase,
    private val addSchedule: AddScheduleUseCase,
    private val deleteSchedule: DeleteScheduleUseCase,
    private val updateSchedule: UpdateScheduleUseCase,
    clock: Clock,
) : ViewModel() {

    private val today = LocalDate.now(clock)
    private val currentUser = observeCurrentUser()

    private val local = MutableStateFlow(LocalState(selectedDate = today, visibleMonth = YearMonth.from(today)))

    // 고른 사람(나/친구)이 바뀌면 그 사람의 일정으로 갈아탄다
    @OptIn(ExperimentalCoroutinesApi::class)
    private val schedulesByDate = local
        .map { it.selectedFriendId }
        .distinctUntilChanged()
        .flatMapLatest { ownerId -> observeSchedulesByDate(ownerId) }

    // 일정 목록(저장소)과 화면 상태를 합쳐 하나의 UiState로 만든다
    val uiState: StateFlow<CalendarUiState> = combine(
        local,
        schedulesByDate,
        observeFriends(),
        currentUser,
        observeShareGroups(),
    ) { l, byDate, friends, user, groups ->
        CalendarUiState(
            today = today,
            selectedDate = l.selectedDate,
            visibleMonth = l.visibleMonth,
            myName = user?.name.orEmpty(),
            myAvatarUrl = user?.avatarUrl,
            friends = friends,
            shareGroups = groups,
            selectedFriendId = l.selectedFriendId,
            isEditMode = l.isEditMode,
            schedulesByDate = byDate,
            form = l.form,
            message = l.message,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = CalendarUiState(today = today, selectedDate = today, visibleMonth = YearMonth.from(today)),
    )

    // ---------- 달력 ----------

    fun onDateSelect(date: LocalDate) = local.update {
        it.copy(selectedDate = date, visibleMonth = YearMonth.from(date))
    }

    /** 프로필 줄: null = 나, 아니면 친구 id. 친구 캘린더는 보기만 가능 */
    fun onOwnerSelect(friendId: String?) = local.update { it.copy(selectedFriendId = friendId, isEditMode = false) }

    /** [수정] ↔ [완료]: 수정 모드에서는 카드마다 연필(수정)·휴지통(삭제) 버튼이 보인다 */
    fun onToggleEditMode() = local.update { it.copy(isEditMode = !it.isEditMode) }

    fun onPrevMonth() = moveMonth(-1)

    fun onNextMonth() = moveMonth(1)

    /** 달을 옮기면 선택 날짜도 그 달의 같은 날(없으면 말일)로 옮긴다 */
    private fun moveMonth(delta: Long) = local.update {
        val month = it.visibleMonth.plusMonths(delta)
        val day = minOf(it.selectedDate.dayOfMonth, month.lengthOfMonth())
        it.copy(visibleMonth = month, selectedDate = month.atDay(day))
    }

    fun onDeleteSchedule(id: String) {
        viewModelScope.launch {
            if (local.value.selectedFriendId != null) return@launch // 친구 일정은 지울 수 없음
            deleteSchedule(id).onSuccess { local.update { it.copy(message = CalendarMessage.DELETED) } }
        }
    }

    fun onMessageShown() = local.update { it.copy(message = null) }

    // ---------- 새 일정 등록 ----------

    fun onAddClick() = local.update {
        if (it.selectedFriendId != null) return@update it
        it.copy(
            form = AddScheduleForm(
                date = it.selectedDate,
                reminderDays = profileReminders(ScheduleType.APPOINTMENT), // 프로필 맞춤 알림이 기본값
                visibility = currentUser.value?.defaultVisibility ?: Visibility.FRIENDS,
            ),
        )
    }

    // ---------- 일정 수정 ----------

    /** 수정 모드에서 카드의 연필 버튼: 기존 값이 채워진 바텀시트를 연다 */
    fun onEditSchedule(schedule: Schedule) = local.update {
        if (it.selectedFriendId != null) return@update it // 친구 일정은 수정 불가
        it.copy(
            form = AddScheduleForm(
                editing = schedule,
                title = schedule.title,
                type = schedule.type,
                date = schedule.startAt.toLocalDate(),
                time = schedule.startAt.toLocalTime(),
                durationMinutes = java.time.Duration.between(schedule.startAt, schedule.endAt).toMinutes()
                    .takeIf { !schedule.isDeadline && it > 0 } ?: 60L,
                location = schedule.location.orEmpty(),
                reminderDays = schedule.reminderDaysBefore.toSet(),
                reminderTouched = true, // 수정할 때는 저장된 알림을 그대로
                visibility = schedule.visibility,
                sharedRoomIds = schedule.sharedRoomIds,
            ),
        )
    }

    fun onFormDismiss() = local.update { it.copy(form = null) }

    fun onTitleChange(text: String) = updateForm { it.copy(title = text, showTitleError = false) }

    /** 유형을 바꾸면, 알림을 직접 고치지 않았을 때만 그 유형의 프로필 맞춤 알림으로 바꿔 준다 */
    fun onTypeSelect(type: ScheduleType) = updateForm {
        if (it.reminderTouched) it.copy(type = type) else it.copy(type = type, reminderDays = profileReminders(type))
    }

    /** 프로필 > 맞춤 알림 설정에서 고른 값 (기타·수업은 프로필 설정이 없어서 비움) */
    private fun profileReminders(type: ScheduleType): Set<Int> {
        val prefs = currentUser.value?.notificationPrefs ?: return setOf(1)
        return when (type) {
            ScheduleType.EXAM -> prefs.examDays
            ScheduleType.ASSIGNMENT -> prefs.assignmentDays
            ScheduleType.APPOINTMENT, ScheduleType.MEETUP -> prefs.appointmentDays
            ScheduleType.CLASS, ScheduleType.ETC -> emptySet()
        }
    }

    fun onDateChange(date: LocalDate) = updateForm { it.copy(date = date) }

    fun onTimeChange(time: LocalTime) = updateForm { it.copy(time = time) }

    /** 소요 시간 칩(30분·1·2·3시간) 또는 [직접]에서 끝나는 시간을 골랐을 때 */
    fun onDurationChange(minutes: Long) = updateForm { it.copy(durationMinutes = minutes) }

    fun onLocationChange(text: String) = updateForm { it.copy(location = text) }

    /** 알림 시점은 여러 개 고를 수 있다 (누를 때마다 켜고 끔) */
    fun onReminderToggle(days: Int) = updateForm {
        it.copy(
            reminderDays = if (days in it.reminderDays) it.reminderDays - days else it.reminderDays + days,
            reminderTouched = true,
        )
    }

    fun onVisibilitySelect(visibility: Visibility) = updateForm { it.copy(visibility = visibility, showGroupError = false) }

    /** 그룹공개: 그룹 칩은 여러 개 고를 수 있다 */
    fun onGroupToggle(roomId: String) = updateForm {
        val ids = if (roomId in it.sharedRoomIds) it.sharedRoomIds - roomId else it.sharedRoomIds + roomId
        it.copy(sharedRoomIds = ids, showGroupError = false)
    }

    fun onSave() {
        val form = local.value.form ?: return
        if (form.isSaving) return
        if (form.title.isBlank()) {
            updateForm { it.copy(showTitleError = true) }
            return
        }
        if (form.visibility == Visibility.GROUP && form.sharedRoomIds.isEmpty()) {
            updateForm { it.copy(showGroupError = true) }
            return
        }
        updateForm { it.copy(isSaving = true) }
        val input = NewSchedule(
            title = form.title,
            type = form.type,
            startAt = form.date.atTime(form.time),
            durationMinutes = form.durationMinutes.takeIf { form.hasDuration },
            location = form.location,
            reminderDaysBefore = form.reminderDays.toList(),
            visibility = form.visibility,
            sharedRoomIds = form.sharedRoomIds,
        )
        viewModelScope.launch {
            val result = form.editing?.let { updateSchedule(it, input) } ?: addSchedule(input)
            result.onSuccess {
                // 저장한 날짜로 이동해서 바로 보이게
                local.update {
                    it.copy(
                        form = null,
                        isEditMode = false,
                        selectedDate = form.date,
                        visibleMonth = YearMonth.from(form.date),
                        message = if (form.isEditing) CalendarMessage.UPDATED else CalendarMessage.SAVED,
                    )
                }
            }.onFailure {
                updateForm { it.copy(isSaving = false) }
                local.update { it.copy(message = CalendarMessage.SAVE_FAILED) }
            }
        }
    }

    private fun updateForm(block: (AddScheduleForm) -> AddScheduleForm) = local.update { state ->
        state.copy(form = state.form?.let(block))
    }
}
