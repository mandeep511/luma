package app.luma.core.model

/**
 * Producer identities for paged analysis results. A row is only valid for the version that wrote
 * it, so bumping a slot invalidates its rows instead of mixing two models' output. The runtime and
 * the catalog must use the same constants (never repeat these strings at a call site).
 */
public object AnalysisVersions {
    /** PP-OCRv6s detector+recognizer bundle. */
    public const val Ocr: String = "ocr.ppocrv6s@3e5c5c6"

    /** COCO-80 object detector used for Things, search evidence and the viewer's object chips. */
    public const val Objects: String = "objects.coco80@1"

    /**
     * YuNet 2023mar detector with the InsightFace buffalo_l ArcFace R50 identity head (WebFace600K,
     * `w600k_r50.onnx` from the `immich-app/buffalo_l` mirror at revision `d0971591`); one face
     * result carries both, so the pair is the producer identity. This string is the consumer-side
     * validity check: a record written under the old buffalo_s producer is dropped, not mixed. The
     * slot's own version (`arcface-r50-w600k@d0971591-rgb`) is the ledger key.
     */
    public const val FacesYuNetArcFaceR50: String = "faces.yunet-arcface_r50@d0971591-rgb"

    /** COCO has contiguous class ids 0..79; [ObjectLabel.classId] is always in this range. */
    public const val ObjectClassCount: Int = 80

    /** Producer version strings are short model identities; anything longer is rejected. */
    public const val MaxVersionChars: Int = 128
}
