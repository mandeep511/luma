package app.luma.feature.folders

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import app.luma.core.model.MediaAccessLevel
import app.luma.designsystem.theme.LumaColorSchemes
import app.luma.designsystem.theme.LumaFonts
import app.luma.designsystem.theme.LumaTheme
import com.github.takahirom.roborazzi.captureRoboImage
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@Composable
internal fun Themed(dark: Boolean, content: @Composable () -> Unit) {
    LumaTheme(
        colors = if (dark) LumaColorSchemes.PearlDark else LumaColorSchemes.PearlLight,
        fonts = LumaFonts.System,
        content = content,
    )
}

/**
 * Folders root over fakes: light/dark (mock 04), Expanded list-detail, the recomposition contract
 * (pinning one folder must not recompose the others) and the empty and unavailable states.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-port-420dpi")
class FoldersScreenTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val compositions = ConcurrentHashMap<Long, AtomicInteger>()

    @After
    fun tearDown() {
        FolderProbe.onCardComposed = null
    }

    private fun library(): List<app.luma.core.model.FolderSummary> =
        listOf(
            folderSummary(1, "Camera", count = 12_480, pinned = true, pinOrder = 1),
            folderSummary(2, "Goa", count = 438, pinned = true, pinOrder = 2, parent = null),
            folderSummary(3, "Screenshots", count = 1_204, parent = "Pictures"),
            folderSummary(4, "WhatsApp Images", count = 5_320, parent = "Pictures"),
            folderSummary(
                5,
                "Camera",
                count = 1_630,
                sourceId = 2,
                sourceLabel = "SD card",
                available = false,
                cover = null,
            ),
            folderSummary(6, "Receipts", count = 0, parent = "Download"),
        )

    private fun viewModel(
        folders: List<app.luma.core.model.FolderSummary> = library(),
        sync: FakeSync = FakeSync(unavailable = 1),
        collections: List<app.luma.core.model.MediaCollection> = emptyList(),
    ): Triple<FoldersViewModel, FakeFolders, FakeCollections> {
        val repo = FakeFolders(folders)
        val cols = FakeCollections(collections)
        val vm =
            FoldersViewModel(
                folders = repo,
                collections = cols,
                trash = FakeTrash(RuntimeEnvironment.getApplication()),
                sync = sync,
                thumbnails = FakePipeline(),
            )
        return Triple(vm, repo, cols)
    }

    private fun show(
        dark: Boolean,
        vm: FoldersViewModel,
        onSettings: (() -> Unit)? = null,
        initialScope: FoldersScope = FoldersScope.Folders,
    ) {
        rule.setContent {
            Themed(dark) {
                FoldersScreen(
                    onOpenFolder = {},
                    onOpenMedia = {},
                    onOpenAppSettings = onSettings,
                    initialScope = initialScope,
                    viewModel = vm,
                )
            }
        }
        rule.waitUntil(5_000) { vm.state.value.loaded }
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
    }

    private fun shot(name: String) {
        rule.onRoot().captureRoboImage("src/test/snapshots/$name.png")
    }

    @Test
    fun rootSettingsOpensFromFoldersWithoutEnteringAnAndroidPermissionAction() {
        var opened = 0
        show(false, viewModel().first, onSettings = { opened++ })
        rule.onNodeWithContentDescription("Settings").performClick()
        rule.runOnIdle { assertEquals(1, opened) }
    }

    @Test
    fun foldersLight() {
        show(false, viewModel().first)
        shot("folders_light")
    }

    @Test
    fun foldersDark() {
        show(true, viewModel().first)
        shot("folders_dark")
    }

    @Test
    fun sameNamedFoldersAreToldApartByPlace() {
        show(false, viewModel().first)
        // "Camera · Internal · DCIM" and "Camera · SD card · DCIM": never by name alone.
        rule.onNodeWithText("Internal · DCIM").assertIsDisplayed()
    }

    @Test
    fun anUnavailableSourceStaysListedAsUnavailableNotDeleted() {
        show(false, viewModel().first)
        rule.onNodeWithText("Not connected").assertExists()
        rule.onNodeWithText("Storage removed", substring = true).assertExists()
    }

    @Test
    fun pinningOneFolderDoesNotRecomposeTheOthers() {
        FolderProbe.onCardComposed = { id ->
            compositions.getOrPut(id) { AtomicInteger() }.incrementAndGet()
        }
        val (vm, _, _) = viewModel()
        show(false, vm)
        val before = compositions.mapValues { it.value.get() }
        assertTrue(before.isNotEmpty())

        vm.setPinned(3, true)
        rule.waitUntil(5_000) { vm.state.value.pinned.any { it.idValue == 3L } }
        rule.waitForIdle()

        // Folders 1, 2, 4 and 6 keep their keys and inputs: they must not recompose.
        for (id in listOf(1L, 2L, 4L, 6L)) {
            assertEquals("folder $id recomposed", before[id], compositions[id]?.get())
        }
    }

    @Test
    fun noFoldersWhileDiscoveringShowsFindingNotEmpty() {
        val (vm, _, _) =
            viewModel(
                folders = emptyList(),
                sync = FakeSync(syncing = true, discoveryComplete = false),
            )
        show(false, vm)
        rule.onNodeWithText("Finding your folders").assertIsDisplayed()
    }

    @Test
    fun noAccessShowsTheAccessStateWithASettingsAction() {
        val (vm, _, _) =
            viewModel(folders = emptyList(), sync = FakeSync(access = MediaAccessLevel.None))
        show(false, vm)
        rule.onNodeWithText("Photo access is off").assertIsDisplayed()
        rule.onNodeWithText("Open settings").assertIsDisplayed()
    }

    @Test
    fun everythingExcludedExplainsAndOffersToShowThem() {
        val (vm, _, _) = viewModel(folders = listOf(folderSummary(1, "Camera", excluded = true)))
        show(false, vm)
        rule.onNodeWithText("All your folders are hidden").assertIsDisplayed()
        rule.onNodeWithText("Show hidden folders").assertIsDisplayed()
    }

    @Test
    fun collectionsTabListsCollectionsAndStatesThatFilesStayPut() {
        val (vm, _, _) = viewModel(collections = listOf(mediaCollection(7, "Goa trip", 38)))
        show(false, vm)
        rule.onNodeWithText("Collections").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Collections group photos without moving them.").assertIsDisplayed()
        rule.onNodeWithText("Goa trip").assertIsDisplayed()
        shot("folders_collections_light")
    }

    @Test
    fun theRouteIntentOpensTheCollectionsScope() {
        val (vm, _, _) = viewModel(collections = listOf(mediaCollection(7, "Goa trip", 38)))
        show(false, vm, initialScope = FoldersScope.Collections)
        // Explore's Collections card lands here: the Collections tab, not the physical folders.
        rule.onNodeWithText("Collections group photos without moving them.").assertIsDisplayed()
        rule.onNodeWithText("Goa trip").assertIsDisplayed()
        rule.onNodeWithText("Internal · DCIM").assertDoesNotExist()
    }

    @Test
    fun theUsersTabChoiceSurvivesRecreation() {
        val (vm, _, _) = viewModel(collections = listOf(mediaCollection(7, "Goa trip", 38)))
        val restoration = StateRestorationTester(rule)
        restoration.setContent {
            Themed(false) {
                FoldersScreen(
                    onOpenFolder = {},
                    initialScope = FoldersScope.Collections,
                    viewModel = vm,
                )
            }
        }
        rule.waitUntil(5_000) { vm.state.value.loaded }
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        rule.onNodeWithText("Goa trip").assertIsDisplayed()

        // "Folders" also names the screen, so pick the selectable tab, never the title.
        rule.onNode(hasText("Folders") and hasClickAction()).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Internal · DCIM").assertIsDisplayed()

        // Rotation or process recreation restores the user's own tab, not the route intent.
        restoration.emulateSavedInstanceStateRestore()
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        rule.onNodeWithText("Internal · DCIM").assertIsDisplayed()
        rule.onNodeWithText("Goa trip").assertDoesNotExist()
    }

    @Test
    fun switchingTabsKeepsEachGridsScrollPosition() {
        val manyFolders = (1L..60L).map { folderSummary(it, "Folder $it", count = 10) }
        val manyCollections = (1L..60L).map { mediaCollection(it, "Album $it") }
        val (vm, _, _) = viewModel(folders = manyFolders, collections = manyCollections)
        show(false, vm)
        // The Folders grid starts at the top.
        rule.onNodeWithText("Folder 1").assertIsDisplayed()

        rule.onNodeWithText("Collections").performClick()
        rule.waitForIdle()
        rule.onNode(
            hasScrollAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)
        ).performScrollToIndex(50)
        rule.waitForIdle()
        rule.onNodeWithText("Album 51").assertExists()

        // Collections' scroll must not carry over to Folders.
        rule.onNode(hasText("Folders") and hasClickAction()).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Folder 1").assertIsDisplayed()

        // And Folders' own position did not overwrite Collections'.
        rule.onNodeWithText("Collections").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Album 51").assertExists()
    }

    @Test
    fun reportingTheTabChoiceIsOneShotPerUserAction() {
        val (vm, _, _) = viewModel(collections = listOf(mediaCollection(7, "Goa trip", 38)))
        val reported = mutableListOf<FoldersScope>()
        rule.setContent {
            Themed(false) {
                FoldersScreen(
                    onOpenFolder = {},
                    initialScope = FoldersScope.Collections,
                    onScopeChange = { reported += it },
                    viewModel = vm,
                )
            }
        }
        rule.waitUntil(5_000) { vm.state.value.loaded }
        rule.waitForIdle()
        // Composition and restoration do not report anything.
        rule.runOnIdle { assertEquals(emptyList<FoldersScope>(), reported) }

        rule.onNode(hasText("Folders") and hasClickAction()).performClick()
        rule.runOnIdle { assertEquals(listOf(FoldersScope.Folders), reported) }
        // Tapping the already selected tab is not a new choice.
        rule.onNode(hasText("Folders") and hasClickAction()).performClick()
        rule.runOnIdle { assertEquals(listOf(FoldersScope.Folders), reported) }
    }

    @Test
    @Config(qualifiers = "w900dp-h560dp-land-420dpi")
    fun theRouteIntentOpensCollectionsInListDetailToo() {
        val (vm, _, cols) = viewModel(collections = listOf(mediaCollection(7, "Goa trip", 38)))
        val detail =
            FolderDetailViewModel(
                folders = FakeFolders(emptyList()),
                collections = cols,
                trash = FakeTrash(RuntimeEnvironment.getApplication()),
                media = FakeMedia(),
                thumbnails = FakePipeline(),
            )
        rule.setContent {
            Themed(false) {
                FoldersScreen(
                    onOpenFolder = {},
                    onOpenMedia = {},
                    initialScope = FoldersScope.Collections,
                    viewModel = vm,
                    detailViewModel = { detail },
                )
            }
        }
        rule.waitUntil(5_000) { vm.state.value.loaded }
        rule.waitUntil(5_000) { detail.header.value is DetailHeader.OfCollection }
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        // List pane: collections, not the physical folder cards. Detail pane: the first collection.
        rule.onNodeWithText("Internal · DCIM").assertDoesNotExist()
        assertEquals("Goa trip", (detail.header.value as DetailHeader.OfCollection).collection.name)
    }

    @Test
    @Config(qualifiers = "w900dp-h560dp-land-420dpi")
    fun switchingScopeInListDetailShowsTheNewScopesFirstItem() {
        val (vm, repo, cols) =
            viewModel(
                folders = listOf(folderSummary(1, "Camera", count = 4)),
                collections = listOf(mediaCollection(7, "Goa trip", count = 1)),
            )
        cols.members = mapOf(7L to listOf(timelineItem(7_001)))
        val detail =
            FolderDetailViewModel(
                folders = repo,
                collections = cols,
                trash = FakeTrash(RuntimeEnvironment.getApplication()),
                media = FakeMedia(),
                thumbnails = FakePipeline(),
            )
        rule.setContent {
            Themed(false) {
                FoldersScreen(
                    onOpenFolder = {},
                    onOpenMedia = {},
                    viewModel = vm,
                    detailViewModel = { detail },
                )
            }
        }
        rule.waitUntil(5_000) { vm.state.value.loaded }
        rule.waitUntil(5_000) { detail.header.value is DetailHeader.OfFolder }
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()

        // The selected folder id must not stay the detail source after the list switches scopes.
        rule.onNode(hasText("Collections") and hasClickAction()).performClick()
        rule.waitUntil(5_000) { detail.header.value is DetailHeader.OfCollection }
        assertEquals("Goa trip", (detail.header.value as DetailHeader.OfCollection).collection.name)
    }

    @Test
    @Config(qualifiers = "w900dp-h560dp-land-420dpi")
    fun expandedWidthIsListDetailWithTheFirstFolderSelected() {
        val (vm, repo, _) = viewModel()
        val detail =
            FolderDetailViewModel(
                folders = repo.also { it.setMedia(1L, 60) },
                collections = FakeCollections(),
                trash = FakeTrash(RuntimeEnvironment.getApplication()),
                media = FakeMedia(),
                thumbnails = FakePipeline(),
            )
        rule.setContent {
            Themed(false) {
                FoldersScreen(
                    onOpenFolder = {},
                    onOpenMedia = {},
                    viewModel = vm,
                    detailViewModel = { detail },
                )
            }
        }
        rule.waitUntil(5_000) { vm.state.value.loaded }
        rule.waitUntil(5_000) { detail.items.items.isNotEmpty() }
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        // The first folder (Camera, pinned first) is the default detail.
        assertTrue(detail.header.value is DetailHeader.OfFolder)
        shot("folders_expanded_light")
    }
}
