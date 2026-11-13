package app.luma.feature.viewer.transition

/**
 * The one grid tile hidden behind a viewer entry. Owns both halves of the contract:
 *
 * - a close hides the **settled** photo, replacing (and therefore clearing) the photo the viewer
 *   was opened at, because there is exactly one hole;
 * - a null id from the fade fallback clears it;
 * - [clear] is called when the close lands **and** when the entry is disposed, so a pop by any
 *   route (system back, host navigation, process recreation) cannot leave a tile blank.
 *
 * The separate [hiddenId] makes the "opened vs settled" rule testable without Android.
 */
internal class ViewerHole(private val target: ViewerReturnTarget?) {
    var hiddenId: Long? = null
        private set

    /** The flight asks for [mediaId] (or null to show everything). */
    fun show(mediaId: Long?) {
        if (hiddenId == mediaId) return
        hiddenId = mediaId
        target?.setHidden(mediaId)
    }

    /** The landing completed or the viewer entry went away: make every tile visible again. */
    fun clear() {
        if (hiddenId == null) return
        hiddenId = null
        target?.setHidden(null)
    }
}
