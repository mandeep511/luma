// Pure Kotlin: dispatchers, app scope, result types. Metro contributes the bindings.
plugins {
    alias(libs.plugins.luma.jvm.library)
    alias(libs.plugins.luma.metro)
}

dependencies { api(libs.kotlinx.coroutines.core) }
