package app.luma.feature.people.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import app.luma.core.model.FaceGroupingConsent
import app.luma.core.model.IndexingPhase
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.people.data.FaceIndexProgress
import app.luma.feature.people.model.PeopleList
import app.luma.feature.people.model.PeopleStage
import java.util.concurrent.ConcurrentHashMap
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Performance rule "update in place": clustering progress ticks recompose neither the People root
 * nor any cover; only the status line's leaves (text, ring draw) update.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PHONE)
class PeopleRecompositionTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val counts = ConcurrentHashMap<String, Int>()

    @After
    fun tearDown() {
        PeopleProbe.listener = null
    }

    @Test
    fun progressTicksDoNotRecomposeTheGrid() {
        PeopleProbe.listener = { name -> counts.merge(name, 1, Int::plus) }
        val progress = mutableStateOf(FaceIndexProgress(100, 8_240, phase = IndexingPhase.Running))
        val stages = mutableStateOf(PeopleStage.Scanning(100, 8_240, 9_000, 5_000))
        val list = PeopleList(MockPeople.toImmutableList(), persistentListOf(), loaded = true)
        rule.setContent {
            LumaTheme(darkTheme = false, reducedMotion = true) {
                PeopleRootContent(
                    FaceGroupingConsent.Granted,
                    list,
                    4,
                    remember { mutableStateOf(false) },
                    progress,
                    stages,
                    FakeFaceImageLoader(),
                    NoRootActions,
                )
            }
        }
        rule.waitForIdle()
        val root = counts[PeopleProbe.ROOT] ?: 0
        val covers = counts[PeopleProbe.COVER] ?: 0
        val status = counts[PeopleProbe.STATUS] ?: 0
        repeat(40) { i ->
            rule.runOnIdle { progress.value = progress.value.copy(done = 100 + i * 50) }
            rule.waitForIdle()
        }
        assertEquals("root recompositions", root, counts[PeopleProbe.ROOT] ?: 0)
        assertEquals("cover recompositions", covers, counts[PeopleProbe.COVER] ?: 0)
        assertEquals(
            "status line container recompositions",
            status,
            counts[PeopleProbe.STATUS] ?: 0,
        )
    }
}
