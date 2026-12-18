package com.moim.app.feature.timetable.domain

import java.time.DayOfWeek
import java.time.LocalTime
import kotlin.math.abs

/**
 * AI가 읽은 수업(과목명·강의실)과 픽셀로 잰 칸(요일·시각)을 합친다.
 * - 과목명·강의실은 AI, 요일·시각은 픽셀이 맞다고 본다.
 * - 둘이 크게 어긋나면 격자를 잘못 찾은 것이므로 AI 결과를 그대로 쓴다.
 */
object TimetableMerger {
    const val UNKNOWN_TITLE = "수업" // 칸은 있는데 과목명을 못 읽었을 때

    /** 표 맨 윗줄이 될 수 있는 시각 (에브리타임은 보통 9시, 이른 수업이 있으면 더 일찍 시작) */
    private val TOP_HOURS = (6..13).sortedBy { abs(it - 9) } // 같은 점수면 9시에 가까운 쪽
    private const val TRUST_MINUTES = 25 // 시각이 평균 이만큼 넘게 어긋나면 격자를 믿지 않는다
    private const val MATCH_MINUTES = 60

    fun merge(readings: List<TimetableClass>, blocks: List<GridBlock>): List<TimetableClass> {
        if (readings.isEmpty() || blocks.isEmpty()) return readings
        val topHour = TOP_HOURS.minBy { gap(readings, blocks, it) }
        if (gap(readings, blocks, topHour) > TRUST_MINUTES) return readings

        val offset = topHour * 60
        val left = readings.toMutableList()
        val free = blocks.filter { it.endMinute + offset < 24 * 60 }.toMutableList()
        val result = mutableListOf<TimetableClass>()

        // 가까운 짝부터: 같은 요일 먼저, 남은 것은 AI가 요일을 잘못 읽은 경우로 보고 시각만 맞춘다
        for (sameDay in listOf(true, false)) {
            val pairs = left.flatMap { r -> free.map { b -> r to b } }
                .filter { (r, b) -> !sameDay || r.day == b.day() }
                .map { (r, b) -> Triple(r, b, abs(r.startMinute() - b.startMinute - offset)) }
                .filter { it.third <= if (sameDay) MATCH_MINUTES else 15 }
                .sortedBy { it.third }
            for ((reading, block, _) in pairs) {
                if (reading !in left || block !in free) continue
                left -= reading
                free -= block
                result += reading.copy(day = block.day(), start = time(block.startMinute + offset), end = time(block.endMinute + offset))
            }
        }
        // AI가 빠뜨린 칸도 바쁜 시간이므로 넣고, 칸을 못 찾은 수업은 AI가 읽은 대로 둔다 (등록 전에 사용자가 확인한다)
        result += free.map { TimetableClass(UNKNOWN_TITLE, it.day(), time(it.startMinute + offset), time(it.endMinute + offset)) }
        result += left
        return result.sortedWith(compareBy({ it.day }, { it.start }))
    }

    /** 맨 윗줄이 [topHour]시일 때, AI가 읽은 시작 시각과 가장 가까운 칸의 차이 (분, 평균) */
    private fun gap(readings: List<TimetableClass>, blocks: List<GridBlock>, topHour: Int): Double =
        readings.map { r -> blocks.minOf { minOf(120, abs(r.startMinute() - it.startMinute - topHour * 60)) } }.average()

    private fun GridBlock.day(): DayOfWeek = DayOfWeek.of(dayIndex + 1)
    private fun TimetableClass.startMinute() = start.hour * 60 + start.minute
    private fun time(minutes: Int): LocalTime = LocalTime.of(minutes / 60, minutes % 60)
}
