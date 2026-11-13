package app.luma.feature.people.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import app.luma.core.data.api.PeopleRepository
import app.luma.core.model.FaceGroupingConsent
import app.luma.core.model.MediaId
import app.luma.core.model.Person
import app.luma.core.model.PersonId
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.people.data.FaceRef
import app.luma.feature.people.data.PersonCoverResolver
import app.luma.feature.people.fake.InMemoryPeopleRepository
import app.luma.feature.people.fake.PeopleFixture
import app.luma.feature.people.model.PeopleCommands
import app.luma.feature.people.model.PersonDetailModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Regression: the list-detail person pane is one composition slot. Switching from A to B must not
 * keep rendering A while B's header flow is still silent (`collectAsStateWithLifecycle` remembers
 * its previous value when the flow changes). The gate below makes B's flow never emit, which is the
 * adversarial version of "the previous open was Y".
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w900dp-h560dp-land-420dpi")
class PersonDetailIsolationTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private object NoCovers : PersonCoverResolver {
        override fun peek(person: Person): FaceRef? = null

        override suspend fun cover(person: Person): FaceRef? = null

        override suspend fun mediaUri(mediaId: MediaId): String? = null
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private class GatedPeople(
        private val base: InMemoryPeopleRepository,
        private val gated: PersonId,
        val open: MutableStateFlow<Boolean>,
    ) : PeopleRepository by base {
        override fun observePerson(id: PersonId): Flow<Person?> =
            if (id != gated) base.observePerson(id)
            else
                open.flatMapLatest { isOpen ->
                    if (isOpen) base.observePerson(id) else flowOf()
                }
    }

    @After fun tearDown() = scope.cancel()

    @Test
    fun openingASecondPersonNeverRendersTheFirstPersonsData() {
        val repo = InMemoryPeopleRepository()
        runBlocking { repo.setConsent(FaceGroupingConsent.Granted) }
        val gate = MutableStateFlow(false)
        val gated = GatedPeople(repo, PersonId(PeopleFixture.ROHAN), gate)
        val commands = PeopleCommands(gated, scope)
        val asha =
            PersonDetailModel(
                PersonId(PeopleFixture.ASHA),
                gated,
                NoCovers,
                commands,
                scope,
                Dispatchers.Default,
            )
        val rohan =
            PersonDetailModel(
                PersonId(PeopleFixture.ROHAN),
                gated,
                NoCovers,
                commands,
                scope,
                Dispatchers.Default,
            )

        var showSecond by mutableStateOf(false)
        rule.setContent {
            LumaTheme(darkTheme = false, reducedMotion = true) {
                PersonDetailPane(
                    if (showSecond) rohan else asha,
                    FakeFaceImageLoader(),
                    FakeThumbnails(),
                    DetailActions(onBack = null, onOpenMedia = {}, onReview = {}, onGone = {}),
                )
            }
        }
        rule.waitUntil(5_000) {
            rule.onAllNodesWithText("Asha").fetchSemanticsNodes().isNotEmpty()
        }

        rule.runOnIdle { showSecond = true }
        rule.waitForIdle()
        assertTrue(
            "the previous person's header must not survive the switch",
            rule.onAllNodesWithText("Asha").fetchSemanticsNodes().isEmpty(),
        )

        // When the new person's flow finally answers, the pane renders that person.
        gate.value = true
        rule.waitUntil(5_000) {
            rule.onAllNodesWithText("Rohan").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Rohan").assertExists()
        asha.close()
        rohan.close()
    }
}
