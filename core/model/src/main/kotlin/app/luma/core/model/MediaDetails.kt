package app.luma.core.model

/**
 * Where the *displayed* date came from, at the precision Details needs (viewer-details.md §5.3).
 * [DateSource] stays the catalog's coarse sort-key origin; this is the full story for one item.
 */
public enum class DetailDateSource {
    /** EXIF DateTimeOriginal with OffsetTimeOriginal: "Taken", zone known. */
    ExifWithOffset,
    /** EXIF DateTimeOriginal without an offset: "Taken", time zone not recorded. */
    Exif,
    /** Signed C2PA timestamp: "Created". */
    C2pa,
    /** Gallery's own record (generated renders): "Created". */
    GalleryRecord,
    /** XMP CreateDate or video creation_time: "Taken". */
    FileMetadata,
    /** Parsed from the file name: "From file name". */
    FileName,
    /** Provider-reported (SAF last-modified, Drive): "Reported by {provider}". */
    ProviderReported,
    /** MediaStore DATE_ADDED fallback: "Added". */
    Added,
    /** User override kept in the Gallery DB: "Set by you". */
    UserOverride,
    Unknown,
}

public data class DateDetails(
    /** Epoch millis of the shown moment, null when unknown. */
    val millis: Long?,
    val source: DetailDateSource,
    /** Offset from UTC in seconds when recorded; null means "time zone not recorded". */
    val utcOffsetSeconds: Int?,
    /** False for date-only sources: no time is ever shown then. */
    val hasTime: Boolean,
    /** Raw field name for the expanded row, e.g. "EXIF DateTimeOriginal". */
    val fieldName: String?,
    /** Provider label for [DetailDateSource.ProviderReported] ("Drive"). */
    val providerLabel: String?,
    /** For [DetailDateSource.UserOverride]: the original value and when the user set it. */
    val originalMillis: Long?,
    val overriddenAtMillis: Long?,
    val addedMillis: Long,
    val modifiedMillis: Long,
)

public data class CameraDetails(
    val make: String?,
    val model: String?,
    /** "main camera", "ultrawide" when derivable; null otherwise. */
    val module: String?,
    val lens: String?,
    val focalLengthMm: Float?,
    /**
     * 35 mm equivalent from FocalLengthIn35mmFilm or a known crop; null when unknown, never
     * guessed.
     */
    val focalLength35mm: Int?,
    val fNumber: Float?,
    /** Exposure time in seconds (1/1250 s = 0.0008). */
    val exposureSeconds: Double?,
    val iso: Int?,
    val exposureBias: Float?,
    val flashFired: Boolean?,
    val whiteBalance: String?,
    val software: String?,
)

public data class LocationDetails(
    val latitude: Double,
    val longitude: Double,
    val altitudeMeters: Double?,
    /** GPSHPositioningError when present. */
    val accuracyMeters: Float?,
    /** From the bundled offline gazetteer only (never Android Geocoder). */
    val placeName: String?,
    /** True when the user set it (Gallery-side override). */
    val userSet: Boolean,
    /** Per-photo "Remove location from shared copies"; null follows the global setting. */
    val stripOnShareOverride: Boolean?,
)

public data class FileDetails(
    val displayName: String,
    val mimeType: String,
    /** "JPEG", "HEIF", "DNG (RAW)", "RAW + JPEG pair". */
    val formatLabel: String,
    val sizeBytes: Long,
    val widthPx: Int,
    val heightPx: Int,
    val orientationDegrees: Int,
    val colorSpace: String?,
    val ultraHdr: Boolean,
    val motionPhoto: Boolean,
    val durationMillis: Long?,
    val relativePath: String?,
    val sourceLabel: String,
    /** Readable bytes when the file is truncated (corrupt banner); null when intact. */
    val truncatedReadableBytes: Long?,
)

/** Why a block is absent: drives the one plain sentence that replaces it. */
public enum class MissingReason {
    Screenshot,
    StrippedByMessagingApp,
    Download,
    /** Remote/preview-only source: "loads with the original". */
    NeedsOriginal,
    SourceUnavailable,
    Corrupt,
    NotRecorded,
}

public enum class DetailsAvailability {
    /** Everything read from the file. */
    Full,
    /** Source offline: showing what Gallery saved when it last saw the item. */
    CachedOffline,
    /** Remote-only: provider-reported values only. */
    RemotePreview,
    /** Truncated or unreadable: whatever was intact. */
    Partial,
}

/**
 * The facts behind the viewer's details sheet. Catalog facts arrive first; EXIF fills in on a later
 * emission (see `app.luma.core.data.api.MediaDetailsRepository`). AI info is separate
 * ([Provenance]); people and things come from People/Search.
 */
public data class MediaDetails(
    val mediaId: MediaId,
    val revision: Long,
    val availability: DetailsAvailability,
    /** False until the EXIF/XMP read has completed (skeletons for those rows only). */
    val metadataLoaded: Boolean,
    val date: DateDetails,
    val file: FileDetails,
    val camera: CameraDetails?,
    val cameraMissing: MissingReason?,
    val location: LocationDetails?,
    val locationMissing: MissingReason?,
    /** Collections containing this item, for "Where it lives". */
    val collections: List<CollectionId>,
    val favorite: Boolean,
    val recipeState: RecipeState,
    /** Screenshot source app label from the file name ("IndiGo"), when derivable. */
    val screenshotAppLabel: String?,
    /**
     * Recognised text for the current revision, or null when the photo was not read / has none.
     * Empty analysis is null, never an empty string presented as text.
     */
    val ocrText: String? = null,
    /** Producer version of [ocrText] (see [AnalysisVersions.Ocr]), for honest provenance. */
    val ocrVersion: String? = null,
    /**
     * Per-line geometry for the current revision's committed OCR read. Empty when the producer
     * stored only the combined string (legacy rows) or no read exists; the viewer then offers no
     * on-photo selection rather than inventing boxes.
     */
    val ocrLines: List<OcrLine> = emptyList(),
    /** Detected objects for the current revision, best confidence first. */
    val objects: List<ObjectLabel> = emptyList(),
)
