// Pure-JVM ML runtime core (docs/architecture/ml-runtime.md): the public `Ml` API (section 8), the
// Conductor (job classes C0-C4, quanta, supersession/coalescing/inheritance), the governor, the
// residency manager, the work-ledger interface, the per-asset DAG and the wire codec used across
// the `:ml` process boundary. No Android: everything here is host-testable with virtual time.
// Android backends, the `:ml` service and the Room ledger live in :core:ml.
plugins { alias(libs.plugins.luma.jvm.library) }

dependencies {
    api(projects.core.model)
    api(libs.kotlinx.coroutines.core)
}
