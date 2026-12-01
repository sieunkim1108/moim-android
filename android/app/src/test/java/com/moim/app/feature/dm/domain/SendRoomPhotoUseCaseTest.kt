package com.moim.app.feature.dm.domain

import com.moim.app.core.image.PhotoCompressor
import com.moim.app.core.model.Friend
import com.moim.app.feature.dm.domain.model.ChatRoom
import com.moim.app.feature.dm.domain.model.RoomMessage
import com.moim.app.feature.dm.domain.usecase.SendRoomPhotoUseCase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SendRoomPhotoUseCaseTest {

    /** 채팅 사진 압축 결과를 정해 두는 가짜 압축기 */
    private class FakeCompressor(private val result: Result<ByteArray>) : PhotoCompressor {
        var lastUri: String? = null
        override suspend fun toProfileJpeg(uri: String): ByteArray = error("프로필 사진은 이 테스트에서 안 씀")
        override suspend fun toChatJpeg(uri: String): ByteArray {
            lastUri = uri
            return result.getOrThrow()
        }
    }

    /** sendPhoto에 무엇이 넘어왔는지만 기억하는 가짜 저장소 */
    private class RecordingRepo : DmRepository {
        var sent: Pair<String, ByteArray>? = null
        override suspend fun sendPhoto(roomId: String, jpeg: ByteArray): Result<Unit> {
            sent = roomId to jpeg
            return Result.success(Unit)
        }
        override fun observeRooms(): Flow<List<ChatRoom>> = emptyFlow()
        override fun observeRoom(roomId: String): Flow<ChatRoom?> = emptyFlow()
        override fun observeMessages(roomId: String): Flow<List<RoomMessage>> = emptyFlow()
        override suspend fun sendMessage(roomId: String, text: String) = Result.success(Unit)
        override suspend fun postBotMessages(roomId: String, messages: List<RoomMessage>) = Result.success(Unit)
        override suspend fun markRead(roomId: String) = Unit
        override suspend fun createGroupRoom(name: String?, friends: List<Friend>, isGroup: Boolean) = Result.success("r")
        override suspend fun findDirectRoom(friendId: String): String? = null
        override suspend fun renameRoom(roomId: String, name: String?) = Result.success(Unit)
    }

    @Test
    fun compressesThenUploads() = runBlocking {
        val jpeg = byteArrayOf(1, 2, 3)
        val compressor = FakeCompressor(Result.success(jpeg))
        val repo = RecordingRepo()
        val result = SendRoomPhotoUseCase(repo, compressor)("room-1", "content://photo/1")
        assertTrue(result.isSuccess)
        assertEquals("content://photo/1", compressor.lastUri)
        assertEquals("room-1", repo.sent?.first)
        assertArrayEquals(jpeg, repo.sent?.second)
    }

    @Test
    fun doesNotUploadWhenPhotoCannotBeRead() = runBlocking {
        val repo = RecordingRepo()
        val result = SendRoomPhotoUseCase(repo, FakeCompressor(Result.failure(IllegalArgumentException("못 읽음"))))("room-1", "content://x")
        assertTrue(result.isFailure)
        assertNull(repo.sent)
    }
}
