package app.luma.app.navigation

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.navigation3.ViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import app.luma.feature.all.AllRoute
import app.luma.feature.folders.FolderDetailRoute
import app.luma.feature.folders.FoldersRoute
import app.luma.feature.folders.FoldersScope
import app.luma.feature.folders.RecentlyDeletedRoute
import app.luma.feature.search.ExploreRoute
import app.luma.feature.settings.SettingsRoute
import app.luma.feature.wardrobe.OutfitBuilderRoute
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertFalse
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

        override fun onCleared() {
            cleared = true
        }
    }

    @Test
    fun aDiscardedBuilderDoesNotReturnFromTheBrowseCache() {
        var active by mutableStateOf<List<NavKey>>(listOf(AllRoute, OutfitBuilderRoute()))
        var observed: Probe? = null
        rule.setContent {
            val keys = rememberPageCache(active)
            val provider = rememberPinnedPageStores(keys)
            val entries = rememberDecoratedNavEntries(
                backStack = keys,
                entryDecorators = listOf(
                    rememberSaveableStateHolderNavEntryDecorator(),
                    remember(provider) { ViewModelStoreNavEntryDecorator(provider) },
                ),
                entryProvider = entryProvider<NavKey> {
                    entry<AllRoute> { observed = viewModel<Probe>() }
                    entry<OutfitBuilderRoute> { observed = viewModel<Probe>() }
                },
            )
            entries.last().Content()
        }
        rule.waitForIdle()
        val discarded = observed!!
        rule.runOnIdle { active = listOf(AllRoute) }
        rule.waitForIdle()
        rule.runOnIdle { assertTrue(discarded.cleared) }
        rule.runOnIdle { active = listOf(AllRoute, OutfitBuilderRoute()) }
        rule.waitForIdle()
        rule.runOnIdle { assertNotSame(discarded, observed) }
    }

    @Test
    fun aRootTabRoundTripWithTheRealFoldersRouteKeepsTheSameViewModel() {
        val folders = FoldersRoute(FoldersScope.Folders)
        var active by mutableStateOf<List<NavKey>>(listOf(AllRoute))
        var observed: Probe? = null
        rule.setContent {
            val keys = rememberRootEntryCache(active)
            val provider = rememberPinnedPageStores(keys)
            val entries =
                rememberDecoratedNavEntries(
                    backStack = keys,
                    entryDecorators =
                        listOf(
                            rememberSaveableStateHolderNavEntryDecorator(),
                            remember(provider) { ViewModelStoreNavEntryDecorator(provider) },
                        ),
                    entryProvider =
                        entryProvider<NavKey> {
                            entry<AllRoute> { observed = viewModel<Probe>() }
                            entry<FoldersRoute> { observed = viewModel<Probe>() }
                        },
                )
            entries.last().Content()
        }
        rule.waitForIdle()
        val all = observed!!
        // Folders tab, then the All tab (which pops Folders off the active stack), then Folders again.
        rule.runOnIdle { active = listOf(AllRoute, folders) }
        rule.waitForIdle()
        val foldersVm = observed!!
        rule.runOnIdle { active = listOf(AllRoute) }
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(100)
        rule.runOnIdle { active = listOf(AllRoute, folders) }
        rule.waitForIdle()
        rule.runOnIdle {
            assertSame("the Folders tab must not rebuild inside the retention window", foldersVm, observed)
            assertFalse(foldersVm.cleared)
            assertFalse(all.cleared)
        }
    }

    @Test
    fun thePageCapNeverEvictsARoot() {
        var active by mutableStateOf<List<NavKey>>(listOf(AllRoute, FoldersRoute()))
        var observed: Probe? = null
        rule.setContent {
            val keys = rememberRootEntryCache(active)
            val provider = rememberPinnedPageStores(keys)
            val entries =
                rememberDecoratedNavEntries(
                    backStack = keys,
                    entryDecorators =
                        listOf(
                            rememberSaveableStateHolderNavEntryDecorator(),
                            remember(provider) { ViewModelStoreNavEntryDecorator(provider) },
                        ),
                    entryProvider =
                        entryProvider<NavKey> {
                            entry<AllRoute> { observed = viewModel<Probe>() }
                            entry<FoldersRoute> { observed = viewModel<Probe>() }
                            entry<FolderDetailRoute> { observed = viewModel<Probe>() }
                        },
                )
            entries.last().Content()
        }
        rule.waitForIdle()
        val folders = observed!!
        // Fourteen recent folder pages: more than the cache holds. Child pages rotate out;
        // the root the dock returns to must not.
        repeat(14) { i ->
            rule.runOnIdle { active = listOf(AllRoute, FoldersRoute(), FolderDetailRoute(i + 1L)) }
            rule.waitForIdle()
            rule.runOnIdle { active = listOf(AllRoute, FoldersRoute()) }
            rule.waitForIdle()
        }
        rule.runOnIdle {
            assertSame(folders, observed)
            assertFalse(folders.cleared)
        }
    }

    @Test
    fun rootsSurviveTheRetentionWindowButPoppedChildIsStillCleared() {
        var active by mutableStateOf<List<NavKey>>(listOf(AllRoute, FoldersRoute()))
        var observed: Probe? = null
        var retained: List<NavKey> = emptyList()
        rule.setContent {
            val keys = rememberRootEntryCache(active, retentionMillis = 1_000)
            retained = keys
            val provider = rememberPinnedPageStores(keys)
            val entries =
                rememberDecoratedNavEntries(
                    backStack = keys,
                    entryDecorators =
                        listOf(
                            rememberSaveableStateHolderNavEntryDecorator(),
                            remember(provider) { ViewModelStoreNavEntryDecorator(provider) },
                        ),
                    entryProvider =
                        entryProvider<NavKey> {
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
        rule.runOnIdle {
            assertSame(folder, observed)
            assertFalse(folder.cleared)
        }
        rule.runOnIdle { active = listOf(AllRoute, FoldersRoute(), SettingsRoute()) }
        rule.waitForIdle()
        val child = observed!!
        rule.runOnIdle { active = listOf(AllRoute, FoldersRoute()) }
        rule.runOnIdle {
            assertTrue(child.cleared)
            assertSame(folder, observed)
        }
        rule.mainClock.autoAdvance = false
        rule.runOnIdle { active = listOf(AllRoute) }
        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(1_200)
        rule.waitForIdle()
        // Roots are session-retained: the dock can always come back to Folders.
        rule.runOnIdle {
            assertTrue("Folders must stay in the raw cache", retained.any { it is FoldersRoute })
            assertFalse(folder.cleared)
        }
        rule.mainClock.autoAdvance = true
        rule.runOnIdle { active = listOf(AllRoute, FoldersRoute()) }
        rule.waitForIdle()
        rule.runOnIdle { assertSame(folder, observed) }
    }

    @Test
    fun aPoppedContentPageKeepsItsStoreForTheRetentionWindow() {
        var active by mutableStateOf<List<NavKey>>(listOf(AllRoute, RecentlyDeletedRoute))
        var observed: Probe? = null
        rule.setContent {
            val keys = rememberPageCache(active, retentionMillis = 1_000)
            val provider = rememberPinnedPageStores(keys)
            val entries =
                rememberDecoratedNavEntries(
                    backStack = keys,
                    entryDecorators =
                        listOf(
                            rememberSaveableStateHolderNavEntryDecorator(),
                            remember(provider) { ViewModelStoreNavEntryDecorator(provider) },
                        ),
                    entryProvider =
                        entryProvider<NavKey> {
                            entry<AllRoute> { observed = viewModel<Probe>() }
                            entry<RecentlyDeletedRoute> { observed = viewModel<Probe>() }
                        },
                )
            entries.last().Content()
        }
        rule.waitForIdle()
        val trash = observed!!
        // Back to All, then reopen the same page inside the window: the same store, so the page
        // paints from its cached rows instead of reloading from nothing.
        rule.runOnIdle { active = listOf(AllRoute) }
        rule.runOnIdle { active = listOf(AllRoute, RecentlyDeletedRoute) }
        rule.runOnIdle {
            assertSame("a recent content page must keep its ViewModel", trash, observed)
            assertFalse(trash.cleared)
        }
        rule.mainClock.autoAdvance = false
        rule.runOnIdle { active = listOf(AllRoute) }
        rule.mainClock.advanceTimeByFrame()
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
            .idleFor(java.time.Duration.ofMillis(1_200))
        rule.mainClock.advanceTimeBy(1_200)
        rule.waitForIdle()
        rule.runOnIdle { assertTrue(trash.cleared) }
        rule.mainClock.autoAdvance = true
    }
}
