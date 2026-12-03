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
 *
 * 코드와 AI가 서로 다른 기간을 말하면:
 * - 겹치면 → 코드 (AI가 "2주 뒤"를 "오늘부터 2주"처럼 넓게 잡는 실수가 있어서, 정확한 계산을 믿는다)
 * - 안 겹치면 → AI (코드는 글자만 본다. "다음 주는 안 되고 주말에"에서 "다음 주"만 집어 드는 실수를 AI가 문맥으로 바로잡는다)
 */
object MeetupTimeParser {
    fun apply(intent: MeetupIntentResult, message: String, now: LocalDateTime): MeetupIntentResult {
        val today = now.toLocalDate()
        val date = KoreanDateParser.findDate(message, today)?.value
        val week = KoreanDateParser.findWeek(message, today)
        val time = KoreanDateParser.findTime(message)?.value
        // 코드가 찾은 기간 (주 > 하루), AI가 준 기간 (둘 다 지난 기간이면 없는 것으로)
        val codePeriod: ClosedRange<LocalDate>? = when {
            week != null && !week.endInclusive.isBefore(today) -> maxOf(week.start, today)..week.endInclusive
            date != null && !date.isBefore(today) -> date..date
            else -> null
        }
        val aiPeriod = intent.period?.takeIf { !it.endInclusive.isBefore(today) }
        // 서로 안 겹치면 코드가 문맥을 놓친 것 → AI를 믿는다
        val useAi = aiPeriod != null && codePeriod != null &&
            (aiPeriod.endInclusive.isBefore(codePeriod.start) || codePeriod.endInclusive.isBefore(aiPeriod.start))
        val aiDay = aiPeriod?.start?.takeIf { it == aiPeriod.endInclusive } // AI가 하루를 짚었으면 그날
        // 확인 카드에 쓸 "그날": 고른 기간 안에 있는 날만 (예: "다음 주는 바쁘고 12일 토요일"에서
        // 코드는 '토요일'을 이번 주 토요일로 읽지만 다음 주 기간 밖이라 버리고, 기간 안인 AI의 12일을 쓴다)
        val day: LocalDate? = if (useAi) {
            aiDay
        } else {
            listOfNotNull(date, aiDay).firstOrNull { codePeriod == null || it in codePeriod }
        }
        val hasWeek = if (useAi) aiDay == null else week != null

        // "다음 주 7시"처럼 주만 말하고 날짜가 없으면 오늘로 짐작하지 않는다
        val at = time?.takeIf { day != null || !hasWeek }
            ?.let { (day ?: today).atTime(it) }
            ?.takeIf { it.isAfter(now) }
        // 말한 시각은 항상 기억해 둔다 → 추천 카드도 그 시간대(오전/오후/저녁)에서 고른다
        val base = intent.copy(timeHint = time ?: intent.timeHint)
        return when {
            at != null -> base.copy(proposedAt = at)
            useAi -> base.copy(periodStart = maxOf(aiPeriod!!.start, today), periodEnd = aiPeriod.endInclusive)
            codePeriod != null -> base.copy(periodStart = codePeriod.start, periodEnd = codePeriod.endInclusive)
            else -> base
        }
    }
}
