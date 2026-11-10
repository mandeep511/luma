package app.luma.core.model

/**
 * Stored AI-information state, highest precedence first (docs/research/ai-image-provenance.md
 * §6.1). Lower signals never override a higher one; they only add evidence. Copy never says "Not
 * AI" or "Real".
 */
public enum class AiInfoState {
    /** Gallery generated this image (database record, never detection). */
    AI_LUMA,
    /** Valid C2PA, digital source type trainedAlgorithmicMedia. */
    AI_VERIFIED,
    /** Valid C2PA with an AI edit action or compositeWithTrainedAlgorithmicMedia. */
    AI_EDITED,
    /** The user recorded a SynthID / Verify positive. */
    AI_WATERMARK_USER,
    /** Unsigned IPTC/XMP/EXIF/PNG-chunk claim of AI. */
    AI_TAGGED,
    /** Valid C2PA from a camera claim, no AI action. */
    CAMERA_CREDENTIALED,
    /** Optional classifier above a calibrated threshold, nothing above it. */
    LIKELY_AI_CLASSIFIER,
    /** Manifest parses, but the signer is untrusted or validation failed. */
    SIGNED_UNTRUSTED,
    /** Default: nothing found. */
    NO_SIGNALS;

    /** States allowed in the header AI line (viewer-details.md §5.2). */
    public val showsAiLine: Boolean
        get() =
            this == AI_LUMA ||
                this == AI_VERIFIED ||
                this == AI_EDITED ||
                this == AI_WATERMARK_USER ||
                this == AI_TAGGED

    /** States matched by the "AI-generated" search filter (estimates only when opted in). */
    public val matchesAiFilter: Boolean
        get() = showsAiLine
}

/** Evidence tier badges. */
public enum class ProvenanceTier {
    Verified,
    Recorded,
    Tagged,
    Unverified,
    YouChecked,
    Checked,
    Estimated,
}

public enum class SignalKind {
    C2pa,
    DigitalSourceType,
    C2paAction,
    IptcDigitalSourceType,
    XmpTag,
    ExifSoftware,
    PngTextChunk,
    SynthIdUserCheck,
    Classifier,
    GalleryRecord,
}

/** One row of "Show evidence". */
public data class ProvenanceSignal(
    val kind: SignalKind,
    val tier: ProvenanceTier,
    /** Field or assertion name ("IPTC digital source type"). */
    val field: String?,
    /** Value as written ("trainedAlgorithmicMedia"). */
    val value: String?,
    /** Signer/issuer or device for C2PA. */
    val issuer: String?,
    /** False for an absent or invalid signal shown for completeness ("None in this file"). */
    val present: Boolean,
    /** Validation failure in plain words, when any. */
    val failure: String?,
)

/** Which service the user checked with for an invisible watermark. */
public enum class WatermarkService {
    Google,
    OpenAI,
}

public data class UserWatermarkCheck(
    val service: WatermarkService,
    val found: Boolean,
    val checkedAtMillis: Long,
)

/** Gallery's own record for an image it generated (state [AiInfoState.AI_LUMA]). */
public data class GenerationRecord(
    val renderKey: RenderKey,
    val providerName: String,
    val model: String,
    val feature: GenFeature,
    val createdAtMillis: Long,
    val sourceItems: List<WardrobeItemId>,
    /** Whether the reference photo was included, and which revision. */
    val referenceRevision: Long?,
    val costMicrosUsd: Long?,
    /** Provider-embedded signals found in the returned bytes (left as returned). */
    val providerSignalsFound: Boolean?,
)

/** Everything Details' AI info row needs for one item. */
public data class Provenance(
    val mediaId: MediaId,
    val state: AiInfoState,
    val signals: List<ProvenanceSignal>,
    /** Null when the item has not been checked yet. */
    val checkedAtMillis: Long?,
    val readerVersion: String?,
    val trustListVersion: String?,
    val generated: GenerationRecord?,
    val userCheck: UserWatermarkCheck?,
    /** "Based on an image with Content Credentials" for Gallery-edited versions. */
    val inheritedFromOriginal: AiInfoState?,
) {
    public companion object {
        public fun unchecked(mediaId: MediaId): Provenance =
            Provenance(
                mediaId,
                AiInfoState.NO_SIGNALS,
                emptyList(),
                null,
                null,
                null,
                null,
                null,
                null,
            )
    }
}
