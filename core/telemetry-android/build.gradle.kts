// Android collectors for :core:telemetry (docs/architecture/telemetry.md section 7): FrameMetrics,
// ApplicationExitInfo, flush scheduling on luma-telemetry, Perfetto tracer hook.
plugins {
    alias(libs.plugins.luma.android.library)
    alias(libs.plugins.luma.metro)
}

android { namespace = "app.luma.core.telemetry_android" }

dependencies {
    api(project(":core:telemetry"))
    implementation(libs.androidx.tracing)
}
