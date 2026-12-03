package com.moim.app.feature.meetup.domain

import com.moim.app.feature.chat.domain.KoreanDateParser
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * 단체방에서 "모임 잡자"는 말을 알아챘을 때의 결과 (AI 서버 /meetup/intent 응답 + 코드로 계산한 시간).
 * [title]: 모임 이름 추측 (예: 팀플 회의). 모르면 null → "방이름 모임"
 * [periodStart]~[periodEnd]: 원하는 기간. 말 안 했으면 null → 앞으로 2주
 * [proposedAt]: "내일 7시 모이자"처럼 시간까지 말했을 때 그 시각. 있으면 추천 대신 이 시간을 확인한다
 */
data class MeetupIntentResult(
    val title: String? = null,
    val periodStart: LocalDate? = null,
    val periodEnd: LocalDate? = null,
    val proposedAt: LocalDateTime? = null,
    val timeHint: LocalTime? = null, // 말한 시각 ("2시에"). 날짜를 못 정해도 추천 시간대를 맞추는 데 쓴다
) {
    val period: ClosedRange<LocalDate>? get() = periodStart?.let { it..(periodEnd ?: it) }
}

/**
 * 단체방 메시지가 모임 잡기인지 판단한다.
 * AI 서버가 있으면 서버의 Claude(Haiku)가, 없거나 실패하면 키워드 규칙이 판단한다.
 */
interface MeetupIntentDetector {
    /** 모임 얘기면 결과, 아니면 null */
    suspend fun detect(message: String, today: LocalDate): MeetupIntentResult?
}

/**
 * 메시지 속 날짜·시간은 코드(KoreanDateParser)로 다시 계산한다 (프로젝트 규칙: AI가 준 날짜를 그대로 믿지 않는다).
 * - 날짜 + 시간 ("내일 7시", "2주 뒤 7시") → proposedAt (그 시간 확인 카드)
 * - 시간만 ("7시에 보자") → 오늘 그 시각. 이미 지났으면 시간 없는 것으로 본다 (추측해서 내일로 넘기지 않는다)
 * - 주 ("다음 주에", "이번 주말", "2주 뒤에") → 그 주(주말) 안에서 추천
 * - 하루 ("토요일에 보자") → 그날 하루 안에서 추천
 * 코드가 못 알아본 기간("다음 달 초")은 AI가 준 기간을 그대로 쓴다.
 */
object MeetupTimeParser {
    fun apply(intent: MeetupIntentResult, message: String, now: LocalDateTime): MeetupIntentResult {
        val today = now.toLocalDate()
        val date = KoreanDateParser.findDate(message, today)?.value
        val week = KoreanDateParser.findWeek(message, today)
        val time = KoreanDateParser.findTime(message)?.value
        // "다음 주 7시"처럼 주만 말하고 날짜가 없으면 오늘로 짐작하지 않는다
        val at = time?.takeIf { date != null || week == null }
            ?.let { (date ?: today).atTime(it) }
            ?.takeIf { it.isAfter(now) }
        // 말한 시각은 항상 기억해 둔다 → 추천 카드도 그 시간대(오전/오후/저녁)에서 고른다
        val base = intent.copy(timeHint = time ?: intent.timeHint)
        return when {
            at != null -> base.copy(proposedAt = at)
            week != null && !week.endInclusive.isBefore(today) ->
                base.copy(periodStart = maxOf(week.start, today), periodEnd = week.endInclusive)
            date != null && !date.isBefore(today) -> base.copy(periodStart = date, periodEnd = date)
            else -> base
        }
    }
}
