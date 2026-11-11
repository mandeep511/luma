package app.luma.feature.viewer.details

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Sensitive-text hints are display-only and must never turn ordinary text into an alarm. */
class OcrEvidenceTest {
    @Test
    fun blankTextIsNotABlock() {
        assertNull(ocrTextFacts(""))
        assertNull(ocrTextFacts("   \n  "))
    }

    @Test
    fun cardNumbersWinOverOtherCategories() {
        val facts = ocrTextFacts("Total 1,240\nCard 4111 1111 1111 1111\nmail me@example.com")!!
        assertEquals(SensitiveKind.CardNumber, facts.sensitive)
        assertTrue("4111 1111 1111 1111" in facts.marks)
    }

    @Test
    fun emailAndPhoneAreDetected() {
        assertEquals(SensitiveKind.Email, ocrTextFacts("write to asha@example.com")!!.sensitive)
        assertEquals(SensitiveKind.PhoneNumber, ocrTextFacts("call +91 98765 43210")!!.sensitive)
    }

    @Test
    fun ordinaryTextHasNoMarks() {
        val facts = ocrTextFacts("Board the 6:40 train from platform 3")!!
        assertNull(facts.sensitive)
        assertTrue(facts.marks.isEmpty())
    }
}
