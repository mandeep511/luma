// User settings storage and registry (docs/design/settings.md). Typed keys, defaults, observation.
plugins {
    alias(libs.plugins.luma.android.library)
    alias(libs.plugins.luma.metro)
}

android { namespace = "app.luma.core.preferences" }

tasks.withType<Test>().configureEach {
    jvmArgs("--add-opens=java.base/jdk.internal.access=ALL-UNNAMED")
}

dependencies {
    api(libs.kotlinx.coroutines.core)
    api(libs.kotlinx.collections.immutable)
    implementation(projects.core.common)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.tink.android)

    testImplementation(libs.robolectric)
}
