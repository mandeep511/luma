package app.luma.feature.editor.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.model.MediaId
import app.luma.feature.editor.recipe.IntSize2
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Stand-in source until the editor is wired to the catalog: a 4032 × 3024 "photo" (beach sunset,
 * horizon tilted by 2.5° so straightening has something to fix), drawn procedurally at the
 * requested preview size.
 */
@Inject
@ContributesBinding(AppScope::class)
class SyntheticEditorSource(
    @Dispatcher(LumaDispatcher.Default) private val cpu: CoroutineDispatcher
) : EditorSource {
    override suspend fun info(id: MediaId): EditorSourceInfo =
        EditorSourceInfo(
            id = id,
            displayName = "PXL_20260814_183012.jpg",
            width = WIDTH,
            height = HEIGHT,
            mimeType = "image/jpeg",
            fingerprint = "synthetic:1",
            relativePath = "DCIM/Camera/",
        )

    override suspend fun preview(id: MediaId, maxEdge: Int): Bitmap =
        withContext(cpu) { renderSynthetic(maxEdge) }

    companion object {
        const val WIDTH = 4032
        const val HEIGHT = 3024

        /** Deterministic test/preview image (also used by screenshot tests). */
        fun renderSynthetic(maxEdge: Int): Bitmap {
            val s = maxEdge.toFloat() / max(WIDTH, HEIGHT)
            val w = (WIDTH * s).roundToInt()
            val h = (HEIGHT * s).roundToInt()
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            val horizon = h * 0.52f
            c.save()
            c.rotate(-2.5f, w / 2f, horizon)
            // Sky.
            p.shader =
                LinearGradient(
                    0f,
                    -h * 0.1f,
                    0f,
                    horizon,
                    intArrayOf(
                        0xFF3E4A6B.toInt(),
                        0xFFB76E6A.toInt(),
                        0xFFF2A65A.toInt(),
                        0xFFFFD08A.toInt(),
                    ),
                    floatArrayOf(0f, 0.45f, 0.8f, 1f),
                    Shader.TileMode.CLAMP,
                )
            c.drawRect(-w * 0.2f, -h * 0.2f, w * 1.2f, horizon, p)
            // Sun.
            p.shader =
                RadialGradient(
                    w * 0.62f,
                    horizon - h * 0.05f,
                    h * 0.22f,
                    intArrayOf(0xFFFFF4D6.toInt(), 0xAAFFC37A.toInt(), 0x00FFC37A),
                    floatArrayOf(0f, 0.18f, 1f),
                    Shader.TileMode.CLAMP,
                )
            c.drawCircle(w * 0.62f, horizon - h * 0.05f, h * 0.22f, p)
            // Sea.
            p.shader =
                LinearGradient(
                    0f,
                    horizon,
                    0f,
                    h * 0.8f,
                    intArrayOf(0xFFE59A62.toInt(), 0xFF5C6E86.toInt(), 0xFF2F3B4E.toInt()),
                    floatArrayOf(0f, 0.4f, 1f),
                    Shader.TileMode.CLAMP,
                )
            c.drawRect(-w * 0.2f, horizon, w * 1.2f, h * 0.8f, p)
            // Glitter path under the sun.
            p.shader = null
            p.color = 0x66FFE2B0
            var y = horizon + h * 0.01f
            var i = 0
            while (y < h * 0.78f) {
                val spread = (y - horizon) * 0.35f + w * 0.01f
                c.drawRect(
                    w * 0.62f - spread * ((i % 3) + 1) / 3f,
                    y,
                    w * 0.62f + spread * ((i % 2) + 1) / 2f,
                    y + h * 0.004f,
                    p,
                )
                y += h * 0.018f
                i++
            }
            c.restore()
            // Sand.
            p.shader =
                LinearGradient(
                    0f,
                    h * 0.76f,
                    0f,
                    h.toFloat(),
                    intArrayOf(0xFF8A6A54.toInt(), 0xFF5B4637.toInt()),
                    null,
                    Shader.TileMode.CLAMP,
                )
            c.drawRect(0f, h * 0.76f, w.toFloat(), h.toFloat(), p)
            // A palm silhouette on the right gives the crop something to frame.
            p.shader = null
            p.color = 0xFF2A2420.toInt()
            p.strokeWidth = w * 0.012f
            p.strokeCap = Paint.Cap.ROUND
            val baseX = w * 0.86f
            c.drawLine(baseX, h * 0.8f, baseX - w * 0.03f, h * 0.28f, p)
            val topX = baseX - w * 0.03f
            val topY = h * 0.28f
            for (k in 0 until 7) {
                val a = Math.toRadians((200.0 + k * 24.0))
                val len = w * 0.11f
                c.drawLine(
                    topX,
                    topY,
                    topX + (len * kotlin.math.cos(a)).toFloat(),
                    topY + (len * kotlin.math.sin(a)).toFloat() * 0.6f + len * 0.15f,
                    p,
                )
            }
            // Figure on the left third.
            p.color = 0xFF3B2B24.toInt()
            c.drawCircle(w * 0.33f, h * 0.5f, h * 0.07f, p)
            c.drawRoundRect(w * 0.24f, h * 0.56f, w * 0.42f, h * 1.02f, h * 0.08f, h * 0.08f, p)
            p.color = 0xFFE9E1D6.toInt()
            c.drawRoundRect(w * 0.255f, h * 0.6f, w * 0.405f, h * 1.02f, h * 0.06f, h * 0.06f, p)
            return bmp
        }
    }
}

/**
 * File-backed recipe and draft store in app-private storage (`files/editor/`). Writes are atomic
 * (temp file + rename) so a crash mid-write never leaves a torn draft. Swap for core/data's
 * repository when it exists.
 */
@Inject
@ContributesBinding(AppScope::class)
class FileEditRecipeStore(
    private val context: Context,
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher,
) : EditRecipeStore {
    private val root: File
        get() = File(context.filesDir, "editor")

    private fun recipeFile(id: MediaId) = File(root, "recipes/${id.value}.json")

    private fun draftFile(id: MediaId) = File(root, "drafts/${id.value}.json")

    override suspend fun loadRecipe(id: MediaId): String? = read(recipeFile(id))

    override suspend fun saveRecipe(id: MediaId, json: String) = write(recipeFile(id), json)

    override suspend fun deleteRecipe(id: MediaId) {
        withContext(io) { recipeFile(id).delete() }
    }

    override suspend fun loadDraft(id: MediaId): String? = read(draftFile(id))

    override suspend fun saveDraft(id: MediaId, json: String) = write(draftFile(id), json)

    override suspend fun clearDraft(id: MediaId) {
        withContext(io) { draftFile(id).delete() }
    }

    private suspend fun read(f: File): String? =
        withContext(io) { if (f.exists()) runCatching { f.readText() }.getOrNull() else null }

    private suspend fun write(f: File, text: String) =
        withContext(io) {
            f.parentFile?.mkdirs()
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(f)) {
                f.delete()
                tmp.renameTo(f)
            }
            Unit
        }
}

/**
 * Stub export: walks the real stages with plausible timing and reports success without writing
 * pixels. The size cap is real arithmetic: 4 bytes per output pixel plus the decoded source region
 * must stay within a quarter of the heap.
 */
@Inject
@ContributesBinding(AppScope::class)
class StubExportEngine : ExportEngine {
    override fun maxOutput(requested: IntSize2): IntSize2 {
        val budget = Runtime.getRuntime().maxMemory() / 4
        val needed = requested.pixels * 8 // output + source region, ARGB_8888
        if (needed <= budget) return requested
        val s = sqrt(budget.toDouble() / needed)
        return IntSize2(
            (requested.width * s).toInt().coerceAtLeast(1),
            (requested.height * s).toInt().coerceAtLeast(1),
        )
    }

    override suspend fun export(
        request: ExportRequest,
        onProgress: (ExportProgress.Running) -> Unit,
    ): ExportProgress {
        val stages = listOf("Reading original", "Rendering", "Saving copy", "Checking copy")
        for ((i, stage) in stages.withIndex()) {
            onProgress(ExportProgress.Running(stage, i / stages.size.toFloat()))
            delay(350)
        }
        val base = request.source.displayName.substringBeforeLast('.')
        val ext =
            when (request.format) {
                ExportFormat.Jpeg -> "jpg"
                ExportFormat.Png -> "png"
                ExportFormat.Webp -> "webp"
            }
        return ExportProgress.Done(
            uri = "content://stub/${request.source.id.value}",
            displayName = "$base-edit.$ext",
        )
    }
}
