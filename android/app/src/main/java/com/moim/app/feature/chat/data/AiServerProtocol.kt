package com.moim.app.feature.chat.data

import com.moim.app.core.model.Schedule
import com.moim.app.core.model.ScheduleType
import com.moim.app.feature.chat.domain.ReminderOffers
import com.moim.app.feature.chat.domain.ScheduleExtractor
import com.moim.app.feature.chat.domain.model.BotOutput
import com.moim.app.feature.chat.domain.model.BotTurn
import com.moim.app.feature.chat.domain.model.PendingQuestion
import com.moim.app.feature.chat.domain.model.QuickReply
import com.moim.app.feature.chat.domain.model.ScheduleChange
import com.moim.app.feature.chat.domain.model.ScheduleDraft
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonPrimitive
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID

/*
 * AI 서버(/chat)와 주고받는 모양. 서버 코드는 ai-server/app/schemas.py.
 * 응답은 SSE(Server-Sent Events): "event: 이름" + "data: JSON" 줄이 이어서 온다.
 * 안드로이드에 의존하지 않는 순수 Kotlin이라 단위 테스트로 확인한다 (AiServerProtocolTest).
 */

@Serializable
internal data class ChatRequestBody(
    val message: String,
    val user: UserContextBody,
    val history: List<ChatTurnBody>,
    /** 내 일정 (오늘부터 60일). 조회에 답할 근거이자 수정·삭제할 대상 (조회는 서버가 2주치만 쓴다) */
    val schedules: List<MyScheduleBody> = emptyList(),
)

@Serializable
internal data class MyScheduleBody(
    val id: String? = null, // 시간표 수업은 null → 서버가 조회·빈 시간에만 쓰고 수정·삭제·알림 대상에서 뺀다
    val title: String,
    val type: String,
    val date: String, // YYYY-MM-DD
    @SerialName("start_time") val startTime: String? = null, // HH:MM
    @SerialName("end_time") val endTime: String? = null,
    @SerialName("all_day") val allDay: Boolean = false,
    @SerialName("is_deadline") val isDeadline: Boolean = false,
    val location: String? = null,
)

@Serializable
internal data class UserContextBody(
    val name: String,
    @SerialName("planning_type") val planningType: String,
    @SerialName("notification_prefs") val notificationPrefs: PrefsBody,
    val today: String,
)

@Serializable
internal data class PrefsBody(
    @SerialName("exam_days_before") val exam: Int,
    @SerialName("assignment_days_before") val assignment: Int,
    @SerialName("appointment_days_before") val appointment: Int,
)

@Serializable
internal data class ChatTurnBody(val role: String, val content: String)

@Serializable
internal data class CandidateBody(
    val title: String,
    val type: String,
    val date: String,
    @SerialName("start_time") val startTime: String? = null,
    @SerialName("end_time") val endTime: String? = null, // 서버는 원래 보내고 있었는데 앱이 안 받아서 버려지고 있었다
    @SerialName("all_day") val allDay: Boolean = false,
    @SerialName("is_deadline") val isDeadline: Boolean = false,
    val location: String? = null, // 이것도 서버는 보내는데 앱이 안 받고 있었다
)

/** 수정 카드 한 줄: 바뀐 뒤의 값 */
@Serializable
internal data class ChangeBody(
    val id: String,
    val title: String,
    val date: String,
    @SerialName("start_time") val startTime: String? = null,
    @SerialName("end_time") val endTime: String? = null,
    val location: String? = null,
)

/** 알림 제안: 매일(daily_from부터 전날까지) 또는 며칠 전(days_before) 중 하나 */
@Serializable
internal data class ReminderBody(
    @SerialName("schedule_id") val scheduleId: String,
    @SerialName("daily_from") val dailyFrom: String? = null,
    @SerialName("days_before") val daysBefore: List<Int> = emptyList(),
)

/** SSE 이벤트 하나 */
internal data class SseEvent(val name: String, val data: JsonObject)

internal object AiServerProtocol {
    val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    /** SSE 줄들 → 이벤트 목록. 빈 줄이 이벤트 끝. */
    fun parseSse(lines: Sequence<String>): List<SseEvent> {
        val events = mutableListOf<SseEvent>()
        var name: String? = null
        val data = StringBuilder()
        fun flush() {
            if (name != null && data.isNotEmpty()) {
                runCatching { json.parseToJsonElement(data.toString()) as JsonObject }
                    .onSuccess { events += SseEvent(name!!, it) }
            }
            name = null
            data.clear()
        }
        for (raw in lines) {
            val line = raw.trimEnd('\r')
            when {
                line.isEmpty() -> flush()
                line.startsWith(":") -> Unit // 주석(keep-alive)
                line.startsWith("event:") -> name = line.removePrefix("event:").trim()
                line.startsWith("data:") -> {
                    if (data.isNotEmpty()) data.append('\n')
                    data.append(line.removePrefix("data:").trimStart())
                }
            }
        }
        flush()
        return events
    }

    /**
     * 이벤트 → 눈송이 한 턴.
     * card는 확인 카드로만 보여 준다 (저장·수정·삭제는 사용자가 버튼을 눌렀을 때 앱이 한다).
     * [schedules]: 내 일정. 서버가 준 id가 여기 있을 때만 수정·삭제 카드를 만든다.
     * 서버가 실패(error)하거나 아무 말도 없으면 null → 호출한 쪽이 규칙 기반 눈송이로 대신 답한다.
     */
    fun toBotTurn(events: List<SseEvent>, schedules: List<Schedule> = emptyList()): BotTurn? {
        if (events.any { it.name == "error" }) return null
        val outputs = mutableListOf<BotOutput>()
        val streamed = StringBuilder()
        var pending: PendingQuestion? = null
        for (event in events) {
            when (event.name) {
                "delta" -> streamed.append(event.text())
                "reply" -> event.text().takeIf { it.isNotBlank() }?.let { outputs += BotOutput.Text(it) }
                "clarify" -> outputs += BotOutput.Text(
                    event.data["question"]?.jsonPrimitive?.content.orEmpty(),
                    // options가 있으면 수정·삭제 되묻기(후보 일정), 없으면 시간 되묻기
                    event.data["options"]?.let { json.decodeFromJsonElement<List<String>>(it) }?.map { QuickReply(it) }
                        ?: listOf(QuickReply("오전 10시"), QuickReply("오후 2시"), QuickReply("오후 7시")),
                )
                "card" -> if (event.data["card_type"]?.jsonPrimitive?.content == "reminder") {
                    // 알림 제안: 앱이 "~ 챙겨줄까?"라고 묻고, [좋아]를 누르면 FakeChatBotRepository가 알림을 건다
                    reminderOffer(event, schedules)?.let { (text, offer) ->
                        outputs += BotOutput.Text(text, listOf(QuickReply("좋아! ⏰", "좋아!"), QuickReply("괜찮아")))
                        pending = offer
                    }
                } else {
                    val changes = changesOf(event, schedules)
                    if (changes.isNotEmpty()) outputs += BotOutput.ChangeCard(changes)
                    val drafts = event.data["schedules"]?.let {
                        json.decodeFromJsonElement<List<CandidateBody>>(it)
                    }.orEmpty().map { it.toDraft() }
                    if (drafts.isNotEmpty()) outputs += BotOutput.ConfirmCard(drafts)
                }
            }
        }
        if (streamed.isNotBlank()) outputs.add(0, BotOutput.Text(streamed.toString().trim()))
        return if (outputs.isEmpty()) null else BotTurn(outputs, pending = pending)
    }

    /** 알림 제안 → 물어볼 말 + 대답을 기다릴 질문. 모르는 일정이거나 값이 이상하면 null */
    private fun reminderOffer(event: SseEvent, schedules: List<Schedule>): Pair<String, PendingQuestion.ReminderOffer>? {
        val body = runCatching { json.decodeFromJsonElement<ReminderBody>(event.data) }.getOrNull() ?: return null
        val schedule = schedules.firstOrNull { it.id == body.scheduleId } ?: return null
        val eventDate = schedule.startAt.toLocalDate()
        val dailyFrom = body.dailyFrom?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val days = body.daysBefore.filter { it in 0..30 }.distinct()
        if (dailyFrom == null && days.isEmpty()) return null
        val offer = PendingQuestion.ReminderOffer(
            remindDate = dailyFrom ?: eventDate,
            eventDate = eventDate,
            title = schedule.title,
            scheduleId = schedule.id,
            daysBefore = if (dailyFrom == null) days else emptyList(),
        )
        return ReminderOffers.question(schedule.title, eventDate, dailyFrom, offer.daysBefore) to offer
    }

    /** 수정·삭제 카드. 하나라도 이상하면(모르는 id, 잘못된 날짜) 카드를 만들지 않는다 */
    private fun changesOf(event: SseEvent, schedules: List<Schedule>): List<ScheduleChange> {
        val byId = schedules.associateBy { it.id }
        val result: List<ScheduleChange?> = when (event.data["card_type"]?.jsonPrimitive?.content) {
            "schedule_update" -> event.data["changes"]
                ?.let { json.decodeFromJsonElement<List<ChangeBody>>(it) }.orEmpty()
                .map { body -> byId[body.id]?.let { old -> body.applyTo(old)?.let { ScheduleChange(old, it) } } }
            "schedule_delete" -> event.data["schedule_ids"]
                ?.let { json.decodeFromJsonElement<List<String>>(it) }.orEmpty()
                .map { id -> byId[id]?.let { ScheduleChange(it, null) } }
            else -> emptyList()
        }
        return if (result.any { it == null }) emptyList() else result.filterNotNull()
    }

    /** 바뀐 값을 원래 일정에 입힌다. 끝 시간을 말하지 않았으면 원래 길이를 지킨다. 값이 이상하면 null */
    private fun ChangeBody.applyTo(old: Schedule): Schedule? = runCatching {
        val day = LocalDate.parse(date)
        val newStartTime = startTime?.let(LocalTime::parse)
        val start = day.atTime(newStartTime ?: old.startAt.toLocalTime())
        val becomesTimed = old.allDay && newStartTime != null
        val end = when {
            old.isDeadline -> start
            endTime != null -> day.atTime(LocalTime.parse(endTime))
            becomesTimed -> start.plusHours(1)
            else -> start.plus(Duration.between(old.startAt, old.endAt))
        }
        require(!end.isBefore(start))
        old.copy(
            title = title,
            startAt = start,
            endAt = end,
            allDay = old.allDay && !becomesTimed,
            location = location,
        )
    }.getOrNull()

    private fun SseEvent.text() = data["text"]?.jsonPrimitive?.content.orEmpty()

    private fun CandidateBody.toDraft() = ScheduleDraft(
        id = UUID.randomUUID().toString(),
        title = title,
        type = ScheduleType.entries.firstOrNull { it.dbValue == type } ?: ScheduleType.ETC,
        date = runCatching { LocalDate.parse(date) }.getOrNull(),
        time = startTime?.let { runCatching { LocalTime.parse(it) }.getOrNull() }
            ?: when {
                isDeadline -> ScheduleExtractor.DEFAULT_DEADLINE // 마감은 시간이 없으면 23:59
                allDay -> LocalTime.MIDNIGHT
                else -> null
            },
        isDeadline = isDeadline,
        endTime = endTime?.let { runCatching { LocalTime.parse(it) }.getOrNull() }?.takeIf { !isDeadline },
        location = location?.trim()?.takeIf { it.isNotEmpty() },
    )
}
