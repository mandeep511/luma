package app.luma.core.telemetry

import app.luma.core.telemetry.codec.Accumulator
import app.luma.core.telemetry.codec.Block
import app.luma.core.telemetry.codec.ByteSink
import app.luma.core.telemetry.codec.ByteSource
import app.luma.core.telemetry.codec.DefKind
import app.luma.core.telemetry.codec.Dictionary
import app.luma.core.telemetry.codec.Framing
import app.luma.core.telemetry.codec.SeriesDef
import java.util.Random
import org.junit.Test

class CodecTest {
    private val rnd = Random(11)

    private fun randomBlock(start: Long): Block {
        fun ids(max: Int): IntArray = (1..max).filter { rnd.nextInt(3) == 0 }.toIntArray()
        val c = ids(300)
        val g = ids(60)
        val h = ids(100)
        return Block(
                windowStartMin = start,
                durationSec = 55 + rnd.nextInt(10),
                flags = rnd.nextInt(32),
                counterIds = c,
                counterValues = LongArray(c.size) { 1L + (rnd.nextLong() ushr rnd.nextInt(60)) },
                gaugeIds = g,
                gaugeLast = LongArray(g.size) { rnd.nextLong() shr rnd.nextInt(60) },
                gaugeMax = LongArray(g.size) { rnd.nextLong() ushr rnd.nextInt(60) },
                histIds = h,
                histBuckets =
                    Array(h.size) {
                        (0 until 80)
                            .filter { rnd.nextInt(6) == 0 }
                            .toIntArray()
                            .let { if (it.isEmpty()) intArrayOf(3) else it }
                    },
                histCounts = Array(h.size) { LongArray(0) },
                histSums = LongArray(h.size) { 1L + (rnd.nextLong() ushr rnd.nextInt(60)) },
            )
            .let { b ->
                val counts =
                    Array(b.histIds.size) { i ->
                        LongArray(b.histBuckets[i].size) { 1L + rnd.nextInt(1000) }
                    }
                Block(
                    b.windowStartMin,
                    b.durationSec,
                    b.flags,
                    b.counterIds,
                    b.counterValues,
                    b.gaugeIds,
                    b.gaugeLast,
                    b.gaugeMax,
                    b.histIds,
                    b.histBuckets,
                    counts,
                    b.histSums,
                )
            }
    }

    @Test
    fun varintAndZigzagRoundTripIncludingExtremes() {
        val values =
            arrayListOf(0L, 1L, 127L, 128L, 16383L, 16384L, Long.MAX_VALUE, Long.MIN_VALUE, -1L)
        repeat(5000) { values.add(rnd.nextLong() shr rnd.nextInt(64)) }
        val sink = ByteSink(16)
        for (v in values) {
            sink.varint(v)
            sink.zigzag(v)
        }
        val src = ByteSource(sink.toByteArray())
        for (v in values) {
            assertEquals(v, src.varint())
            assertEquals(v, src.zigzag())
        }
        assertEquals(0, src.remaining)
        // Small values stay small: that is the point of the format.
        val one = ByteSink().also { it.varint(100L) }
        assertEquals(1, one.size)
    }

    @Test
    fun blocksRoundTripThroughTheCodec() {
        repeat(200) { n ->
            val b = randomBlock(29_000_000L + n)
            val out = ByteSink()
            Block.encode(b, out, ByteSink())
            val back = Block.decodeAll(out.toByteArray())
            assertEquals(1, back.size)
            assertTrue(b.contentEquals(back[0]), "round trip mismatch at $n")
        }
    }

    @Test
    fun manyBlocksInOneBufferDecodeInOrder() {
        val blocks = (0 until 50).map { randomBlock(100L + it) }
        val out = ByteSink()
        val scratch = ByteSink()
        for (b in blocks) Block.encode(b, out, scratch)
        val back = Block.decodeAll(out.toByteArray())
        assertEquals(50, back.size)
        for (i in blocks.indices) assertTrue(blocks[i].contentEquals(back[i]))
    }

    @Test
    fun truncatedTailIsIgnoredAndEarlierBlocksSurvive() {
        val blocks = (0 until 6).map { randomBlock(10L + it) }
        val out = ByteSink()
        val scratch = ByteSink()
        val ends = ArrayList<Int>()
        for (b in blocks) {
            Block.encode(b, out, scratch)
            ends.add(out.size)
        }
        for (cut in listOf(ends[4] + 1, ends[4] + 7, ends[5] - 1, ends[5] - 4)) {
            val back = Block.decodeAll(out.buf.copyOf(cut))
            assertEquals(5, back.size, "cut=$cut")
            for (i in 0 until 5) assertTrue(blocks[i].contentEquals(back[i]))
        }
    }

    @Test
    fun crcCorruptionSkipsOnlyTheBadBlock() {
        val blocks = (0 until 5).map { randomBlock(10L + it) }
        val out = ByteSink()
        val scratch = ByteSink()
        val starts = ArrayList<Int>()
        for (b in blocks) {
            starts.add(out.size)
            Block.encode(b, out, scratch)
        }
        for (victim in 0 until 5) {
            val bytes = out.toByteArray()
            val mid = starts[victim] + 10
            bytes[mid] = (bytes[mid].toInt() xor 0x55).toByte()
            val back = Block.decodeAll(bytes)
            assertEquals(4, back.size, "victim=$victim")
            val expected = blocks.filterIndexed { i, _ -> i != victim }
            for (i in expected.indices) assertTrue(
                expected[i].contentEquals(back[i]),
                "victim=$victim block=$i",
            )
        }
    }

    @Test
    fun garbageBetweenBlocksIsResynchronised() {
        val a = randomBlock(1)
        val b = randomBlock(2)
        val out = ByteSink()
        Block.encode(a, out, ByteSink())
        for (i in 0 until 40) out.u8(
            if (i % 7 == 0) Block.MAGIC else rnd.nextInt(256)
        ) // includes fake magics
        Block.encode(b, out, ByteSink())
        val back = Block.decodeAll(out.toByteArray())
        assertEquals(2, back.size)
        assertTrue(a.contentEquals(back[0]) && b.contentEquals(back[1]))
    }

    @Test
    fun blocksFromANewerFormatVersionAreSkippedNotFatal() {
        val out = ByteSink()
        val body =
            ByteSink().also {
                it.varint(5L)
                it.varint(60)
            }
        Framing.write(out, Block.MAGIC, Block.VERSION + 1, body) // future writer
        Block.encode(randomBlock(7), out, ByteSink())
        assertEquals(1, Block.decodeAll(out.toByteArray()).size)
    }

    @Test
    fun dictionaryIdsAreStableAcrossReopenAndAppendOnly() {
        val dir = tempDir()
        val f = java.io.File(dir, "dict.bin")
        val d1 = Dictionary(f)
        val a = d1.idFor(DefKind.Counter, "Count", 0, 0, 0, "thumb.lookup", listOf("Memory"))
        val b =
            d1.idFor(
                DefKind.Histogram,
                "Micros",
                3,
                50,
                2_000_000,
                "thumb.decode_us",
                listOf("Heif"),
            )
        assertEquals(
            a,
            d1.idFor(DefKind.Counter, "Count", 0, 0, 0, "thumb.lookup", listOf("Memory")),
        )
        d1.persist()
        // A newer app version adds series; old ids must not move.
        val d2 = Dictionary(f)
        assertEquals(a, d2.find("thumb.lookup{Memory}")!!.id)
        val c = d2.idFor(DefKind.Counter, "Count", 0, 0, 0, "thumb.lookup", listOf("Disk"))
        assertTrue(c != a && c != b)
        d2.persist()
        val d3 = Dictionary(f)
        assertEquals(3, d3.entries.size)
        assertEquals(b, d3.find("thumb.decode_us{Heif}")!!.id)
        assertEquals(3L, d3.find("thumb.decode_us{Heif}")!!.subBits.toLong())
    }

    @Test
    fun dictionaryFromANewerVersionWithExtraFieldsStillDecodes() {
        val out = ByteSink()
        val body = ByteSink()
        Dictionary.encode(SeriesDef(9, DefKind.Counter, "Count", 0, 0, 0, "x.y", listOf("A")), body)
        body.string("a field added in version N+1") // unknown trailing data inside the frame
        body.varint(12345)
        Framing.write(out, Dictionary.MAGIC, Dictionary.VERSION, body)
        val d = Dictionary.fromBytes(out.toByteArray())
        assertEquals(9, d.find("x.y{A}")!!.id)
        // and the next id continues after the highest one seen
        assertEquals(10, d.idFor(DefKind.Counter, "Count", 0, 0, 0, "x.z", emptyList()))
    }

    @Test
    fun accumulatorMergeIsExactForCountersGaugesAndHistograms() {
        val blocks = (0 until 30).map { randomBlock(100L + it) }
        val merged = Accumulator.merge(blocks, 100)
        // Independent oracle: plain maps.
        val c = HashMap<Int, Long>()
        val h = HashMap<Int, HashMap<Int, Long>>()
        val hs = HashMap<Int, Long>()
        val g = HashMap<Int, LongArray>()
        for (b in blocks) {
            for (i in b.counterIds.indices) c.merge(b.counterIds[i], b.counterValues[i], Long::plus)
            for (i in b.histIds.indices) {
                val m = h.getOrPut(b.histIds[i]) { HashMap() }
                for (j in b.histBuckets[i].indices) m.merge(
                    b.histBuckets[i][j],
                    b.histCounts[i][j],
                    Long::plus,
                )
                hs.merge(b.histIds[i], b.histSums[i], Long::plus)
            }
            for (i in b.gaugeIds.indices) {
                val a = g.getOrPut(b.gaugeIds[i]) { longArrayOf(0, Long.MIN_VALUE) }
                a[0] = b.gaugeLast[i]
                a[1] = maxOf(a[1], b.gaugeMax[i])
            }
        }
        assertEquals(c.size, merged.counterIds.size)
        for (i in merged.counterIds.indices) assertEquals(
            c[merged.counterIds[i]]!!,
            merged.counterValues[i],
        )
        assertEquals(h.size, merged.histIds.size)
        for (i in merged.histIds.indices) {
            val m = h[merged.histIds[i]]!!
            assertEquals(m.size, merged.histBuckets[i].size)
            for (j in merged.histBuckets[i].indices) assertEquals(
                m[merged.histBuckets[i][j]]!!,
                merged.histCounts[i][j],
            )
            assertEquals(hs[merged.histIds[i]]!!, merged.histSums[i])
        }
        for (i in merged.gaugeIds.indices) {
            val a = g[merged.gaugeIds[i]]!!
            assertEquals(a[0], merged.gaugeLast[i])
            assertEquals(a[1], merged.gaugeMax[i])
        }
        // Ids stay sorted so deltas encode in one byte.
        assertTrue(merged.counterIds.toList() == merged.counterIds.sorted())
        assertEquals(blocks.sumOf { it.durationSec }, merged.durationSec)
    }
}
