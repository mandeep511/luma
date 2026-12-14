package app.luma.core.ml.models

/** Rank single-click alternatives on the decoder grid, before the expensive full-size resize. */
internal fun selectPressedMask(
    masks: FloatArray,
    side: Int,
    scores: FloatArray?,
    x: Float,
    y: Float,
): SegOutput {
    val area = side * side
    val start =
        (y * side).toInt().coerceIn(0, side - 1) * side + (x * side).toInt().coerceIn(0, side - 1)
    val queue = IntArray(area)
    val seen = IntArray(area)
    var best = Float.NEGATIVE_INFINITY
    var quality = 0f
    val result = FloatArray(area) { -12f }
    repeat(masks.size / area) { index ->
        val offset = index * area
        if (!(masks[offset + start] > 0f)) return@repeat
        val mark = index + 1
        var count = 1
        queue[0] = start
        seen[start] = mark
        var head = 0
        var border = 0
        var stable = 0
        while (head < count) {
            val pixel = queue[head++]
            val col = pixel % side
            val row = pixel / side
            if (col == 0 || row == 0 || col == side - 1 || row == side - 1) border++
            if (masks[offset + pixel] >= 1f) stable++
            for (j in maxOf(0, row - 1)..minOf(side - 1, row + 1)) {
                for (i in maxOf(0, col - 1)..minOf(side - 1, col + 1)) {
                    val next = j * side + i
                    if (seen[next] == mark || seen[next] == -mark) continue
                    if (masks[offset + next] > 0f) {
                        seen[next] = mark
                        queue[count++] = next
                    } else {
                        // Retain a one-cell interpolation fringe only around this component.
                        seen[next] = -mark
                    }
                }
            }
        }
        val coverage = count.toFloat() / area
        val edge = border / (4f * (side - 1).coerceAtLeast(1))
        if (coverage < 0.0015f || coverage > 0.97f || (edge > 0.85f && coverage > 0.5f))
            return@repeat
        // Prefer a coherent subject over a small part at comparable predicted IoU.
        val score = scores?.getOrNull(index) ?: 0f
        val rank =
            score + 0.08f * stable / count + 0.12f * minOf(1f, coverage / 0.10f) -
                0.35f * edge -
                maxOf(0f, coverage - 0.65f)
        if (rank > best) {
            best = rank
            quality = score
            // Keep the original soft boundary logits, suppress disconnected foreground islands.
            for (i in result.indices) {
                val value = masks[offset + i]
                result[i] = if (seen[i] == mark || seen[i] == -mark) value else -12f
            }
        }
    }
    return SegOutput(result, side, quality)
}
