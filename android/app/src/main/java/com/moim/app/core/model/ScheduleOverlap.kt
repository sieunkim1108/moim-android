package com.moim.app.core.model

import java.time.LocalDateTime

/**
 * 새로 넣거나 바꾸려는 시간이 내 기존 일정과 겹치는지 찾는다. (화면에 "겹쳐요" 경고를 띄울 때 사용)
 * - 겹침 기준: 두 구간 [start, end)가 조금이라도 포개지면 겹침. 딱 붙어 있는 건(2~3시, 3~4시) 안 겹침.
 * - 제외: 마감 일정(시작=끝이라 시간을 차지하지 않음), 종일 일정, 지금 수정 중인 그 일정 자신.
 * 경고만 할 뿐 저장을 막지는 않는다 (겹치게 잡는 게 의도일 수도 있으니까).
 */
object ScheduleOverlap {

    fun find(
        start: LocalDateTime,
        end: LocalDateTime,
        schedules: List<Schedule>,
        excludeId: String? = null,
    ): List<Schedule> {
        if (!end.isAfter(start)) return emptyList()
        return schedules
            .asSequence()
            .filter { it.id != excludeId && !it.isDeadline && !it.allDay && it.endAt.isAfter(it.startAt) }
            .filter { it.startAt < end && start < it.endAt }
            .distinctBy { it.id } // 여러 날에 걸친 일정은 날짜별 목록에 중복으로 들어 있을 수 있다
            .sortedBy { it.startAt }
            .toList()
    }

    /** 바뀔 일정 [target]이 다른 일정과 겹치는지 (자기 자신은 제외) */
    fun find(target: Schedule, schedules: List<Schedule>): List<Schedule> =
        if (target.isDeadline || target.allDay) emptyList()
        else find(target.startAt, target.endAt, schedules, excludeId = target.id)
}
