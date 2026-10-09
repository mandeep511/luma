// Repositories: the only layer features talk to. Combines catalog (Room) and sources (media).
plugins {
    alias(libs.plugins.luma.android.library)
    alias(libs.plugins.luma.metro)
}

dependencies {
    api(projects.core.model)
    api(projects.core.common)
    implementation(projects.core.database)
    implementation(projects.core.media)
}
