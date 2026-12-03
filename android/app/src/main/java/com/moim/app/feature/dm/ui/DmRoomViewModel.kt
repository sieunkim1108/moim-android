package com.moim.app.feature.dm.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.moim.app.feature.dm.domain.model.ChatRoom
import com.moim.app.feature.dm.domain.model.RoomMessage
import com.moim.app.feature.dm.domain.usecase.MarkRoomReadUseCase
import com.moim.app.feature.dm.domain.DmRepository
import com.moim.app.feature.dm.domain.usecase.ObserveRoomUseCase
import com.moim.app.feature.dm.domain.usecase.RenameRoomUseCase
import com.moim.app.feature.dm.domain.usecase.SendRoomMessageUseCase
import com.moim.app.feature.dm.domain.usecase.SendRoomPhotoUseCase
import com.moim.app.feature.meetup.domain.MeetupIntentResult
import com.moim.app.feature.meetup.domain.model.MeetupVote
import com.moim.app.feature.meetup.domain.model.VoteOption
import com.moim.app.feature.meetup.domain.usecase.CancelMeetupVoteUseCase
import com.moim.app.feature.meetup.domain.usecase.CheckProposedTimeUseCase
import com.moim.app.feature.meetup.domain.usecase.ConfirmMeetupUseCase
import com.moim.app.feature.meetup.domain.usecase.ConfirmMeetupVoteUseCase
import com.moim.app.feature.meetup.domain.usecase.CreateMeetupVoteUseCase
import com.moim.app.feature.meetup.domain.usecase.ExplainedCandidate
import com.moim.app.feature.meetup.domain.usecase.ObserveMeetupVotesUseCase
import com.moim.app.feature.meetup.domain.usecase.ToggleMeetupVoteUseCase
import com.moim.app.feature.meetup.domain.usecase.ObserveMeetupMembersUseCase
import com.moim.app.feature.meetup.domain.TimeOfDay
import com.moim.app.feature.meetup.domain.usecase.RecommendMeetupUseCase
import com.moim.app.navigation.MoimRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import javax.inject.Inject

data class DmRoomUiState(
    val today: LocalDate,
    val room: ChatRoom? = null,
    val messages: List<RoomMessage> = emptyList(),
    val input: String = "",
    val suggestions: List<ExplainedCandidate>? = null, // null = 계산 중
    val selectedSuggestion: Int = 0,
    val proposal: ExplainedCandidate? = null, // "내일 7시 모이자"의 그 시간 + 가능 인원 (null = 계산 중)
    val isCreatingMeetup: Boolean = false,
    val meetupCreated: Boolean = false, // 제안 시간으로 모임을 만들었으면 버튼을 잠근다
    val votes: List<MeetupVote> = emptyList(), // 이 방의 투표들 (투표 카드가 meetupId로 찾아 쓴다)
    val isCreatingVote: Boolean = false,
    val isSendingPhoto: Boolean = false, // 사진 올리는 중 (+ 버튼 대신 로딩 표시)
    val message: RoomMessageEvent? = null, // 아래에 잠깐 띄울 안내
)

/** 채팅방 화면 아래에 잠깐 띄우는 안내 */
enum class RoomMessageEvent {
    VOTE_NOT_ENOUGH, VOTE_ALREADY_OPEN, VOTE_FAILED, VOTE_CONFIRMED, CONFIRM_FAILED,
    VOTE_CANCELLED, CANCEL_FAILED,
    RENAMED, RENAME_NOT_ALLOWED, RENAME_FAILED,
    PHOTO_FAILED,
    MEETUP_CREATED, MEETUP_CREATE_FAILED,
}

private data class RoomLocal(
    val input: String = "",
    val suggestions: List<ExplainedCandidate>? = null,
    val selectedSuggestion: Int = 0,
    val proposal: ExplainedCandidate? = null,
    val proposalAt: LocalDateTime? = null,
    val isCreatingMeetup: Boolean = false,
    val meetupCreated: Boolean = false,
    val isCreatingVote: Boolean = false,
    val isSendingPhoto: Boolean = false,
    val message: RoomMessageEvent? = null,
)

@HiltViewModel
class DmRoomViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    observeRoom: ObserveRoomUseCase,
    observeMembers: ObserveMeetupMembersUseCase,
    private val sendMessage: SendRoomMessageUseCase,
    private val sendPhoto: SendRoomPhotoUseCase,
    private val recommend: RecommendMeetupUseCase,
    private val checkProposedTime: CheckProposedTimeUseCase,
    private val confirmMeetup: ConfirmMeetupUseCase,
    observeVotes: ObserveMeetupVotesUseCase,
    private val createVote: CreateMeetupVoteUseCase,
    private val toggleVote: ToggleMeetupVoteUseCase,
    private val confirmVote: ConfirmMeetupVoteUseCase,
    private val cancelVote: CancelMeetupVoteUseCase,
    private val renameRoom: RenameRoomUseCase,
    markRead: MarkRoomReadUseCase,
    clock: Clock,
) : ViewModel() {

    val roomId: String = savedStateHandle.toRoute<MoimRoute.DmRoom>().roomId
    private val today = LocalDate.now(clock)
    private val local = MutableStateFlow(RoomLocal())

    /** 단체방에서 마지막으로 감지한 "모임 잡자" (AI가 알아낸 제목·기간 + 코드로 계산한 시간). 추천·제안 카드와 모임 제목에 쓴다 */
    private val meetupIntent = MutableStateFlow<MeetupIntentResult?>(null)

    val uiState: StateFlow<DmRoomUiState> = combine(
        observeRoom(roomId),
        observeRoom.messages(roomId),
        observeVotes(roomId),
        local,
    ) { room, messages, votes, l ->
        DmRoomUiState(
            today = today,
            room = room,
            messages = messages,
            input = l.input,
            suggestions = l.suggestions,
            selectedSuggestion = l.selectedSuggestion,
            proposal = l.proposal,
            isCreatingMeetup = l.isCreatingMeetup,
            meetupCreated = l.meetupCreated,
            votes = votes,
            isCreatingVote = l.isCreatingVote,
            isSendingPhoto = l.isSendingPhoto,
            message = l.message,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DmRoomUiState(today = today))

    init {
        viewModelScope.launch { markRead(roomId) }
        val members = observeMembers(roomId).distinctUntilChanged().shareIn(viewModelScope, SharingStarted.Eagerly, replay = 1)

        // 추천 카드: 참여자 일정이나 모임 기간(AI 감지)이 바뀌면 다시 계산 (알고리즘 → AI 설명)
        // 시간까지 말한 메시지("내일 7시 모이자")는 추천이 아니라 아래 제안 카드가 맡는다
        // 말한 시각이 있으면("2시에") 그 시간대(오후)에서, 없으면 기본(저녁)에서 고른다
        val period = meetupIntent.filter { it?.proposedAt == null }
            .map { it?.period to it?.timeHint?.let(TimeOfDay::of) }
            .distinctUntilChanged()
        combine(members, period) { m, p -> m to p }
            .onEach { (m, p) ->
                val (range, timeOfDay) = p
                // 새로 계산하는 동안 예전 추천(예: "다음 주" 결과)이 남아 보이지 않게 먼저 '계산 중'으로 비운다
                local.update { it.copy(suggestions = null) }
                val result = recommend(m, period = range, timeOfDay = timeOfDay ?: RecommendMeetupUseCase.DEFAULT_TIME_OF_DAY)
                local.update { it.copy(suggestions = result, selectedSuggestion = 0) }
            }
            .launchIn(viewModelScope)

        // 제안 카드: 말한 시간에 누가 되는지 계산
        val proposedAt = meetupIntent.map { it?.proposedAt }.distinctUntilChanged()
        combine(members, proposedAt) { m, at -> m to at }
            .onEach { (m, at) ->
                if (at == null) return@onEach
                if (at != local.value.proposalAt) {
                    local.update { it.copy(proposal = null, proposalAt = at, meetupCreated = false) }
                }
                // 만든 뒤에는 다시 계산하지 않는다 (방금 만든 모임이 바쁜 시간으로 잡혀 '0명 가능'이 되므로)
                if (local.value.meetupCreated) return@onEach
                val result = checkProposedTime(m, at)
                local.update { it.copy(proposal = result) }
            }
            .launchIn(viewModelScope)
    }

    fun onInputChange(text: String) = local.update { it.copy(input = text) }

    fun onSend() {
        val room = uiState.value.room ?: return
        val text = local.value.input
        if (text.isBlank()) return
        local.update { it.copy(input = "") }
        viewModelScope.launch {
            // 모임 얘기였으면 AI가 알아낸 제목·기간으로 추천을 다시 계산한다
            sendMessage(room, text).getOrNull()?.let { meetupIntent.value = it }
        }
    }

    /** [+] → 갤러리에서 사진을 고르면 호출된다. [uri]: 사진 선택기가 돌려준 content:// 주소 */
    fun onPhotoPicked(uri: String) {
        if (local.value.isSendingPhoto) return
        local.update { it.copy(isSendingPhoto = true) }
        viewModelScope.launch {
            val result = sendPhoto(roomId, uri)
            local.update {
                it.copy(isSendingPhoto = false, message = if (result.isFailure) RoomMessageEvent.PHOTO_FAILED else it.message)
            }
        }
    }

    fun onSuggestionSelect(index: Int) = local.update { it.copy(selectedSuggestion = index) }

    /** 제안 카드의 [이 시간으로 모임 만들기]: 기존 확정 흐름 그대로 (Supabase: confirm_meetup이 멤버 전원 캘린더에) */
    fun onCreateProposedMeetup() {
        val room = uiState.value.room ?: return
        val proposal = local.value.proposal ?: return
        if (local.value.isCreatingMeetup || local.value.meetupCreated) return
        local.update { it.copy(isCreatingMeetup = true) }
        viewModelScope.launch {
            val result = confirmMeetup(
                roomId = room.id,
                roomTitle = room.title,
                candidate = proposal.candidate,
                reason = proposal.reason,
                meetupTitle = meetupIntent.value?.title,
            )
            local.update {
                it.copy(
                    isCreatingMeetup = false,
                    meetupCreated = result.isSuccess,
                    message = if (result.isSuccess) RoomMessageEvent.MEETUP_CREATED else RoomMessageEvent.MEETUP_CREATE_FAILED,
                )
            }
        }
    }

    // ---------- 투표 ----------

    /** 추천 카드의 [투표 생성하기]: 지금 추천된 후보들로 투표를 연다 (카드는 실시간으로 방에 올라온다) */
    fun onMakeVote() {
        val room = uiState.value.room ?: return
        val suggestions = local.value.suggestions ?: return
        if (local.value.isCreatingVote) return
        if (uiState.value.votes.any { it.isOpen }) {
            local.update { it.copy(message = RoomMessageEvent.VOTE_ALREADY_OPEN) }
            return
        }
        local.update { it.copy(isCreatingVote = true) }
        viewModelScope.launch {
            val result = createVote(room.id, room.title, suggestions, meetupTitle = meetupIntent.value?.title)
            val event = result.exceptionOrNull()?.let {
                if (it is CreateMeetupVoteUseCase.NotEnoughOptions) RoomMessageEvent.VOTE_NOT_ENOUGH else RoomMessageEvent.VOTE_FAILED
            }
            local.update { it.copy(isCreatingVote = false, message = event) }
        }
    }

    /** 투표 카드의 후보 한 칸: 투표 ↔ 취소 */
    fun onToggleVote(vote: MeetupVote, option: VoteOption) {
        viewModelScope.launch {
            toggleVote(vote, option).onFailure { local.update { it.copy(message = RoomMessageEvent.VOTE_FAILED) } }
        }
    }

    /** 투표 카드의 [확정하기] (만든 사람만 보임): 표를 가장 많이 받은 시간으로 확정 */
    fun onConfirmVote(vote: MeetupVote) {
        viewModelScope.launch {
            confirmVote(vote)
                .onSuccess { local.update { it.copy(message = RoomMessageEvent.VOTE_CONFIRMED) } }
                .onFailure { local.update { it.copy(message = RoomMessageEvent.CONFIRM_FAILED) } }
        }
    }

    /** 투표 카드의 [투표 취소] (만든 사람만 보임) */
    fun onCancelVote(vote: MeetupVote) {
        viewModelScope.launch {
            cancelVote(vote)
                .onSuccess { local.update { it.copy(message = RoomMessageEvent.VOTE_CANCELLED) } }
                .onFailure { local.update { it.copy(message = RoomMessageEvent.CANCEL_FAILED) } }
        }
    }

    fun onMessageShown() = local.update { it.copy(message = null) }

    // ---------- 채팅방 이름 ----------

    /** 이름 바꾸기 창의 [저장]. 비우면 이름을 지워서 멤버 이름으로 보이게 한다 */
    fun onRename(name: String) {
        viewModelScope.launch {
            renameRoom(roomId, name)
                .onSuccess { local.update { it.copy(message = RoomMessageEvent.RENAMED) } }
                .onFailure { e ->
                    val event = if (e is DmRepository.RenameNotAllowed) RoomMessageEvent.RENAME_NOT_ALLOWED else RoomMessageEvent.RENAME_FAILED
                    local.update { it.copy(message = event) }
                }
        }
    }
}
