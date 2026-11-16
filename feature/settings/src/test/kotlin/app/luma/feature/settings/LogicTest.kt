package app.luma.feature.settings

import app.luma.core.model.ApiFormat
import app.luma.core.model.IndexSpace
import app.luma.core.model.IndexingPhase
import app.luma.core.model.IndexingStatus
import app.luma.core.model.ProviderHealth
import app.luma.core.model.ProviderHealthState
import app.luma.core.model.SpaceCoverage
import app.luma.core.model.WaitReason
import app.luma.feature.settings.about.TapCounter
import app.luma.feature.settings.ai.BatteryMath
import app.luma.feature.settings.search.SettingsSearchIndex
import app.luma.feature.settings.ui.CheckStatus
import app.luma.feature.settings.wardrobe.AddressClass
import app.luma.feature.settings.wardrobe.ConnectionReports
import app.luma.feature.settings.wardrobe.MoneyMath
import app.luma.feature.settings.wardrobe.NetworkPolicy
import app.luma.feature.settings.wardrobe.ProviderRow
import app.luma.feature.settings.wardrobe.ProviderStatus
import app.luma.feature.settings.wardrobe.routeCopy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryMathTest {
    @Test
    fun detentsSnapToTensInRange() {
        assertEquals(20, BatteryMath.detentOf(0.04f))
        assertEquals(50, BatteryMath.detentOf(0.52f))
        assertEquals(90, BatteryMath.detentOf(1f))
        assertEquals(60, BatteryMath.snap(64f))
    }

    @Test
    fun estimateCopy() {
        assertEquals(
            "Now 78%. The last 312 photos finish in about 6 minutes.",
            BatteryMath.estimate(50, 78, false, 312, 6),
        )
        assertEquals(
            "Now 40%, below 50%. 312 photos wait for a charger.",
            BatteryMath.estimate(50, 40, false, 312, 6),
        )
        assertTrue(BatteryMath.estimate(50, 40, true, 312, 6)!!.startsWith("Charging now"))
        assertEquals(
            "Every photo is searchable.",
            BatteryMath.estimate(50, 40, true, 0, 0, hasCoverage = true),
        )
        assertEquals(
            "Nothing searchable yet.",
            BatteryMath.estimate(50, 40, true, 0, 0, hasCoverage = false),
        )
    }

    @Test
    fun sentenceSplitsAtTheFirstClause() {
        val (a, b) = BatteryMath.splitSentence("Keeps going until 50%, then waits for a charger.")
        assertEquals("Keeps going until 50%", a)
        assertEquals(", then waits for a charger.", b)
        assertEquals(
            "Waits for a charger." to " Turn off.",
            BatteryMath.splitSentence("Waits for a charger. Turn off."),
        )
    }
}

class NetworkPolicyTest {
    @Test
    fun classes() {
        assertEquals(AddressClass.Https, NetworkPolicy.classify("https://api.openai.com/v1"))
        assertEquals(AddressClass.Localhost, NetworkPolicy.classify("http://localhost:8188"))
        assertEquals(AddressClass.Lan, NetworkPolicy.classify("http://192.168.1.20:8188"))
        assertEquals(AddressClass.Lan, NetworkPolicy.classify("http://100.64.3.2"))
        assertEquals(AddressClass.Lan, NetworkPolicy.classify("http://box.local"))
        assertEquals(AddressClass.PublicHttp, NetworkPolicy.classify("http://example.com"))
        assertEquals(AddressClass.PublicHttp, NetworkPolicy.classify("http://172.32.0.1"))
        assertEquals(AddressClass.Invalid, NetworkPolicy.classify("ftp://x"))
        assertEquals(AddressClass.Empty, NetworkPolicy.classify("  "))
        assertTrue(NetworkPolicy.keyOptional(AddressClass.Lan))
        assertFalse(NetworkPolicy.keyOptional(AddressClass.Https))
    }
}

class ConnectionReportsTest {
    private fun h(s: ProviderHealthState, d: String? = null) = ProviderHealth(s, null, d, 0L)

    @Test
    fun stopsAtTheFailingStep() {
        val r =
            ConnectionReports.from(
                h(ProviderHealthState.AuthFailed),
                "openrouter.ai",
                ApiFormat.OpenRouter,
            )
        assertEquals(CheckStatus.Pass, r.steps[0].status)
        assertEquals(CheckStatus.Fail, r.steps[1].status)
        assertEquals(CheckStatus.Pending, r.steps[2].status)
        assertFalse(r.passed)
    }

    @Test
    fun noCreditWarnsButPasses() {
        val r =
            ConnectionReports.from(
                h(ProviderHealthState.NoCredit, "\$0.40 remaining"),
                "openrouter.ai",
                ApiFormat.OpenRouter,
            )
        assertEquals(CheckStatus.Warn, r.steps[2].status)
        assertTrue(r.passed)
    }

    @Test
    fun offlineFailsFirstStep() {
        val r =
            ConnectionReports.from(
                h(ProviderHealthState.Offline),
                "x.local",
                ApiFormat.OpenAiCompatible,
            )
        assertEquals("Can't reach x.local", r.steps[0].text)
        assertFalse(r.passed)
    }
}

class SmallRulesTest {
    @Test
    fun labsUnlockNeedsSevenQuickTaps() {
        val t = TapCounter()
        var left = 0
        for (i in 0 until 6) left = t.tap(i * 100L)
        assertEquals(1, left)
        assertEquals(0, t.tap(700L))
        val u = TapCounter()
        u.tap(0)
        u.tap(100)
        assertEquals(6, u.tap(10_000L))
    }

    @Test
    fun moneyStepsStayInBounds() {
        assertEquals(500, MoneyMath.plus(null, 100, 500))
        assertNull(MoneyMath.minus(100, 100, allowNone = true))
        assertEquals(100, MoneyMath.minus(100, 100, allowNone = false))
        assertEquals(MoneyMath.MAX_CENTS, MoneyMath.plus(MoneyMath.MAX_CENTS, 100, 500))
    }

    /**
     * Library → Sources storage names the fact ("available on this device") and never invents a
     * number when the volume was not measured. The old row rendered a mock registry string.
     */
    @Test
    fun internalStorageNamesTheFactAndHasNoPlaceholder() {
        assertEquals(
            "3.0 GB available on this device · 128.0 GB total · 1,204 photos in Gallery",
            SettingsCopy.internalStorage(3_000_000_000L, 128_000_000_000L, 1_204),
        )
        assertEquals(
            "3.0 GB available on this device",
            SettingsCopy.internalStorage(3_000_000_000L, null, null),
        )
        assertEquals(
            "Storage size isn't available yet",
            SettingsCopy.internalStorage(null, null, null),
        )
    }

    private fun row(enabled: Boolean) =
        ProviderRow(
            "a",
            "OpenRouter",
            ApiFormat.OpenRouter,
            "https://x",
            true,
            false,
            null,
            enabled,
            null,
            ProviderStatus.Ready,
            "Ready",
            null,
            null,
        )

    @Test
    fun routeCopyCases() {
        assertEquals("This phone first", routeCopy(true, false, emptyList()).first)
        assertEquals(
            "Online first, with OpenRouter",
            routeCopy(false, false, listOf(row(true))).first,
        )
        assertEquals("No provider is on", routeCopy(false, false, listOf(row(false))).first)
        assertEquals(
            "Add a provider to make previews online.",
            routeCopy(false, false, emptyList()).second,
        )
    }

    @Test
    fun statusSentencePriorityAndFormatting() {
        val idx = IndexingFacts(48_210, 48_522, 312, true, false, 78, false, 6)
        assertEquals(
            "Search is ready." to
                " ${SettingsCopy.count(48_210)} photos searchable; ${SettingsCopy.count(312)} left · on battery above 50%.",
            SettingsCopy.statusSentence(true, idx),
        )
        assertEquals("Photo understanding is off.", SettingsCopy.statusSentence(false, idx).first)
        assertEquals(
            "Every photo is searchable.",
            SettingsCopy.statusSentence(true, idx.copy(done = 48_522)).first,
        )
        assertEquals("6 minutes", SettingsCopy.duration(6))
        assertEquals("1 hour 5 min", SettingsCopy.duration(65))
        assertEquals("\$0.84", SettingsCopy.money(84))
        assertEquals("No limit", SettingsCopy.money(null))
    }

    @Test
    fun indexingStatusMapsToFacts() {
        val s =
            IndexingStatus(
                IndexingPhase.Waiting,
                searchable = 60,
                total = 200,
                spaces =
                    listOf(
                        SpaceCoverage(IndexSpace.Visual, 10, 100),
                        SpaceCoverage(IndexSpace.Faces, 50, 100),
                    ),
                waitingFor = WaitReason.Charger,
                percent = 30,
                etaMinutes = 30,
            )
        val f = s.toFacts(batteryPercent = 60, charging = false, firstPassDone = false, today = 3)
        assertEquals(10, f.done)
        assertEquals(100, f.total)
        assertEquals(90, f.left)
        assertTrue(f.waitingForCharger)
        assertEquals(30, f.minutesLeft ?: -1)
    }
}

class SearchIndexTest {
    private val index = SettingsSearchIndex.build()

    private fun top(q: String) = index.rank(q).firstOrNull()?.key

    @Test
    fun findsBySynonymAndPhrase() {
        assertEquals("appearance.theme", top("dark mode"))
        assertEquals("ai.understand_enabled", top("turn off ai"))
        assertEquals("ai.battery_floor", top("battery"))
    }

    @Test
    fun removedSettingIsGoneAndLabsAreHidden() {
        assertTrue(index.rank("search precision").none { it.key == "ai.precision" })
        assertTrue(index.rank("debug diagnostics").none { it.key == "labs.debug_level" })
        assertTrue(
            index.rank("debug diagnostics", includeHidden = true).any {
                it.key == "labs.debug_level"
            }
        )
    }

    @Test
    fun resultsAreCappedAndStable() {
        val a = index.rank("a")
        assertTrue(a.size <= 12)
        assertEquals(a.map { it.key }, index.rank("a").map { it.key })
    }

    @Test
    fun deepLinksLandOnTheRightPage() {
        val spend = SettingsRoute("gen.ask_above").initialDestination()
        assertEquals("gen", spend.pageId)
        assertEquals("gen.spend", spend.highlight)
        val p = SettingsRoute("provider.openrouter.api_key").initialDestination()
        assertEquals("provider", p.pageId)
        assertEquals("openrouter", p.arg)
        assertEquals("root", SettingsRoute(null).initialDestination().pageId)
    }
}
