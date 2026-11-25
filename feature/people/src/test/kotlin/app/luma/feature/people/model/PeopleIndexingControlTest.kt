package app.luma.feature.people.model

import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import app.luma.core.model.FaceGroupingConsent
import app.luma.core.model.IndexingPhase
import app.luma.core.model.MediaId
import app.luma.core.model.Person
import app.luma.feature.people.data.FaceIndexProgress
import app.luma.feature.people.data.FaceRef
import app.luma.feature.people.data.PeopleIndexing
import app.luma.feature.people.data.PersonCoverResolver
import app.luma.feature.people.fake.InMemoryPeopleRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The Pause/Resume message truth. The instant optimistic flip and the five-second native
 * acknowledgement bound live in core:data (`OptimisticIndexingCommandsTest`); here what the surface
 * says is pinned: a failed control names itself, a confirmed Resume confirms itself, and a Resume
 * whose ACK a newer inverse Pause already superseded stays silent instead of confirming a stale
 * state. A successful Pause never posts — the stage line says "paused" as its own fact.
 */
class PeopleIndexingControlTest {
    private lateinit var repo: InMemoryPeopleRepository
    private lateinit var scope: CoroutineScope
    private lateinit var commands: PeopleCommands

    private object NoCovers : PersonCoverResolver {
        override fun peek(person: Person): FaceRef? = null

        override suspend fun cover(person: Person): FaceRef? = null

        override suspend fun mediaUri(mediaId: MediaId): String? = null
    }

    /** Scriptable [PeopleIndexing]: the answer and the phase the surface reads after it. */
    private class ControlFake : PeopleIndexing {
        val progress = MutableStateFlow(FaceIndexProgress.Complete)
        override val faces: StateFlow<FaceIndexProgress> = progress.asStateFlow()
        var pauseOutcome: Outcome<Unit> = Outcome.Success(Unit)
        var resumeOutcome: Outcome<Unit> = Outcome.Success(Unit)

        /** Null leaves the phase untouched - a newer Pause's truth outlives the Resume ACK. */
        var phaseAfterResume: IndexingPhase? = IndexingPhase.Running

        override suspend fun pause(): Outcome<Unit> {
            progress.value = progress.value.copy(phase = IndexingPhase.Paused, waitingFor = null)
            return pauseOutcome
        }

        override suspend fun resume(): Outcome<Unit> {
            phaseAfterResume?.let { phase ->
                progress.value = progress.value.copy(phase = phase, waitingFor = null)
            }
            return resumeOutcome
        }
    }

    @Before
    fun setUp() = runBlocking {
        repo = InMemoryPeopleRepository()
        repo.setConsent(FaceGroupingConsent.Granted)
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        commands = PeopleCommands(repo, scope)
    }

    @After fun tearDown() = scope.cancel()

    private fun model(indexing: PeopleIndexing) =
        PeopleRootModel(repo, NoFolders, NoCovers, indexing, commands, scope, Dispatchers.Unconfined)

    /** The buffered channel keeps the message until the single consumer reads it. */
    private suspend fun nextMessage(): PeopleMessage =
        withTimeout(5_000) { commands.messages.first() }

    private suspend fun noMessageWithin(millis: Long): Boolean =
        withTimeoutOrNull(millis) { commands.messages.first() } == null

    @Test
    fun resumeFailureNamesItself() = runBlocking {
        val indexing =
            ControlFake().apply { resumeOutcome = Outcome.Failure(LumaError.Io("unreachable")) }
        model(indexing).resumeGrouping()
        assertEquals(MessageKind.IndexingFailed, nextMessage().kind)
    }

    @Test
    fun confirmedResumePostsIndexingResumed() = runBlocking {
        val indexing = ControlFake()
        model(indexing).resumeGrouping()
        assertEquals(MessageKind.IndexingResumed, nextMessage().kind)
        assertTrue(indexing.faces.value.running)
    }

    @Test
    fun resumeSupersededByInversePauseStaysSilent() = runBlocking {
        // The Resume ACK lands, but a newer inverse Pause already owns the phase.
        val indexing =
            ControlFake().apply {
                progress.value = progress.value.copy(phase = IndexingPhase.Paused)
                phaseAfterResume = null
            }
        model(indexing).resumeGrouping()
        assertTrue(noMessageWithin(250))
        assertTrue(indexing.faces.value.paused)
    }

    @Test
    fun pauseFailureNamesItselfAndSuccessStaysSilent() = runBlocking {
        val failed =
            ControlFake().apply { pauseOutcome = Outcome.Failure(LumaError.Io("unreachable")) }
        model(failed).pauseGrouping()
        assertEquals(MessageKind.IndexingFailed, nextMessage().kind)

        // The stage line carries the paused fact; a post here would be noise.
        val okay = ControlFake()
        model(okay).pauseGrouping()
        assertTrue(noMessageWithin(250))
        assertTrue(okay.faces.value.paused)
    }
}
