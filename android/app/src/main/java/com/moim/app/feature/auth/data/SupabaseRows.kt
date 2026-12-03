package com.moim.app.feature.auth.data

import com.moim.app.core.model.NotificationPrefs
import com.moim.app.core.model.PlanningType
import com.moim.app.core.model.Visibility
import com.moim.app.feature.auth.domain.model.UserProfile
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/*
 * Supabase 테이블 한 줄을 그대로 옮긴 데이터 클래스 (DTO).
 * 화면에서 쓰는 모델(UserProfile)과 분리해 두면, DB 컬럼 이름이 바뀌어도 여기만 고치면 된다.
 */

@Serializable
internal data class ProfileRow(
    val id: String,
    @SerialName("student_id") val studentId: String,
    @SerialName("school_email") val schoolEmail: String,
    val name: String,
    val college: String,
    val major: String,
    @SerialName("planning_type") val planningType: String,
    @SerialName("default_visibility") val defaultVisibility: String,
    @SerialName("avatar_url") val avatarUrl: String? = null,
)

@Serializable
internal data class NotificationPrefsRow(
    @SerialName("exam_days_before") val examDaysBefore: Int,
    @SerialName("assignment_days_before") val assignmentDaysBefore: Int,
    @SerialName("appointment_days_before") val appointmentDaysBefore: Int,
    // 여러 개 고른 알림 시점 (null = 예전처럼 위의 값 하나만)
    @SerialName("exam_days") val examDays: List<Int>? = null,
    @SerialName("assignment_days") val assignmentDays: List<Int>? = null,
    @SerialName("appointment_days") val appointmentDays: List<Int>? = null,
)

/** profiles 수정용 (학번·학교 이메일은 넣지 않는다) */
@Serializable
internal data class ProfilePatch(
    val name: String,
    val college: String,
    val major: String,
    @SerialName("planning_type") val planningType: String,
    @SerialName("default_visibility") val defaultVisibility: String,
)

/** 프로필 사진 주소만 바꿀 때 */
@Serializable
internal data class ProfilePhotoPatch(@SerialName("avatar_url") val avatarUrl: String?)

/** Storage에서 프로필 사진을 넣는 버킷 이름 (마이그레이션 20261126000001과 같아야 한다) */
internal const val AVATAR_BUCKET = "avatars"

/** Edge Function verify-email-code 응답 */
@Serializable
internal data class VerifyEmailResponse(val verified: Boolean)

internal fun planningTypeOf(db: String) = PlanningType.entries.firstOrNull { it.dbValue == db } ?: PlanningType.EARLY
internal fun visibilityOf(db: String) = Visibility.entries.firstOrNull { it.dbValue == db } ?: Visibility.FRIENDS

internal fun NotificationPrefsRow.toModel() = NotificationPrefs(
    examDaysBefore = examDaysBefore,
    assignmentDaysBefore = assignmentDaysBefore,
    appointmentDaysBefore = appointmentDaysBefore,
    examDays = examDays?.toSet() ?: setOf(examDaysBefore),
    assignmentDays = assignmentDays?.toSet() ?: setOf(assignmentDaysBefore),
    appointmentDays = appointmentDays?.toSet() ?: setOf(appointmentDaysBefore),
)

internal fun NotificationPrefs.toRow() = NotificationPrefsRow(
    examDaysBefore = examDaysBefore,
    assignmentDaysBefore = assignmentDaysBefore,
    appointmentDaysBefore = appointmentDaysBefore,
    examDays = examDays.sorted(),
    assignmentDays = assignmentDays.sorted(),
    appointmentDays = appointmentDays.sorted(),
)

internal fun ProfileRow.toModel(prefs: NotificationPrefsRow?): UserProfile {
    val type = planningTypeOf(planningType)
    return UserProfile(
        id = id,
        studentId = studentId,
        name = name,
        college = college,
        major = major,
        planningType = type,
        defaultVisibility = visibilityOf(defaultVisibility),
        schoolEmail = schoolEmail,
        notificationPrefs = prefs?.toModel() ?: type.defaultPrefs,
        avatarUrl = avatarUrl,
    )
}
