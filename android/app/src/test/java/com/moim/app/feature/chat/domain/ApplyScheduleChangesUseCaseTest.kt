package com.moim.app.feature.chat.domain

import com.moim.app.core.data.FakeScheduleRepository
import com.moim.app.core.model.Schedule
import com.moim.app.core.model.ScheduleType
import com.moim.app.feature.chat.domain.model.ScheduleChange
import com.moim.app.feature.chat.domain.usecase.ApplyScheduleChangesUseCase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class ApplyScheduleChangesUseCaseTest {
    private val start = LocalDateTime.of(2026, 11, 9, 10, 0)
    private val old = Schedule("a", "시험", ScheduleType.EXAM, start, start.plusHours(1), memo = "그대로")
    private val repo = FakeScheduleRepository()
    private val apply = ApplyScheduleChangesUseCase(repo)

    @Test
    fun `수정하면 시간만 바뀌고 그 사이 고친 알림은 남는다`() = runBlocking {
        repo.addSchedules(listOf(old.copy(reminderDaysBefore = listOf(3))))
        val updated = old.copy(startAt = start.plusDays(1), endAt = start.plusDays(1).plusHours(1))
        assertTrue(apply(listOf(ScheduleChange(old, updated))).isSuccess)
        assertEquals(updated.copy(reminderDaysBefore = listOf(3)), repo.observeSchedules().first().single())
    }

    @Test
    fun `삭제와 이미 없는 일정`() = runBlocking {
        repo.addSchedules(listOf(old))
        assertTrue(apply(listOf(ScheduleChange(old, null))).isSuccess)
        assertTrue(repo.observeSchedules().first().isEmpty())
        assertTrue(apply(listOf(ScheduleChange(old, old))).isFailure)
    }
}
