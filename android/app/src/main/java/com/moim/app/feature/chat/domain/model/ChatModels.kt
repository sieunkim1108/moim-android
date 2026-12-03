package com.moim.app.feature.chat.domain.model

import com.moim.app.core.model.ChatReminder
import com.moim.app.core.model.Schedule
import com.moim.app.core.model.ScheduleType
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * 눈송이가 대화에서 뽑아낸 "아직 저장 전" 일정.
 * 규칙: AI(눈송이)가 만든 일정은 사용자가 [등록하기]를 눌러야 저장된다.
 */
data class ScheduleDraft(
    val id: String,
    val title: String,
    val type: ScheduleType,
    val date: LocalDate?,
    val time: LocalTime?,
    val isDeadline: Boolean = false,
    val endTime: LocalTime? = null, // "10시까지"처럼 끝나는 시각을 말했을 때. 없으면 기본 길이(1시간)
    val location: String? = null, // "학교 근처에서"처럼 장소를 말했을 때
) {
    val isComplete: Boolean get() = date != null && time != null

    /**
     * 저장될 때의 시작~끝 시각. 날짜·시각이 아직 없으면 null.
     * 마감 일정은 시작=끝, 끝나는 시각을 말했으면 그 시각 ("4시부터 10시까지"), 아니면 기본 1시간 (수업은 75분)
     */
    fun timeRange(): Pair<LocalDateTime, LocalDateTime>? {
        if (date == null || time == null) return null
        val start = date.atTime(time)
        val end = when {
            isDeadline -> start
            endTime != null -> date.atTime(endTime).let { if (it.isAfter(start)) it else it.plusDays(1) } // 자정 넘기면 다음 날
            type == ScheduleType.CLASS -> start.plusMinutes(75)
            else -> start.plusHours(1)
        }
        return start to end
    }
}

/**
 * 이미 저장된 일정을 바꾸자는 제안. 사용자가 [수정하기]/[삭제하기]를 눌러야 반영된다.
 * [updated]가 null이면 삭제.
 */
data class ScheduleChange(
    val original: Schedule,
    val updated: Schedule?,
) {
    val isDelete: Boolean get() = updated == null
}

/** 일정 확인 카드 상태 */
enum class CardStatus { PENDING, REGISTERING, REGISTERED, DISMISSED }

/** 말풍선 아래 빠른 답장 버튼. 누르면 text가 내 메시지로 보내진다. */
data class QuickReply(val label: String, val text: String = label)

/** 채팅 화면에 쌓이는 항목 하나 */
sealed interface ChatMessage {
    val id: String
    val sentAt: LocalDateTime

    data class User(
        override val id: String,
        override val sentAt: LocalDateTime,
        val text: String,
    ) : ChatMessage

    /** 내가 + 로 보낸 사진. [uri]: 사진 선택기가 준 주소 (이 화면이 열려 있는 동안 볼 수 있다) */
    data class UserPhoto(
        override val id: String,
        override val sentAt: LocalDateTime,
        val uri: String,
    ) : ChatMessage

    data class Bot(
        override val id: String,
        override val sentAt: LocalDateTime,
        val text: String,
        val quickReplies: List<QuickReply> = emptyList(),
    ) : ChatMessage

    data class ScheduleCard(
        override val id: String,
        override val sentAt: LocalDateTime,
        val drafts: List<ScheduleDraft>,
        val status: CardStatus = CardStatus.PENDING,
    ) : ChatMessage

    /** 기존 일정 수정·삭제 확인 카드 */
    data class ChangeCard(
        override val id: String,
        override val sentAt: LocalDateTime,
        val changes: List<ScheduleChange>,
        val status: CardStatus = CardStatus.PENDING,
    ) : ChatMessage
}

/** 눈송이가 한 번에 내놓는 응답 조각 */
sealed interface BotOutput {
    data class Text(val text: String, val quickReplies: List<QuickReply> = emptyList()) : BotOutput
    data class ConfirmCard(val drafts: List<ScheduleDraft>) : BotOutput
    data class ChangeCard(val changes: List<ScheduleChange>) : BotOutput
}

/** 눈송이가 대답을 기다리는 질문 (다음 메시지를 어떻게 해석할지 정함) */
sealed interface PendingQuestion {
    /** 날짜나 시간이 빠진 일정을 채우는 중 */
    data class MissingInfo(val drafts: List<ScheduleDraft>) : PendingQuestion

    /**
     * "알림 보내줄까?"에 대한 답을 기다리는 중.
     * [daysBefore]가 비어 있으면 [remindDate]부터 매일 준비 알림, 있으면 [scheduleId] 일정의 "며칠 전" 알림에 더한다.
     */
    data class ReminderOffer(
        val remindDate: LocalDate,
        val eventDate: LocalDate,
        val title: String = "",
        val scheduleId: String? = null,
        val daysBefore: List<Int> = emptyList(),
    ) : PendingQuestion
}

/** 이미 있는 일정의 "며칠 전" 알림에 더할 날들 (예: 리눅스 시험에 3일 전·하루 전) */
data class ScheduleReminderDays(val scheduleId: String, val daysBefore: List<Int>)

/** 눈송이의 한 턴: 보낼 응답들 + 다음에 기다릴 질문 + (있으면) 새로 예약할 준비 알림 */
data class BotTurn(
    val outputs: List<BotOutput>,
    val pending: PendingQuestion? = null,
    val reminder: ChatReminder? = null,
    val reminderDays: ScheduleReminderDays? = null,
)
