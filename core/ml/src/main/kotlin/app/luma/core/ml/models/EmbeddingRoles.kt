package app.luma.core.ml.models

/**
 * The two production embedding roles. Indexing and search are sequential residencies: only one
 * engine is open at a time, and each role would force its unused sibling modality to CPU so the
 * unused graph cannot claim accelerator memory.
 *
 * These are **plan projections only**. The shipped runtime opens one CPU engine (the default
 * `embedding_backend`) and does not switch engines per role; the projections exist so a future
 * role-split adoption and the memory audit speak the same language. The index role is always
 * vision-only; the query role is always text-only.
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
