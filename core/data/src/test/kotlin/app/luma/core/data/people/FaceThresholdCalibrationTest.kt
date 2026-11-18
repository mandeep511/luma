package app.luma.core.data.people

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure aggregator tests: no Room, no Android, no model. The numbers below are constructed, so the
 * test checks the arithmetic and the honesty rules (confirmed labels only, null metrics on thin
 * samples), not a real embedding space.
 */
class FaceThresholdCalibrationTest {
    @Test
    fun unconfirmedSamePhotoObservationsDoNotInventNegativeLabels() {
        val rows =
            listOf(
                face(1, media = 1, person = null, confirmed = false, vector = unit(1f, 0f)),
                face(2, media = 1, person = null, confirmed = false, vector = unit(1f, 0f)),
            )
        val report = FaceThresholdCalibration.analyse("test@1", rows, namedPeople = 0)
        assertEquals(0, report.samePhotoDifferentPerson.pairs)
        assertEquals(0, report.different.pairs)
        assertNull(report.recommendedThreshold)
    }

    @Test
    fun sameIdentityPairsComeOnlyFromConfirmedFaces() {
        val faces =
            listOf(
                face(1, media = 10, person = 7, confirmed = true, vector = unit(1f, 0f, 0f)),
                face(2, media = 11, person = 7, confirmed = true, vector = unit(0.98f, 0.2f, 0f)),
                // A suggested face of the same person is not a label and must not join the same
                // set.
                face(3, media = 12, person = 7, confirmed = false, vector = unit(1f, 0f, 0f)),
                face(4, media = 13, person = 9, confirmed = true, vector = unit(0f, 1f, 0f)),
            )

        val report =
            FaceThresholdCalibration.analyse(
                producer = "test@1",
                faces = faces,
                namedPeople = 0,
            )

        assertEquals(2, report.confirmedPeople)
        assertEquals(3, report.confirmedFaces)
        assertEquals("one same-person pair (7's two confirmed faces)", 1, report.same.pairs)
        assertEquals(
            "two confirmed people: two faces of person 7 against one of person 9",
            2,
            report.different.pairs,
        )
        assertTrue(
            "same identity scores above the different-identity pair",
            report.same.p50!! > report.different.p50!!,
        )
        assertNull("one pair cannot support an EER", report.eer)
        assertNull("too few pairs for a recommendation", report.recommendedThreshold)
    }

    @Test
    fun facesInOnePhotoAreNegativesUnlessTheyAreTheSameConfirmedPerson() {
        val faces =
            listOf(
                face(1, media = 10, person = 7, confirmed = true, vector = unit(1f, 0f, 0f)),
                face(2, media = 10, person = 8, confirmed = true, vector = unit(0f, 1f, 0f)),
                // A mirror/reflection duplicate: both confirmed for person 7 in one photo.
                face(3, media = 10, person = 7, confirmed = true, vector = unit(1f, 0f, 0f)),
            )

        val report = FaceThresholdCalibration.analyse("test@1", faces, namedPeople = 0)

        // Pairs: (1,2) and (2,3) are different people; (1,3) is excluded.
        assertEquals(2, report.samePhotoDifferentPerson.pairs)
        assertEquals(1, report.same.pairs)
    }

    @Test
    fun mixedDimensionsAreSkippedRatherThanCompared() {
        val faces =
            listOf(
                face(1, media = 1, person = 7, confirmed = true, vector = unit(1f, 0f)),
                face(2, media = 2, person = 7, confirmed = true, vector = unit(1f, 0f, 0f)),
            )

        val report = FaceThresholdCalibration.analyse("test@1", faces, namedPeople = 0)

        assertEquals(0, report.same.pairs)
        assertEquals(0, report.different.pairs)
    }

    @Test
    fun separatedDistributionsProduceAnEerAndARecommendation() {
        val faces = ArrayList<CalibrationFace>()
        // 12 faces of person 1, 12 of person 2, in two clusters ~orthogonal to each other.
        for (i in 0 until 12) {
            faces +=
                face(
                    id = i + 1L,
                    media = i.toLong(),
                    person = 1,
                    confirmed = true,
                    vector = unit(1f, 0.02f * i, 0f),
                )
            faces +=
                face(
                    id = 100L + i,
                    media = i.toLong(),
                    person = 2,
                    confirmed = true,
                    vector = unit(0f, 0.02f * i, 1f),
                )
        }

        val report = FaceThresholdCalibration.analyse("test@1", faces, namedPeople = 2)

        assertEquals(132, report.same.pairs) // 2 * C(12,2)
        assertEquals(144, report.different.pairs)
        assertTrue("EER is computable at this sample", report.eer != null)
        assertTrue("well-separated spaces have a low EER", report.eer!! < 0.2f)
        assertTrue("two clusters are separable", report.recommendedThreshold != null)
        assertTrue(
            "the recommendation must sit between the impostor ceiling and the genuine floor",
            report.recommendedThreshold!! <= report.same.p05!!,
        )
    }

    @Test
    fun reportNeverInventsMetricsForAThinSample() {
        val faces =
            listOf(
                face(1, media = 1, person = 1, confirmed = true, vector = unit(1f, 0f, 0f)),
                face(2, media = 2, person = 1, confirmed = true, vector = unit(1f, 0.1f, 0f)),
                face(3, media = 3, person = 2, confirmed = true, vector = unit(0f, 1f, 0f)),
            )

        val report = FaceThresholdCalibration.analyse("test@1", faces, namedPeople = 0)

        assertNull(report.eer)
        assertNull(report.tarAtFmr1e3)
        assertNull(report.tarAtFmr1e4)
        assertNull(report.recommendedThreshold)
        assertTrue(report.note.contains("conservative"))
        assertTrue(report.format().contains("recommended=n/a"))
    }

    private fun face(
        id: Long,
        media: Long,
        person: Long?,
        confirmed: Boolean,
        vector: FloatArray,
    ) =
        CalibrationFace(
            faceId = id,
            mediaId = media,
            personId = person,
            confirmed = confirmed,
            embedding = int8(vector),
        )

    private fun unit(vararg values: Float): FloatArray {
        var sum = 0f
        for (v in values) sum += v * v
        val inverse = 1f / kotlin.math.sqrt(sum)
        return FloatArray(values.size) { values[it] * inverse }
    }

    private fun int8(values: FloatArray): ByteArray =
        ByteArray(values.size) { (values[it] * 127f).toInt().coerceIn(-127, 127).toByte() }
}
