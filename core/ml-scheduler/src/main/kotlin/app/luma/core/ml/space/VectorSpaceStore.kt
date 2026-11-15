package app.luma.core.ml.space

import app.luma.core.ml.api.ImageVectorPage

/**
 * Bridges the pure space identity to the catalog's `media_vectors.model` column.
 *
 * The catalog is the searchable corpus; the runtime's mmap index is only the delivery WAL. Tagging
 * every row with its space keeps the ~1,051 CPU-space vectors that already exist: when the GPU space
 * is published, those rows keep their `model` value and stop matching the active store id, so they
 * are excluded from ranking without being deleted. Dropping them is a separate explicit step
 * ([ImageVectorPage] never triggers it), which is what makes rollback possible.
 */
public object VectorSpaceStore {
    public fun id(space: VectorSpace): String =
        ImageVectorPage.imageStoreId(space.marker(), space.backend, space.prep)

    public fun isSupported(id: String): Boolean = ImageVectorPage.isSupportedStoreId(id)

    /** Marker of a qualified store id (`MODEL@marker`), or null for the legacy CPU id. */
    public fun markerOf(id: String): String? =
        if (id.startsWith("${ImageVectorPage.MODEL}@")) {
            id.removePrefix("${ImageVectorPage.MODEL}@").takeIf { it.isNotBlank() }
        } else {
            null
        }
}
