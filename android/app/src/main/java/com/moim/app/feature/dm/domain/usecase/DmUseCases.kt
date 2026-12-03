package com.moim.app.feature.dm.domain.usecase

import com.moim.app.core.data.FriendRepository
import com.moim.app.core.image.PhotoCompressor
import com.moim.app.core.model.Friend
import com.moim.app.core.model.givenName
import com.moim.app.feature.dm.domain.DmRepository
import com.moim.app.feature.dm.domain.model.ChatRoom
import com.moim.app.feature.dm.domain.model.RoomMessage
import com.moim.app.feature.dm.domain.model.RoomType
import com.moim.app.feature.meetup.domain.MeetupIntentDetector
import com.moim.app.feature.meetup.domain.MeetupIntentResult
import com.moim.app.feature.meetup.domain.MeetupTimeParser
import kotlinx.coroutines.flow.Flow
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import javax.inject.Inject

class ObserveRoomsUseCase @Inject constructor(private val repository: DmRepository) {
    operator fun invoke(): Flow<List<ChatRoom>> = repository.observeRooms()
}

class ObserveRoomUseCase @Inject constructor(private val repository: DmRepository) {
    operator fun invoke(roomId: String): Flow<ChatRoom?> = repository.observeRoom(roomId)
    fun messages(roomId: String): Flow<List<RoomMessage>> = repository.observeMessages(roomId)
}

class MarkRoomReadUseCase @Inject constructor(private val repository: DmRepository) {
    suspend operator fun invoke(roomId: String) = repository.markRead(roomId)
}

/**
 * 채팅방(단체방·1:1)에 글 보내기.
 * 모임 잡자는 말이면 눈송이가 일정 비교를 제안한다.
 * 판단은 MeetupIntentDetector: AI 서버(/meetup/intent, Claude Haiku), 서버가 없거나 실패하면 키워드.
 * - "만나자", "다음 주에 회의 하자" → 추천 시간 카드 (MeetupSuggestion)
 * - "내일 7시 모이자", "내일 3시에 모임 있어" → 그 시간 확인 카드 (MeetupProposal) → [이 시간으로 모임 만들기]
 * 제안 카드는 보낸 사람 화면에만 보인다 (서버에 저장 안 함) → 1:1 대화에 끼어들어도 상대에게 부담이 없다.
 * 돌려주는 값: 모임 얘기였으면 AI가 알아낸 제목·기간 + 코드로 계산한 시간, 아니면 null
 */
class SendRoomMessageUseCase @Inject constructor(
    private val repository: DmRepository,
    private val detector: MeetupIntentDetector,
    private val clock: Clock,
) {
    suspend operator fun invoke(room: ChatRoom, text: String): Result<MeetupIntentResult?> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return Result.success(null)
        // 글은 먼저 보내고(AI 판단을 기다리지 않게), 그다음 모임 얘기인지 본다
        val sent = repository.sendMessage(room.id, trimmed)
        if (sent.isFailure || !room.type.canMeetup) return sent.map { null }

        val now = LocalDateTime.now(clock)
        val detected = detector.detect(trimmed, now.toLocalDate()) ?: return Result.success(null)
        // 날짜·시간은 코드로 다시 계산 ("내일 7시" → 내일 19:00)
        val intent = MeetupTimeParser.apply(detected, trimmed, now)
        val count = room.members.size
        val messages = when (val at = intent.proposedAt) {
            // 시간까지 말했으면: 추천 대신 그 시간에 누가 되는지 확인 → [이 시간으로 모임 만들기]
            null -> listOf(
                RoomMessage.Bot(newId(), now, "${periodText(intent, now.toLocalDate())}${count}명 ${intent.title?.let { "'$it' " }.orEmpty()}일정 비교해 볼게! 👀"),
                RoomMessage.MeetupSuggestion(newId(), now),
            )
            else -> listOf(
                RoomMessage.Bot(newId(), now, "좋아, ${at.format(PROPOSAL_FORMAT)}${intent.title?.let { " '$it'" }.orEmpty()}! ${count}명 일정 확인해 볼게 👀"),
                RoomMessage.MeetupProposal(newId(), now),
            )
        }
        repository.postBotMessages(room.id, messages)
        return Result.success(intent)
    }

    private fun newId() = UUID.randomUUID().toString()

    /** 알아들은 기간을 먼저 말해 준다 (잘못 알아들었으면 바로 보이게): "12/14(월)~12/20(일) 중에서 " / "12/5(토)에 " */
    private fun periodText(intent: MeetupIntentResult, today: LocalDate): String {
        // 이미 지난 기간이면 추천은 기본(오늘부터 2주)으로 돌아가니 기간을 말하지 않는다
        val period = intent.period?.takeIf { !it.endInclusive.isBefore(today) } ?: return "내가 "
        val from = maxOf(period.start, today)
        val start = from.format(DAY_FORMAT)
        return if (from == period.endInclusive) "${start}에 " else "${start}~${period.endInclusive.format(DAY_FORMAT)} 중에서 "
    }

    private companion object {
        val PROPOSAL_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("M/d(E) a h:mm", Locale.KOREAN)
        val DAY_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("M/d(E)", Locale.KOREAN)
    }
}

/**
 * 채팅방에 사진 보내기.
 * 갤러리에서 고른 사진을 작게 줄인 뒤(긴 쪽 1280px JPEG) 저장소로 올린다.
 * 눈송이 1:1 방(메인 채팅)은 여기로 오지 않는다.
 */
class SendRoomPhotoUseCase @Inject constructor(
    private val repository: DmRepository,
    private val compressor: PhotoCompressor,
) {
    suspend operator fun invoke(roomId: String, photoUri: String): Result<Unit> {
        val jpeg = runCatching { compressor.toChatJpeg(photoUri) }.getOrElse { return Result.failure(it) }
        return repository.sendPhoto(roomId, jpeg)
    }
}

/** 단체방에 초대할 수 있는 사람 = 내 친구 (RLS도 친구만 초대 가능) */
class ObserveInvitableFriendsUseCase @Inject constructor(private val friendRepository: FriendRepository) {
    operator fun invoke(): Flow<List<Friend>> = friendRepository.observeFriends()
}

/**
 * 채팅방 만들기.
 * - 친구를 한 명 이상 골라야 한다
 * - 친구 한 명 + 이름 없음 → 1:1 방. 그 친구와 1:1 방이 이미 있으면 새로 만들지 않고 그 방으로 간다
 *   (이름을 직접 정했으면 둘이어도 단체방으로 만든다: "발표 준비방" 같은 용도)
 * - 방 이름을 비워 두면 이름 없이 만든다 → 보는 사람마다 "나를 뺀 멤버 이름"으로 보인다
 *   (예전에는 만든 사람 기준으로 "채원"처럼 저장해서, 채원 화면에도 "채원"이 떴다)
 */
class CreateGroupRoomUseCase @Inject constructor(private val repository: DmRepository) {
    suspend operator fun invoke(name: String, friends: List<Friend>): Result<String> {
        val invitees = friends.distinctBy { it.id }
        if (invitees.isEmpty()) return Result.failure(IllegalArgumentException("no friends selected"))
        val title = name.trim().take(MAX_NAME_LENGTH).ifEmpty { null }
        if (invitees.size == 1 && title == null) {
            val friend = invitees.single()
            repository.findDirectRoom(friend.id)?.let { return Result.success(it) }
            return repository.createGroupRoom(null, invitees, isGroup = false)
        }
        return repository.createGroupRoom(title, invitees)
    }

    companion object {
        const val MAX_NAME_LENGTH = 30

        /** 이름을 비워 두면 (내 화면에서) 이렇게 보인다는 안내용. 한 명이면 그 사람 이름 그대로 */
        fun defaultName(friends: List<Friend>): String {
            if (friends.size == 1) return friends.single().name
            val joined = friends.joinToString(", ") { it.givenName }
            return if (joined.length <= MAX_NAME_LENGTH) joined else joined.take(MAX_NAME_LENGTH - 1) + "…"
        }
    }
}

/**
 * 채팅방 이름 바꾸기 (단체방만).
 * 앞뒤 공백을 지우고 최대 30자. 비우면 이름을 지운다 → 보는 사람마다 멤버 이름으로 보인다.
 */
class RenameRoomUseCase @Inject constructor(private val repository: DmRepository) {
    suspend operator fun invoke(roomId: String, name: String): Result<Unit> {
        val cleaned = name.trim().take(CreateGroupRoomUseCase.MAX_NAME_LENGTH).ifEmpty { null }
        return repository.renameRoom(roomId, cleaned)
    }
}
