plugins {
    alias(libs.plugins.luma.android.feature)
    alias(libs.plugins.roborazzi)
}

android { testOptions { unitTests.isIncludeAndroidResources = true } }

// JVM screen tests (Robolectric native graphics). Screenshots:
//   ./gradlew :feature:wardrobe:recordRoborazziDebug   /   :feature:wardrobe:verifyRoborazziDebug
roborazzi { outputDir.set(layout.projectDirectory.dir("src/test/snapshots")) }

tasks.withType<Test>().configureEach {
    // Robolectric SDK 36 reaches into FileDescriptor internals; JDK 17+ needs the package opened.
    jvmArgs("--add-opens=java.base/jdk.internal.access=ALL-UNNAMED")
    maxHeapSize = "2g"
}

dependencies {
    // Generation defaults (enabled, include reference, ask threshold, queue network) are settings.
    implementation(projects.core.preferences)
    // BackHandler, system camera (TakePicture) launcher for the reference framing card.
    implementation(libs.androidx.activity.compose)

    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.androidx.compose.ui.test.junit4)
}
