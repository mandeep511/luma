// The Locked door's platform layer: one BiometricPrompt configuration, availability, and the
// first-use setup state. Storage lives in :core:data, copy lives in the feature that shows it.
plugins {
    alias(libs.plugins.luma.android.library)
    alias(libs.plugins.luma.metro)
}

android { namespace = "app.luma.core.vault" }

dependencies {
    api(projects.core.common)
    implementation(projects.core.preferences)
    // VaultPrompt's public constructor takes a FragmentActivity, so consumers need the type.
    api(libs.androidx.fragment)
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.core.ktx)
    api(libs.kotlinx.coroutines.core)

    testImplementation(libs.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.kotlinx.coroutines.test)
}
