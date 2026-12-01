package com.moim.app.feature.dm.data

import org.junit.Assert.assertEquals
import org.junit.Test

/** 채팅방 제목 규칙: 이름이 있으면 이름, 없으면 나를 뺀 멤버 이름 */
class RoomTitleTest {

    @Test
    fun namedRoomShowsItsName() {
        assertEquals("모소웨 팀플", roomTitle("모소웨 팀플", listOf("황채원", "손지원")))
    }

    @Test
    fun unnamedRoomWithOneOtherShowsTheirFullName() {
        // 채원 화면에서는 "김시은", 시은 화면에서는 "황채원" (보는 사람마다 다르다)
        assertEquals("김시은", roomTitle(null, listOf("김시은")))
        assertEquals("황채원", roomTitle("  ", listOf("황채원")))
    }

    @Test
    fun unnamedRoomWithManyShowsGivenNames() {
        assertEquals("채원, 지원", roomTitle(null, listOf("황채원", "손지원")))
    }

    @Test
    fun emptyRoomFallsBack() {
        assertEquals("채팅방", roomTitle(null, emptyList()))
    }
}
