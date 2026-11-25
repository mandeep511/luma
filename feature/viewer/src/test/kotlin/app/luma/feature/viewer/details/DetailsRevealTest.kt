package app.luma.feature.viewer.details

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Show in All" is offered only where the library timeline can actually honour it. */
class DetailsRevealTest {
    @Test
    fun aLibraryPhotoThatLivesInAllOffersTheJump() {
        assertTrue(canShowInAll(DetailsSamples.hero, inLibrary = true))
    }

    @Test
    fun aDetailsStillLoadingHasNoWhenBlockToAttachItTo() {
        assertFalse(canShowInAll(null, inLibrary = true))
    }

    @Test
    fun aLockedPhotoNeverAppearsInAll() {
        assertFalse(canShowInAll(DetailsSamples.hero, inLibrary = false))
    }

    @Test
    fun aPhotoFromAFolderExcludedFromAllHasNoRowToLandOn() {
        val hidden =
            DetailsSamples.hero.copy(
                storage = DetailsSamples.hero.storage.copy(hiddenFromAll = true),
            )
        assertFalse(canShowInAll(hidden, inLibrary = true))
    }
}
