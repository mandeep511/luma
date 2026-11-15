package app.luma.core.ml.models

/**
 * The preprocessing budget that produced a vector. A 768-D shape alone is not a vector identity: a
 * different text context or vision soft-token budget shifts the vectors, so a cached compiled
 * artifact from one budget must never be reused for another.
 *
 * [MAX_INPUT_LENGTH] is the text signature size. Search sends a short task-prefixed query and the
 * document probe one sentence; the engine default reserves activation scratch for a context this
 * app never sends. 128 tokens keeps the documented task prefix plus a long free-text query while
 * cutting the text open transient well below the default (~2.1 GiB at the model default).
 *
 * [VISION_TOKENS_PER_IMAGE] is the published 70/140 soft-token choice. 70 halves vision compute and
 * changes the image vector, so it is part of the prep marker. Never mix an index built at one
 * budget with a query at another: bump [VERSION] whenever either value changes.
 */
internal object EmbeddingPrep {
    const val VERSION = "prep-v2"
    const val MAX_INPUT_LENGTH = 128
    const val VISION_TOKENS_PER_IMAGE = 70

    /** Stable marker for logs and the compiled-artifact cache key. */
    fun marker(
        maxInputLength: Int = MAX_INPUT_LENGTH,
        visionTokensPerImage: Int = VISION_TOKENS_PER_IMAGE,
    ): String = "$VERSION-txt$maxInputLength-img$visionTokensPerImage"
}
