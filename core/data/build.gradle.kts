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
    implementation(libs.androidx.room3.runtime)
    implementation(libs.kotlinx.coroutines.android)

    // Catalog tests run Room on the host JVM: Robolectric supplies a Context and the JVM build of
    // the bundled SQLite driver supplies the same SQLite the app ships.
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.sqlite.bundled.jvm)
}
