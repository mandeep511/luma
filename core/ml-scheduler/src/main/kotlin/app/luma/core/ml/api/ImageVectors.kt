package app.luma.core.ml.api

/** A bounded cursor through committed image analysis, ordered by WAL end then asset identity. */
public data class ImageVectorCursor(public val sequence: Long = -1, public val asset: Long = -1)

public class ImageVectorRecord(
    public val asset: AssetId,
    public val revision: Long,
    public val vector: FloatArray,
)

public class ImageVectorPage(
    public val cursor: ImageVectorCursor,
    public val model: String,
    public val records: List<ImageVectorRecord>,
) {
    public companion object {
        public const val MAX_RECORDS: Int = 32
        public const val DIMS: Int = 256
        public const val MODEL: String = "embeddinggemma2-e301f74d-256"
    }
}
