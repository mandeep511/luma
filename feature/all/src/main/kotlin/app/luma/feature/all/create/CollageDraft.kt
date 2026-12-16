package app.luma.feature.all.create

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver

/**
 * Capture framing only at state save. A gesture never serializes a bitmap or a draft.
 *
 * [routeIds] is the photo set the route was opened with. A restored draft is only applied when it
 * belongs to the same route, so a recycled saveable slot can never drop an older collage's photos
 * into a new one.
 */
@Immutable
data class CollageDraft(
    val routeIds: List<Long> = emptyList(),
    val options: CollageOptions = CollageOptions(),
    val order: List<Long> = emptyList(),
    val framing: Map<Long, FrameTransform> = emptyMap(),
) {
    companion object {
        val Saver: Saver<CollageDraft, Any> =
            listSaver(
                save = { draft ->
                    listOf(
                        draft.options.template.ordinal,
                        draft.options.aspect.ordinal,
                        draft.options.background.ordinal,
                        draft.options.borderDp,
                        draft.options.radiusDp,
                        draft.order.toLongArray(),
                        draft.routeIds.toLongArray(),
                        draft.order.flatMap { id ->
                            val frame = draft.framing[id] ?: FrameTransform()
                            listOf(frame.scale, frame.offsetX, frame.offsetY, frame.rotation)
                        }.toFloatArray(),
                    )
                },
                restore = { values ->
                    val template =
                        CollageTemplate.entries.getOrNull(values.getOrNull(0) as? Int ?: 0)
                            ?: CollageTemplate.Grid
                    val aspect =
                        CollageAspect.entries.getOrNull(values.getOrNull(1) as? Int ?: 0)
                            ?: CollageAspect.Square
                    val background =
                        CollageBackground.entries.getOrNull(values.getOrNull(2) as? Int ?: 0)
                            ?: CollageBackground.Paper
                    val border = (values.getOrNull(3) as? Float) ?: 8f
                    val radius = (values.getOrNull(4) as? Float) ?: 12f
                    val order = (values.getOrNull(5) as? LongArray)?.toList().orEmpty()
                    val routeIds = (values.getOrNull(6) as? LongArray)?.toList().orEmpty()
                    val packed = values.getOrNull(7) as? FloatArray
                    val framing = buildMap {
                        if (packed != null && packed.size == order.size * 4) {
                            order.forEachIndexed { index, id ->
                                val i = index * 4
                                val frame = FrameTransform(packed[i], packed[i+1], packed[i+2], packed[i+3])
                                if (frame.scale in 1f..4f && frame.offsetX.isFinite() &&
                                    frame.offsetY.isFinite() && frame.rotation.isFinite() &&
                                    frame != FrameTransform()
                                ) put(id, frame)
                            }
                        }
                    }
                    CollageDraft(
                        framing = framing,                        routeIds = routeIds,
                        options =
                            CollageOptions(
                                template = template,
                                aspect = aspect,
                                background = background,
                                borderDp = border,
                                radiusDp = radius,
                            ),
                        order = order,
                    )
                },
            )
    }
}
