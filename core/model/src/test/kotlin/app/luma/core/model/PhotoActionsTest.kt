package app.luma.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The availability matrix behind every surface. If a scope rule changes (delete is trash outside
 * Locked and permanent inside it, move-out only inside Locked), the grid batch bar and the viewer
 * More sheet change together because both read this list.
 */
class PhotoActionsTest {
    private fun actions(
        surface: PhotoSurface,
        space: PhotoSpace,
        kind: MediaKind = MediaKind.Image,
        hasText: Boolean = false,
    ): List<PhotoAction> = PhotoActions.offers(surface, space, kind, hasText).map { it.action }

    private fun consequence(
        surface: PhotoSurface,
        space: PhotoSpace,
        action: PhotoAction,
    ): PhotoConsequence? =
        PhotoActions.offers(surface, space, MediaKind.Image)
            .firstOrNull { it.action == action }
            ?.consequence

    @Test
    fun gridLibraryOffersShareMoveInAndReversibleTrash() {
        assertEquals(
            listOf(PhotoAction.Share, PhotoAction.MoveToLocked, PhotoAction.Delete),
            actions(PhotoSurface.GridBatch, PhotoSpace.Library),
        )
        assertEquals(
            PhotoConsequence.Trash,
            consequence(PhotoSurface.GridBatch, PhotoSpace.Library, PhotoAction.Delete),
        )
    }

    @Test
    fun gridLockedOffersShareMoveOutAndPermanentDeleteOnly() {
        val offers = actions(PhotoSurface.GridBatch, PhotoSpace.Locked)
        assertEquals(
            listOf(PhotoAction.Share, PhotoAction.MoveOutOfLocked, PhotoAction.Delete),
            offers,
        )
        assertFalse(PhotoAction.MoveToLocked in offers)
        assertEquals(
            PhotoConsequence.PermanentDelete,
            consequence(PhotoSurface.GridBatch, PhotoSpace.Locked, PhotoAction.Delete),
        )
    }

    @Test
    fun viewerLibraryOffersEverySinglePhotoActionAndOmitsMoveOut() {
        val offers = actions(PhotoSurface.Viewer, PhotoSpace.Library)
        assertEquals(
            listOf(
                PhotoAction.Share,
                PhotoAction.Edit,
                PhotoAction.FindSimilar,
                PhotoAction.AddToCollection,
                PhotoAction.MoveToLocked,
                PhotoAction.Delete,
            ),
            offers,
        )
        assertFalse(PhotoAction.MoveOutOfLocked in offers)
        assertEquals(
            PhotoConsequence.Trash,
            consequence(PhotoSurface.Viewer, PhotoSpace.Library, PhotoAction.Delete),
        )
    }

    @Test
    fun viewerLockedOffersMoveOutAndPermanentDeleteAndNeverMoveIn() {
        val offers = actions(PhotoSurface.Viewer, PhotoSpace.Locked)
        assertTrue(PhotoAction.MoveOutOfLocked in offers)
        assertFalse(PhotoAction.MoveToLocked in offers)
        assertEquals(
            PhotoConsequence.PermanentDelete,
            consequence(PhotoSurface.Viewer, PhotoSpace.Locked, PhotoAction.Delete),
        )
    }

    @Test
    fun selectTextNeedsAStillWithACommittedRead() {
        assertFalse(
            PhotoAction.SelectText in
                actions(PhotoSurface.Viewer, PhotoSpace.Library, MediaKind.Image, hasText = false)
        )
        assertTrue(
            PhotoAction.SelectText in
                actions(PhotoSurface.Viewer, PhotoSpace.Library, MediaKind.Image, hasText = true)
        )
        assertFalse(
            PhotoAction.SelectText in
                actions(PhotoSurface.Viewer, PhotoSpace.Library, MediaKind.Video, hasText = true)
        )
    }

    @Test
    fun aClipCannotMoveToLockedButStillHasTheOtherViewerActions() {
        val offers = actions(PhotoSurface.Viewer, PhotoSpace.Library, MediaKind.Video)
        assertFalse(PhotoAction.MoveToLocked in offers)
        assertFalse(PhotoAction.FindSimilar in offers)
        assertTrue(PhotoAction.Edit in offers)
        assertTrue(PhotoAction.Delete in offers)
    }

    @Test
    fun moveOutIsConfirmedAndMoveInIsNot() {
        assertEquals(
            PhotoConsequence.MoveOutOfLocked,
            consequence(
                PhotoSurface.Viewer,
                PhotoSpace.Locked,
                PhotoAction.MoveOutOfLocked,
            ),
        )
        assertEquals(
            PhotoConsequence.None,
            consequence(
                PhotoSurface.Viewer,
                PhotoSpace.Library,
                PhotoAction.MoveToLocked,
            ),
        )
    }
}
