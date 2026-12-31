package app.luma.feature.folders

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import app.luma.core.imageloading.LoadPriority
import app.luma.core.imageloading.ThumbnailKey
import app.luma.core.imageloading.ThumbnailPipeline
import app.luma.core.imageloading.ThumbnailRequest
import app.luma.core.imageloading.compose.ThumbnailPainter
import app.luma.core.imageloading.compose.thumbnail
import app.luma.core.model.CoverImage

/**
 * The painter for one card's cover, remembered per cover identity so a card keeps its painter while
 * the list scrolls and a new revision gets a fresh one.
 */
@Composable
internal fun rememberCoverPainter(cover: CoverImage?): ThumbnailPainter =
    remember(cover?.mediaId, cover?.revision) { ThumbnailPainter() }

/**
 * Attaches the cover request. The coordinates are already on the row (resolved by the same catalog
 * query that lists the folder or collection), so the thumbnail node peeks the memory cache in the
 * same frame the card first composes. A returning page therefore paints its covers instead of
 * showing empty cards until a second catalog trip lands.
 */
internal fun Modifier.coverThumbnail(
    pipeline: ThumbnailPipeline,
    painter: ThumbnailPainter,
    cover: CoverImage?,
    sizePx: Int,
): Modifier =
    thumbnail(
        pipeline = pipeline,
        painter = painter,
        mediaId = cover?.mediaId?.value ?: 0L,
        revision = cover?.revision ?: 0L,
        rotationDegrees = cover?.rotationDegrees ?: 0,
        uri = cover?.uri.orEmpty(),
        sizePx = sizePx,
    )

internal fun CoverImage.prefetchRequest(sizePx: Int) =
    ThumbnailRequest(
        ThumbnailKey(mediaId, revision, rotationDegrees),
        uri,
        sizePx,
        sizePx,
        LoadPriority.Prefetch,
    )
