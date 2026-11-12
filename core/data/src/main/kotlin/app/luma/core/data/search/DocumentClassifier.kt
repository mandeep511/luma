package app.luma.core.data.search

import app.luma.core.data.ml.Embedding
import app.luma.core.data.ml.MlGateway
import app.luma.core.database.LumaDatabase
import app.luma.core.database.model.MediaDocumentEntity
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * A small, semantic Documents pass on top of the image embeddings we already compute. It does not
 * decode photos again and does not equate "some OCR text" with a document. Two positive text
 * probes and three specific negative probes separate physical documents from ordinary photos,
 * screenshots, memes, app UI, people and product/scene close-ups; the margin over the strongest
 * negative matters as much as the positive score because many photos contain text. Detected faces
 * are a hard veto: a portrait is never a document.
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
            if (row.kind != 0) {
                db.searchDao().deleteDocument(id)
                continue
            }
            val vector = index.vectorOf(id)
            if (vector == null) {
                db.searchDao().deleteDocument(id)
                continue
            }
            val score = probes.positive.maxOf { DocumentScoring.cosine(vector, it) }
            val closestNonDocument = probes.negative.maxOf { DocumentScoring.cosine(vector, it) }
            val margin = score - closestNonDocument
            val dao = db.searchDao()
            // People are the dominant false positive: a portrait on a pale background can look
            // like a sheet of paper to a text probe. Faces are already detected for People, so use
            // that evidence as a veto instead of asking another model.
            val faceArea =
                if (DocumentScoring.accept(score, margin)) largestFaceArea(id) else 0f
            if (DocumentScoring.accept(score, margin, faceArea)) {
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
            val positive =
                DocumentScoring.POSITIVES.mapNotNull { embed(it) }
            val negative =
                DocumentScoring.NEGATIVES.mapNotNull { embed(it) }
            if (positive.isEmpty() || negative.isEmpty()) return@withLock null
            DocumentScoring.Probes(positive, negative).also { probes = it }
        }
    }

    /** Fraction of the frame covered by the largest detected face (0 when none). */
    private suspend fun largestFaceArea(mediaId: Long): Float =
        db.peopleDao().facesIn(mediaId).maxOfOrNull {
            val w = (it.boxRight - it.boxLeft).coerceIn(0f, 1f)
            val h = (it.boxBottom - it.boxTop).coerceIn(0f, 1f)
            w * h
        } ?: 0f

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
    const val MODEL = "documents.embeddinggemma2-paper-v4"

    /**
     * Two positives, scored by max. A single long sentence averaged "paper, receipt, form, book
     * page" into one muddy centroid; splitting keeps each concept sharp.
     */
    val POSITIVES: List<String> =
        listOf(
            "a photograph of a sheet of paper filling most of the frame: a printed page, a letter, " +
                "a contract, a form, an invoice, a boarding pass, or a page of a book",
            "a photograph of a receipt, a handwritten note, a whiteboard with writing, or a " +
                "printed sign or label",
        )

    /**
     * Negative probes are deliberately separate and specific. The old single "classroom, library,
     * person, jewelry, food, nature" sentence was a mush: a portrait's similarity to it was low,
     * so people photos passed the margin and were labelled documents.
     */
    val NEGATIVES: List<String> =
        listOf(
            "a screenshot of a phone app, a chat conversation, a meme, a website, or a computer monitor",
            "a portrait photo of a person or several people: faces, a selfie, a family photo, " +
                "a baby, a wedding, a group of friends looking at the camera",
            "a landscape, nature, a sky, a room interior, furniture, food on a plate, an animal, " +
                "a vehicle, or a product on a table",
        )

    data class Probes(val positive: List<FloatArray>, val negative: List<FloatArray>)

    // Similarities are cosine values in [-1, 1]. Positive evidence alone is not enough: an app
    // screenshot can resemble a page of text. The strongest negative is what rejects that.
    const val MIN_SCORE = 0.35f
    const val MIN_MARGIN = 0.05f

    /** A face covering >=2% of the frame means "people photo", never a document. */
    const val FACE_VETO_AREA = 0.02f

    fun accept(score: Float, margin: Float, largestFaceArea: Float = 0f): Boolean =
        score.isFinite() &&
            margin.isFinite() &&
            score >= MIN_SCORE &&
            margin >= MIN_MARGIN &&
            largestFaceArea < FACE_VETO_AREA

    fun cosine(a: FloatArray, b: FloatArray): Float {
        val n = minOf(a.size, b.size)
        var sum = 0f
        for (i in 0 until n) sum += a[i] * b[i]
        return sum
    }
}
