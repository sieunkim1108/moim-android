package com.moim.app.feature.timetable.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 에브리타임 이미지처럼 격자를 직접 그려서 칸의 요일·시각을 정확히 재는지 확인한다 */
class TimetableGridTest {

    private val purple = 0xFF8799BF.toInt()
    private val green = 0xFF7DB9C3.toInt()

    @Test
    fun readsDayAndTimeOfEachBlock() {
        val image = FakeImage()
        image.block(day = 0, start = 90, end = 165, purple) // 월 10:30~11:45 (맨 윗줄 9시)
        image.block(day = 3, start = 360, end = 435, green) // 목 15:00~16:15
        assertEquals(listOf(GridBlock(0, 90, 165), GridBlock(3, 360, 435)), image.detect())
    }

    @Test
    fun splitsBackToBackClassesByColor() {
        val image = FakeImage()
        image.block(day = 1, start = 0, end = 75, purple)
        image.block(day = 1, start = 75, end = 150, green)
        assertEquals(listOf(GridBlock(1, 0, 75), GridBlock(1, 75, 150)), image.detect())
    }

    @Test
    fun findsHourLinesEvenWhenEveryDayHasClass() {
        val image = FakeImage()
        (0..4).forEach { image.block(day = it, start = 90, end = 165, purple) }
        assertEquals((0..4).map { GridBlock(it, 90, 165) }, image.detect())
    }

    @Test
    fun ignoresWhiteTextInsideBlock() {
        val image = FakeImage()
        image.block(day = 2, start = 90, end = 240, purple)
        image.text(day = 2, minute = 100)
        assertEquals(listOf(GridBlock(2, 90, 240)), image.detect())
    }

    @Test
    fun supportsSaturdayColumn() {
        val image = FakeImage(days = 6)
        image.block(day = 5, start = 120, end = 300, green)
        assertEquals(listOf(GridBlock(5, 120, 300)), image.detect())
    }

    @Test
    fun returnsNothingForOtherPictures() {
        assertTrue(TimetableGrid.detect(IntArray(600 * 800) { -1 }, 600, 800).isEmpty())
        assertTrue(TimetableGrid.detect(IntArray(600 * 800) { it * 7919 or (0xFF shl 24) }, 600, 800).isEmpty())
    }

    /** 실제 저장 이미지와 같은 비율: 왼쪽 시간 칸 48, 요일 칸 187, 한 시간 162픽셀 */
    private class FakeImage(val days: Int = 5, val hours: Int = 8) {
        private val left = 48
        private val top = 83
        private val hour = 162
        private val dayWidth = 187
        val width = left + 48 + dayWidth * days + 50
        val height = top + hour * hours + 3
        val pixels = IntArray(width * height) { 0xFFFFFFFF.toInt() }

        init {
            val line = 0xFFEBECF1.toInt()
            val right = x(days)
            (listOf(left) + (0..days).map(::x)).forEach { fill(it - 1, 38, it + 1, height - 2, line) }
            (listOf(38) + (0..hours).map { top + it * hour }).forEach { fill(left, it - 1, right, it + 1, line) }
        }

        private fun x(day: Int) = left + 48 + dayWidth * day
        private fun y(minute: Int) = top + minute * hour / 60

        fun block(day: Int, start: Int, end: Int, color: Int) = fill(x(day) + 2, y(start), x(day + 1) - 2, y(end) - 1, color)

        fun text(day: Int, minute: Int) = fill(x(day) + 8, y(minute), x(day + 1) - 12, y(minute) + 30, 0xFFFFFFFF.toInt())

        fun detect() = TimetableGrid.detect(pixels, width, height)

        private fun fill(x0: Int, y0: Int, x1: Int, y1: Int, color: Int) {
            for (y in y0..y1) for (x in x0..x1) pixels[y * width + x] = color
        }
    }
}
