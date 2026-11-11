package app.luma.core.ml.models

import app.luma.core.ml.models.backend.TfTensor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Name/shape binding for the two RF-DETR graphs; never index-based. */
class RfDetrTensorsTest {
    private fun tensor(index: Int, name: String, vararg shape: Int) =
        TfTensor(index, name, shape, TfTensor.TYPE_FLOAT32)

    private fun graphAOutputs() =
        listOf(
            tensor(1, "enc_class", 1, 576, 91),
            tensor(2, "enc_coord", 1, 576, 4),
            tensor(3, "memory", 1, 576, 256),
        )

    @Test
    fun bindsGraphAByShapeAndName() {
        val a = RfDetrTensors.graphA(
            listOf(tensor(0, "images", 1, 3, 384, 384)),
            graphAOutputs(),
            384,
        )
        assertEquals("images", a.input.name)
        assertEquals("enc_class", a.classLogits.name)
        assertEquals("enc_coord", a.coords.name)
        assertEquals("memory", a.memory.name)
        assertEquals(576, a.queries)
        assertEquals(91, a.classes)
    }

    @Test
    fun bindsRenamedOutputsByShapeAlone() {
        val a = RfDetrTensors.graphA(
            listOf(tensor(0, "input_0", 1, 3, 384, 384)),
            listOf(
                tensor(1, "out_0", 1, 576, 91),
                tensor(2, "out_1", 1, 576, 4),
                tensor(3, "out_2", 1, 576, 256),
            ),
            384,
        )
        assertEquals("out_0", a.classLogits.name)
        assertEquals("out_1", a.coords.name)
        assertEquals("out_2", a.memory.name)
    }

    @Test
    fun graphARejectsTheWrongInputSide() {
        try {
            // A YOLO-shaped 640 NHWC input must not be accepted.
            RfDetrTensors.graphA(
                listOf(tensor(0, "images", 1, 640, 640, 3)),
                graphAOutputs(),
                384,
            )
            fail("a non-RF-DETR input must be rejected")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message!!.contains("[1,3,384,384]"))
            assertTrue(expected.message!!.contains("images"))
        }
    }

    @Test
    fun graphARejectsAmbiguousOutputs() {
        try {
            RfDetrTensors.graphA(
                listOf(tensor(0, "images", 1, 3, 384, 384)),
                graphAOutputs() + tensor(4, "other_class", 1, 576, 91),
                384,
            )
            fail("two class heads must be reported, not guessed")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message!!.contains("ambiguous"))
        }
    }

    @Test
    fun bindsGraphBByShapeAndName() {
        val b = RfDetrTensors.graphB(
            listOf(
                tensor(0, "memory", 1, 576, 256),
                tensor(1, "refpoint_ts", 1, 300, 4),
            ),
            listOf(
                tensor(2, "boxes", 1, 300, 4),
                tensor(3, "logits", 1, 300, 91),
            ),
            91,
        )
        assertEquals("memory", b.memory.name)
        assertEquals("refpoint_ts", b.refpoints.name)
        assertEquals("boxes", b.boxes.name)
        assertEquals("logits", b.logits.name)
        assertEquals(300, b.select)
    }

    @Test
    fun graphBRejectsRowCountMismatch() {
        try {
            RfDetrTensors.graphB(
                listOf(
                    tensor(0, "memory", 1, 576, 256),
                    tensor(1, "refpoint_ts", 1, 300, 4),
                ),
                listOf(
                    tensor(2, "boxes", 1, 200, 4),
                    tensor(3, "logits", 1, 200, 91),
                ),
                91,
            )
            fail("graph B must have one output row per reference point")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message!!.contains("refpoints"))
        }
    }
}
