package app.luma.app.settings

import android.content.Context
import app.luma.feature.settings.about.AboutEnvironment
import app.luma.feature.settings.about.LicenseEntry

/**
 * About uses the installed package version and the real catalog licences, so it cannot drift from
 * the models this build actually ships. The diagnostics screen has no route from Settings yet; its
 * Labs row says "Not available yet" rather than pretending to open it.
 */
internal class AppAboutEnvironment(context: Context) : AboutEnvironment {
    override val buildLabel: String = installedVersionName(context)

    override val licenses: List<LicenseEntry> =
        buildList {
            add(LicenseEntry("Kotlin, Jetpack Compose, AndroidX", "Apache 2.0"))
            add(LicenseEntry("Room, Paging, DataStore", "Apache 2.0"))
            add(LicenseEntry("Tink", "Apache 2.0"))
            add(LicenseEntry("LiteRT", "Apache 2.0"))
            add(LicenseEntry("ONNX Runtime", "MIT"))
            catalogSpecs().forEach { spec ->
                add(LicenseEntry(spec.name, spec.license, "Model weights keep their own terms."))
            }
        }

    override fun openDiagnostics() = Unit
}
