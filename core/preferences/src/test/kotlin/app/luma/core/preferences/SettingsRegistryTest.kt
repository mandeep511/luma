package app.luma.core.preferences

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsRegistryTest {
    @Test
    fun noDuplicateKeys() {
        val ids = SettingsRegistry.descriptors.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        val stored = SettingKeys.all.map { it.id }
        assertEquals(stored.size, stored.toSet().size)
        val pages = SettingsRegistry.pages.map { it.id }
        assertEquals(pages.size, pages.toSet().size)
    }

    @Test
    fun inventoryMatchesDesign() {
        // registry.js has 142 entries and 90 stored settings; ai.precision was removed.
        assertEquals(142, SettingsRegistry.descriptors.size)
        assertEquals(90, SettingKeys.all.size)
        assertNull(SettingsRegistry.descriptor("ai.precision"))
        assertEquals(SettingKeys.all.size, SettingsRegistry.descriptors.count { it.stored })
    }

    @Test
    fun defaultsAreValid() {
        for (d in SettingsRegistry.descriptors.filter { it.stored }) {
            @Suppress("UNCHECKED_CAST") val key = d.key as SettingKey<Any?>
            assertTrue("${d.id} default invalid", key.isValid(key.default))
            assertEquals(d.id, key.default, key.decode(key.defaultToken))
            if (d.options.isNotEmpty() && d.type != SettingType.Money) {
                assertNotNull("${d.id} default not an option", d.option(key.defaultToken))
            }
        }
    }

    @Test
    fun everyDeepLinkIdResolves() {
        for (d in SettingsRegistry.descriptors) {
            val page = SettingsRegistry.page(d.page)
            assertNotNull("${d.id} has no page", page)
            val host = d.anchor ?: d.id
            assertTrue(
                "${d.id} is not on page ${d.page}",
                page!!.sections.any { host in it.keys },
            )
            d.link?.let { assertNotNull("${d.id} links to $it", SettingsRegistry.page(it)) }
            d.linkTarget?.let { assertNotNull(SettingsRegistry.descriptor(it)) }
        }
        // Per-provider deep link (Generation choice > key rejected).
        val apiKey = SettingsRegistry.resolve("provider.openrouter.api_key")
        assertEquals("provider", apiKey?.page)
        // Every section key is a descriptor; every page parent exists.
        for (p in SettingsRegistry.pages) {
            p.parent?.let { assertNotNull(SettingsRegistry.page(it)) }
            p.sections
                .flatMap { it.keys }
                .forEach { assertNotNull(it, SettingsRegistry.descriptor(it)) }
        }
    }

    @Test
    fun personalDataNeverCountsAsChanged() {
        val counted = SettingsRegistry.countedKeys.map { it.id }.toSet()
        listOf("ai.faces", "library.connected_folders", "gen.providers", "reference.slots")
            .forEach {
                assertFalse(it, it in counted)
            }
        assertTrue("appearance.theme" in counted)
    }

    @Test
    fun providerKeysRoundTrip() {
        val k = ProviderKeys.of("home", SettingKeys.ProviderEnabled)
        assertEquals("provider.home.enabled", k.id)
        assertEquals("home" to "provider.enabled", ProviderKeys.parse(k.id))
    }

    @Test
    fun constraintsRejectBadValues() {
        assertFalse(SettingKeys.AiBatteryFloor.isValid(10))
        assertFalse(SettingKeys.AiBatteryFloor.isValid(55))
        assertTrue(SettingKeys.AiBatteryFloor.isValid(70))
        assertFalse(SettingKeys.AppearanceTheme.isValid("sepia"))
    }
}
