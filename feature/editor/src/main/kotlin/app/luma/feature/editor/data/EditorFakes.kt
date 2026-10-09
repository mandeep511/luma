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
import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import app.luma.core.data.api.EditRepository
import app.luma.core.model.EditRecipe as CoreRecipe
import app.luma.core.model.MediaId
import app.luma.core.model.RecipeState
import app.luma.core.model.RecipeStatus
import app.luma.core.model.RecipeVersion
import app.luma.core.model.RecipeVersionId
import app.luma.core.model.UndoToken
import app.luma.feature.editor.recipe.MarkupNode
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * Stand-in source for previews and tests (not bound in the graph): a 4032 × 3024 "photo" (beach
 * sunset, horizon tilted by 2.5° so straightening has something to fix, a figure on the left
 * third), drawn procedurally at the requested preview size.
 */
class SyntheticEditorSource(private val cpu: CoroutineDispatcher = Dispatchers.Default) :
    EditorSource {
    override suspend fun info(id: MediaId): EditorSourceInfo =
        EditorSourceInfo(
            id = id,
            uri = "content://synthetic/${id.value}",
            displayName = "PXL_20260814_183012.jpg",
            width = WIDTH,
            height = HEIGHT,
            mimeType = "image/jpeg",
            fingerprint = "synthetic:1",
            relativePath = "DCIM/Camera/",
            dateTakenMillis = 1_786_000_000_000L,
        )

    override suspend fun preview(id: MediaId, maxEdge: Int): EditorPreview =
        withContext(cpu) { EditorPreview(renderSynthetic(maxEdge), hasHdr = false) }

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
 * File-backed draft and markup sidecar store in app-private storage (`files/editor/`). Writes are
 * atomic (temp file + rename) so a crash mid-write never leaves a torn draft. Encoding and decoding
 * run on the IO dispatcher together with the file access.
 */
@Inject
@ContributesBinding(AppScope::class)
class FileEditorDraftStore(
    private val context: Context,
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher,
) : EditorDraftStore {
    private val root: File
        get() = File(context.filesDir, "editor")

    private fun draftFile(id: MediaId) = File(root, "drafts/${id.value}.json")

    private fun markupFile(id: MediaId) = File(root, "markup/${id.value}.json")

    override suspend fun loadDraft(id: MediaId): EditorDraft? =
        withContext(io) { read(draftFile(id))?.let(DraftCodec::decode) }

    override suspend fun saveDraft(id: MediaId, draft: EditorDraft) {
        withContext(io) { write(draftFile(id), DraftCodec.encode(draft)) }
    }

    override suspend fun clearDraft(id: MediaId) {
        withContext(io) { draftFile(id).delete() }
    }

    override suspend fun loadMarkup(id: MediaId, signature: String): List<MarkupNode>? =
        withContext(io) {
            val decoded = read(markupFile(id))?.let(DraftCodec::decodeSidecar)
            if (decoded != null && decoded.first == signature) decoded.second else null
        }

    override suspend fun saveMarkup(id: MediaId, signature: String, markup: List<MarkupNode>) {
        withContext(io) {
            val f = markupFile(id)
            if (markup.isEmpty()) f.delete() else write(f, DraftCodec.encodeSidecar(signature, markup))
        }
    }

    private fun read(f: File): String? =
        if (f.exists()) runCatching { f.readText() }.getOrNull() else null

    private fun write(f: File, text: String) {
        f.parentFile?.mkdirs()
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(f)) {
            f.delete()
            tmp.renameTo(f)
        }
    }
}

/** In-memory [EditorDraftStore] for previews and tests. */
class InMemoryEditorDraftStore : EditorDraftStore {
    val drafts = HashMap<Long, EditorDraft>()
    val markup = HashMap<Long, Pair<String, List<MarkupNode>>>()

    override suspend fun loadDraft(id: MediaId): EditorDraft? = drafts[id.value]

    override suspend fun saveDraft(id: MediaId, draft: EditorDraft) {
        drafts[id.value] = draft
    }

    override suspend fun clearDraft(id: MediaId) {
        drafts.remove(id.value)
    }

    override suspend fun loadMarkup(id: MediaId, signature: String): List<MarkupNode>? =
        markup[id.value]?.takeIf { it.first == signature }?.second

    override suspend fun saveMarkup(id: MediaId, signature: String, markup: List<MarkupNode>) {
        if (markup.isEmpty()) this.markup.remove(id.value)
        else this.markup[id.value] = signature to markup
    }
}

/**
 * In-memory [EditRepository] for previews and tests: one active recipe per item, versions newest
 * first. [fingerprint] is what [sourceFingerprint] reports.
 */
class InMemoryEditRepository(private val fingerprint: String = "synthetic:1") : EditRepository {
    private val active = MutableStateFlow<Map<Long, CoreRecipe>>(emptyMap())
    private val versions = MutableStateFlow<Map<Long, List<RecipeVersion>>>(emptyMap())
    private var nextId = 1L

    override fun observeActiveRecipe(id: MediaId): Flow<CoreRecipe?> = active.map { it[id.value] }

    override fun observeState(id: MediaId): Flow<RecipeState> =
        active.map { m ->
            val r = m[id.value]
            if (r == null) RecipeState.None else RecipeState(RecipeStatus.Active, r.nodes.size, 0L)
        }

    override fun observeHistory(id: MediaId): Flow<List<RecipeVersion>> =
        versions.map { it[id.value].orEmpty() }

    override suspend fun save(id: MediaId, recipe: CoreRecipe): Outcome<RecipeVersionId> {
        if (recipe.isIdentity) {
            active.value = active.value - id.value
            return Outcome.Success(RecipeVersionId(0))
        }
        val vid = RecipeVersionId(nextId++)
        active.value = active.value + (id.value to recipe)
        val old = versions.value[id.value].orEmpty().map { it.copy(active = false) }
        versions.value =
            versions.value + (id.value to (listOf(RecipeVersion(vid, id, recipe, 0L, true)) + old))
        return Outcome.Success(vid)
    }

    override suspend fun revert(id: MediaId): Outcome<UndoToken> {
        active.value = active.value - id.value
        return Outcome.Success(UndoToken(0))
    }

    override suspend fun reapply(id: MediaId, version: RecipeVersionId?): Outcome<Unit> {
        val list = versions.value[id.value].orEmpty()
        val v =
            (if (version == null) list.firstOrNull() else list.firstOrNull { it.id == version })
                ?: return Outcome.Failure(LumaError.NotFound)
        active.value = active.value + (id.value to v.recipe)
        return Outcome.Success(Unit)
    }

    override suspend fun sourceFingerprint(id: MediaId): Outcome<String> =
        Outcome.Success(fingerprint)

    override suspend fun undo(token: UndoToken): Outcome<Unit> =
        Outcome.Failure(LumaError.NotFound)
}
