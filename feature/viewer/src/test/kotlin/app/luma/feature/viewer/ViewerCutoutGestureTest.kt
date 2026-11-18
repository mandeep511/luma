package app.luma.feature.viewer

import androidx.activity.ComponentActivity
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import app.luma.core.data.ml.CutoutAvailability
import app.luma.core.data.ml.SubjectCutoutResult
import app.luma.core.data.ml.SubjectCutoutSource
import app.luma.core.data.ml.UnavailableMlGateway
import app.luma.core.model.MediaId
import app.luma.core.model.NormBox
import app.luma.core.model.NormPoint
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.viewer.cutout.CutoutController
import app.luma.feature.viewer.details.FakeViewerDetailsSource
import app.luma.feature.viewer.fake.SampleMedia
import app.luma.feature.viewer.pager.ViewerWindow
import app.luma.feature.viewer.testing.FakeViewerImageLoader
import app.luma.feature.viewer.testing.PHONE
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CompletableDeferred
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = PHONE)
class ViewerCutoutGestureTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun recognisedLongPressSurvivesReleaseBeforeColdInferenceReturns() {
        val result = CompletableDeferred<SubjectCutoutResult>()
        val gateway =
            object : UnavailableMlGateway() {
                override suspend fun cutoutAvailability() = CutoutAvailability.Ready

                override suspend fun segmentSubject(
                    mediaId: MediaId,
                    point: NormPoint?,
                    supersedeKey: String?,
                ) = result.await()
            }
        val item = SampleMedia.photo(1)
        rule.setContent {
            val scope = rememberCoroutineScope()
            val controller = remember { CutoutController(gateway, scope) }
            LumaTheme {
                ViewerContent(
                    window = ViewerWindow(listOf(item).toImmutableList(), false, false),
                    initialId = item.id,
                    favourite = false,
                    images = FakeViewerImageLoader(),
                    detailsSource = FakeViewerDetailsSource(),
                    onPageSettled = {},
                    onToggleFavourite = {},
                    onNavigate = {},
                    onBack = {},
                    animateOpen = false,
                    cutout = controller,
                )
            }
        }
        rule.mainClock.autoAdvance = false
        rule.onAllNodesWithContentDescription("Photo", substring = true)[0].performTouchInput {
            down(center)
        }
        rule.mainClock.advanceTimeBy(560)
        rule.onAllNodesWithContentDescription("Photo", substring = true)[0].performTouchInput {
            up()
        }
        rule.mainClock.advanceTimeBy(500)
        result.complete(
            SubjectCutoutResult.Ok(
                item.id,
                item.revision,
                40,
                40,
                ByteArray(1600) { 255.toByte() },
                NormBox(0.1f, 0.1f, 0.9f, 0.9f),
                floatArrayOf(0.1f, 0.1f, 0.9f, 0.1f, 0.9f, 0.9f),
                0.64f,
                0.8f,
                false,
                SubjectCutoutSource.Point,
            )
        )
        rule.mainClock.advanceTimeBy(700)
        rule.onNodeWithText("Copy sticker").assertIsDisplayed()
    }
}
