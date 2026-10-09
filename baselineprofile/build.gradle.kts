// Generates :app's Baseline + Startup Profile on a connected device/emulator (API 33+ or rooted):
//   ./gradlew :app:generateReleaseBaselineProfile
plugins {
    alias(libs.plugins.luma.android.test)
    alias(libs.plugins.androidx.baselineprofile)
}

baselineProfile { useConnectedDevices = true }

dependencies {
    implementation(libs.androidx.benchmark.macro.junit4)
    implementation(libs.androidx.test.ext.junit)
    implementation(libs.androidx.test.runner)
    implementation(libs.androidx.test.uiautomator)
}
