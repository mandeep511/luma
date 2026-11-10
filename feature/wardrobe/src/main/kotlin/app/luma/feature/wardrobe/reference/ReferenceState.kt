package app.luma.feature.wardrobe.reference

import androidx.compose.runtime.Immutable
import app.luma.core.model.ReferencePhoto
import app.luma.core.model.ReferenceSlot
import app.luma.designsystem.component.LumaReferenceStatus
import app.luma.feature.wardrobe.WardrobeFormat

/** What the reference chip and sheet need for one request (spec "Reference chip" table). */
@Immutable
data class ReferenceUi(
    val status: LumaReferenceStatus,
    /** The full-body photo the chip shows; null for None/Unavailable. */
    val photo: ReferencePhoto?,
    /** "Full body · 12 Mar 2026". */
    val detail: String?,
    /** NeedsUpdate reason and fix ("Over 12 months old. Retake or change it."). */
    val reason: String?,
    /** Room for another slot (max three). */
    val canAddAnother: Boolean,
) {
    /**
     * A stored, unblocked full-body photo exists (Ready, NeedsUpdate, or Sending/Unsupported for
     * this request). Independent of the request state on purpose: an unsupported model must not
     * make the reference look absent, or the app would drop it silently.
     */
    val usable: Boolean
        get() = photo != null

    companion object {
        val None = ReferenceUi(LumaReferenceStatus.None, null, null, null, canAddAnother = true)
    }
}

private const val MONTH_MILLIS = 30L * 86_400_000L

/**
 * Maps stored references to the chip state. Pure, so the table in the spec is unit-tested.
 *
 * - No full-body photo: None (the face close-up alone can't make an "on you" preview).
 * - A blocked full-body photo (no person, unusably small): Unavailable, "Add it again".
 * - Stale (store flag, or older than [updateAfterMonths]; 0 = never) or a failed check:
 *   NeedsUpdate.
 * - [sending] while the request uploads it; [unsupported] when the chosen model can't take it.
 */
fun referenceUi(
    photos: List<ReferencePhoto>,
    nowMillis: Long,
    updateAfterMonths: Int,
    sending: Boolean = false,
    unsupported: Boolean = false,
): ReferenceUi {
    val full = photos.firstOrNull { it.slot == ReferenceSlot.FullBody }
    val canAdd = photos.size < 3
    if (full == null) return ReferenceUi.None.copy(canAddAnother = canAdd)
    if (full.blocked) {
        return ReferenceUi(LumaReferenceStatus.Unavailable, null, null, null, canAdd)
    }
    val tooOld =
        updateAfterMonths > 0 && nowMillis - full.updatedAtMillis > updateAfterMonths * MONTH_MILLIS
    val failed = full.checks.firstOrNull { !it.passed }
    val reason =
        when {
            tooOld || full.stale ->
                "Over ${if (updateAfterMonths > 0) updateAfterMonths else 12} months old. Retake or change it."
            failed != null -> failed.fix ?: "This photo may not work well. Retake or change it."
            else -> null
        }
    val status =
        when {
            sending -> LumaReferenceStatus.Sending
            unsupported -> LumaReferenceStatus.Unsupported
            reason != null -> LumaReferenceStatus.NeedsUpdate
            else -> LumaReferenceStatus.Ready
        }
    return ReferenceUi(
        status = status,
        photo = full,
        detail = "Full body · ${WardrobeFormat.date(full.updatedAtMillis)}",
        reason = reason,
        canAddAnother = canAdd,
    )
}

/** Slot names as the picker and settings show them. */
fun slotLabel(slot: ReferenceSlot): String =
    when (slot) {
        ReferenceSlot.FullBody -> "Full body"
        ReferenceSlot.Face -> "Face close-up"
        ReferenceSlot.SecondAngle -> "Second angle"
    }
