package com.moim.app.feature.dm.domain

import com.moim.app.core.model.Friend
import com.moim.app.feature.dm.domain.model.ChatRoom
import com.moim.app.feature.dm.domain.model.RoomMessage
import kotlinx.coroutines.flow.Flow

/**
 * 채팅방 저장소. Supabase 키가 있으면 SupabaseDmRepository(Realtime), 없으면 FakeDmRepository(메모리).
 */
interface DmRepository {
    fun observeRooms(): Flow<List<ChatRoom>>

    fun observeRoom(roomId: String): Flow<ChatRoom?>

    fun observeMessages(roomId: String): Flow<List<RoomMessage>>

    /** 내가 글을 보낸다 */
    suspend fun sendMessage(roomId: String, text: String): Result<Unit>

    /** 내가 사진을 보낸다. [jpeg]: 이미 압축한 사진 */
    suspend fun sendPhoto(roomId: String, jpeg: ByteArray): Result<Unit>

    /** 눈송이가 방에 글/추천 카드를 남긴다 (모임 확정 안내 등) */
    suspend fun postBotMessages(roomId: String, messages: List<RoomMessage>): Result<Unit>

    suspend fun markRead(roomId: String)

    /**
     * 단체 채팅방을 만든다. 나는 자동으로 들어가고 friends를 초대한다.
     * [name]이 null이면 이름 없는 방: 보는 사람마다 "나를 뺀 멤버 이름"으로 보인다.
     * 성공하면 새 방 id를 돌려준다.
     */
    suspend fun createGroupRoom(name: String?, friends: List<Friend>, isGroup: Boolean = true): Result<String>

    /** 이 친구와의 1:1 방이 이미 있으면 그 방 id (없으면 null) */
    suspend fun findDirectRoom(friendId: String): String?

    /**
     * 채팅방 이름 바꾸기. [name]이 null이면 이름을 지워서 멤버 이름으로 보이게 한다.
     * DB 규칙상 방을 만든 사람만 바꿀 수 있다 (아니면 [RenameNotAllowed]).
     */
    suspend fun renameRoom(roomId: String, name: String?): Result<Unit>

    /** 방을 만든 사람이 아니어서 이름을 못 바꿀 때 */
    class RenameNotAllowed : IllegalStateException("채팅방을 만든 사람만 이름을 바꿀 수 있어요")
}
