plugins {
    alias(libs.plugins.luma.android.feature)
    alias(libs.plugins.roborazzi)
}

android {
    // Localized strings and plurals for All. (Candidate for the feature convention plugin.)
    buildFeatures { androidResources = true }
    testOptions { unitTests.isIncludeAndroidResources = true }
}

// JVM screen tests (Robolectric native graphics). Screenshots:
//   ./gradlew :feature:all:recordRoborazziDebug   /   :feature:all:verifyRoborazziDebug
roborazzi { outputDir.set(layout.projectDirectory.dir("src/test/snapshots")) }

tasks.withType<Test>().configureEach {
    // Robolectric SDK 36 reaches into FileDescriptor internals; JDK 17+ needs the package opened.
    jvmArgs("--add-opens=java.base/jdk.internal.access=ALL-UNNAMED")
    maxHeapSize = "2g"
}

dependencies {
    // Permission request launcher and BackHandler.
    implementation(libs.androidx.activity.compose)
    // The Locked door: one BiometricPrompt configuration and the setup state.
    implementation(projects.core.vault)
    // The Locked door: BiometricPrompt with the device-credential fallback.
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.fragment)
    // The saved grid density (appearance.grid_columns): Settings writes it, the grid reads it.
    implementation(projects.core.preferences)

    // Screen tests drive the real catalog (in-memory Room on the bundled SQLite JVM driver) with
    // the synthetic library.
    testImplementation(projects.core.database)
    testImplementation(projects.core.media)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.androidx.sqlite.bundled.jvm)
    testImplementation(libs.androidx.room3.runtime)
}
