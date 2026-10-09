// Source adapters (MediaStore, SAF) and change observation. Interfaces only for now.
plugins { alias(libs.plugins.luma.android.library) }

dependencies {
    api(projects.core.model)
    api(projects.core.common)
}
