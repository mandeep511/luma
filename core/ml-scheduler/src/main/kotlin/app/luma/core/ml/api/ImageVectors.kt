package app.luma.core.ml.api

/** A bounded cursor through committed image analysis, ordered by WAL end then asset identity. */
public data class ImageVectorCursor(public val sequence: Long = -1, public val asset: Long = -1)

public class ImageVectorRecord(
    public val asset: AssetId,
    public val revision: Long,
    public val vector: FloatArray,
)

/**
 * One delivery page of committed image vectors. [model] is the **catalog store id** of the space the
 * vectors belong to (see [imageStoreId]); a page from an old space therefore cannot be merged into
 * the active one — the reader only scans its active store id.
 */
public class ImageVectorPage(
    public val cursor: ImageVectorCursor,
    public val model: String,
    public val records: List<ImageVectorRecord>,
) {
    public companion object {
        public const val MAX_RECORDS: Int = 32
        public const val DIMS: Int = 256

        /**
         * Legacy catalog id of the CPU space that older builds wrote. It stays the store id of the
         * adopted CPU space ([imageStoreId] with [LEGACY_CPU]) so the vectors already in the
         * catalog never go dark on upgrade.
         */
        public const val MODEL: String = "embeddinggemma2-e301f74d-256"

        /**
         * Prep marker of the adopted CPU space. Frozen on purpose: a later prep budget change must
         * produce a *qualified* store id, otherwise old and new CPU-prep vectors would share a row
         * identity and mix.
         */
        public const val LEGACY_CPU_PREP: String = "prep-v2-txt128-img70"

        /**
         * `media_vectors.model` for a space marker. The adopted CPU space keeps [MODEL]; every other
         * space (GPU/NPU, or a CPU rebuild at a different prep) is `MODEL@<marker>` so its rows are
         * tagged and invisible to of the active space's readers.
         */
        public fun imageStoreId(spaceMarker: String, backend: String, prep: String): String =
            if (backend.equals("cpu", ignoreCase = true) && prep == LEGACY_CPU_PREP) MODEL
            else "$MODEL@$spaceMarker"

        /** True for any store id this build may write; a forged/short id is rejected by ingestion. */
        public fun isSupportedStoreId(model: String): Boolean =
            model == MODEL || (model.startsWith("$MODEL@") && model.length > MODEL.length + 1)
    }
}
