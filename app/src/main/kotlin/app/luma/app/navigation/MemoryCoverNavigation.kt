package app.luma.app.navigation

import app.luma.feature.memories.MemoriesStoryRoute

/** Every photographic entry point hands the same root-coordinate bounds to the story flight. */
internal fun memoryStoryFromCover(id: String, bounds: FloatArray?): MemoriesStoryRoute =
    MemoriesStoryRoute(
        storyId = id,
        originLeft = bounds?.getOrNull(0) ?: -1f,
        originTop = bounds?.getOrNull(1) ?: -1f,
        originRight = bounds?.getOrNull(2) ?: -1f,
        originBottom = bounds?.getOrNull(3) ?: -1f,
    )
