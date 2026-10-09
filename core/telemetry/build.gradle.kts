// Pure Kotlin telemetry core (docs/architecture/telemetry.md): metric definitions, zero-allocation
// recording, aggregation and the compact storage format. Android hooks live in
// :core:telemetry-android. No runtime dependencies (not even coroutines), by design (section 13).
plugins {
    alias(libs.plugins.luma.jvm.library)
    alias(libs.plugins.luma.metro)
}

// Hot-path micro-benchmarks (plain nanoTime harness, no JMH): ./gradlew :core:telemetry:runBench
// The harness lives beside the tests so it shares the synthetic catalog.
tasks.register<JavaExec>("runBench") {
    group = "verification"
    description = "Hot-path micro-benchmarks; prints ns/op."
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("app.luma.core.telemetry.BenchKt")
    jvmArgs("-Xmx512m", "-XX:+UseSerialGC")
}

// Desktop decoder: ./gradlew :core:telemetry:decode --args="<dir|bundle.lumatel>"
tasks.register<JavaExec>("decode") {
    group = "verification"
    description = "Decodes a telemetry directory or .lumatel bundle."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("app.luma.core.telemetry.reader.DecoderCli")
}
