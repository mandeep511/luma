package app.luma.feature.settings.about

import androidx.compose.runtime.Immutable

@Immutable data class LicenseEntry(val name: String, val license: String, val note: String? = null)

/** What About needs from the app. */
interface AboutEnvironment {
    /** "0.1.0 (Oct 2026)". */
    val buildLabel: String

    /** Open-source components and model weights with their own terms. */
    val licenses: List<LicenseEntry>

    /** Labs > Diagnostics: the full telemetry screen (owned by the app). */
    fun openDiagnostics()
}

class FakeAboutEnvironment : AboutEnvironment {
    override val buildLabel: String = "0.1.0 (Oct 2026)"
    override val licenses: List<LicenseEntry> =
        listOf(
            LicenseEntry("Kotlin, Jetpack Compose, AndroidX", "Apache 2.0"),
            LicenseEntry("Room, Paging, DataStore", "Apache 2.0"),
            LicenseEntry("Tink", "Apache 2.0"),
            LicenseEntry("LiteRT", "Apache 2.0"),
            LicenseEntry(
                "EmbeddingGemma",
                "Gemma terms of use",
                "Model weights keep their own terms.",
            ),
            LicenseEntry("YOLO detection", "AGPL-3.0", "Model weights keep their own terms."),
        )
    var diagnosticsOpened = 0

    override fun openDiagnostics() {
        diagnosticsOpened++
    }
}

/**
 * Seven quick taps on Version open Labs. Taps further apart than [windowMillis] start over. Pure so
 * the rule is unit-tested; the row only shows the result.
 */
class TapCounter(private val goal: Int = 7, private val windowMillis: Long = 2_000L) {
    private var count = 0
    private var last = Long.MIN_VALUE

    /** Registers a tap at [nowMillis] and returns the taps still needed (0 when reached). */
    fun tap(nowMillis: Long): Int {
        count = if (last != Long.MIN_VALUE && nowMillis - last > windowMillis) 1 else count + 1
        last = nowMillis
        if (count >= goal) {
            count = 0
            return 0
        }
        return goal - count
    }
}
