package com.moim.app.feature.dm.domain

import com.moim.app.core.model.Friend
import com.moim.app.feature.dm.domain.model.ChatRoom
import com.moim.app.feature.dm.domain.model.RoomMessage
import com.moim.app.feature.dm.domain.usecase.CreateGroupRoomUseCase
import com.moim.app.feature.dm.domain.usecase.RenameRoomUseCase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CreateGroupRoomUseCaseTest {

    /** createGroupRoom에 뭐가 넘어왔는지만 기억하는 가짜 저장소 */
    private class RecordingRepo : DmRepository {
        var name: String? = null
        var friends: List<Friend>? = null
        var isGroup: Boolean? = null
        var existingDirect: Map<String, String> = emptyMap() // 친구 id → 이미 있는 1:1 방 id

        override suspend fun createGroupRoom(name: String?, friends: List<Friend>, isGroup: Boolean): Result<String> {
            this.name = name
            this.friends = friends
            this.isGroup = isGroup
            return Result.success("room-1")
        }

        override suspend fun findDirectRoom(friendId: String): String? = existingDirect[friendId]

        override fun observeRooms(): Flow<List<ChatRoom>> = emptyFlow()
        override fun observeRoom(roomId: String): Flow<ChatRoom?> = emptyFlow()
        override fun observeMessages(roomId: String): Flow<List<RoomMessage>> = emptyFlow()
        override suspend fun sendMessage(roomId: String, text: String) = Result.success(Unit)
        override suspend fun sendPhoto(roomId: String, jpeg: ByteArray) = Result.success(Unit)
        override suspend fun postBotMessages(roomId: String, messages: List<RoomMessage>) = Result.success(Unit)
        override suspend fun markRead(roomId: String) = Unit

        var renamed: Pair<String, String?>? = null
        override suspend fun renameRoom(roomId: String, name: String?): Result<Unit> {
            renamed = roomId to name
            return Result.success(Unit)
        }
    }

    private val chaewon = Friend("1", "황채원")
    private val jiwon = Friend("2", "손지원")

    @Test
    fun createsRoomWithTrimmedName() = runBlocking {
        val repo = RecordingRepo()
        val id = CreateGroupRoomUseCase(repo)("  모바일 팀플  ", listOf(chaewon, jiwon)).getOrThrow()
        assertEquals("room-1", id)
        assertEquals("모바일 팀플", repo.name)
        assertEquals(listOf(chaewon, jiwon), repo.friends)
    }

    @Test
    fun blankNameMakesUnnamedRoom() = runBlocking {
        val repo = RecordingRepo()
        CreateGroupRoomUseCase(repo)("   ", listOf(chaewon, jiwon)).getOrThrow()
        assertNull(repo.name) // 이름 없는 방 → 보는 사람마다 멤버 이름으로 보인다
        assertEquals("채원, 지원", CreateGroupRoomUseCase.defaultName(listOf(chaewon, jiwon)))
        assertEquals("황채원", CreateGroupRoomUseCase.defaultName(listOf(chaewon)))
    }

    @Test
    fun removesDuplicateFriends() = runBlocking {
        val repo = RecordingRepo()
        CreateGroupRoomUseCase(repo)("팀", listOf(chaewon, chaewon)).getOrThrow()
        assertEquals(listOf(chaewon), repo.friends)
    }

    @Test
    fun rejectsNoFriends() = runBlocking {
        val repo = RecordingRepo()
        val result = CreateGroupRoomUseCase(repo)("팀", emptyList())
        assertTrue(result.isFailure)
        assertNull(repo.friends) // 저장소까지 가지 않는다
    }

    @Test
    fun longNamesAreCut() = runBlocking {
        val repo = RecordingRepo()
        CreateGroupRoomUseCase(repo)("가".repeat(50), listOf(chaewon)).getOrThrow()
        assertEquals(CreateGroupRoomUseCase.MAX_NAME_LENGTH, repo.name!!.length)

        val many = (1..20).map { Friend("$it", "김친구$it") }
        val auto = CreateGroupRoomUseCase.defaultName(many)
        assertEquals(CreateGroupRoomUseCase.MAX_NAME_LENGTH, auto.length)
        assertTrue(auto.endsWith("…"))
    }

    // ---------- 이름 바꾸기 ----------

    @Test
    fun renameTrimsAndBlankClearsName() = runBlocking {
        val repo = RecordingRepo()
        RenameRoomUseCase(repo)("room-1", "  발표 준비방 ").getOrThrow()
        assertEquals("room-1" to "발표 준비방", repo.renamed)

        RenameRoomUseCase(repo)("room-1", "   ").getOrThrow()
        assertEquals("room-1" to null, repo.renamed) // 비우면 이름 지우기 → 멤버 이름으로 보임
    }

    // ---------- 1:1 ----------

    @Test
    fun oneFriendWithoutNameMakesDirectRoom() = runBlocking {
        val repo = RecordingRepo()
        CreateGroupRoomUseCase(repo)("", listOf(chaewon)).getOrThrow()
        assertEquals(false, repo.isGroup) // 1:1 방
        assertNull(repo.name)
    }

    @Test
    fun reusesExistingDirectRoom() = runBlocking {
        val repo = RecordingRepo().apply { existingDirect = mapOf(chaewon.id to "dm-chaewon") }
        val id = CreateGroupRoomUseCase(repo)("", listOf(chaewon)).getOrThrow()
        assertEquals("dm-chaewon", id) // 새로 만들지 않고 기존 방으로
        assertNull(repo.friends)
    }

    @Test
    fun oneFriendWithNameStaysGroup() = runBlocking {
        val repo = RecordingRepo()
        CreateGroupRoomUseCase(repo)("발표 준비방", listOf(chaewon)).getOrThrow()
        assertEquals(true, repo.isGroup)
    }
}
