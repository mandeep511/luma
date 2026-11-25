package app.luma.app.navigation

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import app.luma.feature.all.AllRoute
import app.luma.feature.folders.FoldersRoute
import app.luma.feature.search.ExploreRoute
import app.luma.feature.settings.SettingsRoute
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class RootEntryCacheTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    class Probe : ViewModel() {
        var cleared = false
        override fun onCleared() { cleared = true }
    }

    @Test
    fun shortRootRoundTripRetainsStoreButPoppedChildIsCleared() {
        var active by mutableStateOf<List<NavKey>>(listOf(AllRoute, FoldersRoute()))
        var observed: Probe? = null
        rule.setContent {
            val entries = rememberDecoratedNavEntries(
                backStack = rememberRootEntryCache(active, retentionMillis = 1_000),
                entryDecorators = listOf(
                    rememberSaveableStateHolderNavEntryDecorator(),
                    rememberViewModelStoreNavEntryDecorator(),
                ),
                entryProvider = entryProvider<NavKey> {
                    entry<AllRoute> { observed = viewModel<Probe>() }
                    entry<FoldersRoute> { observed = viewModel<Probe>() }
                    entry<ExploreRoute> { observed = viewModel<Probe>() }
                    entry<SettingsRoute> { observed = viewModel<Probe>() }
                },
            )
            entries.last().Content()
        }
        rule.waitForIdle()
        val folder = observed!!
        rule.runOnIdle { active = listOf(AllRoute, ExploreRoute) }
        rule.runOnIdle { active = listOf(AllRoute, FoldersRoute()) }
        rule.runOnIdle { assertSame(folder, observed); assertFalse(folder.cleared) }
        rule.runOnIdle { active = listOf(AllRoute, FoldersRoute(), SettingsRoute()) }
        rule.waitForIdle()
        val child = observed!!
        rule.runOnIdle { active = listOf(AllRoute, FoldersRoute()) }
        rule.runOnIdle { assertTrue(child.cleared); assertSame(folder, observed) }
        rule.mainClock.autoAdvance = false
        rule.runOnIdle { active = listOf(AllRoute) }
        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
            .idleFor(java.time.Duration.ofMillis(1_200))
        rule.mainClock.advanceTimeBy(1_200)
        rule.waitForIdle()
        rule.runOnIdle { assertTrue(folder.cleared) }
        rule.runOnIdle { active = listOf(AllRoute, FoldersRoute()) }
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle { assertNotSame(folder, observed) }
        rule.mainClock.autoAdvance = true
    }
}
