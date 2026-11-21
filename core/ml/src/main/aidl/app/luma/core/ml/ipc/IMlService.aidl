package app.luma.core.ml.ipc;

import app.luma.core.ml.ipc.IMlCallback;
import app.luma.core.ml.ipc.IMlStatusListener;

/**
 * The `:ml` control channel (ml-runtime.md section 12). Binder carries control messages only:
 * ids, regions, task kinds, priorities, supersession keys. Pixels and tensors never cross it; the
 * `:ml` process reads media itself, and large payloads move through SharedMemory.
 *
 * Versioned: clients check protocolVersion() == Wire.VERSION after binding.
 * Synchronous methods are called from background threads only, never the main thread.
 */
interface IMlService {
    int protocolVersion();

    oneway void submit(long requestId, in Bundle request, IMlCallback callback);
    oneway void cancel(long requestId);

    oneway void hint(long leaseId, in byte[] hint, long ttlMillis);
    oneway void renewHint(long leaseId, long ttlMillis);
    oneway void closeHint(long leaseId);

    oneway void signal(in byte[] signal);

    /** Returns after the plan is durable in the ledger. */
    void enqueueBulk(in Bundle plan);
    /** At most 32 committed 256-D vectors; never pixels or unbounded library payloads. */
    byte[] imageVectorPage(long afterSeq, long afterAsset);
    /**
     * At most 32 committed OCR records after cursor (afterSeq, afterAsset). Wire-encoded
     * `app.luma.core.model.OcrPage`; null means "nothing new" or a transient runtime state.
     */
    byte[] ocrPage(long afterSeq, long afterAsset);
    /**
     * At most 32 committed object records after cursor (afterSeq, afterAsset). Wire-encoded
     * `app.luma.core.model.ObjectPage`; null means "nothing new" or a transient runtime state.
     */
    byte[] objectPage(long afterSeq, long afterAsset);
    /**
     * At most 32 committed face records after cursor (afterSeq, afterAsset). Wire-encoded
     * `app.luma.core.model.FacePage`; null when face grouping is off or nothing is new.
     */
    byte[] facePage(long afterSeq, long afterAsset);
    /** Bounded metadata-only membership page; no paths, pixels or vectors. */
    long[] assetIdsAfter(long after, int limit);
    void forget(in long[] assets);
    void setHidden(in long[] assets, boolean hidden);
    void setBulkPaused(boolean paused);
    void setIndexPolicy(in byte[] policy);
    long openBulkWindow(int context);
    void closeBulkWindow(long token);

    /**
     * The catalog's face tables are empty (a purge ran); the runtime forgets its face results when
     * its ledger still claims them. True when stale evidence was forgotten.
     */
    boolean reconcileFaceEvidence(boolean catalogFaceEvidenceEmpty);

    /** A model pack was downloaded, verified or deleted: refresh residency disk levels. */
    void refreshModels();

    void registerStatus(IMlStatusListener listener);
    void unregisterStatus(IMlStatusListener listener);
}
