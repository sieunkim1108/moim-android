package com.moim.app.feature.meetup.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.moim.app.core.model.Availability
import com.moim.app.feature.calendar.domain.CalendarMath
import com.moim.app.feature.dm.domain.model.ChatRoom
import com.moim.app.feature.dm.domain.usecase.ObserveRoomUseCase
import com.moim.app.feature.meetup.domain.MeetupScheduler
import com.moim.app.feature.meetup.domain.TimeOfDay
import com.moim.app.feature.meetup.domain.model.MeetupMember
import com.moim.app.feature.meetup.domain.model.TimeRange
import com.moim.app.feature.meetup.domain.usecase.ConfirmMeetupUseCase
import java.time.LocalTime
import com.moim.app.feature.meetup.domain.usecase.CheckProposedTimeUseCase
import com.moim.app.feature.meetup.domain.usecase.CreateMeetupVoteUseCase
import com.moim.app.feature.meetup.domain.usecase.ExplainedCandidate
import com.moim.app.feature.meetup.domain.usecase.ObserveMeetupMembersUseCase
import com.moim.app.feature.meetup.domain.usecase.RecommendMeetupUseCase
import com.moim.app.navigation.MoimRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth
import javax.inject.Inject

enum class MeetupMessage { CONFIRM_FAILED, VOTE_FAILED }

data class MeetupUiState(
    val today: LocalDate,
    val room: ChatRoom? = null,
    val members: List<MeetupMember> = emptyList(),
    val visibleMonth: YearMonth,
    val selectedDate: LocalDate,
    val availability: Map<LocalDate, Availability> = emptyMap(),
    val recommendations: List<ExplainedCandidate>? = null, // null = 계산 중
    val recommendDate: LocalDate? = null, // null = 2주 전체에서 추천, 아니면 그날 안에서 추천
    val customOptions: List<ExplainedCandidate> = emptyList(), // [직접 시간 정하기]로 추가한 시간 (최대 2개)
    val timeOfDay: TimeOfDay = RecommendMeetupUseCase.DEFAULT_TIME_OF_DAY, // 시간대 칩
    val selectedRecommendation: Int = 0,
    val durationMinutes: Long = RecommendMeetupUseCase.DEFAULT_DURATION_MINUTES, // 희망 소요시간 (슬라이더)
    val isConfirming: Boolean = false, // 확정 또는 투표 만드는 중
    val confirmed: Boolean = false, // true면 화면이 채팅방으로 돌아간다
    val message: MeetupMessage? = null,
) {
    /** 화면에 보이는 후보 = 추천 + 직접 고른 시간 (추천 계산 중이면 null) */
    val options: List<ExplainedCandidate>? get() = recommendations?.let { it + customOptions }

    /** 후보가 2개 이상이어야 투표를 만들 수 있다 (1개면 바로 확정만 가능) */
    val canVote: Boolean get() = (options?.size ?: 0) >= CreateMeetupVoteUseCase.MIN_OPTIONS

    /** 선택한 날 전원이 비는 시간대 */
    val commonFree: List<TimeRange> get() = MeetupScheduler.commonFreeRanges(members, selectedDate)

    /** 선택한 날 희망 소요시간 기준 최대 가능 인원 */
    val bestCountOnSelected: Int
        get() = MeetupScheduler.bestSlotOn(members, selectedDate, durationMinutes)?.availableCount ?: 0

    /** "추천" 소요시간 = 선택한 날 전원 가능 시간대 중 가장 긴 것 (30분 단위, 30분~4시간). 없으면 null */
    val recommendedMinutes: Long? get() = MeetupScheduler.recommendedDuration(commonFree)

    val availabilityCounts: Map<Availability, Int> get() = availability.values.groupingBy { it }.eachCount()
}

private data class MeetupLocal(
    val visibleMonth: YearMonth,
    val selectedDate: LocalDate,
    val dateChosenByUser: Boolean = false,
    val recommendDate: LocalDate? = null, // 달력에서 직접 누른 날 (추천 기준)
    val customOptions: List<ExplainedCandidate> = emptyList(),
    val timeOfDay: TimeOfDay = RecommendMeetupUseCase.DEFAULT_TIME_OF_DAY,
    val recommendations: List<ExplainedCandidate>? = null,
    val selectedRecommendation: Int = 0,
    val durationMinutes: Long = RecommendMeetupUseCase.DEFAULT_DURATION_MINUTES,
    val isConfirming: Boolean = false,
    val confirmed: Boolean = false,
    val message: MeetupMessage? = null,
)

@OptIn(ExperimentalCoroutinesApi::class) // mapLatest
@HiltViewModel
class MeetupViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    observeRoom: ObserveRoomUseCase,
    observeMembers: ObserveMeetupMembersUseCase,
    private val recommend: RecommendMeetupUseCase,
    private val confirmMeetup: ConfirmMeetupUseCase,
    private val checkTime: CheckProposedTimeUseCase,
    private val createVote: CreateMeetupVoteUseCase,
    clock: Clock,
) : ViewModel() {

    private val route = savedStateHandle.toRoute<MoimRoute.Meetup>()
    private val roomId = route.roomId
    private val today = LocalDate.now(clock)

    /** 채팅방 카드에서 날짜를 넘겨받았으면 그날을 고른 상태로 시작 (그날 안에서 추천) */
    private val startDate: LocalDate? = route.date
        ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        ?.takeIf { !it.isBefore(today) }

    private val local = MutableStateFlow(
        startDate?.let {
            MeetupLocal(YearMonth.from(it), it, dateChosenByUser = true, recommendDate = it)
        } ?: MeetupLocal(YearMonth.from(today), today),
    )
    private val members = observeMembers(roomId).distinctUntilChanged()

    val uiState: StateFlow<MeetupUiState> = combine(observeRoom(roomId), members, local) { room, m, l ->
        MeetupUiState(
            today = today,
            room = room,
            members = m,
            visibleMonth = l.visibleMonth,
            selectedDate = l.selectedDate,
            availability = CalendarMath.monthGrid(l.visibleMonth).associateWith { date ->
                MeetupScheduler.dayAvailability(m, date, l.durationMinutes, today, l.timeOfDay)
            },
            recommendations = l.recommendations,
            recommendDate = l.recommendDate,
            customOptions = l.customOptions,
            timeOfDay = l.timeOfDay,
            selectedRecommendation = l.selectedRecommendation,
            durationMinutes = l.durationMinutes,
            isConfirming = l.isConfirming,
            confirmed = l.confirmed,
            message = l.message,
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        MeetupUiState(today = today, visibleMonth = YearMonth.from(today), selectedDate = today),
    )

    init {
        // 추천 시간: 알고리즘이 고르고 AI가 설명. 처음엔 1순위 날짜를 달력에서 선택해 둔다.
        // 멤버 일정, 희망 소요시간, 달력에서 고른 날이 바뀌면 다시 계산한다
        val duration = local.map { it.durationMinutes }.distinctUntilChanged()
        val recommendDate = local.map { it.recommendDate }.distinctUntilChanged()
        val timeOfDay = local.map { it.timeOfDay }.distinctUntilChanged()
        combine(members, duration, recommendDate, timeOfDay) { m, d, date, tod -> RecommendInput(m, d, date, tod) }
            .mapLatest { recommend(it.members, durationMinutes = it.duration, onDate = it.date, timeOfDay = it.timeOfDay) }.onEach { result ->
            local.update { l ->
                val first = result.firstOrNull()?.candidate?.date
                if (!l.dateChosenByUser && first != null) {
                    l.copy(recommendations = result, selectedRecommendation = 0, selectedDate = first, visibleMonth = YearMonth.from(first))
                } else {
                    l.copy(recommendations = result, selectedRecommendation = 0)
                }
            }
        }.launchIn(viewModelScope)
    }

    /** 달력에서 날짜를 누르면 그날 안에서 다시 추천한다 */
    fun onDateSelect(date: LocalDate) = local.update {
        if (it.recommendDate == date) return@update it.copy(selectedDate = date, visibleMonth = YearMonth.from(date))
        it.copy(
            selectedDate = date,
            visibleMonth = YearMonth.from(date),
            dateChosenByUser = true,
            recommendDate = date,
            recommendations = null, // 계산 중 표시
            customOptions = emptyList(), // 다른 날로 바꾸면 직접 고른 시간은 지운다
        )
    }

    /**
     * [직접 시간 정하기]: 달력에서 고른 날의 [time]부터 희망 소요시간만큼.
     * 그 시간에 누가 되는지 계산해서 후보 목록 끝에 붙이고 바로 선택한다 (최대 2개, 같은 시각이면 바꿔 끼움).
     */
    fun onCustomTimePick(time: LocalTime) {
        val state = uiState.value
        if (state.members.isEmpty()) return
        val at = state.selectedDate.atTime(time)
        viewModelScope.launch {
            val option = checkTime(state.members, at, state.durationMinutes)
            local.update { l ->
                val others = l.customOptions.filterNot { it.candidate.date == option.candidate.date && it.candidate.start == option.candidate.start }
                val custom = (others + option).takeLast(MAX_CUSTOM)
                l.copy(customOptions = custom, selectedRecommendation = l.recommendations.orEmpty().size + custom.lastIndex)
            }
        }
    }

    /** 시간대 칩 (저녁/오후/오전): 바꾸면 그 시간대에서 다시 추천하고 달력 색도 바뀐다 */
    fun onTimeOfDaySelect(timeOfDay: TimeOfDay) = local.update {
        if (it.timeOfDay == timeOfDay) it else it.copy(timeOfDay = timeOfDay, recommendations = null)
    }

    /** [2주 전체에서 추천 보기] — 날짜 기준을 풀고 처음처럼 추천 */
    fun onShowAllRecommendations() = local.update {
        if (it.recommendDate == null) return@update it // 이미 전체 추천 (다시 계산할 게 없음)
        it.copy(recommendDate = null, dateChosenByUser = false, recommendations = null)
    }

    /** 희망 소요시간 슬라이더 (30분 단위) */
    fun onDurationChange(minutes: Long) = local.update {
        val snapped = MeetupScheduler.snapDuration(minutes)
        // 길이가 바뀌면 직접 고른 시간의 끝 시각도 달라지니 지운다
        if (snapped == it.durationMinutes) it else it.copy(durationMinutes = snapped, recommendations = null, customOptions = emptyList())
    }

    fun onPrevMonth() = local.update { it.copy(visibleMonth = it.visibleMonth.minusMonths(1)) }

    fun onNextMonth() = local.update { it.copy(visibleMonth = it.visibleMonth.plusMonths(1)) }

    /** 추천을 고르면 달력·타임라인도 그 날짜로 이동 */
    fun onRecommendationSelect(index: Int) = local.update { l ->
        val options = l.recommendations.orEmpty() + l.customOptions
        val date = options.getOrNull(index)?.candidate?.date ?: return@update l
        l.copy(selectedRecommendation = index, selectedDate = date, visibleMonth = YearMonth.from(date), dateChosenByUser = true)
    }

    /** [이 시간으로 모임 만들기] — 사용자가 눌렀을 때만 캘린더에 저장 */
    fun onConfirm() {
        val state = uiState.value
        val room = state.room ?: return
        val picked = state.options?.getOrNull(state.selectedRecommendation) ?: return
        if (state.isConfirming) return
        local.update { it.copy(isConfirming = true) }
        viewModelScope.launch {
            confirmMeetup(room.id, room.title, picked.candidate, picked.reason)
                .onSuccess { local.update { it.copy(isConfirming = false, confirmed = true) } }
                .onFailure { local.update { it.copy(isConfirming = false, message = MeetupMessage.CONFIRM_FAILED) } }
        }
    }

    /**
     * [투표 올리기] — 추천 후보 여러 개(최대 3개)로 채팅방에 투표 카드를 올린다.
     * 성공하면 confirmed = true → 기존과 똑같이 채팅방으로 돌아가고, 거기서 투표 카드가 보인다.
     */
    fun onCreateVote() {
        val state = uiState.value
        val room = state.room ?: return
        val candidates = state.options ?: return
        if (!state.canVote || state.isConfirming) return
        local.update { it.copy(isConfirming = true) }
        viewModelScope.launch {
            createVote(room.id, room.title, candidates)
                .onSuccess { local.update { it.copy(isConfirming = false, confirmed = true) } }
                .onFailure { local.update { it.copy(isConfirming = false, message = MeetupMessage.VOTE_FAILED) } }
        }
    }

    fun onNavigatedBack() = local.update { it.copy(confirmed = false) }

    fun onMessageShown() = local.update { it.copy(message = null) }
}

/** 추천을 다시 계산할 때 필요한 값 묶음 */
private data class RecommendInput(
    val members: List<MeetupMember>,
    val duration: Long,
    val date: LocalDate?,
    val timeOfDay: TimeOfDay,
)

/** 직접 고른 시간은 2개까지 (추천 3개 + 2개 = 투표 후보 최대 5개) */
private const val MAX_CUSTOM = 2
