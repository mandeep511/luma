package app.luma.feature.wardrobe.data.fake

import app.luma.core.model.CutoutRef
import app.luma.core.model.GarmentCategory
import app.luma.core.model.GarmentObservation
import app.luma.core.model.ItemView
import app.luma.core.model.ItemViewKind
import app.luma.core.model.MediaId
import app.luma.core.model.NormBox
import app.luma.core.model.NormRect
import app.luma.core.model.ObservationId
import app.luma.core.model.ObservationStatus
import app.luma.core.model.Outfit
import app.luma.core.model.OutfitId
import app.luma.core.model.OutfitPiece
import app.luma.core.model.Ownership
import app.luma.core.model.Person
import app.luma.core.model.PersonId
import app.luma.core.model.ReferenceCheck
import app.luma.core.model.ReferenceCheckResult
import app.luma.core.model.ReferencePhoto
import app.luma.core.model.ReferencePhotoId
import app.luma.core.model.ReferenceSlot
import app.luma.core.model.ReferenceSuggestion
import app.luma.core.model.WardrobeItem
import app.luma.core.model.WardrobeItemId

/**
 * Deterministic sample wardrobe (mocks 12 to 20: Asha's Goa trip). Used by the in-memory fakes, the
 * unit tests and the screenshot tests. Media ids are synthetic catalog ids.
 */
object WardrobeSamples {
    /** 24 Aug 2026, 12:00 UTC. */
    const val GOA_DAY = 1_787_572_800_000L

    /** 12 Mar 2026, 12:00 UTC: when the sample reference was set. */
    const val REFERENCE_DAY = 1_773_316_800_000L

    private const val DAY = 86_400_000L

    val Asha = PersonId(1)
    val Rohan = PersonId(2)

    val people: List<Person> =
        listOf(
            Person(Asha, "Asha", null, MediaId(101), false, 412, isMe = false, false, 0),
            Person(Rohan, "Rohan", null, MediaId(140), false, 168, isMe = false, false, 0),
        )

    private fun cutout(key: String, media: Long, w: Int = 800, h: Int = 800) =
        CutoutRef(key, 1, w, h, MediaId(media), NormBox(0.2f, 0.25f, 0.8f, 0.9f))

    private fun item(
        id: Long,
        name: String,
        category: GarmentCategory,
        color: Long,
        seen: Int,
        media: Long,
        ownership: Ownership = Ownership.Owned,
        custom: String? = null,
        notes: String? = null,
    ): WardrobeItem {
        val c = cutout("sample/$id", media)
        return WardrobeItem(
            id = WardrobeItemId(id),
            name = name,
            category = category,
            customCategoryLabel = custom,
            ownership = ownership,
            cover = c,
            views = listOf(ItemView(ItemViewKind.Worn, c)),
            colorArgb = color.toInt(),
            notes = notes,
            seenInPhotos = seen,
            createdAtMillis = GOA_DAY,
            updatedAtMillis = GOA_DAY,
        )
    }

    val LinenShirt = WardrobeItemId(1)
    val BlueJeans = WardrobeItemId(2)
    val Sandals = WardrobeItemId(3)

    val items: List<WardrobeItem> =
        listOf(
            item(1, "Linen shirt", GarmentCategory.Shirt, 0xFFF3EFE6, 3, 101, notes = "Linen"),
            item(2, "Blue jeans", GarmentCategory.Jeans, 0xFF4A6A94, 5, 102),
            item(3, "Sandals", GarmentCategory.Sandals, 0xFF9A6B43, 2, 103),
            item(4, "Olive overshirt", GarmentCategory.Jacket, 0xFF6B6F45, 2, 104),
            item(5, "Black tee", GarmentCategory.TShirt, 0xFF1E1E1E, 4, 105),
            item(6, "White sneakers", GarmentCategory.Sneakers, 0xFFF2F2F0, 6, 106),
            item(7, "Ivory kurta", GarmentCategory.Kurta, 0xFFEDE4D0, 2, 107),
            item(
                8,
                "Rust dupatta",
                GarmentCategory.Dupatta,
                0xFFB5523B,
                1,
                108,
                Ownership.Borrowed,
            ),
            item(9, "Grey blazer", GarmentCategory.Blazer, 0xFF8C8C88, 1, 109, Ownership.Retired),
        )

    /** Confirmed evidence for the sample items: item n was seen in `seenInPhotos` photos. */
    val observations: List<GarmentObservation> = buildList {
        var oid = 1000L
        for (w in items) {
            repeat(w.seenInPhotos) { n ->
                val media = w.cover!!.sourceMediaId.value * 10 + n
                add(
                    GarmentObservation(
                        ObservationId(oid++),
                        MediaId(media),
                        NormBox(0.25f, 0.2f, 0.75f, 0.85f),
                        w.category,
                        Asha,
                        ObservationStatus.Confirmed,
                        w.id,
                        null,
                        cutout("obs/$oid", media),
                    )
                )
            }
        }
    }

    private fun candidate(
        id: Long,
        media: Long,
        category: GarmentCategory?,
        suggested: Long? = null,
    ) =
        GarmentObservation(
            ObservationId(id),
            MediaId(media),
            NormBox(0.3f, 0.2f, 0.7f, 0.8f),
            category,
            Asha,
            ObservationStatus.Candidate,
            null,
            suggested?.let(::WardrobeItemId),
            cutout("cand/$id", media),
        )

    /** The candidate tray after scanning the Goa photos (mock 13: "Review items · 1 of 8"). */
    val candidates: List<GarmentObservation> =
        listOf(
            candidate(1, 201, GarmentCategory.Shirt, suggested = 1),
            candidate(2, 202, GarmentCategory.Hat),
            candidate(3, 203, GarmentCategory.Skirt),
            candidate(4, 204, GarmentCategory.Sneakers, suggested = 6),
            candidate(5, 205, GarmentCategory.Saree),
            candidate(6, 206, GarmentCategory.Bag),
            candidate(7, 207, GarmentCategory.Watch),
            candidate(8, 208, null),
        )

    val BeachEvening = OutfitId(1)

    val outfits: List<Outfit> =
        listOf(
            Outfit(
                BeachEvening,
                "Beach evening",
                listOf(
                    OutfitPiece(LinenShirt, NormRect(0.3f, 0.32f, 0.56f, 0.56f), 1, pinned = true),
                    OutfitPiece(BlueJeans, NormRect(0.7f, 0.45f, 0.5f, 0.85f), 0, pinned = false),
                    OutfitPiece(Sandals, NormRect(0.28f, 0.82f, 0.4f, 0.3f), 2, pinned = true),
                ),
                previews = emptyList(),
                createdAtMillis = GOA_DAY,
                updatedAtMillis = GOA_DAY,
            ),
            Outfit(
                OutfitId(2),
                "Wedding lunch",
                listOf(
                    OutfitPiece(WardrobeItemId(7), NormRect(0.4f, 0.45f, 0.6f, 0.85f), 0, false),
                    OutfitPiece(WardrobeItemId(8), NormRect(0.72f, 0.35f, 0.36f, 0.6f), 1, false),
                    OutfitPiece(Sandals, NormRect(0.3f, 0.86f, 0.36f, 0.24f), 2, false),
                ),
                emptyList(),
                GOA_DAY + DAY,
                GOA_DAY + DAY,
            ),
            Outfit(
                OutfitId(3),
                "Market morning",
                listOf(
                    OutfitPiece(WardrobeItemId(5), NormRect(0.32f, 0.3f, 0.52f, 0.5f), 1, false),
                    OutfitPiece(BlueJeans, NormRect(0.7f, 0.45f, 0.5f, 0.85f), 0, false),
                    OutfitPiece(WardrobeItemId(6), NormRect(0.28f, 0.82f, 0.4f, 0.28f), 2, false),
                ),
                emptyList(),
                GOA_DAY + 2 * DAY,
                GOA_DAY + 2 * DAY,
            ),
        )

    private val allPassed: List<ReferenceCheckResult> =
        ReferenceCheck.entries.map { ReferenceCheckResult(it, passed = true, fix = null) }

    val reference: ReferencePhoto =
        ReferencePhoto(
            ReferencePhotoId(1),
            ReferenceSlot.FullBody,
            revision = 1,
            widthPx = 1536,
            heightPx = 2048,
            checks = allPassed,
            blocked = false,
            stale = false,
            createdAtMillis = REFERENCE_DAY,
            updatedAtMillis = REFERENCE_DAY,
        )

    /**
     * Checks for an imported photo that is usable but dim ("Try a brighter photo", "Use anyway").
     */
    val dimChecks: List<ReferenceCheckResult> =
        ReferenceCheck.entries.map {
            if (it == ReferenceCheck.Lighting)
                ReferenceCheckResult(it, false, "Try a brighter photo")
            else ReferenceCheckResult(it, true, null)
        }

    fun suggestions(slot: ReferenceSlot): List<ReferenceSuggestion> =
        when (slot) {
            ReferenceSlot.FullBody ->
                listOf(
                    ReferenceSuggestion(
                        MediaId(301),
                        "content://sample/301",
                        1,
                        slot,
                        "Full body · facing camera · well lit · Aug 2026",
                    ),
                    ReferenceSuggestion(
                        MediaId(302),
                        "content://sample/302",
                        1,
                        slot,
                        "Full body · even light · Jul 2026",
                    ),
                    ReferenceSuggestion(
                        MediaId(303),
                        "content://sample/303",
                        1,
                        slot,
                        "Full body · one person · May 2026",
                    ),
                )
            ReferenceSlot.Face ->
                listOf(
                    ReferenceSuggestion(
                        MediaId(311),
                        "content://sample/311",
                        1,
                        slot,
                        "Face · sharp · facing camera · Aug 2026",
                    ),
                    ReferenceSuggestion(
                        MediaId(312),
                        "content://sample/312",
                        1,
                        slot,
                        "Face · window light · Jun 2026",
                    ),
                )
            ReferenceSlot.SecondAngle ->
                listOf(
                    ReferenceSuggestion(
                        MediaId(321),
                        "content://sample/321",
                        1,
                        slot,
                        "Side angle · head to feet · Aug 2026",
                    )
                )
        }

    /** Sample media for setup's "small truthful source examples". */
    val goaPhotos: List<MediaId> = (401L..486L).map(::MediaId)

    fun caption(id: MediaId): String = "24 Aug 2026 · Goa"
}
