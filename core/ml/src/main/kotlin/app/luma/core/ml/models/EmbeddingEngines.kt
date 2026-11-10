package app.luma.core.ml.models

import com.google.ai.edge.litertlm.EmbeddingEngine
import com.google.ai.edge.litertlm.EmbeddingEngineConfig
import com.google.ai.edge.litertlm.InputData

/**
 * The small slice of `EmbeddingEngine` the slot uses. Wrapping it keeps the CPU-fallback retry
 * testable without loading native LiteRT-LM in JVM tests.
 */
internal interface EmbeddingEngineHandle : AutoCloseable {
    fun initialize()

    fun computeEmbedding(inputs: List<InputData>): FloatArray
}

internal fun interface EmbeddingEngineFactory {
    fun create(config: EmbeddingEngineConfig): EmbeddingEngineHandle
}

internal object RealEmbeddingEngines : EmbeddingEngineFactory {
    override fun create(config: EmbeddingEngineConfig): EmbeddingEngineHandle =
        object : EmbeddingEngineHandle {
            private val engine = EmbeddingEngine(config)

            override fun initialize() {
                engine.initialize()
            }

            override fun computeEmbedding(inputs: List<InputData>): FloatArray =
                engine.computeEmbedding(inputs).embedding

            override fun close() {
                engine.close()
            }
        }
}
