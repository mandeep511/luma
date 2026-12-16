package app.luma.core.data.api

import app.luma.core.model.MediaId
import app.luma.core.model.MediaItem

/**
 * What a Share is about to hand to another app. Built from the selected items and the catalog's
 * already-read metadata, never by opening a file on the share path.
 *
 * [locationUnknown] is separate from "has no location": a photo whose metadata row was never read
 * is unknown, and the receipt says so instead of implying it is clean. That distinction is the
 * point of the receipt.
 */
data class ShareFacts(
    val count: Int,
    val bytes: Long,
    val withLocation: Int,
    val locationUnknown: Int,
    val previews: List<MediaItem> = emptyList(),
)

/**
 * The one share-facts reader. Both the library and Locked use it so the receipt cannot learn one
 * wording here and another there.
 */
interface ShareFactsRepository {
    suspend fun facts(ids: List<MediaId>): ShareFacts

    /** Items for the same ids in selection order, for the receipt's count and bytes. */
    suspend fun items(ids: List<MediaId>): List<MediaItem>
}
