package app.luma.core.data.people

import app.luma.core.database.model.FaceEntity
import java.util.Random
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Randomized generalization check: the grouping rules must separate identities and foreign series
 * on synthetic vectors, not just the owner's catalog. This is mechanism evidence, not accuracy.
 */
class PeopleBatchGeneralizationTest {
    @Test
    fun identitiesAndForeignSeriesSeparateOnSyntheticData() {
        val random = Random(20261127)
        val dimension = 256
        fun unit(): DoubleArray {
            val v = DoubleArray(dimension) { random.nextGaussian() }
            val norm = sqrt(v.sumOf { it * it })
            return DoubleArray(dimension) { v[it] / norm }
        }

        fun face(id: Long, label: Int, base: DoubleArray): Pair<FaceEntity, Int> {
            val noise = 0.32 / sqrt(dimension.toDouble())
            val v = DoubleArray(dimension) { base[it] + noise * random.nextGaussian() }
            val norm = sqrt(v.sumOf { it * it })
            val bytes = ByteArray(dimension) {
                ((v[it] / norm) * 126.0).toInt().toByte()
            }
            val entity =
                FaceEntity(
                    id = id,
                    mediaId = id,
                    boxLeft = .1f,
                    boxTop = .1f,
                    boxRight = .3f,
                    boxBottom = .3f,
                    quality = .95f,
                    sizePx = 120,
                    frontal = true,
                    sharp = true,
                    occluded = false,
                    personId = null,
                    clusterId = null,
                    assignment = 1,
                    ambiguous = false,
                    sortKey = id,
                    embedding = bytes,
                    createdAtMillis = 1L,
                    embeddingProducer = PRODUCER,
                    embeddingRevision = 1L,
                )
            return entity to label
        }

        val faces = ArrayList<FaceEntity>()
        val truth = HashMap<Long, Int>()
        var id = 1L
        var label = 0
        repeat(12) {
            val base = unit()
            repeat(20) {
                val (entity, tag) = face(id, label, base)
                faces += entity
                truth[id] = tag
                id++
            }
            label++
        }
        // Four foreign multi-photo series and two isolated faces: none belongs to an identity.
        repeat(4) {
            val base = unit()
            repeat(5) {
                val (entity, tag) = face(id, label, base)
                faces += entity
                truth[id] = tag
                id++
            }
            label++
        }
        repeat(2) {
            val (entity, tag) = face(id, label, unit())
            faces += entity
            truth[id] = tag
            id++
            label++
        }

        val result = PeopleBatch.apply(faces = faces, constraints = emptyList(), producer = PRODUCER)
        val cluster = result.rows.associate { it.id to it.clusterId }

        var sameTrue = 0L
        var sameCluster = 0L
        var both = 0L
        val ids = faces.map { it.id }
        for (i in ids.indices) {
            for (j in i + 1 until ids.size) {
                val a = ids[i]
                val b = ids[j]
                val t = truth.getValue(a) == truth.getValue(b)
                val c = cluster[a] != null && cluster[a] == cluster[b]
                if (t) sameTrue++
                if (c) sameCluster++
                if (t && c) both++
            }
        }
        val precision = if (sameCluster == 0L) 1.0 else both.toDouble() / sameCluster
        val recall = if (sameTrue == 0L) 1.0 else both.toDouble() / sameTrue
        println("synthetic precision=$precision recall=$recall clusters=${result.clusters}")
        assertTrue("precision $precision", precision >= 0.97)
        assertTrue("recall $recall", recall >= 0.97)
        assertEquals("12 identities + 4 series + 2 singletons", 18, result.clusters)
    }

    private companion object {
        const val PRODUCER = "test.generalization"
    }
}
