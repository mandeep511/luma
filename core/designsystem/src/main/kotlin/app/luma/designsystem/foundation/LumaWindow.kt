package app.luma.designsystem.foundation

import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.luma.designsystem.component.LumaDockOrientation
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** Width size classes (adaptive-layouts.md 2). */
enum class LumaWidthClass {
    /** < 600dp: phone portrait. */
    Compact,
    /** 600 to 839dp: tablet portrait, small fold, split screen. */
    Medium,
    /** 840 to 1199dp: fold open, phone landscape. */
    Expanded,
    /** 1200 to 1599dp: tablet landscape. */
    Large,
    /** 1600dp and wider: desktop windowing, external display. */
    ExtraLarge;

    /** Expanded or wider. */
    val isExpandedOrWider: Boolean
        get() = this >= Expanded

    companion object {
        fun of(widthDp: Float): LumaWidthClass =
            when {
                widthDp < 600f -> Compact
                widthDp < 840f -> Medium
                widthDp < 1200f -> Expanded
                widthDp < 1600f -> Large
                else -> ExtraLarge
            }
    }
}

/** Height size classes (adaptive-layouts.md 2). */
enum class LumaHeightClass {
    /** < 480dp: phone landscape. Overrides width. */
    Compact,
    /** 480 to 899dp. */
    Medium,
    /** 900dp and taller. */
    Expanded;

    companion object {
        fun of(heightDp: Float): LumaHeightClass =
            when {
                heightDp < 480f -> Compact
                heightDp < 900f -> Medium
                else -> Expanded
            }
    }
}

/** Device posture (adaptive-layouts.md 7), from `WindowLayoutInfo` folding features. */
enum class LumaPosture {
    /** No folding feature, or a flat one. */
    Flat,
    /** Horizontal hinge, half opened: viewer and editor split at the hinge, rail below it. */
    Tabletop,
    /** Vertical hinge, half opened: list | detail on the two halves. */
    Book,
}

/** Root navigation placement (adaptive-layouts.md 3). */
enum class LumaNavPlacement {
    /** Bottom dock, centred, 12dp above the safe area. */
    BottomDock,
    /** Start-edge rail, vertically centred. */
    Rail,
    /** Start-edge rail on the lower half only, starting 16dp below the hinge (tabletop). */
    RailLowerHalf,
}

/**
 * Discrete window facts for adaptive layout (adaptive-layouts.md 10): size classes, posture, the
 * hinge (rounded to whole dp) and whether a pointer is present. Nothing continuous lives here: the
 * live width is never composition state. Provide one instance at the activity root with
 * [ProvideLumaWindowInfo]; it changes only when a class, the posture or the hinge changes, so a
 * desktop-windowing drag inside one class recomposes nothing.
 *
 * Hinge bounds are in dp in window coordinates, or all 0 when there is no separating hinge.
 */
@Immutable
data class LumaWindowInfo(
    val widthClass: LumaWidthClass = LumaWidthClass.Compact,
    val heightClass: LumaHeightClass = LumaHeightClass.Medium,
    val posture: LumaPosture = LumaPosture.Flat,
    val hasPointer: Boolean = false,
    val hingeLeftDp: Int = 0,
    val hingeTopDp: Int = 0,
    val hingeRightDp: Int = 0,
    val hingeBottomDp: Int = 0,
) {
    val hasHinge: Boolean
        get() = hingeRightDp > hingeLeftDp || hingeBottomDp > hingeTopDp

    /** Phone landscape: compact insets, rail navigation, no list-detail, whatever the width. */
    val isPhoneLandscape: Boolean
        get() = heightClass == LumaHeightClass.Compact

    /** Root navigation placement. Compact height overrides width; Medium keeps the bottom dock. */
    val navigation: LumaNavPlacement
        get() =
            when {
                posture == LumaPosture.Tabletop -> LumaNavPlacement.RailLowerHalf
                heightClass == LumaHeightClass.Compact -> LumaNavPlacement.Rail
                widthClass.isExpandedOrWider -> LumaNavPlacement.Rail
                else -> LumaNavPlacement.BottomDock
            }

    /** [LumaDockOrientation] for [navigation]. */
    val dockOrientation: LumaDockOrientation
        get() =
            if (navigation == LumaNavPlacement.BottomDock) LumaDockOrientation.Horizontal
            else LumaDockOrientation.Vertical

    /**
     * Folders and People become list-detail at Expanded width and wider (never phone landscape).
     */
    val listDetail: Boolean
        get() = widthClass.isExpandedOrWider && !isPhoneLandscape

    /** List pane width for list-detail: 320 at Expanded, 400 at Large and wider. */
    val listPaneWidth: Dp
        get() = if (widthClass >= LumaWidthClass.Large) 400.dp else 320.dp

    /** The photo grid's metrics for this window (adaptive-layouts.md 4.1). */
    val photoGrid: LumaAdaptiveGrid
        get() =
            when {
                isPhoneLandscape -> LumaAdaptiveGrid.PhoneLandscape
                widthClass == LumaWidthClass.Compact -> LumaAdaptiveGrid.Phone
                widthClass == LumaWidthClass.Medium -> LumaAdaptiveGrid.Medium
                else -> LumaAdaptiveGrid.Expanded
            }

    companion object {
        /** Classes from a window size in dp (posture, hinge and pointer passed by the caller). */
        fun from(
            widthDp: Float,
            heightDp: Float,
            posture: LumaPosture = LumaPosture.Flat,
            hasPointer: Boolean = false,
            hingeLeftDp: Int = 0,
            hingeTopDp: Int = 0,
            hingeRightDp: Int = 0,
            hingeBottomDp: Int = 0,
        ): LumaWindowInfo =
            LumaWindowInfo(
                LumaWidthClass.of(widthDp),
                LumaHeightClass.of(heightDp),
                posture,
                hasPointer,
                hingeLeftDp,
                hingeTopDp,
                hingeRightDp,
                hingeBottomDp,
            )
    }
}

/**
 * Photo grid metrics per class (adaptive-layouts.md 4.1). [targetTile] 0 means "user density"
 * (portrait phone: 2 / 3 / 4 / 6 columns chosen directly, default 3).
 */
@Immutable
enum class LumaAdaptiveGrid(
    val inset: Dp,
    val gutter: Dp,
    val targetTile: Dp,
    val minColumns: Int,
) {
    Phone(8.dp, 4.dp, 0.dp, 2),
    PhoneLandscape(8.dp, 4.dp, 128.dp, 3),
    Medium(16.dp, 4.dp, 140.dp, 3),
    Expanded(24.dp, 6.dp, 152.dp, 3);

    companion object {
        const val MAX_COLUMNS = 12
    }
}

/** Density multipliers above Compact (adaptive-layouts.md 4.1): bigger factor, bigger tiles. */
enum class LumaGridDensity(val factor: Float) {
    Comfortable(1.33f),
    Default(1f),
    Compact(0.75f),
    Dense(0.5f),
}

/** Pure column math (adaptive-layouts.md 4.1). Computed in measure, never in composition. */
object LumaAdaptiveColumns {
    /**
     * `clamp(floor((available + gutter) / (target × density + gutter)), min, 12)` with `available =
     * paneWidth - 2 × inset`. For [LumaAdaptiveGrid.Phone] (no target) returns [phoneColumns].
     */
    fun columns(
        paneWidthDp: Float,
        grid: LumaAdaptiveGrid,
        density: LumaGridDensity = LumaGridDensity.Default,
        phoneColumns: Int = 3,
    ): Int {
        if (grid.targetTile.value <= 0f)
            return phoneColumns.coerceIn(1, LumaAdaptiveGrid.MAX_COLUMNS)
        val available = paneWidthDp - 2f * grid.inset.value
        val g = grid.gutter.value
        val n = floor((available + g) / (grid.targetTile.value * density.factor + g)).toInt()
        return min(LumaAdaptiveGrid.MAX_COLUMNS, max(grid.minColumns, n))
    }

    /** Tile width (dp) for [columns] in [paneWidthDp]. */
    fun tileWidth(paneWidthDp: Float, grid: LumaAdaptiveGrid, columns: Int): Float {
        val c = max(1, columns)
        return (paneWidthDp - 2f * grid.inset.value - (c - 1) * grid.gutter.value) / c
    }
}

/**
 * `GridCells` that applies [LumaAdaptiveColumns] in measure: a resize re-measures, but nothing
 * recomposes unless the column count changes. Use with the grid's horizontal content padding equal
 * to [grid] inset and arrangement spacing equal to its gutter.
 */
@Immutable
class LumaPhotoGridCells(
    private val grid: LumaAdaptiveGrid,
    private val density: LumaGridDensity = LumaGridDensity.Default,
    private val phoneColumns: Int = 3,
) : GridCells {
    override fun Density.calculateCrossAxisCellSizes(availableSize: Int, spacing: Int): List<Int> {
        // availableSize excludes content padding; add the insets back to get the pane width.
        val paneDp = availableSize.toDp().value + 2f * grid.inset.value
        val count =
            LumaAdaptiveColumns.columns(paneDp, grid, this@LumaPhotoGridCells.density, phoneColumns)
        val gridSize = availableSize - spacing * (count - 1)
        val slot = gridSize / count
        val remaining = gridSize % count
        return List(count) { slot + if (it < remaining) 1 else 0 }
    }

    override fun equals(other: Any?): Boolean =
        other is LumaPhotoGridCells &&
            other.grid == grid &&
            other.density == density &&
            other.phoneColumns == phoneColumns

    override fun hashCode(): Int = (grid.hashCode() * 31 + density.hashCode()) * 31 + phoneColumns
}

/** The current window's discrete facts; the default is a portrait phone. */
val LocalLumaWindowInfo = staticCompositionLocalOf { LumaWindowInfo() }

/** Accessor: `LumaWindow.info.navigation`. */
object LumaWindow {
    val info: LumaWindowInfo
        @Composable @ReadOnlyComposable get() = LocalLumaWindowInfo.current
}

/**
 * Builds the window info from the current configuration (`screenWidthDp` / `screenHeightDp`) plus
 * posture, hinge and pointer facts from the caller (`WindowInfoTracker` lives in `:app`, so the
 * design system stays foundation-only). The same instance is returned until a class, the posture,
 * the hinge or the pointer changes, so providing it never invalidates the tree for a resize inside
 * one class.
 */
@Composable
fun rememberLumaWindowInfo(
    posture: LumaPosture = LumaPosture.Flat,
    hasPointer: Boolean = false,
    hingeLeftDp: Int = 0,
    hingeTopDp: Int = 0,
    hingeRightDp: Int = 0,
    hingeBottomDp: Int = 0,
): LumaWindowInfo {
    val config = LocalConfiguration.current
    val width = LumaWidthClass.of(config.screenWidthDp.toFloat())
    val height = LumaHeightClass.of(config.screenHeightDp.toFloat())
    return remember(
        width,
        height,
        posture,
        hasPointer,
        hingeLeftDp,
        hingeTopDp,
        hingeRightDp,
        hingeBottomDp,
    ) {
        LumaWindowInfo(
            width,
            height,
            posture,
            hasPointer,
            hingeLeftDp,
            hingeTopDp,
            hingeRightDp,
            hingeBottomDp,
        )
    }
}

/** Provides [info] to [content] (static local: changes only on class, posture or hinge change). */
@Composable
fun ProvideLumaWindowInfo(info: LumaWindowInfo, content: @Composable () -> Unit) {
    androidx.compose.runtime.CompositionLocalProvider(
        LocalLumaWindowInfo provides info,
        content = content,
    )
}
