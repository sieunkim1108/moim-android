package com.moim.app.feature.dm.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.EventAvailable
import androidx.compose.material.icons.outlined.HowToVote
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.moim.app.R
import com.moim.app.feature.dm.domain.model.RoomMember
import com.moim.app.feature.meetup.domain.model.MeetupVote
import com.moim.app.feature.meetup.domain.model.VoteOption
import com.moim.app.ui.theme.MoimTheme
import com.moim.app.ui.theme.Navy
import com.moim.app.ui.theme.OutlineVariant
import com.moim.app.ui.theme.PastelMint
import com.moim.app.ui.theme.PastelMintText
import com.moim.app.ui.theme.SecondaryContainer
import com.moim.app.ui.theme.SurfaceContainerLow
import com.moim.app.ui.theme.TextPrimary
import com.moim.app.ui.theme.TextSecondary
import com.moim.app.ui.theme.White
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val DayTimeFormat = DateTimeFormatter.ofPattern("M/d(E) a h:mm", Locale.KOREAN)
private val TimeOnlyFormat = DateTimeFormatter.ofPattern("h:mm", Locale.KOREAN)

/**
 * 단톡방 모임 시간 투표 카드.
 * - 후보 한 칸을 누르면 투표 ↔ 취소 (여러 개 골라도 됨: "가능한 시간 모두")
 * - 칸마다 표 수 막대 + 투표한 사람 이름
 * - 만든 사람에게만 [○○ 시간으로 확정하기] 버튼 (표를 가장 많이 받은 시간)
 * - 확정되면 확정된 시간에 ✓, 더 이상 누를 수 없다
 */
@Composable
fun MeetupVoteCard(
    vote: MeetupVote,
    members: List<RoomMember>,
    onToggle: (VoteOption) -> Unit,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier,
    onCancel: () -> Unit = {},
) {
    var askCancel by remember { mutableStateOf(false) }
    val total = members.size.coerceAtLeast(1)
    val names = members.associate { it.id to if (it.isMe) "나" else it.name.givenName() }
    val leading = vote.leadingOption

    Surface(
        color = White,
        shape = RoundedCornerShape(28.dp),
        shadowElevation = 1.dp,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // 머리: 아이콘 + 제목 + 안내
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(if (vote.isConfirmed) PastelMint else SecondaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (vote.isConfirmed) Icons.Outlined.EventAvailable else Icons.Outlined.HowToVote,
                        contentDescription = null,
                        tint = if (vote.isConfirmed) PastelMintText else Navy,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(vote.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = TextPrimary)
                    Text(
                        stringResource(
                            when {
                                vote.isConfirmed -> R.string.vote_confirmed_hint
                                vote.isCancelled -> R.string.vote_cancelled_hint
                                else -> R.string.vote_hint
                            },
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = TextSecondary,
                    )
                }
            }

            vote.options.forEach { option ->
                VoteOptionRow(
                    option = option,
                    total = total,
                    voterNames = option.voterIds.mapNotNull { names[it] },
                    confirmed = vote.confirmedOptionId == option.id,
                    enabled = vote.isOpen,
                    onClick = { onToggle(option) },
                )
            }

            // 만든 사람만: 표가 가장 많은 시간으로 확정
            if (vote.createdByMe && vote.isOpen) {
                Button(
                    onClick = onConfirm,
                    enabled = leading != null,
                    colors = ButtonDefaults.buttonColors(containerColor = Navy, contentColor = White),
                    shape = CircleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                ) {
                    Text(
                        text = leading?.let { stringResource(R.string.vote_confirm, it.start.format(DayTimeFormat)) }
                            ?: stringResource(R.string.vote_confirm_disabled),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                    )
                }
                // 잘못 올렸을 때: 취소하면 새 투표를 열 수 있다 (한 방에 하나뿐이라)
                TextButton(onClick = { askCancel = true }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                    Text(stringResource(R.string.vote_cancel), style = MaterialTheme.typography.labelMedium, color = TextSecondary)
                }
            }
        }
    }

    // 실수로 누르지 않게 한 번 더 묻는다
    if (askCancel) {
        AlertDialog(
            onDismissRequest = { askCancel = false },
            title = { Text(stringResource(R.string.vote_cancel_title)) },
            text = { Text(stringResource(R.string.vote_cancel_message)) },
            confirmButton = {
                TextButton(onClick = {
                    askCancel = false
                    onCancel()
                }) { Text(stringResource(R.string.vote_cancel_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { askCancel = false }) { Text(stringResource(R.string.common_cancel)) }
            },
        )
    }
}

/** 후보 한 칸: [체크] 날짜·시간 / 투표한 사람 ...... n/전체명, 뒤에 표 수만큼 막대 */
@Composable
private fun VoteOptionRow(
    option: VoteOption,
    total: Int,
    voterNames: List<String>,
    confirmed: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val ratio = (option.voterIds.size.toFloat() / total).coerceIn(0f, 1f)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(SurfaceContainerLow)
            .then(if (confirmed) Modifier.border(2.dp, PastelMintText, RoundedCornerShape(20.dp)) else Modifier)
            .clickable(enabled = enabled, onClick = onClick),
    ) {
        // 표 수 막대 (뒤에 깔린 연한 색)
        Box(Modifier.matchParentSize()) {
            Box(
                Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(ratio)
                    .background(if (confirmed) PastelMint else SecondaryContainer.copy(alpha = 0.7f)),
            )
        }
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            VoteCheck(checked = option.votedByMe, confirmed = confirmed)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = option.start.format(DayTimeFormat) + " ~ " + option.end.format(TimeOnlyFormat),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = TextPrimary,
                )
                if (voterNames.isNotEmpty()) {
                    Text(voterNames.joinToString(", "), style = MaterialTheme.typography.bodySmall, color = TextSecondary, maxLines = 1)
                } else if (!option.reason.isNullOrBlank()) {
                    Text(option.reason, style = MaterialTheme.typography.bodySmall, color = TextSecondary, maxLines = 1)
                }
            }
            Text(
                text = stringResource(R.string.vote_count, option.voterIds.size, total),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = if (confirmed) PastelMintText else Navy,
            )
        }
    }
}

/** 동그라미 체크: 내가 투표했으면 남색 ✓, 확정된 칸이면 민트 ✓ */
@Composable
private fun VoteCheck(checked: Boolean, confirmed: Boolean) {
    val filled = checked || confirmed
    Box(
        modifier = Modifier
            .size(24.dp)
            .clip(CircleShape)
            .background(
                when {
                    confirmed -> PastelMintText
                    checked -> Navy
                    else -> White
                },
            )
            .then(if (filled) Modifier else Modifier.border(1.dp, OutlineVariant, CircleShape)),
        contentAlignment = Alignment.Center,
    ) {
        if (filled) Icon(Icons.Filled.Check, contentDescription = null, tint = White, modifier = Modifier.size(16.dp))
    }
}

/** "김시은" → "시은" (채팅 말풍선과 같은 규칙) */
private fun String.givenName(): String = if (length >= 3) drop(1) else this

// ---------- 미리보기 ----------

@Preview(showBackground = true, backgroundColor = 0xFFEAF3FF, widthDp = 380)
@Composable
private fun MeetupVoteCardPreview() {
    val day = LocalDateTime.of(2026, 11, 28, 15, 0)
    MoimTheme {
        MeetupVoteCard(
            vote = MeetupVote(
                id = "v",
                roomId = "r",
                title = "SW 모바일 팀플방 모임",
                createdByMe = true,
                options = listOf(
                    VoteOption("o1", day, day.plusHours(2), "주말 오후라 모두 여유로워요", setOf("me", "a"), votedByMe = true),
                    VoteOption("o2", day.plusDays(1), day.plusDays(1).plusHours(2), null, setOf("b"), votedByMe = false),
                    VoteOption("o3", day.plusDays(2), day.plusDays(2).plusHours(2), "평일 저녁", emptySet(), votedByMe = false),
                ),
            ),
            members = listOf(RoomMember("me", "나", true), RoomMember("a", "황채원"), RoomMember("b", "손지원")),
            onToggle = {},
            onConfirm = {},
            modifier = Modifier.padding(16.dp),
        )
    }
}
