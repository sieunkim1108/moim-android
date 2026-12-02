package com.moim.app.feature.meetup.data

import com.moim.app.feature.meetup.domain.model.BusyBlock
import com.moim.app.feature.meetup.domain.model.MeetupCandidate
import com.moim.app.feature.meetup.domain.model.MeetupMember
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

/** 설명 문장은 실제 일정으로 확인되는 말만 해야 한다 */
class FakeMeetupExplainerTest {
    private val day = LocalDate.of(2026, 12, 2) // 수요일
    private fun t(h: Int) = LocalTime.of(h, 0)
    private fun member(id: String, vararg busy: Pair<Int, Int>) =
        MeetupMember(id, "김$id", false, busy.map { BusyBlock(day, t(it.first), t(it.second), null) })
    private fun slot(start: Int, end: Int, ids: List<String>, total: Int) = MeetupCandidate(day, t(start), t(end), ids, total)
    private val explainer = FakeMeetupExplainer()

    @Test
    fun saysRightAfterOnlyWhenEveryonesBlockEndsJustBefore() {
        val members = listOf(member("a", 13 to 15), member("b", 12 to 14))
        val text = explainer.explainOne(slot(15, 17, listOf("a", "b"), 2), members)
        assertTrue(text.contains("앞 일정이 끝나고"))
    }

    @Test
    fun doesNotClaimRightAfterWhenSomeoneWasFreeAllMorning() {
        val members = listOf(member("a", 13 to 15), member("b"))
        val text = explainer.explainOne(slot(15, 17, listOf("a", "b"), 2), members)
        assertTrue(!text.contains("끝나고 1시간"))
        assertTrue(!text.contains("수업") && !text.contains("도서관"))
    }

    @Test
    fun namesWhoIsBusy() {
        val members = listOf(member("a"), member("b", 15 to 16))
        val text = explainer.explainOne(slot(15, 17, listOf("a"), 2), members)
        assertTrue(text.startsWith("김b 님은"))
    }

    @Test
    fun emptyDay() {
        val members = listOf(member("a"), member("b"))
        assertEquals("이날은 2명 모두 등록된 일정이 없어요.", explainer.explainOne(slot(15, 17, listOf("a", "b"), 2), members))
    }
}
