package app.luma.core.model

@JvmInline public value class PersonId(public val value: Long)

@JvmInline public value class FaceId(public val value: Long)

@JvmInline public value class FaceClusterId(public val value: Long)

/** Detector quality signals for one face. Never shown as percentages. */
public data class FaceQuality(
    /** 0..1 overall usefulness for identity (size, sharpness, pose, occlusion). */
    val score: Float,
    /** Face short edge in source pixels. */
    val sizePx: Int,
    val frontal: Boolean,
    val sharp: Boolean,
    val occluded: Boolean,
)

/**
 * Faces in the catalog, split by the two face-pipeline stages the People screen reports: [detected]
 * is every real face observation the detector found, [learned] is the subset that has an identity
 * vector (or was tagged by the user, which needs none) and can therefore be grouped.
 *
 * Real catalog counts, never estimates. A manual tag counts as learned because its identity is
 * user-provided; "not a face" observations are excluded from both.
 */
public data class FaceLearning(
    val detected: Int,
    val learned: Int,
    val regrouping: Boolean = false,
) {
    public val complete: Boolean
        get() = detected <= 0 || learned >= detected
}

/** How a face came to belong (or not) to a person. User decisions always win over clustering. */
public enum class FaceAssignment {
    /** Unassigned observation. */
    None,
    /** Assigned by clustering; may change on re-analysis. */
    Suggested,
    /** Confirmed by the user ("Yes, it's Asha"); clustering never moves it. */
    Confirmed,
    /** Manual tag "Added by you" (no face vector); clustering never overwrites it. */
    ManualTag,
    /** User said "Someone I don't know": stop asking. */
    Stranger,
    /** User said "Not a face". */
    NotAFace,
}

/** One face observation in one photo. */
public data class Face(
    val id: FaceId,
    val mediaId: MediaId,
    /** Normalized box in the displayed (oriented) image; for manual tags, the user's box. */
    val box: NormBox,
    val quality: FaceQuality?,
    val personId: PersonId?,
    val clusterId: FaceClusterId?,
    val assignment: FaceAssignment,
)

/**
 * A person: user-named (names are user-provided only) or an unnamed group. No inferred attributes
 * (age, relationship, emotion) ever exist in this model.
 */
public data class Person(
    val id: PersonId,
    /** Null for an unnamed group ("Who is this?"). */
    val name: String?,
    val coverFaceId: FaceId?,
    val coverMediaId: MediaId?,
    /** True when the user chose the cover. */
    val coverPinned: Boolean,
    val photoCount: Int,
    /** The person marked "This is me" (wardrobe setup, reference suggestions). At most one. */
    val isMe: Boolean,
    val hidden: Boolean,
    /** Ambiguous observations awaiting review ("Review 4 matches"). */
    val pendingReviewCount: Int,
)

/** A clustering group before or after naming; [personId] null means not yet a person. */
public data class FaceCluster(
    val id: FaceClusterId,
    val personId: PersonId?,
    val faceCount: Int,
    /** A few representative faces, best quality first (at most 8). */
    val representatives: List<FaceId>,
)

/**
 * One photo on a person page. [nearby] is true when the photo was included because it was taken
 * around a moment where the person was recognised, not because this person's face was assigned in
 * it. The distinction is display provenance only: no face or person assignment is written for a
 * nearby photo, so turning the preference off restores the exact face-only album.
 */
public data class PersonPhoto(val item: TimelineItem, val nearby: Boolean = false)

/** One ambiguous observation to review in People corrections (one at a time). */
public data class FaceReviewCandidate(
    val face: Face,
    val mediaUri: String,
    val mediaRevision: Long,
    /** Suggested person, or null when the suggestion is "new person". */
    val suggestedPersonId: PersonId?,
)

/**
 * Corrections. Every one commits locally at once, survives re-analysis (cannot-link / must-link
 * constraints) and returns an [UndoToken]. Moving one observation never merges identities.
 */
public sealed interface PersonCorrection {
    /** "Yes, it's {name}". */
    public data class Confirm(val face: FaceId, val person: PersonId) : PersonCorrection

    /** Move one observation to another (existing) person. */
    public data class MoveFace(val face: FaceId, val to: PersonId) : PersonCorrection

    /** Move one observation to a newly created person with [name] (null = unnamed). */
    public data class MoveFaceToNewPerson(val face: FaceId, val name: String?) : PersonCorrection

    /** "Not {name}, leave unnamed": adds a cannot-link constraint. */
    public data class NotThisPerson(val face: FaceId, val person: PersonId) : PersonCorrection

    /**
     * Reviewed detach: the face leaves [person] and returns to Review. It is not reassigned and the
     * cannot-link keeps it out of that person on later generations.
     */
    public data class DetachFace(val face: FaceId, val person: PersonId) : PersonCorrection

    /** "Someone I don't know". */
    public data class Stranger(val face: FaceId) : PersonCorrection

    public data class NotAFace(val face: FaceId) : PersonCorrection

    /** Manual tag for a face the detector missed. */
    public data class Tag(val mediaId: MediaId, val box: NormBox, val person: PersonId) :
        PersonCorrection

    /** Whole-group merge (its own review). [from] people are folded into [into]. */
    public data class Merge(val from: List<PersonId>, val into: PersonId) : PersonCorrection

    /** Whole-group split: [faces] leave [from] and form a new person named [newName]. */
    public data class Split(val from: PersonId, val faces: List<FaceId>, val newName: String?) :
        PersonCorrection
}

/** Local face-grouping consent. Separate from cloud generation consent. */
public enum class FaceGroupingConsent {
    NotAsked,
    Granted,
    Declined,
}
