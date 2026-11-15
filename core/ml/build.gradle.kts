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
}
