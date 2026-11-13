package app.luma.feature.memories.state

import app.luma.core.model.MemoryCard
import app.luma.core.model.MemoryItem

/**
 * Resume is rank-based, never an array index: the first unseen item by stable sparse position. An
 * item that vanished resumes at the next later one; if none remains, the end card. A replaced file
 * is unseen again because the engine clears its seen row for the new revision.
 */
object MemoryResume {
    fun index(card: MemoryCard, items: List<MemoryItem>): Int {
        if (items.isEmpty()) return 0
        if (card.seenCount >= card.itemCount) return 0
        card.resumeMediaId?.let { resume ->
            val index = items.indexOfFirst { it.mediaId == resume }
            if (index >= 0) return index
        }
        card.resumeRank?.let { rank ->
            val index = items.indexOfFirst { it.rank == rank }
            if (index >= 0) return index
        }
        // A stored resume rank can be past a removed item: take the nearest later item.
        card.resumeRank?.let { rank ->
            val later = items.indexOfFirst { it.rank > rank }
            if (later >= 0) return later
        }
        return items.indexOfFirst { !it.isSeen }.takeIf { it >= 0 } ?: 0
    }
}
