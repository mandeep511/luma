// Pure Kotlin telemetry core (docs/architecture/telemetry.md): metric definitions, zero-allocation
// recording, aggregation and the compact storage format. Android hooks live in the app layer.
plugins {
    alias(libs.plugins.luma.jvm.library)
    alias(libs.plugins.luma.metro)
}

dependencies { api(libs.kotlinx.coroutines.core) }
