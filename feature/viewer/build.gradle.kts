plugins {
    alias(libs.plugins.luma.android.feature)
    alias(libs.plugins.roborazzi)
}

android {
    // Localized strings for the viewer chrome and details sheet.
    buildFeatures { androidResources = true }
    testOptions { unitTests.isIncludeAndroidResources = true }
}

// JVM screen tests (Robolectric native graphics). Screenshots:
//   ./gradlew :feature:viewer:recordRoborazziDebug   /   :feature:viewer:verifyRoborazziDebug
roborazzi { outputDir.set(layout.projectDirectory.dir("src/test/snapshots")) }

tasks.withType<Test>().configureEach {
    // Robolectric SDK 36 reaches into FileDescriptor internals; JDK 17+ needs the package opened.
    jvmArgs("--add-opens=java.base/jdk.internal.access=ALL-UNNAMED")
    maxHeapSize = "2g"
}

dependencies {
    // SettingsStore: viewer background, Sharing > Remove location default.
    implementation(projects.core.preferences)
    // PredictiveBackHandler / BackHandler.
    implementation(libs.androidx.activity.compose)
    // FileProvider for cutout staging (share/copy use a read-only cache URI).
    implementation(libs.androidx.core.ktx)
    // EXIF orientation on the full-res tile path (mirror tags it cannot express).
    implementation(libs.androidx.exifinterface)
    implementation(libs.androidx.compose.animation)
    implementation(libs.androidx.compose.ui.util)
    // Video: one shared ExoPlayer and the Compose PlayerSurface.
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.ui.compose)

    testImplementation(libs.junit4)
    testImplementation(libs.kotlinx.serialization.json)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.roborazzi.junit.rule)
    testImplementation(libs.androidx.compose.ui.test.junit4)
}
