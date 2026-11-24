package app.luma.feature.viewer.text

import app.luma.core.data.api.MediaDetailsRepository
import app.luma.core.model.CommittedText
import app.luma.core.model.MediaItem
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.flow.Flow

/**
 * The committed OCR row for one photo, and nothing else. The on-photo text gesture needs this on
 * every settled page (to arbitrate long-press and to expose the text to TalkBack), so it must not
 * drag the details sheet's provenance, faces and collections queries along with it.
 */
fun interface ViewerTextSource {
    /** One indexed read per revision; null when no read is stored. Never runs OCR. */
    fun observe(item: MediaItem): Flow<CommittedText?>

    /** Explicit gesture fallback for a photo whose OCR has not been delivered. */
    suspend fun readNow(item: MediaItem): CommittedText? = null
}

@Inject
@ContributesBinding(AppScope::class)
class RepositoryViewerTextSource(
    private val details: MediaDetailsRepository,
    private val ml: app.luma.core.data.ml.MlGateway,
) : ViewerTextSource {
    override suspend fun readNow(item: MediaItem): CommittedText? =
        ml.readPhotoText(item.id, item.revision)

    override fun observe(item: MediaItem): Flow<CommittedText?> = details.observeText(item.id)
}
