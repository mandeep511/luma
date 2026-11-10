package app.luma.feature.wardrobe.outfit

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import app.luma.core.model.GarmentSlot
import app.luma.core.model.NormRect
import app.luma.core.model.OutfitPiece
import app.luma.core.model.WardrobeItem
import app.luma.core.model.WardrobeItemId
import app.luma.designsystem.component.LumaImage
import app.luma.designsystem.foundation.lumaClickable
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.wardrobe.ui.LocalWardrobeImages
import kotlin.math.roundToInt

/** Canvas aspect (width / height) for every collage: builder, saved outfit, cards, previews. */
const val COLLAGE_ASPECT = 0.8f

/**
 * Automatic, deterministic placement of exact cutouts on the outfit canvas by garment slot: tops
 * and layers upper left, bottoms right, footwear lower left, drapes and bags on the right edge. A
 * second piece in the same slot steps down and inward so nothing hides completely. Pure;
 * unit-tested.
 */
object CollageLayout {
    private fun base(slot: GarmentSlot): NormRect =
        when (slot) {
            GarmentSlot.Top -> NormRect(0.31f, 0.30f, 0.54f, 0.48f)
            GarmentSlot.Outerwear -> NormRect(0.29f, 0.32f, 0.56f, 0.52f)
            GarmentSlot.Bottom -> NormRect(0.70f, 0.47f, 0.46f, 0.84f)
            GarmentSlot.OnePiece -> NormRect(0.42f, 0.45f, 0.62f, 0.86f)
            GarmentSlot.Footwear -> NormRect(0.27f, 0.84f, 0.40f, 0.26f)
            GarmentSlot.Drape -> NormRect(0.80f, 0.30f, 0.32f, 0.52f)
            GarmentSlot.Bag -> NormRect(0.82f, 0.80f, 0.30f, 0.30f)
            GarmentSlot.Headwear -> NormRect(0.18f, 0.09f, 0.26f, 0.16f)
            GarmentSlot.Jewellery -> NormRect(0.86f, 0.10f, 0.20f, 0.16f)
            GarmentSlot.Accessory -> NormRect(0.86f, 0.62f, 0.20f, 0.18f)
        }

    /** Paint order: lower garments first, small accessories last. */
    fun zOf(slot: GarmentSlot): Int =
        when (slot) {
            GarmentSlot.Bottom,
            GarmentSlot.OnePiece -> 0
            GarmentSlot.Top -> 1
            GarmentSlot.Outerwear -> 2
            GarmentSlot.Drape -> 3
            GarmentSlot.Footwear -> 4
            GarmentSlot.Bag -> 5
            else -> 6
        }

    /** Placements for [slots] in order; the n-th repeat of a slot steps by 6% down and inward. */
    fun arrange(slots: List<GarmentSlot>): List<NormRect> {
        val seen = IntArray(GarmentSlot.entries.size)
        val hasTop = GarmentSlot.Top in slots
        return slots.map { slot ->
            val n = seen[slot.ordinal]++
            var r = base(slot)
            // A layer over a top sits behind and to the left, so both stay legible.
            if (slot == GarmentSlot.Outerwear && hasTop) r = NormRect(0.24f, 0.33f, 0.46f, 0.50f)
            if (slot == GarmentSlot.Top && GarmentSlot.Outerwear in slots)
                r = NormRect(0.40f, 0.28f, 0.44f, 0.40f)
            val step = 0.06f * n
            val inward = if (r.cx < 0.5f) step else -step
            NormRect(
                (r.cx + inward).coerceIn(r.w / 2, 1f - r.w / 2),
                (r.cy + step).coerceIn(r.h / 2, 1f - r.h / 2),
                r.w,
                r.h,
            )
        }
    }

    /** Re-places every piece (keeps pins), z from the slot. */
    fun relayout(
        pieces: List<OutfitPiece>,
        slotOf: (WardrobeItemId) -> GarmentSlot?,
    ): List<OutfitPiece> {
        val slots = pieces.map { slotOf(it.itemId) ?: GarmentSlot.Accessory }
        val rects = arrange(slots)
        return pieces.mapIndexed { i, p -> p.copy(placement = rects[i], z = zOf(slots[i])) }
    }
}

/** One cutout on the canvas. */
@Immutable
data class CollagePiece(
    val item: WardrobeItem,
    val placement: NormRect,
    val z: Int,
    val pinned: Boolean,
)

/**
 * The exact-cutout collage: faithful pixels of real items, placed in layout (never in composition),
 * so a placement change re-lays out without recomposing the cutouts. Tapping a piece selects it
 * when [onPieceClick] is set (builder); otherwise the canvas is a picture.
 */
@Composable
fun OutfitCollage(
    pieces: List<CollagePiece>,
    modifier: Modifier = Modifier,
    selected: WardrobeItemId? = null,
    onPieceClick: ((WardrobeItemId) -> Unit)? = null,
) {
    val images = LocalWardrobeImages.current
    val shape = LumaTheme.shapes.image
    val stroke = LumaTheme.colors.selectionStroke
    val ordered = remember(pieces) { pieces.sortedBy { it.z } }
    Layout(
        modifier = modifier.fillMaxWidth().aspectRatio(COLLAGE_ASPECT),
        content = {
            for (p in ordered) key(p.item.id.value) {
                val isSelected = p.item.id == selected
                Box(
                    Modifier.layoutId(p.placement)
                        .then(if (isSelected) Modifier.border(2.dp, stroke, shape) else Modifier)
                        .clip(shape)
                        .then(
                            if (onPieceClick != null)
                                Modifier.lumaClickable(
                                    shape = shape,
                                    onClick = { onPieceClick(p.item.id) },
                                )
                            else Modifier
                        )
                        .semantics {
                            contentDescription = p.item.name + if (p.pinned) ", pinned" else ""
                            if (onPieceClick != null) {
                                role = Role.Button
                                this.selected = isSelected
                            }
                        }
                ) {
                    LumaImage(
                        images.cutout(p.item.cover, p.item.colorArgb),
                        Modifier.matchParentSize(),
                        contentScale = ContentScale.Fit,
                        placeholder = androidx.compose.ui.graphics.Color.Transparent,
                    )
                }
            }
        },
    ) { measurables, constraints ->
        val w = constraints.maxWidth
        val h =
            if (constraints.hasBoundedHeight) constraints.maxHeight
            else (w / COLLAGE_ASPECT).roundToInt()
        val placeables = measurables.map { m ->
            val r = m.layoutId as NormRect
            val pw = (r.w * w).roundToInt().coerceAtLeast(1)
            val ph = (r.h * h).roundToInt().coerceAtLeast(1)
            m.measure(Constraints.fixed(pw, ph)) to r
        }
        layout(w, h) {
            for ((p, r) in placeables) {
                p.place(((r.cx - r.w / 2) * w).roundToInt(), ((r.cy - r.h / 2) * h).roundToInt())
            }
        }
    }
}

/**
 * Builds canvas pieces from an outfit and an item lookup; pieces whose item is gone are skipped.
 */
fun collagePieces(
    pieces: List<OutfitPiece>,
    items: Map<WardrobeItemId, WardrobeItem>,
): List<CollagePiece> = pieces.mapNotNull { p ->
    items[p.itemId]?.let { CollagePiece(it, p.placement, p.z, p.pinned) }
}
