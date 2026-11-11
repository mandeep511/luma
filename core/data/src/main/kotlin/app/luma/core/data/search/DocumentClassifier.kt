package app.luma.core.data.search

import app.luma.core.data.ml.Embedding
import app.luma.core.data.ml.MlGateway
import app.luma.core.database.LumaDatabase
import app.luma.core.database.model.MediaDocumentEntity
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * A small, semantic Documents pass on top of the image embeddings we already compute. It does not
 * decode photos again and does not equate "some OCR text" with a document. Three text probes
 * separate physical documents from ordinary photos, screenshots, memes, app UI and product/object
 * close-ups; the margin is as
 * important as the positive score because many photos contain text.
 *
 * The labels are revision-safe catalog rows. An unavailable text model leaves the set unchanged
 * rather than writing guesses. This is a candidate classifier for user review, not an assertion of
 * document type; thresholds are deliberately conservative and can be tuned on a labelled set.
 */
internal class DocumentClassifier(
    private val db: LumaDatabase,
    private val ml: MlGateway,
    private val index: FlatVectorIndex,
) {
    private var probes: DocumentScoring.Probes? = null
    private val probeMutex = Mutex()

    /** Classifies one newly committed vector batch without touching a database transaction. */
    suspend fun label(ids: List<Long>, now: Long) {
        if (ids.isEmpty()) return
        val probes = probeVectors() ?: return
        val rows = db.mediaDao().visibleRows(ids.distinct()).associateBy { it.id }
        for (id in ids.distinct()) {
            val row = rows[id] ?: continue
            val vector = index.vectorOf(id)
            if (vector == null) {
                db.searchDao().deleteDocument(id)
                continue
            }
            val score = DocumentScoring.cosine(vector, probes.positive)
            val closestNonDocument =
                maxOf(
                    DocumentScoring.cosine(vector, probes.negativeScreens),
                    DocumentScoring.cosine(vector, probes.negativeObjects),
                )
            val margin = score - closestNonDocument
            val dao = db.searchDao()
            if (DocumentScoring.accept(score, margin)) {
                dao.upsertDocument(
                    MediaDocumentEntity(
                        mediaId = id,
                        revision = row.revision,
                        score = score,
                        margin = margin,
                        model = DocumentScoring.MODEL,
                        updatedAtMillis = now,
                    )
                )
            } else {
                // A previous label must not survive a vector/model change that no longer supports it.
                dao.deleteDocument(id)
            }
        }
    }

    /** Reconciles existing vectors after a catalog upgrade or a probe/model change. Bounded pages. */
    suspend fun backfill(now: Long) {
        val model = db.searchDao().activeSpace(FlatVectorIndex.SPACE)?.model ?: return
        if (probeVectors() == null) return
        db.searchDao().deleteOtherDocumentModels(DocumentScoring.MODEL)
        var after = 0L
        while (true) {
            val ids = db.searchDao().currentImageIdsPage(model, after, PAGE)
            if (ids.isEmpty()) return
            label(ids, now)
            after = ids.last()
        }
    }

    private suspend fun probeVectors(): DocumentScoring.Probes? {
        probes?.let { return it }
        return probeMutex.withLock {
            probes?.let { return@withLock it }
            val positive = embed(DocumentScoring.POSITIVE) ?: return@withLock null
            val screens = embed(DocumentScoring.NEGATIVE) ?: return@withLock null
            val objects = embed(DocumentScoring.NEGATIVE_OBJECTS) ?: return@withLock null
            DocumentScoring.Probes(positive, screens, objects).also { probes = it }
        }
    }

    private suspend fun embed(text: String): FloatArray? =
        when (val result = ml.embedText(text, SUPERSEDE)) {
            is Embedding.Ok -> result.vector
            else -> null
        }

    private companion object {
        const val SUPERSEDE = "documents.probes"
        const val PAGE = 256
    }
}

/** Pure scoring rules and probe identity; changing either requires a full backfill. */
object DocumentScoring {
    const val MODEL = "documents.embeddinggemma2-paper-v3"
    const val POSITIVE =
        "a full or mostly full rectangular sheet of paper with printed paragraphs or tables, " +
            "a receipt, invoice, letter, form, contract, boarding pass, or printed book page"
    const val NEGATIVE =
        "a screenshot of a phone app, a chat, a meme, a website, or a computer monitor"
    const val NEGATIVE_OBJECTS =
        "a classroom, a library, a group of students, a desk with open books, a close-up " +
            "photo of a person, jewelry, a medicine bottle, product packaging, a label, " +
            "food, a room, or nature"

    data class Probes(
        val positive: FloatArray,
        val negativeScreens: FloatArray,
        val negativeObjects: FloatArray,
    )

    // Similarities are cosine values in [-1, 1]. Positive evidence alone is not enough: an app
    // screenshot can resemble a page of text. The negative probe is what rejects that confusion.
    const val MIN_SCORE = 0.32f
    const val MIN_MARGIN = 0.02f

    fun accept(score: Float, margin: Float): Boolean =
        score.isFinite() && margin.isFinite() && score >= MIN_SCORE && margin >= MIN_MARGIN

    fun cosine(a: FloatArray, b: FloatArray): Float {
        val n = minOf(a.size, b.size)
        var sum = 0f
        for (i in 0 until n) sum += a[i] * b[i]
        return sum
    }
}
