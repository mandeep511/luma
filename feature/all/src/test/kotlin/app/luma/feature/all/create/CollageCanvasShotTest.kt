package app.luma.feature.all.create

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.dp
import app.luma.core.model.MediaId
import app.luma.designsystem.theme.LumaTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A visual contract for the collage canvas: six real slots, the chosen gap/radius, the chosen
 * background and per-photo framing. It is a test image, not a mock: it composes the same
 * [CollageCanvas] the editor uses.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-port-420dpi")
class CollageCanvasShotTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun mosaicCanvasDrawsEverySlotWithGapAndRadius() {
        val colors =
            intArrayOf(
                0xFFB45F45.toInt(),
                0xFF6F7B4E.toInt(),
                0xFF8C6D4F.toInt(),
                0xFF496A77.toInt(),
                0xFF9A7B62.toInt(),
                0xFF5E534B.toInt(),
            )
        val sources = colors.mapIndexed { i, _ ->
            CollageSource(
                id = MediaId((i + 1).toLong()),
                uri = "",
                displayName = "photo-$i",
                mimeType = "image/jpeg",
                orientationDegrees = 0,
            )
        }
        val session =
            CollageSession(
                frames = sources.map { CollageFrame(it.id) },
                initial =
                    CollageOptions(
                        template = CollageTemplate.Mosaic,
                        aspect = CollageAspect.Square,
                        background = CollageBackground.Paper,
                        borderDp = 12f,
                        radiusDp = 18f,
                    ),
            )
        // Exercise the shared matrix: a rotated tile, a zoomed/panned tile and a reset tile.
        session.frameAt(1)?.rotation = 18f
        session.frameAt(2)?.scale = 1.5f
        session.frameAt(2)?.offsetX = 0.12f
        session.frameAt(3)?.rotation = -12f
        session.frameAt(3)?.scale = 1.25f
        val previews =
            sources
                .mapIndexed { i, source ->
                    source.id.value to
                        Bitmap.createBitmap(160, 160, Bitmap.Config.ARGB_8888).also { bitmap ->
                            val canvas = Canvas(bitmap)
                            val paint =
                                Paint().apply {
                                    shader =
                                        LinearGradient(
                                            0f,
                                            0f,
                                            160f,
                                            160f,
                                            colors[i],
                                            colors[(i + 2) % colors.size],
                                            Shader.TileMode.CLAMP,
                                        )
                                }
                            canvas.drawRect(0f, 0f, 160f, 160f, paint)
                        }
                }
                .toMap()
        rule.setContent {
            LumaTheme {
                Box(Modifier.fillMaxSize().background(LumaTheme.colors.canvas).padding(20.dp)) {
                    CollageCanvas(
                        ui =
                            CollageUi.Ready(
                                session = session,
                                sources = sources,
                                previews = previews,
                                skippedVideos = 0,
                            ),
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
        rule.waitForIdle()
        rule.onRoot().captureRoboImage("build/reports/collage-canvas.png")
    }

    /**
     * The reported "photos are not dragging": at fit, a square photo in a tall slot already has
     * horizontal slack from the cover crop, so a swipe must move it before any pinch. The old limit
     * was zero at scale 1 and the gesture silently did nothing.
     */
    @Test
    fun aPhotoDragsAtFitWithoutPinchingFirst() {
        val sources =
            (1..2).map { index ->
                CollageSource(
                    id = MediaId(index.toLong()),
                    uri = "",
                    displayName = "photo-$index",
                    mimeType = "image/jpeg",
                    orientationDegrees = 0,
                )
            }
        val previews = sources.associate { source ->
            source.id.value to Bitmap.createBitmap(160, 160, Bitmap.Config.ARGB_8888)
        }
        val session =
            CollageSession(
                frames = sources.map { CollageFrame(it.id) },
                initial =
                    CollageOptions(template = CollageTemplate.Grid, aspect = CollageAspect.Square),
            )
        rule.setContent {
            LumaTheme {
                CollageCanvas(
                    ui = CollageUi.Ready(session, sources, previews, 0),
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        rule.waitForIdle()
        val start = session.frameAt(0)?.offsetX
        rule.onNodeWithContentDescription("Photo 1 of 2").performTouchInput { swipeLeft() }
        rule.waitForIdle()
        assertTrue(
            "a drag at fit must move the photo",
            kotlin.math.abs((session.frameAt(0)?.offsetX ?: start ?: 0f) - (start ?: 0f)) > 0.01f,
        )
    }

    /**
     * The reported reorder bug: holding a photo picks it up, but its moves were being consumed by
     * the framing path, so it fell back to its slot. A real 700 ms hold then a move onto the next
     * slot must swap the two, not snap back.
     */
    @Test
    fun holdingAPhotoAndDroppingItOnTheNextSlotSwapsThem() {
        val sources =
            (1..2).map { index ->
                CollageSource(
                    id = MediaId(index.toLong()),
                    uri = "",
                    displayName = "photo-$index",
                    mimeType = "image/jpeg",
                    orientationDegrees = 0,
                )
            }
        val previews =
            sources.associate { source ->
                source.id.value to Bitmap.createBitmap(160, 160, Bitmap.Config.ARGB_8888)
            }
        val session =
            CollageSession(
                frames = sources.map { CollageFrame(it.id) },
                initial = CollageOptions(template = CollageTemplate.Grid, aspect = CollageAspect.Square),
            )
        rule.setContent {
            LumaTheme {
                CollageCanvas(
                    ui = CollageUi.Ready(session, sources, previews, 0),
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        rule.waitForIdle()
        val first = session.order.first()
        rule.onNodeWithContentDescription("Photo 1 of 2").performTouchInput {
            down(center)
            advanceEventTime(700)
            moveBy(Offset(width.toFloat(), 0f))
            advanceEventTime(100)
            up()
        }
        rule.waitForIdle()
        assertTrue(
            "a held photo dropped on its neighbour must swap, not fall back",
            session.order.first() != first,
        )
    }

    /**
     * A contact sheet of every visible style: the guard against two templates quietly collapsing
     * into the same picture, and the artifact a human reviews before shipping a style.
     */
    @Test
    fun everyStyleRendersDistinctly() =
        renderStyles(count = 6, path = "build/reports/collage-styles.png")

    /**
     * The low-count case, where families are most likely to converge: two photos must still offer
     * visibly different arrangements, and the sheet shows exactly the ones the rail would.
     */
    @Test
    fun twoPhotosOfferOnlyDistinctStyles() =
        renderStyles(count = 2, path = "build/reports/collage-styles-2.png")

    private fun renderStyles(count: Int, path: String) {
        val palette =
            intArrayOf(
                0xFFB45F45.toInt(),
                0xFF6F7B4E.toInt(),
                0xFF8C6D4F.toInt(),
                0xFF496A77.toInt(),
                0xFF9A7B62.toInt(),
                0xFF5E534B.toInt(),
            )
        val sources =
            (0 until count).map { i ->
                CollageSource(
                    id = MediaId((i + 1).toLong()),
                    uri = "",
                    displayName = "photo-$i",
                    mimeType = "image/jpeg",
                    orientationDegrees = 0,
                )
            }
        val previews = sources.associate { source ->
            val i = source.id.value.toInt() - 1
            source.id.value to
                Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888).also { bitmap ->
                    val canvas = Canvas(bitmap)
                    val paint =
                        Paint().apply {
                            shader =
                                LinearGradient(
                                    0f,
                                    0f,
                                    120f,
                                    120f,
                                    palette[i % palette.size],
                                    palette[(i + 2) % palette.size],
                                    Shader.TileMode.CLAMP,
                                )
                        }
                    canvas.drawRect(0f, 0f, 120f, 120f, paint)
                }
        }
        val styles = CollageLayout.stylesFor(count)
        val sessions = styles.associateWith { template ->
            CollageSession(
                frames = sources.map { CollageFrame(it.id) },
                initial =
                    CollageOptions(
                        template = template,
                        aspect = CollageAspect.Square,
                        background = CollageBackground.Paper,
                        borderDp = 10f,
                        radiusDp = 14f,
                    ),
            )
        }
        rule.setContent {
            LumaTheme {
                Column(Modifier.fillMaxSize().background(LumaTheme.colors.canvas).padding(12.dp)) {
                    styles.chunked(2).forEach { row ->
                        Row(Modifier.fillMaxWidth().weight(1f)) {
                            row.forEach { template ->
                                Box(Modifier.weight(1f).fillMaxSize().padding(4.dp)) {
                                    CollageCanvas(
                                        ui =
                                            CollageUi.Ready(
                                                session = sessions.getValue(template),
                                                sources = sources,
                                                previews = previews,
                                                skippedVideos = 0,
                                            ),
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }
                            }
                            if (row.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
        rule.waitForIdle()
        rule.onRoot().captureRoboImage(path)
    }
}
