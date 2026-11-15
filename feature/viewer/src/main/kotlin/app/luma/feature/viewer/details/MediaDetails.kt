package app.luma.feature.viewer.details

import androidx.compose.runtime.Immutable
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneOffset
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

/**
 * Everything the details sheet knows about one photo (docs/design/viewer-details.md §5). Facts
 * only: every sentence on screen is built from these by [DetailsCopy], so it is reproducible and
 * never invented. Deeply immutable; one instance per (item, revision).
 */
@Immutable
data class MediaDetails(
    /** What kind of thing this is (camera photo, screenshot, saved from an app...), §5.1. */
    val origin: StoryOrigin,
    /** The best date and where it came from, §5.3. Null when nothing at all is known. */
    val date: DetailsDate?,
    val place: PlaceFacts?,
    /** Why there is no [place], folded into the quiet line after the visual sections. */
    val noLocation: NoLocationReason = NoLocationReason.None,
    val people: PeopleFacts,
    /** Detected things, highest confidence first (§5.7). */
    val things: ImmutableList<String> = persistentListOf(),
    val text: OcrText? = null,
    /**
     * Line boxes for the on-photo text overlay, in displayed-image coordinates. Empty means the
     * geometry was not stored (legacy OCR rows) or no read exists; the sheet then hides the "Select
     * text" affordance instead of drawing guessed boxes.
     */
    val textLines: ImmutableList<TextLine> = persistentListOf(),
    val camera: CameraSpec,
    val ai: AiInfo,
    val similar: SimilarFacts? = null,
    val storage: StorageFacts,
    val edits: EditFacts = EditFacts.None,
    /** Full "File and camera" ledger, already in display order. */
    val ledger: ImmutableList<LedgerEntry> = persistentListOf(),
    /** Whole-surface state (§7). */
    val banner: DetailsBanner? = null,
)

/** Where the photo came from; drives the headline and second line (§5.1). */
@Immutable
sealed interface StoryOrigin {
    data object Camera : StoryOrigin

    /** [appLabel] is parsed from the file name (`Screenshot_..._IndiGo.png`) when present. */
    data class Screenshot(val appLabel: String?) : StoryOrigin

    /** Saved from a messaging app (from the folder), e.g. WhatsApp. */
    data class Messaging(val app: String) : StoryOrigin

    data object Download : StoryOrigin

    /** A Gallery studio preview. */
    data class Generated(val previewName: String, val sourceItemCount: Int) : StoryOrigin

    /** Remote document (SAF/cloud); facts are provider-reported. */
    data class Cloud(val provider: String, val folder: String) : StoryOrigin
}

/** The field a date was read from, in precedence order (§5.3 table). */
enum class DateSourceKind {
    /** EXIF `DateTimeOriginal` (+ `OffsetTimeOriginal` when [DetailsDate.offset] is set). */
    CameraClock,
    /** Signed C2PA timestamp. */
    ContentCredentials,
    /** Gallery's own record (`generated_render.created_at`). */
    GalleryRecord,
    /** XMP `CreateDate` / video `creation_time`. */
    FileMetadata,
    /** Parsed from the file name pattern. */
    FileName,
    /** Provider-reported (SAF `COLUMN_LAST_MODIFIED`, Drive). */
    Provider,
    /** MediaStore `DATE_ADDED`. */
    Added,
    /** File modification time (catalog fallback when nothing better is known). */
    FileModified,
    /** A Gallery-side override set by the user. */
    UserOverride,
}

/** The pill shown before the date. Text, never colour alone (§10). */
enum class DateTag(val trusted: Boolean) {
    Taken(true),
    Created(true),
    SetByYou(true),
    FromFileName(false),
    ReportedByProvider(false),
    Added(false),
    Modified(false),
}

/**
 * A date in the photo's own local time. [time] null means date-only (never shown as 12:00 am).
 * [offset] null means the zone wasn't recorded; the device's zone is never substituted.
 */
@Immutable
data class DetailsDate(
    val source: DateSourceKind,
    val date: LocalDate,
    val time: LocalTime?,
    val offset: ZoneOffset? = null,
    /** Human zone name for the caption ("India time"), when known. */
    val zoneName: String? = null,
    /** Format name for the file-name caption ("PNG"). */
    val formatName: String? = null,
    /** Provider for [DateSourceKind.Provider] ("Drive"). */
    val provider: String? = null,
    /** For [DateSourceKind.UserOverride]: when the user set it and what was there before. */
    val setOn: LocalDate? = null,
    val originalText: String? = null,
    /** Expanded key/value rows (Taken, Source, Time zone, Added, Modified, Last seen). */
    val rows: ImmutableList<LedgerEntry> = persistentListOf(),
)

/** Gazetteer feature class; decides "on" (beaches, islands, streets) or "in" (cities, regions). */
enum class PlaceFeature(val preposition: String) {
    Beach("on"),
    Island("on"),
    Street("on"),
    City("in"),
    Region("in"),
    Other("in"),
}

@Immutable
data class PlaceFacts(
    /** From the offline gazetteer. */
    val name: String,
    val region: String,
    val feature: PlaceFeature,
    val latitude: Double,
    val longitude: Double,
    /** `GPSHPositioningError` in metres, or null when not recorded. */
    val accuracyMeters: Int?,
    /** True when the position came from the camera's GPS; false when the user set it. */
    val fromCamera: Boolean = true,
    /** Per-photo override of Settings › Sharing › Remove location (default on). */
    val removeFromSharedCopies: Boolean = true,
    /**
     * False when the gazetteer had no name for the position: [name] is then a coordinate label for
     * the map card only and the headline never says "in" or "on" it.
     */
    val named: Boolean = true,
)

enum class NoLocationReason {
    /** Nothing to say (place present, or a generated image). */
    None,
    Screenshot,
    /** The messaging app named by [StoryOrigin.Messaging] removed it. */
    MessagingApp,
    LoadsWithOriginal,
    UnreadablePart,
    NotInFile,
}

enum class PersonKind {
    Named,
    Unnamed,
    /** Tagged by the user; no face vector, clustering never overwrites it. */
    Manual,
}

/** Normalised face box on the photo (0..1 of width and height). */
@Immutable
data class FaceRegion(val left: Float, val top: Float, val right: Float, val bottom: Float)

@Immutable
data class DetailsPerson(
    /** Stable key for selection and the sheet (the face id when there is one). */
    val id: String,
    val name: String?,
    val kind: PersonKind,
    val face: FaceRegion? = null,
    /** Catalog face id ([app.luma.core.model.FaceId] value); null for sample data. */
    val faceId: Long? = null,
    /** The person this face belongs to, when assigned. */
    val personId: Long? = null,
    /** The person's photo count, for "Open Asha's photos (412 photos)". */
    val photoCount: Int? = null,
)

/** People section state (§5.6). */
@Immutable
sealed interface PeopleFacts {
    data class Found(val people: ImmutableList<DetailsPerson>) : PeopleFacts

    /** The background index hasn't reached this photo yet. */
    data class NotIndexed(val understood: Int, val total: Int) : PeopleFacts

    data object GroupingOff : PeopleFacts

    /** Part of the file is missing. */
    data object Unanalysable : PeopleFacts

    /** Remote item; analysis waits for the original. */
    data object AwaitingOriginal : PeopleFacts

    data object NoneFound : PeopleFacts

    /** Analysis state not known to this source yet (catalog-only details). */
    data object Pending : PeopleFacts

    /**
     * Not a kind of item Gallery face-scans (a video without indexed frames). The sheet omits the
     * section entirely rather than claiming a scan has not reached it yet.
     */
    data object NotApplicable : PeopleFacts
}

enum class SensitiveKind {
    BookingCode,
    CardNumber,
    Email,
    PhoneNumber,
}

/** Recognised text (OCR). [marks] are substrings that look sensitive. */
@Immutable
data class OcrText(
    val text: String,
    val marks: ImmutableList<String> = persistentListOf(),
    val sensitive: SensitiveKind? = null,
)

/**
 * One word inside a [TextLine]: characters [start] until [end] and its box in the displayed image.
 */
@Immutable
data class TextWordBox(
    val start: Int,
    val end: Int,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val confidence: Float,
)

/** One OCR line with its box in the displayed image (0..1), for on-photo selection. */
@Immutable
data class TextLine(
    val text: String,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val confidence: Float,
    /** Word geometry derived from CTC steps; empty for rows read before it was stored. */
    val words: List<TextWordBox> = emptyList(),
)

enum class CaptureKind {
    Camera,
    Screenshot,
    Generated,
    /** No camera information (messaging copies, downloads, remote previews). */
    Unknown,
}

/** Why [CameraSpec] has no device line (§5.4). */
enum class CameraMissing {
    MessagingApp,
    LoadsWithOriginal,
    /** Local file whose EXIF hasn't been read yet. */
    NotReadYet,
    None,
}

enum class FileFormat(val label: String) {
    Jpeg("JPEG"),
    Heif("HEIF"),
    Avif("AVIF"),
    Png("PNG"),
    WebP("WebP"),
    Dng("DNG (RAW)"),
    RawJpegPair("RAW + JPEG pair"),
}

/** Inputs for the three-line camera spec (§5.4). Unknown terms are null and omitted. */
@Immutable
data class CameraSpec(
    val kind: CaptureKind,
    val device: String? = null,
    val module: String? = null,
    val focal35mm: Int? = null,
    val aperture: Double? = null,
    val exposureSeconds: Double? = null,
    val iso: Int? = null,
    val widthPx: Int,
    val heightPx: Int,
    val sizeBytes: Long,
    val format: FileFormat,
    /** "with Ultra HDR". */
    val formatDetail: String? = null,
    val missing: CameraMissing = CameraMissing.None,
    /** Messaging app for [CameraMissing.MessagingApp]. */
    val app: String? = null,
    /** True when the size/dimensions are provider-reported. */
    val reported: Boolean = false,
)

/** Stored provenance state (docs/research/ai-image-provenance.md §6.1; spec §6). */
enum class AiState {
    AI_VERIFIED,
    AI_EDITED,
    AI_LUMA,
    AI_WATERMARK_USER,
    AI_TAGGED,
    CAMERA_CREDENTIALED,
    SIGNED_UNTRUSTED,
    NO_SIGNALS;

    /** Only positive AI provenance is promoted to the header line (§5.2). */
    val inHeader: Boolean
        get() =
            this == AI_VERIFIED ||
                this == AI_EDITED ||
                this == AI_LUMA ||
                this == AI_WATERMARK_USER ||
                this == AI_TAGGED

    /** States that offer the user-started Google/OpenAI hand-off. */
    val offersCheck: Boolean
        get() = this == AI_TAGGED || this == SIGNED_UNTRUSTED || this == NO_SIGNALS
}

/** Evidence tier (§6). [solid] tiers draw on sand; the rest are outline badges. */
enum class EvidenceTier(val solid: Boolean) {
    Verified(true),
    Recorded(true),
    Tagged(false),
    Unverified(false),
    YouChecked(false),
    Checked(false),
}

/** Facts behind the AI info row. Fields not used by [state] stay null. */
@Immutable
data class AiInfo(
    val state: AiState,
    /** C2PA signer ("OpenAI", "Samsung Electronics", "Google Pixel Camera"). */
    val issuer: String? = null,
    /** Generator or editing tool ("ChatGPT", "Generative Edit", "Lumen Render 4"). */
    val tool: String? = null,
    val signedAt: LocalDateTime? = null,
    /** AI_EDITED: recorded regions. */
    val regions: Int = 0,
    /** AI_LUMA. */
    val provider: String? = null,
    val model: String? = null,
    val requestAt: LocalDateTime? = null,
    val cutouts: Int = 0,
    val providerSignalsFound: Boolean = false,
    /** AI_WATERMARK_USER: service the user checked with, and when. */
    val service: String? = null,
    val userCheckedOn: LocalDate? = null,
    /** AI_TAGGED: metadata field and its value. */
    val field: String? = null,
    val value: String? = null,
    /** CAMERA_CREDENTIALED: the capturing device. */
    val device: String? = null,
    /** Last on-device check. */
    val checkedOn: LocalDate,
    val readerVersion: String,
    /** Trust list month, "Sep 2026". */
    val trustList: String,
    /** False until provenance has been read for this file; the row then says so, never "none". */
    val checked: Boolean = true,
)

@Immutable
data class SimilarFacts(
    val sameMinute: Int,
    val exactCopies: Int,
    /** Folder of the exact copy ("Downloads"). */
    val copiesWhere: String? = null,
)

@Immutable
data class StorageFacts(
    /** Folder display name ("Camera"). */
    val folder: String,
    /** Storage and path ("Internal storage, DCIM/Camera"). */
    val location: String,
    val collections: ImmutableList<String> = persistentListOf(),
    val connected: Boolean = true,
    val hiddenFromAll: Boolean = false,
)

@Immutable data class EditStep(val label: String, val at: LocalDateTime)

@Immutable
data class EditFacts(
    val steps: ImmutableList<EditStep>,
    val editedOn: LocalDate? = null,
    val exportedCopies: Int = 0,
    /** Showing the original; recipe kept. */
    val reverted: Boolean = false,
    /** The file changed outside Gallery; edits are paused until reviewed. */
    val sourceChanged: Boolean = false,
) {
    val edited: Boolean
        get() = steps.isNotEmpty()

    companion object {
        val None = EditFacts(persistentListOf())
    }
}

@Immutable data class LedgerEntry(val key: String, val value: String)

/** Whole-surface banners (§7). */
@Immutable
sealed interface DetailsBanner {
    data class Corrupt(val readBytes: Long, val declaredBytes: Long) : DetailsBanner

    data class SourceNotConnected(val lastSeenDaysAgo: Int) : DetailsBanner

    data class RemoteOnly(val provider: String, val originalBytes: Long) : DetailsBanner
}
