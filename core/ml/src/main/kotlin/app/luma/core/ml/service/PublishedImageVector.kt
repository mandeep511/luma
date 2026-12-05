package app.luma.core.ml.service

/** A duplicate can join after an in-flight batch captured its vector-write owner list. */
internal suspend fun publishedImageVector(
    asset: Long,
    sequence: Long,
    read: (Long, Long) -> FloatArray?,
    sharedOwners: suspend () -> List<Long>,
): FloatArray? {
    read(asset, sequence)?.let {
        return it
    }
    for (owner in sharedOwners()) {
        if (owner != asset)
            read(owner, sequence)?.let {
                return it
            }
    }
    return null
}
