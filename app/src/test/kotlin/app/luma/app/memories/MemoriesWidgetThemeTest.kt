package app.luma.app.memories

import android.content.res.Configuration
import androidx.core.content.ContextCompat
import app.luma.app.R
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The widget has a complete day/night pair; a missing night color would fail resource linking. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MemoriesWidgetThemeTest {

    @Test
    fun widgetColorsResolveInBothThemes() {
        val context = RuntimeEnvironment.getApplication()
        val config = Configuration(context.resources.configuration)
        config.uiMode =
            (config.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                Configuration.UI_MODE_NIGHT_NO
        val day = context.createConfigurationContext(config)
        assertEquals(
            0xFFF7F2E9.toInt(),
            ContextCompat.getColor(day, R.color.widget_memories_bg),
        )

        config.uiMode =
            (config.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                Configuration.UI_MODE_NIGHT_YES
        val night = context.createConfigurationContext(config)
        assertEquals(
            0xFF1E1A17.toInt(),
            ContextCompat.getColor(night, R.color.widget_memories_bg),
        )
        assertEquals(
            0xFFF1EAE0.toInt(),
            ContextCompat.getColor(night, R.color.widget_memories_ink),
        )
    }
}
