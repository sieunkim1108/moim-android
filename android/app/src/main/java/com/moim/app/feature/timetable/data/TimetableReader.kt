package com.moim.app.feature.timetable.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import android.util.Log
import com.moim.app.core.ai.AiServerClient
import com.moim.app.core.image.PhotoCompressor
import com.moim.app.feature.timetable.domain.GridBlock
import com.moim.app.feature.timetable.domain.TimetableClass
import com.moim.app.feature.timetable.domain.TimetableGrid
import com.moim.app.feature.timetable.domain.TimetableMerger
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.DayOfWeek
import java.time.LocalTime
import javax.inject.Inject
import javax.inject.Provider

/** 사진을 읽은 결과 */
sealed interface TimetableReading {
    data class Success(val classes: List<TimetableClass>) : TimetableReading

    /** 시간표가 아니거나 알아볼 수 없는 사진 */
    data object NotTimetable : TimetableReading

    /** AI 서버가 꺼져 있거나 응답하지 않음 */
    data object ServerError : TimetableReading
}

/**
 * 에브리타임 시간표 이미지 → 수업 목록.
 * 과목명·강의실은 AI 서버(/timetable)가 읽고, 요일·시각은 앱이 픽셀로 재서 맞춘다.
 */
class TimetableReader @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val server: Provider<AiServerClient>, // 서버 주소가 없을 때는 만들지 않는다
    private val compressor: PhotoCompressor,
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun read(photoUri: String): TimetableReading {
        if (!AiServerClient.isConfigured) return TimetableReading.ServerError
        return try {
            withContext(Dispatchers.IO) { readPhoto(photoUri) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "시간표 읽기 실패", e)
            TimetableReading.ServerError
        }
    }

    private suspend fun readPhoto(photoUri: String): TimetableReading {
        val uri = Uri.parse(photoUri)
        val original = context.contentResolver.openInputStream(uri).use { it?.readBytes() } ?: error("사진을 열지 못했어요")

        // 작은 글자가 뭉개지지 않게 원본 그대로 보낸다. 너무 크거나 서버가 못 받는 형식일 때만 줄인다
        val originalType = context.contentResolver.getType(uri)
        val sendOriginal = originalType in SUPPORTED_TYPES && original.size <= MAX_BYTES
        val body = TimetableRequestBody(
            imageBase64 = Base64.encodeToString(if (sendOriginal) original else compressor.toChatJpeg(photoUri), Base64.NO_WRAP),
            mediaType = if (sendOriginal) originalType.orEmpty() else "image/jpeg",
        )
        val answer = server.get().postJson("/timetable", json.encodeToString(body)) ?: return TimetableReading.ServerError
        val result = json.decodeFromString<TimetableResultBody>(answer)
        val readings = result.classes.mapNotNull { it.toModel() }
        if (result.unreadable || readings.isEmpty()) return TimetableReading.NotTimetable
        return TimetableReading.Success(TimetableMerger.merge(readings, detectBlocks(original)))
    }

    /** 픽셀로 칸을 찾는다. 실패해도 AI가 읽은 시각으로 계속할 수 있으니 빈 목록을 돌려준다 */
    private fun detectBlocks(bytes: ByteArray): List<GridBlock> = runCatching<List<GridBlock>> {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth.toLong() * bounds.outHeight > MAX_PIXELS) return@runCatching emptyList() // 화면 캡처가 아니라 카메라 사진
        val bitmap = BitmapFactory.decodeByteArray(
            bytes, 0, bytes.size,
            BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 },
        ) ?: return@runCatching emptyList()
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        TimetableGrid.detect(pixels, bitmap.width, bitmap.height).also { bitmap.recycle() }
    }.onFailure { Log.w(TAG, "시간표 격자 찾기 실패", it) }.getOrDefault(emptyList())

    private companion object {
        const val TAG = "MoimTimetable"
        const val MAX_BYTES = 3_500_000 // base64로 바꾸면 약 4.7MB
        const val MAX_PIXELS = 8_000_000L
        val SUPPORTED_TYPES = setOf("image/png", "image/jpeg", "image/webp") // 서버 schemas.py와 같게
    }
}

// ---------- AI 서버 /timetable과 주고받는 모양 (ai-server/app/schemas.py) ----------

@Serializable
private data class TimetableRequestBody(
    @SerialName("image_base64") val imageBase64: String,
    @SerialName("media_type") val mediaType: String,
)

@Serializable
private data class TimetableResultBody(
    val classes: List<TimetableClassBody> = emptyList(),
    val unreadable: Boolean = false,
)

@Serializable
private data class TimetableClassBody(
    val title: String,
    @SerialName("day_of_week") val dayOfWeek: Int, // 월=1 ... 일=7
    @SerialName("start_time") val startTime: String,
    @SerialName("end_time") val endTime: String,
    val location: String? = null,
) {
    /** 값이 이상하면 null (그 수업만 뺀다) */
    fun toModel(): TimetableClass? = runCatching {
        // 이미지에는 오후 1시가 "1"로 적혀 있어서, AI가 13:30을 01:30으로 읽었을 때 바로잡는다
        val start = LocalTime.parse(startTime).let { if (it.hour < 7) it.plusHours(12) else it }
        val end = LocalTime.parse(endTime).let { if (it <= start && it.hour < 12) it.plusHours(12) else it }
        TimetableClass(
            title = title.trim().ifEmpty { TimetableMerger.UNKNOWN_TITLE },
            day = DayOfWeek.of(dayOfWeek),
            start = start,
            end = end,
            location = location?.trim()?.ifEmpty { null },
        )
    }.getOrNull()?.takeIf { it.end > it.start }
}
