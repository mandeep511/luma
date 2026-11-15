package app.luma.core.ml.models

import app.luma.core.ml.api.ImageVectorPage
import app.luma.core.ml.space.VectorSpace

/**
 * The preprocessing budget that produced a vector. A 768-D shape alone is not a vector identity: a
 * different text context or vision soft-token budget shifts the vectors, so a cached compiled
 * artifact from one budget must never be reused for another.
 *
 * [MAX_INPUT_LENGTH] is the text signature size. Search sends a short task-prefixed query and the
 * document probe one sentence; the engine default reserves activation scratch for a context this
 * app never sends. 256 tokens carries the documented task prefix plus a full free-text query while
 * staying well below the model default (~2.1 GiB text open transient). LiteRT-LM selects the first
 * static signature whose capacity is at least this budget, so a change here selects a different
 * graph — which is exactly why it is part of the prep marker.
 *
 * [VISION_TOKENS_PER_IMAGE] is the published 70/140 soft-token choice. 70 halves vision compute and
 * changes the image vector, so it is part of the prep marker. Never mix an index built at one
 * budget with a query at another: bump [VERSION] whenever either value changes.
 *
 * The marker is also part of the LiteRT-LM compiled-cache path ([EmbeddingGemmaSlot.openEngine]) and
 * of the [VectorSpace] identity, so a budget change cannot reuse a kernel signature prepared for
 * the old budget *and* cannot accidentally rank against the old space.
 */
internal object EmbeddingPrep {
    const val VERSION = "prep-v2"

    /**
     * Text signature capacity. Raised from 128 to 256 for the rebuild: a long free-text query plus
     * the model's task prefix no longer truncates, and the same static signature also has to hold
     * the vision soft tokens during image embedding. It is part of the prep marker, so the corpus it
     * builds is a different space from the old 128 one (the rebuild is from zero either way).
     */
    const val MAX_INPUT_LENGTH = 256
    const val VISION_TOKENS_PER_IMAGE = 70

    /** Producer identity recorded with every vector. */
    const val PRODUCER = "embeddinggemma-2-tv-440m"

    /** Pinned model revision (the `@e301f74d` in the slot version). */
    const val MODEL = "e301f74d"

    /** Stable marker for logs, the compiled-artifact cache key and the space identity. */
    fun marker(
        maxInputLength: Int = MAX_INPUT_LENGTH,
        visionTokensPerImage: Int = VISION_TOKENS_PER_IMAGE,
        /**
         * Debug engine-shape tag ([EmbeddingConfigOverride]): empty in production. It changes the
         * cache key and the space identity exactly like a budget change does, because a kernel
         * compiled for one dtype/backend and a corpus built by one engine shape are both invalid for
         * another.
         */
        variant: String = EmbeddingConfigOverride.tag(),
    ): String =
        "$VERSION-txt$maxInputLength-img$visionTokensPerImage" +
            if (variant.isEmpty()) "" else "#$variant"

    /**
     * The identity a batch produced by [backend] in [role] carries. The *index* role decides the
     * space's backend: a GPU-built corpus is `gpu` even though queries run in the query role.
     *
     * An accelerated space also carries its activation dtype. FLOAT32 is mandatory there (the model
     * card forbids FP16, which is what `null` resolves to on GPU), and it changes the vectors, so a
     * corpus built at one dtype must never be extended or ranked at another. The CPU space keeps
     * exactly the marker it always had, so an existing CPU corpus is not invalidated by this rule.
     */
    fun space(backend: String, dims: Int, dtypeTag: String = dtypeTagFor(backend)): VectorSpace =
        VectorSpace(
            producer = PRODUCER,
            backend = backend,
            model = MODEL,
            prep = marker() + dtypeTag,
            dims = dims,
        )

    /** `-f32` for any accelerated space, empty for CPU (whose dtype is the model default). */
    fun dtypeTagFor(backend: String): String =
        if (backend.equals("cpu", ignoreCase = true)) "" else "-f32"

    /**
     * The identity of the CPU corpus an existing install already has.
     *
     * It is frozen at [ImageVectorPage.LEGACY_CPU_PREP] on purpose: adopting the *current* prep
     * marker would qualify the store id, re-key every ledger row and re-embed the whole library on
     * upgrade. A prep change is a rebuild the owner asks for, never a side effect of starting up.
     */
    fun adoptedCpuSpace(dims: Int): VectorSpace =
        VectorSpace(
            producer = PRODUCER,
            backend = "cpu",
            model = MODEL,
            prep = ImageVectorPage.LEGACY_CPU_PREP,
            dims = dims,
        )
}
