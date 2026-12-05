package app.luma.feature.viewer

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import app.luma.core.model.MediaId
import app.luma.core.model.MediaItem
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.viewer.details.FakeViewerDetailsSource
import app.luma.feature.viewer.fake.SampleMedia
import app.luma.feature.viewer.image.RegionSource
import app.luma.feature.viewer.image.ViewerImageLoader
import app.luma.feature.viewer.pager.ViewerWindow
import app.luma.feature.viewer.testing.PHONE
import kotlinx.collections.immutable.toImmutableList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = PHONE)
class ViewerOpeningWorkTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun catalogNeighboursArrivingDuringOpeningDoNotMountUntilTheFlightLands() {
        val first = SampleMedia.photo(1)
        val next = SampleMedia.photo(2)
        val window = mutableStateOf(ViewerWindow.single(first))
        val mounted = mutableSetOf<MediaId>()
        val loader =
            object : ViewerImageLoader {
                override fun peekThumbnail(item: MediaItem): Bitmap? {
                    mounted += item.id
                    return null
                }

                override suspend fun preview(item: MediaItem, maxSidePx: Int): Bitmap? = null

                override suspend fun openRegions(item: MediaItem): RegionSource? = null
            }

        rule.mainClock.autoAdvance = false
        rule.setContent {
            LumaTheme {
                ViewerContent(
                    window = window.value,
                    initialId = first.id,
                    favourite = false,
                    images = loader,
                    detailsSource = FakeViewerDetailsSource(),
                    onPageSettled = {},
                    onToggleFavourite = {},
                    onNavigate = {},
                    onBack = {},
                )
            }
        }
        // First layout establishes the viewport; the next frame starts the flight.
        rule.mainClock.advanceTimeBy(64)
        rule.runOnIdle {
            window.value = ViewerWindow(listOf(first, next).toImmutableList())
        }
        rule.mainClock.advanceTimeBy(64)
        rule.runOnIdle {
            assertEquals(
                "only the photo being opened should mount during the flight",
                setOf(first.id),
                mounted,
            )
        }

        rule.mainClock.advanceTimeBy(1_200)
        rule.runOnIdle {
            assertTrue("neighbours should be ready for paging after the flight", next.id in mounted)
        }
    }

    @Test
    fun prependingDuringOpeningKeepsOnlyTheTappedPhotoMountedUntilTheFlightLands() {
        val first = SampleMedia.photo(1)
        val newer = SampleMedia.photo(100)
        val next = SampleMedia.photo(2)
        val window = mutableStateOf(ViewerWindow.single(first))
        val mounted = mutableSetOf<MediaId>()
        val reported = mutableListOf<MediaId>()
        val loader = object : ViewerImageLoader {
            override fun peekThumbnail(item: MediaItem): Bitmap? {
                mounted += item.id
                return null
            }
            override suspend fun preview(item: MediaItem, maxSidePx: Int): Bitmap? = null
            override suspend fun openRegions(item: MediaItem): RegionSource? = null
        }
        rule.mainClock.autoAdvance = false
        try {
            rule.setContent {
                LumaTheme {
                    ViewerContent(
                        window = window.value,
                        initialId = first.id,
                        favourite = false,
                        images = loader,
                        detailsSource = FakeViewerDetailsSource(),
                        onPageSettled = { reported += it },
                        onToggleFavourite = {},
                        onNavigate = {},
                        onBack = {},
                    )
                }
            }
            rule.mainClock.advanceTimeBy(64)
            rule.runOnIdle {
                window.value = ViewerWindow(listOf(newer, first, next).toImmutableList())
            }
            rule.mainClock.advanceTimeBy(64)
            rule.runOnIdle {
                assertEquals("an orphaned settled index must not mount or signal readiness", setOf(first.id), mounted)
                assertTrue(reported.all { it == first.id })
            }
            rule.mainClock.advanceTimeBy(1_200)
            rule.runOnIdle {
                assertTrue("ordinary neighbor preparation resumes after opening", newer.id in mounted)
                assertTrue(reported.all { it == first.id })
            }
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }
}
