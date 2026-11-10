package app.luma.core.model

@JvmInline public value class WardrobeItemId(public val value: Long)

@JvmInline public value class OutfitId(public val value: Long)

@JvmInline public value class ObservationId(public val value: Long)

@JvmInline public value class ReferencePhotoId(public val value: Long)

/** Broad slot used by the outfit builder (one-tap placement, Swap selected). */
public enum class GarmentSlot {
    Top,
    Bottom,
    OnePiece,
    Outerwear,
    Footwear,
    Accessory,
    Bag,
    Jewellery,
    Headwear,
    Drape,
}

/**
 * Garment categories, including Indian and global attire, without forcing everything into a Western
 * taxonomy. [Other] carries a free label on the item.
 */
public enum class GarmentCategory(public val slot: GarmentSlot) {
    Shirt(GarmentSlot.Top),
    TShirt(GarmentSlot.Top),
    Blouse(GarmentSlot.Top),
    Sweater(GarmentSlot.Top),
    Kurta(GarmentSlot.Top),
    Kurti(GarmentSlot.Top),
    Choli(GarmentSlot.Top),
    Trousers(GarmentSlot.Bottom),
    Jeans(GarmentSlot.Bottom),
    Shorts(GarmentSlot.Bottom),
    Skirt(GarmentSlot.Bottom),
    Salwar(GarmentSlot.Bottom),
    Churidar(GarmentSlot.Bottom),
    Palazzo(GarmentSlot.Bottom),
    Dhoti(GarmentSlot.Bottom),
    Dress(GarmentSlot.OnePiece),
    Jumpsuit(GarmentSlot.OnePiece),
    Saree(GarmentSlot.OnePiece),
    Lehenga(GarmentSlot.OnePiece),
    Anarkali(GarmentSlot.OnePiece),
    Sherwani(GarmentSlot.OnePiece),
    Jacket(GarmentSlot.Outerwear),
    Coat(GarmentSlot.Outerwear),
    Blazer(GarmentSlot.Outerwear),
    NehruJacket(GarmentSlot.Outerwear),
    Shawl(GarmentSlot.Drape),
    Dupatta(GarmentSlot.Drape),
    Scarf(GarmentSlot.Drape),
    Sneakers(GarmentSlot.Footwear),
    Shoes(GarmentSlot.Footwear),
    Sandals(GarmentSlot.Footwear),
    Boots(GarmentSlot.Footwear),
    Juttis(GarmentSlot.Footwear),
    Bag(GarmentSlot.Bag),
    Hat(GarmentSlot.Headwear),
    Turban(GarmentSlot.Headwear),
    Jewellery(GarmentSlot.Jewellery),
    Watch(GarmentSlot.Accessory),
    Belt(GarmentSlot.Accessory),
    Eyewear(GarmentSlot.Accessory),
    Other(GarmentSlot.Accessory),
}

public enum class Ownership {
    Owned,
    Borrowed,
    Retired,
}

/** Cutout pixels plus editable mask, stored app-privately. [revision] changes on mask edits. */
public data class CutoutRef(
    /** App-private file key (not a path, not a content URI). */
    val key: String,
    val revision: Long,
    val widthPx: Int,
    val heightPx: Int,
    /** The source photo and the region it was cut from (the evidence). */
    val sourceMediaId: MediaId,
    val sourceBox: NormBox,
)

public enum class ItemViewKind {
    Front,
    Back,
    Worn,
    Detail,
}

public data class ItemView(val kind: ItemViewKind, val cutout: CutoutRef)

/** A confirmed inventory item. Observations stay separate (see [GarmentObservation]). */
public data class WardrobeItem(
    val id: WardrobeItemId,
    val name: String,
    val category: GarmentCategory,
    /** Free label for [GarmentCategory.Other] or a user-specific name ("Bandhgala"). */
    val customCategoryLabel: String?,
    val ownership: Ownership,
    /** Default cover is a cutout of real pixels; a studio preview is never the default. */
    val cover: CutoutRef?,
    val views: List<ItemView>,
    /** Dominant colour as ARGB, for filtering and tray tint; null when unknown. */
    val colorArgb: Int?,
    val notes: String?,
    /** "Seen in N photos" (truthful: confirmed observations, not inferred wears). */
    val seenInPhotos: Int,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
)

public enum class ObservationStatus {
    /** In the candidate tray. */
    Candidate,
    /** Added to inventory, or linked via "Same as". */
    Confirmed,
    NotMine,
    NotClothing,
}

/**
 * One garment seen in one photo. Two black shirts stay separate until evidence or the user merges.
 */
public data class GarmentObservation(
    val id: ObservationId,
    val mediaId: MediaId,
    val box: NormBox,
    val category: GarmentCategory?,
    /** The person instance wearing it, when attribution did not abstain. */
    val personId: PersonId?,
    val status: ObservationStatus,
    val itemId: WardrobeItemId?,
    /** Suggested existing item for "Same as", when retrieval found one. */
    val suggestedItemId: WardrobeItemId?,
    val cutout: CutoutRef?,
)

/** Candidate tray decisions. */
public sealed interface CandidateDecision {
    /** Add as a new item. */
    public data class Add(val category: GarmentCategory, val name: String?) : CandidateDecision

    public data class SameAs(val item: WardrobeItemId) : CandidateDecision

    public data object NotMine : CandidateDecision

    public data object NotClothing : CandidateDecision
}

/** One garment on the outfit canvas. */
public data class OutfitPiece(
    val itemId: WardrobeItemId,
    /** Placement on the canvas in normalized canvas coordinates. */
    val placement: NormRect,
    /** Z order, ascending. */
    val z: Int,
    /** Pinned pieces stay when the rest is swapped. */
    val pinned: Boolean,
)

public data class Outfit(
    val id: OutfitId,
    val name: String,
    val pieces: List<OutfitPiece>,
    /** Generated previews linked to this outfit, newest first. */
    val previews: List<RenderKey>,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
)

public enum class ReferenceSlot {
    /** Required for "on you". */
    FullBody,
    Face,
    SecondAngle,
}

public enum class ReferenceCheck {
    FaceVisible,
    WholeBody,
    SinglePerson,
    Resolution,
    NotFiltered,
    Lighting,
}

public data class ReferenceCheckResult(
    val check: ReferenceCheck,
    val passed: Boolean,
    /** Gentle fix copy ("Crop to you", "Try a brighter photo", "Retake"); null when passed. */
    val fix: String?,
)

/**
 * A private reference photo of the user (max three). The pixels are an encrypted, re-encoded copy
 * in app-private no-backup storage; the original is never linked by path. Used only in a generation
 * the user starts with the reference included.
 */
public data class ReferencePhoto(
    val id: ReferencePhotoId,
    val slot: ReferenceSlot,
    val revision: Long,
    val widthPx: Int,
    val heightPx: Int,
    val checks: List<ReferenceCheckResult>,
    /** Only no-person or unusably small images block; everything else is "Use anyway". */
    val blocked: Boolean,
    /** Older than the chosen staleness interval or failing re-checks: quiet "Update?". */
    val stale: Boolean,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
)

/** A ranked suggestion from the user's own face group, with the reason it was chosen. */
public data class ReferenceSuggestion(
    val mediaId: MediaId,
    val uri: String,
    val revision: Long,
    val slot: ReferenceSlot,
    /** "Full body · facing camera · well lit · Aug 2026". */
    val reason: String,
)
