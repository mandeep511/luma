package app.luma.feature.viewer.image

import org.junit.Assert.assertEquals
import org.junit.Test

class ViewerColorPolicyTest {
    private val hdr = ViewerColorFacts(mediaId = 1, hasGainMap = true, wideGamut = false)
    private val wide = ViewerColorFacts(mediaId = 1, hasGainMap = false, wideGamut = true)

    @Test
    fun gainMapOnAnHdrDisplayIsHdr() {
        assertEquals(ViewerColorMode.Hdr, ViewerColorPolicy.modeFor(hdr, hdrDisplay = true, sdk = 34))
        assertEquals(ViewerColorMode.Hdr, ViewerColorPolicy.modeFor(hdr, hdrDisplay = true, sdk = 36))
    }

    @Test
    fun belowApi34AGainMapFallsBackToWideGamutOrDefault() {
        val wideHdr = hdr.copy(wideGamut = true)
        assertEquals(
            ViewerColorMode.WideGamut,
            ViewerColorPolicy.modeFor(wideHdr, hdrDisplay = true, sdk = 33),
        )
        assertEquals(ViewerColorMode.Default, ViewerColorPolicy.modeFor(hdr, true, sdk = 33))
    }

    @Test
    fun aDisplayWithoutAnHdrSdrRatioStaysInSdr() {
        assertEquals(
            ViewerColorMode.WideGamut,
            ViewerColorPolicy.modeFor(hdr.copy(wideGamut = true), hdrDisplay = false, sdk = 34),
        )
        assertEquals(
            ViewerColorMode.Default,
            ViewerColorPolicy.modeFor(hdr, hdrDisplay = false, sdk = 34),
        )
    }

    @Test
    fun wideGamutPhotosUseTheWideWindowWithoutHdr() {
        assertEquals(
            ViewerColorMode.WideGamut,
            ViewerColorPolicy.modeFor(wide, hdrDisplay = true, sdk = 36),
        )
    }

    @Test
    fun noFactsMeansNoChange() {
        assertEquals(ViewerColorMode.Default, ViewerColorPolicy.modeFor(null, true, 36))
    }
}
