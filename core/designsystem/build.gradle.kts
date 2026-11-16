// Build file owned by the build/scaffold work; sources under src/** are owned by the design system.
plugins {
    alias(libs.plugins.luma.android.library)
    alias(libs.plugins.luma.android.compose)
    alias(libs.plugins.roborazzi)
}

android {
    // Overrides the path-derived default (app.luma.core.designsystem) to match the source packages.
    namespace = "app.luma.designsystem"
    // Resources (app.luma.designsystem.R) are needed for the bundled variable fonts in res/font.
    buildFeatures { androidResources = true }
    // Robolectric screenshot tests need merged resources (fonts) and the test manifest.
    testOptions { unitTests.isIncludeAndroidResources = true }
}

// JVM screenshot tests (Robolectric native graphics, no emulator):
//   ./gradlew :core:designsystem:recordRoborazziDebug   (re-record goldens)
//   ./gradlew :core:designsystem:verifyRoborazziDebug   (fail on any pixel diff)
// Goldens are committed under src/test/snapshots (PNG, covered by LFS).
roborazzi { outputDir.set(layout.projectDirectory.dir("src/test/snapshots")) }

tasks.withType<Test>().configureEach {
    // Robolectric SDK 36 reaches into FileDescriptor internals; JDK 17+ needs the package opened.
    jvmArgs("--add-opens=java.base/jdk.internal.access=ALL-UNNAMED")
    maxHeapSize = "2g"
}

// compose-stability.conf in this directory is added automatically by luma.android.compose
// (alongside the root compose-stability.conf); no composeCompiler block needed here.

dependencies {
    // Shared photo-action copy is keyed by the domain action and expects LumaError outcomes.
    implementation(projects.core.model)
    implementation(projects.core.common)
    // Consumers (features, :app) use these types directly through the design system API.
    api(platform(libs.androidx.compose.bom))
    api(libs.androidx.compose.animation)
    api(libs.androidx.compose.foundation)
    api(libs.androidx.compose.runtime)
    api(libs.androidx.compose.ui)
    api(libs.androidx.compose.ui.util)
    // PredictiveBackHandler for LumaBottomSheet / LumaDialog.
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)

    // ui-tooling-preview / debug ui-tooling come from luma.android.compose.
    // JUnit (plus coroutines-test, turbine) comes from luma.android.library for JVM unit tests.
    testImplementation(libs.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.roborazzi.junit.rule)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    // Registers ComponentActivity for createAndroidComposeRule in Robolectric.
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
