package app.luma.feature.settings

import app.luma.core.preferences.InMemorySecretStore
import app.luma.core.preferences.InMemorySettingsSource
import app.luma.core.preferences.SourceSettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Back must animate back at any depth; the direction comes from the event, not the stack size. */
class SettingsDirectionTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val controller =
        SettingsController(
            SettingsEnvironment(
                SourceSettingsStore(InMemorySettingsSource(), scope),
                InMemorySecretStore(),
            ),
            scope,
        )

    @After fun tearDown() = scope.cancel()

    @Test
    fun backAtDepthThreeIsBackward() {
        controller.open("ai")
        controller.open("ai.people")
        controller.open("ai.people.this_is_me")
        assertTrue(controller.forward)

        assertTrue(controller.back())
        assertFalse(controller.forward)
        // The stack still has two pages; direction must not be re-derived from that.
        assertTrue(controller.back())
        assertFalse(controller.forward)
    }

    @Test
    fun openingAfterBackIsForwardAgain() {
        controller.open("ai")
        controller.open("ai.people")
        assertTrue(controller.back())
        assertFalse(controller.forward)

        controller.open("ai.people")
        assertTrue(controller.forward)
    }
}
