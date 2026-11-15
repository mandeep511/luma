package app.luma.core.ml.models

import app.luma.core.ml.space.VectorSpace

/**
 * The two production embedding roles. Indexing and search are sequential residencies: only one
 * engine is open at a time, and each role forces its unused sibling modality to CPU so the unused
 * graph cannot claim accelerator memory.
 *
 * The split is not only a memory lever: the vision-only index shape is a *different space* than a
 * both-encoder engine (ledger §6 correction: up to 0.9865 cosine on one asset), while query vectors
 * are bit-identical between roles. So the index role must be fixed and tagged for the whole corpus,
 * and a corpus built in one shape must never be appended to in another.
 */
internal enum class EmbeddingRole {
    Index,
    Query,
}

internal fun roleFor(vision: Boolean): EmbeddingRole =
    if (vision) EmbeddingRole.Index else EmbeddingRole.Query

/** Pin a resolved plan to one role by moving the unused modality to CPU. */
internal fun BackendPlan.pinnedTo(role: EmbeddingRole): BackendPlan =
    when (role) {
        EmbeddingRole.Index -> copy(text = ResolvedBackend.Cpu)
        EmbeddingRole.Query -> copy(vision = ResolvedBackend.Cpu)
    }

/** The backend a plan uses for one modality *after* [role] pinning. */
internal fun BackendPlan.backendIn(role: EmbeddingRole, vision: Boolean): ResolvedBackend {
    val pinned = pinnedTo(role)
    return if (vision) pinned.vision else pinned.text
}

/**
 * The space a batch belongs to, computed from the **pinned** plan the engine will actually open.
 *
 * Modality matters as much as role: a region/image query in the query role runs on CPU vision
 * (pinned), so it is a `cpu`-space vector even when the text side is on the GPU. That vector can
 * never be ranked against a `gpu` corpus, and the guard says so instead of drifting.
 */
internal fun BackendPlan.spaceFor(role: EmbeddingRole, vision: Boolean, dims: Int): VectorSpace =
    EmbeddingPrep.space(backend = backendIn(role, vision).name.lowercase(), dims = dims)
