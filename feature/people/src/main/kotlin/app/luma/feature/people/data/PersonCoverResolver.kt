package app.luma.feature.people.data

import app.luma.core.data.MediaRepository
import app.luma.core.data.api.PeopleRepository
import app.luma.core.model.FaceId
import app.luma.core.model.MediaId
import app.luma.core.model.NormBox
import app.luma.core.model.Person
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * Turns a [Person]'s cover ids into a drawable [FaceRef] (photo uri, revision, orientation, face
 * box). The contract only carries ids, so this joins the catalog and the face table once per cover
 * and remembers the answer.
 */
interface PersonCoverResolver {
    /** Cached answer, or null when not resolved yet. Main-safe, no I/O. */
    fun peek(person: Person): FaceRef?

    /** Resolves (off the main thread inside the repositories) and caches. Null when unavailable. */
    suspend fun cover(person: Person): FaceRef?

    /** The displayable uri of one photo (manual tagging), or null when it is gone. */
    suspend fun mediaUri(mediaId: MediaId): String?
}

/**
 * Optional seam for fixtures whose media are not in the catalog: the in-memory People repository
 * names a synthetic uri for its fake photos so covers still draw.
 */
interface SyntheticMediaSource {
    fun syntheticUri(mediaId: MediaId): String?
}

@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class CatalogPersonCoverResolver(
    private val people: PeopleRepository,
    private val media: MediaRepository,
) : PersonCoverResolver {
    private val resolved = ConcurrentHashMap<CoverKey, FaceRef>()
    private val gate = Semaphore(RESOLVE_PERMITS)

    private data class CoverKey(val faceId: Long, val mediaId: Long)

    private fun keyOf(person: Person): CoverKey? {
        val mediaId = person.coverMediaId ?: return null
        return CoverKey(person.coverFaceId?.value ?: NO_FACE, mediaId.value)
    }

    override fun peek(person: Person): FaceRef? =
        keyOf(person)?.let { resolved[it] }?.takeIf { it !== Missing }

    override suspend fun cover(person: Person): FaceRef? {
        val key = keyOf(person) ?: return null
        resolved[key]?.let {
            return it.takeIf { ref -> ref !== Missing }
        }
        val ref = gate.withPermit { resolve(key, person.coverFaceId) }
        if (resolved.size > MAX_ENTRIES) resolved.clear()
        resolved[key] = ref ?: Missing
        return ref
    }

    // A fixture's ids are its own (they may collide with real catalog ids), so it answers first.
    private fun synthetic(mediaId: MediaId): String? =
        (people as? SyntheticMediaSource)?.syntheticUri(mediaId)

    override suspend fun mediaUri(mediaId: MediaId): String? =
        synthetic(mediaId) ?: media.item(mediaId)?.uri

    private suspend fun resolve(key: CoverKey, faceId: FaceId?): FaceRef? {
        val mediaId = MediaId(key.mediaId)
        val fake = synthetic(mediaId)
        val item = if (fake == null) media.item(mediaId) else null
        val uri = fake ?: item?.uri ?: return null
        val box: NormBox =
            if (faceId == null) NormBox.Full
            else
                people.observeFacesIn(mediaId).first().firstOrNull { it.id == faceId }?.box
                    ?: NormBox.Full
        return FaceRef(
            faceId = faceId?.value ?: -key.mediaId,
            mediaId = key.mediaId,
            uri = uri,
            revision = item?.revision ?: 0L,
            orientationDegrees = item?.orientationDegrees ?: FaceRef.ORIENTATION_UNKNOWN,
            box = box,
        )
    }

    private companion object {
        const val NO_FACE = Long.MIN_VALUE
        const val RESOLVE_PERMITS = 4
        const val MAX_ENTRIES = 2_048
        val Missing = FaceRef(0, 0, "", 0, 0, NormBox.Full)
    }
}
