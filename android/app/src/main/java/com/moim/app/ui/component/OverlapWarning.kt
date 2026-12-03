package com.moim.app.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.moim.app.core.model.Schedule
import com.moim.app.ui.theme.PastelYellow
import com.moim.app.ui.theme.PastelYellowText
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 겹치는 일정이 있으면 노란 경고 줄 하나. 없으면 아무것도 안 그린다. */
@Composable
fun OverlapWarning(conflicts: List<Schedule>, modifier: Modifier = Modifier) {
    if (conflicts.isEmpty()) return
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(PastelYellow)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.WarningAmber, contentDescription = null, tint = PastelYellowText, modifier = Modifier.size(16.dp))
        Text(overlapText(conflicts), style = MaterialTheme.typography.labelMedium, color = PastelYellowText)
    }
}

private val StartFormat = DateTimeFormatter.ofPattern("a h:mm", Locale.KOREAN)
private val EndFormat = DateTimeFormatter.ofPattern("h:mm", Locale.KOREAN)

/** 예: "'팀플 회의'(오후 2:00~3:00)와 시간이 겹쳐요", 여러 개면 "… 외 1개와 시간이 겹쳐요" */
fun overlapText(conflicts: List<Schedule>): String {
    val first = conflicts.first()
    val range = "${first.startAt.format(StartFormat)}~${first.endAt.format(EndFormat)}"
    val more = if (conflicts.size > 1) " 외 ${conflicts.size - 1}개" else ""
    return "'${first.title}'($range)$more 일정과 시간이 겹쳐요"
}
