package app.luma.feature.viewer.details

import app.luma.core.model.DateSource
import app.luma.core.model.MediaId
import app.luma.core.model.MediaItem
import app.luma.feature.viewer.fake.SampleMedia
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneOffset
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * Everything the details sheet shows for one item: catalog facts, EXIF/XMP, provenance, faces,
 * edits and where it lives. Cold; each emission is a complete snapshot built off the main thread.
 * The first emission comes from the catalog (no file I/O); EXIF and provenance arrive later as at
 * most a couple more emissions. Null means the item is gone or no longer visible: the sheet closes.
 */
fun interface ViewerDetailsSource {
    fun observe(item: MediaItem): Flow<MediaDetails?>
}

/**
 * Deterministic scenarios for previews, screenshot tests and the fake viewer graph. Items in
 * [scenarios] get their own details; anything else gets the hero's details with its own file facts.
 * [latencyMillis] simulates the EXIF/provenance read (§7: skeletons after 120 ms).
 */
class FakeViewerDetailsSource(
    private val scenarios: Map<MediaId, MediaDetails> = DetailsSamples.byId,
    private val latencyMillis: Long = 0L,
) : ViewerDetailsSource {
    override fun observe(item: MediaItem): Flow<MediaDetails?> = flow {
        if (latencyMillis > 0) delay(latencyMillis)
        emit(scenarios[item.id] ?: DetailsSamples.forItem(item))
    }
}

/** Sample details matching the design prototype's scenarios (design/explorations/details). */
object DetailsSamples {
    private val Ist: ZoneOffset = ZoneOffset.ofHoursMinutes(5, 30)
    private val CheckedOn: LocalDate = LocalDate.of(2026, 10, 9)

    private fun checked(state: AiState) =
        AiInfo(state = state, checkedOn = CheckedOn, readerVersion = "1.2", trustList = "Sep 2026")

    private fun local(millis: Long): LocalDateTime =
        LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), Ist)

    // ---------- items ----------

    val heroItem: MediaItem = SampleMedia.hero

    val whatsappItem: MediaItem =
        SampleMedia.photo(
                id = 101,
                width = 1600,
                height = 1200,
                takenMillis = null,
                name = "IMG-20260903-WA0017.jpg",
            )
            .copy(
                relativePath = "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/",
                sizeBytes = 219_140L,
                // 3 Sep 2026 21:14 IST.
                dateAddedMillis = 1_788_450_240_000L,
                dateModifiedMillis = 1_788_450_240_000L,
                sortTimeMillis = 1_788_450_240_000L,
                dateSource = DateSource.Added,
            )

    val screenshotItem: MediaItem =
        SampleMedia.photo(
                id = 102,
                width = 1080,
                height = 2424,
                takenMillis = null,
                name = "Screenshot_20260821-071402_IndiGo.png",
            )
            .copy(
                relativePath = "Pictures/Screenshots/",
                mimeType = "image/png",
                sizeBytes = 626_688L,
            )

    val generatedItem: MediaItem =
        SampleMedia.photo(
                id = 103,
                width = 1024,
                height = 1536,
                takenMillis = null,
                name = "beach-evening-preview-2.png",
            )
            .copy(
                relativePath = "Pictures/Gallery/Previews/",
                mimeType = "image/png",
                sizeBytes = 1_992_004L,
            )

    val aiVerifiedItem: MediaItem =
        SampleMedia.photo(
                id = 104,
                width = 1024,
                height = 1536,
                takenMillis = null,
                name = "dunes_moonrise.png",
            )
            .copy(relativePath = "Download/", mimeType = "image/png", sizeBytes = 2_518_330L)

    val aiTaggedItem: MediaItem =
        SampleMedia.photo(
                id = 105,
                width = 1024,
                height = 1024,
                takenMillis = null,
                name = "lighthouse.jpg",
            )
            .copy(relativePath = "Download/", sizeBytes = 812_300L)

    // ---------- details ----------

    private val heroPeople =
        PeopleFacts.Found(
            persistentListOf(
                DetailsPerson(
                    id = "asha",
                    name = "Asha",
                    kind = PersonKind.Named,
                    face = FaceRegion(0.455f, 0.272f, 0.785f, 0.498f),
                    faceId = 11L,
                    personId = 1L,
                    photoCount = 412,
                ),
                DetailsPerson(id = "u1", name = null, kind = PersonKind.Unnamed, faceId = 12L),
            )
        )

    /** Camera photo on Baga Beach, full metadata, AI NO_SIGNALS (prototype "camera"). */
    val hero: MediaDetails = run {
        val at = local(SampleMedia.HERO_TAKEN_MILLIS)
        MediaDetails(
            origin = StoryOrigin.Camera,
            date =
                DetailsDate(
                    source = DateSourceKind.CameraClock,
                    date = at.toLocalDate(),
                    time = at.toLocalTime(),
                    offset = Ist,
                    zoneName = "India time",
                    rows =
                        persistentListOf(
                            LedgerEntry("Taken", "24 Aug 2026, 6:27:34 pm"),
                            LedgerEntry("Source", "Camera clock (EXIF DateTimeOriginal)"),
                            LedgerEntry("Time zone", "UTC+5:30, recorded by the camera"),
                            LedgerEntry("Added", "24 Aug 2026, 6:28 pm"),
                            LedgerEntry("Modified", "24 Aug 2026, 6:28 pm"),
                        ),
                ),
            place =
                PlaceFacts(
                    name = "Baga Beach",
                    region = "Goa, India",
                    feature = PlaceFeature.Beach,
                    latitude = 15.5553,
                    longitude = 73.7517,
                    accuracyMeters = 12,
                ),
            people = heroPeople,
            things = persistentListOf("Sunset", "Sea", "Palm trees", "Linen shirt", "Sand"),
            camera =
                CameraSpec(
                    kind = CaptureKind.Camera,
                    device = "Pixel 9",
                    module = "main camera",
                    focal35mm = 25,
                    aperture = 1.68,
                    exposureSeconds = 1.0 / 1250,
                    iso = 45,
                    widthPx = heroItem.widthPx,
                    heightPx = heroItem.heightPx,
                    sizeBytes = 3_984_211L,
                    format = FileFormat.Jpeg,
                    formatDetail = "with Ultra HDR",
                ),
            ai = checked(AiState.NO_SIGNALS),
            similar = SimilarFacts(sameMinute = 4, exactCopies = 1, copiesWhere = "Downloads"),
            storage =
                StorageFacts(
                    folder = "Camera",
                    location = "Internal storage, DCIM/Camera",
                    collections = persistentListOf("Goa 2026", "Favourites"),
                ),
            edits =
                EditFacts(
                    steps =
                        persistentListOf(
                            EditStep("Crop to 4:3", LocalDateTime.of(2026, 8, 25, 8, 2)),
                            EditStep("Straighten −1.2°", LocalDateTime.of(2026, 8, 25, 8, 2)),
                            EditStep("Warmth +8", LocalDateTime.of(2026, 8, 25, 8, 4)),
                        ),
                    editedOn = LocalDate.of(2026, 8, 25),
                    exportedCopies = 1,
                ),
            ledger =
                persistentListOf(
                    LedgerEntry("Name", heroItem.displayName),
                    LedgerEntry("Format", "JPEG with Ultra HDR gain map"),
                    LedgerEntry("Size", "3.8 MB (3,984,211 bytes)"),
                    LedgerEntry("Resolution", "3,072 × 4,096 (12.6 MP)"),
                    LedgerEntry("Colour", "Display P3"),
                    LedgerEntry("Camera", "Google Pixel 9"),
                    LedgerEntry("Lens", "Main, 6.9 mm (25 mm equiv.)"),
                    LedgerEntry("Aperture", "ƒ/1.68"),
                    LedgerEntry("Shutter", "1/1250 s"),
                    LedgerEntry("ISO", "45"),
                    LedgerEntry("Exposure", "0 EV, auto"),
                    LedgerEntry("Flash", "Off, didn't fire"),
                    LedgerEntry("White balance", "Auto"),
                    LedgerEntry("Orientation", "Stored landscape, shown rotated 90°"),
                    LedgerEntry("Path", "DCIM/Camera/${heroItem.displayName}"),
                ),
        )
    }

    /** WhatsApp copy: Added date, no camera, no location, not indexed yet. */
    val whatsapp: MediaDetails = run {
        val at = local(whatsappItem.dateAddedMillis)
        MediaDetails(
            origin = StoryOrigin.Messaging("WhatsApp"),
            date =
                DetailsDate(
                    source = DateSourceKind.Added,
                    date = at.toLocalDate(),
                    time = at.toLocalTime(),
                    rows =
                        persistentListOf(
                            LedgerEntry("Added", "3 Sep 2026, 9:14 pm"),
                            LedgerEntry("Taken", "Not in the file"),
                            LedgerEntry("Source", "Date added to this phone (MediaStore)"),
                            LedgerEntry("Modified", "3 Sep 2026, 9:14 pm"),
                        ),
                ),
            place = null,
            noLocation = NoLocationReason.MessagingApp,
            people = PeopleFacts.NotIndexed(understood = 4_200, total = 8_240),
            camera =
                CameraSpec(
                    kind = CaptureKind.Unknown,
                    widthPx = 1600,
                    heightPx = 1200,
                    sizeBytes = whatsappItem.sizeBytes,
                    format = FileFormat.Jpeg,
                    missing = CameraMissing.MessagingApp,
                    app = "WhatsApp",
                ),
            ai = checked(AiState.NO_SIGNALS),
            similar = SimilarFacts(sameMinute = 0, exactCopies = 1, copiesWhere = "Downloads"),
            storage =
                StorageFacts(
                    folder = "WhatsApp Images",
                    location = "Internal storage, Android/media/com.whatsapp/WhatsApp/Media",
                ),
            ledger =
                persistentListOf(
                    LedgerEntry("Name", whatsappItem.displayName),
                    LedgerEntry("Format", "JPEG"),
                    LedgerEntry("Size", "214 KB (219,140 bytes)"),
                    LedgerEntry("Resolution", "1,600 × 1,200 (1.9 MP)"),
                    LedgerEntry("Colour", "sRGB (assumed, no profile)"),
                    LedgerEntry("Camera", "Unknown"),
                    LedgerEntry("Path", "${whatsappItem.relativePath}${whatsappItem.displayName}"),
                ),
        )
    }

    /** Screenshot: date from the file name, OCR text with a booking code. */
    val screenshot: MediaDetails =
        MediaDetails(
            origin = StoryOrigin.Screenshot("IndiGo"),
            date =
                DetailsDate(
                    source = DateSourceKind.FileName,
                    date = LocalDate.of(2026, 8, 21),
                    time = LocalTime.of(7, 14, 2),
                    formatName = "PNG",
                    rows =
                        persistentListOf(
                            LedgerEntry("Date", "21 Aug 2026, 7:14:02 am"),
                            LedgerEntry("Source", "File name Screenshot_20260821-071402"),
                            LedgerEntry("Added", "21 Aug 2026, 7:14 am"),
                        ),
                ),
            place = null,
            noLocation = NoLocationReason.Screenshot,
            people = PeopleFacts.NoneFound,
            things = persistentListOf("Document", "QR code"),
            text =
                OcrText(
                    text = "BLR → GOI · 6E 5312 · Gate 14\nBoarding 07:55 · Seat 14C\nPNR K7QZ2M",
                    marks = persistentListOf("K7QZ2M"),
                    sensitive = SensitiveKind.BookingCode,
                ),
            textLines =
                persistentListOf(
                    TextLine(
                        "BLR → GOI · 6E 5312 · Gate 14",
                        0.08f,
                        0.10f,
                        0.92f,
                        0.16f,
                        0.94f,
                        listOf(
                            TextWordBox(0, 3, 0.08f, 0.18f, 0.10f, 0.16f, 0.96f),
                            TextWordBox(6, 9, 0.20f, 0.30f, 0.10f, 0.16f, 0.95f),
                            TextWordBox(16, 18, 0.38f, 0.44f, 0.10f, 0.16f, 0.93f),
                            TextWordBox(19, 23, 0.46f, 0.56f, 0.10f, 0.16f, 0.92f),
                        ),
                    ),
                    TextLine(
                        "Boarding 07:55 · Seat 14C",
                        0.08f,
                        0.18f,
                        0.84f,
                        0.24f,
                        0.92f,
                        listOf(
                            TextWordBox(0, 8, 0.08f, 0.34f, 0.18f, 0.24f, 0.95f),
                            TextWordBox(9, 14, 0.36f, 0.50f, 0.18f, 0.24f, 0.94f),
                        ),
                    ),
                    TextLine(
                        "PNR K7QZ2M",
                        0.08f,
                        0.26f,
                        0.42f,
                        0.32f,
                        0.90f,
                        listOf(
                            TextWordBox(0, 3, 0.08f, 0.16f, 0.26f, 0.32f, 0.93f),
                            TextWordBox(4, 11, 0.18f, 0.42f, 0.26f, 0.32f, 0.91f),
                        ),
                    ),
                ),
            camera =
                CameraSpec(
                    kind = CaptureKind.Screenshot,
                    widthPx = 1080,
                    heightPx = 2424,
                    sizeBytes = screenshotItem.sizeBytes,
                    format = FileFormat.Png,
                ),
            ai = checked(AiState.NO_SIGNALS),
            storage =
                StorageFacts(
                    folder = "Screenshots",
                    location = "Internal storage, Pictures/Screenshots",
                ),
            ledger =
                persistentListOf(
                    LedgerEntry("Name", screenshotItem.displayName),
                    LedgerEntry("Format", "PNG"),
                    LedgerEntry("Size", "612 KB (626,688 bytes)"),
                    LedgerEntry("Resolution", "1,080 × 2,424 (2.6 MP)"),
                    LedgerEntry("Camera", "None (screen capture)"),
                ),
        )

    /** Gallery studio preview (AI_LUMA). */
    val generated: MediaDetails =
        MediaDetails(
            origin = StoryOrigin.Generated("Beach evening", sourceItemCount = 3),
            date =
                DetailsDate(
                    source = DateSourceKind.GalleryRecord,
                    date = LocalDate.of(2026, 10, 6),
                    time = LocalTime.of(20, 41),
                    rows =
                        persistentListOf(
                            LedgerEntry("Created", "6 Oct 2026, 8:41 pm"),
                            LedgerEntry("Source", "Gallery's own record"),
                        ),
                ),
            place = null,
            people = PeopleFacts.Found(persistentListOf()),
            things = persistentListOf("Linen shirt", "Straight jeans", "Leather sandals"),
            camera =
                CameraSpec(
                    kind = CaptureKind.Generated,
                    device = "Flat-lay preview",
                    module = "OpenRouter with Gemini 3 Pro Image",
                    widthPx = 1024,
                    heightPx = 1536,
                    sizeBytes = generatedItem.sizeBytes,
                    format = FileFormat.Png,
                ),
            ai =
                checked(AiState.AI_LUMA)
                    .copy(
                        provider = "OpenRouter",
                        model = "Gemini 3 Pro Image",
                        requestAt = LocalDateTime.of(2026, 10, 6, 20, 40),
                        cutouts = 3,
                    ),
            storage =
                StorageFacts(
                    folder = "Gallery previews",
                    location = "Internal storage, Pictures/Gallery/Previews",
                    collections = persistentListOf("Outfit: Beach evening"),
                ),
        )

    /** Downloaded image with valid Content Credentials (AI_VERIFIED). */
    val aiVerified: MediaDetails =
        MediaDetails(
            origin = StoryOrigin.Download,
            date =
                DetailsDate(
                    source = DateSourceKind.Added,
                    date = LocalDate.of(2026, 10, 5),
                    time = LocalTime.of(14, 12),
                ),
            place = null,
            noLocation = NoLocationReason.NotInFile,
            people = PeopleFacts.Found(persistentListOf()),
            things = persistentListOf("Desert", "Moon", "Night sky"),
            camera =
                CameraSpec(
                    kind = CaptureKind.Unknown,
                    widthPx = 1024,
                    heightPx = 1536,
                    sizeBytes = aiVerifiedItem.sizeBytes,
                    format = FileFormat.Png,
                ),
            ai =
                checked(AiState.AI_VERIFIED)
                    .copy(
                        issuer = "OpenAI",
                        tool = "ChatGPT",
                        signedAt = LocalDateTime.of(2026, 10, 5, 14, 10),
                    ),
            storage = StorageFacts(folder = "Download", location = "Internal storage, Download"),
        )

    /** Downloaded image labelled AI by unsigned IPTC metadata (AI_TAGGED). */
    val aiTagged: MediaDetails =
        aiVerified.copy(
            things = persistentListOf("Lighthouse", "Sea"),
            camera =
                aiVerified.camera.copy(
                    heightPx = 1024,
                    sizeBytes = aiTaggedItem.sizeBytes,
                    format = FileFormat.Jpeg,
                ),
            ai =
                checked(AiState.AI_TAGGED)
                    .copy(field = "DigitalSourceType", value = "trainedAlgorithmicMedia"),
        )

    /** The hero on an SD card that isn't connected (§7). */
    val sdCard: MediaDetails =
        hero.copy(
            banner = DetailsBanner.SourceNotConnected(lastSeenDaysAgo = 2),
            storage =
                hero.storage.copy(
                    location = "SD card (not connected), DCIM/Camera",
                    connected = false,
                ),
        )

    val byId: Map<MediaId, MediaDetails> =
        mapOf(
            heroItem.id to hero,
            whatsappItem.id to whatsapp,
            screenshotItem.id to screenshot,
            generatedItem.id to generated,
            aiVerifiedItem.id to aiVerified,
            aiTaggedItem.id to aiTagged,
        )

    /** Hero-like details carrying [item]'s own file facts, for library items without a scenario. */
    fun forItem(item: MediaItem): MediaDetails {
        val taken = item.dateTakenMillis?.let(::local)
        return hero.copy(
            date =
                taken?.let {
                    hero.date!!.copy(
                        date = it.toLocalDate(),
                        time = it.toLocalTime(),
                        rows = persistentListOf(),
                    )
                },
            camera =
                hero.camera.copy(
                    widthPx = item.widthPx,
                    heightPx = item.heightPx,
                    sizeBytes = item.sizeBytes,
                ),
            ledger =
                persistentListOf(
                    LedgerEntry("Name", item.displayName),
                    LedgerEntry("Path", "${item.relativePath.orEmpty()}${item.displayName}"),
                ),
        )
    }
}
