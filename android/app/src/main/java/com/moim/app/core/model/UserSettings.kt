package com.moim.app.core.model

/*
 * 여러 기능(회원가입, 프로필, 캘린더)에서 같이 쓰는 사용자 설정 모델.
 * dbValue는 Supabase 테이블에 저장할 문자열 값이다.
 */

/**
 * 항목별로 며칠 전에 알림을 받을지 (notification_prefs 테이블). 0 = 당일.
 * - examDays 등(Set): 실제로 쓰는 값. 여러 개 고를 수 있다 (프로필 설정)
 * - examDaysBefore 등(Int): 대표값 하나 (회원가입 화면·AI 서버에 보내는 값). 고른 것 중 가장 이른 알림
 */
data class NotificationPrefs(
    val examDaysBefore: Int,
    val assignmentDaysBefore: Int,
    val appointmentDaysBefore: Int,
    val examDays: Set<Int> = setOf(examDaysBefore),
    val assignmentDays: Set<Int> = setOf(assignmentDaysBefore),
    val appointmentDays: Set<Int> = setOf(appointmentDaysBefore),
) {
    /** 고른 알림 시점을 바꾸고 대표값도 맞춘다 (전부 끄면 대표값은 그대로 두고 알림만 안 감) */
    fun withDays(
        exam: Set<Int> = examDays,
        assignment: Set<Int> = assignmentDays,
        appointment: Set<Int> = appointmentDays,
    ) = copy(
        examDays = exam,
        assignmentDays = assignment,
        appointmentDays = appointment,
        examDaysBefore = exam.maxOrNull() ?: examDaysBefore,
        assignmentDaysBefore = assignment.maxOrNull() ?: assignmentDaysBefore,
        appointmentDaysBefore = appointment.maxOrNull() ?: appointmentDaysBefore,
    )
}

/** 알림 시점 선택지 */
object ReminderChoices {
    /** 프로필·일정 등록: 모든 유형에서 당일/1일/3일/7일 전 (여러 개 선택) */
    val all = listOf(0, 1, 3, 7)

    /** 회원가입 화면(하나만 고름)에서 쓰는 선택지 */
    val examOrAssignment = listOf(1, 3, 7)
    val appointment = listOf(0, 1, 3)
}

/** 일정 성향 4종 (profiles.planning_type) */
enum class PlanningType(val dbValue: String, val defaultPrefs: NotificationPrefs) {
    EARLY("early", NotificationPrefs(examDaysBefore = 7, assignmentDaysBefore = 7, appointmentDaysBefore = 1)),
    THREE_DAY("three_day", NotificationPrefs(examDaysBefore = 3, assignmentDaysBefore = 3, appointmentDaysBefore = 1)),
    CRAMMING("cramming", NotificationPrefs(examDaysBefore = 1, assignmentDaysBefore = 1, appointmentDaysBefore = 1)),
    PLANNER("planner", NotificationPrefs(examDaysBefore = 3, assignmentDaysBefore = 3, appointmentDaysBefore = 1)),
}

/** 일정 공개 범위 (profiles.default_visibility, schedules.visibility) */
enum class Visibility(val dbValue: String) {
    PUBLIC("public"),
    FRIENDS("friends"),
    GROUP("group"), // 고른 단체 DM 방의 멤버에게만 공개 (schedule_shared_rooms)
    PRIVATE("private"),
    ;

    companion object {
        /** 회원가입(S-04)에서 고르는 기본 공개 범위. 그룹공개는 일정마다 그룹을 골라야 해서 뺀다. */
        val signUpChoices = listOf(PUBLIC, FRIENDS, PRIVATE)
    }
}
