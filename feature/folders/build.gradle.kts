plugins {
    alias(libs.plugins.luma.android.feature)
    alias(libs.plugins.roborazzi)
}

android {
    // Localized strings and plurals for Folders. (Candidate for the feature convention plugin.)
    buildFeatures { androidResources = true }
    testOptions { unitTests.isIncludeAndroidResources = true }
}

// JVM screen tests (Robolectric native graphics). Screenshots:
//   ./gradlew :feature:folders:recordRoborazziDebug   /   :feature:folders:verifyRoborazziDebug
roborazzi { outputDir.set(layout.projectDirectory.dir("src/test/snapshots")) }

tasks.withType<Test>().configureEach {
    // Robolectric SDK 36 reaches into FileDescriptor internals; JDK 17+ needs the package opened.
    jvmArgs("--add-opens=java.base/jdk.internal.access=ALL-UNNAMED")
    maxHeapSize = "2g"
}

dependencies {
    // Consent IntentSender launcher, BackHandler, permission/settings intents.
    implementation(libs.androidx.activity.compose)

    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.androidx.compose.ui.test.junit4)
}
