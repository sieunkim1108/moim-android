package com.moim.app.feature.meetup.domain

import com.moim.app.feature.meetup.domain.model.MeetupCandidate
import com.moim.app.feature.meetup.domain.model.MeetupMember
import com.moim.app.feature.meetup.domain.model.MeetupVote
import com.moim.app.feature.meetup.domain.model.VoteOption
import com.moim.app.feature.meetup.domain.usecase.CancelMeetupVoteUseCase
import com.moim.app.feature.meetup.domain.usecase.ConfirmMeetupVoteUseCase
import com.moim.app.feature.meetup.domain.usecase.CreateMeetupVoteUseCase
import com.moim.app.feature.meetup.domain.usecase.ExplainedCandidate
import com.moim.app.feature.meetup.domain.usecase.ToggleMeetupVoteUseCase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

class MeetupVoteUseCaseTest {

    /** 무엇이 넘어왔는지만 기억하는 가짜 저장소 */
    private class RecordingRepo : MeetupRepository {
        var createdTitle: String? = null
        var createdCandidates: List<MeetupCandidate>? = null
        var createdReasons: List<String>? = null
        var setVoteCall: Pair<String, Boolean>? = null
        var confirmCall: Pair<String, String>? = null

        override suspend fun createVote(roomId: String, title: String, candidates: List<MeetupCandidate>, reasons: List<String>): Result<String> {
            createdTitle = title
            createdCandidates = candidates
            createdReasons = reasons
            return Result.success("vote-1")
        }

        override suspend fun setVote(optionId: String, vote: Boolean): Result<Unit> {
            setVoteCall = optionId to vote
            return Result.success(Unit)
        }

        override suspend fun confirmVote(meetupId: String, optionId: String): Result<Unit> {
            confirmCall = meetupId to optionId
            return Result.success(Unit)
        }

        var cancelCall: String? = null
        override suspend fun cancelVote(meetupId: String): Result<Unit> {
            cancelCall = meetupId
            return Result.success(Unit)
        }

        override fun observeVotes(roomId: String): Flow<List<MeetupVote>> = emptyFlow()
        override fun observeMembers(roomId: String): Flow<List<MeetupMember>> = emptyFlow()
        override suspend fun confirm(roomId: String, title: String, candidate: MeetupCandidate, reason: String) = Result.success(Unit)
    }

    private fun suggestion(day: Int, hour: Int, reason: String = "이유") = ExplainedCandidate(
        MeetupCandidate(LocalDate.of(2026, 11, day), LocalTime.of(hour, 0), LocalTime.of(hour + 2, 0), listOf("me", "a"), 3),
        reason,
    )

    private val at = LocalDateTime.of(2026, 11, 28, 15, 0)

    private fun option(id: String, voters: Set<String>, mine: Boolean = false) =
        VoteOption(id, at, at.plusHours(2), null, voters, votedByMe = mine)

    private fun vote(vararg options: VoteOption, mine: Boolean = true, confirmed: String? = null, cancelled: Boolean = false) =
        MeetupVote("v1", "r1", "팀플방 모임", createdByMe = mine, options = options.toList(), confirmedOptionId = confirmed, isCancelled = cancelled)

    // ---------- 투표 만들기 ----------

    @Test
    fun createsVoteWithRoomTitleAndReasons() = runBlocking {
        val repo = RecordingRepo()
        val id = CreateMeetupVoteUseCase(repo)("r1", "팀플방", listOf(suggestion(26, 15, "목요일"), suggestion(27, 15, "금요일"))).getOrThrow()

        assertEquals("vote-1", id)
        assertEquals("팀플방 모임", repo.createdTitle)
        assertEquals(2, repo.createdCandidates?.size)
        assertEquals(listOf("목요일", "금요일"), repo.createdReasons) // 후보와 같은 순서
    }

    @Test
    fun keepsAtMostFiveAndRemovesDuplicates() = runBlocking {
        val repo = RecordingRepo()
        // 추천 3 + 직접 고른 시간까지 합쳐도 5개까지, 같은 시간은 하나로
        val list = listOf(suggestion(24, 15), suggestion(24, 15)) + (25..30).map { suggestion(it, 15) }
        CreateMeetupVoteUseCase(repo)("r1", "팀플방", list).getOrThrow()
        assertEquals(CreateMeetupVoteUseCase.MAX_OPTIONS, repo.createdCandidates?.size)
        assertEquals(listOf(24, 25, 26, 27, 28), repo.createdCandidates?.map { it.date.dayOfMonth })
    }

    @Test
    fun needsAtLeastTwoOptions() = runBlocking {
        val repo = RecordingRepo()
        val result = CreateMeetupVoteUseCase(repo)("r1", "팀플방", listOf(suggestion(26, 15)))
        assertTrue(result.exceptionOrNull() is CreateMeetupVoteUseCase.NotEnoughOptions)
        assertNull(repo.createdTitle) // 저장소까지 가지 않는다
    }

    // ---------- 투표하기 ----------

    @Test
    fun toggleVotesThenCancels() = runBlocking {
        val repo = RecordingRepo()
        val useCase = ToggleMeetupVoteUseCase(repo)

        useCase(vote(option("o1", emptySet())), option("o1", emptySet(), mine = false))
        assertEquals("o1" to true, repo.setVoteCall)

        useCase(vote(option("o1", setOf("me"), mine = true)), option("o1", setOf("me"), mine = true))
        assertEquals("o1" to false, repo.setVoteCall)
    }

    @Test
    fun cannotVoteAfterConfirmed() = runBlocking {
        val repo = RecordingRepo()
        val result = ToggleMeetupVoteUseCase(repo)(vote(option("o1", emptySet()), confirmed = "o1"), option("o1", emptySet()))
        assertTrue(result.isFailure)
        assertNull(repo.setVoteCall)
    }

    // ---------- 확정 ----------

    @Test
    fun confirmsOptionWithMostVotes() = runBlocking {
        val repo = RecordingRepo()
        ConfirmMeetupVoteUseCase(repo)(vote(option("o1", setOf("a")), option("o2", setOf("a", "b")), option("o3", emptySet()))).getOrThrow()
        assertEquals("v1" to "o2", repo.confirmCall)
    }

    @Test
    fun tieGoesToEarlierOption() = runBlocking {
        val repo = RecordingRepo()
        ConfirmMeetupVoteUseCase(repo)(vote(option("o1", setOf("a")), option("o2", setOf("b")))).getOrThrow()
        assertEquals("v1" to "o1", repo.confirmCall)
    }

    @Test
    fun onlyCreatorCanConfirmAndNeedsVotes() = runBlocking {
        val repo = RecordingRepo()
        val useCase = ConfirmMeetupVoteUseCase(repo)
        assertTrue(useCase(vote(option("o1", setOf("a")), mine = false)).isFailure) // 만든 사람이 아님
        assertTrue(useCase(vote(option("o1", emptySet()))).isFailure) // 아무도 투표 안 함
        assertNull(repo.confirmCall)
    }

    // ---------- 투표 취소 ----------

    @Test
    fun creatorCanCancelOpenVote() = runBlocking {
        val repo = RecordingRepo()
        CancelMeetupVoteUseCase(repo)(vote(option("o1", emptySet()))).getOrThrow()
        assertEquals("v1", repo.cancelCall)
    }

    @Test
    fun othersCannotCancel() = runBlocking {
        val repo = RecordingRepo()
        val result = CancelMeetupVoteUseCase(repo)(vote(option("o1", emptySet()), mine = false))
        assertTrue(result.isFailure)
        assertNull(repo.cancelCall)
    }

    @Test
    fun cancelledVoteCannotBeVotedOrConfirmed() = runBlocking {
        val repo = RecordingRepo()
        val o1 = option("o1", setOf("me"))
        val cancelled = vote(o1, cancelled = true)
        assertTrue(ToggleMeetupVoteUseCase(repo)(cancelled, o1).isFailure)
        assertTrue(ConfirmMeetupVoteUseCase(repo)(cancelled).isFailure)
        assertTrue(CancelMeetupVoteUseCase(repo)(cancelled).isFailure)
        assertNull(repo.setVoteCall)
        assertNull(repo.confirmCall)
    }
}
