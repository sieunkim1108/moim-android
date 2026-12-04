package com.moim.app.feature.chat.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.moim.app.R
import com.moim.app.ui.component.OverlapWarning
import com.moim.app.core.model.Schedule
import com.moim.app.core.model.ScheduleType
import com.moim.app.feature.chat.domain.model.CardStatus
import com.moim.app.feature.chat.domain.model.ScheduleChange
import com.moim.app.ui.theme.ErrorRed
import com.moim.app.ui.theme.MoimDimens
import com.moim.app.ui.theme.MoimTheme
import com.moim.app.ui.theme.Navy
import com.moim.app.ui.theme.OutlineVariant
import com.moim.app.ui.theme.PastelMintText
import com.moim.app.ui.theme.SurfaceContainerHigh
import com.moim.app.ui.theme.SurfaceContainerLow
import com.moim.app.ui.theme.TextPrimary
import com.moim.app.ui.theme.TextSecondary
import com.moim.app.ui.theme.White
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val DayFormat = DateTimeFormatter.ofPattern("M/d(E)", Locale.KOREAN)
private val TimeFormat = DateTimeFormatter.ofPattern("M/d(E) a h:mm", Locale.KOREAN)
private val EndFormat = DateTimeFormatter.ofPattern("a h:mm", Locale.KOREAN)

/**
 * 기존 일정 수정·삭제 확인 카드.
 * 규칙: 여기서 [수정하기]/[삭제하기]를 눌러야 실제 일정이 바뀐다.
 */
@Composable
fun ScheduleChangeCard(
    changes: List<ScheduleChange>,
    status: CardStatus,
    onApply: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    conflicts: Map<String, List<Schedule>> = emptyMap(), // 원래 일정 id → 바뀐 시간과 겹치는 다른 일정
) {
    val isDelete = changes.all { it.isDelete }
    Surface(
        color = White,
        shape = RoundedCornerShape(MoimDimens.CardRadius),
        shadowElevation = 1.dp,
        modifier = modifier.widthIn(max = MoimDimens.ChatBubbleMaxWidth),
    ) {
        Column(
            modifier = Modifier.padding(MoimDimens.SpaceMd),
            verticalArrangement = Arrangement.spacedBy(MoimDimens.SpaceSm),
        ) {
            changes.forEach { change ->
                ChangeItem(change)
                if (status == CardStatus.PENDING) OverlapWarning(conflicts[change.original.id].orEmpty())
            }
            HorizontalDivider(color = OutlineVariant, modifier = Modifier.padding(vertical = MoimDimens.SpaceXs))
            when (status) {
                CardStatus.PENDING -> Row(horizontalArrangement = Arrangement.spacedBy(MoimDimens.SpaceSm)) {
                    Button(
                        onClick = onApply,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isDelete) ErrorRed else Navy,
                            contentColor = White,
                        ),
                        shape = RoundedCornerShape(MoimDimens.InputRadius),
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp),
                    ) {
                        Text(
                            stringResource(if (isDelete) R.string.card_delete else R.string.card_update),
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                    Button(
                        onClick = onCancel,
                        colors = ButtonDefaults.buttonColors(containerColor = SurfaceContainerHigh, contentColor = TextPrimary),
                        shape = RoundedCornerShape(MoimDimens.InputRadius),
                        modifier = Modifier.height(44.dp),
                    ) {
                        Text(stringResource(R.string.card_cancel), style = MaterialTheme.typography.labelLarge)
                    }
                }
                CardStatus.REGISTERING -> ResultBox {
                    CircularProgressIndicator(color = Navy, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
                }
                CardStatus.REGISTERED -> ResultBox {
                    Text(
                        stringResource(if (isDelete) R.string.card_deleted else R.string.card_updated),
                        style = MaterialTheme.typography.labelLarge,
                        color = PastelMintText,
                    )
                }
                CardStatus.DISMISSED -> ResultBox {
                    Text(
                        stringResource(R.string.card_cancelled),
                        style = MaterialTheme.typography.labelLarge,
                        color = TextSecondary,
                    )
                }
            }
        }
    }
}

@Composable
private fun ResultBox(content: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(44.dp),
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** 삭제: 지울 일정 / 수정: 이전 값(취소선)과 바뀐 값 */
@Composable
private fun ChangeItem(change: ScheduleChange) {
    val shown = change.updated ?: change.original
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(MoimDimens.InputRadius))
            .background(SurfaceContainerLow)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(shown.title, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
        if (change.updated == null) {
            Text(change.original.summary(), style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        } else {
            val titleChanged = change.original.title != change.updated.title
            val before = if (titleChanged) "${change.original.title} · ${change.original.summary()}" else change.original.summary()
            Text(
                stringResource(R.string.card_before, before),
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
                textDecoration = TextDecoration.LineThrough,
            )
            Text(
                stringResource(R.string.card_after, change.updated.summary()),
                style = MaterialTheme.typography.bodySmall,
                color = Navy,
            )
        }
    }
}

/** "11/9(월) 오전 10:00~오전 11:00 · 명신관" */
@Composable
private fun Schedule.summary(): String {
    val time = when {
        allDay -> stringResource(R.string.card_all_day, startAt.format(DayFormat))
        isDeadline -> stringResource(R.string.card_deadline_suffix, startAt.format(TimeFormat))
        endAt == startAt -> startAt.format(TimeFormat)
        else -> "${startAt.format(TimeFormat)}~${endAt.format(EndFormat)}"
    }
    return listOfNotNull(time, location?.takeIf { it.isNotBlank() }).joinToString(" · ")
}

@Preview(showBackground = true, backgroundColor = 0xFFEDF5FF)
@Composable
private fun ScheduleChangeCardPreview() {
    val start = LocalDateTime.of(2026, 11, 9, 10, 0)
    val old = Schedule("1", "데이터 분석 시험", ScheduleType.EXAM, start, start.plusHours(1))
    val new = old.copy(startAt = start.plusDays(1), endAt = start.plusDays(1).plusHours(1))
    MoimTheme {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ScheduleChangeCard(listOf(ScheduleChange(old, new)), CardStatus.PENDING, onApply = {}, onCancel = {})
            ScheduleChangeCard(listOf(ScheduleChange(old, null)), CardStatus.PENDING, onApply = {}, onCancel = {})
        }
    }
}
