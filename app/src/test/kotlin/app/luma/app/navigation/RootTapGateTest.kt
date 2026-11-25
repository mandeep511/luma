package app.luma.app.navigation

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RootTapGateTest {
    @Test
    fun accidentalDoubleTapDoesNotScrollTheNewPageToTop() {
        val gate = RootTapGate()
        assertTrue(gate.accept(1, 0, 1_000))
        assertFalse(gate.accept(1, 1, 1_100))
        assertTrue(gate.accept(1, 1, 1_301))
    }

    @Test
    fun protectionNeverDelaysDifferentDestinationsOrInitialReselect() {
        val gate = RootTapGate()
        assertTrue(gate.accept(0, 0, 1_000))
        assertTrue(gate.accept(1, 0, 1_010))
        assertTrue(gate.accept(2, 1, 1_020))
        assertTrue(gate.accept(0, 2, 1_030))
    }
}
