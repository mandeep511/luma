package app.luma.core.model

/**
 * Which collection a photo is being shown from. The action set is a property of the space, not of
 * the screen that renders it: a Locked photo can leave Locked and be deleted for good, a library
 * photo is trashed reversibly.
 */
enum class PhotoSpace {
    Library,
    Locked,
}

/** Where a photo action is offered. Availability differs only by what the surface can host. */
enum class PhotoSurface {
    /** The multi-select bar over a grid. */
    GridBatch,

    /** The single-photo viewer and its More sheet. */
    Viewer,
}

/** What a photo action does. One identity shared by the grid and the viewer. */
enum class PhotoAction {
    Share,
    Edit,
    FindSimilar,
    AddToCollection,
    SelectText,
    MoveToLocked,
    MoveOutOfLocked,
    Delete,
}

/**
 * What confirming [PhotoAction] means. The surface renders the same words and performs the same
 * consequence for the same value; it is never inferred from a screen or a menu position.
 */
enum class PhotoConsequence {
    /** Runs immediately; any change is reversed by the action's own Undo. */
    None,

    /** Reversible: the photo moves to Recently deleted with an Undo. */
    Trash,

    /** Permanent: the private Locked copy and its file are removed. Confirmed first. */
    PermanentDelete,

    /** The photo returns to the library and is no longer protected by Locked. Confirmed first. */
    MoveOutOfLocked,
}

/** One action the current surface may offer for one photo, with the consequence it carries. */
data class PhotoActionOffer(val action: PhotoAction, val consequence: PhotoConsequence)

/**
 * The one source of truth for "what can be done to this photo". The grid batch bar and the viewer
 * More sheet both project this list, so a scope rule cannot drift between them:
 *
 * - [PhotoAction.Delete] is a reversible trash in the library and a confirmed permanent delete in
 *   Locked. The consequence, not the label, is the contract.
 * - [PhotoAction.MoveToLocked] exists only in the library. Videos are left out because
 *   [app.luma.core.data.api.VaultRepository] deliberately copies stills only; the grid reports the
 *   skip for a mixed selection, the viewer has no mixed selection to explain.
 * - [PhotoAction.MoveOutOfLocked] exists only inside Locked.
 * - [PhotoAction.SelectText] only exists for a still with a committed text read.
 * - A surface that cannot host an action does not offer it (batch editing is not a thing yet).
 */
object PhotoActions {
    fun offers(
        surface: PhotoSurface,
        space: PhotoSpace,
        kind: MediaKind,
        hasSelectableText: Boolean = false,
    ): List<PhotoActionOffer> {
        val isStill = kind == MediaKind.Image
        return when (surface) {
            PhotoSurface.GridBatch -> offersForGrid(space)
            PhotoSurface.Viewer -> offersForViewer(space, isStill, hasSelectableText)
        }
    }

    private fun offersForGrid(space: PhotoSpace): List<PhotoActionOffer> =
        when (space) {
            PhotoSpace.Library ->
                listOf(
                    PhotoActionOffer(PhotoAction.Share, PhotoConsequence.None),
                    PhotoActionOffer(PhotoAction.MoveToLocked, PhotoConsequence.None),
                    PhotoActionOffer(PhotoAction.Delete, PhotoConsequence.Trash),
                )
            PhotoSpace.Locked ->
                listOf(
                    PhotoActionOffer(PhotoAction.Share, PhotoConsequence.None),
                    PhotoActionOffer(PhotoAction.MoveOutOfLocked, PhotoConsequence.MoveOutOfLocked),
                    PhotoActionOffer(PhotoAction.Delete, PhotoConsequence.PermanentDelete),
                )
        }

    private fun offersForViewer(
        space: PhotoSpace,
        isStill: Boolean,
        hasSelectableText: Boolean,
    ): List<PhotoActionOffer> {
        val safe = buildList {
            add(PhotoActionOffer(PhotoAction.Share, PhotoConsequence.None))
            add(PhotoActionOffer(PhotoAction.Edit, PhotoConsequence.None))
            if (isStill) {
                add(PhotoActionOffer(PhotoAction.FindSimilar, PhotoConsequence.None))
            }
            add(PhotoActionOffer(PhotoAction.AddToCollection, PhotoConsequence.None))
            if (isStill && hasSelectableText) {
                add(PhotoActionOffer(PhotoAction.SelectText, PhotoConsequence.None))
            }
        }
        return when (space) {
            PhotoSpace.Library ->
                safe +
                    listOfNotNull(
                        if (isStill) {
                            PhotoActionOffer(PhotoAction.MoveToLocked, PhotoConsequence.None)
                        } else null,
                        PhotoActionOffer(PhotoAction.Delete, PhotoConsequence.Trash),
                    )
            PhotoSpace.Locked ->
                safe +
                    listOf(
                        PhotoActionOffer(
                            PhotoAction.MoveOutOfLocked,
                            PhotoConsequence.MoveOutOfLocked,
                        ),
                        PhotoActionOffer(PhotoAction.Delete, PhotoConsequence.PermanentDelete),
                    )
        }
    }
}
