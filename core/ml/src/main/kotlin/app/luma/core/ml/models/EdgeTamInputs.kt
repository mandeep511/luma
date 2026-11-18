package app.luma.core.ml.models

import app.luma.core.ml.models.backend.Tensor

/** Required bindings of the pinned ONNX point decoder, including its zero-box input. */
internal data class EdgeTamDecoderInputs(
    val floats: Map<String, Tensor>,
    val longs: Map<String, Pair<LongArray, LongArray>>,
)

internal fun edgeTamDecoderInputs(
    names: List<String>,
    embedding: SegEmbedding,
    points: FloatArray,
    labels: IntArray,
): EdgeTamDecoderInputs {
    require(points.size == labels.size * 2)
    val floats = HashMap<String, Tensor>()
    val longs = HashMap<String, Pair<LongArray, LongArray>>()
    val count = labels.size.toLong()
    for (name in names) {
        val features = embedding.tensors[name]
        when {
            features != null -> floats[name] = Tensor(features, embedding.shapes.getValue(name))
            name == "input_points" -> floats[name] = Tensor(points, longArrayOf(1, 1, count, 2))
            name == "input_labels" ->
                longs[name] =
                    LongArray(labels.size) { labels[it].toLong() } to longArrayOf(1, 1, count)
            // This is a required graph input even when the request contains only points.
            name == "input_boxes" -> floats[name] = Tensor(FloatArray(0), longArrayOf(1, 0, 4))
            else -> error("Unsupported EdgeTAM decoder input: $name")
        }
    }
    return EdgeTamDecoderInputs(floats, longs)
}
