package com.moim.app.feature.chat.domain

import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/**
 * 눈송이가 알림을 제안하고 받아들였을 때 하는 말.
 * AI 서버가 "이 일정에 이렇게 알림 걸까?"(card_type=reminder)를 주면 앱이 이 문장으로 묻는다.
 * - 매일 알림(준비 알림): [dailyFrom]부터 일정 전날까지 매일 오전 9시
 * - 며칠 전 알림(일정 알림): 일정의 알림 칩(당일·1·3·7일 전)에 더한다
 */
object ReminderOffers {

    fun question(title: String, eventDate: LocalDate, dailyFrom: LocalDate?, daysBefore: List<Int>): String {
        if (dailyFrom != null) {
            val last = eventDate.minusDays(1)
            return if (dailyFrom >= last) {
                "'$title' 전날인 ${md(last)} 오전 9시에 알려줄까?"
            } else {
                "${md(dailyFrom)}부터 ${md(last)}까지 매일 오전 9시에 '$title' 챙겨줄까?"
            }
        }
        return "'$title' ${daysText(daysBefore)}에 알려줄까?"
    }

    fun accepted(eventDate: LocalDate, dailyFrom: LocalDate?, daysBefore: List<Int>): String =
        if (dailyFrom != null) {
            "좋아! ${md(dailyFrom)}부터 매일 오전 9시에 챙겨줄게 💙"
        } else {
            "좋아! ${daysText(daysBefore)}에 알려줄게 💙 (${md(eventDate)} 일정)"
        }

    /** [3, 1, 0] → "3일 전·하루 전·당일" */
    fun daysText(daysBefore: List<Int>): String = daysBefore.sortedDescending().joinToString("·") {
        when (it) {
            0 -> "당일"
            1 -> "하루 전"
            else -> "${it}일 전"
        }
    }

    /** 12/5(토) */
    fun md(date: LocalDate): String =
        "${date.monthValue}/${date.dayOfMonth}(${date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.KOREAN)})"
}
