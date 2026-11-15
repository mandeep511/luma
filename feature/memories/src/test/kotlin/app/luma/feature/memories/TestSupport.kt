package app.luma.feature.memories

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
import app.luma.designsystem.theme.LumaTheme
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureScreenRoboImage

/** Pixel 9 class phone: 412 x 915dp at 2.625 (420dpi). */
const val PHONE = "w412dp-h915dp-port-420dpi"

const val SNAPSHOT_DIR = "src/test/snapshots"

val Themes = listOf(false to "light", true to "dark")

/** One composition per test, many captures. */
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

/** Flat warm tone per id, synchronously, so covers draw in a screenshot. */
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
        )

    private fun bitmap(id: Long): Bitmap =
        cache.getOrPut(id) {
            Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).apply {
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
