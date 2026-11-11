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

public data class OcrLine(
    val text: String,
    val box: NormBox,
    val confidence: Float,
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

