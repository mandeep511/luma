package app.luma.core.ml.models

import org.junit.Assert.*
import org.junit.Test

class EdgeTamInputsTest {
    @Test
    fun pointOnlyRequestStillBindsEveryRequiredPinnedGraphInput() {
        val names =
            listOf(
                "input_points",
                "input_labels",
                "input_boxes",
                "image_embeddings.0",
                "image_embeddings.1",
                "image_embeddings.2",
            )
        val features = (0..2).associate { "image_embeddings.$it" to floatArrayOf(it.toFloat()) }
        val shapes = features.mapValues { longArrayOf(1, 1, 1, 1) }
        val inputs =
            edgeTamDecoderInputs(
                names,
                SegEmbedding(features, shapes),
                floatArrayOf(512f, 512f),
                intArrayOf(1),
            )
        assertEquals(names.toSet(), inputs.floats.keys + inputs.longs.keys)
        assertArrayEquals(longArrayOf(1, 0, 4), inputs.floats.getValue("input_boxes").shape)
        assertEquals(0, inputs.floats.getValue("input_boxes").data.size)
        assertArrayEquals(longArrayOf(1, 1, 1, 2), inputs.floats.getValue("input_points").shape)
        assertArrayEquals(longArrayOf(1, 1, 1), inputs.longs.getValue("input_labels").second)
        assertArrayEquals(longArrayOf(1), inputs.longs.getValue("input_labels").first)
    }

    @Test(expected = IllegalStateException::class)
    fun unknownRequiredInputCannotBeSilentlyDropped() {
        edgeTamDecoderInputs(
            listOf("unrecognised"),
            SegEmbedding(emptyMap(), emptyMap()),
            floatArrayOf(1f, 2f),
            intArrayOf(1),
        )
    }
}
