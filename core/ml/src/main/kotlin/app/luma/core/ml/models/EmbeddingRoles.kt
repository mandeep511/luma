package app.luma.core.ml.models

import app.luma.core.ml.api.ImageVectorPage
import app.luma.core.ml.space.VectorSpace
import app.luma.core.ml.space.VectorSpaceStore

/**
 * The two production embedding roles. They are **not** two engine shapes any more: indexing runs
 * `text=<accel> vision=<accel>` and a text query needs exactly that same engine, so the query
 * encodes on the corpus producer's engine instead of parking it.
 *
 * History, because the old comment is still worth knowing: the split existed to pin the unused
 * modality to CPU so an unused graph could not claim accelerator memory. The unused vision graph is
 * 5.2 MB against a ~400 MB engine, and the price of the split was a measured 4.9 s close+reopen on
 * the first query of every search (then another to resume indexing), i.e. longer than the 2.5 s
 * semantic deadline — which is exactly how a search during a drain ended up with "only exact
 * results". The roles still matter for two things: which *space* a vector belongs to (see
 * [spaceFor]) and which modality a call exercises.
 */
enum class EmbeddingRole {
    Index,
    Query,
}

/**
 * The version token the work ledger keys a model's rows with.
 *
 * The adopted CPU space **is** the identity this install already has, so its token stays the plain
 * slot version: upgrading to the space model, or restarting, must not invalidate the completed
 * corpus and re-embed the library. Any real migration (GPU/NPU, or a CPU rebuild at another prep)
 * qualifies the token, which is exactly what makes the ledger re-seed every row under the new key.
 */
internal fun spaceVersionToken(base: String, space: VectorSpace?): String =
    when {
        space == null -> base
        VectorSpaceStore.id(space) == ImageVectorPage.MODEL -> base
        else -> "$base#${space.marker()}"
    }

internal fun roleFor(vision: Boolean): EmbeddingRole =
    if (vision) EmbeddingRole.Index else EmbeddingRole.Query

/**
 * The backend the *active* vector space was produced with, published by the `:ml` host from its
 * space journal.
 *
 * A query vector is only rankable inside the space that produced it, so the query role's text
 * encoder must follow the active space — `cpu` while a CPU corpus is still active, `gpu` only once
 * a GPU space is published. Reading it here (rather than in the slot only) makes the space the
 * sampler *promises* (`spaceFor(Query)`) and the space it *produces* agree, which is what
 * [SpaceGate.requireSemantic] compares.
 */
internal object QuerySpaceBackend {
    @Volatile internal var current: (() -> ResolvedBackend?)? = null

    fun backend(): ResolvedBackend? = current?.invoke()
}

/**
 * Pin a resolved plan to one role.
 *
 * **This is now the identity.** Both roles open the same shape (`text=<plan>, vision=<plan>`), so a
 * query encodes on the engine the corpus producer already has open. The old query pin
 * (`vision = Cpu`) built a *different* engine for a text-only call: on the Pixel 9 that is a 4.9 s
 * close+reopen for the first query, a second reopen to resume indexing, and a query that misses the
 * 2.5 s semantic deadline — the "indexing is going on, only showing exact results" bug.
 *
 * What still differs by role is the *space* a vector belongs to ([spaceFor]) — a query's text stage
 * follows the active corpus space — and which modality a call exercises. Neither needs a second
 * engine.
 */
internal fun BackendPlan.pinnedTo(role: EmbeddingRole): BackendPlan = this

/**
 * The plan the engine actually opens: role pinning, then the debug engine-shape override (empty in
 * production). Everything that must agree with the open engine — the compiled-cache key, the space
 * identity and the invoke watchdog — reads this, never [pinnedTo] alone.
 */
internal fun BackendPlan.effectiveFor(role: EmbeddingRole): BackendPlan =
    EmbeddingConfigOverride.apply(pinnedTo(role))

/** The backend a plan uses for one modality *after* [role] pinning. */
internal fun BackendPlan.backendIn(role: EmbeddingRole, vision: Boolean): ResolvedBackend {
    if (role == EmbeddingRole.Query && !vision) {
        // A text query must be produced in the active space, whatever the resolved plan says.
        QuerySpaceBackend.backend()?.let {
            return it
        }
    }
    val pinned = effectiveFor(role)
    return if (vision) pinned.vision else pinned.text
}

/**
 * The space a batch belongs to, computed from the plan the engine will actually open.
 *
 * Role decides the *text* stage (a query follows the active corpus space); modality decides which
 * stage produced the vector. Both roles now share one engine shape, so an image query's vector is
 * produced in the same space as the corpus and can be ranked against it — previously it was pinned
 * to CPU vision and refused as a `cpu`-space vector.
 */
internal fun BackendPlan.spaceFor(role: EmbeddingRole, vision: Boolean, dims: Int): VectorSpace =
    EmbeddingPrep.space(backend = backendIn(role, vision).name.lowercase(), dims = dims)
