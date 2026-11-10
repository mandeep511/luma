package app.luma.feature.wardrobe

import app.luma.core.model.GarmentSlot
import app.luma.core.model.GenFeature
import app.luma.core.model.GenInput
import app.luma.core.model.NormRect
import app.luma.core.model.OutfitPiece
import app.luma.core.model.ReferencePhotoId
import app.luma.core.model.ReferenceSlot
import app.luma.core.model.WardrobeItemId
import app.luma.designsystem.component.LumaReferenceStatus
import app.luma.feature.wardrobe.capsule.Capsule
import app.luma.feature.wardrobe.data.fake.WardrobeSamples
import app.luma.feature.wardrobe.generation.GenSubject
import app.luma.feature.wardrobe.generation.GenerationRequests
import app.luma.feature.wardrobe.outfit.CollageLayout
import app.luma.feature.wardrobe.outfit.OutfitEdits
import app.luma.feature.wardrobe.reference.referenceUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CollageLayoutTest {
    @Test
    fun everyPlacementStaysOnCanvas() {
        val slots = GarmentSlot.entries + GarmentSlot.entries + GarmentSlot.Top
        for (r in CollageLayout.arrange(slots)) {
            assertTrue(r.cx - r.w / 2 >= -1e-4f && r.cx + r.w / 2 <= 1f + 1e-4f)
            assertTrue(r.cy - r.h / 2 >= -1e-4f && r.cy + r.h / 2 <= 1f + 1e-4f)
        }
    }

    @Test
    fun repeatedSlotStepsSoNothingHidesCompletely() {
        val (a, b) = CollageLayout.arrange(listOf(GarmentSlot.Top, GarmentSlot.Top))
        assertTrue(a != b)
    }

    @Test
    fun deterministic() {
        val s = listOf(GarmentSlot.Top, GarmentSlot.Bottom, GarmentSlot.Footwear)
        assertEquals(CollageLayout.arrange(s), CollageLayout.arrange(s))
    }
}

class OutfitEditsTest {
    private val slots =
        mapOf(
            1L to GarmentSlot.Top,
            2L to GarmentSlot.Bottom,
            3L to GarmentSlot.Footwear,
            10L to GarmentSlot.OnePiece,
            11L to GarmentSlot.Top,
        )
    private val slotOf: (WardrobeItemId) -> GarmentSlot? = { slots[it.value] }

    private fun outfit(vararg pinned: Pair<Long, Boolean>) = pinned.map { (id, p) ->
        OutfitPiece(WardrobeItemId(id), NormRect.Full, 0, p)
    }

    @Test
    fun addDedupes() {
        val p =
            OutfitEdits.addAll(
                emptyList(),
                listOf(WardrobeItemId(1), WardrobeItemId(1), WardrobeItemId(2)),
                slotOf,
            )
        assertEquals(listOf(1L, 2L), p.map { it.itemId.value })
    }

    @Test
    fun pinRestPinsAllButSelected() {
        val p =
            OutfitEdits.pinRest(outfit(1L to false, 2L to false, 3L to false), WardrobeItemId(2))
        assertEquals(listOf(true, false, true), p.map { it.pinned })
    }

    @Test
    fun swapToOnePieceReplacesUnpinnedTopAndBottomButKeepsPinned() {
        val p =
            OutfitEdits.swap(
                outfit(1L to false, 2L to false, 3L to true),
                WardrobeItemId(2),
                WardrobeItemId(10),
                slotOf,
            )
        assertEquals(setOf(10L, 3L), p.map { it.itemId.value }.toSet())
    }

    @Test
    fun swapSameSlotKeepsOthers() {
        val p =
            OutfitEdits.swap(
                outfit(1L to false, 2L to true),
                WardrobeItemId(1),
                WardrobeItemId(11),
                slotOf,
            )
        assertEquals(listOf(11L, 2L), p.map { it.itemId.value })
        assertTrue(p[1].pinned)
    }

    @Test
    fun oneHasOnePieceAlternatives() {
        assertTrue(GarmentSlot.OnePiece in OutfitEdits.swapSlots(GarmentSlot.Top))
        assertEquals(setOf(GarmentSlot.Footwear), OutfitEdits.swapSlots(GarmentSlot.Footwear))
    }
}

class ReferenceStateTest {
    private val now = WardrobeSamples.GOA_DAY
    private val ref = WardrobeSamples.reference

    @Test
    fun noneWithoutFullBody() {
        assertEquals(LumaReferenceStatus.None, referenceUi(emptyList(), now, 12).status)
        assertEquals(
            LumaReferenceStatus.None,
            referenceUi(listOf(ref.copy(slot = ReferenceSlot.Face)), now, 12).status,
        )
    }

    @Test
    fun readyWhenRecentAndPassing() {
        val ui = referenceUi(listOf(ref), now, 12)
        assertEquals(LumaReferenceStatus.Ready, ui.status)
        assertTrue(ui.usable)
        assertNull(ui.reason)
    }

    @Test
    fun staleAfterInterval_neverWhenZero() {
        val old = ref.copy(updatedAtMillis = now - 400L * 86_400_000L)
        assertEquals(LumaReferenceStatus.NeedsUpdate, referenceUi(listOf(old), now, 12).status)
        assertEquals(LumaReferenceStatus.Ready, referenceUi(listOf(old), now, 0).status)
    }

    @Test
    fun failedCheckIsStillUsable() {
        val dim = ref.copy(checks = WardrobeSamples.dimChecks)
        val ui = referenceUi(listOf(dim), now, 12)
        assertEquals(LumaReferenceStatus.NeedsUpdate, ui.status)
        assertTrue(ui.usable)
        assertEquals("Try a brighter photo", ui.reason)
    }

    @Test
    fun blockedIsUnavailable_sendingAndUnsupportedWin() {
        assertEquals(
            LumaReferenceStatus.Unavailable,
            referenceUi(listOf(ref.copy(blocked = true)), now, 12).status,
        )
        assertEquals(
            LumaReferenceStatus.Sending,
            referenceUi(listOf(ref), now, 12, sending = true).status,
        )
        assertEquals(
            LumaReferenceStatus.Unsupported,
            referenceUi(listOf(ref), now, 12, unsupported = true).status,
        )
    }
}

class GenerationRequestsTest {
    private val items = WardrobeSamples.items.take(3)
    private val outfit = GenSubject.Outfit(WardrobeSamples.BeachEvening, "Beach evening", items)
    private val refs =
        listOf(
            WardrobeSamples.reference,
            WardrobeSamples.reference.copy(
                id = ReferencePhotoId(2),
                slot = ReferenceSlot.Face,
                revision = 7,
            ),
        )

    @Test
    fun referencePresentIffIncluded() {
        val on = GenerationRequests.build(outfit, refs, includeReference = true)
        val off = GenerationRequests.build(outfit, refs, includeReference = false)
        assertTrue(on.includesReference)
        assertFalse(off.includesReference)
        assertTrue(off.inputs.none { it is GenInput.Reference })
    }

    @Test
    fun personFirstThenFaceThenCutoutsInOrder() {
        val r = GenerationRequests.build(outfit, refs, true)
        assertEquals(ReferencePhotoId(1), (r.inputs[0] as GenInput.Reference).reference)
        assertEquals(7L, (r.inputs[1] as GenInput.Reference).revision)
        assertEquals(
            items.map { it.id },
            r.inputs.drop(2).map { (it as GenInput.GarmentCutout).item },
        )
    }

    @Test
    fun featureFollowsChoice() {
        assertEquals(GenFeature.OutfitOnYou, GenerationRequests.build(outfit, refs, true).feature)
        assertEquals(GenFeature.FlatLay, GenerationRequests.build(outfit, refs, false).feature)
        assertEquals(
            GenFeature.GhostMannequin,
            GenerationRequests.build(GenSubject.Item(items[0]), refs, false).feature,
        )
        assertEquals(
            WardrobeSamples.BeachEvening,
            GenerationRequests.build(outfit, refs, false).outfitId,
        )
    }

    @Test
    fun blockedReferenceIsNeverSent() {
        val r =
            GenerationRequests.build(
                outfit,
                listOf(WardrobeSamples.reference.copy(blocked = true)),
                true,
            )
        assertFalse(r.includesReference)
        assertEquals(GenFeature.FlatLay, r.feature)
    }

    @Test
    fun promptHasNoPersonOrPlace() {
        val p = GenerationRequests.build(outfit, refs, true).prompt
        assertFalse(p.contains("Asha"))
        assertFalse(p.contains("Goa"))
        assertTrue(p.contains("Linen shirt"))
    }

    @Test
    fun uploadSummaryCopy() {
        assertEquals(
            "These 3 item cutouts and your reference photo will be uploaded to OpenRouter. The rest of your library stays on your phone.",
            GenerationRequests.uploadSummary(3, true, "OpenRouter", local = false),
        )
        assertEquals(
            "Only these 3 item cutouts will be uploaded. Your photo library stays on your phone.",
            GenerationRequests.uploadSummary(3, false, "OpenRouter", local = false),
        )
        assertEquals(
            "Sending 3 cutouts and your reference to OpenRouter",
            GenerationRequests.indicator(3, true, "OpenRouter"),
        )
    }
}

class CapsuleTest {
    @Test
    fun deduplicatesAndRanksByReuse() {
        val groups =
            Capsule.pack(WardrobeSamples.outfits, WardrobeSamples.items.associateBy { it.id })
        val lines = groups.flatMap { it.lines }
        assertEquals(lines.size, lines.map { it.item.id }.toSet().size)
        val jeans = lines.first { it.item.id == WardrobeSamples.BlueJeans }
        assertEquals(2, jeans.outfits.size)
        val sandals = lines.first { it.item.id == WardrobeSamples.Sandals }
        assertEquals(2, sandals.outfits.size)
        assertEquals(groups.map { it.slot }, groups.map { it.slot }.sortedBy { it.ordinal })
    }
}

class FormatTest {
    @Test
    fun money() {
        assertEquals("$0.04", WardrobeFormat.money(app.luma.core.model.Money(40_000)))
        assertEquals("$0.25", WardrobeFormat.money(app.luma.core.model.Money(250_000)))
        assertEquals(
            "about $0.04",
            WardrobeFormat.estimate(app.luma.core.model.Money(40_000), null),
        )
    }

    @Test
    fun categories() {
        assertEquals("T-shirt", WardrobeFormat.category(app.luma.core.model.GarmentCategory.TShirt))
        assertEquals(
            "Nehru jacket",
            WardrobeFormat.category(app.luma.core.model.GarmentCategory.NehruJacket),
        )
        assertEquals("Kurta", WardrobeFormat.category(app.luma.core.model.GarmentCategory.Kurta))
    }
}
