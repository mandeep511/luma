package app.luma.core.ml.ipc;

/**
 * Results for one request, delivered in order (oneway calls on one binder are ordered).
 * Payloads are Wire-encoded; large ones travel as SharedMemory inside the Bundle.
 */
oneway interface IMlCallback {
    void onPartial(long requestId, in Bundle payload);
    void onResult(long requestId, in Bundle payload);
}
