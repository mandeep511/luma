package app.luma.feature.viewer.details

import app.luma.core.model.AiInfoState
import app.luma.core.model.DateSource
import app.luma.core.model.DetailDateSource
import app.luma.core.model.DetailsAvailability
import app.luma.core.model.EditNode
import app.luma.core.model.Face
import app.luma.core.model.FaceAssignment
import app.luma.core.model.FaceGroupingConsent
import app.luma.core.model.FolderSummary
import app.luma.core.model.MediaDetails as CatalogDetails
import app.luma.core.model.MediaItem
import app.luma.core.model.MediaKind
import app.luma.core.model.MissingReason
import app.luma.core.model.ObjectLabel
import app.luma.core.model.Person
import app.luma.core.model.PersonId
import app.luma.core.model.Provenance
import app.luma.core.model.ProvenanceTier
import app.luma.core.model.RecipeState
import app.luma.core.model.RecipeStatus
import app.luma.core.model.RecipeVersion
import app.luma.core.model.SignalKind
import app.luma.core.model.SpaceCoverage
import app.luma.core.model.WatermarkService
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

/**
 * Everything the story sheet is built from for one item, as the repositories reported it. A plain
 * holder so [storyDetails] stays a pure function (unit tested without Android or coroutines).
 */
internal class DetailsInputs(
    val item: MediaItem,
    val details: CatalogDetails,
    /** Null until the provenance flow emits (the AI row reads "Not checked yet"). */
    val provenance: Provenance?,
    val consent: FaceGroupingConsent,
    val faces: List<Face>,
    /** The people referenced by [faces], by id. */
    val people: Map<PersonId, Person>,
    /**
     * Face-space coverage. This is the People scan, not photo understanding: never label it "photos
     * understood" — that phrase belongs to the single canonical Visual coverage used by Search,
     * Settings and the background notification.
     */
    val faceCoverage: SpaceCoverage?,
    val recipe: RecipeState,
    /** Edit history, newest first. */
    val history: List<RecipeVersion>,
    val collectionNames: List<String>,
    val folder: FolderSummary?,
    /** Settings › Sharing › Remove location (default on). */
    val removeLocationDefault: Boolean,
    /** Committed OCR for the current revision, null when never read or empty. */
    val ocrText: String? = null,
    /** Producer version of [ocrText], for an honest "read by" line. */
    val ocrVersion: String? = null,
    /** Committed line geometry, empty when the read predates line storage. */
    val ocrLines: List<app.luma.core.model.OcrLine> = emptyList(),
    /** Detected labels for the current revision, best confidence first. */
    val objects: List<ObjectLabel> = emptyList(),
)

/**
 * Maps repository facts to the sheet's model. [zone] is only used to turn an epoch without a
 * recorded offset back into the wall-clock time the camera wrote (MediaStore derived the epoch in
 * the device zone); the zone itself is never shown in that case. [now] drives "2 days ago".
 */
internal fun storyDetails(input: DetailsInputs, zone: ZoneId, now: Instant): MediaDetails {
    val d = input.details
    val file = d.file
    val path = file.relativePath ?: input.item.relativePath.orEmpty()
    val name = file.displayName
    val copy = DetailsCopy()
    val provenance = input.provenance
    val generated = provenance?.takeIf { it.state == AiInfoState.AI_LUMA }?.generated
    val origin =
        when {
            generated != null ->
                StoryOrigin.Generated(
                    previewName =
                        name.substringBeforeLast('.').replace('-', ' ').trim().replaceFirstChar {
                            it.titlecase(Locale.ROOT)
                        },
                    sourceItemCount = generated.sourceItems.size,
                )
            d.availability == DetailsAvailability.RemotePreview ->
                StoryOrigin.Cloud(file.sourceLabel, path.trimEnd('/').substringAfterLast('/'))
            d.cameraMissing == MissingReason.Screenshot ->
                StoryOrigin.Screenshot(d.screenshotAppLabel ?: screenshotLabel(name))
            d.cameraMissing == MissingReason.StrippedByMessagingApp ->
                (originOf(path, name) as? StoryOrigin.Messaging) ?: StoryOrigin.Messaging("The app")
            d.cameraMissing == MissingReason.Download -> StoryOrigin.Download
            else -> originOf(path, name)
        }
    val format = formatOf(file.mimeType, name, file.formatLabel)
    val reported = d.availability == DetailsAvailability.RemotePreview

    val camera = d.camera
    val captureKind =
        when {
            generated != null -> CaptureKind.Generated
            origin is StoryOrigin.Screenshot -> CaptureKind.Screenshot
            camera != null && (camera.model != null || camera.make != null) -> CaptureKind.Camera
            else -> CaptureKind.Unknown
        }
    val messagingApp = (origin as? StoryOrigin.Messaging)?.app
    val spec =
        CameraSpec(
            kind = captureKind,
            device =
                if (generated != null) generated.feature.name.splitCamel()
                else camera?.let { deviceName(it.make, it.model) },
            module =
                if (generated != null) "${generated.providerName} with ${generated.model}"
                else camera?.module,
            focal35mm = camera?.focalLength35mm,
            aperture = camera?.fNumber?.toDouble(),
            exposureSeconds = camera?.exposureSeconds,
            iso = camera?.iso,
            widthPx = file.widthPx,
            heightPx = file.heightPx,
            sizeBytes = file.sizeBytes,
            format = format,
            formatDetail = if (file.ultraHdr) "with Ultra HDR" else null,
            missing =
                when {
                    captureKind != CaptureKind.Unknown -> CameraMissing.None
                    messagingApp != null -> CameraMissing.MessagingApp
                    d.cameraMissing == MissingReason.NeedsOriginal ->
                        CameraMissing.LoadsWithOriginal
                    !d.metadataLoaded -> CameraMissing.NotReadYet
                    else -> CameraMissing.None
                },
            app = messagingApp,
            reported = reported,
        )

    val location = d.location
    val place = location?.let { l ->
        val parts = l.placeName?.split(',', limit = 2)
        val placeName = parts?.getOrNull(0)?.trim()?.takeIf { it.isNotEmpty() }
        PlaceFacts(
            name = placeName ?: shortCoordinates(l.latitude, l.longitude),
            region = parts?.getOrNull(1)?.trim().orEmpty(),
            feature = placeName?.let(::featureOf) ?: PlaceFeature.Other,
            latitude = l.latitude,
            longitude = l.longitude,
            accuracyMeters = l.accuracyMeters?.roundToInt(),
            fromCamera = !l.userSet,
            removeFromSharedCopies = l.stripOnShareOverride ?: input.removeLocationDefault,
            named = placeName != null,
        )
    }
    val noLocation =
        when {
            place != null || generated != null || !d.metadataLoaded -> NoLocationReason.None
            else ->
                when (d.locationMissing) {
                    MissingReason.Screenshot -> NoLocationReason.Screenshot
                    MissingReason.StrippedByMessagingApp -> NoLocationReason.MessagingApp
                    MissingReason.NeedsOriginal -> NoLocationReason.LoadsWithOriginal
                    MissingReason.Corrupt -> NoLocationReason.UnreadablePart
                    MissingReason.SourceUnavailable -> NoLocationReason.None
                    MissingReason.Download,
                    MissingReason.NotRecorded,
                    null ->
                        if (origin is StoryOrigin.Screenshot) NoLocationReason.Screenshot
                        else NoLocationReason.NotInFile
                }
        }

    val folderLabel =
        input.folder?.let { it.customLabel ?: it.folder.displayName }
            ?: path.trimEnd('/').substringAfterLast('/').ifEmpty { file.sourceLabel }
    val sourceLabel = input.folder?.sourceLabel ?: file.sourceLabel
    val offline =
        d.availability == DetailsAvailability.CachedOffline || input.folder?.available == false
    val storage =
        StorageFacts(
            folder = folderLabel,
            location =
                buildString {
                    append(sourceLabel)
                    if (offline) append(" (not connected)")
                    val p = path.trimEnd('/')
                    if (p.isNotEmpty()) append(", ").append(p)
                },
            collections = input.collectionNames.toImmutableList(),
            connected = !offline,
            hiddenFromAll = input.folder?.excluded == true,
        )

    val banner =
        when {
            file.truncatedReadableBytes != null ->
                DetailsBanner.Corrupt(file.truncatedReadableBytes!!, file.sizeBytes)
            offline ->
                DetailsBanner.SourceNotConnected(
                    input.folder?.lastSeenMillis?.let { daysBetween(it, now) } ?: 0
                )
            reported -> DetailsBanner.RemoteOnly(file.sourceLabel, file.sizeBytes)
            else -> null
        }

    return MediaDetails(
        origin = origin,
        date = detailsDate(d, zone, copy),
        place = place,
        noLocation = noLocation,
        people = peopleFacts(input, d),
        things = input.objects.map { sentenceCase(it.label) }.distinct().toImmutableList(),
        text = input.ocrText?.let(::ocrTextFacts),
        textLines =
            input.ocrLines
                .map { line ->
                    TextLine(
                        text = line.text,
                        left = line.box.left,
                        top = line.box.top,
                        right = line.box.right,
                        bottom = line.box.bottom,
                        confidence = line.confidence,
                        words =
                            line.words.map { word ->
                                TextWordBox(
                                    start = word.start,
                                    end = word.end,
                                    left = word.box.left,
                                    top = word.box.top,
                                    right = word.box.right,
                                    bottom = word.box.bottom,
                                    confidence = word.confidence,
                                )
                            },
                    )
                }
                .toImmutableList(),
        camera = spec,
        ai = aiInfo(provenance, zone, now),
        storage = storage,
        edits = editFacts(input.recipe, input.history, zone),
        ledger = ledger(d, path, format, copy),
        banner = banner,
    )
}

// ---------------- date ----------------

private fun detailsDate(d: CatalogDetails, zone: ZoneId, copy: DetailsCopy): DetailsDate? {
    val date = d.date
    val millis = date.millis ?: return null
    val source =
        when (date.source) {
            DetailDateSource.ExifWithOffset,
            DetailDateSource.Exif -> DateSourceKind.CameraClock
            DetailDateSource.C2pa -> DateSourceKind.ContentCredentials
            DetailDateSource.GalleryRecord -> DateSourceKind.GalleryRecord
            DetailDateSource.FileMetadata -> DateSourceKind.FileMetadata
            DetailDateSource.FileName -> DateSourceKind.FileName
            DetailDateSource.ProviderReported -> DateSourceKind.Provider
            DetailDateSource.Added -> DateSourceKind.Added
            DetailDateSource.UserOverride -> DateSourceKind.UserOverride
            DetailDateSource.Unknown -> return null
        }
    val offset = date.utcOffsetSeconds?.let { ZoneOffset.ofTotalSeconds(it) }
    val at = wallClock(millis, offset, zone)
    val label =
        when (copy.tag(DetailsDate(source, at.toLocalDate(), null))) {
            DateTag.Taken -> "Taken"
            DateTag.Created -> "Created"
            DateTag.Added -> "Added"
            else -> "Date"
        }
    val rows = ArrayList<LedgerEntry>(6)
    rows +=
        LedgerEntry(
            label,
            if (date.hasTime) ledgerTime(at, copy) else copy.shortDate(at.toLocalDate()),
        )
    if (
        source != DateSourceKind.CameraClock &&
            source != DateSourceKind.FileMetadata &&
            source != DateSourceKind.ContentCredentials &&
            source != DateSourceKind.GalleryRecord
    )
        rows += LedgerEntry("Taken", "Not in the file")
    rows += LedgerEntry("Source", sourceLine(source, date.fieldName, date.providerLabel))
    if (source == DateSourceKind.CameraClock)
        rows +=
            LedgerEntry(
                "Time zone",
                offset?.let { "${copy.utc(it)}, recorded by the camera" } ?: "Not recorded",
            )
    rows += LedgerEntry("Added", ledgerShort(wallClock(date.addedMillis, null, zone), copy))
    rows += LedgerEntry("Modified", ledgerShort(wallClock(date.modifiedMillis, null, zone), copy))
    return DetailsDate(
        source = source,
        date = at.toLocalDate(),
        time = if (date.hasTime) at.toLocalTime() else null,
        offset = offset,
        formatName =
            if (source == DateSourceKind.FileName) d.file.formatLabel.substringBefore(' ')
            else null,
        provider = date.providerLabel,
        setOn = date.overriddenAtMillis?.let { wallClock(it, null, zone).toLocalDate() },
        originalText = date.originalMillis?.let { ledgerTime(wallClock(it, null, zone), copy) },
        rows = rows.toImmutableList(),
    )
}

private fun sourceLine(source: DateSourceKind, field: String?, provider: String?): String {
    val base =
        when (source) {
            DateSourceKind.CameraClock -> "Camera clock"
            DateSourceKind.ContentCredentials -> "Content Credentials"
            DateSourceKind.GalleryRecord -> "Gallery's own record"
            DateSourceKind.FileMetadata -> "File metadata"
            DateSourceKind.FileName -> "File name"
            DateSourceKind.Provider -> "Reported by ${provider ?: "the provider"}"
            DateSourceKind.Added -> "Date added to this phone (MediaStore)"
            DateSourceKind.FileModified -> "File modified time"
            DateSourceKind.UserOverride -> "Set by you in Gallery"
        }
    return if (field != null && source != DateSourceKind.Added) "$base ($field)" else base
}

private fun wallClock(millis: Long, offset: ZoneOffset?, zone: ZoneId): LocalDateTime =
    LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), offset ?: zone)

private fun ledgerTime(at: LocalDateTime, copy: DetailsCopy): String =
    "${copy.shortDate(at.toLocalDate())}, ${copy.clock(at.toLocalTime())}"

private fun ledgerShort(at: LocalDateTime, copy: DetailsCopy): String = ledgerTime(at, copy)

// ---------------- people ----------------

private fun peopleFacts(input: DetailsInputs, d: CatalogDetails): PeopleFacts {
    val visible =
        input.faces.filter {
            it.assignment != FaceAssignment.NotAFace && it.assignment != FaceAssignment.Stranger
        }
    // Videos are not face-scanned (the People pass reads stills). Without indexed frames there is
    // no People section, rather than a coverage panel about photos.
    if (visible.isEmpty() && input.item.kind == MediaKind.Video) return PeopleFacts.NotApplicable
    if (input.consent != FaceGroupingConsent.Granted) return PeopleFacts.GroupingOff
    if (visible.isNotEmpty()) {
        return PeopleFacts.Found(
            visible
                .map { f ->
                    val person = f.personId?.let { input.people[it] }
                    DetailsPerson(
                        id = "face-${f.id.value}",
                        name = person?.name,
                        kind =
                            when {
                                f.assignment == FaceAssignment.ManualTag -> PersonKind.Manual
                                person?.name != null -> PersonKind.Named
                                else -> PersonKind.Unnamed
                            },
                        face = FaceRegion(f.box.left, f.box.top, f.box.right, f.box.bottom),
                        faceId = f.id.value,
                        personId = f.personId?.value,
                        photoCount = person?.photoCount,
                    )
                }
                .toImmutableList()
        )
    }
    return when (d.availability) {
        DetailsAvailability.Partial -> PeopleFacts.Unanalysable
        DetailsAvailability.RemotePreview -> PeopleFacts.AwaitingOriginal
        else -> {
            val cov = input.faceCoverage
            when {
                cov == null -> PeopleFacts.Pending
                cov.complete -> PeopleFacts.NoneFound
                else -> PeopleFacts.NotIndexed(cov.done, cov.total)
            }
        }
    }
}

// ---------------- AI info ----------------

private fun aiInfo(p: Provenance?, zone: ZoneId, now: Instant): AiInfo {
    val today = LocalDateTime.ofInstant(now, zone).toLocalDate()
    if (p == null || p.checkedAtMillis == null)
        return AiInfo(
            state = AiState.NO_SIGNALS,
            checkedOn = today,
            readerVersion = "",
            trustList = "",
            checked = false,
        )
    val c2pa = p.signals.firstOrNull { it.kind == SignalKind.C2pa && it.present }
    val tagged = p.signals.firstOrNull { it.present && it.tier == ProvenanceTier.Tagged }
    val tool =
        p.signals.firstOrNull { it.present && it.kind == SignalKind.C2paAction }?.value
            ?: p.signals.firstOrNull { it.present && it.kind == SignalKind.ExifSoftware }?.value
    val gen = p.generated
    val check = p.userCheck
    return AiInfo(
        state =
            when (p.state) {
                AiInfoState.AI_LUMA -> AiState.AI_LUMA
                AiInfoState.AI_VERIFIED -> AiState.AI_VERIFIED
                AiInfoState.AI_EDITED -> AiState.AI_EDITED
                AiInfoState.AI_WATERMARK_USER -> AiState.AI_WATERMARK_USER
                AiInfoState.AI_TAGGED -> AiState.AI_TAGGED
                AiInfoState.CAMERA_CREDENTIALED -> AiState.CAMERA_CREDENTIALED
                AiInfoState.SIGNED_UNTRUSTED -> AiState.SIGNED_UNTRUSTED
                // TODO(classifier): the opt-in estimate has no row copy yet; it never outranks
                //  "No AI information found", so it shows as that until the copy lands.
                AiInfoState.LIKELY_AI_CLASSIFIER,
                AiInfoState.NO_SIGNALS -> AiState.NO_SIGNALS
            },
        issuer = c2pa?.issuer,
        tool = tool,
        regions = p.signals.count { it.present && it.kind == SignalKind.C2paAction },
        provider = gen?.providerName,
        model = gen?.model,
        requestAt =
            gen?.let { LocalDateTime.ofInstant(Instant.ofEpochMilli(it.createdAtMillis), zone) },
        cutouts = gen?.sourceItems?.size ?: 0,
        providerSignalsFound = gen?.providerSignalsFound == true,
        service =
            check?.let {
                when (it.service) {
                    WatermarkService.Google -> "Google"
                    WatermarkService.OpenAI -> "OpenAI"
                }
            },
        userCheckedOn =
            check?.let {
                LocalDateTime.ofInstant(Instant.ofEpochMilli(it.checkedAtMillis), zone)
                    .toLocalDate()
            },
        field = tagged?.field,
        value = tagged?.value,
        device = if (p.state == AiInfoState.CAMERA_CREDENTIALED) c2pa?.issuer else null,
        checkedOn =
            LocalDateTime.ofInstant(Instant.ofEpochMilli(p.checkedAtMillis!!), zone).toLocalDate(),
        readerVersion = p.readerVersion.orEmpty(),
        trustList = p.trustListVersion.orEmpty(),
        checked = true,
    )
}

// ---------------- edits ----------------

private fun editFacts(state: RecipeState, history: List<RecipeVersion>, zone: ZoneId): EditFacts {
    if (state.status == RecipeStatus.None && history.isEmpty()) return EditFacts.None
    val version = history.firstOrNull { it.active } ?: history.firstOrNull()
    val at =
        LocalDateTime.ofInstant(
            Instant.ofEpochMilli(version?.savedAtMillis ?: state.editedAtMillis ?: 0L),
            zone,
        )
    val steps =
        version?.recipe?.nodes.orEmpty().mapNotNull { stepLabel(it) }.map { EditStep(it, at) }
    return EditFacts(
        steps = steps.toImmutableList(),
        editedOn =
            state.editedAtMillis?.let {
                LocalDateTime.ofInstant(Instant.ofEpochMilli(it), zone).toLocalDate()
            } ?: at.toLocalDate(),
        reverted = state.status == RecipeStatus.Reverted,
        sourceChanged = state.status == RecipeStatus.SourceChanged,
    )
}

/** Plain step names; values in the UI's -100..100 scale. Neutral nodes never reach the recipe. */
internal fun stepLabel(node: EditNode): String? =
    when (node) {
        is EditNode.Rotate ->
            when (node.quarterTurns and 3) {
                0 -> null
                1 -> "Rotate 90°"
                2 -> "Rotate 180°"
                else -> "Rotate 270°"
            }
        is EditNode.Flip -> if (node.horizontal) "Flip horizontally" else "Flip vertically"
        is EditNode.Straighten -> "Straighten ${signed1(node.degrees)}°"
        is EditNode.Crop -> "Crop"
        is EditNode.Adjust ->
            "${node.param.name.splitCamel()} ${signedInt((node.value * 100f).roundToInt())}"
        is EditNode.Unsupported -> "Edit from a newer Gallery (${node.op})"
    }

private fun signedInt(v: Int): String = if (v > 0) "+$v" else if (v < 0) "−${abs(v)}" else "0"

private fun signed1(v: Float): String {
    val r = (abs(v) * 10f).roundToInt()
    val text = "${r / 10}.${r % 10}"
    return if (v < 0f) "−$text" else "+$text"
}

/** COCO labels are lowercase ("traffic light"); the sheet's chips read as sentences. */
internal fun sentenceCase(label: String): String {
    val trimmed = label.trim()
    if (trimmed.isEmpty()) return trimmed
    return trimmed.replaceFirstChar { it.titlecase(Locale.ROOT) }
}

private fun String.splitCamel(): String =
    replace(Regex("(?<=[a-z])(?=[A-Z])"), " ").lowercase(Locale.ROOT).replaceFirstChar {
        it.titlecase(Locale.ROOT)
    }

// ---------------- ledger ----------------

private fun ledger(
    d: CatalogDetails,
    path: String,
    format: FileFormat,
    copy: DetailsCopy,
): ImmutableList<LedgerEntry> {
    val f = d.file
    val c = d.camera
    val rows = ArrayList<LedgerEntry>(16)
    rows += LedgerEntry("Name", f.displayName)
    rows +=
        LedgerEntry(
            "Format",
            if (f.ultraHdr) "${f.formatLabel} with Ultra HDR gain map"
            else f.formatLabel.ifEmpty { format.label },
        )
    rows +=
        LedgerEntry(
            "Size",
            "${copy.fileSize(f.sizeBytes)} (${String.format(Locale.UK, "%,d", f.sizeBytes)} bytes)",
        )
    rows +=
        LedgerEntry(
            "Resolution",
            "${copy.dimensions(f.widthPx, f.heightPx)} (${copy.megapixels(f.widthPx, f.heightPx)})",
        )
    f.colorSpace?.let { rows += LedgerEntry("Colour", it) }
    if (f.motionPhoto) rows += LedgerEntry("Motion photo", "Yes")
    f.durationMillis?.let { rows += LedgerEntry("Duration", "${it / 1000} s") }
    if (c != null) {
        deviceName(c.make, c.model)?.let {
            rows +=
                LedgerEntry("Camera", listOfNotNull(c.make, c.model).distinct().joinToString(" "))
        }
        val lens =
            listOfNotNull(
                    c.module?.replaceFirstChar { it.titlecase(Locale.ROOT) },
                    c.focalLengthMm?.let { mm ->
                        "${trim1(mm)} mm" + (c.focalLength35mm?.let { " ($it mm equiv.)" } ?: "")
                    },
                )
                .joinToString(", ")
        if (lens.isNotEmpty()) rows += LedgerEntry("Lens", c.lens ?: lens)
        c.fNumber?.let { rows += LedgerEntry("Aperture", "ƒ/${trim2(it)}") }
        c.exposureSeconds?.let { rows += LedgerEntry("Shutter", copy.shutter(it)) }
        c.iso?.let { rows += LedgerEntry("ISO", it.toString()) }
        c.exposureBias?.let { rows += LedgerEntry("Exposure", "${trim1(it)} EV") }
        c.flashFired?.let { rows += LedgerEntry("Flash", if (it) "Fired" else "Off, didn't fire") }
        c.whiteBalance?.let { rows += LedgerEntry("White balance", it) }
        c.software?.let { rows += LedgerEntry("Software", it) }
    } else if (d.metadataLoaded) {
        rows +=
            LedgerEntry(
                "Camera",
                if (d.cameraMissing == MissingReason.Screenshot) "None (screen capture)"
                else "Unknown",
            )
    }
    if (f.orientationDegrees != 0)
        rows += LedgerEntry("Orientation", "Stored rotated, shown turned ${f.orientationDegrees}°")
    rows += LedgerEntry("Path", path + f.displayName)
    return rows.toImmutableList()
}

private fun trim1(v: Float): String =
    if (v == v.roundToInt().toFloat()) v.roundToInt().toString()
    else String.format(Locale.UK, "%.1f", v)

private fun trim2(v: Float): String = String.format(Locale.UK, "%.2f", v).trimEnd('0').trimEnd('.')

private fun deviceName(make: String?, model: String?): String? =
    when {
        model == null -> make
        make == null -> model
        // "Google" + "Pixel 9" reads "Pixel 9"; models that repeat the make keep it once.
        model.startsWith(make, ignoreCase = true) -> model
        make.equals("Google", ignoreCase = true) -> model
        else -> "$make $model"
    }

private fun shortCoordinates(lat: Double, lng: Double): String =
    String.format(Locale.UK, "%.4f°, %.4f°", lat, lng)

private fun featureOf(name: String): PlaceFeature {
    val n = name.lowercase(Locale.ROOT)
    return when {
        "beach" in n -> PlaceFeature.Beach
        "island" in n -> PlaceFeature.Island
        n.endsWith(" street") || n.endsWith(" road") || n.endsWith(" avenue") -> PlaceFeature.Street
        else -> PlaceFeature.City
    }
}

private fun daysBetween(millis: Long, now: Instant): Int =
    ChronoUnit.DAYS.between(Instant.ofEpochMilli(millis), now).toInt().coerceAtLeast(0)

private fun screenshotLabel(name: String): String? =
    name.substringBeforeLast('.').split('_').drop(1).lastOrNull { part ->
        part.any { it.isLetter() }
    }

// ---------------- catalog-only fallback ----------------

/**
 * Details from the catalog row alone (previews, and the instant before the repository's first
 * emission). Everything the catalog doesn't know degrades honestly (§5): no camera line beyond
 * "appear once Gallery reads the file", no location claim, people pending, AI "not checked yet".
 */
internal fun catalogDetails(item: MediaItem, zone: ZoneId, today: LocalDate): MediaDetails {
    val path = item.relativePath.orEmpty()
    val name = item.displayName
    val origin = originOf(path, name)
    val format = formatOf(item.mimeType, name)
    val copy = DetailsCopy()
    val date =
        when (item.dateSource) {
            DateSource.Taken,
            DateSource.Exif ->
                local(item.dateTakenMillis ?: item.sortTimeMillis, zone, DateSourceKind.CameraClock)
            DateSource.Added -> local(item.dateAddedMillis, zone, DateSourceKind.Added)
            DateSource.Modified -> local(item.dateModifiedMillis, zone, DateSourceKind.FileModified)
            // Restored from Locked: the gallery's own record is the source, not the provider.
            DateSource.VaultRestore ->
                local(item.sortTimeMillis, zone, DateSourceKind.GalleryRecord)
            DateSource.Unknown -> null
        }
    val screenshot = origin is StoryOrigin.Screenshot
    val messaging = origin as? StoryOrigin.Messaging
    val folder = path.trimEnd('/').substringAfterLast('/').ifEmpty { "Internal storage" }
    return MediaDetails(
        origin = origin,
        date = date,
        place = null,
        noLocation = if (screenshot) NoLocationReason.Screenshot else NoLocationReason.None,
        people =
            when {
                item.kind == MediaKind.Video -> PeopleFacts.NotApplicable
                screenshot -> PeopleFacts.NoneFound
                else -> PeopleFacts.Pending
            },
        camera =
            CameraSpec(
                kind = if (screenshot) CaptureKind.Screenshot else CaptureKind.Unknown,
                widthPx = item.widthPx,
                heightPx = item.heightPx,
                sizeBytes = item.sizeBytes,
                format = format,
                missing =
                    if (messaging != null) CameraMissing.MessagingApp else CameraMissing.NotReadYet,
                app = messaging?.app,
            ),
        ai =
            AiInfo(
                state = AiState.NO_SIGNALS,
                checkedOn = today,
                readerVersion = "",
                trustList = "",
                checked = false,
            ),
        storage =
            StorageFacts(folder = folder, location = "Internal storage, ${path.trimEnd('/')}"),
        ledger =
            persistentListOf(
                LedgerEntry("Name", name),
                LedgerEntry("Format", format.label),
                LedgerEntry("Size", copy.fileSize(item.sizeBytes)),
                LedgerEntry(
                    "Resolution",
                    "${copy.dimensions(item.widthPx, item.heightPx)} (${copy.megapixels(item.widthPx, item.heightPx)})",
                ),
                LedgerEntry("Path", path + name),
            ),
    )
}

private fun local(millis: Long, zone: ZoneId, source: DateSourceKind): DetailsDate {
    val at = LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), zone)
    return DetailsDate(source, at.toLocalDate(), at.toLocalTime())
}

private val MessagingFolders =
    listOf("WhatsApp" to "WhatsApp", "Telegram" to "Telegram", "Signal" to "Signal")

internal fun originOf(path: String, name: String): StoryOrigin {
    val lowerPath = path.lowercase(Locale.ROOT)
    if (lowerPath.contains("screenshots") || name.startsWith("Screenshot", ignoreCase = true)) {
        // Screenshot_20260821-071402_IndiGo.png -> IndiGo
        return StoryOrigin.Screenshot(screenshotLabel(name))
    }
    MessagingFolders.firstOrNull { path.contains(it.first, ignoreCase = true) }
        ?.let {
            return StoryOrigin.Messaging(it.second)
        }
    if (lowerPath.startsWith("download")) return StoryOrigin.Download
    return StoryOrigin.Camera
}

internal fun formatOf(mime: String, name: String, label: String? = null): FileFormat {
    if (label != null && label.startsWith("RAW + JPEG", ignoreCase = true))
        return FileFormat.RawJpegPair
    return when (mime.lowercase(Locale.ROOT)) {
        "image/heic",
        "image/heif" -> FileFormat.Heif
        "image/avif" -> FileFormat.Avif
        "image/png" -> FileFormat.Png
        "image/webp" -> FileFormat.WebP
        "image/x-adobe-dng",
        "image/dng" -> FileFormat.Dng
        else -> if (name.endsWith(".dng", ignoreCase = true)) FileFormat.Dng else FileFormat.Jpeg
    }
}
