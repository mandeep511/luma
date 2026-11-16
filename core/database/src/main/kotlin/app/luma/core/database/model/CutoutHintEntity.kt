package app.luma.core.database.model

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.Index

/**
 * One viewed photo's automatic-matte verdict — the hint's memory, not the mask. The alpha lives in
 * the disk cache (`cacheDir/cutout-masks`); this row answers three questions cheaply: has this photo
 * glowed before, is it permanently silent for this revision/model, and what did the gate see
 * (the calibration export reads [features]).
 *
 * Keyed by `(media_id, revision, model)` because a revised file or a new model is a different
 * promise. `glowed_at` is written **when the glow starts**, so a viewer closed mid-animation counts
 * as shown and can never glitch the same photo twice.
 *
 * **Space-independent by design.** This is a UI affordance, not a vector: there is no `space`
 * column, no store id and no producer marker. A semantic-space migration, a `SPACE_UNDO`, or a
 * rebuild must never touch, invalidate or re-key these rows. The only invalidators are the photo's
 * revision, the matte's producer version, and the user's opt-out.
 */
@Entity(
    tableName = "cutout_hint",
    primaryKeys = ["media_id", "revision", "model"],
    indices = [Index("created_at")],
)
data class CutoutHintEntity(
    @ColumnInfo(name = "media_id") val mediaId: Long,
    val revision: Long,
    /** Matte slot version, e.g. `ormbg@8dfdacc4-rgb-gpu`. */
    val model: String,
    /** `glow` or `silent:<SilentReason>`; the string the audit log also writes. */
    val verdict: String,
    /** The four statistics (+ bbox spans, aspect, components) as JSON. Never alpha. */
    val features: String,
    /** Epoch millis when the glow began, null when it was withheld or never reached. */
    @ColumnInfo(name = "glowed_at") val glowedAt: Long?,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)
