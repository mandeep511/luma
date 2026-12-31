// Bounded, prioritized, cancellable thumbnail pipeline (provider thumbnails + cell-sized crops,
// memory LRU + disk cache), plus the Compose painter/binder cells use. The binder is a plain
// Modifier.Node, so this module needs Compose UI but not the Compose compiler.
plugins {
    alias(libs.plugins.luma.android.library)
    alias(libs.plugins.luma.metro)
}

dependencies {
    api(projects.core.model)
    implementation(projects.core.common)
    implementation(libs.androidx.exifinterface)
    implementation(platform(libs.androidx.compose.bom))
    api(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.robolectric)
}
