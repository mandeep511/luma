package app.luma.core.media.synthetic

import app.luma.core.common.Outcome
import app.luma.core.media.MediaSourceAdapter
import app.luma.core.media.SourceBatch
import app.luma.core.media.SourceCursor
import app.luma.core.media.SyncToken
import app.luma.core.media.date.MediaDateResolver
import app.luma.core.model.Capabilities
import app.luma.core.model.MediaId
import app.luma.core.model.MediaItem
import app.luma.core.model.MediaKind
import app.luma.core.model.Source
import app.luma.core.model.SourceAccess
import app.luma.core.model.SourceId
import app.luma.core.model.SourceKind
import java.util.SplittableRandom

/**
 * A deterministic synthetic library for JVM tests, the debug "Seed fake library" action and
 * benchmark fixtures (1k / 30k / 100k), so the app runs and can be measured without real photos.
 *
 * Shape mimics a real camera roll: shooting sessions of 1 to 40 shots seconds apart, separated by
 * gaps of hours to weeks; about 1 in 12 items is a video; a small share lacks a capture time
 * (screenshots, downloads) and a handful are fully undated. Item `n` (0 = newest) is generated on
 * demand from a precomputed timestamp array, so a 100k library costs one 800 KB `LongArray`.
 *
 * Thumbnails: [URI_SCHEME] URIs are rendered procedurally by the image pipeline.
 */
class SyntheticMediaSource(
    val count: Int,
    sourceId: SourceId,
    private val seed: Long = 7L,
    /** The newest item's time. Fixed in tests; "now" when seeding a device. */
    private val anchorMillis: Long,
) : MediaSourceAdapter {
    override val source: Source =
        Source(
            id = sourceId,
            kind = SourceKind.Synthetic,
            displayName = "Sample library",
            locator = LOCATOR,
            access = SourceAccess.Full,
            capabilities = Capabilities.Read + Capabilities.Thumbnail,
        )

    /** Capture time per item, descending. */
    private val taken: LongArray = LongArray(count)

    init {
        val random = SplittableRandom(seed)
        var t = anchorMillis
        var i = 0
        while (i < count) {
            val session = 1 + random.nextInt(40)
            var s = 0
            while (s < session && i < count) {
                taken[i++] = t
                t -= 1_000L + random.nextInt(90_000)
                s++
            }
            // Gap to the previous session: mostly hours, sometimes days, occasionally weeks.
            val roll = random.nextInt(100)
            t -=
                when {
                    roll < 55 -> HOUR * (1 + random.nextInt(10))
                    roll < 90 -> DAY * (1 + random.nextInt(4))
                    else -> DAY * (5 + random.nextInt(30))
                }
        }
    }

    fun itemAt(n: Int): MediaItem {
        val video = n % 12 == 5
        val noTakenTime = n % 150 == 7 // screenshots, downloads: no capture metadata
        val undated = n % 9_973 == 4_321 // no trustworthy time at all
        val capture = taken[n]
        val added = if (undated) 0L else capture + 2_000L
        val modified = if (undated) 0L else capture + 1_000L
        val takenOrNull = if (noTakenTime || undated) null else capture
        val resolved =
            MediaDateResolver.resolve(takenOrNull, null, modified, added, anchorMillis + DAY)
        return MediaItem(
            id = MediaId(0),
            sourceId = source.id,
            sourceItemKey = keyOf(n).toString(),
            uri = "$URI_SCHEME://media/${keyOf(n)}",
            displayName = if (video) "VID_$n.mp4" else "IMG_$n.jpg",
            relativePath = "DCIM/Camera/",
            mimeType = if (video) "video/mp4" else "image/jpeg",
            kind = if (video) MediaKind.Video else MediaKind.Image,
            sizeBytes = 2_000_000L + (n % 7) * 350_000L,
            widthPx = if (n % 5 == 0) 3000 else 4000,
            heightPx = if (n % 5 == 0) 4000 else 3000,
            orientationDegrees = 0,
            dateTakenMillis = takenOrNull,
            dateAddedMillis = added,
            dateModifiedMillis = modified,
            sortTimeMillis = resolved.millis,
            dateSource = resolved.source,
            folderId = null,
            durationMillis = if (video) 3_000L + (n % 41) * 7_000L else null,
            revision = 1L,
        )
    }

    override suspend fun scan(cursor: SourceCursor?, limit: Int): Outcome<SourceBatch> {
        val start = cursor?.value?.toInt() ?: 0
        val end = minOf(count, start + limit)
        val items = ArrayList<MediaItem>(end - start)
        for (n in start until end) items += itemAt(n)
        return Outcome.Success(SourceBatch(items, if (end < count) SourceCursor("$end") else null))
    }

    override suspend fun syncToken(): SyncToken =
        SyncToken(volume = LOCATOR, version = "seed$seed-n$count-a$anchorMillis", generation = -1)

    /** Keys are `count - n`: ascending keys enumerate oldest to newest, like MediaStore ids. */
    override suspend fun presentKeys(): Outcome<LongArray> =
        Outcome.Success(LongArray(count) { (it + 1).toLong() })

    override suspend fun presentCount(): Outcome<Int> = Outcome.Success(count)

    private fun keyOf(n: Int): Long = (count - n).toLong()

    companion object {
        const val URI_SCHEME: String = "luma-synthetic"
        const val LOCATOR: String = "synthetic"
        private const val HOUR = 60L * 60 * 1000
        private const val DAY = 24 * HOUR
    }
}
