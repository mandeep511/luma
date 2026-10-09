// Macrobenchmarks against :app's release-like `benchmark` build type on a physical device:
//   ./gradlew :benchmark:connectedBenchmarkAndroidTest
plugins { alias(libs.plugins.luma.android.test) }

android {
    buildTypes {
        // Must match the :app build type name; mirrors its release-like, debug-signed setup.
        create("benchmark") {
            isDebuggable = true
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
        }
    }
}

androidComponents {
    beforeVariants { variant -> variant.enable = variant.buildType == "benchmark" }
}

dependencies {
    implementation(libs.androidx.benchmark.macro.junit4)
    implementation(libs.androidx.test.ext.junit)
    implementation(libs.androidx.test.runner)
    implementation(libs.androidx.test.uiautomator)
}
