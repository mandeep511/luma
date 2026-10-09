plugins {
    alias(libs.plugins.luma.android.feature)
    alias(libs.plugins.roborazzi)
}

android {
    // Localized strings and plurals for People.
    buildFeatures { androidResources = true }
    testOptions { unitTests.isIncludeAndroidResources = true }
}

// JVM screen tests (Robolectric native graphics). Screenshots:
//   ./gradlew :feature:people:recordRoborazziDebug   /   :feature:people:verifyRoborazziDebug
roborazzi { outputDir.set(layout.projectDirectory.dir("src/test/snapshots")) }

tasks.withType<Test>().configureEach {
    // Robolectric SDK 36 reaches into FileDescriptor internals; JDK 17+ needs the package opened.
    jvmArgs("--add-opens=java.base/jdk.internal.access=ALL-UNNAMED")
    maxHeapSize = "2g"
}

dependencies {
    // BackHandler (selection, search, sheets).
    implementation(libs.androidx.activity.compose)
    // Count roll and list reflow on merge.
    implementation(libs.androidx.compose.animation)

    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
