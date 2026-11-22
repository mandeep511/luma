package app.luma.core.data.people
/**
 * Detector confidence is not recognition quality. Only qualified detections can found identities.
 * Other producers must define their own calibrated admission contract; do not apply YuNet scores to
 * an unrelated detector. Weak observations remain reviewable and may attach with corroboration.
 */
internal object PeopleFaceAdmission {
    const val MIN_YUNET_SEED_CONFIDENCE = .85f

    fun canSeed(producer: String?, confidence: Float?): Boolean =
        producer?.startsWith("faces.yunet-") != true ||
            (confidence != null &&
                confidence.isFinite() &&
                confidence >= MIN_YUNET_SEED_CONFIDENCE &&
                confidence <= 1f)
}
