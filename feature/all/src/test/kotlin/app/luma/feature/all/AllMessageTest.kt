package app.luma.feature.all

import app.luma.core.common.LumaError
import app.luma.designsystem.component.LumaSnackbarTone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AllMessageTest {
    private val res = RuntimeEnvironment.getApplication().resources

    @Test
    fun aFailedMoveIsOneCalmLineAndNoRedPanel() {
        val noSpace = AllMessage.MoveFailed(LumaError.NoSpace).render(res)
        assertEquals("Not enough space to move this photo.", noSpace.text)
        assertEquals(LumaSnackbarTone.Neutral, noSpace.tone)
        assertNull(noSpace.actionLabel)

        val other = AllMessage.MoveFailed(LumaError.Io("writer unavailable")).render(res)
        assertEquals("Couldn't move this photo.", other.text)
        assertEquals(LumaSnackbarTone.Neutral, other.tone)
        assertNull(other.actionLabel)
    }
}
