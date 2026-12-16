package app.luma.core.model

/**
 * Crop rectangle in normalized *base* coordinates. Base space is the oriented source after quarter
 * turns and the flip, so it is resolution independent: the same recipe drives the screen preview
 * and the full-resolution export. [cx]/[w] are fractions of the base width, [cy]/[h] of the base
 * height; the rectangle is rotated by the straighten angle about its centre. Mirrors
 * `app.luma.feature.editor.recipe.NormRect` field for field.
 */
public data class NormRect(val cx: Float, val cy: Float, val w: Float, val h: Float) {
    public companion object {
        public val Full: NormRect = NormRect(0.5f, 0.5f, 1f, 1f)
    }
}

/** Adjust parameters. Names match the editor's `AdjustParam` exactly (the codec maps by name). */
public enum class AdjustParam {
    Exposure,
    Contrast,
    Highlights,
    Shadows,
    Whites,
    Blacks,
    Warmth,
    Tint,
    Saturation,
    Vibrance,
    Sharpness,
    Vignette,
    CurveLow,
    CurveMid,
    CurveHigh,
    RedHue,
    RedSaturation,
    RedLightness,
    YellowHue,
    YellowSaturation,
    YellowLightness,
    GreenHue,
    GreenSaturation,
    GreenLightness,
    CyanHue,
    CyanSaturation,
    CyanLightness,
    BlueHue,
    BlueSaturation,
    BlueLightness,
    MagentaHue,
    MagentaSaturation,
    MagentaLightness,
}

/**
 * One node of the persisted, original-preserving edit graph. Canonical order: orient (EXIF, by the
 * decoder) -> [Rotate] -> [Flip] -> [Straighten] about the crop centre -> [Crop] -> [Adjust]s.
 * Neutral nodes are omitted. Serialized as JSON with discriminator `op` and these names: `rotate`,
 * `flip`, `straighten`, `crop`, `adjust` (the codec lives with the implementation in `:core:data`;
 * this module has no serialization plugin). Unknown node types decode to [Unsupported], and a
 * recipe containing one is never applied partially.
 */
public sealed interface EditNode {
    /** Clockwise quarter turns, 0..3. */
    public data class Rotate(val quarterTurns: Int) : EditNode

    public data class Flip(val horizontal: Boolean = true) : EditNode

    /** Degrees, positive turns the photo clockwise under the frame; editor clamps the range. */
    public data class Straighten(val degrees: Float) : EditNode

    public data class Crop(val rect: NormRect) : EditNode

    /** [value] is -1..1, 0 neutral (UI shows -100..100). */
    public data class Adjust(val param: AdjustParam, val value: Float) : EditNode

    /** A node written by a newer build. Its presence makes the recipe read-only here. */
    public data class Unsupported(val op: String) : EditNode
}

/**
 * The persisted recipe document. Never holds pixels. [sourceFingerprint] is the source identity the
 * geometry was authored against (revision, size, modified time); a mismatch pauses edits ("The file
 * changed outside Gallery").
 */
public data class EditRecipe(
    val schema: Int = SCHEMA,
    val sourceFingerprint: String,
    val nodes: List<EditNode>,
) {
    public val isIdentity: Boolean
        get() = nodes.isEmpty()

    public val hasUnsupported: Boolean
        get() = nodes.any { it is EditNode.Unsupported }

    public companion object {
        public const val SCHEMA: Int = 1
    }
}

public enum class RecipeStatus {
    /** Never edited in Gallery. */
    None,
    /** An active recipe is applied in Gallery. */
    Active,
    /** Reverted: showing the original, recipe kept in history ("Edits kept"). */
    Reverted,
    /** The source changed outside Gallery; edits are paused until reviewed. */
    SourceChanged,
}

/** Compact edit state for grids and Details. */
public data class RecipeState(
    val status: RecipeStatus,
    /** Number of non-neutral nodes in the active (or last) recipe. */
    val stepCount: Int,
    val editedAtMillis: Long?,
) {
    public companion object {
        public val None: RecipeState = RecipeState(RecipeStatus.None, 0, null)
    }
}

@JvmInline public value class RecipeVersionId(public val value: Long)

/** One saved version in an item's edit history (Details > Edits). */
public data class RecipeVersion(
    val id: RecipeVersionId,
    val mediaId: MediaId,
    val recipe: EditRecipe,
    val savedAtMillis: Long,
    /** True for the version currently applied. */
    val active: Boolean,
)

public enum class ExportFormat {
    /** Keep the source format when it is writable, else JPEG. */
    Original,
    Jpeg,
    Heif,
    Png,
}

/** Metadata policy for exported copies. Location default comes from Settings > Sharing. */
public data class ExportOptions(
    val format: ExportFormat = ExportFormat.Original,
    /** 1..100, used by lossy formats. */
    val quality: Int = 95,
    /** Long-edge cap in px; null keeps full resolution. */
    val maxLongEdgePx: Int? = null,
    val keepExif: Boolean = true,
    val removeLocation: Boolean = false,
    /** Keep the Ultra HDR gain map when the source has one and the format supports it. */
    val keepHdr: Boolean = true,
    /** Destination relative path; null puts the copy beside the original (or Pictures/Gallery). */
    val relativePath: String? = null,
)

/** A finished export: a new MediaStore item; the original is never touched. */
public data class ExportedCopy(
    val sourceMediaId: MediaId,
    val uri: String,
    val displayName: String,
    val widthPx: Int,
    val heightPx: Int,
    val sizeBytes: Long,
)
