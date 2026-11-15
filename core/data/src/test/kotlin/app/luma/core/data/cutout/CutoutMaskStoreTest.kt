package app.luma.core.data.cutout

import app.luma.core.model.MediaId
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The disk mask cache is the reason the first long-press is instant and the second open of a photo
 * costs no inference. It is seeded whether or not the gate glows, keyed by revision and model, and
 * bounded independently of the thumbnail cache.
 */
class CutoutMaskStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun mask(
        id: Long = 1,
        revision: Long = 7,
        side: Int = 8,
        verdict: Verdict = Verdict.Glow,
    ): CachedMask {
        val alpha = ByteArray(side * side) { i -> if (i % 3 == 0) 255.toByte() else 12.toByte() }
        return CachedMask(
            id = MediaId(id),
            revision = revision,
            model = "ormbg@test",
            width = side,
            height = side,
            alpha = alpha,
            contour = floatArrayOf(0.1f, 0.2f, 0.9f, 0.8f),
            stats =
                GateStats(
                    ambiguousFraction = 0.011f,
                    areaFraction = 0.34f,
                    borderContact = 0.02f,
                    largestComponentShare = 0.97f,
                    largeComponents = 1,
                    bboxSpanX = 0.55f,
                    bboxSpanY = 0.61f,
                    frameAspect = 0.75f,
                ),
            verdict = verdict,
        )
    }

    private fun store() =
        CutoutMaskStore(
            root = File(tmp.root, CutoutMaskStore.DIRECTORY),
            model = "ormbg@test",
        )

    @Test
    fun aWrittenMaskRoundTripsAlphaContourStatsAndVerdict() {
        val store = store()
        val original = mask(verdict = Verdict.Silent(SilentReason.BelowGlowBand))
        store.write(original)

        val read = store.read(original.id, original.revision)
        assertNotNull(read)
        read!!
        assertArrayEquals(original.alpha, read.alpha)
        assertArrayEquals(original.contour, read.contour, 0.0001f)
        assertEquals(0.011f, read.stats.ambiguousFraction, 0.0001f)
        assertEquals(0.34f, read.stats.areaFraction, 0.0001f)
        assertEquals(0.61f, read.stats.bboxSpanY, 0.0001f)
        assertEquals(Verdict.Silent(SilentReason.BelowGlowBand), read.verdict)
    }

    @Test
    fun aGlowVerdictSurvivesTheSidecar() {
        val store = store()
        val m = mask(verdict = Verdict.Glow)
        store.write(m)
        assertEquals(Verdict.Glow, store.read(m.id, m.revision)?.verdict)
    }

    @Test
    fun aNewRevisionIsAMiss() {
        val store = store()
        store.write(mask(revision = 7))
        assertNull(store.read(MediaId(1), 8))
    }

    @Test
    fun anAbsentEntryIsAMissNotAFailure() {
        assertNull(store().read(MediaId(99), 1))
    }

    @Test
    fun theLruKeepsTheNewestEntriesAndEvictsTheOldest() {
        val store =
            CutoutMaskStore(
                root = File(tmp.root, CutoutMaskStore.DIRECTORY),
                model = "ormbg@test",
                maxEntries = 2,
                maxBytes = 24L * 1024 * 1024,
            )
        store.write(mask(id = 1))
        Thread.sleep(5)
        store.write(mask(id = 2))
        Thread.sleep(5)
        store.write(mask(id = 3))

        val survivors =
            (1L..3L).filter { store.read(MediaId(it), 7) != null }
        assertTrue("oldest entry should be evicted: $survivors", 1L !in survivors)
        assertEquals(2, survivors.size)
    }

    @Test
    fun theByteBudgetAlsoEvicts() {
        val store =
            CutoutMaskStore(
                root = File(tmp.root, CutoutMaskStore.DIRECTORY),
                model = "ormbg@test",
                maxEntries = 64,
                maxBytes = 1,
            )
        store.write(mask(id = 1))
        store.write(mask(id = 2))
        assertNull(store.read(MediaId(1), 7))
        assertNull(store.read(MediaId(2), 7))
    }

    @Test
    fun aCorruptEntryIsDiscardedAndReadsAsAMiss() {
        val store = store()
        store.write(mask(id = 4))
        File(storeDir(), "${storeFileStem(4)}.json").writeText("{not json")

        assertNull(store.read(MediaId(4), 7))
        assertTrue(
            "a corrupt sidecar must be deleted, not retried forever",
            !File(storeDir(), "${storeFileStem(4)}.json").exists(),
        )
    }

    private fun storeDir() = File(tmp.root, CutoutMaskStore.DIRECTORY)

    private fun storeFileStem(id: Long) = "$id-7-ormbg@test"
}
