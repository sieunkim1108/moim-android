package com.moim.app.feature.meetup.domain

import com.moim.app.feature.meetup.domain.model.MeetupCandidate
import com.moim.app.feature.meetup.domain.model.MeetupMember
import com.moim.app.feature.meetup.domain.model.MeetupVote
import kotlinx.coroutines.flow.Flow

/** 채팅방 참여자들의 바쁜 시간 (친구 비공개 일정은 내용 없이 시간만) */
interface MeetupRepository {
    fun observeMembers(roomId: String): Flow<List<MeetupMember>>

    /**
     * 사용자가 [이 시간으로 모임 만들기]를 눌렀을 때만 부른다.
     * 방 멤버 모두의 캘린더에 모임 일정(+전날 알림)을 넣고 방에 눈송이 안내를 남긴다.
     */
    suspend fun confirm(roomId: String, title: String, candidate: MeetupCandidate, reason: String): Result<Unit>

    // ---------- 투표 ----------

    /** 이 방의 투표들 (누가 투표하거나 확정하면 실시간으로 다시 온다) */
    fun observeVotes(roomId: String): Flow<List<MeetupVote>>

    /**
     * 투표 만들기. 후보 시간들과 추천 이유([reasons], 후보와 같은 순서)를 저장하고
     * 방에 투표 카드를 올린다. 만든 투표 id를 돌려준다.
     */
    suspend fun createVote(roomId: String, title: String, candidates: List<MeetupCandidate>, reasons: List<String>): Result<String>

    /** 후보 하나에 투표([vote] = true) 또는 투표 취소 */
    suspend fun setVote(optionId: String, vote: Boolean): Result<Unit>

    /** 투표를 끝내고 [optionId] 시간으로 확정 → 멤버 전원 캘린더에 모임 일정 */
    suspend fun confirmVote(meetupId: String, optionId: String): Result<Unit>

    /** 진행 중인 투표 취소 (만든 사람만). 방에 눈송이 안내가 남고, 새 투표를 열 수 있게 된다 */
    suspend fun cancelVote(meetupId: String): Result<Unit>
}

/**
 * 추천 시간마다 한 줄 설명을 붙여 준다.
 * 규칙: 점수·순위는 MeetupScheduler(코드)가 정하고, 여기(AI)는 설명만 한다.
 * AI 서버가 있으면 서버의 Claude가, 없으면 규칙(FakeMeetupExplainer)이 문장을 만든다.
 */
interface MeetupExplainer {
    suspend fun explain(candidates: List<MeetupCandidate>, members: List<MeetupMember>): List<String>
}
