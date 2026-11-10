package app.luma.app.settings

import app.luma.feature.settings.SettingsEnvironmentFactory
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The production graph resolves [SettingsEnvironmentFactory]; Metro's compile-time graph is the
 * binding proof, and this keeps the app implementation type-checked against the feature port.
 */
class AppSettingsBindingTest {
    @Test
    fun appFactoryIsTheFeaturePort() {
        assertTrue(
            SettingsEnvironmentFactory::class.java.isAssignableFrom(
                AppSettingsEnvironmentFactory::class.java
            )
        )
    }
}
