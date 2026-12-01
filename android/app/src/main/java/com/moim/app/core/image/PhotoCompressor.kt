package com.moim.app.core.image

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.media.ExifInterface
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.min

/** 갤러리에서 고른 사진을 서버에 올리기 좋은 작은 JPEG로 바꾼다 */
interface PhotoCompressor {
    /** [uri]: 사진 선택기가 돌려준 content:// 주소. 실패하면 예외 */
    suspend fun toProfileJpeg(uri: String): ByteArray

    /** 채팅방에 보낼 사진: 비율은 그대로 두고 긴 쪽만 줄인다. 실패하면 예외 */
    suspend fun toChatJpeg(uri: String): ByteArray
}

/**
 * 사진 압축.
 * - 프로필: 가운데를 정사각형으로 잘라 [PROFILE_SIZE]×[PROFILE_SIZE] (동그라미 아바타에 딱 맞게)
 * - 채팅: 자르지 않고 긴 쪽을 [CHAT_MAX_SIDE]까지 줄인다 → 보통 150~400KB
 * - 폰 카메라 사진의 회전 정보(EXIF)를 반영해 눕지 않게 한다
 */
@Singleton
class AndroidPhotoCompressor @Inject constructor(
    @ApplicationContext private val context: Context,
) : PhotoCompressor {

    override suspend fun toProfileJpeg(uri: String): ByteArray = withContext(Dispatchers.IO) {
        val source = Uri.parse(uri)
        val resolver = context.contentResolver
        val decoded = decodeSampled(resolver, source, minSideTarget = PROFILE_SIZE)
        val rotation = readRotation(resolver, source)

        // 가운데 정사각형 자르기 + 회전 + 크기 줄이기를 한 번에
        val side = min(decoded.width, decoded.height)
        val scale = PROFILE_SIZE.toFloat() / max(side, 1)
        val matrix = Matrix().apply {
            postScale(scale, scale)
            postRotate(rotation.toFloat())
        }
        val square = Bitmap.createBitmap(
            decoded,
            (decoded.width - side) / 2,
            (decoded.height - side) / 2,
            side,
            side,
            matrix,
            true,
        )
        compress(square, decoded, PROFILE_QUALITY)
    }

    override suspend fun toChatJpeg(uri: String): ByteArray = withContext(Dispatchers.IO) {
        val source = Uri.parse(uri)
        val resolver = context.contentResolver
        val decoded = decodeSampled(resolver, source, maxSideTarget = CHAT_MAX_SIDE)
        val rotation = readRotation(resolver, source)

        // 긴 쪽이 CHAT_MAX_SIDE보다 크면 줄이고, 작으면 그대로 둔다 (키우지 않기)
        val longSide = max(decoded.width, decoded.height)
        val scale = if (longSide > CHAT_MAX_SIDE) CHAT_MAX_SIDE.toFloat() / longSide else 1f
        val matrix = Matrix().apply {
            postScale(scale, scale)
            postRotate(rotation.toFloat())
        }
        val resized = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        compress(resized, decoded, CHAT_QUALITY)
    }

    /**
     * 크기만 먼저 읽어서, 너무 큰 사진은 2배수로 줄여서 읽는다 (메모리 아끼기).
     * [minSideTarget]: 짧은 쪽이 이 값보다 작아지지 않게 / [maxSideTarget]: 긴 쪽이 이 값보다 작아지지 않게
     */
    private fun decodeSampled(
        resolver: ContentResolver,
        source: Uri,
        minSideTarget: Int? = null,
        maxSideTarget: Int? = null,
    ): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(source).use { BitmapFactory.decodeStream(it, null, bounds) }
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "사진을 읽지 못했어요" }

        val measured = when {
            minSideTarget != null -> min(bounds.outWidth, bounds.outHeight) to minSideTarget
            else -> max(bounds.outWidth, bounds.outHeight) to (maxSideTarget ?: Int.MAX_VALUE)
        }
        var sample = 1
        while (measured.first / (sample * 2) >= measured.second) sample *= 2
        return resolver.openInputStream(source).use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: error("사진을 읽지 못했어요")
    }

    /** 카메라 사진의 회전 정보 (0/90/180/270) */
    private fun readRotation(resolver: ContentResolver, source: Uri): Int =
        resolver.openInputStream(source).use { input ->
            if (input == null) 0 else when (
                ExifInterface(input).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            ) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90
                ExifInterface.ORIENTATION_ROTATE_180 -> 180
                ExifInterface.ORIENTATION_ROTATE_270 -> 270
                else -> 0
            }
        }

    /** JPEG로 저장하고 비트맵 메모리를 돌려준다 */
    private fun compress(result: Bitmap, decoded: Bitmap, quality: Int): ByteArray =
        ByteArrayOutputStream().use { out ->
            result.compress(Bitmap.CompressFormat.JPEG, quality, out)
            if (result !== decoded) result.recycle()
            decoded.recycle()
            out.toByteArray()
        }

    private companion object {
        const val PROFILE_SIZE = 512
        const val PROFILE_QUALITY = 85
        const val CHAT_MAX_SIDE = 1280
        const val CHAT_QUALITY = 80
    }
}
