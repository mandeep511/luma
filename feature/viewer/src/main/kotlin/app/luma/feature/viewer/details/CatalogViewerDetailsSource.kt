package app.luma.feature.viewer.details

import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.model.DateSource
import app.luma.core.model.MediaItem
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * Real details for library photos, built from the catalog row only. Everything the catalog doesn't
 * know degrades honestly (§5): no camera line beyond "appear once Gallery reads the file", no
 * location claim, people pending, AI "not checked yet". Never sample data.
 *
 * TODO: read EXIF/XMP (androidx.exifinterface), C2PA and the analysis tables here, off [io].
 */
@Inject
@ContributesBinding(AppScope::class)
class CatalogViewerDetailsSource(
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher
) : ViewerDetailsSource {
    override suspend fun details(item: MediaItem): MediaDetails =
        withContext(io) { catalogDetails(item, ZoneId.systemDefault(), LocalDate.now()) }
}

/**
 * Pure mapping from catalog facts. [zone] converts the epoch back to wall-clock time (MediaStore
 * derived the epoch from the camera's local time in the device zone); the zone itself is never
 * shown because the photo's own offset is unknown.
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
            DateSource.Exif -> local(item.dateTakenMillis ?: item.sortTimeMillis, zone, DateSourceKind.CameraClock)
            DateSource.Added -> local(item.dateAddedMillis, zone, DateSourceKind.Added)
            DateSource.Modified -> local(item.dateModifiedMillis, zone, DateSourceKind.FileModified)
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
        people = if (screenshot) PeopleFacts.NoneFound else PeopleFacts.Pending,
        camera =
            CameraSpec(
                kind = if (screenshot) CaptureKind.Screenshot else CaptureKind.Unknown,
                widthPx = item.widthPx,
                heightPx = item.heightPx,
                sizeBytes = item.sizeBytes,
                format = format,
                missing =
                    when {
                        messaging != null -> CameraMissing.MessagingApp
                        else -> CameraMissing.NotReadYet
                    },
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
        storage = StorageFacts(folder = folder, location = "Internal storage, ${path.trimEnd('/')}"),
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

private val MessagingFolders = listOf("WhatsApp" to "WhatsApp", "Telegram" to "Telegram", "Signal" to "Signal")

internal fun originOf(path: String, name: String): StoryOrigin {
    val lowerPath = path.lowercase(Locale.ROOT)
    if (lowerPath.contains("screenshots") || name.startsWith("Screenshot", ignoreCase = true)) {
        // Screenshot_20260821-071402_IndiGo.png -> IndiGo
        val label =
            name.substringBeforeLast('.').split('_').drop(1).lastOrNull { part -> part.any { it.isLetter() } }
        return StoryOrigin.Screenshot(label)
    }
    MessagingFolders.firstOrNull { path.contains(it.first, ignoreCase = true) }?.let {
        return StoryOrigin.Messaging(it.second)
    }
    if (lowerPath.startsWith("download")) return StoryOrigin.Download
    return StoryOrigin.Camera
}

internal fun formatOf(mime: String, name: String): FileFormat =
    when (mime.lowercase(Locale.ROOT)) {
        "image/heic",
        "image/heif" -> FileFormat.Heif
        "image/avif" -> FileFormat.Avif
        "image/png" -> FileFormat.Png
        "image/webp" -> FileFormat.WebP
        "image/x-adobe-dng",
        "image/dng" -> FileFormat.Dng
        else -> if (name.endsWith(".dng", ignoreCase = true)) FileFormat.Dng else FileFormat.Jpeg
    }
