package app.luma.core.data.memories

import app.luma.core.model.MemoryThemeInfo

/**
 * A closed, object-label vocabulary. These are descriptions of what is in the photos, never life
 * events and never a personality claim. Each label belongs to exactly one theme.
 */
internal object MemoryThemes {
    data class Theme(val id: String, val label: String, val labels: Set<String>)

    val all: List<Theme> =
        listOf(
            Theme("water", "By the water", setOf("boat", "surfboard")),
            Theme(
                "nature",
                "Out in nature",
                setOf("potted plant", "bench", "skis", "snowboard"),
            ),
            Theme(
                "animals",
                "With animals",
                setOf(
                    "dog",
                    "cat",
                    "horse",
                    "sheep",
                    "cow",
                    "elephant",
                    "bear",
                    "zebra",
                    "giraffe",
                ),
            ),
            Theme(
                "kitchen",
                "In the kitchen",
                setOf("bowl", "microwave", "oven", "sink", "refrigerator", "toaster"),
            ),
            Theme(
                "road",
                "On the road",
                setOf("bicycle", "car", "motorcycle", "bus", "train", "truck", "airplane"),
            ),
            Theme(
                "table",
                "At the table",
                setOf(
                    "dining table",
                    "chair",
                    "cup",
                    "fork",
                    "knife",
                    "spoon",
                    "wine glass",
                    "bottle",
                ),
            ),
        )

    val labels: Set<String> = all.flatMapTo(HashSet()) { it.labels }

    val byId: Map<String, Theme> = all.associateBy { it.id }

    /** The declared confidence shape; UI never sees a score as objective quality. */
    fun info(theme: Theme, confidence: Float): MemoryThemeInfo =
        MemoryThemeInfo(theme.id, theme.label, confidence)
}
