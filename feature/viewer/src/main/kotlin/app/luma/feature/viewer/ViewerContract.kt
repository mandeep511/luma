package app.luma.feature.viewer

import androidx.compose.runtime.Immutable
import app.luma.core.model.FolderId
import app.luma.core.model.MediaId
import app.luma.core.model.PersonId
import app.luma.core.model.UndoToken

/**
 * Places the viewer can send the user to. The viewer never navigates itself (features don't depend
 * on each other); `:app` maps each destination to a route, or ignores the ones it can't serve yet.
 */
@Immutable
sealed interface ViewerDestination {
    /** Edit (bottom bar) and "Open in editor" (Details > Edits). */
    data class Editor(val mediaId: MediaId) : ViewerDestination

    /** Video trim/mute/export editor (the image editor cannot open a clip). */
    data class VideoEditor(val mediaId: MediaId) : ViewerDestination

    /** "Open Asha's photos" (`gallery://person/{personId}`). */
    data class Person(val personId: PersonId) : ViewerDestination

    /** "Open folder" (Details > Where it lives). */
    data class Folder(val folderId: FolderId) : ViewerDestination

    /** Banner action "Sources" (`gallery://sources`). */
    data object Sources : ViewerDestination

    /** "Review copies" (`gallery://review/copies?seed={mediaId}`). */
    data class ReviewCopies(val seed: MediaId) : ViewerDestination

    /** "Compare" (burst / same-minute shots). */
    data class Compare(val mediaId: MediaId) : ViewerDestination

    /** "Add to collection". */
    data class AddToCollection(val mediaId: MediaId) : ViewerDestination

    /** "Search" from the on-photo text overlay: the selected lines become a Luma text query. */
    data class SearchText(val query: String) : ViewerDestination

    /** A generated preview's "View source items". */
    data class SourceItems(val mediaId: MediaId) : ViewerDestination
}

/** What a snackbar says. Copy lives in resources; [name] fills person names in. */
enum class NoticeKind {
    EditsReverted,
    EditsReapplied,
    FaceConfirmed,
    FaceMoved,
    FaceRemoved,
    FaceStranger,
    NotAFace,
    PersonNamed,
    WatermarkSaved,
    /** The photo on screen was trashed or deleted by another app. */
    RemovedElsewhere,

    /** Whole-image indexing committed for this exact revision. */
    Understood,

    /** The action needs understanding consent; the notice offers Settings. */
    NeedsConsent,

    /** The action needs the verified search pack; the notice offers Settings. */
    NeedsModel,

    /** A command failed in an expected way; existing content stays. */
    Failed,

    MovedToLocked,

    MovedOutOfLocked,

    /** The source needs Android's delete dialog, which only the grid host can launch. */
    VaultNeedsConsent,

    /** A move in or out changed nothing: one calm line, the photo stays where it was. */
    VaultMoveFailed,
}

/** Which repository an undo goes back to. */
@Immutable
sealed interface UndoRef {
    data class Edits(val token: UndoToken) : UndoRef

    data class People(val token: UndoToken) : UndoRef

    data class Vault(val token: UndoToken) : UndoRef
}

/** One snackbar. [undo] non-null shows Undo (6 s, stretched to the accessibility timeout). */
@Immutable
data class ViewerNotice(val kind: NoticeKind, val name: String? = null, val undo: UndoRef? = null)

/**
 * The one Locked action in the viewer's More sheet. The label is owned by the surface (library
 * "Move to Locked", Locked "Move out of Locked"); the viewer never invents a third wording.
 */
@Immutable
data class ViewerLockAction(
    val label: String,
    val perform: (MediaId) -> Unit,
)
