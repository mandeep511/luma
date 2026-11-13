package app.luma.app.navigation

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue

/**
 * The photo a viewer settled on, for one viewer entry. `:app` owns it (features never depend on
 * each other) and saves it with the entry's own saveable state, so two stacked viewers cannot
 * overwrite one another's target.
 *
 * This holder only records. The rule that turns a settled id into a grid scroll - including "the
 * settled photo is the one the viewer opened at" and "the photo is gone" - is `viewerReturnOrdinal`
 * in `:feature:all`. [onClosing] is called once from the viewer's close-start hook, so predictive
 * back, a drag-to-dismiss and the pop cannot scroll the grid twice, and no swipe ever touches it.
 */
@Stable
internal class ViewerReturnMemory(
    val openedId: Long,
    private val onRequest: (Long, Boolean) -> Unit,
) {
    var settledId: Long? by mutableStateOf(null)
        private set

    private var requested = false

    /** `ViewerScreen(onCurrentChanged = ...)`: a settled page, never the collector's first value. */
    fun onSettled(id: Long) {
        settledId = id
    }

    /**
     * The close animation started: hand the host the id to reveal and whether the viewer is fading
     * (so the grid must be positioned) or flying to an already-at-rest tile.
     */
    fun onClosing(moveGrid: Boolean) {
        if (requested) return
        requested = true
        settledId?.let { onRequest(it, moveGrid) }
    }

    companion object {
        /**
         * [onRequest] is host wiring, not state: it is rebuilt with the entry on restore, while the
         * settled id itself rides in the saved bundle.
         */
        fun saver(openedId: Long, onRequest: (Long, Boolean) -> Unit): Saver<ViewerReturnMemory, Long> =
            Saver(
                save = { it.settledId ?: NO_SETTLE },
                restore = { saved ->
                    ViewerReturnMemory(openedId, onRequest).apply {
                        if (saved != NO_SETTLE) settledId = saved
                    }
                },
            )

        /** Media ids are row ids, so a negative sentinel can never be one. */
        private const val NO_SETTLE = Long.MIN_VALUE
    }
}
