package app.luma.core.telemetry

import app.luma.core.telemetry.catalog.standardGroups
import org.junit.Assert.assertEquals
import org.junit.Test

class StandardCatalogTest {
    @Test
    fun androidStartupCatalogHasUniqueMetricNamesInStrictMode() {
        val registry = Registry.freeze(standardGroups, TelemetryConfig(strict = true))
        assertEquals(0, registry.rejected)
    }
}
