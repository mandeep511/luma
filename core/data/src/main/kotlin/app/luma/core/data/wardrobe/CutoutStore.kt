package app.luma.core.data.wardrobe

import android.content.Context
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.data.util.Clock
import app.luma.core.database.LumaDatabase
import app.luma.core.database.model.CutoutEntity
import app.luma.core.media.image.EncodeFormat
import app.luma.core.media.image.ImageRecoder
import app.luma.core.model.CutoutRef
import app.luma.core.model.MediaId
import app.luma.core.model.NormBox
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * App-private garment cutouts (`filesDir/cutouts/<key>.jpg`): real pixels of the source region,
 * re-encoded without metadata, long edge ≤ [MAX_EDGE]. Masks (segmentation) replace the file and
 * bump the revision later; until then a cutout is the rectangular region. The key is opaque (never
 * a path or a content URI), per [CutoutRef].
 */
@Inject
@SingleIn(AppScope::class)
class CutoutStore(
    private val context: Context,
    private val db: LumaDatabase,
    private val recoder: ImageRecoder,
    private val clock: Clock,
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher,
) {
    private val dao = db.wardrobeDao()

    private val dir: File
        get() = File(context.filesDir, "cutouts").apply { mkdirs() }

    /** Cuts [box] out of [uri]; null when the source cannot be decoded. */
    suspend fun create(mediaId: Long, uri: String, box: NormBox): CutoutRef? =
        withContext(io) {
            val image =
                recoder.recode(uri, box, MAX_EDGE, EncodeFormat.Jpeg, quality = 92)
                    ?: return@withContext null
            val key = "c" + UUID.randomUUID().toString().replace("-", "")
            val tmp = File(dir, "$key.tmp")
            tmp.writeBytes(image.bytes)
            if (!tmp.renameTo(File(dir, "$key.jpg"))) {
                tmp.delete()
                return@withContext null
            }
            val entity =
                CutoutEntity(
                    key = key,
                    revision = 1,
                    width = image.widthPx,
                    height = image.heightPx,
                    mediaId = mediaId,
                    boxLeft = box.left,
                    boxTop = box.top,
                    boxRight = box.right,
                    boxBottom = box.bottom,
                    createdAtMillis = clock.now(),
                )
            dao.upsertCutout(entity)
            entity.toRef()
        }

    /** File for a cutout key, for the image loader (app-private). */
    fun fileOf(key: String): File = File(dir, "$key.jpg")

    companion object {
        const val MAX_EDGE = 1024

        fun CutoutEntity.toRef() =
            CutoutRef(
                key = key,
                revision = revision,
                widthPx = width,
                heightPx = height,
                sourceMediaId = MediaId(mediaId),
                sourceBox = NormBox(boxLeft, boxTop, boxRight, boxBottom),
            )
    }
}
