package com.moim.app.feature.meetup.data

import com.moim.app.feature.meetup.domain.MeetupIntentDetector
import com.moim.app.feature.meetup.domain.MeetupIntentResult
import java.time.LocalDate
import javax.inject.Inject

/**
 * 키워드 규칙으로 모임 얘기를 찾는다 (예전 SendRoomMessageUseCase.isMeetupTalk 그대로).
 * AI 서버가 없거나 실패했을 때 쓴다. 제목·기간은 알아내지 못한다.
 */
class KeywordMeetupIntentDetector @Inject constructor() : MeetupIntentDetector {
    override suspend fun detect(message: String, today: LocalDate): MeetupIntentResult? =
        if (isMeetupTalk(message)) MeetupIntentResult() else null

    companion object {
        // "모이자/모여", "보자/볼까", "만날"도 모임 얘기로 본다 ("내일 7시 모이자")
        private val MEETUP_WORDS = listOf(
            "언제", "놀자", "모임", "만나", "만날", "회의", "모이", "모여", "보자", "볼까", "시간 돼", "시간돼",
        )

        fun isMeetupTalk(text: String): Boolean = MEETUP_WORDS.any { it in text }
    }
}
