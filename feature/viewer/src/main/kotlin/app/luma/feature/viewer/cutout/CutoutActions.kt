package app.luma.feature.viewer.cutout

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.FileProvider
import app.luma.core.model.MediaItem
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The four file-side cutout verbs. Nothing here runs on the main thread: staging writes and the
 * MediaStore insert are suspend and IO-bound. The original photo is never opened for writing.
 */
object CutoutActions {
    fun stageUri(context: Context, file: File): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.reference", file)

    /** Write the PNG and hand back a shareable content URI, or null when staging failed. */
    suspend fun stage(
        context: Context,
        item: MediaItem,
        bitmap: Bitmap,
    ): File? =
        withContext(Dispatchers.IO) {
            val png = CutoutRender.encodePng(bitmap) ?: return@withContext null
            val file = CutoutStaging.file(context, item, item.revision)
            if (!CutoutStaging.write(file, png)) null
            else {
                CutoutStaging.prune(context, keep = file)
                file
            }
        }

    /** Share sheet with read permission on the staged file only. */
    fun share(context: Context, file: File, chooserTitle: String): Boolean = runCatching {
        val uri = stageUri(context, file)
        val send =
            Intent(Intent.ACTION_SEND)
                .setType("image/png")
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(send, chooserTitle))
        true
    }
        .getOrDefault(false)

    /**
     * **Copy sticker** is real: the staged file is a PNG whose alpha channel is the subject mask,
     * and the clipboard carries that file as an `image/png` URI. Paste targets that honour alpha
     * get a transparent sticker; a target that flattens onto white is making its own rendering
     * choice, not receiving a different image. The system grants read access to the URI in the
     * clip, so the provider's non-exported authority is enough and the cache file may be pruned.
     */
    fun copySticker(context: Context, file: File): Boolean =
        copyFile(context, file, "Cutout sticker")

    /** The bounded-preview fallback for **Copy photo** when the source has no content URI. */
    fun copyPhoto(context: Context, file: File): Boolean = copyFile(context, file, "Photo")

    private fun copyFile(context: Context, file: File, label: String): Boolean = runCatching {
        val uri = stageUri(context, file)
        val clip = ClipData(ClipDescription(label, arrayOf("image/png")), ClipData.Item(uri))
        val manager = context.getSystemService(ClipboardManager::class.java)
        manager?.setPrimaryClip(clip)
        manager != null
    }
        .getOrDefault(false)

    /**
     * **Copy photo** copies the original, full-quality photo as an `image/jpeg`/`image/png` URI. No
     * decode, no mask, no staging: the catalog's content URI is exactly the thing the user meant.
     * False when the source is not a readable content URI, so the caller can fall back to a bounded
     * preview instead of claiming a copy that never happened.
     */
    fun copyPhoto(context: Context, item: MediaItem): Boolean = runCatching {
        val clip = photoClip(item) ?: return@runCatching false
        val manager = context.getSystemService(ClipboardManager::class.java)
        manager?.setPrimaryClip(clip)
        manager != null
    }
        .getOrDefault(false)

    /**
     * The **Copy photo** clip itself, separated so a unit test can prove the URI and MIME without a
     * clipboard service. The MIME is the catalog's, not a guess; the URI is the original.
     */
    fun photoClip(item: MediaItem): ClipData? {
        val uri = Uri.parse(item.uri)
        if (uri.scheme != "content") return null
        val mime = item.mimeType.ifBlank { "image/*" }
        return ClipData(ClipDescription("Photo", arrayOf(mime)), ClipData.Item(uri))
    }

    /**
     * Save a transparent PNG into `Pictures/Luma` as a new MediaStore item. Uses `IS_PENDING` so a
     * failed write never leaves a half-visible row; the original photo is untouched.
     */
    suspend fun saveToPictures(context: Context, bitmap: Bitmap, displayName: String): Boolean =
        withContext(Dispatchers.IO) {
            val resolver = context.contentResolver
            val values =
                ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Luma")
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        put(MediaStore.Images.Media.IS_PENDING, 1)
                    }
                }
            val uri =
                runCatching {
                    resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                }
                    .getOrNull() ?: return@withContext false
            val written = runCatching {
                resolver.openOutputStream(uri)?.use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                } ?: false
            }
                .getOrDefault(false)
            if (!written) {
                runCatching { resolver.delete(uri, null, null) }
                return@withContext false
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val publish = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
                runCatching { resolver.update(uri, publish, null, null) }
            }
            true
        }
}
