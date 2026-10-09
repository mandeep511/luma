// Diagnostics (docs/design/diagnostics.md, docs/architecture/telemetry.md section 12). Reads the
// telemetry store and the live in-memory aggregates; depends only on core modules.
plugins { alias(libs.plugins.luma.android.feature) }

dependencies {
    // Reader, DiagnosticsHost, live rings, catalog enums. Pure JVM, no dependencies of its own.
    implementation(projects.core.telemetry)
    implementation(libs.androidx.activity.compose)
}
