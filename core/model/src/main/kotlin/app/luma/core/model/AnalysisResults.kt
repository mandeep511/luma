package app.luma.core.model

/**
 * Paged analysis results produced in `:ml` and consumed by the catalog. These are transport DTOs,
 * not Compose models: [OcrPage]/[ObjectPage]/[FacePage] carry a durable cursor so a reconnect or
 * process restart resumes without duplicates or gaps.
 */
public data class AnalysisCursor(val sequence: Long, val assetId: Long) {
    public companion object {
        public val Start: AnalysisCursor = AnalysisCursor(0, 0)
    }
}

/**
 * One word inside an OCR line: character range in [OcrLine.text] and its axis-aligned box in the
 * displayed image. Derived from the recognizer's CTC steps through the line's quad, not a
 * detector-native word box; [confidence] is the mean token probability over the word.
 */
public data class OcrWord(
    val start: Int,
    val end: Int,
    val box: NormBox,
    val confidence: Float,
)

public data class OcrLine(
    val text: String,
    val box: NormBox,
    val confidence: Float,
    /**
     * Word geometry, empty when the producer could not derive it (older rows, degenerate lines).
     */
    val words: List<OcrWord> = emptyList(),
)

/**
 * The committed read for one item, as stored in `media_text` for the current revision.
 *
 * This is evidence, not a live capability: [text] is the whole string the engine produced and
 * [lines] is the geometry it stored with it. An empty [lines] with a non-blank [text] is a row
 * written before line geometry existed; empty both means the read found nothing. Null means no read
 * is stored for this revision (never invent one).
 */
public data class CommittedText(
    val text: String?,
    val version: String?,
    val lines: List<OcrLine>,
)

public data class OcrRecord(
    val assetId: Long,
    val revision: Long,
    /** One searchable string (lines joined by spaces or newlines). */
    val text: String,
    val lines: List<OcrLine>,
    /** Producer version, e.g. `ocr.ppocrv6s@3e5c5c6`; invalidates stale rows. */
    val version: String,
)

public data class OcrPage(
    val cursor: AnalysisCursor,
    val records: List<OcrRecord>,
)

public data class ObjectLabel(
    val label: String,
    val classId: Int,
    val count: Int,
    val bestScore: Float,
)

public data class ObjectRecord(
    val assetId: Long,
    val revision: Long,
    val labels: List<ObjectLabel>,
    val version: String,
)

public data class ObjectPage(
    val cursor: AnalysisCursor,
    val records: List<ObjectRecord>,
)

/** One face observation; [embedding] is the identity vector when computed, never a semantic one. */
public data class FaceBox(
    val box: NormBox,
    val landmarks: List<Float>,
    val quality: Float,
    val sizePx: Int,
    val frontal: Boolean,
    val sharp: Boolean,
    val occluded: Boolean,
    val embedding: ByteArray?,
)

public data class FaceRecord(
    val assetId: Long,
    val revision: Long,
    val faces: List<FaceBox>,
    /** Runtime-local cluster key per face, same order; null = unclustered. */
    val clusterKeys: List<Long?>,
    val version: String,
)

public data class FacePage(
    val cursor: AnalysisCursor,
    val records: List<FaceRecord>,
)
