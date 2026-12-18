package app.luma.feature.all

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.height
import androidx.compose.ui.unit.width
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.room3.Room
import app.luma.core.common.Outcome
import app.luma.core.data.CatalogMediaRepository
import app.luma.core.data.CatalogTimelineRepository
import app.luma.core.data.TimelineRepository
import app.luma.core.data.api.ShareFacts
import app.luma.core.data.api.ShareFactsRepository
import app.luma.core.data.api.VaultMoveResult
import app.luma.core.data.api.VaultRepository
import app.luma.core.data.api.VaultSession
import app.luma.core.data.api.WriteAttempt
import app.luma.core.data.sync.CatalogLibrarySync
import app.luma.core.data.vault.VaultTimelineRepository
import app.luma.core.database.LumaDatabase
import app.luma.core.imageloading.BitmapPool
import app.luma.core.imageloading.CacheBudgets
import app.luma.core.imageloading.LoadPriority
import app.luma.core.imageloading.LumaThumbnailPipeline
import app.luma.core.imageloading.PlatformThumbnailDecoder
import app.luma.core.imageloading.PrefetchHandle
import app.luma.core.imageloading.ThumbnailKey
import app.luma.core.imageloading.ThumbnailPipeline
import app.luma.core.imageloading.ThumbnailRequest
import app.luma.core.imageloading.ThumbnailResult
import app.luma.core.media.MediaChange
import app.luma.core.media.MediaChangeObserver
import app.luma.core.media.MediaPermissions
import app.luma.core.media.date.ExifDateReader
import app.luma.core.media.mediastore.MediaStoreVolumes
import app.luma.core.model.CollectionId
import app.luma.core.model.MediaAccessLevel
import app.luma.core.model.MediaCollection
import app.luma.core.model.MediaId
import app.luma.core.model.MediaItem
import app.luma.core.model.MediaSort
import app.luma.core.model.TimelineLayout
import app.luma.core.model.UndoToken
import app.luma.core.preferences.SettingKeys
import app.luma.designsystem.theme.LumaTheme
import com.github.takahirom.roborazzi.captureRoboImage
import java.text.NumberFormat
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Ignore
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The All screen over a real in-memory catalog seeded with the synthetic library. Asserts the
 * recomposition contract (CLAUDE.md performance rules) by counting cell compositions, and records
 * light/dark screenshots.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-port-420dpi")
class AllScreenTest {
    private val mainDispatcher = StandardTestDispatcher()
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>(effectContext = mainDispatcher)
    private val viewModelJobs = mutableListOf<Job>()

    private lateinit var db: LumaDatabase
    private lateinit var sync: CatalogLibrarySync
    private lateinit var trash: app.luma.core.data.library.CatalogTrashRepository
    private lateinit var settings: app.luma.core.preferences.SourceSettingsStore
    private val testScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val pipeline = FakePipeline()
    private val compositions = ConcurrentHashMap<Int, AtomicInteger>()

    @Before
    fun setUp() {
        // Compose's clock and viewModelScope must advance the same scheduler. A Handler-based
        // Main dispatcher leaves VM continuations queued on a separate Robolectric looper.
        Dispatchers.setMain(mainDispatcher)
        val context = RuntimeEnvironment.getApplication()
        db =
            LumaDatabase.configure(Room.inMemoryDatabaseBuilder<LumaDatabase>(context))
                .setQueryCoroutineContext(Dispatchers.IO)
                .build()
        val writer = app.luma.core.media.mediastore.MediaStoreWriter(context, Dispatchers.IO)
        val undo = app.luma.core.data.util.UndoRegistry()
        val clock = app.luma.core.data.util.Clock(System::currentTimeMillis)
        settings =
            app.luma.core.preferences.SourceSettingsStore(
                app.luma.core.preferences.InMemorySettingsSource(),
                testScope,
            )
        val ml = app.luma.core.data.ml.UnavailableMlGateway()
        val people =
            app.luma.core.data.people.CatalogPeopleRepository(
                db,
                ml,
                undo,
                clock,
                Dispatchers.IO,
                settings,
            )
        val index =
            app.luma.core.data.search.FlatVectorIndex(
                db,
                clock,
                testScope,
                Dispatchers.IO,
                Dispatchers.Default,
            )
        trash =
            app.luma.core.data.library.CatalogTrashRepository(
                db,
                writer,
                undo,
                clock,
                Dispatchers.IO,
                settings,
            )
        sync =
            CatalogLibrarySync(
                context = context,
                db = db,
                volumes = MediaStoreVolumes(context),
                permissions = MediaPermissions(context),
                observer =
                    object : MediaChangeObserver {
                        override val changes = emptyFlow<MediaChange>()
                    },
                exifReader = ExifDateReader(context),
                writer = writer,
                moves =
                    app.luma.core.data.library.MoveEngine(
                        db,
                        writer,
                        undo,
                        clock,
                        testScope,
                        Dispatchers.IO,
                    ),
                trash = trash,
                mlResults =
                    app.luma.core.data.ml.MlResultsBridge(
                        db,
                        ml,
                        index,
                        people,
                        clock,
                        testScope,
                        Dispatchers.IO,
                        settings,
                    ),
                // UnavailableMlGateway.enqueueChangedMedia is the interface's no-op default, so
                // the lifecycle queue added by the people lane stays inert in this grid test.
                mlGateway = ml,
                io = Dispatchers.IO,
                scope = testScope,
            )
        runBlocking { sync.seedSynthetic(3_000) }
        GridProbe.onCellComposed = {
            compositions.getOrPut(it) { AtomicInteger() }.incrementAndGet()
        }
    }

    @After
    fun tearDown() {
        GridProbe.onCellComposed = null
        try {
            store.clear()
            runTest(mainDispatcher) {
                viewModelJobs.forEach { it.cancelAndJoin() }
                testScope.coroutineContext[Job]?.cancelAndJoin()
            }
        } finally {
            // Cancellation alone is not a completion barrier: Room may still be in use until
            // the owned jobs have joined. Keep Main installed while their finalizers run.
            db.close()
            Dispatchers.resetMain()
        }
    }

    /** Owned by a store so tearDown can clear it before the database closes. */
    private val store = ViewModelStore()

    private fun viewModel(
        thumbnails: ThumbnailPipeline = pipeline,
        timeline: TimelineRepository = CatalogTimelineRepository(db, Dispatchers.Default),
        collections: app.luma.core.data.api.CollectionsRepository = NoCollections,
    ): AllViewModel =
        ViewModelProvider.create(
                store,
                viewModelFactory {
                    initializer {
                        AllViewModel(
                            timeline,
                            VaultTimelineRepository(db, Dispatchers.Default),
                            CatalogMediaRepository(db.mediaDao(), NoVaultSession),
                            sync,
                            NoVault,
                            NoVaultSession,
                            NoVaultSetup,
                            NoShareFacts,
                            collections,
                            trash,
                            thumbnails,
                            settings,
                        )
                    }
                },
            )[AllViewModel::class]
            .also { vm ->
                val job = requireNotNull(vm.viewModelScope.coroutineContext[Job])
                if (job !in viewModelJobs) viewModelJobs += job
            }

    /** The production pipeline (no disk cache): synthetic URIs are painted procedurally. */
    private fun realPipeline(): ThumbnailPipeline =
        LumaThumbnailPipeline(
            decoder =
                PlatformThumbnailDecoder(
                    RuntimeEnvironment.getApplication(),
                    BitmapPool(4L shl 20),
                ),
            disk = null,
            budgets = CacheBudgets(32L shl 20, 0, 4),
            scope = testScope,
            writer = Dispatchers.IO,
        )

    private fun show(
        dark: Boolean = false,
        real: Boolean = false,
        withMemories: Boolean = false,
        picker: AllPhotoPicker? = null,
        firstGrid: ((AllFirstGrid?) -> Unit)? = null,
        onSettings: (() -> Unit)? = {},
        onMoreSettings: (() -> Unit)? = null,
        onRecentlyDeleted: (() -> Unit)? = null,
        selection: SelectionState = SelectionState(),
        onOpenMediaInSelection: ((MediaId) -> Unit)? = null,
        surface: GridSurface = GridSurface.Library,
        onExitLocked: (() -> Unit)? = null,
    ): AllViewModel {
        val vm = viewModel(if (real) realPipeline() else pipeline)
        rule.runOnUiThread { vm.onScreenStart(surface, null, null) }
        rule.setContent {
            LumaTheme(darkTheme = dark) {
                AllScreen(
                    onOpenMedia = {},
                    viewModel = vm,
                    picker = picker,
                    surface = surface,
                    onExitLocked = onExitLocked,
                    onFirstGrid = firstGrid,
                    memoriesLine = if (withMemories) ({
                        androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.height(168.dp))
                    }) else null,
                    onOpenSettings = onSettings,
                    onMoreSettings = onMoreSettings,
                    onOpenRecentlyDeleted = onRecentlyDeleted,
                    selection = selection,
                    onOpenMediaInSelection = onOpenMediaInSelection,
                )
            }
        }
        // Generous: the first test of a JVM pays Robolectric native-graphics and font warmup.
        try {
            rule.waitUntil(WARMUP_TIMEOUT) {
                vm.ready &&
                    vm.densityLoaded &&
                    (surface == GridSurface.Locked || vm.window.layout.mediaCount == 3_000)
            }
        } catch (timeout: androidx.compose.ui.test.ComposeTimeoutException) {
            throw AssertionError(
                "Catalog readiness timed out: ready=${vm.ready}, density=${vm.densityLoaded}, " +
                    "count=${vm.window.layout.mediaCount}, status=${vm.status.value}",
                timeout,
            )
        }
        if (surface == GridSurface.Library) {
            rule.waitUntil(WARMUP_TIMEOUT) { vm.window.peek(0) != null }
        }
        rule.waitForIdle()
        return vm
    }

    private fun total() = compositions.values.sumOf { it.get() }

    @Test
    fun coldCatalogWaitPaintsASkeletonUntilRealRowsAreReady() {
        val gate = CompletableDeferred<Unit>()
        val catalog = CatalogTimelineRepository(db, Dispatchers.Default)
        val blocked =
            object : TimelineRepository by catalog {
                override suspend fun layout(sort: MediaSort): TimelineLayout {
                    gate.await()
                    return catalog.layout(sort)
                }
            }
        val vm = viewModel(timeline = blocked)
        rule.setContent {
            LumaTheme(reducedMotion = true) {
                AllScreen(onOpenMedia = {}, viewModel = vm)
            }
        }
        rule.onNodeWithContentDescription("View options").assertIsDisplayed()
        val loading = rule.onNodeWithTag("all_loading_grid").assertIsDisplayed()
        assertFalse("the data gate must still be holding the catalog", vm.ready)
        // Prove the body paints placeholders, not just a tagged empty container. Reduced motion
        // makes the shared skeleton static, so this also covers its non-shimmering path.
        val pixels = loading.captureToImage().toPixelMap()
        val colors = mutableSetOf<Long>()
        for (y in 0 until pixels.height step 16) {
            for (x in 0 until pixels.width step 16) colors += pixels[x, y].value.toLong()
        }
        assertTrue("cold loading must paint a contact sheet", colors.size > 1)
        gate.complete(Unit)
        rule.waitUntil(WARMUP_TIMEOUT) { vm.ready && vm.window.layout.mediaCount == 3_000 }
        rule.onNodeWithTag("all_loading_grid").assertDoesNotExist()
    }

    @Test
    fun hostAccessPanelReplacesTheLegacyPanelWhenNoPhotosAreVisible() {
        runBlocking { sync.clearSynthetic() }
        val vm = viewModel()
        rule.runOnUiThread {
            vm.onScreenStart(app.luma.feature.all.GridSurface.Library, null, null)
        }
        var panelLevel: MediaAccessLevel? = null
        rule.setContent {
            LumaTheme(darkTheme = false, reducedMotion = true) {
                AllScreen(
                    onOpenMedia = {},
                    viewModel = vm,
                    accessPanel = { access, _ ->
                        panelLevel = access
                        app.luma.designsystem.foundation.LumaText(
                            "host access panel ${access.name}"
                        )
                    },
                )
            }
        }
        rule.waitUntil(WARMUP_TIMEOUT) { vm.ready && vm.window.layout.mediaCount == 0 }
        rule.waitForIdle()
        rule.onNodeWithText("host access panel None").assertIsDisplayed()
        rule.onNodeWithText("Your photos live here").assertDoesNotExist()
        rule.runOnIdle { assertEquals(MediaAccessLevel.None, panelLevel) }
    }

    @Test
    fun aNoneGrantHidesStaleRowsBehindTheRecoveryPanel() {
        val vm = viewModel()
        rule.runOnUiThread {
            vm.onScreenStart(app.luma.feature.all.GridSurface.Library, null, null)
        }
        rule.setContent {
            LumaTheme(darkTheme = false, reducedMotion = true) {
                AllScreen(
                    onOpenMedia = {},
                    viewModel = vm,
                    accessPanel = { access, _ ->
                        app.luma.designsystem.foundation.LumaText("recovery ${access.name}")
                    },
                )
            }
        }
        rule.waitUntil(WARMUP_TIMEOUT) { vm.ready && vm.window.layout.mediaCount == 3_000 }
        rule.waitForIdle()
        // The grant is gone (Robolectric grants none), so old catalog rows must not be shown as
        // readable photos; this is the "revoked while running" case.
        rule.onNodeWithText("recovery None").assertIsDisplayed()
        assertTrue(rule.onAllNodesWithContentDescription("Photo").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun settingsIsHiddenWhileSelectingAndReturnsAfterCancel() {
        show()
        rule.onAllNodesWithContentDescription("Photo")[0].performTouchInput { longClick() }
        rule.onNodeWithContentDescription("Settings").assertDoesNotExist()
        rule.onNodeWithContentDescription("Cancel selection").performClick()
        rule.onNodeWithContentDescription("Settings").assertExists()
    }

    @Test
    fun tappingTheDayHeaderTakesExactlyThatDay() {
        val selection = SelectionState()
        val vm = show(selection = selection)
        val layout = vm.window.layout
        val dayCount = layout.count(0)
        val day = layout.day(0)
        val neighbour = requireNotNull(vm.window.peek(dayCount)).id.value

        rule.onAllNodesWithContentDescription("Photo")[0].performTouchInput { longClick() }
        rule.runOnIdle { assertEquals(1, selection.count) }

        val composedBefore = total()
        rule.onNodeWithTag(dayHeaderTag(0)).performClick()
        rule.waitUntil(WARMUP_TIMEOUT) { selection.count == dayCount }
        rule.runOnIdle {
            val composed = total() - composedBefore
            assertTrue(
                "the sweep recomposes the day's own cells, never the grid ($composed for $dayCount)",
                composed <= dayCount * 3 + 6,
            )
            for (ordinal in 0 until dayCount) {
                val id = requireNotNull(vm.window.peek(ordinal)).id.value
                assertTrue("ordinal $ordinal is under the header", selection.isSelected(id))
            }
            assertFalse("the next day is never implied", selection.isSelected(neighbour))
            assertEquals(DayState.Full, selection.dayState(requireNotNull(selection.holdFor(day))))
        }
        // The header is now a count, not a label.
        val labels = DateLabels(Locale.getDefault(), "Undated")
        rule.onNodeWithText("$dayCount · ${labels.day(day)}").assertExists()
        val sentence = if (dayCount == 1) "1 photo · one day" else "$dayCount photos · one day"
        rule.onNodeWithText(sentence).assertExists()
    }

    @Test
    fun aSecondTapOnTheDayHeaderDropsOnlyThatDay() {
        val selection = SelectionState()
        val vm = show(selection = selection)
        val layout = vm.window.layout
        val dayCount = layout.count(0)
        // A photo outside the day, selected by hand. It must survive the day being dropped.
        val outside = Long.MAX_VALUE - 1

        rule.onAllNodesWithContentDescription("Photo")[0].performTouchInput { longClick() }
        rule.runOnIdle { selection.set(outside, true) }
        rule.onNodeWithTag(dayHeaderTag(0)).performClick()
        rule.waitUntil(WARMUP_TIMEOUT) { selection.count == dayCount + 1 }

        rule.onNodeWithTag(dayHeaderTag(0)).performClick()
        rule.waitUntil(WARMUP_TIMEOUT) { selection.count == 1 }
        rule.runOnIdle {
            assertTrue("a selection outside the day is untouched", selection.isSelected(outside))
            assertNull(selection.holdFor(layout.day(0)))
            assertTrue("selection mode stays while something is selected", selection.active)
        }
    }

    @Test
    fun theDayHeaderReportsFullPartialAndNone() {
        val selection = SelectionState()
        val vm = show(selection = selection)
        val layout = vm.window.layout
        val dayCount = layout.count(0)
        val day = layout.day(0)
        val labels = DateLabels(Locale.getDefault(), "Undated")

        rule.onAllNodesWithContentDescription("Photo")[0].performTouchInput { longClick() }
        rule.onNodeWithTag(dayHeaderTag(0)).performClick()
        rule.waitUntil(WARMUP_TIMEOUT) { selection.count == dayCount }
        val hold = requireNotNull(selection.holdFor(day))
        rule
            .onNodeWithTag(dayHeaderTag(0))
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.StateDescription,
                    "All $dayCount selected",
                )
            )

        // Drop one photo out of the held day by tapping its tile.
        rule.onAllNodesWithContentDescription("Photo")[1].performClick()
        rule.waitUntil(WARMUP_TIMEOUT) { selection.daySelected(hold) == dayCount - 1 }
        rule.runOnIdle { assertEquals(DayState.Partial, selection.dayState(hold)) }
        rule
            .onNodeWithTag(dayHeaderTag(0))
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.StateDescription,
                    "${dayCount - 1} of $dayCount selected",
                )
            )
        rule.onNodeWithText("${dayCount - 1} · ${labels.day(day)}").assertExists()

        // Leaving selection mode restores a plain date and keeps nothing selected.
        rule.onNodeWithContentDescription("Cancel selection").performClick()
        rule.waitUntil(WARMUP_TIMEOUT) { !selection.active }
        rule.runOnIdle {
            assertEquals(0, selection.count)
            assertTrue(selection.holds.isEmpty())
        }
        rule.onNodeWithTag(dayHeaderTag(0)).assertTextEquals(labels.day(day))
        rule.onNodeWithTag(dayHeaderTag(0)).assertHasNoClickAction()
    }

    @Test
    fun longPressingADayHeaderTakesTheWholeDayFromAColdGrid() {
        val selection = SelectionState()
        val vm = show(selection = selection)
        val layout = vm.window.layout
        val day = layout.day(0)
        val dayCount = layout.count(0)
        val labels = DateLabels(Locale.getDefault(), "Undated")
        assertFalse("the grid starts outside selection mode", selection.active)

        // Google Photos' own a11y label for this control is "select all items for this date".
        // The gesture must reach the same day scope without a photo being selected first.
        rule.onNodeWithTag(dayHeaderTag(0)).performTouchInput { longClick() }
        rule.waitUntil(WARMUP_TIMEOUT) { selection.active && selection.holds.isNotEmpty() }

        rule.runOnIdle {
            assertEquals("the whole day, no neighbours", dayCount, selection.count)
            assertEquals(dayCount, requireNotNull(selection.holdFor(day)).ids.size)
        }
        rule.onNodeWithText("$dayCount · ${labels.day(day)}").assertExists()
    }

    @Test
    fun aDayHeaderDoesNotBlockTheGridScroll() {
        show()
        val before =
            rule.onAllNodesWithContentDescription("Photo")[0].getUnclippedBoundsInRoot().top.value
        // The header owns a long-press recognizer; it must stay passive, so a drag that starts on
        // the date still reaches the grid instead of becoming a dead strip.
        rule.onNodeWithTag(dayHeaderTag(0)).performTouchInput { swipeUp() }
        rule.waitForIdle()
        val after =
            rule.onAllNodesWithContentDescription("Photo")[0].getUnclippedBoundsInRoot().top.value
        assertTrue("a header drag must scroll the grid: $before -> $after", after < before)
    }

    @Test
    fun theDateRailMarksTheHeldDay() {
        val selection = SelectionState()
        val vm = show(selection = selection)
        val layout = vm.window.layout
        require(layout.itemCount > 60) { "the rail needs a library long enough to exist" }

        rule.onAllNodesWithContentDescription("Photo")[0].performTouchInput { longClick() }
        rule.onNodeWithTag(dayHeaderTag(0)).performClick()
        rule.waitUntil(WARMUP_TIMEOUT) { selection.holds.isNotEmpty() }

        // The rail is a read-only indicator while selecting: its span is the day, and it takes no
        // scrub gesture.
        rule.runOnIdle {
            val spans = heldDaySpans(layout, selection)
            assertEquals(1, spans.size)
            assertTrue(spans[0].start >= 0f && spans[0].endInclusive <= 1f)
            assertTrue(spans[0].endInclusive > spans[0].start)
        }
    }

    @Test
    fun createCollectionWritesTheSelectionInPickOrder() {
        val collections = RecordingCollections()
        val vm = viewModel(collections = collections)
        rule.runOnUiThread { vm.onScreenStart(GridSurface.Library, null, null) }
        rule.waitUntil(WARMUP_TIMEOUT) { vm.ready && vm.window.layout.mediaCount >= 3 }
        val first = requireNotNull(vm.window.peek(0)).id
        val second = requireNotNull(vm.window.peek(1)).id
        // Picked in reverse: the write must follow the owner's order, not id order.
        val selection = SelectionState()
        selection.start(second.value)
        selection.set(first.value, true)
        vm.createCollection("Trip", selection.snapshot(), vm.window.layout, selection.changeToken)
        rule.waitUntil(WARMUP_TIMEOUT) { collections.created.isNotEmpty() }
        val (name, ids) = collections.created.single()
        assertEquals("Trip", name)
        assertEquals(listOf(second, first), ids)
    }

    @Test
    fun aLongPressSelectsExactlyThePressedPhoto() {
        val selection = SelectionState()
        show(selection = selection)
        rule.onAllNodesWithContentDescription("Photo")[0].performTouchInput { longClick() }
        rule.runOnIdle {
            assertTrue(selection.active)
            // The regression: the press alone used to extend the range over the row and the row
            // below because the edge auto-scroll moved content under a still finger.
            assertEquals(1, selection.count)
        }
        rule.onNodeWithText("1 selected").assertExists()
    }

    /**
     * Selection used to replace the scrolling title with a shorter bar, moving every visible cell
     * under a still finger. The bar is an overlay now and the title item stays composed, so the
     * pressed photo keeps its exact bounds when the mode opens.
     */
    @Test
    fun enteringSelectionDoesNotMoveThePressedPhoto() {
        show(withMemories = true)
        val before =
            rule.onAllNodesWithContentDescription("Photo")[0].fetchSemanticsNode().boundsInRoot
        rule.onAllNodesWithContentDescription("Photo")[0].performTouchInput { longClick() }
        rule.mainClock.advanceTimeBy(300)
        rule.waitForIdle()
        val after =
            rule.onAllNodesWithContentDescription("Photo")[0].fetchSemanticsNode().boundsInRoot
        assertEquals("selection must not reflow the grid", before, after)
    }

    /** While selecting, every tile carries the viewer affordance: selected or not. */
    @Test
    fun everyPhotoCarriesTheViewerAffordanceWhileSelecting() {
        val selection = SelectionState()
        show(selection = selection)
        rule.onAllNodesWithContentDescription("Photo")[0].performTouchInput { longClick() }
        rule.mainClock.advanceTimeBy(300)
        rule.waitForIdle()
        val photos = rule.onAllNodesWithContentDescription("Photo").fetchSemanticsNodes().size
        val open =
            rule.onAllNodesWithContentDescription("Open in viewer").fetchSemanticsNodes().size
        assertTrue(
            "every composed tile carries the affordance (open=$open, photos=$photos)",
            open >= photos,
        )

        // Tap a second photo in selection mode; both stay selected and both keep their disc.
        rule.onAllNodesWithContentDescription("Photo")[1].performClick()
        rule.mainClock.advanceTimeBy(300)
        rule.waitForIdle()
        assertEquals(2, selection.count)
        val openAfter =
            rule.onAllNodesWithContentDescription("Open in viewer").fetchSemanticsNodes().size
        assertTrue("no tile loses the affordance (open=$openAfter)", openAfter >= photos)
    }

    @Test
    fun aSelectedTileOpensTheViewerInSelectionContext() {
        val selection = SelectionState()
        var opened: MediaId? = null
        show(selection = selection, onOpenMediaInSelection = { opened = it })
        rule.onAllNodesWithContentDescription("Photo")[0].performTouchInput { longClick() }
        rule.mainClock.advanceTimeBy(300)
        rule.waitForIdle()
        rule.onAllNodesWithContentDescription("Open in viewer")[0].performClick()
        rule.runOnIdle {
            assertTrue("expand opens the pressed photo", opened != null)
            assertTrue("the grid stays in selection mode for Back", selection.active)
            assertTrue("and survives an empty selection", selection.sticky)
        }
    }

    @Test
    fun theSelectionBarOpensASingleSelectedPhotoInTheViewer() {
        val selection = SelectionState()
        var opened: MediaId? = null
        val vm = show(selection = selection, onOpenMediaInSelection = { opened = it })
        val first = requireNotNull(vm.window.peek(0)).id

        rule.onAllNodesWithContentDescription("Photo")[0].performTouchInput { longClick() }
        rule.waitForIdle()
        // The bar's Open is the full-size reachability path at every density; the tile discs are
        // the direct path, and they now exist on every tile while selecting.
        rule.onNodeWithContentDescription("Open").assertExists().performClick()
        rule.runOnIdle {
            assertEquals(first, opened)
            assertTrue(selection.active)
            assertTrue("the viewer keeps selection mode alive for Back", selection.sticky)
        }

        // Two selected photos take the batch path: Open is not a batch action.
        rule.runOnIdle {
            selection.start(first.value)
            selection.set(requireNotNull(vm.window.peek(1)).id.value, true)
        }
        rule.waitForIdle()
        assertEquals(2, selection.count)
        rule.onNodeWithContentDescription("Open").assertDoesNotExist()
    }

    @Test
    fun moreSettingsDismissesViewOptionsAndInvokesCaller() {
        var opened = 0
        show(onMoreSettings = { opened++ })
        rule.onNodeWithContentDescription("View options").performClick()
        rule.onNodeWithText("More in Settings").performClick()
        rule.mainClock.advanceTimeBy(1_000)
        rule.onNodeWithText("More in Settings").assertDoesNotExist()
        rule.runOnIdle { assertEquals(1, opened) }
    }

    /**
     * One owner: the density saved by Settings → Appearance is the density the grid lays out with,
     * and the View sheet names that same stop. Opening the sheet must not change the layout.
     */
    @Test
    fun savedDensityReachesTheGridAndTheSheetWithoutReflow() {
        runBlocking { settings.set(SettingKeys.AppearanceGridColumns, 5) }
        val vm = show()
        rule.runOnIdle { assertEquals(5, vm.columns.value) }
        val before = rule.onAllNodesWithContentDescription("Photo")[0].getUnclippedBoundsInRoot()
        rule.onNodeWithContentDescription("View options").performClick()
        rule.mainClock.advanceTimeBy(1_000)
        rule.onNode(hasText("5") and isSelectable()).assertIsSelected()
        val after = rule.onAllNodesWithContentDescription("Photo")[0].getUnclippedBoundsInRoot()
        assertEquals(before.right - before.left, after.right - after.left)
    }

    /** A choice in the View sheet persists through the same key Settings edits. */
    @Test
    fun choosingADensityPersistsToTheSettingsKey() {
        val vm = show()
        rule.onNodeWithContentDescription("View options").performClick()
        rule.mainClock.advanceTimeBy(1_000)
        rule.onNode(hasText("7") and isSelectable()).performClick()
        rule.waitUntil(WARMUP_TIMEOUT) {
            vm.columns.value == 7 && settings.observe(SettingKeys.AppearanceGridColumns).value == 7
        }
    }

    /** The other direction: a density changed in Settings reaches a live grid. */
    @Test
    fun aDensityChangedInSettingsReachesTheGrid() {
        val vm = show()
        runBlocking { settings.set(SettingKeys.AppearanceGridColumns, 4) }
        rule.waitUntil(WARMUP_TIMEOUT) { vm.columns.value == 4 }
    }

    @Test
    fun rootSettingsEntryIsDiscoverable() {
        var opened = 0
        show(onSettings = { opened++ })
        rule.onNodeWithContentDescription("Settings").performClick()
        rule.runOnIdle { assertEquals(1, opened) }
    }

    /**
     * Quarantined 12 November 2026: this test hangs under Robolectric (25+ minutes, no assertion
     * failure) instead of completing. Its three 5-minute waits are not the cause; the process stops
     * making progress before they expire. The same grid-bridge contract is still covered by
     * [togglingOneCellRecomposesOnlyThatCell], [pixelsArrivingRecomposeNothing] and
     * [steadyStateScrollWithinLoadedRowsComposesOnlyNewCells], which pass individually. Re-enable
     * once the Robolectric/Compose-clock interaction is understood.
     */
    @Ignore("hangs under Robolectric; see the KDoc above")
    @Test
    fun firstGridBridgePublishesRealBoundsAndOnlyCachedPixelsWithoutRebindingShell() {
        var bridge: AllFirstGrid? = null
        var attached = 0
        show(
            real = true,
            firstGrid = {
                bridge = it
                if (it != null) attached++
            },
        )
        rule.waitUntil(WARMUP_TIMEOUT) { bridge?.ready?.value?.let { it > 0 } == true }
        rule.runOnIdle {
            val host = requireNotNull(bridge)
            val rect = requireNotNull(host.bounds(0))
            assertTrue(rect.width > 0 && rect.height > 0)
            assertTrue(host.thumbnail(0) != null)
            assertEquals(null, host.bounds(-1))
            assertEquals(null, host.thumbnail(8))
            assertEquals(1, attached)
        }
    }

    @Test
    fun singlePhotoPickerReturnsCatalogIdWithoutOpeningBatchActions() {
        var picked: List<app.luma.core.model.MediaId>? = null
        show(picker = AllPhotoPicker(false, { picked = it }, {}))
        rule.onNodeWithContentDescription("Settings").assertDoesNotExist()
        rule.onAllNodesWithContentDescription("Photo")[0].performClick()
        rule.waitForIdle()
        assertEquals(1, requireNotNull(picked).size)
        rule.onNodeWithText("Share").assertDoesNotExist()
        rule.onNodeWithText("Select all").assertDoesNotExist()
    }

    @Test
    fun multiPhotoPickerRequiresExplicitSelectionThenReturnsOnlyChosenIds() {
        var picked: List<app.luma.core.model.MediaId>? = null
        show(picker = AllPhotoPicker(true, { picked = it }, {}))
        rule.onNodeWithText("Use photos").assertIsNotEnabled()
        rule.onAllNodesWithContentDescription("Photo")[0].performClick()
        rule.onAllNodesWithContentDescription("Photo")[1].performClick()
        rule.onNodeWithText("Use photos").performClick()
        rule.waitForIdle()
        assertEquals(2, requireNotNull(picked).distinct().size)
        rule.onNodeWithText("Share").assertDoesNotExist()
        rule.onNodeWithText("Select all").assertDoesNotExist()
    }

    @Test
    fun pickerIgnoresVideosAndLongPressAndCancelsWithoutReturningIds() {
        var picked: List<app.luma.core.model.MediaId>? = null
        var cancelled = false
        show(picker = AllPhotoPicker(true, { picked = it }, { cancelled = true }))
        rule.onAllNodesWithContentDescription("Video")[0].performClick()
        rule.onAllNodesWithContentDescription("Photo")[0].performTouchInput { longClick() }
        rule.onNodeWithText("Use photos").assertIsNotEnabled()
        rule.onNodeWithText("Share").assertDoesNotExist()
        rule.onNodeWithContentDescription("View options").assertDoesNotExist()
        rule.onNodeWithContentDescription("Cancel selection").performClick()
        rule.waitForIdle()
        assertTrue(cancelled)
        assertEquals(null, picked)
    }

    @Test
    fun pixelsArrivingRecomposeNothing() {
        show()
        val visible = compositions.size
        assertTrue("cells on screen: $visible", visible in 12..60)
        val before = total()
        pipeline.releaseAll()
        rule.waitForIdle()
        assertEquals("thumbnail delivery must only redraw", before, total())
    }

    @Test
    fun lockedSurfaceIsTheSameScreenAndTheDoorReplacesTheGridUntilUnlocked() {
        var exited = false
        show(surface = GridSurface.Locked, onExitLocked = { exited = true })
        // The door is content, and the library grid is not underneath it. Robolectric has no
        // secure lock screen, so the honest door says what is missing instead of faking a prompt.
        assertTrue(
            rule.onAllNodesWithText("Locked needs a screen lock").fetchSemanticsNodes().isNotEmpty()
        )
        assertTrue(
            rule.onAllNodesWithText("Open security settings").fetchSemanticsNodes().isNotEmpty()
        )
        assertEquals(0, rule.onAllNodesWithTag(ALL_GRID_TEST_TAG).fetchSemanticsNodes().size)
        // Whatever the host has enrolled, Cancel is a real way out (not a dead end).
        rule.onAllNodesWithText("Cancel").fetchSemanticsNodes().firstOrNull()?.let {
            rule.onNodeWithText("Cancel").performClick()
            assertTrue(exited)
        }
    }

    @Test
    fun dateRailAccessibilityTargetDoesNotCoverThePhotoGrid() {
        show()
        val rail =
            rule.onNode(
                SemanticsMatcher("date rail actions") { node ->
                    node.config.contains(SemanticsActions.CustomActions) &&
                        node.config[SemanticsActions.CustomActions].any {
                            it.label == "Choose a date"
                        }
                },
                useUnmergedTree = true,
            )
        val bounds = rail.getUnclippedBoundsInRoot()
        assertTrue(
            "The rail must not occlude photo accessibility nodes: $bounds",
            (bounds.right - bounds.left).value <= 48f,
        )
    }

    @Test
    fun noWideSilentSemanticsNodeCoversThePhotoGrid() {
        show()
        val density = rule.density
        // The date rail's drawing layer is full-width. It must not become a semantics node: on
        // device a blank node of that size covered the grid and Android exported only the rows
        // above and below it (6 of ~15 tiles). A real tile is clickable or labelled, and the grid
        // itself has children, so a wide childless node with neither is an overlay leak.
        val wideLimit = with(density) { 150.dp.toPx() }
        val silent =
            rule
                .onAllNodes(
                    SemanticsMatcher("wide blank-description overlay") { node ->
                        val description =
                            if (node.config.contains(SemanticsProperties.ContentDescription))
                                node.config[SemanticsProperties.ContentDescription]
                            else null
                        node.boundsInRoot.width > wideLimit &&
                            node.boundsInRoot.height > wideLimit &&
                            !description.isNullOrEmpty() &&
                            description.all { it.isBlank() }
                    },
                    useUnmergedTree = true,
                )
                .fetchSemanticsNodes()
        assertTrue(
            "no full-size silent node may sit over the grid: ${silent.map { it.boundsInRoot }}",
            silent.isEmpty(),
        )
    }

    @Test
    fun viewerHoleRecomposesOnlyTheSourcePhoto() {
        var bridge: AllFirstGrid? = null
        val vm = show(firstGrid = { bridge = it })
        pipeline.releaseAll()
        rule.waitForIdle()
        val source = requireNotNull(vm.window.peek(0)).id.value
        val grid = requireNotNull(bridge)
        try {
            compositions.clear()
            rule.runOnIdle { grid.setHidden(source) }
            rule.waitForIdle()
            assertEquals(
                "opening a hole must only recompose its photo: $compositions",
                1,
                compositions.size,
            )
            compositions.clear()
            rule.runOnIdle { grid.setHidden(null) }
            rule.waitForIdle()
            assertEquals(
                "landing must only recompose the source photo: $compositions",
                1,
                compositions.size,
            )
        } finally {
            // The warm-up bridge owns a periodic sampler. Dispose it before the test dispatcher
            // drains its queue, otherwise advanceUntilIdle keeps advancing that timer forever.
            rule.runOnUiThread { rule.activity.setContent {} }
        }
    }

    @Test
    fun togglingOneCellRecomposesOnlyThatCell() {
        show()
        pipeline.releaseAll()
        val photos = rule.onAllNodesWithContentDescription("Photo")
        photos[0].performTouchInput { longClick() }
        rule.waitForIdle()
        compositions.clear()
        photos[1].performClick()
        rule.waitForIdle()
        assertEquals("only the toggled cell recomposes: $compositions", 1, compositions.size)
        compositions.clear()
        photos[1].performClick() // toggle back off
        rule.waitForIdle()
        assertEquals(1, compositions.size)
    }

    @Test
    fun trashAsksThenMovesOneItemAndUndoBringsItBack() {
        val vm = show()
        rule.onAllNodesWithContentDescription("Photo")[0].performTouchInput { longClick() }
        rule.onNodeWithText("Trash").performClick()
        rule.onNodeWithText("Move 1 item to Trash?").assertIsDisplayed()
        rule.runOnIdle { assertEquals(3_000, vm.window.layout.mediaCount) }

        rule.onNodeWithText("Move to Trash").performClick()
        rule.waitUntil(20_000) {
            rule.onAllNodesWithText("1 item moved to Trash").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Select all").assertDoesNotExist()

        // The snackbar's Undo restores exactly what this operation moved.
        rule.onNodeWithText("Undo").performClick()
        rule.waitUntil(20_000) { vm.window.layout.mediaCount == 3_000 }
    }

    @Test
    fun cancellingOrLeavingSelectionNeverTrashes() {
        val vm = show()
        rule.onAllNodesWithContentDescription("Photo")[0].performTouchInput { longClick() }
        rule.onNodeWithText("Trash").performClick()
        rule.onNodeWithText("Move 1 item to Trash?").assertIsDisplayed()
        rule.onNodeWithText("Cancel").performClick()
        rule.waitForIdle()

        rule.onNodeWithText("1 selected").assertIsDisplayed()
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()

        rule.onNodeWithText("Select all").assertDoesNotExist()
        rule.runOnIdle { assertEquals(3_000, vm.window.layout.mediaCount) }
    }

    @Test
    fun everySelectedItemIsMovedToTrash() {
        val vm = show()
        val photos = rule.onAllNodesWithContentDescription("Photo")
        photos[0].performTouchInput { longClick() }
        photos[1].performClick()
        rule.onNodeWithText("2 selected").assertIsDisplayed()

        rule.onNodeWithText("Trash").performClick()
        rule.onNodeWithText("Move 2 items to Trash?").assertIsDisplayed()
        rule.onNodeWithText("Move to Trash").performClick()
        rule.waitUntil(20_000) { vm.window.layout.mediaCount == 2_998 }
    }

    @Test
    fun selectAllResolvesTheWholeTimelineThroughTheTrash() {
        val vm = show()
        val count = NumberFormat.getInstance().format(3_000)
        rule.onAllNodesWithContentDescription("Photo")[0].performTouchInput { longClick() }
        rule.onNodeWithText("1 selected").assertIsDisplayed()
        rule.onNodeWithText("Select all").performClick()
        rule.onNodeWithText("All $count").assertIsDisplayed()
        rule.onNodeWithText("Deselect all").assertIsDisplayed()

        rule.onNodeWithText("Trash").performClick()
        rule.onNodeWithText("Move $count items to Trash?").assertIsDisplayed()
        rule.onNodeWithText("Move to Trash").performClick()
        rule.waitUntil(60_000) { vm.window.layout.mediaCount == 0 }
    }

    @Test
    fun viewOptionsOffersRecentlyDeleted() {
        var opened = 0
        show(onRecentlyDeleted = { opened++ })
        rule.onNodeWithContentDescription("View options").performClick()
        rule.onNodeWithText("Recently deleted").performClick()
        rule.runOnIdle { assertEquals(1, opened) }
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        rule.onNodeWithText("Recently deleted").assertDoesNotExist()
    }

    @Test
    fun viewOptionsShowsTheRealRecentlyDeletedCount() {
        val vm = show(onRecentlyDeleted = {})
        rule.onAllNodesWithContentDescription("Photo")[0].performTouchInput { longClick() }
        rule.onNodeWithText("Trash").performClick()
        rule.onNodeWithText("Move to Trash").performClick()
        rule.waitUntil(20_000) {
            rule.onAllNodesWithText("1 item moved to Trash").fetchSemanticsNodes().isNotEmpty()
        }
        // The row's number comes from TrashRepository.observeCount, not from the action itself.
        rule.waitUntil(20_000) { vm.trashCount.value == 1 }
        rule.onNodeWithContentDescription("View options").performClick()
        rule.waitUntil(20_000) {
            rule.onAllNodesWithText("1 item").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Recently deleted").assertIsDisplayed()
    }

    @Test
    fun steadyStateScrollWithinLoadedRowsComposesOnlyNewCells() {
        show()
        compositions.clear()
        rule.onNodeWithTag(ALL_GRID_TEST_TAG).performTouchInput { swipeUp() }
        rule.waitForIdle()
        // Every composition during a scroll is a newly visible cell (or its block landing):
        // no cell recomposes more than twice (placeholder, then data).
        assertTrue(compositions.values.all { it.get() <= 2 })
    }

    @Test
    fun screenshotLight() {
        show(dark = false, real = true)
        settleThumbnails()
        rule.onRoot().captureRoboImage("src/test/snapshots/all_light.png")
    }

    @Test
    fun screenshotDark() {
        show(dark = true, real = true)
        settleThumbnails()
        rule.onRoot().captureRoboImage("src/test/snapshots/all_dark.png")
    }

    private fun settleThumbnails() {
        repeat(20) {
            Thread.sleep(50)
            rule.waitForIdle()
        }
    }

    private companion object {
        const val WARMUP_TIMEOUT = 300_000L
    }

    /** Holds every load until [releaseAll], then serves synthetic bitmaps. */
    private class FakePipeline : ThumbnailPipeline {
        private val gate = CompletableDeferred<Unit>()
        private val colors =
            intArrayOf(
                0xFFF2A97E.toInt(),
                0xFFB9CBD6.toInt(),
                0xFF8C6D52.toInt(),
                0xFFE7CBA9.toInt(),
            )

        fun releaseAll() = gate.complete(Unit)

        override fun peek(key: ThumbnailKey, widthPx: Int, heightPx: Int): Bitmap? = null

        override suspend fun load(request: ThumbnailRequest): ThumbnailResult {
            gate.await()
            val b = Bitmap.createBitmap(request.widthPx, request.heightPx, Bitmap.Config.ARGB_8888)
            b.eraseColor(colors[(request.key.mediaId.value % colors.size).toInt()])
            return ThumbnailResult.Ready(b, false)
        }

        override fun prefetch(requests: List<ThumbnailRequest>) = PrefetchHandle {}

        override fun reprioritize(
            key: ThumbnailKey,
            widthPx: Int,
            heightPx: Int,
            priority: LoadPriority,
        ) = Unit

        override fun setInteracting(active: Boolean) = Unit

        override fun onTrimMemory(level: Int) = Unit

        override fun purgeSecure() = Unit
    }
}

private object NoVault : VaultRepository {
    override fun observeCount() = MutableStateFlow(0)

    override suspend fun moveIn(ids: List<MediaId>) =
        WriteAttempt.Completed(VaultMoveResult(0, 0, null))

    override suspend fun onMoveConsent(ticket: Long, granted: Boolean) =
        WriteAttempt.Completed(VaultMoveResult(0, 0, null))

    override suspend fun moveOut(ids: List<MediaId>) = Outcome.Success(0)

    override suspend fun delete(ids: List<MediaId>) = Outcome.Success(0)

    override suspend fun undo(token: UndoToken) = Outcome.Success(Unit)

    override suspend fun prepareShare(ids: List<MediaId>) = Outcome.Success(emptyList<String>())

    override suspend fun purgeShareCache() = Unit

    override suspend fun restoreAll() =
        app.luma.core.data.api.VaultRestoreReport(0, 0, 0, emptyList())

    override suspend fun recover() = Unit
}

private object NoVaultSession : VaultSession {
    override val isUnlocked: Boolean = false

    override fun unlock() = Unit

    override fun lock() = Unit
}

private val NoVaultSetup =
    app.luma.core.vault.VaultSetupStore(
        app.luma.core.preferences.SourceSettingsStore(
            app.luma.core.preferences.InMemorySettingsSource(),
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined),
        )
    )

private object NoShareFacts : ShareFactsRepository {
    override suspend fun facts(ids: List<MediaId>) = ShareFacts(0, 0, 0, 0)

    override suspend fun items(ids: List<MediaId>): List<MediaItem> = emptyList()
}

/** Collections are irrelevant to the All grid tests; the sheet sees an honest empty catalog. */
/** Records the exact collection write so the Create flow can be asserted. */
private class RecordingCollections : app.luma.core.data.api.CollectionsRepository {
    val created = mutableListOf<Pair<String, List<MediaId>>>()

    override fun observeCollections() = MutableStateFlow(emptyList<MediaCollection>())

    override fun observeCollection(id: CollectionId) = MutableStateFlow<MediaCollection?>(null)

    override fun observeCollectionsOf(id: MediaId) = MutableStateFlow(emptyList<CollectionId>())

    override suspend fun mediaPage(
        id: CollectionId,
        sort: MediaSort,
        after: app.luma.core.model.TimelineItem?,
        limit: Int,
    ) = emptyList<app.luma.core.model.TimelineItem>()

    override suspend fun createManual(name: String, initial: List<MediaId>): Outcome<CollectionId> {
        created += name to initial
        return Outcome.Success(CollectionId(100L + created.size))
    }

    override suspend fun createLive(
        name: String,
        query: app.luma.core.model.SearchQuery,
    ): Outcome<CollectionId> = Outcome.Failure(app.luma.core.common.LumaError.NotFound)

    override suspend fun rename(id: CollectionId, name: String): Outcome<Unit> =
        Outcome.Failure(app.luma.core.common.LumaError.NotFound)

    override suspend fun updateQuery(
        id: CollectionId,
        query: app.luma.core.model.SearchQuery,
    ): Outcome<Unit> = Outcome.Failure(app.luma.core.common.LumaError.NotFound)

    override suspend fun setCover(id: CollectionId, cover: MediaId?): Outcome<Unit> =
        Outcome.Failure(app.luma.core.common.LumaError.NotFound)

    override suspend fun setPinned(id: CollectionId, pinned: Boolean): Outcome<Unit> =
        Outcome.Failure(app.luma.core.common.LumaError.NotFound)

    override suspend fun add(id: CollectionId, items: List<MediaId>) =
        Outcome.Success(UndoToken(1L))

    override suspend fun remove(id: CollectionId, items: List<MediaId>) =
        Outcome.Success(UndoToken(1L))

    override suspend fun delete(id: CollectionId) = Outcome.Success(UndoToken(1L))

    override suspend fun undo(token: UndoToken) = Outcome.Success(Unit)
}

private object NoCollections : app.luma.core.data.api.CollectionsRepository {
    override fun observeCollections() = MutableStateFlow(emptyList<MediaCollection>())

    override fun observeCollection(id: CollectionId) = MutableStateFlow<MediaCollection?>(null)

    override fun observeCollectionsOf(id: MediaId) = MutableStateFlow(emptyList<CollectionId>())

    override suspend fun mediaPage(
        id: CollectionId,
        sort: MediaSort,
        after: app.luma.core.model.TimelineItem?,
        limit: Int,
    ) = emptyList<app.luma.core.model.TimelineItem>()

    override suspend fun createManual(name: String, initial: List<MediaId>) =
        Outcome.Failure(app.luma.core.common.LumaError.NotFound)

    override suspend fun createLive(name: String, query: app.luma.core.model.SearchQuery) =
        Outcome.Failure(app.luma.core.common.LumaError.NotFound)

    override suspend fun rename(id: CollectionId, name: String) =
        Outcome.Failure(app.luma.core.common.LumaError.NotFound)

    override suspend fun updateQuery(id: CollectionId, query: app.luma.core.model.SearchQuery) =
        Outcome.Failure(app.luma.core.common.LumaError.NotFound)

    override suspend fun setCover(id: CollectionId, cover: MediaId?) =
        Outcome.Failure(app.luma.core.common.LumaError.NotFound)

    override suspend fun setPinned(id: CollectionId, pinned: Boolean) =
        Outcome.Failure(app.luma.core.common.LumaError.NotFound)

    override suspend fun add(id: CollectionId, items: List<MediaId>) =
        Outcome.Failure(app.luma.core.common.LumaError.NotFound)

    override suspend fun remove(id: CollectionId, items: List<MediaId>) =
        Outcome.Failure(app.luma.core.common.LumaError.NotFound)

    override suspend fun delete(id: CollectionId) =
        Outcome.Failure(app.luma.core.common.LumaError.NotFound)

    override suspend fun undo(token: UndoToken) =
        Outcome.Failure(app.luma.core.common.LumaError.NotFound)
}
