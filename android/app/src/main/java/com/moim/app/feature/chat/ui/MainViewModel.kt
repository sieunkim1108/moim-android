package com.moim.app.feature.chat.ui

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.moim.app.core.data.ScheduleRepository
import com.moim.app.core.model.Schedule
import com.moim.app.core.model.Visibility
import com.moim.app.feature.auth.domain.usecase.ObserveCurrentUserUseCase
import com.moim.app.feature.chat.domain.BotContext
import com.moim.app.feature.chat.domain.ChatBotRepository
import com.moim.app.feature.chat.domain.model.BotOutput
import com.moim.app.feature.chat.domain.model.BotTurn
import com.moim.app.feature.chat.domain.model.CardStatus
import com.moim.app.feature.chat.domain.model.ChatMessage
import com.moim.app.feature.chat.domain.model.PendingQuestion
import com.moim.app.feature.chat.domain.usecase.AddScheduleRemindersUseCase
import com.moim.app.feature.chat.domain.usecase.ApplyScheduleChangesUseCase
import com.moim.app.feature.chat.domain.usecase.RegisterDraftsUseCase
import com.moim.app.feature.chat.domain.usecase.SaveChatReminderUseCase
import com.moim.app.feature.chat.domain.usecase.SyncChatRemindersUseCase
import com.moim.app.feature.timetable.domain.Timetable
import com.moim.app.feature.timetable.domain.TimetableRepository
import com.moim.app.feature.timetable.domain.toSchedules
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.UUID
import javax.inject.Inject

/** 메인(눈송이 챗봇) 화면 상태 */
data class MainUiState(
    val today: LocalDate,
    val messages: List<ChatMessage> = emptyList(),
    val input: String = "",
    val isBotTyping: Boolean = false,
    val showRegisterError: Boolean = false,
    val showChangeError: Boolean = false,
)

/**
 * 메인 화면 ViewModel.
 * 흐름: 사용자 메시지 → 눈송이 응답(공감 + 확인 카드) → [등록하기] → 일정 저장 → 알림 제안
 */
@HiltViewModel
class MainViewModel @Inject constructor(
    private val chatBot: ChatBotRepository,
    private val registerDrafts: RegisterDraftsUseCase,
    private val saveChatReminder: SaveChatReminderUseCase,
    private val addScheduleReminders: AddScheduleRemindersUseCase,
    private val applyChanges: ApplyScheduleChangesUseCase,
    private val syncChatReminders: SyncChatRemindersUseCase,
    scheduleRepository: ScheduleRepository,
    timetableRepository: TimetableRepository,
    observeCurrentUser: ObserveCurrentUserUseCase,
    private val clock: Clock,
) : ViewModel() {

    private val currentUser = observeCurrentUser()

    // 내 일정 + 시간표 수업 (눈송이가 "오늘 일정 2개야"를 말할 때, 카드의 "시간이 겹쳐요" 경고에 사용)
    // 캘린더 화면은 ScheduleRepository만 보므로 수업이 뜨지 않는다
    val schedules: StateFlow<List<Schedule>> = combine(
        scheduleRepository.observeSchedules(),
        timetableRepository.observeTimetables().onStart { emit(emptyList()) }, // 시간표를 기다리느라 일정이 늦게 뜨지 않게
    ) { mine, timetables ->
        val today = LocalDate.now(clock)
        mine + timetables.flatMap { it.toSchedules(from = today, until = today.plusDays(CLASS_DAYS)) }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _uiState = MutableStateFlow(MainUiState(today = LocalDate.now(clock)))
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    /** 눈송이가 직전에 물어본 질문 (다음 메시지 해석에 사용) */
    private var pending: PendingQuestion? = null

    init {
        viewModelScope.launch {
            runBotTurn { chatBot.greet(context()) }
        }
    }

    fun onInputChange(text: String) {
        _uiState.update { it.copy(input = text) }
    }

    fun onSend() = sendText(_uiState.value.input)

    /** 빠른 답장 칩을 누르면 그 문장을 바로 보낸다 */
    fun onQuickReply(text: String) = sendText(text)

    private fun sendText(raw: String) {
        val text = raw.trim()
        if (text.isEmpty() || _uiState.value.isBotTyping) return
        appendMessage(ChatMessage.User(newId(), now(), text))
        _uiState.update { it.copy(input = "") }
        viewModelScope.launch {
            runBotTurn { chatBot.reply(text, context()) }
        }
    }

    /** [+] → 갤러리에서 사진을 고르면: 내 사진 말풍선을 붙이고 눈송이가 대답한다 */
    fun onPhotoPicked(uri: String) {
        if (_uiState.value.isBotTyping) return
        appendMessage(ChatMessage.UserPhoto(newId(), now(), uri))
        viewModelScope.launch {
            runBotTurn { chatBot.onPhotoReceived(context()) }
        }
    }

    /** 시간표 등록 시트에서 저장을 마치면 눈송이가 알려 준다 */
    fun onTimetableSaved(timetable: Timetable) {
        val count = timetable.classes.distinctBy { it.title }.size
        val end = "${timetable.endsOn.monthValue}/${timetable.endsOn.dayOfMonth}"
        appendMessage(
            ChatMessage.Bot(newId(), now(), "수업 ${count}과목 등록했어! $end 종강까지 모임 잡을 때 수업 시간은 피해서 추천해 줄게 💙"),
        )
    }

    /** 확인 카드 [등록하기] */
    fun onRegisterCard(cardId: String) {
        val card = findCard(cardId) ?: return
        if (card.status != CardStatus.PENDING) return
        updateCard(cardId, CardStatus.REGISTERING)
        viewModelScope.launch {
            // 기본값이 "그룹공개"면 고른 그룹이 없으니, 아무에게도 내용이 보이지 않게 비공개로 저장한다
            // (카드의 [수정]을 눌러 등록 시트에서 그룹을 고르면 그룹공개로 저장할 수 있다)
            val visibility = (currentUser.value?.defaultVisibility ?: Visibility.FRIENDS)
                .let { if (it == Visibility.GROUP) Visibility.PRIVATE else it }
            registerDrafts(card.drafts, visibility)
                .onSuccess {
                    updateCard(cardId, CardStatus.REGISTERED)
                    runBotTurn { chatBot.onSchedulesRegistered(card.drafts, context()) }
                }
                .onFailure { e ->
                    Log.w(TAG, "일정 등록 실패 (${card.drafts.size}개)", e) // Logcat에서 "moim"으로 검색하면 원인이 보인다
                    updateCard(cardId, CardStatus.PENDING)
                    _uiState.update { it.copy(showRegisterError = true) }
                }
        }
    }

    /** 카드의 [1시간][2시간]… 칩: 아직 등록 전인 일정들의 끝나는 시각을 바꾼다 (마감 일정은 그대로) */
    fun onCardDurationChange(cardId: String, minutes: Long) = _uiState.update { state ->
        state.copy(
            messages = state.messages.map { message ->
                if (message !is ChatMessage.ScheduleCard || message.id != cardId || message.status != CardStatus.PENDING) {
                    message
                } else {
                    message.copy(
                        drafts = message.drafts.map { d ->
                            val start = d.time
                            if (d.isDeadline || start == null) d else d.copy(endTime = start.plusMinutes(minutes))
                        },
                    )
                }
            },
        )
    }

    /** 확인 카드 [수정] */
    fun onEditCard(cardId: String) {
        if (findCard(cardId)?.status != CardStatus.PENDING) return
        updateCard(cardId, CardStatus.DISMISSED)
        viewModelScope.launch {
            runBotTurn { chatBot.onEditRequested(context()) }
        }
    }

    /** 수정·삭제 카드 [수정하기]/[삭제하기] */
    fun onApplyChangeCard(cardId: String) {
        val card = findChangeCard(cardId) ?: return
        if (card.status != CardStatus.PENDING) return
        updateCard(cardId, CardStatus.REGISTERING)
        viewModelScope.launch {
            applyChanges(card.changes)
                .onSuccess {
                    runCatching { syncChatReminders(card.changes) }
                    updateCard(cardId, CardStatus.REGISTERED)
                    runBotTurn { chatBot.onChangesApplied(card.changes, context()) }
                }
                .onFailure {
                    updateCard(cardId, CardStatus.PENDING)
                    _uiState.update { it.copy(showChangeError = true) }
                }
        }
    }

    /** 수정·삭제 카드 [취소]: 일정은 그대로 둔다 */
    fun onCancelChangeCard(cardId: String) {
        if (findChangeCard(cardId)?.status != CardStatus.PENDING) return
        updateCard(cardId, CardStatus.DISMISSED)
        viewModelScope.launch {
            runBotTurn { chatBot.onChangesCancelled(context()) }
        }
    }

    fun onChangeErrorShown() = _uiState.update { it.copy(showChangeError = false) }

    fun onRegisterErrorShown() = _uiState.update { it.copy(showRegisterError = false) }

    // ---------- 내부 ----------

    /** 눈송이 응답을 받아 채팅에 붙인다. 받는 동안 "생각 중" 표시 */
    private suspend fun runBotTurn(block: suspend () -> BotTurn) {
        _uiState.update { it.copy(isBotTyping = true) }
        val turn = runCatching { block() }.getOrElse {
            BotTurn(listOf(BotOutput.Text("앗, 잠깐 문제가 생겼어 😢 다시 말해줄래?")))
        }
        pending = turn.pending
        turn.reminder?.let { runCatching { saveChatReminder(it) } }
        turn.reminderDays?.let { addScheduleReminders(it) }
        turn.outputs.forEach { output ->
            val message = when (output) {
                is BotOutput.Text -> ChatMessage.Bot(newId(), now(), output.text, output.quickReplies)
                is BotOutput.ConfirmCard -> ChatMessage.ScheduleCard(newId(), now(), output.drafts)
                is BotOutput.ChangeCard -> ChatMessage.ChangeCard(newId(), now(), output.changes)
            }
            appendMessage(message)
        }
        _uiState.update { it.copy(isBotTyping = false) }
    }

    private fun context() = BotContext(
        user = currentUser.value,
        now = now(),
        pending = pending,
        schedules = schedules.value,
    )

    private fun appendMessage(message: ChatMessage) {
        _uiState.update { it.copy(messages = it.messages + message) }
    }

    private fun findCard(cardId: String): ChatMessage.ScheduleCard? =
        _uiState.value.messages.firstOrNull { it.id == cardId } as? ChatMessage.ScheduleCard

    private fun findChangeCard(cardId: String): ChatMessage.ChangeCard? =
        _uiState.value.messages.firstOrNull { it.id == cardId } as? ChatMessage.ChangeCard

    private fun updateCard(cardId: String, status: CardStatus) {
        _uiState.update { state ->
            state.copy(
                messages = state.messages.map { msg ->
                    when {
                        msg.id != cardId -> msg
                        msg is ChatMessage.ScheduleCard -> msg.copy(status = status)
                        msg is ChatMessage.ChangeCard -> msg.copy(status = status)
                        else -> msg
                    }
                },
            )
        }
    }

    private fun now(): LocalDateTime = LocalDateTime.now(clock)

    private fun newId() = UUID.randomUUID().toString()
}

private const val TAG = "moim"
private const val CLASS_DAYS = 60L // 눈송이에게 보내는 일정 기간(AiChatBotRepository.SCHEDULE_DAYS)과 같게
