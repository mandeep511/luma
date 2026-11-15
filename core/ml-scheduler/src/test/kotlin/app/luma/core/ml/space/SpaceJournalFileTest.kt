package app.luma.core.ml.space

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SpaceJournalFileTest {
    private val cpu =
        VectorSpace("embeddinggemma-2-tv-440m", "cpu", "e301f74d", "prep-v2-txt128-img70", 256)
    private val gpu = cpu.copy(backend = "gpu")

    @Test
    fun everyFieldRoundTrips() {
        val record =
            SpaceRecord(
                active = cpu,
                target = gpu,
                state = SpaceState.Rebuilding,
                migrationId = "gpu-1700000000000",
                completedBatches = 12,
                totalBatches = 40,
            )
        assertEquals(record, SpaceRecordCodec.decode(SpaceRecordCodec.encode(record)))
        assertEquals(
            SpaceRecord(active = cpu),
            SpaceRecordCodec.decode(SpaceRecordCodec.encode(SpaceRecord(active = cpu))),
        )
    }

    @Test
    fun aMissingRecordReadsAsNullAndWritesAreDurable() {
        val dir = Files.createTempDirectory("space").toFile()
        assertNull(FileSpaceJournal.under(dir).read())
        FileSpaceJournal.under(dir).write(SpaceRecord(active = cpu))
        assertEquals(cpu, FileSpaceJournal.under(dir).read()?.active)
        dir.deleteRecursively()
    }

    @Test
    fun rewritingReplacesAtomicallyAndLeavesNoTempFile() {
        val dir = Files.createTempDirectory("space").toFile()
        val journal = FileSpaceJournal.under(dir)
        journal.write(SpaceRecord(active = cpu))
        journal.write(SpaceRecord(active = gpu))
        assertEquals(gpu, journal.read()?.active)
        val files = File(dir, FileSpaceJournal.DIRECTORY).listFiles()!!.map { it.name }
        assertEquals(listOf(FileSpaceJournal.NAME), files.toList())
        dir.deleteRecursively()
    }

    @Test
    fun malformedRecordsThrowInsteadOfDecodingToDefaults() {
        assertThrows(IllegalArgumentException::class.java) {
            SpaceRecordCodec.decode("v=2\nactive=x\n")
        }
        assertThrows(IllegalArgumentException::class.java) {
            SpaceRecordCodec.decode("v=1\nstate=Active\n")
        }
        assertThrows(IllegalArgumentException::class.java) {
            SpaceRecordCodec.decode("garbage\n")
        }
        assertTrue(SpaceRecordCodec.decode("  ") == null)
        assertFalse(SpaceRecordCodec.encode(SpaceRecord(active = cpu)).isBlank())
    }
}
