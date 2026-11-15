package app.luma.core.ml.models

import com.google.ai.edge.litertlm.BackendType
import com.google.ai.edge.litertlm.NpuBrand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SemanticAcceleratorsTest {
    @Test
    fun tensorG5AndG6SelectDistinctOfficialBundles() {
        val selectedG5 =
            SemanticAccelerators.forDevice("Tensor_G5", 37, true, sdkIntFull = 37_0100)
        val selectedG6 =
            SemanticAccelerators.forDevice("Tensor G6", 37, true, sdkIntFull = 37_0100)
        // Tensor SDK v2.1 documents 26Q3 (G5); API 36 / Android 16 is not enough. Android 17
        // base (26Q2, full=370000) is also below the documented 26Q3 floor.
        assertNull(SemanticAccelerators.forDevice("Tensor G5", 36, true))
        assertNull(
            SemanticAccelerators.forDevice("Tensor G5", 37, true, sdkIntFull = 37_0000)
        )
        assertNotNull("supported G5 needs its official model", selectedG5)
        assertNotNull("supported G6 needs its official model", selectedG6)
        val g5 = selectedG5!!
        val g6 = selectedG6!!

        assertEquals("embeddinggemma-2-text-vision-440m_Google_Tensor_G5.litertlm", g5.name)
        assertEquals("embeddinggemma-2-text-vision-440m_Google_Tensor_G6.litertlm", g6.name)
        assertEquals(559_418_036L, g5.bytes)
        assertEquals(513_166_004L, g6.bytes)
        assertEquals(
            "96cdbae7b3dd6fa0f829fef2d0dd5bafc0179890d9bafbfe972db852e818d758",
            g5.sha256,
        )
        assertEquals(
            "40e98aeed9ef08abfd91d5d309f64f4fa06195c513931e917bcf5ea41a910668",
            g6.sha256,
        )
        assertTrue(g5.url!!.contains("/538e6574db281b4fe17993a3212f10c73bd678c6/"))
        assertTrue(g6.url!!.contains("/538e6574db281b4fe17993a3212f10c73bd678c6/"))
        assertEquals("Tensor_G5", SemanticAccelerators.backendsFor(g5)!!.socName)
        assertEquals("Tensor_G6", SemanticAccelerators.backendsFor(g6)!!.socName)
    }

    @Test
    fun normalizesOnlyExactSupportedSocNames() {
        val selected =
            SemanticAccelerators.forDevice("  google_TENSOR-g6  ", 37, true, sdkIntFull = 37_0100)
        assertNotNull(selected)
        assertEquals(
            SemanticAccelerators.forDevice("Tensor G6", 37, true, sdkIntFull = 37_0100),
            selected,
        )
        for (soc in listOf("", "Tensor G4", "Tensor G60", "Tensor G6 Pro", "NotTensor G6")) {
            assertNull(
                "unexpected accelerator for $soc",
                SemanticAccelerators.forDevice(soc, 37, true, sdkIntFull = 37_0100),
            )
        }
    }

    @Test
    fun unsupportedAndroidAndAbiKeepThePortableModel() {
        assertNull(SemanticAccelerators.forDevice("Tensor G6", 35, true))
        assertNull(SemanticAccelerators.forDevice("Tensor G6", 36, true))
        assertNull(
            SemanticAccelerators.forDevice("Tensor G6", 37, true, sdkIntFull = 37_0000)
        )
        assertNull(SemanticAccelerators.forDevice("Tensor G5", 37, false))
    }

    @Test
    fun unsupportedVendorRuntimesDoNotSelectNpuOnlyModels() {
        // Dispatch AARs alone do not supply Qualcomm QAIRT or MediaTek NeuroPilot platform libs.
        for (soc in listOf("SM8550", "SM8650", "SM8750", "SM8850", "MT6991", "MT6993")) {
            assertNull(
                SemanticAccelerators.forDevice(soc, 37, true, sdkIntFull = 37_0100)
            )
        }
        assertEquals(2, SemanticAccelerators.files.size)
        assertTrue(SemanticAccelerators.files.all { it.pinned })
    }

    @Test
    fun onlyCompleteKnownArtifactIdentitySuppliesNpuMetadata() {
        val artifact =
            SemanticAccelerators.forDevice("Tensor G6", 37, true, sdkIntFull = 37_0100)
        assertNotNull(artifact)
        val known = artifact!!
        val metadata = SemanticAccelerators.backendsFor(known)
        assertNotNull(metadata)
        assertEquals(setOf(BackendType.NPU), metadata!!.text)
        assertEquals(setOf(BackendType.NPU), metadata.vision)
        assertEquals(NpuBrand.GOOGLE_TENSOR, metadata.npuBrand)
        assertEquals("Tensor_G6", metadata.socName)
        assertNull(SemanticAccelerators.backendsFor(known.copy(sha256 = "0".repeat(64))))
        assertNull(SemanticAccelerators.backendsFor(known.copy(url = "https://example.com/model")))
        assertNull(SemanticAccelerators.backendsFor(known.copy(bytes = known.bytes - 1)))
    }
}
