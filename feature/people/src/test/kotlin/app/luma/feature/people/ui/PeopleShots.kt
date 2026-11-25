package app.luma.feature.people.ui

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
import app.luma.core.imageloading.LoadPriority
import app.luma.core.imageloading.PrefetchHandle
import app.luma.core.imageloading.ThumbnailKey
import app.luma.core.imageloading.ThumbnailPipeline
import app.luma.core.imageloading.ThumbnailRequest
import app.luma.core.imageloading.ThumbnailResult
import app.luma.core.model.MediaId
import app.luma.core.model.MediaKind
import app.luma.core.model.PersonId
import app.luma.core.model.PersonPhoto
import app.luma.core.model.TimelineItem
import app.luma.designsystem.theme.LumaFonts
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.people.data.FaceCropKey
import app.luma.feature.people.data.FaceImageLoader
import app.luma.feature.people.data.FaceIndexProgress
import app.luma.feature.people.data.FaceRef
import app.luma.feature.people.data.SyntheticPeople
import app.luma.feature.people.model.PeopleStage
import app.luma.feature.people.model.PersonCard
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.util.concurrent.ConcurrentHashMap

/** Pixel 9 class phone and an unfolded foldable / small tablet landscape. */
const val PHONE = "w412dp-h915dp-port-420dpi"
const val TABLET = "w1280dp-h800dp-land-320dpi"
const val SNAPSHOTS = "src/test/snapshots"

/** Synchronous synthetic pixels (software bitmaps), so captures are deterministic. */
class FakeFaceImageLoader : FaceImageLoader {
    private val faces = ConcurrentHashMap<FaceCropKey, Bitmap>()

    override fun peekFace(key: FaceCropKey): Bitmap =
        faces.getOrPut(key) { SyntheticPeople.portrait(key.faceId, key.sizePx.coerceAtLeast(32)) }

    override suspend fun face(ref: FaceRef, key: FaceCropKey): Bitmap = peekFace(key)

    override suspend fun photo(uri: String, maxSidePx: Int): Bitmap =
        SyntheticPeople.scene(SyntheticPeople.seedOf(uri), maxSidePx.coerceAtMost(1200))
}

class FakeThumbnails : ThumbnailPipeline {
    private fun paint(key: ThumbnailKey, px: Int): Bitmap =
        SyntheticPeople.portrait(key.mediaId.value, px.coerceIn(16, 256))

    override fun peek(key: ThumbnailKey, widthPx: Int, heightPx: Int): Bitmap = paint(key, widthPx)

    override suspend fun load(request: ThumbnailRequest): ThumbnailResult =
        ThumbnailResult.Ready(paint(request.key, request.widthPx), fromMemory = true)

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

fun cover(id: Long) = FaceRef(id, id, SyntheticPeople.uri(id), 1L, 0, SyntheticPeople.LEFT_FACE)

fun card(
    id: Long,
    name: String?,
    count: Int,
    isMe: Boolean = false,
    hidden: Boolean = false,
    pending: Int = 0,
) = PersonCard(PersonId(id), name, count, isMe, hidden, pending, false, cover(id))

/** Mock 07: Asha, Rohan, Meera, Unnamed. */
val MockPeople =
    listOf(
        card(1, "Asha", 482, isMe = true),
        card(2, "Rohan", 216),
        card(3, "Meera", 189, pending = 2),
        card(4, null, 28),
    )

fun photos(n: Int, base: Long = 10_000, nearby: Int = 0): List<PersonPhoto> =
    (0 until n).map { i ->
        val id = base + n - i
        PersonPhoto(
            TimelineItem(MediaId(id), SyntheticPeople.uri(id), MediaKind.Image, 0L, 1L, 0, id, 0),
            nearby = i < nearby,
        )
    }

/** Deterministic two-stage status for a screenshot progress fixture (real-shaped counts only). */
@Composable
fun stagesOf(
    progress: androidx.compose.runtime.State<FaceIndexProgress>
): androidx.compose.runtime.State<PeopleStage> =
    androidx.compose.runtime.remember(progress) {
        androidx.compose.runtime.mutableStateOf(
            app.luma.feature.people.model.peopleStage(
                progress.value,
                app.luma.core.model.FaceLearning(8_957, 5_703),
            )
        )
    }

/**
 * One composition per test class, many captures (pattern from :feature:settings). The clock is
 * paused, so animations settle deterministically by [settleMillis].
 */
class PeopleSnapshotter(private val rule: ComposeContentTestRule) {
    private class Shot(val id: Int, val dark: Boolean, val content: @Composable () -> Unit)

    private val current = mutableStateOf<Shot?>(null)
    private var started = false
    private var counter = 0

    fun screen(
        name: String,
        dark: Boolean = false,
        settleMillis: Long = 1_200,
        content: @Composable () -> Unit,
    ) {
        if (!started) {
            started = true
            rule.mainClock.autoAdvance = false
            rule.setContent {
                val shot = current.value ?: return@setContent
                key(shot.id) {
                    LumaTheme(
                        darkTheme = shot.dark,
                        reducedMotion = false,
                        fonts = LumaFonts.Bundled,
                    ) {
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
        captureScreenRoboImage("$SNAPSHOTS/$name.png")
    }
}

val Themes = listOf(false to "light", true to "dark")
