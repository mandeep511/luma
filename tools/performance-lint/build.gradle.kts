plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin { jvmToolchain(21) }

dependencies {
    compileOnly(libs.android.lintApi)
    testImplementation(libs.android.lintApi)
    testImplementation(libs.android.lintTests)
    testImplementation(libs.junit4)
}
