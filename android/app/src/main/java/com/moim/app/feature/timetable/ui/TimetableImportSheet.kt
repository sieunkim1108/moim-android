package com.moim.app.feature.timetable.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.moim.app.R
import com.moim.app.feature.timetable.domain.Semester
import com.moim.app.feature.timetable.domain.Timetable
import com.moim.app.feature.timetable.domain.TimetableClass
import com.moim.app.ui.component.MoimPrimaryButton
import com.moim.app.ui.theme.ErrorRed
import com.moim.app.ui.theme.MoimDimens
import com.moim.app.ui.theme.MoimTheme
import com.moim.app.ui.theme.Navy
import com.moim.app.ui.theme.SurfaceContainerLow
import com.moim.app.ui.theme.TextPrimary
import com.moim.app.ui.theme.TextSecondary
import com.moim.app.ui.theme.White
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

private val EndDateText = DateTimeFormatter.ofPattern("yyyy.MM.dd (E)", Locale.KOREAN)

/**
 * 시간표 등록 시트. 사진에서 읽은 수업을 보여 주고, 학기와 종강일을 확인받아 저장한다.
 * (AI가 만든 내용은 사용자가 확인해야 저장된다는 앱 규칙을 따른다)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimetableImportSheet(
    photoUri: String,
    onSaved: (Timetable) -> Unit,
    onDismiss: () -> Unit,
    viewModel: TimetableImportViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(photoUri) { viewModel.onOpen(photoUri) }
    val close = {
        viewModel.onClose()
        onDismiss()
    }
    ModalBottomSheet(
        onDismissRequest = close,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = White,
    ) {
        TimetableImportContent(
            uiState = uiState,
            onRemove = viewModel::onRemove,
            onSemesterSelect = viewModel::onSemesterSelect,
            onEndDateSelect = viewModel::onEndDateSelect,
            onRetry = viewModel::onRetry,
            onSave = {
                viewModel.onSave { timetable ->
                    onSaved(timetable)
                    close()
                }
            },
            onClose = close,
        )
    }
}

@Composable
private fun TimetableImportContent(
    uiState: TimetableImportUiState,
    onRemove: (List<TimetableClass>) -> Unit,
    onSemesterSelect: (Semester) -> Unit,
    onEndDateSelect: (LocalDate) -> Unit,
    onRetry: () -> Unit,
    onSave: () -> Unit,
    onClose: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = MoimDimens.ScreenPadding)
            .padding(bottom = MoimDimens.SpaceMd)
            .navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(MoimDimens.SpaceMd),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.timetable_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = TextPrimary,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onClose) {
                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.common_close), tint = TextSecondary)
            }
        }
        when (uiState.step) {
            ImportStep.READING -> Message(stringResource(R.string.timetable_reading)) { CircularProgressIndicator(color = Navy) }
            ImportStep.NOT_TIMETABLE -> Message(stringResource(R.string.timetable_not_timetable)) { RetryButton(onRetry) }
            ImportStep.SERVER_ERROR -> Message(stringResource(R.string.timetable_server_error)) { RetryButton(onRetry) }
            ImportStep.READY -> ReadyContent(uiState, onRemove, onSemesterSelect, onEndDateSelect, onSave)
        }
    }
}

@Composable
private fun ReadyContent(
    uiState: TimetableImportUiState,
    onRemove: (List<TimetableClass>) -> Unit,
    onSemesterSelect: (Semester) -> Unit,
    onEndDateSelect: (LocalDate) -> Unit,
    onSave: () -> Unit,
) {
    var showDatePicker by rememberSaveable { mutableStateOf(false) }

    // 1. 읽은 수업: 과목·시간·강의실이 같으면 "월·수"로 묶어서 한 줄에
    SectionLabel(stringResource(R.string.timetable_classes, uiState.classes.distinctBy { it.title }.size))
    Column(verticalArrangement = Arrangement.spacedBy(MoimDimens.SpaceSm)) {
        uiState.classes.groupBy { it.copy(day = DayOfWeek.MONDAY) }.values.forEach { same ->
            ClassRow(same, onRemove = { onRemove(same) })
        }
    }

    // 2. 학기
    SectionLabel(stringResource(R.string.timetable_semester))
    Row(horizontalArrangement = Arrangement.spacedBy(MoimDimens.SpaceSm)) {
        uiState.semesters.forEach { semester ->
            FilterChip(
                selected = uiState.semester == semester,
                onClick = { onSemesterSelect(semester) },
                label = { Text(stringResource(R.string.timetable_semester_name, semester.year, semester.term)) },
            )
        }
    }

    // 3. 종강일: 꼭 골라야 등록할 수 있다
    SectionLabel(stringResource(R.string.timetable_end_date))
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(MoimDimens.CardRadius))
            .background(SurfaceContainerLow)
            .clickable { showDatePicker = true }
            .padding(MoimDimens.SpaceMd),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(Icons.Outlined.CalendarMonth, contentDescription = null, tint = Navy)
        Text(
            text = uiState.endsOn?.format(EndDateText) ?: stringResource(R.string.timetable_end_date_hint),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = if (uiState.endsOn == null) TextSecondary else Navy,
        )
    }

    Text(stringResource(R.string.timetable_note), style = MaterialTheme.typography.labelMedium, color = TextSecondary)
    if (uiState.saveFailed) {
        Text(stringResource(R.string.timetable_save_failed), style = MaterialTheme.typography.labelMedium, color = ErrorRed)
    }
    MoimPrimaryButton(
        text = stringResource(if (uiState.isSaving) R.string.timetable_saving else R.string.timetable_save),
        onClick = onSave,
        enabled = uiState.canSave,
    )

    if (showDatePicker) {
        EndDatePickerDialog(
            semester = uiState.semester,
            selected = uiState.endsOn,
            range = uiState.endRange,
            onDismiss = { showDatePicker = false },
            onConfirm = {
                onEndDateSelect(it)
                showDatePicker = false
            },
        )
    }
}

/** 월·수  프로그래밍언어론            [X]
 *         10:30~11:45 · 프라임관104 */
@Composable
private fun ClassRow(classes: List<TimetableClass>, onRemove: () -> Unit) {
    val first = classes.first()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(MoimDimens.CardRadius))
            .background(SurfaceContainerLow)
            .padding(start = MoimDimens.SpaceMd, top = MoimDimens.SpaceSm, bottom = MoimDimens.SpaceSm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = classes.map { it.day }.sorted().joinToString("·") { it.getDisplayName(TextStyle.SHORT, Locale.KOREAN) },
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = Navy,
            modifier = Modifier.widthIn(min = 36.dp),
        )
        Column(Modifier.weight(1f)) {
            Text(first.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = TextPrimary)
            Text(
                text = listOfNotNull("${first.start}~${first.end}", first.location).joinToString(" · "),
                style = MaterialTheme.typography.labelMedium,
                color = TextSecondary,
            )
        }
        IconButton(onClick = onRemove) {
            Icon(
                Icons.Filled.Close,
                contentDescription = stringResource(R.string.timetable_remove, first.title),
                tint = TextSecondary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = TextPrimary)
}

/** 읽는 중·실패 안내: 문구 한 줄과 그 아래 표시 하나 */
@Composable
private fun Message(text: String, content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = MoimDimens.SpaceXl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MoimDimens.SpaceMd),
    ) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = TextSecondary, textAlign = TextAlign.Center)
        Box { content() }
    }
}

@Composable
private fun RetryButton(onClick: () -> Unit) {
    TextButton(onClick = onClick) { Text(stringResource(R.string.timetable_retry), color = Navy, fontWeight = FontWeight.Bold) }
}

/** 종강일 달력. 처음에는 그 학기의 종강 달(6월/12월)을 보여 주고, 학기 밖의 날짜는 누를 수 없다 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EndDatePickerDialog(
    semester: Semester,
    selected: LocalDate?,
    range: ClosedRange<LocalDate>,
    onDismiss: () -> Unit,
    onConfirm: (LocalDate) -> Unit,
) {
    val endMonth = LocalDate.of(semester.year, if (semester.term == 1) 6 else 12, 1)
    // DatePicker는 UTC 기준 밀리초를 쓴다
    val state = rememberDatePickerState(
        initialSelectedDateMillis = selected?.toUtcMillis(),
        initialDisplayedMonthMillis = (selected ?: maxOf(endMonth, range.start)).toUtcMillis(),
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis.toUtcDate() in range
            override fun isSelectableYear(year: Int) = year in range.start.year..range.endInclusive.year
        },
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = { state.selectedDateMillis?.let { onConfirm(it.toUtcDate()) } ?: onDismiss() }) {
                Text(stringResource(R.string.common_confirm), color = Navy)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel), color = TextSecondary) }
        },
    ) {
        DatePicker(state = state)
    }
}

private fun LocalDate.toUtcMillis(): Long = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
private fun Long.toUtcDate(): LocalDate = Instant.ofEpochMilli(this).atZone(ZoneOffset.UTC).toLocalDate()

@Preview(showBackground = true, widthDp = 390)
@Composable
private fun TimetableImportContentPreview() {
    val start = LocalTime.of(10, 30)
    val end = LocalTime.of(11, 45)
    MoimTheme {
        TimetableImportContent(
            uiState = TimetableImportUiState(
                today = LocalDate.of(2026, 12, 1),
                step = ImportStep.READY,
                classes = listOf(
                    TimetableClass("프로그래밍언어론", DayOfWeek.MONDAY, start, end, "프라임관104"),
                    TimetableClass("생성형AI의이해", DayOfWeek.TUESDAY, start, end, "명신관701"),
                    TimetableClass("프로그래밍언어론", DayOfWeek.WEDNESDAY, start, end, "프라임관104"),
                ),
                endsOn = LocalDate.of(2026, 12, 21),
            ),
            onRemove = {},
            onSemesterSelect = {},
            onEndDateSelect = {},
            onRetry = {},
            onSave = {},
            onClose = {},
        )
    }
}
