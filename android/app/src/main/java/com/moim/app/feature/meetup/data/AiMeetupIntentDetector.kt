package com.moim.app.feature.meetup.data

import com.moim.app.core.ai.AiServerClient
import com.moim.app.feature.meetup.domain.MeetupIntentDetector
import com.moim.app.feature.meetup.domain.MeetupIntentResult
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.LocalDate
import javax.inject.Inject

/**
 * AI 서버(/meetup/intent)의 Claude(Haiku)가 단체방 메시지가 모임 잡기인지 판단한다.
 * 서버 모양: ai-server/app/schemas.py의 MeetupIntentRequest → MeetupIntent
 * 서버가 꺼져 있거나 실패하면(null) 키워드 규칙으로 대신 판단한다 (채팅이 멈추지 않게).
 */
class AiMeetupIntentDetector @Inject constructor(
    private val server: AiServerClient,
    private val fallback: KeywordMeetupIntentDetector,
) : MeetupIntentDetector {

    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    override suspend fun detect(message: String, today: LocalDate): MeetupIntentResult? {
        val text = message.take(MAX_LENGTH) // 서버 max_length=500
        val response = try {
            server.postJson("/meetup/intent", json.encodeToString(IntentBody(text, today.toString())))
                ?.let { json.decodeFromString<IntentResponse>(it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } ?: return fallback.detect(message, today)

        if (!response.isMeetup) return null
        val start = response.periodStart?.toDateOrNull()
        // 끝 날짜가 없거나 시작보다 앞이면 시작 하루로 본다 ("금요일에 보자")
        val end = response.periodEnd?.toDateOrNull()?.takeIf { start == null || !it.isBefore(start) } ?: start
        return MeetupIntentResult(
            title = response.title?.trim()?.takeIf { it.isNotEmpty() },
            periodStart = start,
            periodEnd = end,
        )
    }

    private fun String.toDateOrNull(): LocalDate? = runCatching { LocalDate.parse(this) }.getOrNull()

    private companion object {
        const val MAX_LENGTH = 500
    }
}

@Serializable
private data class IntentBody(val message: String, val today: String)

@Serializable
private data class IntentResponse(
    @SerialName("is_meetup") val isMeetup: Boolean,
    val title: String? = null,
    @SerialName("period_start") val periodStart: String? = null,
    @SerialName("period_end") val periodEnd: String? = null,
)
