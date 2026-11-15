package app.luma.feature.viewer.image

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import app.luma.core.model.MediaItem
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.viewer.fake.SampleMedia
import app.luma.feature.viewer.testing.PHONE
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = PHONE)
class ViewerPhotoPriorityTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun settledNeighbourStartsWithoutWaitingForPreviousPagesDecode() {
        val first = SampleMedia.photo(1, width = 2000, height = 3000)
        val next = SampleMedia.photo(2, width = 2000, height = 3000)
        val promoted = mutableStateOf(false)
        val requested = mutableListOf<Long>()
        val loader =
            object : ViewerImageLoader {
                override fun peekThumbnail(item: MediaItem): Bitmap? = null

                override suspend fun preview(item: MediaItem, maxSidePx: Int): Bitmap? {
                    requested.add(item.id.value)
                    // Neither decode completes: the next settled page must take priority anyway.
                    awaitCancellation()
                }

                override suspend fun openRegions(item: MediaItem): RegionSource? = null
            }

        rule.setContent {
            LumaTheme {
                Box {
                    ViewerPhoto(first, loader, null, !promoted.value, Modifier.size(100.dp, 150.dp))
                    ViewerPhoto(next, loader, null, promoted.value, Modifier.size(100.dp, 150.dp))
                }
            }
        }
        rule.runOnIdle {
            assertEquals(listOf(first.id.value), requested)
            promoted.value = true
        }
        rule.runOnIdle {
            assertTrue("Settled page remains behind the old decode", next.id.value in requested)
        }
    }
}
