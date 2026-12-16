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
    // Export copy: orientation of the source and the metadata policy of the copy.
    implementation(libs.androidx.exifinterface)
    // Video trim preview: one ExoPlayer and the Compose surface.
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.transformer)
    implementation(libs.androidx.media3.effect)
    implementation(libs.androidx.media3.ui.compose)

    testImplementation(libs.junit4)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.androidx.compose.ui.test.junit4)
}
