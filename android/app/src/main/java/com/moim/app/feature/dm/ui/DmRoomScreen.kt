package com.moim.app.feature.dm.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.EmojiEmotions
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.EventAvailable
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.moim.app.R
import com.moim.app.feature.dm.domain.model.ChatRoom
import com.moim.app.feature.dm.domain.model.RoomMember
import com.moim.app.feature.dm.domain.model.RoomMessage
import com.moim.app.feature.dm.domain.model.RoomType
import com.moim.app.feature.dm.ui.component.EmojiPanel
import com.moim.app.feature.dm.ui.component.MeetupSuggestionCard
import com.moim.app.feature.dm.ui.component.MeetupVoteCard
import com.moim.app.feature.meetup.domain.model.MeetupVote
import com.moim.app.feature.meetup.domain.model.VoteOption
import com.moim.app.ui.component.ProfileAvatar
import com.moim.app.ui.component.NunsongiAvatar
import com.moim.app.ui.component.ChatPhoto
import com.moim.app.ui.component.PhotoViewerDialog
import com.moim.app.ui.theme.MoimDimens
import com.moim.app.ui.theme.MoimTheme
import com.moim.app.ui.theme.Navy
import com.moim.app.ui.theme.NavyDeep
import com.moim.app.ui.theme.SecondaryContainer
import com.moim.app.ui.theme.SkyBlueLight
import com.moim.app.ui.theme.SurfaceContainer
import com.moim.app.ui.theme.TextPrimary
import com.moim.app.ui.theme.TextSecondary
import com.moim.app.ui.theme.White
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val TimeFormat = DateTimeFormatter.ofPattern("a h:mm", Locale.KOREAN)
private val DateChipFormat = DateTimeFormatter.ofPattern("yyyy년 M월 d일 EEEE", Locale.KOREAN)

@Composable
fun DmRoomRoute(
    onBack: () -> Unit,
    onMeetupClick: (roomId: String, date: LocalDate?) -> Unit,
    onProfileClick: () -> Unit,
    onCalendarClick: () -> Unit = {},
    viewModel: DmRoomViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    DmRoomScreen(
        uiState = uiState,
        onBack = onBack,
        onMeetupClick = { onMeetupClick(viewModel.roomId, null) },
        onViewMeetupDay = { date -> onMeetupClick(viewModel.roomId, date) },
        onProfileClick = onProfileClick,
        onCalendarClick = onCalendarClick,
        onInputChange = viewModel::onInputChange,
        onSend = viewModel::onSend,
        onSuggestionSelect = viewModel::onSuggestionSelect,
        onMakeVote = viewModel::onMakeVote,
        onCreateProposedMeetup = viewModel::onCreateProposedMeetup,
        onToggleVote = viewModel::onToggleVote,
        onConfirmVote = viewModel::onConfirmVote,
        onCancelVote = viewModel::onCancelVote,
        onMessageShown = viewModel::onMessageShown,
        onRename = viewModel::onRename,
        onPhotoPicked = viewModel::onPhotoPicked,
    )
}

/**
 * 9. 단체 채팅방 (Stitch: moim_단체채팅방)
 * 상단 [모임] 버튼 → 모임 일정 잡기. 모임 얘기가 나오면 눈송이가 추천 시간 카드를 띄운다.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DmRoomScreen(
    uiState: DmRoomUiState,
    onBack: () -> Unit,
    onMeetupClick: () -> Unit,
    onProfileClick: () -> Unit,
    onInputChange: (String) -> Unit,
    onSend: () -> Unit,
    onSuggestionSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    onMakeVote: () -> Unit = {},
    onCreateProposedMeetup: () -> Unit = {},
    onToggleVote: (MeetupVote, VoteOption) -> Unit = { _, _ -> },
    onConfirmVote: (MeetupVote) -> Unit = {},
    onCancelVote: (MeetupVote) -> Unit = {},
    onViewMeetupDay: (LocalDate?) -> Unit = { onMeetupClick() },
    onMessageShown: () -> Unit = {},
    onRename: (String) -> Unit = {},
    onPhotoPicked: (String) -> Unit = {},
    onCalendarClick: () -> Unit = {},
) {
    val room = uiState.room
    // [+] → 안드로이드 사진 선택기 (갤러리). 저장공간 권한이 필요 없다
    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) onPhotoPicked(uri.toString())
    }
    // 크게 보고 있는 사진 주소 (null = 닫힘)
    var viewingPhoto by rememberSaveable { mutableStateOf<String?>(null) }
    // 이름 바꾸기 창이 열려 있는지 (화면 안에서만 쓰는 상태)
    var showRename by rememberSaveable { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }

    // 투표 관련 안내 (보여 준 다음에 지운다)
    val messageText = uiState.message?.let {
        stringResource(
            when (it) {
                RoomMessageEvent.VOTE_NOT_ENOUGH -> R.string.vote_not_enough
                RoomMessageEvent.VOTE_ALREADY_OPEN -> R.string.vote_already_open
                RoomMessageEvent.VOTE_FAILED -> R.string.vote_failed
                RoomMessageEvent.VOTE_CONFIRMED -> R.string.vote_confirmed
                RoomMessageEvent.CONFIRM_FAILED -> R.string.vote_confirm_failed
                RoomMessageEvent.VOTE_CANCELLED -> R.string.vote_cancelled
                RoomMessageEvent.CANCEL_FAILED -> R.string.vote_cancel_failed
                RoomMessageEvent.RENAMED -> R.string.room_renamed
                RoomMessageEvent.RENAME_NOT_ALLOWED -> R.string.room_rename_not_allowed
                RoomMessageEvent.RENAME_FAILED -> R.string.room_rename_failed
                RoomMessageEvent.PHOTO_FAILED -> R.string.room_photo_failed
                RoomMessageEvent.MEETUP_CREATED -> R.string.vote_confirmed
                RoomMessageEvent.MEETUP_CREATE_FAILED -> R.string.meetup_confirm_failed
            },
        )
    }
    LaunchedEffect(uiState.message) {
        if (messageText != null) {
            snackbarHostState.showSnackbar(messageText)
            onMessageShown()
        }
    }

    // 이모지 판이 열려 있는지 (화면 안에서만 쓰는 상태라 ViewModel에 두지 않는다)
    var showEmoji by rememberSaveable { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current

    val listState = rememberLazyListState()
    val itemCount = uiState.messages.size + 1
    LaunchedEffect(itemCount) { listState.animateScrollToItem(itemCount - 1) }

    // 추천 카드가 여러 개면 마지막 것만 보여 준다 (예전 카드는 같은 내용이라)
    val lastSuggestionId = uiState.messages.lastOrNull { it is RoomMessage.MeetupSuggestion }?.id
    // 시간을 정한 제안 카드도 마지막 것만 (계산 결과는 ViewModel에 하나만 있다)
    val lastProposalId = uiState.messages.lastOrNull { it is RoomMessage.MeetupProposal }?.id

    viewingPhoto?.let { url -> PhotoViewerDialog(url, onDismiss = { viewingPhoto = null }) }

    if (showRename && room != null) {
        RenameRoomDialog(
            // 직접 정한 이름이 있을 때만 채워 둔다 (멤버 이름으로 보이는 방은 빈칸으로 시작)
            currentName = room.customName.orEmpty(),
            onDismiss = { showRename = false },
            onSave = { name ->
                showRename = false
                onRename(name)
            },
        )
    }

    Scaffold(
        modifier = modifier,
        containerColor = SkyBlueLight,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            CenterAlignedTopAppBar(
                navigationIcon = {
                    // 왼쪽 위: [←] [캘린더]. 캘린더를 누르면 내 캘린더 화면으로 바로 간다
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back), tint = TextPrimary)
                        }
                        IconButton(onClick = onCalendarClick) {
                            Icon(Icons.Outlined.CalendarMonth, contentDescription = stringResource(R.string.main_open_calendar), tint = Navy)
                        }
                    }
                },
                title = {
                    // 단체방은 제목을 누르면 이름 바꾸기 창 (연필 아이콘으로 누를 수 있다는 걸 알려 준다)
                    val canRename = room?.type == RoomType.GROUP
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = if (canRename) Modifier.clickable { showRename = true } else Modifier,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = room?.title.orEmpty(),
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = NavyDeep,
                            )
                            if (canRename) {
                                Spacer(Modifier.width(4.dp))
                                Icon(
                                    Icons.Outlined.Edit,
                                    contentDescription = stringResource(R.string.room_rename),
                                    tint = TextSecondary,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                        if (room != null) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(Navy),
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    stringResource(R.string.room_member_count, room.members.size),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = TextSecondary,
                                )
                            }
                        }
                    }
                },
                actions = {
                    // 모임 잡기: 단체방과 1:1 방 모두 (눈송이 방 제외)
                    if (room?.type?.canMeetup == true) {
                        Button(
                            onClick = onMeetupClick,
                            colors = ButtonDefaults.buttonColors(containerColor = Navy, contentColor = White),
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 14.dp),
                        ) {
                            Icon(Icons.Outlined.Groups, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.room_meetup_button), fontWeight = FontWeight.Bold)
                        }
                    }
                    IconButton(
                        onClick = onProfileClick,
                        colors = IconButtonDefaults.iconButtonColors(containerColor = Navy, contentColor = White),
                    ) {
                        Icon(Icons.Outlined.Person, contentDescription = stringResource(R.string.main_open_profile))
                    }
                },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = White),
            )
        },
        bottomBar = {
            Column(Modifier.imePadding()) {
                RoomInputBar(
                    text = uiState.input,
                    onTextChange = onInputChange,
                    onSend = onSend,
                    onAttach = {
                        pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                    isSendingPhoto = uiState.isSendingPhoto,
                    // 😊: 이모지 판 열기/닫기. 열 때는 입력칸 포커스를 풀어서 키보드를 내린다
                    // (그래야 입력칸을 다시 누르면 포커스가 생기면서 판이 닫힌다)
                    onEmoji = {
                        if (!showEmoji) focusManager.clearFocus()
                        showEmoji = !showEmoji
                    },
                    emojiOpen = showEmoji,
                    // 이모지 판 아래에 내비게이션 바 여백을 주므로 입력줄에서는 빼기
                    modifier = if (showEmoji) Modifier else Modifier.navigationBarsPadding(),
                )
                if (showEmoji) {
                    EmojiPanel(
                        onPick = { emoji -> onInputChange(uiState.input + emoji) },
                        modifier = Modifier.navigationBarsPadding(),
                    )
                }
            }
        },
    ) { innerPadding ->
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(MoimDimens.ScreenPadding),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item(key = "date") {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(SurfaceContainer)
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(Icons.Outlined.CalendarMonth, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(14.dp))
                        Text(uiState.today.format(DateChipFormat), style = MaterialTheme.typography.labelMedium, color = TextSecondary)
                    }
                }
            }
            items(uiState.messages.size, key = { uiState.messages[it].id }) { index ->
                when (val message = uiState.messages[index]) {
                    is RoomMessage.Text -> {
                        if (message.isMine) {
                            MyBubble(message.text, message.sentAt)
                        } else {
                            // 보낸 사람 사진은 방 멤버 목록에서 찾는다
                            val avatarUrl = room?.members?.firstOrNull { it.id == message.senderId }?.avatarUrl
                            OtherBubble(message.senderId, message.senderName, avatarUrl, message.text, message.sentAt)
                        }
                    }
                    is RoomMessage.Photo -> {
                        if (message.isMine) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                ChatPhoto(message.imageUrl, message.sentAt.format(TimeFormat), mine = true, onClick = { viewingPhoto = message.imageUrl })
                            }
                        } else {
                            val avatarUrl = room?.members?.firstOrNull { it.id == message.senderId }?.avatarUrl
                            Row {
                                ProfileAvatar(message.senderName, message.senderId, avatarUrl, size = 40.dp)
                                Spacer(Modifier.width(MoimDimens.SpaceSm))
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(message.senderName, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = TextPrimary)
                                    ChatPhoto(message.imageUrl, message.sentAt.format(TimeFormat), mine = false, onClick = { viewingPhoto = message.imageUrl })
                                }
                            }
                        }
                    }
                    is RoomMessage.Bot -> BotBubble(message.text, message.sentAt)
                    is RoomMessage.MeetupVote -> {
                        // 카드 내용(후보·표)은 투표 목록에서 meetupId로 찾는다. 아직 못 불러왔으면 잠깐 비워 둔다
                        uiState.votes.firstOrNull { it.id == message.meetupId }?.let { vote ->
                            MeetupVoteCard(
                                vote = vote,
                                members = room?.members.orEmpty(),
                                onToggle = { option -> onToggleVote(vote, option) },
                                onConfirm = { onConfirmVote(vote) },
                                onCancel = { onCancelVote(vote) },
                                modifier = Modifier.padding(start = 44.dp),
                            )
                        }
                    }
                    is RoomMessage.MeetupSuggestion -> {
                        if (message.id == lastSuggestionId) {
                            MeetupSuggestionCard(
                                memberCount = room?.members?.size ?: 0,
                                suggestions = uiState.suggestions,
                                selectedIndex = uiState.selectedSuggestion,
                                onSelect = onSuggestionSelect,
                                onMakeVote = onMakeVote, // 지금 추천된 후보들로 투표 열기
                                // 고른 후보의 날짜로 모임 화면을 연다 (예: 12/14 후보 → 12/14가 선택된 상태)
                                onViewCalendar = { onViewMeetupDay(uiState.suggestions?.getOrNull(uiState.selectedSuggestion)?.candidate?.date) },
                                modifier = Modifier.padding(start = 44.dp),
                            )
                        }
                    }
                    is RoomMessage.MeetupProposal -> {
                        if (message.id == lastProposalId) {
                            MeetupSuggestionCard(
                                memberCount = room?.members?.size ?: 0,
                                suggestions = uiState.proposal?.let { listOf(it) }, // null = 계산 중
                                selectedIndex = 0,
                                onSelect = {},
                                onMakeVote = onCreateProposedMeetup, // 이 시간으로 모임 만들기 (멤버 전원 캘린더)
                                onViewCalendar = { onViewMeetupDay(uiState.proposal?.candidate?.date) }, // 그날의 다른 시간은 모임 화면에서
                                title = stringResource(R.string.room_proposal_title),
                                primaryLabel = stringResource(
                                    if (uiState.meetupCreated) R.string.room_proposal_created else R.string.room_proposal_create,
                                ),
                                primaryIcon = Icons.Outlined.EventAvailable,
                                primaryEnabled = uiState.proposal != null && !uiState.isCreatingMeetup && !uiState.meetupCreated,
                                modifier = Modifier.padding(start = 44.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OtherBubble(senderId: String, name: String, avatarUrl: String?, text: String, sentAt: LocalDateTime) {
    Row {
        ProfileAvatar(name, senderId, avatarUrl, size = 40.dp)
        Spacer(Modifier.width(MoimDimens.SpaceSm))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(name, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = TextPrimary)
            BubbleWithTime(text, sentAt, mine = false)
        }
    }
}

@Composable
private fun BotBubble(text: String, sentAt: LocalDateTime) {
    Row {
        NunsongiAvatar(size = 40.dp)
        Spacer(Modifier.width(MoimDimens.SpaceSm))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.main_bot_name), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = TextPrimary)
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(SecondaryContainer)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = Navy, modifier = Modifier.size(12.dp))
                    Text(stringResource(R.string.room_bot_badge), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = Navy)
                }
            }
            BubbleWithTime(text, sentAt, mine = false)
        }
    }
}

@Composable
private fun MyBubble(text: String, sentAt: LocalDateTime) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        BubbleWithTime(text, sentAt, mine = true)
    }
}

@Composable
private fun BubbleWithTime(text: String, sentAt: LocalDateTime, mine: Boolean) {
    Row(verticalAlignment = Alignment.Bottom) {
        if (mine) {
            Text(sentAt.format(TimeFormat), style = MaterialTheme.typography.labelSmall, color = TextSecondary)
            Spacer(Modifier.width(6.dp))
        }
        Surface(
            color = if (mine) Navy else White,
            shape = RoundedCornerShape(
                topStart = if (mine) 22.dp else 6.dp,
                topEnd = if (mine) 6.dp else 22.dp,
                bottomEnd = 22.dp,
                bottomStart = 22.dp,
            ),
            shadowElevation = if (mine) 0.dp else 1.dp,
            modifier = Modifier.widthIn(max = 260.dp),
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodyLarge,
                color = if (mine) White else TextPrimary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }
        if (!mine) {
            Spacer(Modifier.width(6.dp))
            Text(sentAt.format(TimeFormat), style = MaterialTheme.typography.labelSmall, color = TextSecondary)
        }
    }
}

/** [+] [메시지 입력... 😊] [▶] */
@Composable
private fun RoomInputBar(
    text: String,
    onTextChange: (String) -> Unit,
    onSend: () -> Unit,
    onAttach: () -> Unit,
    onEmoji: () -> Unit,
    modifier: Modifier = Modifier,
    emojiOpen: Boolean = false,
    isSendingPhoto: Boolean = false,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(SkyBlueLight)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MoimDimens.SpaceSm),
    ) {
        IconButton(
            onClick = onAttach,
            enabled = !isSendingPhoto,
            colors = IconButtonDefaults.iconButtonColors(
                containerColor = White,
                contentColor = TextSecondary,
                disabledContainerColor = White,
            ),
            modifier = Modifier.size(48.dp),
        ) {
            // 사진을 올리는 동안은 + 대신 빙글빙글
            if (isSendingPhoto) {
                CircularProgressIndicator(color = Navy, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
            } else {
                Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.room_attach))
            }
        }
        Row(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 52.dp)
                .clip(CircleShape)
                .background(White)
                .padding(start = 20.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f)) {
                if (text.isEmpty()) {
                    Text(stringResource(R.string.room_input_placeholder), style = MaterialTheme.typography.bodyLarge, color = TextSecondary)
                }
                BasicTextField(
                    value = text,
                    onValueChange = onTextChange,
                    maxLines = 4,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = TextPrimary),
                    cursorBrush = SolidColor(Navy),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { onSend() }),
                    modifier = Modifier
                        .fillMaxWidth()
                        // 입력칸을 누르면 키보드가 올라오니까 이모지 판은 닫는다
                        .onFocusChanged { if (it.isFocused && emojiOpen) onEmoji() },
                )
            }
            IconButton(onClick = onEmoji) {
                Icon(
                    Icons.Outlined.EmojiEmotions,
                    contentDescription = stringResource(R.string.room_emoji),
                    tint = if (emojiOpen) Navy else TextSecondary, // 열려 있으면 파란색
                )
            }
        }
        IconButton(
            onClick = onSend,
            enabled = text.isNotBlank(),
            colors = IconButtonDefaults.iconButtonColors(
                containerColor = Navy,
                contentColor = White,
                disabledContainerColor = Navy.copy(alpha = 0.4f),
                disabledContentColor = White,
            ),
            modifier = Modifier.size(52.dp),
        ) { Icon(Icons.AutoMirrored.Filled.Send, contentDescription = stringResource(R.string.main_send)) }
    }
}

@Preview(showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun DmRoomScreenPreview() {
    val now = LocalDateTime.of(2026, 11, 2, 14, 15)
    MoimTheme {
        DmRoomScreen(
            uiState = DmRoomUiState(
                today = LocalDate.of(2026, 11, 2),
                room = ChatRoom(
                    "r", RoomType.GROUP, "SW 모바일 팀플방",
                    members = listOf(RoomMember("me", "나", true), RoomMember("a", "김시은"), RoomMember("b", "박지원")),
                    lastMessage = "", lastAt = now,
                ),
                messages = listOf(
                    RoomMessage.Text("1", now, "a", "시은", "이번 달에 한번 놀자!! 🌸", false),
                    RoomMessage.Text("2", now.plusMinutes(1), "b", "지원", "좋아 언제 돼?", false),
                    RoomMessage.Text("3", now.plusMinutes(3), "me", "나", "나 시험 끝나고 아무 때나!", true),
                    RoomMessage.Bot("4", now.plusMinutes(3), "내가 셋 일정 비교해 볼게! 👀"),
                    RoomMessage.MeetupSuggestion("5", now.plusMinutes(3)),
                    RoomMessage.Photo("6", now.plusMinutes(4), "a", "시은", null, false),
                    RoomMessage.Photo("7", now.plusMinutes(5), "me", "나", null, true),
                ),
                suggestions = emptyList(),
            ),
            onBack = {},
            onMeetupClick = {},
            onProfileClick = {},
            onInputChange = {},
            onSend = {},
            onSuggestionSelect = {},
        )
    }
}

/** 채팅방 이름 바꾸기 창. 비우고 저장하면 멤버 이름으로 보인다 */
@Composable
private fun RenameRoomDialog(currentName: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf(currentName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.room_rename)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(30) },
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.new_room_name_placeholder)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(stringResource(R.string.room_rename_hint), style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            }
        },
        confirmButton = { TextButton(onClick = { onSave(text) }) { Text(stringResource(R.string.room_rename_save), color = Navy) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel), color = TextSecondary) } },
    )
}
