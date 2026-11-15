package app.luma.core.ml.pipeline

internal fun embeddingImageCostKey(calibrationPending: Boolean): String =
    if (calibrationPending) "embed.image.calibration" else "embed.image.bulk"
