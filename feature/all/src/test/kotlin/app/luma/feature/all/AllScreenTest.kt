package app.luma.feature.all

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.room3.Room
import app.luma.core.data.CatalogMediaRepository
import app.luma.core.data.CatalogTimelineRepository
import app.luma.core.data.sync.CatalogLibrarySync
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
import app.luma.designsystem.theme.LumaTheme
import com.github.takahirom.roborazzi.captureRoboImage
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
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
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var db: LumaDatabase
    private lateinit var sync: CatalogLibrarySync
    private val pipeline = FakePipeline()
    private val compositions = ConcurrentHashMap<Int, AtomicInteger>()

    @Before
    fun setUp() {
        // viewModelScope runs on Dispatchers.Main: bind it to this test's main looper explicitly
        // (the process-wide Main dispatcher can outlive Robolectric's per-test looper state).
        Dispatchers.setMain(Handler(Looper.getMainLooper()).asCoroutineDispatcher("test-main"))
        val context = RuntimeEnvironment.getApplication()
        db =
            LumaDatabase.configure(Room.inMemoryDatabaseBuilder<LumaDatabase>(context))
                .setQueryCoroutineContext(Dispatchers.IO)
                .build()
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
                io = Dispatchers.IO,
                scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
            )
        runBlocking { sync.seedSynthetic(3_000) }
        GridProbe.onCellComposed = {
            compositions.getOrPut(it) { AtomicInteger() }.incrementAndGet()
        }
    }

    @After
    fun tearDown() {
        GridProbe.onCellComposed = null
        store.clear()
        db.close()
        Dispatchers.resetMain()
    }

    /** Owned by a store so tearDown can clear it before the database closes. */
    private val store = ViewModelStore()

    private fun viewModel(thumbnails: ThumbnailPipeline = pipeline): AllViewModel =
        ViewModelProvider.create(
                store,
                viewModelFactory {
                    initializer {
                        AllViewModel(
                            CatalogTimelineRepository(db, Dispatchers.Default),
                            CatalogMediaRepository(db.mediaDao()),
                            sync,
                            thumbnails,
                        )
                    }
                },
            )[AllViewModel::class]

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
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
            writer = Dispatchers.IO,
        )

    private fun show(dark: Boolean = false, real: Boolean = false): AllViewModel {
        val vm = viewModel(if (real) realPipeline() else pipeline)
        rule.runOnUiThread { vm.onScreenStart(null, null) }
        rule.setContent {
            LumaTheme(darkTheme = dark) { AllScreen(onOpenMedia = {}, viewModel = vm) }
        }
        // Generous: the first test of a JVM pays Robolectric native-graphics and font warmup.
        rule.waitUntil(WARMUP_TIMEOUT) { vm.ready && vm.window.layout.mediaCount == 3_000 }
        rule.waitUntil(WARMUP_TIMEOUT) { vm.window.peek(0) != null }
        rule.waitForIdle()
        return vm
    }

    private fun total() = compositions.values.sumOf { it.get() }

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
    }
}
