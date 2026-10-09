// User settings storage and registry (docs/design/settings.md). Typed keys, defaults, observation.
plugins {
    alias(libs.plugins.luma.android.library)
    alias(libs.plugins.luma.metro)
}

android { namespace = "app.luma.core.preferences" }

dependencies { api(libs.kotlinx.coroutines.core) }
