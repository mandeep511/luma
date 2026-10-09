plugins {
    alias(libs.plugins.luma.android.feature)
    alias(libs.plugins.roborazzi)
}

android {
    // Localized strings and plurals for Search and Explore.
    buildFeatures { androidResources = true }
    testOptions { unitTests.isIncludeAndroidResources = true }
}

// JVM screen tests (Robolectric native graphics). Screenshots:
//   ./gradlew :feature:search:recordRoborazziDebug   /   :feature:search:verifyRoborazziDebug
roborazzi { outputDir.set(layout.projectDirectory.dir("src/test/snapshots")) }

tasks.withType<Test>().configureEach {
    // Robolectric SDK 36 reaches into FileDescriptor internals; JDK 17+ needs the package opened.
    jvmArgs("--add-opens=java.base/jdk.internal.access=ALL-UNNAMED")
    maxHeapSize = "2g"
}

dependencies {
    // BackHandler (reformulation history, close-with-morph).
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.animation)

    // junit4, coroutines-test and turbine come from luma.android.library.
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    // ui-test-manifest (ComponentActivity for createAndroidComposeRule) comes from the feature
    // convention plugin.
}
