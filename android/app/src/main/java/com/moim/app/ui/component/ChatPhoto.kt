package com.moim.app.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import com.moim.app.R
import com.moim.app.ui.theme.MoimDimens
import com.moim.app.ui.theme.MoimTheme
import com.moim.app.ui.theme.PhotoViewerBackground
import com.moim.app.ui.theme.SurfaceContainerLow
import com.moim.app.ui.theme.TextSecondary

/**
 * 채팅 사진 + 보낸 시각 (눈송이 챗봇, 1:1·단체방 공통).
 * 누르면 [onClick] (보통 크게 보기). 주소가 없으면(불러오기 실패) 회색 칸.
 * [mine]이면 시각이 왼쪽, 아니면 오른쪽에 붙는다. 정렬(오른쪽 붙이기)은 부르는 쪽에서 한다.
 */
@Composable
fun ChatPhoto(
    imageUrl: String?,
    time: String,
    mine: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier = modifier, verticalAlignment = Alignment.Bottom) {
        if (mine) {
            Text(time, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
            Spacer(Modifier.width(6.dp))
        }
        Box(
            modifier = Modifier
                .widthIn(max = MoimDimens.ChatPhotoMaxWidth)
                .heightIn(min = 120.dp, max = MoimDimens.ChatPhotoMaxHeight)
                .clip(RoundedCornerShape(MoimDimens.CardRadius))
                .background(SurfaceContainerLow)
                .clickable(enabled = imageUrl != null, onClick = onClick),
        ) {
            if (imageUrl != null) {
                AsyncImage(
                    model = imageUrl,
                    contentDescription = stringResource(R.string.room_photo),
                    contentScale = ContentScale.Fit,
                )
            } else {
                Spacer(Modifier.size(MoimDimens.ChatPhotoMaxWidth, 160.dp))
            }
        }
        if (!mine) {
            Spacer(Modifier.width(6.dp))
            Text(time, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
        }
    }
}

/** 사진 크게 보기 (화면 전체, 검은 배경). 아무 데나 누르면 닫힌다 */
@Composable
fun PhotoViewerDialog(imageUrl: String, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(PhotoViewerBackground)
                .clickable(onClick = onDismiss),
            contentAlignment = Alignment.Center,
        ) {
            AsyncImage(
                model = imageUrl,
                contentDescription = stringResource(R.string.room_photo_close),
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun ChatPhotoPreview() {
    MoimTheme {
        Column(Modifier.padding(8.dp)) {
            ChatPhoto(imageUrl = null, time = "오후 2:15", mine = false, onClick = {})
            ChatPhoto(imageUrl = null, time = "오후 2:16", mine = true, onClick = {})
        }
    }
}
