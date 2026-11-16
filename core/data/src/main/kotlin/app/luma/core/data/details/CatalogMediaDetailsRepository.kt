package app.luma.core.data.details

import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import app.luma.core.data.api.MediaDetailsRepository
import app.luma.core.data.util.Clock
import app.luma.core.data.util.UndoRegistry
import app.luma.core.data.util.guarded
import app.luma.core.database.LumaDatabase
import app.luma.core.database.dao.DetailsCatalogRow
import app.luma.core.database.model.MediaMetadataEntity
import app.luma.core.database.model.MediaOverrideEntity
import app.luma.core.media.metadata.MetadataSnapshot
import app.luma.core.media.metadata.MetadataSource
import app.luma.core.model.CameraDetails
import app.luma.core.model.CollectionId
import app.luma.core.model.CommittedText
import app.luma.core.model.DateDetails
import app.luma.core.model.DateSource
import app.luma.core.model.DetailDateSource
import app.luma.core.model.DetailsAvailability
import app.luma.core.model.FileDetails
import app.luma.core.model.LocationDetails
import app.luma.core.model.MediaDetails
import app.luma.core.model.MediaId
import app.luma.core.model.MissingReason
import app.luma.core.model.ObjectLabel
import app.luma.core.model.RecipeState
import app.luma.core.model.RecipeStatus
import app.luma.core.model.SourceAccess
import app.luma.core.model.SourceKind
import app.luma.core.model.UndoToken
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.withContext

/**
 * Details sheet facts. First emission: catalog only (one indexed row read, no file I/O). The EXIF/
 * XMP pass then runs once per item revision on IO and is cached in `media_metadata`, so reopening
 * Details never reads the file again. Later emissions only when the catalog row (revision,
 * overrides, favorite, memberships, edit state) actually changes.
 */
@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class CatalogMediaDetailsRepository(
    private val db: LumaDatabase,
    private val metadata: MetadataSource,
    private val undo: UndoRegistry,
    private val clock: Clock,
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher,
) : MediaDetailsRepository {
    private val dao = db.detailsDao()

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observeDetails(id: MediaId): Flow<MediaDetails?> =
        combine(
                catalogFacts(id),
                observeText(id),
                dao.observeObjects(id.value),
            ) { base, text, objects ->
                base?.copy(
                    // Every query already requires the current media revision; never invent text.
                    ocrText = text?.text?.takeIf { it.isNotBlank() },
                    ocrVersion = text?.version?.takeIf { it.isNotBlank() },
                    ocrLines = text?.lines.orEmpty(),
                    objects =
                        objects.map {
                            ObjectLabel(it.label, it.classId, it.count, it.bestScore)
                        },
                )
            }
            .distinctUntilChanged()
            .flowOn(io)

    override fun observeText(id: MediaId): Flow<CommittedText?> =
        dao.observeOcr(id.value)
            .map { row ->
                row?.let {
                    CommittedText(
                        text = it.text,
                        version = it.version,
                        // Empty input means the producer sent no geometry (legacy row); the
                        // codec's empty output is the same fact and never invents boxes.
                        lines =
                            if (it.lines.isEmpty()) emptyList()
                            else app.luma.core.model.OcrLineCodec.decode(it.lines),
                    )
                }
            }
            .distinctUntilChanged()
            .flowOn(io)

    /**
     * Catalog row + cached EXIF only; text/objects are joined separately (they change less often).
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun catalogFacts(id: MediaId): Flow<MediaDetails?> =
        dao.observeCatalog(id.value).distinctUntilChanged().transformLatest { row ->
            if (row == null || !visible(row)) {
                emit(null)
                return@transformLatest
            }
            val offline = row.sourceAccess >= SourceAccess.Revoked.ordinal
            val generatedAt = dao.generatedFor(row.id)?.createdAtMillis
            val cached = dao.metadata(row.id)
            if (cached != null && (cached.revision == row.revision || offline)) {
                emit(build(row, cached, loaded = true, generatedAt = generatedAt))
                return@transformLatest
            }
            emit(build(row, null, loaded = false, generatedAt = generatedAt))
            if (offline) {
                emit(build(row, null, loaded = true, generatedAt = generatedAt))
                return@transformLatest
            }
            val snapshot = metadata.read(row.uri, row.mimeType, video = row.kind == 1)
            val entity = toEntity(row.id, row.revision, snapshot)
            dao.upsertMetadata(entity)
            emit(build(row, entity, loaded = true, generatedAt = generatedAt))
        }

    override suspend fun setDateOverride(
        id: MediaId,
        millis: Long?,
        utcOffsetSeconds: Int?,
    ): Outcome<UndoToken> =
        editOverride(id) { o, now ->
            o.copy(
                dateMillis = millis,
                dateUtcOffsetSeconds = if (millis == null) null else utcOffsetSeconds,
                dateSetAtMillis = if (millis == null) null else now,
            )
        }

    override suspend fun setLocationOverride(
        id: MediaId,
        latitude: Double?,
        longitude: Double?,
    ): Outcome<UndoToken> =
        editOverride(id) { o, now ->
            val set = latitude != null && longitude != null
            o.copy(
                latitude = if (set) latitude else null,
                longitude = if (set) longitude else null,
                locationSetAtMillis = if (set) now else null,
            )
        }

    override suspend fun setStripLocationOnShare(id: MediaId, strip: Boolean?): Outcome<Unit> =
        withContext(io) {
            guarded {
                val o = dao.override(id.value) ?: emptyOverride(id.value)
                write(o.copy(stripLocationOnShare = strip))
            }
        }

    override suspend fun undo(token: UndoToken): Outcome<Unit> =
        withContext(io) { undo.undo(OWNER, token) }

    private suspend fun editOverride(
        id: MediaId,
        change: (MediaOverrideEntity, Long) -> MediaOverrideEntity,
    ): Outcome<UndoToken> =
        withContext(io) {
            if (db.mediaDao().byId(id.value) == null)
                return@withContext Outcome.Failure(LumaError.NotFound)
            guarded {
                val before = dao.override(id.value)
                write(change(before ?: emptyOverride(id.value), clock.now()))
                undo.register(OWNER) {
                    if (before == null) dao.deleteOverride(id.value) else dao.upsertOverride(before)
                }
            }
        }

    private suspend fun write(o: MediaOverrideEntity) {
        val empty = o.dateMillis == null && o.latitude == null && o.stripLocationOnShare == null
        if (empty) dao.deleteOverride(o.mediaId) else dao.upsertOverride(o)
    }

    private fun emptyOverride(id: Long) =
        MediaOverrideEntity(id, null, null, null, null, null, null, null)

    /** Out-of-scope items close the sheet; offline sources keep showing what was saved. */
    private fun visible(row: DetailsCatalogRow): Boolean =
        row.accessible == 1 || row.sourceAccess >= SourceAccess.Revoked.ordinal

    private fun toEntity(id: Long, revision: Long, s: MetadataSnapshot?): MediaMetadataEntity =
        MediaMetadataEntity(
            mediaId = id,
            revision = revision,
            readAtMillis = clock.now(),
            ok = s != null,
            make = s?.make,
            model = s?.model,
            lens = s?.lens,
            focalLengthMm = s?.focalLengthMm,
            focalLength35mm = s?.focalLength35mm,
            fNumber = s?.fNumber,
            exposureSeconds = s?.exposureSeconds,
            iso = s?.iso,
            bias = s?.exposureBias,
            flash = s?.flashFired,
            whiteBalance = s?.whiteBalance,
            software = s?.software,
            takenMillis = s?.takenMillis,
            takenHasOffset = s?.takenHasOffset ?: false,
            utcOffsetSeconds = s?.utcOffsetSeconds,
            fileMetadataMillis = s?.fileMetadataMillis,
            latitude = s?.latitude,
            longitude = s?.longitude,
            altitude = s?.altitudeMeters,
            accuracy = s?.accuracyMeters,
            colorSpace = s?.colorSpace,
            ultraHdr = s?.ultraHdr ?: false,
            motionPhoto = s?.motionPhoto ?: false,
            hasExif = s?.hasExif ?: false,
            truncatedReadableBytes = s?.truncatedReadableBytes,
            // TODO: offline gazetteer (viewer-details.md §5.5); never Android Geocoder.
            placeName = null,
        )

    internal fun build(
        row: DetailsCatalogRow,
        meta: MediaMetadataEntity?,
        loaded: Boolean,
        generatedAt: Long?,
    ): MediaDetails {
        val offline = row.sourceAccess >= SourceAccess.Revoked.ordinal
        val video = row.kind == 1
        val path = row.relativePath.orEmpty()
        val screenshot = isScreenshot(row.displayName, path)
        val missing = {
            if (offline) MissingReason.SourceUnavailable
            else missingReason(row.displayName, path, meta)
        }
        val camera = meta?.let(::camera)
        val location = location(row, meta)
        return MediaDetails(
            mediaId = MediaId(row.id),
            revision = row.revision,
            availability =
                when {
                    offline -> DetailsAvailability.CachedOffline
                    meta != null && (!meta.ok || meta.truncatedReadableBytes != null) ->
                        DetailsAvailability.Partial
                    else -> DetailsAvailability.Full
                },
            metadataLoaded = loaded,
            date = date(row, meta, generatedAt),
            file =
                FileDetails(
                    displayName = row.displayName,
                    mimeType = row.mimeType,
                    formatLabel = formatLabel(row.mimeType, meta?.ultraHdr == true),
                    sizeBytes = row.sizeBytes,
                    widthPx = row.widthPx,
                    heightPx = row.heightPx,
                    orientationDegrees = row.orientationDegrees,
                    colorSpace = meta?.colorSpace,
                    ultraHdr = meta?.ultraHdr == true,
                    motionPhoto = meta?.motionPhoto == true,
                    durationMillis = if (video) row.durationMillis else null,
                    relativePath = row.relativePath,
                    sourceLabel = row.sourceLabel,
                    truncatedReadableBytes = meta?.truncatedReadableBytes,
                ),
            camera = camera,
            cameraMissing =
                if (loaded && camera == null)
                    (if (screenshot) MissingReason.Screenshot else missing())
                else null,
            location = location,
            locationMissing =
                if (loaded && location == null)
                    (if (screenshot) MissingReason.Screenshot else missing())
                else null,
            collections =
                row.collections
                    ?.split(',')
                    ?.mapNotNull { it.trim().toLongOrNull()?.let(::CollectionId) }
                    .orEmpty(),
            favorite = row.favorite,
            recipeState = recipeState(row),
            screenshotAppLabel = if (screenshot) screenshotApp(row.displayName) else null,
        )
    }

    private fun date(
        row: DetailsCatalogRow,
        meta: MediaMetadataEntity?,
        generatedAt: Long?,
    ): DateDetails {
        val natural = naturalDate(row, meta, generatedAt)
        val overrideAt = row.overrideDateSetAt
        val overrideMillis = row.overrideDateMillis
        if (overrideMillis != null && overrideAt != null) {
            return natural.copy(
                millis = overrideMillis,
                source = DetailDateSource.UserOverride,
                utcOffsetSeconds = row.overrideDateOffset,
                hasTime = true,
                fieldName = null,
                originalMillis = natural.millis,
                overriddenAtMillis = overrideAt,
            )
        }
        return natural
    }

    /** Precedence per viewer-details.md §5.3 (C2PA timestamps arrive with the C2PA reader). */
    private fun naturalDate(
        row: DetailsCatalogRow,
        meta: MediaMetadataEntity?,
        generatedAt: Long?,
    ): DateDetails {
        fun d(
            millis: Long?,
            source: DetailDateSource,
            offset: Int?,
            hasTime: Boolean,
            field: String?,
            provider: String? = null,
        ) =
            DateDetails(
                millis,
                source,
                offset,
                hasTime,
                field,
                provider,
                null,
                null,
                row.dateAddedMillis,
                row.dateModifiedMillis,
            )
        val taken = meta?.takenMillis
        if (meta != null && taken != null) {
            return if (meta.takenHasOffset)
                d(
                    taken,
                    DetailDateSource.ExifWithOffset,
                    meta.utcOffsetSeconds,
                    true,
                    "EXIF DateTimeOriginal",
                )
            else d(taken, DetailDateSource.Exif, null, true, "EXIF DateTimeOriginal")
        }
        if (generatedAt != null)
            return d(generatedAt, DetailDateSource.GalleryRecord, null, true, null)
        meta?.fileMetadataMillis?.let {
            return d(
                it,
                DetailDateSource.FileMetadata,
                null,
                true,
                if (row.kind == 1) "Video creation_time" else "XMP CreateDate",
            )
        }
        // Before the file is read, the catalog's capture time stands in (MediaStore DATE_TAKEN is
        // the camera clock, so it is shown as Taken without a zone).
        if (
            meta == null &&
                row.dateTakenMillis != null &&
                row.dateSource == DateSource.Taken.ordinal
        ) {
            return d(
                row.dateTakenMillis,
                DetailDateSource.Exif,
                null,
                true,
                "MediaStore DATE_TAKEN",
            )
        }
        // A restored photo's date is the vault snapshot, not whatever the provider re-derived.
        if (row.dateSource == DateSource.VaultRestore.ordinal) {
            return d(
                row.sortTakenMillis,
                DetailDateSource.GalleryRecord,
                null,
                true,
                "Restored from Locked",
            )
        }
        FileNameDates.parse(row.displayName)?.let { (millis, hasTime) ->
            return d(millis, DetailDateSource.FileName, null, hasTime, "File name")
        }
        if (row.sourceKind == SourceKind.SafTree.ordinal) {
            return d(
                row.dateModifiedMillis,
                DetailDateSource.ProviderReported,
                null,
                true,
                "Last modified",
                row.sourceLabel,
            )
        }
        if (row.dateTakenMillis != null)
            return d(
                row.dateTakenMillis,
                DetailDateSource.Exif,
                null,
                true,
                "MediaStore DATE_TAKEN",
            )
        return d(row.dateAddedMillis, DetailDateSource.Added, null, true, "MediaStore DATE_ADDED")
    }

    private fun camera(m: MediaMetadataEntity): CameraDetails? {
        if (
            m.make == null &&
                m.model == null &&
                m.fNumber == null &&
                m.exposureSeconds == null &&
                m.iso == null
        )
            return null
        val lens = m.lens
        val module =
            when {
                lens == null -> null
                lens.contains("ultra", ignoreCase = true) -> "ultrawide"
                lens.contains("tele", ignoreCase = true) -> "telephoto"
                lens.contains("front", ignoreCase = true) -> "front camera"
                else -> null
            }
        return CameraDetails(
            make = m.make,
            model = m.model,
            module = module,
            lens = lens,
            focalLengthMm = m.focalLengthMm,
            focalLength35mm = m.focalLength35mm,
            fNumber = m.fNumber,
            exposureSeconds = m.exposureSeconds,
            iso = m.iso,
            exposureBias = m.bias,
            flashFired = m.flash,
            whiteBalance = m.whiteBalance,
            software = m.software,
        )
    }

    private fun location(row: DetailsCatalogRow, m: MediaMetadataEntity?): LocationDetails? {
        val oLat = row.overrideLatitude
        val oLng = row.overrideLongitude
        if (oLat != null && oLng != null) {
            return LocationDetails(
                oLat,
                oLng,
                null,
                null,
                null,
                userSet = true,
                stripOnShareOverride = row.overrideStripLocation,
            )
        }
        if (m == null) return null
        val lat = m.latitude ?: return null
        val lng = m.longitude ?: return null
        return LocationDetails(
            lat,
            lng,
            m.altitude,
            m.accuracy,
            m.placeName,
            userSet = false,
            stripOnShareOverride = row.overrideStripLocation,
        )
    }

    private fun recipeState(row: DetailsCatalogRow): RecipeState {
        val activeSteps = row.editActiveSteps
        val lastSteps = row.editLastSteps
        val fp =
            EditFingerprint.of(
                row.revision,
                row.sizeBytes,
                row.dateModifiedMillis,
                row.widthPx,
                row.heightPx,
            )
        return when {
            activeSteps != null ->
                RecipeState(
                    if (row.editActiveFingerprint != null && row.editActiveFingerprint != fp)
                        RecipeStatus.SourceChanged
                    else RecipeStatus.Active,
                    activeSteps,
                    row.editActiveAt,
                )
            lastSteps != null -> RecipeState(RecipeStatus.Reverted, lastSteps, row.editLastAt)
            else -> RecipeState.None
        }
    }

    private companion object {
        const val OWNER = "details"

        fun isScreenshot(name: String, path: String): Boolean =
            name.startsWith("Screenshot", ignoreCase = true) ||
                path.contains("Screenshots", ignoreCase = true)

        fun screenshotApp(name: String): String? {
            // Screenshot_20260821-071402_IndiGo.jpg -> IndiGo
            val base = name.substringBeforeLast('.')
            val last = base.substringAfterLast('_', "")
            return last.takeIf {
                it.isNotEmpty() && it.any(Char::isLetter) && !base.endsWith("Screenshot")
            }
        }

        fun missingReason(name: String, path: String, meta: MediaMetadataEntity?): MissingReason =
            when {
                meta != null && (!meta.ok || meta.truncatedReadableBytes != null) ->
                    MissingReason.Corrupt
                MESSAGING.any {
                    path.contains(it, ignoreCase = true) || name.contains(it, ignoreCase = true)
                } -> MissingReason.StrippedByMessagingApp
                path.contains("Download", ignoreCase = true) -> MissingReason.Download
                else -> MissingReason.NotRecorded
            }

        val MESSAGING = listOf("WhatsApp", "Telegram", "Signal", "Messenger", "WA0")

        fun formatLabel(mime: String, ultraHdr: Boolean): String {
            val base =
                when (mime.lowercase()) {
                    "image/jpeg" -> "JPEG"
                    "image/heic",
                    "image/heif" -> "HEIF"
                    "image/avif" -> "AVIF"
                    "image/png" -> "PNG"
                    "image/webp" -> "WebP"
                    "image/gif" -> "GIF"
                    "image/x-adobe-dng",
                    "image/dng" -> "DNG (RAW)"
                    "video/mp4" -> "MP4"
                    "video/quicktime" -> "MOV"
                    "video/webm" -> "WebM"
                    else -> mime.substringAfter('/').uppercase()
                }
            return if (ultraHdr) "$base with Ultra HDR" else base
        }
    }
}

/** Edit fingerprint: the source identity a recipe was authored against. */
object EditFingerprint {
    fun of(revision: Long, size: Long, modified: Long, width: Int, height: Int): String =
        "r$revision-s$size-m$modified-${width}x$height"
}

/**
 * Capture dates in common camera/screenshot file names (`IMG_20260824_183000`,
 * `PXL_20260824_183000123`, `Screenshot_20260821-071402`, `VID-20260824-WA0001`). Interpreted in
 * the device zone, like other zone-less times. Returns (millis, hasTime).
 */
internal object FileNameDates {
    private val withTime =
        Regex("""(?<!\d)(20\d{2}|19\d{2})(\d{2})(\d{2})[_\-T ]?(\d{2})(\d{2})(\d{2})""")
    private val dateOnly = Regex("""(?<!\d)(20\d{2}|19\d{2})[\-_]?(\d{2})[\-_]?(\d{2})(?!\d)""")

    fun parse(name: String, zone: ZoneId = ZoneId.systemDefault()): Pair<Long, Boolean>? {
        withTime.find(name)?.let { m ->
            val v = m.groupValues
            return at(
                    v[1].toInt(),
                    v[2].toInt(),
                    v[3].toInt(),
                    v[4].toInt(),
                    v[5].toInt(),
                    v[6].toInt(),
                    zone,
                )
                ?.let { it to true }
        }
        dateOnly.find(name)?.let { m ->
            val v = m.groupValues
            return at(v[1].toInt(), v[2].toInt(), v[3].toInt(), 12, 0, 0, zone)?.let { it to false }
        }
        return null
    }

    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int, s: Int, zone: ZoneId): Long? =
        try {
            if (mo !in 1..12 || d !in 1..31 || h > 23 || mi > 59 || s > 59) null
            else LocalDateTime.of(y, mo, d, h, mi, s).atZone(zone).toInstant().toEpochMilli()
        } catch (_: java.time.DateTimeException) {
            null
        }
}
