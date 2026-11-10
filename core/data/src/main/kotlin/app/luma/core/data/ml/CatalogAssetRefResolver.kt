package app.luma.core.data.ml

import app.luma.core.database.dao.MediaDao
import app.luma.core.ml.api.AssetId
import app.luma.core.ml.api.AssetRef
import app.luma.core.ml.client.AssetRefResolver
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject

/** Bounded catalog reads; inaccessible or hidden originals never reach the ML process. */
@Inject
@ContributesBinding(AppScope::class)
class CatalogAssetRefResolver(private val dao: MediaDao) : AssetRefResolver {
    override suspend fun resolve(ids: List<AssetId>): List<AssetRef> =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            ids.chunked(256).flatMap { batch ->
                dao.byIds(batch.map { it.value })
                    .filter { it.accessible == 1 && it.hidden == 0 }
                    .map {
                        AssetRef(
                            AssetId(it.id),
                            it.uri,
                            it.revision,
                            it.sizeBytes,
                            it.dateModifiedMillis,
                            it.orientationDegrees,
                            it.mimeType,
                            null,
                            it.relativePath?.contains("Screenshots", ignoreCase = true) == true,
                            it.widthPx,
                            it.heightPx,
                        )
                    }
            }
        }
}
