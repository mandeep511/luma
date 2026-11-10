package app.luma.feature.folders

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import app.luma.core.data.MediaRepository
import app.luma.core.imageloading.ThumbnailPipeline
import app.luma.core.imageloading.compose.ThumbnailPainter
import app.luma.core.imageloading.compose.thumbnail
import app.luma.core.model.MediaId
import java.util.concurrent.ConcurrentHashMap

/** What the thumbnail pipeline needs to draw a cover: the folder row only stores the media id. */
@Immutable public data class CoverRef(val uri: String, val revision: Long)

/**
 * Resolves cover media ids to thumbnail coordinates lazily and once. The folder list stays a cheap
 * catalog read (ids only); a card resolves its own cover when it first composes, so only visible
 * cards ever touch the catalog (hundreds of folders never cost hundreds of lookups on open).
 */
public class CoverRefs(private val media: MediaRepository) {
    private val cache = ConcurrentHashMap<Long, CoverRef>()

    public fun peek(mediaId: Long): CoverRef? = cache[mediaId]

    public suspend fun resolve(mediaId: Long): CoverRef? {
        cache[mediaId]?.let {
            return it
        }
        val item = media.item(MediaId(mediaId)) ?: return null
        // Tiny entries; the clear is a backstop against a pathological library, not a policy.
        if (cache.size > MAX_ENTRIES) cache.clear()
        return CoverRef(item.uri, item.revision).also { cache[mediaId] = it }
    }

    private companion object {
        const val MAX_ENTRIES = 4096
    }
}

/**
 * Per-card cover state. The painter is created once per card binding. [ref] flips once from null to
 * the resolved value, which recomposes only the card that owns this binding.
 */
@Stable
internal class CoverBinding(initial: CoverRef?) {
    val painter = ThumbnailPainter()
    var ref: CoverRef? by mutableStateOf(initial)
}

@Composable
internal fun rememberCover(coverMediaId: Long, covers: CoverRefs): CoverBinding {
    val binding = remember(coverMediaId) { CoverBinding(covers.peek(coverMediaId)) }
    if (coverMediaId != 0L && binding.ref == null) {
        LaunchedEffect(binding) { binding.ref = covers.resolve(coverMediaId) }
    }
    return binding
}

/** Attaches the thumbnail request for a cover (mediaId 0 clears the painter: neutral cover). */
internal fun Modifier.coverThumbnail(
    pipeline: ThumbnailPipeline,
    binding: CoverBinding,
    coverMediaId: Long,
    sizePx: Int,
): Modifier {
    val ref = binding.ref
    return thumbnail(
        pipeline = pipeline,
        painter = binding.painter,
        mediaId = if (ref == null) 0L else coverMediaId,
        revision = ref?.revision ?: 0L,
        rotationDegrees = 0,
        uri = ref?.uri.orEmpty(),
        sizePx = sizePx,
    )
}
