package app.luma.core.data.people

import app.luma.core.database.dao.PeopleDao
import app.luma.core.model.FaceAssignment
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

/**
 * Debug-only bridge from the catalog's face rows to [FaceThresholdCalibration].
 *
 * Kept out of [PeopleRepository]: calibration is a measurement surface, not a feature the product
 * calls, and it must not widen the repository contract that People and the fixture implement.
 * Embeddings are user-confirmed assignment labels plus the derived int8 vectors; no image is read.
 */
interface FaceCalibrationSource {
    suspend fun report(producer: String): FaceThresholdReport
}

@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class CatalogFaceCalibrationSource(private val dao: PeopleDao) : FaceCalibrationSource {
    override suspend fun report(producer: String): FaceThresholdReport {
        val rows = dao.calibrationFaces(MAX_FACES, producer)
        val mustLink = dao.mustLinkFaceIds().toHashSet()
        val named =
            rows.filter { !it.name.isNullOrBlank() }.mapNotNull { it.personId }.distinct().size
        val faces = rows.mapNotNull { row ->
            val bytes = row.embedding ?: return@mapNotNull null
            CalibrationFace(
                faceId = row.id,
                mediaId = row.mediaId,
                personId = row.personId,
                confirmed =
                    row.assignment == FaceAssignment.Confirmed.ordinal || row.id in mustLink,
                embedding = bytes,
            )
        }
        return FaceThresholdCalibration.analyse(producer, faces, named)
    }

    private companion object {
        /** Bounded sample: the library's whole face table is a few thousand rows today. */
        const val MAX_FACES = 20_000
    }
}
