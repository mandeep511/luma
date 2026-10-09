// Source adapters (MediaStore, SAF, synthetic fixtures), date resolution and change observation.
plugins {
    alias(libs.plugins.luma.android.library)
    alias(libs.plugins.luma.metro)
}

dependencies {
    api(projects.core.model)
    api(projects.core.common)
    implementation(libs.androidx.exifinterface)
    implementation(libs.kotlinx.coroutines.android)
}
