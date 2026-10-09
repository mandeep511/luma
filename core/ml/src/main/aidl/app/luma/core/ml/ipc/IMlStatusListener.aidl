package app.luma.core.ml.ipc;

/** Coarse runtime state and coverage (at most ~4 Hz, only on change). */
oneway interface IMlStatusListener {
    void onState(in byte[] state);
    void onCoverage(in byte[] coverage);
}
