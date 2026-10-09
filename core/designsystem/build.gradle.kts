// Build file owned by the build/scaffold work; sources under src/** are owned by the design system.
plugins {
    alias(libs.plugins.luma.android.library)
    alias(libs.plugins.luma.android.compose)
}

android {
    // Overrides the path-derived default (app.luma.core.designsystem) to match the source packages.
    namespace = "app.luma.designsystem"
    // Resources (app.luma.designsystem.R) are needed for the bundled variable fonts in res/font.
    buildFeatures { androidResources = true }
}

// compose-stability.conf in this directory is added automatically by luma.android.compose
// (alongside the root compose-stability.conf); no composeCompiler block needed here.

dependencies {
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
}
