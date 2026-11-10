package app.luma.feature.people.model

import app.luma.core.model.PersonId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NameRulesTest {
    private fun card(id: Long, name: String?) =
        PersonCard(PersonId(id), name, 10, false, false, 0, false, null)

    @Test
    fun cleanTrimsAndCollapses() {
        assertEquals("Asha Rao", NameRules.clean("  Asha \t  Rao "))
        assertNull(NameRules.clean("   "))
    }

    @Test
    fun cleanCapsLength() {
        val long = "a".repeat(NameRules.MAX_LENGTH + 10)
        assertEquals(NameRules.MAX_LENGTH, NameRules.clean(long)!!.length)
        assertTrue(NameRules.accepts("a".repeat(NameRules.MAX_LENGTH)))
        assertFalse(NameRules.accepts("a".repeat(NameRules.MAX_LENGTH + 1)))
    }

    @Test
    fun duplicateIgnoresCaseAndSelf() {
        val others = listOf(card(1, "Asha"), card(2, null), card(3, "Rohan"))
        assertEquals(1L, NameRules.duplicateOf(" asha ", others, self = 9)?.key)
        assertNull(NameRules.duplicateOf("Asha", others, self = 1))
        assertNull(NameRules.duplicateOf("", others, self = 9))
    }
}
