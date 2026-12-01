package com.moim.app.feature.dm.data

import com.moim.app.core.model.Friend
import com.moim.app.core.supabase.fromDbTime
import com.moim.app.core.supabase.toDbTime
import com.moim.app.feature.dm.domain.DmRepository
import com.moim.app.feature.dm.domain.model.ChatRoom
import com.moim.app.feature.dm.domain.model.RoomMember
import com.moim.app.feature.dm.domain.model.RoomMessage
import com.moim.app.feature.dm.domain.model.RoomType
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Order
import io.github.jan.supabase.postgrest.query.filter.FilterOperator
import io.github.jan.supabase.realtime.PostgresAction
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.decodeRecord
import io.github.jan.supabase.realtime.postgresChangeFlow
import io.github.jan.supabase.realtime.realtime
import io.github.jan.supabase.storage.storage
import io.ktor.http.ContentType
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Clock
import java.time.LocalDateTime
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.hours

/**
 * Supabase 채팅방 저장소.
 * - 방 목록: my_rooms() 함수 (마지막 메시지·안 읽은 수·투표 중 여부를 한 번에)
 * - 메시지: messages 테이블 + Realtime 구독 (새 글이 오면 바로 화면에 붙는다)
 * - RLS 때문에 내가 속한 방·메시지만 보인다
 * - 눈송이 글은 DB에 앱이 쓸 수 없다(서버만 씀). 그래서 "일정 비교해 볼게" 같은 안내는 이 기기에만 보여 준다.
 *   모임 확정 안내는 서버 함수(confirm_meetup)가 DB에 남겨서 모두에게 보인다.
 * - 사진: 비공개 Storage 버킷 chat-photos/<방 id>/<내 uid>/<시각>.jpg 에 올리고 messages.image_path에 경로를 남긴다.
 *   볼 때는 같은 방 멤버만 받을 수 있는 서명 주소(signed URL, [PHOTO_URL_VALID] 동안 유효)를 받아서 보여 준다.
 */
@Singleton
class SupabaseDmRepository @Inject constructor(
    private val supabase: SupabaseClient,
    private val clock: Clock,
) : DmRepository {

    private val rooms = MutableStateFlow<List<ChatRoom>>(emptyList())

    /** 이 기기에만 보이는 눈송이 글 (방 id → 메시지) */
    private val localBot = MutableStateFlow<Map<String, List<RoomMessage>>>(emptyMap())

    private val myId: String? get() = supabase.auth.currentUserOrNull()?.id

    override fun observeRooms(): Flow<List<ChatRoom>> = channelFlow {
        refreshRooms()
        // 어느 방이든 새 글이 오면 목록(마지막 글·안 읽은 수)을 다시 불러온다
        val channel = supabase.channel("my-rooms-${UUID.randomUUID()}")
        val changes = channel.postgresChangeFlow<PostgresAction.Insert>(schema = "public") { table = "messages" }
        launch { changes.collect { refreshRooms() } }
        channel.subscribe()
        try {
            rooms.map { listOf(botRoom()) + it }.collect { send(it) }
        } finally {
            withContext(NonCancellable) { supabase.realtime.removeChannel(channel) }
        }
    }

    override fun observeRoom(roomId: String): Flow<ChatRoom?> =
        observeRooms().map { list -> list.firstOrNull { it.id == roomId } }

    override fun observeMessages(roomId: String): Flow<List<RoomMessage>> = channelFlow {
        val members = loadMembers(roomId).associateBy { it.id }
        val messages = MutableStateFlow<List<RoomMessage>>(emptyList())

        val channel = supabase.channel("room-$roomId-${UUID.randomUUID()}")
        val inserts = channel.postgresChangeFlow<PostgresAction.Insert>(schema = "public") {
            table = "messages"
            filter("room_id", FilterOperator.EQ, roomId)
        }
        launch {
            inserts.collect { action ->
                val row = runCatching { action.decodeRecord<MessageRow>() }.getOrNull() ?: return@collect
                val urls = signPhotoUrls(listOf(row))
                messages.update { list -> if (list.any { it.id == row.id }) list else list + row.toModel(members, urls) }
            }
        }
        channel.subscribe()

        // 구독을 먼저 걸고 나서 지난 글을 읽어야 그 사이에 온 글을 놓치지 않는다
        val historyRows = supabase.from("messages")
            .select { filter { eq("room_id", roomId) }; order("created_at", Order.ASCENDING); limit(200) }
            .decodeList<MessageRow>()
        val historyUrls = signPhotoUrls(historyRows) // 사진 주소는 한 번에 모아서 받는다
        val history = historyRows.map { it.toModel(members, historyUrls) }
        messages.update { live -> (history + live).distinctBy { it.id } }

        try {
            combine(messages, localBot) { remote, local ->
                (remote + local[roomId].orEmpty()).sortedBy { it.sentAt }
            }.collect { send(it) }
        } finally {
            withContext(NonCancellable) { supabase.realtime.removeChannel(channel) }
        }
    }

    override suspend fun sendMessage(roomId: String, text: String): Result<Unit> = runCatching {
        val me = myId ?: error("로그인이 필요해요")
        supabase.from("messages").insert(MessageInsert(roomId = roomId, senderId = me, content = text))
        Unit
    }

    /**
     * 사진 보내기.
     * 1) Storage chat-photos/<방 id>/<내 uid>/<지금 시각>.jpg 로 올린다 (RLS: 내가 속한 방의 내 폴더만)
     * 2) messages에 image_path를 넣어 글을 남긴다 → Realtime으로 방 사람들에게 바로 보인다
     * 2가 실패하면 올린 파일은 지운다 (아무도 못 보는 파일이 남지 않게)
     */
    override suspend fun sendPhoto(roomId: String, jpeg: ByteArray): Result<Unit> = runCatching {
        val me = myId ?: error("로그인이 필요해요")
        val bucket = supabase.storage.from(PHOTO_BUCKET)
        val path = "$roomId/$me/${System.currentTimeMillis()}.jpg"
        bucket.upload(path, jpeg) {
            upsert = false
            contentType = ContentType.Image.JPEG
        }
        runCatching {
            supabase.from("messages").insert(MessageInsert(roomId = roomId, senderId = me, content = "", imagePath = path))
        }.onFailure { e ->
            runCatching { bucket.delete(path) }
            throw e
        }
        Unit
    }

    /** 사진 글들의 경로 → 서명 주소. 실패하면 빈 맵 (사진 칸이 회색으로 보인다) */
    private suspend fun signPhotoUrls(rows: List<MessageRow>): Map<String, String> {
        val paths = rows.mapNotNull { it.imagePath }.distinct()
        if (paths.isEmpty()) return emptyMap()
        return runCatching {
            supabase.storage.from(PHOTO_BUCKET).createSignedUrls(PHOTO_URL_VALID, paths)
                .filter { it.error == null }
                .associate { it.path to it.signedURL }
        }.getOrDefault(emptyMap())
    }

    override suspend fun postBotMessages(roomId: String, messages: List<RoomMessage>): Result<Unit> {
        localBot.update { map -> map + (roomId to map[roomId].orEmpty() + messages) }
        return Result.success(Unit)
    }

    override suspend fun markRead(roomId: String) {
        val me = myId ?: return
        runCatching {
            supabase.from("room_members").update(
                buildJsonObject { put("last_read_at", LocalDateTime.now(clock).toDbTime()) },
            ) {
                filter {
                    eq("room_id", roomId)
                    eq("user_id", me)
                }
            }
            refreshRooms()
        }
    }

    /**
     * 단체방 만들기.
     * 1) chat_rooms에 방을 만들고(만든 사람 = 나) id를 받는다
     * 2) room_members에 나와 친구들을 넣는다 (RLS: 방장만, 그리고 친구만 초대 가능)
     */
    override suspend fun createGroupRoom(name: String?, friends: List<Friend>, isGroup: Boolean): Result<String> = runCatching {
        val me = myId ?: error("로그인이 필요해요")
        val room = supabase.from("chat_rooms")
            .insert(RoomInsert(name = name, isGroup = isGroup, createdBy = me)) { select() }
            .decodeSingle<RoomIdRow>()
        val memberIds = (listOf(me) + friends.map { it.id }).distinct()
        supabase.from("room_members").insert(memberIds.map { RoomMemberInsert(roomId = room.id, userId = it) })
        refreshRooms()
        room.id
    }

    /**
     * 이름 바꾸기. RLS("만든 사람 이름 변경") 때문에 만든 사람이 아니면 0줄이 바뀐다
     * → 바뀐 줄을 돌려받아서 비어 있으면 권한 없음으로 알려 준다.
     */
    override suspend fun renameRoom(roomId: String, name: String?): Result<Unit> = runCatching {
        val changed = supabase.from("chat_rooms")
            .update(RoomNamePatch(name)) {
                select()
                filter { eq("id", roomId) }
            }
            .decodeList<RoomIdRow>()
        if (changed.isEmpty()) throw DmRepository.RenameNotAllowed()
        refreshRooms()
    }

    /** 방 목록에서 "나 + 이 친구" 둘만 있는 1:1 방을 찾는다 (목록을 아직 안 읽었으면 먼저 읽는다) */
    override suspend fun findDirectRoom(friendId: String): String? {
        if (rooms.value.isEmpty()) refreshRooms()
        return rooms.value.firstOrNull { room ->
            room.type == RoomType.DIRECT && room.members.size == 2 && room.members.any { it.id == friendId }
        }?.id
    }

    private suspend fun refreshRooms() {
        runCatching { supabase.postgrest.rpc("my_rooms").decodeList<RoomRow>() }
            .onSuccess { rows -> rooms.value = rows.map { it.toModel(myId) } }
    }

    private suspend fun loadMembers(roomId: String): List<MemberRow> =
        runCatching {
            supabase.postgrest.rpc("room_member_profiles", buildJsonObject { put("p_room", roomId) })
                .decodeList<MemberRow>()
        }.getOrDefault(emptyList())

    /** 눈송이 1:1 방은 메인 채팅(bot_messages)이라 목록 맨 위에 고정으로 보여 준다 */
    private fun botRoom() = ChatRoom(
        id = FakeDmRepository.ROOM_BOT,
        type = RoomType.BOT,
        title = "AI 눈송이",
        members = emptyList(),
        lastMessage = "일정이 생기면 눈송이에게 말해 줘 💙",
        lastAt = LocalDateTime.now(clock),
    )

    private fun MessageRow.toModel(members: Map<String, MemberRow>, photoUrls: Map<String, String> = emptyMap()): RoomMessage {
        val at = createdAt.fromDbTime()
        val senderName = members[senderId]?.name?.let { if (it.length >= 3) it.drop(1) else it } ?: "알 수 없음"
        return when {
            senderId == null && cardType == "meetup_suggestion" -> RoomMessage.MeetupSuggestion(id, at)
            // 투표 카드: card_payload의 meetup_id로 어떤 투표인지 안다 (create_meetup_vote 함수가 넣음)
            senderId == null && cardType == "meetup_vote" ->
                cardPayload?.get("meetup_id")?.jsonPrimitive?.contentOrNull
                    ?.let { RoomMessage.MeetupVote(id, at, it) }
                    ?: RoomMessage.Bot(id, at, content)
            senderId == null -> RoomMessage.Bot(id, at, content)
            imagePath != null -> RoomMessage.Photo(
                id = id,
                sentAt = at,
                senderId = senderId,
                senderName = senderName,
                imageUrl = photoUrls[imagePath],
                isMine = senderId == myId,
            )
            else -> RoomMessage.Text(
                id = id,
                sentAt = at,
                senderId = senderId,
                senderName = senderName,
                text = content,
                isMine = senderId == myId,
            )
        }
    }
}

@Serializable
private data class RoomRow(
    val id: String,
    val name: String? = null,
    @SerialName("is_group") val isGroup: Boolean,
    val members: List<MemberRow> = emptyList(),
    @SerialName("last_sender_name") val lastSenderName: String? = null,
    @SerialName("last_content") val lastContent: String = "",
    @SerialName("last_at") val lastAt: String,
    @SerialName("unread_count") val unreadCount: Int = 0,
    @SerialName("has_active_vote") val hasActiveVote: Boolean = false,
) {
    fun toModel(myId: String?): ChatRoom {
        val others = members.filter { it.id != myId }
        val other = others.firstOrNull()
        return ChatRoom(
            id = id,
            type = if (isGroup) RoomType.GROUP else RoomType.DIRECT,
            title = roomTitle(name, others.map { it.name }),
            customName = name?.takeIf { it.isNotBlank() },
            subtitle = if (isGroup) null else other?.major,
            members = members.map { RoomMember(it.id, it.name, isMe = it.id == myId, avatarUrl = it.avatarUrl) },
            lastSenderName = lastSenderName?.let { if (it.length >= 3 && it != "눈송이") it.drop(1) else it },
            lastMessage = lastContent,
            lastAt = lastAt.fromDbTime(),
            unreadCount = unreadCount,
            hasActiveVote = hasActiveVote,
        )
    }
}

@Serializable
private data class MemberRow(
    val id: String,
    val name: String,
    val major: String? = null,
    @SerialName("avatar_url") val avatarUrl: String? = null,
)

@Serializable
private data class MessageRow(
    val id: String,
    @SerialName("room_id") val roomId: String,
    @SerialName("sender_id") val senderId: String? = null,
    val content: String = "",
    @SerialName("card_type") val cardType: String? = null,
    @SerialName("card_payload") val cardPayload: JsonObject? = null,
    @SerialName("image_path") val imagePath: String? = null, // 사진 글이면 Storage 경로
    @SerialName("created_at") val createdAt: String,
)

@Serializable
private data class MessageInsert(
    @SerialName("room_id") val roomId: String,
    @SerialName("sender_id") val senderId: String,
    val content: String,
    @SerialName("image_path") val imagePath: String? = null,
)

@Serializable
private data class RoomInsert(
    val name: String?, // null이면 보는 사람마다 멤버 이름으로 보인다
    @SerialName("is_group") val isGroup: Boolean,
    @SerialName("created_by") val createdBy: String,
)

@Serializable
private data class RoomIdRow(val id: String)

/** 이름 칸만 바꿀 때 (null이면 이름 지우기) */
@Serializable
private data class RoomNamePatch(val name: String?)

@Serializable
private data class RoomMemberInsert(
    @SerialName("room_id") val roomId: String,
    @SerialName("user_id") val userId: String,
)

private const val PHOTO_BUCKET = "chat-photos"

/** 사진 서명 주소 유효 시간. 방을 다시 열면 새로 받는다 */
private val PHOTO_URL_VALID = 6.hours

/**
 * 채팅방 제목. 보는 사람마다 다를 수 있다 (카톡처럼).
 * - 이름을 정한 방: 그 이름
 * - 이름이 없는 방: 나를 뺀 멤버 이름. 상대가 한 명이면 그 사람 이름 (1:1처럼), 여럿이면 "채원, 지원"
 */
internal fun roomTitle(name: String?, otherNames: List<String>): String = when {
    !name.isNullOrBlank() -> name
    otherNames.isEmpty() -> "채팅방"
    otherNames.size == 1 -> otherNames.single()
    else -> otherNames.joinToString(", ") { if (it.length >= 3) it.drop(1) else it }
}
