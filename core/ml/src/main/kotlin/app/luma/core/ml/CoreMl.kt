package app.luma.core.ml

/**
 * Placeholder for Luma's on-device ML runtime: EmbeddingGemma embeddings, YOLO detection,
 * segmentation and optional generation, all behind one admission-controlled scheduler.
 *
 * The design lives in `docs/architecture/ml-runtime.md`. Do not add model code here until it lands.
 * Gestures never wait for inference; nothing in this module may run on the main thread.
 */
internal object CoreMl
