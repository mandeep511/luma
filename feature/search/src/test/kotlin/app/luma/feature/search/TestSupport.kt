package app.luma.feature.search

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import app.luma.core.common.Outcome
import app.luma.core.data.api.SearchRepository
import app.luma.core.imageloading.LoadPriority
import app.luma.core.imageloading.PrefetchHandle
import app.luma.core.imageloading.ThumbnailKey
import app.luma.core.imageloading.ThumbnailPipeline
import app.luma.core.imageloading.ThumbnailRequest
import app.luma.core.imageloading.ThumbnailResult
import app.luma.core.model.MatchStrength
import app.luma.core.model.MediaId
import app.luma.core.model.MediaKind
import app.luma.core.model.SearchCoverage
import app.luma.core.model.SearchEvidence
import app.luma.core.model.SearchHit
import app.luma.core.model.SearchPhase
import app.luma.core.model.SearchQuery
import app.luma.core.model.SearchResult
import app.luma.core.model.SearchSuggestion
import app.luma.designsystem.theme.LumaTheme
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureScreenRoboImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope

/**
 * Long-lived collectors are cleaned up with the test, but queued work is drained by
 * advanceUntilIdle.
 */
fun TestScope.controllerScope(): CoroutineScope =
    CoroutineScope(
        StandardTestDispatcher(testScheduler) + SupervisorJob(backgroundScope.coroutineContext[Job])
    )

/** Pixel 9 class phone: 412 x 915dp at 2.625 (420dpi). */
const val PHONE = "w412dp-h915dp-port-420dpi"

const val SNAPSHOT_DIR = "src/test/snapshots"

/** Light and dark suffixes, in that order. */
val Themes = listOf(false to "light", true to "dark")

/**
 * One composition per test, many captures (same pattern as :feature:onboarding). Each [screen]
 * swaps the content (keyed, so state starts fresh) and advances the paused clock.
 */
class Snapshotter(private val rule: ComposeContentTestRule) {
    private class Shot(val id: Int, val dark: Boolean, val content: @Composable () -> Unit)

    private val current = mutableStateOf<Shot?>(null)
    private var started = false
    private var counter = 0

    fun screen(
        name: String,
        dark: Boolean,
        settleMillis: Long = 2_000,
        content: @Composable () -> Unit,
    ) {
        if (!started) {
            started = true
            rule.mainClock.autoAdvance = false
            rule.setContent {
                val shot = current.value ?: return@setContent
                key(shot.id) {
                    LumaTheme(darkTheme = shot.dark, reducedMotion = false) {
                        Box(Modifier.fillMaxSize().background(LumaTheme.colors.canvas)) {
                            shot.content()
                        }
                    }
                }
            }
        }
        rule.runOnUiThread {
            current.value = Shot(counter++, dark, content)
            Snapshot.sendApplyNotifications()
        }
        rule.mainClock.advanceTimeBy(settleMillis)
        captureScreenRoboImage("$SNAPSHOT_DIR/$name.png", RoborazziOptions())
    }
}

/** Pipeline that "decodes" a flat warm tone per id, synchronously, so tiles draw in shots. */
class FakePipeline : ThumbnailPipeline {
    private val cache = HashMap<Long, Bitmap>()
    private val tones =
        intArrayOf(
            0xFFE7C9A5.toInt(),
            0xFFC98F62.toInt(),
            0xFF8FA8B5.toInt(),
            0xFFB9B48C.toInt(),
            0xFFD9A07A.toInt(),
            0xFF6F8C9A.toInt(),
            0xFFEED9B7.toInt(),
        )

    private fun bitmap(id: Long): Bitmap =
        cache.getOrPut(id) {
            Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply {
                eraseColor(tones[(id % tones.size).toInt()])
            }
        }

    override fun peek(key: ThumbnailKey, widthPx: Int, heightPx: Int): Bitmap? =
        bitmap(key.mediaId.value)

    override suspend fun load(request: ThumbnailRequest): ThumbnailResult =
        ThumbnailResult.Ready(bitmap(request.key.mediaId.value), fromMemory = true)

    override fun prefetch(requests: List<ThumbnailRequest>): PrefetchHandle = PrefetchHandle {}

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

fun hit(id: Long, score: Float = 1f): SearchHit =
    SearchHit(
        mediaId = MediaId(id),
        uri = "content://test/$id",
        kind = MediaKind.Image,
        revision = 1L,
        orientationDegrees = 0,
        durationMillis = 0L,
        score = score,
        evidence = listOf(SearchEvidence.Visual(MatchStrength.Good)),
    )

/**
 * A repository whose answers are scripted per query text: [answers] maps text to the Final hits
 * (Coarse and Refined emit the same list). Unknown text returns nothing.
 */
class ScriptedRepository(
    private val answers: Map<String?, List<SearchHit>>,
    coverage: SearchCoverage = SearchCoverage(100, 100, 100, 100),
    private val suggestionsFor: (String) -> List<SearchSuggestion> = { emptyList() },
) : SearchRepository {
    val coverageFlow = MutableStateFlow(coverage)
    val asked = mutableListOf<SearchQuery>()

    override fun search(query: SearchQuery): Flow<SearchResult> = flow {
        asked += query
        val hits = answers[query.text].orEmpty()
        val cov = coverageFlow.value
        val partial = cov.visualIndexed < cov.total
        for (phase in SearchPhase.entries) emit(
            SearchResult(query, phase, hits, cov, partial, null)
        )
    }

    override fun suggestions(prefix: String): Flow<List<SearchSuggestion>> =
        flowOf(suggestionsFor(prefix))

    override fun observeCoverage(): Flow<SearchCoverage> = coverageFlow

    override fun observeRecent(): Flow<List<SearchQuery>> = flowOf(emptyList())

    override suspend fun recordRecent(query: SearchQuery): Outcome<Unit> = Outcome.Success(Unit)

    override suspend fun clearRecent(): Outcome<Unit> = Outcome.Success(Unit)

    override fun prewarm() = Unit
}
