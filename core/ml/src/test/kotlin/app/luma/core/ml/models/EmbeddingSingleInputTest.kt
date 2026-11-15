package app.luma.core.ml.models

import com.google.ai.edge.litertlm.InputData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression guard for the joint-vector trap (15 November 2026).
 *
 * LiteRT-LM 0.19.1 exposes `computeEmbedding(inputs: List<InputData>)`, and the name reads like a
 * batch API. It is not one: `computeEmbeddingBatch` is a loop at the Java and native layers, and a
 * multi-element call returns **one joint vector for the concatenated content**. That vector would be
 * stored and searched as if it described a single asset — a silent corpus poison, not an error.
 *
 * The boundary therefore takes exactly one [InputData]. This test fails if anyone widens it back to
 * a list, which is the only way the trap can be re-entered from production code.
 */
class EmbeddingSingleInputTest {
    @Test
    fun theEngineBoundaryTakesExactlyOneInput() {
        val methods = EmbeddingEngineHandle::class.java.methods.filter { it.name == "computeEmbedding" }
        assertEquals("one computeEmbedding overload", 1, methods.size)
        val params = methods.single().parameterTypes
        assertEquals("exactly one parameter", 1, params.size)
        assertEquals(InputData::class.java, params.single())
    }

    @Test
    fun noProductionCallPassesACollectionOfInputs() {
        // Every construction site in this module: one InputData per call, never a list of several.
        val allowed = setOf(InputData::class.java)
        val calls =
            EmbeddingEngineHandle::class.java.methods
                .filter { it.name.startsWith("computeEmbedding") }
                .flatMap { it.parameterTypes.toList() }
        assertTrue("no List/Collection parameter may reach the engine", calls.all { it in allowed })
    }
}
