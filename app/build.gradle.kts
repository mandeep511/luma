plugins {
    alias(libs.plugins.luma.android.application)
    alias(libs.plugins.luma.android.compose)
    alias(libs.plugins.luma.metro)
    alias(libs.plugins.androidx.baselineprofile)
}

android {
    namespace = "app.luma.app"

    defaultConfig {
        applicationId = "app.luma.gallery"
        versionCode = 1
        versionName = "0.1.0"
    }

    buildFeatures { buildConfig = true }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            // Debug builds are for correctness, never for performance judgments.
        }
        release {
            // R8 full mode (android.enableR8.fullMode) + resource shrinking.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            // Unsigned until a release signing config exists (keystore never in git).
        }
        // Release-like, debug-signed, profileable: what Macrobenchmark measures.
        create("benchmark") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
            isDebuggable = false
        }
    }
}

baselineProfile {
    // Generate explicitly: ./gradlew :app:generateReleaseBaselineProfile
    automaticGenerationDuringBuild = false
    dexLayoutOptimization = true
}

dependencies {
    implementation(projects.core.common)
    implementation(projects.core.data)
    implementation(projects.core.designsystem)
    implementation(projects.core.model)
    // The first-use Locked gate and the one prompt configuration.
    implementation(projects.core.vault)
    // The Metro graph lives here, so every module contributing to AppScope must be a direct dep.
    implementation(projects.core.database)
    implementation(projects.core.imageloading)
    implementation(projects.core.media)
    implementation(projects.core.ml)
    implementation(projects.core.preferences)
    implementation(projects.core.telemetryAndroid)
    implementation(projects.core.generationRemote)

    implementation(projects.feature.all)
    implementation(projects.feature.onboarding)
    implementation(projects.feature.settings)
    implementation(projects.feature.diagnostics)
    implementation(projects.feature.editor)
    implementation(projects.feature.folders)
    implementation(projects.feature.memories)
    implementation(projects.feature.people)
    implementation(projects.feature.search)
    implementation(projects.feature.viewer)
    implementation(projects.feature.wardrobe)

    implementation(libs.androidx.activity.compose)
    // MainActivity is a FragmentActivity so BiometricPrompt can host the Locked door.
    implementation(libs.androidx.fragment)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.work.runtime)
    implementation(libs.androidx.lifecycle.viewmodel.navigation3)
    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.androidx.navigation3.ui)
    implementation(libs.androidx.profileinstaller)
    implementation(libs.androidx.tracing)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.core)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.metrox.viewmodel)
    implementation(libs.metrox.viewmodel.compose)

    // JankStats is referenced only behind BuildConfig.DEBUG; R8 strips it from release.
    implementation(libs.androidx.metrics.performance)
    debugImplementation(libs.leakcanary.android)

    baselineProfile(projects.baselineprofile)

    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    // WorkManager-backed tests initialize a real WorkDatabase per test: work-testing supplies
    // WorkManagerTestInitHelper (the same seam :core:ml's successor tests use).
    testImplementation(libs.androidx.work.testing)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
}
