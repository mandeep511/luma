package app.luma.core.common

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Test

class OutcomeTest {
    @Test
    fun ioFailureIsCaptured() {
        val result = outcomeOf { throw IOException("disk") }
        assertEquals(Outcome.Failure(LumaError.Io("disk")), result)
    }

    @Test
    fun mapTransformsSuccess() {
        assertEquals(Outcome.Success(4), Outcome.Success(2).map { it * 2 })
    }
}
