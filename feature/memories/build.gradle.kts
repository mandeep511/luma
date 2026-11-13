plugins {
    alias(libs.plugins.luma.android.feature)
    alias(libs.plugins.roborazzi)
}

android {
    // Copy lives in resources; dates and counts are formatted in one pure function.
    buildFeatures { androidResources = true }
    testOptions { unitTests.isIncludeAndroidResources = true }
}

// JVM screen tests (Robolectric native graphics). Screenshots:
//   ./gradlew :feature:memories:recordRoborazziDebug   /   :feature:memories:verifyRoborazziDebug
roborazzi { outputDir.set(layout.projectDirectory.dir("src/test/snapshots")) }

tasks.withType<Test>().configureEach {
    // Robolectric SDK 36 reaches into FileDescriptor internals; JDK 17+ needs the package opened.
    jvmArgs("--add-opens=java.base/jdk.internal.access=ALL-UNNAMED")
    maxHeapSize = "1536m"
}

dependencies {
    implementation(libs.androidx.datastore.preferences)

    // BackHandler and the Compose activity host used by screenshot tests.
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.animation)

    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.androidx.compose.ui.test.junit4)
}
