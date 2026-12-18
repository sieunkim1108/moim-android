package com.moim.app.feature.timetable.domain

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** 이미지에서 찾은 색칠된 칸. 분은 표 맨 윗줄부터 센 값이다 (맨 윗줄이 몇 시인지는 아직 모른다) */
data class GridBlock(val dayIndex: Int, val startMinute: Int, val endMinute: Int) // dayIndex: 월=0

/**
 * 에브리타임 시간표 이미지의 격자선과 색칠된 칸을 픽셀로 읽는다.
 * AI는 과목명은 잘 읽지만 시각은 15분쯤 틀릴 수 있어서, 시각은 여기서 정확히 잰다.
 * 격자를 찾지 못하면 (다른 화면 캡처, 비스듬한 사진 등) 빈 목록 → AI가 읽은 시각을 그대로 쓴다.
 * 안드로이드에 의존하지 않는 순수 Kotlin이라 단위 테스트로 확인한다 (TimetableGridTest).
 */
object TimetableGrid {
    private const val BACKGROUND: Byte = 0
    private const val LINE: Byte = 1
    private const val BLOCK: Byte = 2

    private const val SNAP_MINUTES = 5
    private const val MIN_BLOCK_MINUTES = 20

    /** [pixels]: 왼쪽 위부터 한 줄씩, 0xAARRGGBB */
    fun detect(pixels: IntArray, width: Int, height: Int): List<GridBlock> {
        if (width < 200 || height < 200 || pixels.size < width * height) return emptyList()
        val background = backgroundOf(pixels)
        val kinds = ByteArray(width * height) { kindOf(pixels[it], background) }

        // 1) 세로선: 선 색이 길게 이어진 열 → 요일 칸의 경계
        val columnLines = groups(width) { x -> (0 until height).count { kinds[it * width + x] == LINE } >= height * 0.3 }
        val days = evenChain(columnLines, tolerance = 0.08) ?: return emptyList()
        if (days.size - 1 !in 5..7) return emptyList()

        // 2) 가로선: 수업이 없는 칸(과 왼쪽 시간 칸)이 거의 다 선 색인 행 → 한 시간 간격
        val cells = (listOf(columnLines.first()) + days).distinct().zipWithNext().map { (x0, x1) -> Cell.of(x0, x1) }
        val rowLines = groups(height) { y ->
            var line = 0
            var total = 0
            for (cell in cells) {
                if (cell.colorAt(pixels, kinds, width, y) != null) continue // 수업 칸의 흰 글자를 빈칸으로 세지 않게
                for (x in cell.left..cell.right) if (kinds[y * width + x] == LINE) line++
                total += cell.right - cell.left + 1
            }
            total > 0 && line >= total * 0.8
        }
        val hours = evenChain(rowLines, tolerance = 0.04) ?: return emptyList()
        if (hours.size < 4) return emptyList()
        val top = hours.first()
        val hourHeight = (hours.last() - top) / (hours.size - 1)

        // 3) 요일마다 위에서 아래로 훑어 색칠된 구간을 찾는다
        return days.zipWithNext().flatMapIndexed { day, (x0, x1) ->
            coloredRuns(pixels, kinds, width, Cell.of(x0, x1), top.roundToInt(), hours.last().roundToInt()).mapNotNull { (y0, y1) ->
                val start = snap((y0 - top) / hourHeight * 60)
                val end = snap((y1 + 1 - top) / hourHeight * 60)
                if (end - start >= MIN_BLOCK_MINUTES) GridBlock(day, start, end) else null
            }
        }
    }

    /** 세로선 사이의 한 칸 (선 두께만큼 안쪽) */
    private class Cell(val left: Int, val right: Int) {
        /** 이 행이 수업 칸으로 덮여 있으면 그 색, 아니면 null. 글자를 피해 칸의 왼쪽 끝(글자에 걸리면 오른쪽 끝)만 본다 */
        fun colorAt(pixels: IntArray, kinds: ByteArray, width: Int, y: Int): Int? {
            val row = y * width
            return when {
                kinds[row + left] == BLOCK && kinds[row + left + 1] == BLOCK -> pixels[row + left]
                kinds[row + right] == BLOCK && kinds[row + right - 1] == BLOCK -> pixels[row + right]
                else -> null
            }
        }

        companion object {
            fun of(x0: Double, x1: Double): Cell {
                val inset = max(2, ((x1 - x0) * 0.02).roundToInt())
                return Cell(x0.roundToInt() + inset, x1.roundToInt() - inset)
            }
        }
    }

    /** 색칠된 구간의 (첫 행, 마지막 행). 붙어 있는 두 수업은 색이 바뀌는 곳에서 나눈다 */
    private fun coloredRuns(
        pixels: IntArray, kinds: ByteArray, width: Int, cell: Cell, top: Int, bottom: Int,
    ): List<Pair<Int, Int>> {
        val runs = mutableListOf<Pair<Int, Int>>()
        var start = -1
        var color = 0 // 지금 구간의 색
        // 글자 테두리처럼 한두 행만 색이 다른 것은 무시하고, 몇 행 뒤에도 다를 때만 새 수업으로 본다
        fun changed(y: Int) = listOf(y, min(y + 3, bottom)).all { row ->
            cell.colorAt(pixels, kinds, width, row)?.let { distance(it, color) > 24 } ?: true
        }
        for (y in top..bottom + 1) {
            val here = if (y <= bottom) cell.colorAt(pixels, kinds, width, y) else null
            if (start >= 0 && (here == null || changed(y))) {
                runs += start to y - 1
                start = -1
            }
            if (here != null && start < 0) {
                start = y
                color = cell.colorAt(pixels, kinds, width, min(y + 4, bottom)) ?: here // 경계의 번진 색 대신 칸 안쪽 색
            }
        }
        return runs
    }

    /** 선 위치 중 간격이 일정하게 이어지는 가장 긴 구간 (가장자리 여백·머리글 줄은 간격이 달라서 빠진다) */
    private fun evenChain(lines: List<Double>, tolerance: Double): List<Double>? {
        var best: List<Double> = emptyList()
        for (from in lines.indices) {
            for (next in from + 1 until lines.size) {
                val gap = lines[next] - lines[from]
                if (gap < 20) continue
                val chain = mutableListOf(lines[from], lines[next])
                while (true) {
                    val expected = chain.last() + gap
                    val hit = lines.firstOrNull { abs(it - expected) <= max(2.0, gap * tolerance) } ?: break
                    chain += hit
                }
                if (chain.size > best.size) best = chain
            }
        }
        return best.takeIf { it.size >= 3 }
    }

    /** 조건에 맞는 줄을 붙어 있는 것끼리 묶어 가운데 위치만 남긴다 (선 두께 3~4픽셀) */
    private inline fun groups(size: Int, isLine: (Int) -> Boolean): List<Double> {
        val result = mutableListOf<Double>()
        var start = -1
        for (i in 0..size) {
            val hit = i < size && isLine(i)
            if (hit && start < 0) start = i
            if (!hit && start >= 0) {
                result += (start + i - 1) / 2.0
                start = -1
            }
        }
        return result
    }

    private fun backgroundOf(pixels: IntArray): Int {
        val counts = HashMap<Int, Int>()
        for (i in pixels.indices step 7) counts.merge(pixels[i] and 0xF8F8F8, 1, Int::plus)
        return counts.maxBy { it.value }.key or 0x040404 // 묶은 구간의 가운데 값
    }

    /** 선은 배경과 조금 다른 무채색, 수업 칸은 그보다 진하거나 색이 있다 */
    private fun kindOf(color: Int, background: Int): Byte {
        val diff = distance(color, background)
        val r = red(color)
        val g = green(color)
        val b = blue(color)
        val saturation = max(r, max(g, b)) - min(r, min(g, b))
        return when {
            diff <= 9 -> BACKGROUND
            diff <= 48 && saturation <= 16 -> LINE
            else -> BLOCK
        }
    }

    /** 빨강·초록·파랑 중 가장 많이 다른 값의 차이 */
    private fun distance(a: Int, b: Int): Int =
        max(abs(red(a) - red(b)), max(abs(green(a) - green(b)), abs(blue(a) - blue(b))))

    private fun red(c: Int) = c shr 16 and 0xFF
    private fun green(c: Int) = c shr 8 and 0xFF
    private fun blue(c: Int) = c and 0xFF

    private fun snap(minutes: Double): Int = max(0, (min(minutes, 24 * 60.0) / SNAP_MINUTES).roundToInt() * SNAP_MINUTES)
}
