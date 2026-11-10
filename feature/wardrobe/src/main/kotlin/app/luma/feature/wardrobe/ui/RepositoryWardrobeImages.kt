package app.luma.feature.wardrobe.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.unit.IntSize
import app.luma.core.data.MediaRepository
import app.luma.core.data.wardrobe.CutoutStore
import app.luma.core.data.wardrobe.EncryptedReferencePhotoStore
import app.luma.core.imageloading.LoadPriority
import app.luma.core.imageloading.ThumbnailKey
import app.luma.core.imageloading.ThumbnailPipeline
import app.luma.core.imageloading.ThumbnailRequest
import app.luma.core.imageloading.ThumbnailResult
import app.luma.core.model.CutoutRef
import app.luma.core.model.MediaId
import app.luma.core.model.ReferencePhoto
import app.luma.core.model.ReferenceSuggestion
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** Visible images only; private decodes are bounded and reference pixels never leave memory. */
@Inject
@SingleIn(AppScope::class)
class RepositoryWardrobeImages(
    private val media: MediaRepository,
    private val pipeline: ThumbnailPipeline,
    private val cutouts: CutoutStore,
    private val references: EncryptedReferencePhotoStore,
    private val context: Context,
) : WardrobeImages {
    private val decodes = Semaphore(2)

    @Composable
    override fun source(id: MediaId?): Painter? {
        id ?: return null
        return image(id) {
            val item = media.item(id) ?: return@image null
            val key = ThumbnailKey(id, item.revision, item.orientationDegrees)
            pipeline.peek(key, EDGE, EDGE)
                ?: when (
                    val result =
                        pipeline.load(
                            ThumbnailRequest(key, item.uri, EDGE, EDGE, LoadPriority.Visible)
                        )
                ) {
                    is ThumbnailResult.Ready -> result.bitmap
                    is ThumbnailResult.Failed -> null
                }
        }
    }

    @Composable override fun suggestion(s: ReferenceSuggestion): Painter? = source(s.mediaId)

    @Composable
    override fun cutout(ref: CutoutRef?, tint: Int?): Painter? {
        ref ?: return null
        return image(ref) {
            if (!SAFE_CUTOUT.matches(ref.key)) null else decode(cutouts.fileOf(ref.key))
        }
    }

    @Composable
    override fun render(imageKey: String?): Painter? {
        imageKey ?: return null
        return image(imageKey) {
            if (!SAFE_RENDER.matches(imageKey)) null else decode(File(context.filesDir, imageKey))
        }
    }

    @Composable
    override fun reference(photo: ReferencePhoto?): Painter? {
        photo ?: return null
        return image(photo.id to photo.revision) {
            decodes.withPermit { references.openThumbnail(photo.id, photo.revision) }
        }
    }

    @Composable
    private fun image(key: Any, load: suspend () -> Bitmap?): Painter {
        val painter = remember(key) { RepositoryImagePainter() }
        LaunchedEffect(painter) { painter.show(load()) }
        DisposableEffect(painter) { onDispose { painter.clear() } }
        return painter
    }

    private suspend fun decode(file: File): Bitmap? = decodes.withPermit {
        withContext(Dispatchers.IO) {
            if (!file.isFile) return@withContext null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > EDGE) sample *= 2
            BitmapFactory.decodeFile(
                file.path,
                BitmapFactory.Options().apply { inSampleSize = sample },
            )
        }
    }

    private companion object {
        const val EDGE = 384
        val SAFE_CUTOUT = Regex("c[a-fA-F0-9]{32}")
        val SAFE_RENDER = Regex("generated/[a-fA-F0-9]+\\.(jpg|jpeg|png|webp)")
    }
}

private class RepositoryImagePainter : Painter() {
    private var image: ImageBitmap? by mutableStateOf(null)

    fun show(value: Bitmap?) {
        image = value?.asImageBitmap()
    }

    fun clear() {
        image = null
    }

    override val intrinsicSize: Size
        get() = image?.let { Size(it.width.toFloat(), it.height.toFloat()) } ?: Size.Unspecified

    override fun DrawScope.onDraw() {
        val pixels = image ?: return
        drawImage(pixels, dstSize = IntSize(size.width.toInt(), size.height.toInt()))
    }
}
