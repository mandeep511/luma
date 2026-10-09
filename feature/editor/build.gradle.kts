plugins {
    alias(libs.plugins.luma.android.feature)
    alias(libs.plugins.roborazzi)
}

android { testOptions { unitTests.isIncludeAndroidResources = true } }

// JVM screen tests (Robolectric native graphics). Screenshots:
//   ./gradlew :feature:editor:recordRoborazziDebug   /   :feature:editor:verifyRoborazziDebug
roborazzi { outputDir.set(layout.projectDirectory.dir("src/test/snapshots")) }

tasks.withType<Test>().configureEach {
    // Robolectric SDK 36 reaches into FileDescriptor internals; JDK 17+ needs the package opened.
    jvmArgs("--add-opens=java.base/jdk.internal.access=ALL-UNNAMED")
    maxHeapSize = "2g"
}

dependencies {
    // Recipe and draft (undo/redo) persistence format.
    implementation(libs.kotlinx.serialization.json)
    // BackHandler for Cancel-with-changes.
    implementation(libs.androidx.activity.compose)

    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.androidx.compose.ui.test.junit4)
}
