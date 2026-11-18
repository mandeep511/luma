// On-device ML runtime host (docs/architecture/ml-runtime.md): the `:ml` process service and its
// AIDL boundary, the UI-process client, WorkManager indexing and the Finish-now foreground
// service, model slots (LiteRT, LiteRT-LM, ONNX Runtime, MediaPipe), the Room work ledger and the
// mmap'd vector index. The scheduler itself is pure JVM in :core:ml-scheduler. Wiring: WIRING.md.
plugins {
    alias(libs.plugins.luma.android.library)
    alias(libs.plugins.luma.android.room)
    alias(libs.plugins.luma.metro)
}

// Module-specific: the `:ml` boundary is an AIDL contract (section 12). Candidate for a
// `luma.android.aidl` convention if a second module ever needs AIDL.
android { buildFeatures { aidl = true } }

// The successor tests assert WorkManager rows, not call counts: work-testing supplies
// WorkManagerTestInitHelper, and Robolectric supplies the Context and a real WorkDatabase.
android { testOptions { unitTests.isIncludeAndroidResources = true } }

tasks.withType<Test>().configureEach {
    // Robolectric SDK 36 reaches into FileDescriptor internals; JDK 17+ needs the package opened.
    jvmArgs("--add-opens=java.base/jdk.internal.access=ALL-UNNAMED")
}

dependencies {
    api(projects.core.mlScheduler)
    api(projects.core.model)
    implementation(projects.core.common)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.tracing)
    implementation(libs.androidx.work.runtime)
    implementation(libs.kotlinx.coroutines.android)

    // Model backends. Weights are never in git: packs download on demand (models/ModelPacks.kt).
    implementation(libs.litert)
    implementation(libs.litertlm.android)
    implementation(libs.litert.npu.google.tensor)
    implementation(libs.mediapipe.tasks.vision)
    implementation(libs.onnxruntime.android)

    // WorkManager on the host JVM: the drain's invariant is "a row exists", so the test needs the
    // real enqueue path (APPEND/KEEP semantics included), not a mock.
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.work.testing)
    // Ledger tests run Room on the host JVM: the JVM build of the bundled SQLite driver supplies
    // the same SQLite the app ships (the Android artifact would need libsqliteJni.so).
    testImplementation(libs.androidx.sqlite.bundled.jvm)
}
