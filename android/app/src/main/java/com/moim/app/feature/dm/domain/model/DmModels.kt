package com.moim.app.feature.dm.domain.model

import java.time.LocalDateTime

/** 채팅방 종류: 1:1 / 단체 / 눈송이(AI 비서) */
enum class RoomType {
    DIRECT, GROUP, BOT;

    /** 모임 잡기([모임] 버튼·눈송이 제안·투표)를 쓸 수 있는 방: 1:1과 단체방 (눈송이 방 제외) */
    val canMeetup: Boolean get() = this != BOT
}

/** 채팅방 참여자 */
data class RoomMember(
    val id: String,
    val name: String,
    val isMe: Boolean = false,
    val avatarUrl: String? = null, // 프로필 사진
)

/** 채팅 목록 한 줄 */
data class ChatRoom(
    val id: String,
    val type: RoomType,
    val title: String,
    val subtitle: String? = null, // 1:1 방: 상대 학과
    val members: List<RoomMember>,
    val lastSenderName: String? = null,
    val lastMessage: String,
    val lastAt: LocalDateTime,
    val unreadCount: Int = 0,
    val hasActiveVote: Boolean = false, // "모임 투표중" 배지
    val customName: String? = null, // 직접 정한 방 이름 (없으면 title은 멤버 이름으로 만든 것)
)

/** 채팅방 안 메시지 */
sealed interface RoomMessage {
    val id: String
    val sentAt: LocalDateTime

    /** 사람이 보낸 글 */
    data class Text(
        override val id: String,
        override val sentAt: LocalDateTime,
        val senderId: String,
        val senderName: String,
        val text: String,
        val isMine: Boolean,
    ) : RoomMessage

    /** 사람이 보낸 사진. [imageUrl]: 화면에 띄울 주소 (불러오지 못했으면 null → 회색 칸) */
    data class Photo(
        override val id: String,
        override val sentAt: LocalDateTime,
        val senderId: String,
        val senderName: String,
        val imageUrl: String?,
        val isMine: Boolean,
    ) : RoomMessage

    /** 눈송이(AI 일정 비서)가 보낸 글 */
    data class Bot(
        override val id: String,
        override val sentAt: LocalDateTime,
        val text: String,
    ) : RoomMessage

    /** 모임 시간 투표 카드. 투표 내용(후보·표)은 [meetupId]로 따로 불러온다. */
    data class MeetupVote(
        override val id: String,
        override val sentAt: LocalDateTime,
        val meetupId: String,
    ) : RoomMessage

    /** 눈송이 추천 모임 시간 카드. 시간 계산은 화면을 열 때 알고리즘이 새로 한다. */
    data class MeetupSuggestion(
        override val id: String,
        override val sentAt: LocalDateTime,
    ) : RoomMessage

    /**
     * "내일 7시 모이자"처럼 누가 시간을 정해서 말했을 때: 그 시간에 누가 되는지 보여 주고
     * [이 시간으로 모임 만들기]를 누르면 확정한다. 시간·가능 인원은 ViewModel이 계산한다.
     */
    data class MeetupProposal(
        override val id: String,
        override val sentAt: LocalDateTime,
    ) : RoomMessage
}
