package app.luma.core.imageloading.compose

internal const val THUMBNAIL_INITIAL_ALPHA = 0.15f

/** 120ms ease-out for fresh pixels. Not a delay or a barrier: the image is drawn throughout. */
internal fun thumbnailDevelopAlpha(elapsedNanos: Long, durationScale: Float): Float {
    if (durationScale <= 0f) return 1f
    val t = (elapsedNanos / (120_000_000f * durationScale)).coerceIn(0f, 1f)
    val remaining = 1f - t
    return THUMBNAIL_INITIAL_ALPHA + (1f - THUMBNAIL_INITIAL_ALPHA) * (1f - remaining * remaining * remaining)
}
