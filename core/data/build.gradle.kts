// Repositories: the only layer features talk to. Combines catalog (Room) and sources (media).
plugins {
    alias(libs.plugins.luma.android.library)
    alias(libs.plugins.luma.metro)
    // Generation state (providers, disclosures, spend ledger, offline queue) persistence format.
    alias(libs.plugins.kotlin.serialization)
}

tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
    systemProperty("luma.catalogSchemas", project(":core:database").file("schemas").absolutePath)
}

dependencies {
    api(projects.core.model)
    api(projects.core.common)
    implementation(projects.core.database)
    implementation(projects.core.media)
    // ML runtime client; only ml/CoreMlGateway.kt names its types.
    implementation(projects.core.ml)
    // Generation policy settings (gen.*, provider.<id>.*) and API keys (SecretStore).
    implementation(projects.core.preferences)
    implementation(libs.androidx.room3.runtime)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.work.runtime)
    implementation(libs.kotlinx.serialization.json)
    // Reference photos are encrypted at rest (AES-256-GCM keyset wrapped by Android Keystore).
    implementation(libs.tink.android)

    // Catalog tests run Room on the host JVM: Robolectric supplies a Context and the JVM build of
    // the bundled SQLite driver supplies the same SQLite the app ships.
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.sqlite.bundled.jvm)
    testImplementation(libs.kotlinx.coroutines.test)
}
