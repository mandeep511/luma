package app.luma.feature.settings.privacy

import androidx.compose.runtime.Immutable
import app.luma.feature.settings.SettingsCopy

/**
 * The Storage bar's arithmetic, separated from drawing so it can be asserted.
 *
 * One ratio drives both the headline and the bar: the measured bytes Gallery keeps (the sum of the
 * categories this build can measure) over the phone's measured internal capacity. When either side
 * is unknown the bar is null and must not be drawn — a bar without a denominator used to render at
 * 100 % while the text said 18.7 MB.
 */
@Immutable
internal data class StorageBar(
    val usedBytes: Long,
    val capacityBytes: Long,
    /** Each category's share of [capacityBytes], in [StorageCategory] order; sums to at most 1. */
    val segments: List<Float>,
)

/** Null while measuring, and whenever the capacity (the denominator) is unknown. */
internal fun storageBar(sizes: StorageSizes?, capacityBytes: Long?): StorageBar? {
    if (sizes == null) return null
    val capacity = capacityBytes?.takeIf { it > 0L } ?: return null
    val used = sizes.total
    if (used <= 0L) {
        return StorageBar(usedBytes = 0L, capacityBytes = capacity, segments = zeroSegments())
    }
    val fill = (used.toDouble() / capacity).coerceIn(0.0, 1.0)
    return StorageBar(
        usedBytes = used,
        capacityBytes = capacity,
        segments =
            StorageCategory.entries.map { category ->
                val bytes = if (category in sizes.unavailable) 0L else sizes[category]
                (bytes.toDouble() / used * fill).toFloat()
            },
    )
}

private fun zeroSegments(): List<Float> = StorageCategory.entries.map { 0f }

/**
 * The headline above the bar. "at least" appears only when a category could not be measured, so a
 * partial sum never poses as the total.
 */
internal fun storageUsage(sizes: StorageSizes): String =
    buildString {
        append("Gallery uses ")
        if (sizes.unavailable.isNotEmpty()) append("at least ")
        append(SettingsCopy.bytes(sizes.total))
    }

/**
 * The denominator line under the headline, and the same denominator the bar draws. Null when the
 * phone's capacity was not measured: then neither the line nor the bar appears, so no ratio is
 * implied.
 */
internal fun storageCapacity(capacityBytes: Long?): String? =
    capacityBytes?.takeIf { it > 0L }?.let { "of " + SettingsCopy.bytes(it) }

/**
 * Whether a size action can run, and the one-line reason when it cannot. A destructive action at
 * 0 B is disabled (nothing to remove) instead of opening a confirm dialog for nothing; the reason
 * is also the button's accessibility state description.
 *
 * A null reason means "no explanation needed": still measuring, already busy, or the row's trailing
 * slot already says "Not available yet".
 */
@Immutable
internal data class StorageActionState(val enabled: Boolean, val reason: String?)

internal fun storageActionState(
    sizeBytes: Long?,
    unavailable: Boolean,
    busy: Boolean,
    zeroReason: String,
): StorageActionState =
    when {
        busy -> StorageActionState(enabled = false, reason = null)
        unavailable || sizeBytes == null -> StorageActionState(enabled = false, reason = null)
        sizeBytes <= 0L -> StorageActionState(enabled = false, reason = zeroReason)
        else -> StorageActionState(enabled = true, reason = null)
    }
