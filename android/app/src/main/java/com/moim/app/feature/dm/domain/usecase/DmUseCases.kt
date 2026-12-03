package com.moim.app.feature.dm.domain.usecase

import com.moim.app.core.data.FriendRepository
import com.moim.app.core.image.PhotoCompressor
import com.moim.app.core.model.Friend
import com.moim.app.core.model.givenName
import com.moim.app.feature.dm.domain.DmRepository
import com.moim.app.feature.dm.domain.model.ChatRoom
import com.moim.app.feature.dm.domain.model.RoomMessage
import com.moim.app.feature.dm.domain.model.RoomType
import kotlinx.coroutines.flow.Flow
import java.time.Clock
import java.time.LocalDateTime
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
 * 모임 얘기("언제", "놀자", "모임" ...)가 나오면 눈송이가 일정 비교를 제안한다.
 * 제안은 보낸 사람 화면에만 보인다 (서버에 저장 안 함) → 1:1 대화에 끼어들어도 상대에게 부담이 없다.
 * TODO: 실제로는 서버의 AI가 대화 흐름을 보고 판단
 */
class SendRoomMessageUseCase @Inject constructor(
    private val repository: DmRepository,
    private val clock: Clock,
) {
    suspend operator fun invoke(room: ChatRoom, text: String): Result<Unit> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return Result.success(Unit)
        val result = repository.sendMessage(room.id, trimmed)
        if (result.isSuccess && room.type.canMeetup && isMeetupTalk(trimmed)) {
            val now = LocalDateTime.now(clock)
            repository.postBotMessages(
                room.id,
                listOf(
                    RoomMessage.Bot(UUID.randomUUID().toString(), now, "내가 ${room.members.size}명 일정 비교해 볼게! 👀"),
                    RoomMessage.MeetupSuggestion(UUID.randomUUID().toString(), now),
                ),
            )
        }
        return result
    }

    companion object {
        private val MEETUP_WORDS = listOf("언제", "놀자", "모임", "만나", "회의", "시간 돼", "시간돼")

        fun isMeetupTalk(text: String): Boolean = MEETUP_WORDS.any { it in text }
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
