package app.luma.feature.people.model

import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import app.luma.core.model.FaceAssignment
import app.luma.core.model.FaceGroupingConsent
import app.luma.core.model.FaceId
import app.luma.core.model.MediaId
import app.luma.core.model.NormBox
import app.luma.core.model.Person
import app.luma.core.model.PersonCorrection
import app.luma.core.model.PersonId
import app.luma.core.model.UndoToken
import app.luma.feature.people.data.FaceRef
import app.luma.feature.people.data.PersonCoverResolver
import app.luma.feature.people.fake.InMemoryPeopleRepository
import app.luma.feature.people.fake.PeopleFixture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The fixture repository's contract semantics and the review / root models on top of it. Real
 * dispatchers (the fixture hops to Default like the real one), so waits are bounded wall-clock.
 */
class PeopleFlowsTest {
    private lateinit var repo: InMemoryPeopleRepository
    private lateinit var scope: CoroutineScope
    private lateinit var commands: PeopleCommands

    private object NoCovers : PersonCoverResolver {
        override fun peek(person: Person): FaceRef? = null

        override suspend fun cover(person: Person): FaceRef? = null

        override suspend fun mediaUri(mediaId: MediaId): String? = null
    }

    @Before
    fun setUp() = runBlocking {
        repo = InMemoryPeopleRepository()
        repo.setConsent(FaceGroupingConsent.Granted)
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        commands = PeopleCommands(repo, scope)
    }

    @After fun tearDown() = scope.cancel()

    private suspend fun <T> Flow<T>.await(predicate: (T) -> Boolean): T =
        withTimeout(5_000) { first(predicate) }

    private suspend fun token(c: PersonCorrection): UndoToken =
        (repo.correct(c) as Outcome.Success).value

    @Test
    fun consentGatesEverything() = runBlocking {
        repo.setConsent(FaceGroupingConsent.Declined)
        assertTrue(repo.observePeople().first().isEmpty())
        val outcome = repo.rename(PersonId(PeopleFixture.ASHA), "A")
        assertEquals(Outcome.Failure(LumaError.AccessRevoked), outcome)
    }

    @Test
    fun orderingAndThresholds() = runBlocking {
        val people = repo.observePeople().first()
        // Named by name, then unnamed by count; hidden and under-3-photo groups excluded.
        assertEquals(listOf("Asha", "Meera", "Rohan", null, null), people.map { it.name })
        assertEquals(482, people.first().photoCount)
        assertEquals(4, repo.observeReviewQueue(null).first().size)
        assertTrue(repo.observePeople(includeHidden = true).first().any { it.hidden })
    }

    @Test
    fun mergeAndUndoRestoreExactly() = runBlocking {
        val before = repo.snapshot
        val t =
            token(
                PersonCorrection.Merge(
                    listOf(PersonId(PeopleFixture.UNNAMED_BEACH)),
                    PersonId(PeopleFixture.MEERA),
                )
            )
        val meera = repo.observePerson(PersonId(PeopleFixture.MEERA)).first()!!
        assertEquals(189 + 28, meera.photoCount)
        assertNull(repo.observePerson(PersonId(PeopleFixture.UNNAMED_BEACH)).first())
        repo.undo(t)
        assertEquals(before, repo.snapshot)
        assertEquals(Outcome.Failure(LumaError.NotFound), repo.undo(t))
    }

    @Test
    fun splitMovesOnlyTheChosenFaces() = runBlocking {
        val m = PeopleFixture.ROHAN * 10_000 + 5
        val face = FaceId(PeopleFixture.faceIdOf(m, 0))
        token(PersonCorrection.Split(PersonId(PeopleFixture.ROHAN), listOf(face), newName = "Dev"))
        val rohan = repo.observePerson(PersonId(PeopleFixture.ROHAN)).first()!!
        assertEquals(215, rohan.photoCount)
        val moved = repo.observeFacesIn(MediaId(m)).first().single()
        assertEquals(FaceAssignment.Confirmed, moved.assignment)
        // The new person exists (named), even with one photo.
        assertTrue(repo.observePeople().first().any { it.name == "Dev" && it.photoCount == 1 })
    }

    @Test
    fun strangerAndNotAFaceLeaveThePerson() = runBlocking {
        val m = PeopleFixture.REVIEW_MEDIA[0]
        token(PersonCorrection.NotAFace(FaceId(PeopleFixture.faceIdOf(m, 1))))
        assertEquals(1, repo.observeFacesIn(MediaId(m)).first().size)
        assertEquals(3, repo.observeReviewQueue(null).first().size)
    }

    @Test
    fun reviewDecisionAdvancesAndUndoReturnsTheSameCandidate() = runBlocking {
        val model = ReviewModel(null, repo, NoCovers, commands, scope, Dispatchers.Unconfined)
        val first = model.state.await { it.current != null && it.total == 4 }
        assertEquals(1, first.position)
        val id = first.current!!.faceId
        assertEquals("Meera", first.current!!.suggested?.name)

        val undo = java.util.concurrent.atomic.AtomicReference<PeopleUndo?>(null)
        val collector =
            CoroutineScope(Dispatchers.Unconfined).also { s ->
                s.launchCollect(commands) { if (it.undo != null) undo.set(it.undo) }
            }
        model.confirm()
        val second = model.state.await { it.current != null && it.current!!.faceId != id }
        assertEquals(2, second.position)
        assertEquals(4, second.total)

        withTimeout(5_000) { while (undo.get() == null) kotlinx.coroutines.delay(10) }
        commands.undo(undo.get()!!).join()
        val back = model.state.await { it.current?.faceId == id }
        assertEquals(1, back.position)
        collector.cancel()
        model.close()
    }

    @Test
    fun skipKeepsTheItemForLater() = runBlocking {
        val model = ReviewModel(null, repo, NoCovers, commands, scope, Dispatchers.Unconfined)
        val first = model.state.await { it.current != null }
        model.skip()
        val next = model.state.await { it.current?.faceId != first.current!!.faceId }
        assertEquals(1, next.skipped)
        model.close()
    }

    @Test
    fun rootSeparatesHiddenAndCountsReview() = runBlocking {
        val root =
            PeopleRootModel(
                repo,
                NoFolders,
                NoCovers,
                app.luma.feature.people.data.FakePeopleIndexing(),
                commands,
                scope,
                Dispatchers.Unconfined,
            )
        val list = root.list.await { it.loaded }
        assertEquals(5, list.people.size)
        assertEquals(listOf("Kabir"), list.hidden.map { it.name })
        assertEquals(4, root.reviewCount.await { it == 4 })
    }

    @Test
    fun tagNewPersonCreatesThePersonAndTheObservationTogether() = runBlocking {
        val media = MediaId(PeopleFixture.REVIEW_MEDIA[0])
        val before = repo.observePeople().first().size
        val box = NormBox(0.1f, 0.1f, 0.3f, 0.3f)
        val t = (repo.tagNewPerson(media, box, "Nisha") as Outcome.Success).value

        val nisha = repo.observePeople().first().single { it.name == "Nisha" }
        assertEquals(1, nisha.photoCount)
        assertEquals(before + 1, repo.observePeople().first().size)
        val tagged = repo.observeFacesIn(media).first().single { it.personId == nisha.id }
        assertEquals(FaceAssignment.ManualTag, tagged.assignment)
        assertEquals(box, tagged.box)

        repo.undo(t)
        assertTrue(repo.observePeople().first().none { it.name == "Nisha" })
    }
}

private fun CoroutineScope.launchCollect(commands: PeopleCommands, block: (PeopleMessage) -> Unit) {
    launch { commands.messages.collect { block(it) } }
}
