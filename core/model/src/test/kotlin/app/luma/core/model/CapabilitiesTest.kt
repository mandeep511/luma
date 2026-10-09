package app.luma.core.model

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CapabilitiesTest {
    @Test
    fun containsChecksEveryRequestedBit() {
        val caps = Capabilities.Read + Capabilities.Thumbnail
        assertTrue(Capabilities.Read in caps)
        assertTrue((Capabilities.Read + Capabilities.Thumbnail) in caps)
        assertFalse((Capabilities.Read + Capabilities.Delete) in caps)
    }
}
