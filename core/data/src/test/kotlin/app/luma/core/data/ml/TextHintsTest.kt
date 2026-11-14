package app.luma.core.data.ml

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TextHintsTest {
    @Test
    fun documentScansAreAdmittedToOcr() {
        assertTrue(TextHints.likelyText("aadhar_1.jpg", "Pictures/Adobe Scan Exports/"))
        assertTrue(TextHints.likelyText("HarprertAadhar_1.jpg", "Pictures/Adobe Scan Exports/"))
        assertTrue(TextHints.likelyText("receipt.jpg", "Pictures/"))
        assertTrue(TextHints.likelyText("IMG_2026.jpg", "Pictures/Documents/"))
    }

    @Test
    fun ordinaryCameraAndChatPhotosKeepTheVisualGate() {
        assertFalse(TextHints.likelyText("PXL_20260923_160817470.jpg", "DCIM/Camera/"))
        assertFalse(TextHints.likelyText("IMG-20261009-WA0066.jpeg", "WhatsApp Images/"))
        assertFalse(TextHints.likelyText("Screenshot_20261011-145842.png", "Pictures/Screenshots/"))
    }
}
