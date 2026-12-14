package app.luma.core.data.people

import app.luma.core.database.model.FaceConstraintEntity
import app.luma.core.database.model.FaceEntity
import app.luma.core.database.model.PersonEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DuplicatePersonMergerTest {
    @Test
    fun mixedProducerOnSamePhotoCannotHideBehindTheExemplar() {
        val a = face(1, 1, 1f, 0f)
        val b = face(2, 2, 1f, 0f)
        val other = a.copy(id = 3, embeddingProducer = "different")
        assertTrue(
            DuplicatePersonMerger.plan(
                    listOf(person(1), person(2)),
                    listOf(a, b, other),
                    emptyList(),
                )
                .isEmpty()
        )
    }

    @Test
    fun strongCompatibleDuplicatesMergeIntoTheLargerGroup() {
        val plan =
            DuplicatePersonMerger.plan(
                people = listOf(person(1), person(2)),
                faces =
                    listOf(
                        face(1, 1, 1f, 0f, 0f),
                        face(2, 1, 0f, 1f, 0f),
                        face(3, 2, 1f, 0f, 0f),
                    ),
                constraints = emptyList(),
            )

        assertEquals(listOf(PersonMerge(from = 2, into = 1, similarity = 1f)), plan)
    }

    @Test
    fun cannotLinkAndDistinctUserNamesAlwaysWin() {
        val people = listOf(person(1), person(2))
        val faces = listOf(face(1, 1, 1f, 0f), face(2, 2, 1f, 0f))
        val cannot = listOf(FaceConstraintEntity(1, 1, 2, FaceConstraintEntity.CANNOT_LINK, 0))
        assertTrue(DuplicatePersonMerger.plan(people, faces, cannot).isEmpty())
        assertTrue(
            DuplicatePersonMerger.plan(
                    listOf(person(1, "Alice"), person(2, "Bob")),
                    faces,
                    emptyList(),
                )
                .isEmpty()
        )
    }

    @Test
    fun planNeverChainsOrReusesAPerson() {
        // Three identical identities: several fragments may fold into one survivor, but a person
        // that survives must never be a later source, and no source may be reused. Chained plans
        // crashed ingestion with NotFound when a target had already been deleted.
        val plan =
            DuplicatePersonMerger.plan(
                people = listOf(person(1), person(2), person(3)),
                faces =
                    listOf(
                        face(1, 1, 1f, 0f),
                        face(2, 2, 1f, 0f),
                        face(3, 3, 1f, 0f),
                    ),
                constraints = emptyList(),
            )
        val sources = plan.map { it.from }
        assertEquals(sources.size, sources.distinct().size)
        assertTrue("a survivor must not be used as a source", plan.none { it.into in sources })
    }

    @Test
    fun unrelatedOrWeaklySimilarPeopleStaySeparate() {
        val plan =
            DuplicatePersonMerger.plan(
                listOf(person(1), person(2)),
                listOf(face(1, 1, 1f, 0f), face(2, 2, 0f, 1f)),
                emptyList(),
            )
        assertTrue(plan.isEmpty())
    }

    @Test
    fun coOccurrenceAndUncertainVectorsCannotAuthorizeAMerge() {
        val people = listOf(person(1), person(2))
        val first = face(1, 1, 1f, 0f)
        val second = face(2, 2, 1f, 0f)
        assertTrue(
            DuplicatePersonMerger.plan(people, listOf(first, second.copy(mediaId = 1)), emptyList())
                .isEmpty()
        )
        assertTrue(
            DuplicatePersonMerger.plan(
                    people,
                    listOf(first, second.copy(ambiguous = true)),
                    emptyList(),
                )
                .isEmpty()
        )
    }

    @Test
    fun corroboratedUnnamedDuplicateMergesIntoNamedIdentity() {
        val people = listOf(person(1, "Alice"), person(2))
        val faces =
            listOf(
                face(1, 1, 1f, 0f),
                face(2, 1, 1f, 0f),
                face(3, 2, 1f, 0f),
                face(4, 2, 1f, 0f),
                face(5, 2, 1f, 0f),
            )
        assertEquals(
            listOf(2L to 1L),
            DuplicatePersonMerger.plan(people, faces, emptyList()).map { it.from to it.into },
        )
    }

    @Test
    fun incompatibleOrUnknownProducersCannotAuthorizeAMerge() {
        val a = face(1, 1, 1f, 0f)
        val b = face(2, 2, 1f, 0f)
        assertTrue(
            DuplicatePersonMerger.plan(
                    listOf(person(1), person(2)),
                    listOf(a, b.copy(embeddingProducer = "other-producer")),
                    emptyList(),
                )
                .isEmpty()
        )
        assertTrue(
            DuplicatePersonMerger.plan(
                    listOf(person(1), person(2)),
                    listOf(a.copy(embeddingProducer = null), b.copy(embeddingProducer = null)),
                    emptyList(),
                )
                .isEmpty()
        )
    }

    @Test
    fun smallFragmentAdoptsIntoALargeIdentityAcrossPhotos() {
        val large = (1..30).map { face(it.toLong(), 1, 1f, 0f) }
        val small =
            listOf(
                face(100, 2, .6f, .8f),
                face(101, 2, .6f, .8f),
            )
        val plan =
            DuplicatePersonMerger.plan(listOf(person(1), person(2)), large + small, emptyList())
        assertEquals(listOf(2L to 1L), plan.map { it.from to it.into })
    }

    @Test
    fun aFarFragmentCentroidVetoesAdoption() {
        // 599's absorbed cap/suit identities: a few photos match the host, but the fragment's
        // centroid is far away. The photo evidence alone would adopt it; the centroid floor keeps
        // the outlier split intact.
        val large = (1..30).map { face(it.toLong(), 1, 1f, 0f) }
        val small =
            (0 until 15).map { index ->
                val id = 100L + index
                if (index < 3) face(id, 2, 1f, 0f) else face(id, 2, -0.2f, 0.98f)
            }
        assertTrue(
            "a foreign fragment must stay split",
            DuplicatePersonMerger.plan(listOf(person(1), person(2)), large + small, emptyList())
                .isEmpty(),
        )
    }

    @Test
    fun twoSmallLookalikesNeverAdoptEachOther() {
        // Both groups are the same size and only moderately similar: this is where siblings and
        // lookalikes live. The fragment path is asymmetric and must not fire.
        val a = listOf(face(1, 1, 1f, 0f), face(2, 1, 1f, 0f))
        val b = listOf(face(3, 2, .6f, .8f), face(4, 2, .6f, .8f))
        assertTrue(
            DuplicatePersonMerger.plan(listOf(person(1), person(2)), a + b, emptyList()).isEmpty()
        )
    }

    @Test
    fun fragmentAdoptionUsesCorroboratingPhotosOverOneHardAngle() {
        // A profile, reflection or collage panel can be a very low match in the one shared photo.
        // Two independent small photos and three large photos at the fragment edge still carry the
        // identity; a single hard angle must not veto it.
        val large = (1..30).map { face(it.toLong(), 1, 1f, 0f) }
        val small =
            listOf(
                face(2, 2, 0f, 1f), // same photo as large face 2, deliberately different angle
                face(100, 2, .6f, .8f),
                face(101, 2, .6f, .8f),
            )
        val plan =
            DuplicatePersonMerger.plan(listOf(person(1), person(2)), large + small, emptyList())
        assertEquals(listOf(2L to 1L), plan.map { it.from to it.into })
    }

    @Test
    fun fragmentAdoptionNeedsAMarginOverTheRunnerUp() {
        val largeA = (1..30).map { face(it.toLong(), 1, 1f, 0f) }
        val largeB = (100..129).map { face(it.toLong(), 2, 1f, 0f) }
        val small = listOf(face(200, 3, .6f, .8f), face(201, 3, .6f, .8f))
        val plan =
            DuplicatePersonMerger.plan(
                listOf(person(1), person(2), person(3)),
                largeA + largeB + small,
                emptyList(),
            )
        assertTrue(
            "an ambiguous runner-up must block fragment adoption",
            plan.none { it.from == 3L || it.into == 3L },
        )
    }

    @Test
    fun fragmentAdoptionNeverCollapsesDistinctNames() {
        val large = (1..30).map { face(it.toLong(), 1, 1f, 0f) }
        val small = listOf(face(100, 2, .6f, .8f), face(101, 2, .6f, .8f))
        assertTrue(
            DuplicatePersonMerger.plan(
                    listOf(person(1, "Alice"), person(2, "Bob")),
                    large + small,
                    emptyList(),
                )
                .isEmpty()
        )
    }

    @Test
    fun fragmentAdoptionNeverMergesLowConfidenceObjectFaces() {
        // Mixed object/plant/artwork clusters can have a coherent mean but are not people. The
        // fragment path only counts detections that meet the same seed confidence as the refiner.
        val large = (1..30).map { face(it.toLong(), 1, 1f, 0f) }
        val small =
            listOf(
                face(100, 2, .6f, .8f)
                    .copy(
                        quality = 0.70f,
                        embeddingProducer = "faces.yunet-arcface_r50",
                    ),
                face(101, 2, .6f, .8f)
                    .copy(
                        quality = 0.72f,
                        embeddingProducer = "faces.yunet-arcface_r50",
                    ),
            )
        assertTrue(
            DuplicatePersonMerger.plan(
                    listOf(person(1), person(2)),
                    large.map { it.copy(embeddingProducer = "faces.yunet-arcface_r50") } + small,
                    emptyList(),
                )
                .isEmpty()
        )
    }

    @Test
    fun aMediumDuplicatePairFromTheCatalogMerges() {
        // 2384 (18 photos) and 2507 (12 photos) are the same bearded man; measured centroid .775
        // and best cross-photo link .735, disjoint photos, one producer, no constraints. The
        // fragment path needs a 30-photo host, so this pair must merge on the general path.
        val large = (1..18).map { face(it.toLong(), 1, 1f, 0f) }
        val medium = (100..111).map { face(it.toLong(), 2, 0.735f, 0.678f) }
        val plan =
            DuplicatePersonMerger.plan(
                listOf(person(1, photoCount = 18), person(2, photoCount = 12)),
                large + medium,
                emptyList(),
            )
        assertEquals(listOf(2L to 1L), plan.map { it.from to it.into })
    }

    private fun person(id: Long, name: String? = null, photoCount: Int = 1) =
        PersonEntity(id, name, null, false, photoCount, false, false, 0, 0, 0)

    private fun face(id: Long, personId: Long, vararg values: Float): FaceEntity =
        FaceEntity(
            id = id,
            mediaId = id,
            boxLeft = 0f,
            boxTop = 0f,
            boxRight = 0.2f,
            boxBottom = 0.2f,
            quality = 0.9f,
            sizePx = 100,
            frontal = true,
            sharp = true,
            occluded = false,
            personId = personId,
            clusterId = personId,
            assignment = 1,
            ambiguous = false,
            sortKey = 0,
            embedding = ByteArray(values.size) { (values[it] * 127).toInt().toByte() },
            createdAtMillis = 0,
            embeddingProducer = "test-producer",
            embeddingRevision = 0,
        )
}
