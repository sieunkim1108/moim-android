package com.moim.app.feature.chat.domain.usecase

import com.moim.app.core.data.ScheduleRepository
import com.moim.app.core.model.ChatReminder
import com.moim.app.core.model.Schedule
import com.moim.app.core.model.ScheduleSource
import com.moim.app.core.model.ScheduleType
import com.moim.app.core.model.Visibility
import com.moim.app.core.reminder.ChatReminderStore
import com.moim.app.feature.chat.domain.model.ScheduleChange
import com.moim.app.feature.chat.domain.model.ScheduleDraft
import kotlinx.coroutines.flow.first
import javax.inject.Inject

/**
 * 확인 카드의 일정들을 실제로 저장한다.
 * 저장 직전에 한 번 더 검사: 날짜·시간이 빠진 일정은 저장하지 않는다.
 */
class RegisterDraftsUseCase @Inject constructor(
    private val scheduleRepository: ScheduleRepository,
) {
    suspend operator fun invoke(drafts: List<ScheduleDraft>, visibility: Visibility): Result<List<Schedule>> {
        val schedules = drafts.filter { it.isComplete }.map { it.toSchedule(visibility) }
        if (schedules.isEmpty()) return Result.failure(IllegalArgumentException("저장할 일정이 없어요"))
        return scheduleRepository.addSchedules(schedules).map { schedules }
    }

    private fun ScheduleDraft.toSchedule(visibility: Visibility): Schedule {
        val start = requireNotNull(date).atTime(requireNotNull(time))
        // 마감 일정은 시작=끝, 나머지는 기본 1시간 (수업은 75분)
        val end = when {
            isDeadline -> start
            type == ScheduleType.CLASS -> start.plusMinutes(75)
            else -> start.plusHours(1)
        }
        return Schedule(
            id = id,
            title = title,
            type = type,
            startAt = start,
            endAt = end,
            isDeadline = isDeadline,
            visibility = visibility,
            source = ScheduleSource.CHAT,
        )
    }
}

/**
 * 확인 카드의 수정·삭제를 실제로 반영한다. 사용자가 [수정하기]/[삭제하기]를 눌렀을 때만 부른다.
 * 중간에 실패하면 멈추고 실패를 돌려준다 (다시 눌러도 안전: 이미 바뀐 것은 같은 값으로 다시 쓰인다).
 */
class ApplyScheduleChangesUseCase @Inject constructor(
    private val scheduleRepository: ScheduleRepository,
) {
    suspend operator fun invoke(changes: List<ScheduleChange>): Result<Unit> {
        // 카드가 뜬 뒤 캘린더에서 고친 값(알림·공개 범위 등)을 덮어쓰지 않게 지금 일정을 다시 읽는다
        val current = scheduleRepository.observeSchedules().first().associateBy { it.id }
        for (change in changes) {
            val updated = change.updated
            val result = if (updated == null) {
                scheduleRepository.deleteSchedule(change.original.id)
            } else {
                val now = current[updated.id]
                    ?: return Result.failure(NoSuchElementException("이미 없어진 일정이에요"))
                scheduleRepository.updateSchedule(
                    now.copy(
                        title = updated.title,
                        startAt = updated.startAt,
                        endAt = updated.endAt,
                        allDay = updated.allDay,
                        location = updated.location,
                    ),
                )
            }
            if (result.isFailure) return result
        }
        return Result.success(Unit)
    }
}

/** 바뀌거나 지워진 일정의 준비 알림을 정리한다 (예전 날짜에 알림이 울리지 않게) */
class SyncChatRemindersUseCase @Inject constructor(
    private val store: ChatReminderStore,
) {
    suspend operator fun invoke(changes: List<ScheduleChange>) = changes.forEach { change ->
        store.replace(
            title = change.original.title,
            eventDate = change.original.startAt.toLocalDate(),
            newTitle = change.updated?.title,
            newEventDate = change.updated?.startAt?.toLocalDate(),
        )
    }
}

/** 눈송이의 알림 제안을 받아들였을 때: 준비 알림을 저장한다 (예약은 ReminderSyncer가 알아서 맞춘다) */
class SaveChatReminderUseCase @Inject constructor(
    private val store: ChatReminderStore,
) {
    suspend operator fun invoke(reminder: ChatReminder) = store.add(reminder)
}
