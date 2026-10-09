// Bounded, prioritized, cancellable thumbnail pipeline. Interface first; the implementation
// (provider thumbnails + size-targeted decode, optional Coil backend for the viewer) comes later.
plugins { alias(libs.plugins.luma.android.library) }

dependencies {
    api(projects.core.model)
    implementation(projects.core.common)
}
