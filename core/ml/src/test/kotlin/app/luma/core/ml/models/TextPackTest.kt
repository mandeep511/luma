package app.luma.core.ml.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TextPackTest {
    @Test
    fun theTextPackPinsTheThreePpOcrv6FilesAtOneRevision() {
        val pack = ModelCatalog.TextPack
        assertEquals("text", pack.id)
        assertEquals(listOf("text pack"), listOf(pack.displayName))
        assertEquals(
            listOf(
                ModelCatalog.OcrDetector,
                ModelCatalog.OcrRecognizer,
                ModelCatalog.OcrVocabulary,
            ),
            pack.files,
        )
        assertTrue(pack.files.all { it.pinned })
        assertTrue(pack.files.all { it.sha256.length == 64 })
        assertTrue(pack.files.all { it.url!!.contains("3e5c5c6367eca9ec18e5c49e4d6119f96f4b5ed6") })
        assertEquals(12_380_664L + 21_477_068L + 168_510L, pack.totalBytes)
        assertEquals(pack, ModelCatalog.packOf(ModelCatalog.OcrVocabulary))
    }

    @Test
    fun theProducerVersionNamesThePinnedRevision() {
        // The version is half of every `ocr.latin` node key and of every stored result row.
        assertEquals("ocr.ppocrv6s@3e5c5c6", OcrProducer.PP_OCRV6_SMALL)
    }

    @Test
    fun theTextPackIsTheOnlyOwnerOfTheOcrArtifacts() {
        val owners = ModelCatalog.packs.filter { pack -> ModelCatalog.OcrDetector in pack.files }
        assertEquals(listOf("text"), owners.map { it.id })
    }
}
