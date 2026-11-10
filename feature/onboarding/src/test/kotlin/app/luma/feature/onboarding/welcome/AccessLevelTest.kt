package app.luma.feature.onboarding.welcome

import android.Manifest
import app.luma.core.model.MediaAccessLevel
import app.luma.feature.onboarding.access.accessLevelFrom
import app.luma.feature.onboarding.access.mediaPermissionsFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessLevelTest {
    private val images = "android.permission.READ_MEDIA_IMAGES"
    private val video = "android.permission.READ_MEDIA_VIDEO"
    private val selected = "android.permission.READ_MEDIA_VISUAL_USER_SELECTED"
    private val location = Manifest.permission.ACCESS_MEDIA_LOCATION

    @Test
    fun api34_allowAll_isFull() {
        val granted = mapOf(images to true, video to true, selected to true, location to true)
        assertEquals(MediaAccessLevel.Full, accessLevelFrom(granted, 34))
    }

    @Test
    fun api34_selectPhotos_isPartial() {
        val granted = mapOf(images to false, video to false, selected to true, location to true)
        assertEquals(MediaAccessLevel.Partial, accessLevelFrom(granted, 34))
    }

    @Test
    fun api34_denied_isNone() {
        val granted = mapOf(images to false, video to false, selected to false, location to false)
        assertEquals(MediaAccessLevel.None, accessLevelFrom(granted, 34))
    }

    @Test
    fun api33_needsImagesAndVideo() {
        assertEquals(
            MediaAccessLevel.Full,
            accessLevelFrom(mapOf(images to true, video to true), 33),
        )
        assertEquals(
            MediaAccessLevel.None,
            accessLevelFrom(mapOf(images to false, video to false), 33),
        )
        // USER_SELECTED doesn't exist below 34.
        assertEquals(MediaAccessLevel.None, accessLevelFrom(mapOf(selected to true), 33))
    }

    @Test
    fun api32_readsExternalStorage() {
        val storage = Manifest.permission.READ_EXTERNAL_STORAGE
        assertEquals(MediaAccessLevel.Full, accessLevelFrom(mapOf(storage to true), 32))
        assertEquals(
            MediaAccessLevel.None,
            accessLevelFrom(mapOf(storage to false, location to true), 32),
        )
    }

    @Test
    fun everyRequestCarriesMediaLocation() {
        for (sdk in listOf(29, 32, 33, 34, 36)) assertTrue(location in mediaPermissionsFor(sdk))
        assertEquals(4, mediaPermissionsFor(34).size)
        assertEquals(3, mediaPermissionsFor(33).size)
        assertEquals(2, mediaPermissionsFor(32).size)
    }

    @Test
    fun wallScaleHidesBelowHalf() {
        assertEquals(1f, WallGeometry.scaleFor(412f, 600f))
        assertEquals(0.5f, WallGeometry.scaleFor(412f, 235f))
        assertEquals(0f, WallGeometry.scaleFor(412f, 200f))
    }
}
