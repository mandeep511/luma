// The only module with network access (docs/architecture/generation-providers.md DG1, section 3.3):
// OkHttp client, provider adapters (OpenAI-compatible, OpenRouter, Gemini native), cleartext
// policy,
// upload sanitizing. Implements :core:data's RemoteGenerationGateway port. Declares INTERNET.
// Wiring (settings include, :app dependency, manifest, WorkManager): see WIRING.md.
plugins {
    alias(libs.plugins.luma.android.library)
    alias(libs.plugins.luma.metro)
}

android { namespace = "app.luma.core.generation_remote" }

dependencies {
    implementation(projects.core.data)
    implementation(projects.core.common)
    implementation(projects.core.model)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.okhttp.mockwebserver)
}
