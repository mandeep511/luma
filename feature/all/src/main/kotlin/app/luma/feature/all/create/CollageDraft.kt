package app.luma.feature.all.create

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver

/**
 * The part of a collage that must survive process death: the chosen format and the photo order
 * (including photos added after the route was created). Framing zoom/pan is intentionally excluded;
 * it is a per-gesture detail and losing it on a kill is honest, while losing the template and the
 * order would feel like the work vanished.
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
                    CollageDraft(
                        routeIds = routeIds,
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
