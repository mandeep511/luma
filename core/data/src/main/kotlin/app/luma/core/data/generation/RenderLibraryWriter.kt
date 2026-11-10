package app.luma.core.data.generation

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import app.luma.core.data.LibrarySync
import app.luma.core.database.LumaDatabase
import app.luma.core.model.MediaId
import app.luma.core.model.RenderKey
import app.luma.core.model.SourceKind
import dev.zacsweers.metro.Inject
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * "Save" on screen 20: writes the render to MediaStore as a new item. The bytes are written exactly
 * as the provider returned them: Gallery adds no visible mark and no embedded metadata (no C2PA,
 * IPTC or XMP, DG7); provider-embedded signals are left as returned. "Generated in Gallery" lives
 * only in Gallery's database (provenance `AI_LUMA`).
 */
@Inject
class RenderLibraryWriter(
    private val context: Context,
    private val cache: RenderCache,
    private val db: LumaDatabase,
    private val librarySync: LibrarySync,
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher,
) {
    suspend fun save(render: RenderKey): Outcome<MediaId> {
        val bytes = cache.bytes(render) ?: return Outcome.Failure(LumaError.NotFound)
        val mime = cache.mimeType(render) ?: "image/png"
        val storeId =
            withContext(io) {
                val resolver = context.contentResolver
                val values =
                    ContentValues().apply {
                        put(
                            MediaStore.Images.Media.DISPLAY_NAME,
                            "Gallery_preview_${System.currentTimeMillis()}.${RenderCache.extensionOf(mime)}",
                        )
                        put(MediaStore.Images.Media.MIME_TYPE, mime)
                        put(
                            MediaStore.Images.Media.RELATIVE_PATH,
                            Environment.DIRECTORY_PICTURES + "/Gallery",
                        )
                        put(MediaStore.Images.Media.IS_PENDING, 1)
                    }
                val collection =
                    MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                val uri = resolver.insert(collection, values) ?: return@withContext null
                try {
                    resolver.openOutputStream(uri)?.use { it.write(bytes) }
                        ?: throw IOException("No output stream")
                    resolver.update(
                        uri,
                        ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) },
                        null,
                        null,
                    )
                    ContentUris.parseId(uri)
                } catch (e: IOException) {
                    resolver.delete(uri, null, null)
                    null
                }
            } ?: return Outcome.Failure(LumaError.Io("Couldn't save the preview"))
        cache.markSaved(render)
        librarySync.requestSync()
        return catalogIdOf(storeId)?.let { Outcome.Success(it) }
            ?: Outcome.Failure(LumaError.Io("Saved; the library is still updating"))
    }

    /**
     * Waits briefly for the sync pass to catalog the new MediaStore row (key = MediaStore `_ID`).
     */
    private suspend fun catalogIdOf(mediaStoreId: Long): MediaId? {
        val key = mediaStoreId.toString()
        repeat(40) {
            val found =
                withContext(io) {
                    db.sourceDao()
                        .all()
                        .filter { it.kind == SourceKind.MediaStore.ordinal }
                        .firstNotNullOfOrNull { src ->
                            db.mediaDao().existing(src.id, listOf(key)).firstOrNull()
                        }
                }
            if (found != null) return MediaId(found.id)
            delay(250)
        }
        return null
    }
}
