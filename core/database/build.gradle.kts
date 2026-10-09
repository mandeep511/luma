plugins {
    alias(libs.plugins.luma.android.library)
    alias(libs.plugins.luma.android.room)
    alias(libs.plugins.luma.metro)
}

dependencies {
    // LumaDatabase's supertype must be visible where the Metro graph is generated (:app).
    api(libs.androidx.room3.runtime)
    implementation(projects.core.common)
    implementation(libs.kotlinx.coroutines.android)
}
