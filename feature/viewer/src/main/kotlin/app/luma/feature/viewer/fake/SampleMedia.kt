package app.luma.feature.viewer.fake

import app.luma.core.model.DateSource
import app.luma.core.model.MediaId
import app.luma.core.model.MediaItem
import app.luma.core.model.MediaKind
import app.luma.core.model.SourceId

/**
 * Sample catalog rows for previews, screenshot tests and the fake sources. Never shown for real
 * media. The hero photo matches design/mocks/09-viewer.png (Baga Beach, 24 Aug 2026, 6:27 pm IST).
 */
object SampleMedia {
    /** 24 Aug 2026 18:27:00 +05:30. */
    const val HERO_TAKEN_MILLIS = 1_787_576_220_000L

    fun photo(
        id: Long,
        width: Int = 3072,
        height: Int = 4096,
        takenMillis: Long? = HERO_TAKEN_MILLIS - (id - 1) * 3_600_000L,
        name: String = "PXL_20260824_1257${id}.jpg",
    ): MediaItem =
        MediaItem(
            id = MediaId(id),
            sourceId = SourceId(1),
            sourceItemKey = id.toString(),
            uri = "content://media/external/images/media/$id",
            displayName = name,
            relativePath = "DCIM/Camera/",
            mimeType = "image/jpeg",
            kind = MediaKind.Image,
            sizeBytes = 3_800_000L,
            widthPx = width,
            heightPx = height,
            orientationDegrees = 0,
            dateTakenMillis = takenMillis,
            dateAddedMillis = (takenMillis ?: HERO_TAKEN_MILLIS) + 60_000L,
            dateModifiedMillis = (takenMillis ?: HERO_TAKEN_MILLIS) + 60_000L,
            sortTimeMillis = takenMillis ?: HERO_TAKEN_MILLIS,
            dateSource = if (takenMillis != null) DateSource.Taken else DateSource.Added,
            folderId = null,
            durationMillis = null,
            revision = 1L,
        )

    fun video(id: Long, durationMillis: Long = 72_000L): MediaItem =
        photo(id, width = 1920, height = 1080, name = "PXL_20260824_VID$id.mp4")
            .copy(mimeType = "video/mp4", kind = MediaKind.Video, durationMillis = durationMillis)

    val hero: MediaItem = photo(1)

    /** A short library around the hero: photos, one landscape, one video, one panorama. */
    val library: List<MediaItem> =
        listOf(
            photo(1),
            photo(2, width = 4096, height = 3072),
            video(3),
            photo(4),
            photo(5, width = 4000, height = 1600),
            photo(6),
        )
}
