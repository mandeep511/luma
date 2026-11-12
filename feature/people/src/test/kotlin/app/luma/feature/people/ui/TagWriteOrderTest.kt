package app.luma.feature.people.ui

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The tag screen may pop only after its write committed: the pop destroys the entry's
 * `viewModelScope`, so a fire-and-forget correction would be cancelled mid-write.
 */
class TagWriteOrderTest {

    @Test
    fun doneRunsOnlyAfterTheWriteCompletes() = runBlocking {
        val order = mutableListOf<String>()
        val ok =
            completeTag(
                write = {
                    delay(25)
                    order += "write"
                    true
                },
                done = { order += "done" },
            )
        assertTrue(ok)
        assertEquals(listOf("write", "done"), order)
    }

    @Test
    fun doneIsSkippedWhenTheWriteFails() = runBlocking {
        val order = mutableListOf<String>()
        val ok =
            completeTag(
                write = {
                    order += "write"
                    false
                },
                done = { order += "done" },
            )
        assertFalse(ok)
        assertEquals(listOf("write"), order)
    }
}
