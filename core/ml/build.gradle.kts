// On-device ML runtime and model scheduler. Intentionally empty: the design (single admitted AI
// work lane, model lifecycle, memory/thermal policy, runtime choice) lives in
// docs/architecture/ml-runtime.md. Add dependencies (e.g. libs.litert) only when implementing it.
plugins { alias(libs.plugins.luma.android.library) }
