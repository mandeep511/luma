package app.luma.core.ml.models

import app.luma.core.ml.models.backend.ProcessLiteRtEnvironment
import com.google.ai.edge.litertlm.EmbeddingEngine
import com.google.ai.edge.litertlm.EmbeddingEngineConfig
import com.google.ai.edge.litertlm.InputData

/**
 * The small slice of `EmbeddingEngine` the slot uses. Wrapping it keeps the CPU-fallback retry
 * testable without loading native LiteRT-LM in JVM tests.
 *
 * **One input per call, by construction.** LiteRT-LM 0.19.1 exposes `computeEmbedding(inputs:
 * List<InputData>)`, and the name suggests a batch API; it is not one. `computeEmbeddingBatch` is a
 * loop at the Java *and* native layer, and a multi-element call does not return one vector per
 * input — it returns a single *joint* vector for the concatenated content, which would then be
 * stored and searched as if it described one asset. Passing a list here made that mistake a
 * type-system away, so the boundary takes exactly one [InputData] and the list is built in one
 * place.
 */
internal interface EmbeddingEngineHandle : AutoCloseable {
    fun initialize()

    fun computeEmbedding(input: InputData): FloatArray
}

internal fun interface EmbeddingEngineFactory {
    fun create(config: EmbeddingEngineConfig): EmbeddingEngineHandle
}

internal object RealEmbeddingEngines : EmbeddingEngineFactory {
    override fun create(config: EmbeddingEngineConfig): EmbeddingEngineHandle =
        object : EmbeddingEngineHandle {
            private val engine = ProcessLiteRtEnvironment.retainWhileCreating {
                EmbeddingEngine(config)
            }

            override fun initialize() {
                engine.initialize()
            }

            override fun computeEmbedding(input: InputData): FloatArray =
                engine.computeEmbedding(listOf(input)).embedding

            override fun close() {
                engine.close()
            }
        }
}
