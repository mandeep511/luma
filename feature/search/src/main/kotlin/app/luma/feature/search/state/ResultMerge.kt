package app.luma.feature.search.state

import app.luma.core.model.SearchHit

/**
 * What applying one streaming snapshot produces: [shown] goes on screen now; [pending] is the full
 * refined order held back because the user has touched the results ("Show refined results").
 */
internal class MergeOutcome(val shown: List<SearchHit>, val pending: List<SearchHit>?)

/**
 * Applies a complete replacement snapshot (SearchApi contract: never a delta) to what is on screen,
 * following motion.md §g and principle 7: results never move under a finger.
 * - Untouched: the incoming order wins. The grid's stable keys turn the change into one FLIP
 *   (survivors glide, dropped results lose focus, new ones come into focus).
 * - Touched: nothing already shown moves or disappears. Shown hits keep their slots (their data is
 *   refreshed, e.g. new evidence), genuinely new hits append at the end (below everything, no
 *   reflow above), and the full refined order is returned as [MergeOutcome.pending] when it
 *   differs.
 *
 * Runs off the main thread (the controller calls it on the Default dispatcher). Allocates one list
 * and two hash sets per snapshot; snapshots arrive at most ~4 Hz.
 */
internal object ResultMerge {
    fun apply(current: List<SearchHit>, incoming: List<SearchHit>, touched: Boolean): MergeOutcome {
        if (!touched || current.isEmpty()) return MergeOutcome(incoming, null)
        val byId = HashMap<Long, SearchHit>(incoming.size * 2)
        for (h in incoming) byId[h.mediaId.value] = h
        val seen = HashSet<Long>(current.size * 2)
        val out = ArrayList<SearchHit>(maxOf(current.size, incoming.size))
        for (h in current) {
            out += byId[h.mediaId.value] ?: h
            seen += h.mediaId.value
        }
        for (h in incoming) if (seen.add(h.mediaId.value)) out += h
        return MergeOutcome(out, if (sameOrder(out, incoming)) null else incoming)
    }

    private fun sameOrder(a: List<SearchHit>, b: List<SearchHit>): Boolean {
        if (a.size != b.size) return false
        for (i in a.indices) if (a[i].mediaId != b[i].mediaId) return false
        return true
    }
}
