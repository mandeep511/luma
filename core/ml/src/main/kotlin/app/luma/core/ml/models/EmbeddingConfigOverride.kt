package app.luma.core.ml.models

import com.google.ai.edge.litertlm.ActivationDataType

/**
 * Debug-only override of the embedding engine's shape (per-modality backend and activation dtype),
 * installed by a broadcast in a debuggable build.
 *
 * Why it exists: the indexing role pins the main (text) encoder to CPU, and that also moves the
 * transformer stage of *image* embedding to CPU (`embedding-runtime-internals-2026-11-15.md` §2).
 * Whether that pin costs most of the per-image time, and whether the default activation dtype on GPU
 * is the degraded FP16 path, are open questions that need four engine shapes compared on one device.
 * Rebuilding per shape would confound the comparison with four different APKs.
 *
 * Empty by default, so production behaviour is exactly [pinnedTo]:
 * - when set, the override applies to the plan *after* role pinning (the point is to override the
 *   pinned stage) and the slot reopens the live engine on the next compute;
 * - it contributes a short tag to [EmbeddingPrep.marker], so each shape gets its own
 *   compiled-artifact cache directory (a kernel compiled for FP16 must never be reused for FP32) and
 *   its own vector-space identity (a corpus built by one shape is never appended to by another).
 */
internal object EmbeddingConfigOverride {
    internal data class State(
        val text: ResolvedBackend? = null,
        val vision: ResolvedBackend? = null,
        val activationDataType: ActivationDataType? = null,
        /** CPU encoder thread count; a speed knob only, it does not change the vectors. */
        val cpuThreads: Int? = null,
        /** Bumped on every change so an open engine knows it is stale. */
        val generation: Int = 0,
    ) {
        val isSet: Boolean
            get() = text != null || vision != null || activationDataType != null
    }

    @Volatile private var current = State()

    fun state(): State = current

    val isSet: Boolean
        get() = current.isSet

    /** Install an override (a null field keeps the role-pinned value). */
    fun set(
        text: ResolvedBackend?,
        vision: ResolvedBackend?,
        dtype: ActivationDataType?,
        cpuThreads: Int? = null,
    ): State {
        val next = State(text, vision, dtype, cpuThreads, current.generation + 1)
        current = next
        return next
    }

    /** Back to production shape: no override, fresh generation, plain prep marker. */
    fun clear(): State {
        val next = State(generation = current.generation + 1)
        current = next
        return next
    }

    /** Role pinning first, then the override: a debug projection of the plan, not a new plan. */
    fun apply(plan: BackendPlan): BackendPlan {
        val s = current
        if (!s.isSet) return plan
        val text = s.text ?: plan.text
        val vision = s.vision ?: plan.vision
        return plan.copy(
            text = text,
            vision = vision,
            reason =
                plan.reason +
                    "; debug override text=${text.name.lowercase()} vision=${vision.name.lowercase()}" +
                    " dtype=${s.activationDataType?.name?.lowercase() ?: "default"}",
        )
    }

    /** Short, marker-safe tag (`#dbg-txtgpu-visgpu-dfloat32`); empty in production. */
    fun tag(): String {
        val s = current
        if (!s.isSet) return ""
        return buildString {
            append("dbg")
            s.text?.let { append("-txt").append(it.name.lowercase()) }
            s.vision?.let { append("-vis").append(it.name.lowercase()) }
            s.activationDataType?.let { append("-d").append(it.name.lowercase()) }
        }
    }

    /** The activation dtype to hand LiteRT-LM; null keeps the model default. */
    fun activationDataType(): ActivationDataType? = current.activationDataType

    /** CPU encoder threads; null uses the delegate's default. */
    fun cpuThreads(): Int? = current.cpuThreads
}
