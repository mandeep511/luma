package app.luma.designsystem.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** SPEC rhythm: 4dp base; 4, 8, 12, 16, 24, 32. [hairline] is for optical nudges only. */
@Immutable
class LumaSpacing(
    val hairline: Dp = 2.dp,
    val xs: Dp = 4.dp,
    val s: Dp = 8.dp,
    val m: Dp = 12.dp,
    val l: Dp = 16.dp,
    val xl: Dp = 24.dp,
    val xxl: Dp = 32.dp,
    /** Horizontal margin for non-grid content (titles, rows, cards). */
    val screenMargin: Dp = 16.dp,
)

/** Equal-column grid geometry. Cells are square unless a screen opts into fit/full-aspect. */
@Immutable
class LumaGridSpec(
    val columns: Int,
    val gutter: Dp,
    val outerInset: Dp,
)

/** Root dock geometry (SPEC + BOARD 03). Grows with font scale; never forced undersized. */
@Immutable
class LumaDockSpec(
    val height: Dp = 56.dp,
    /** Width at 360dp viewport and font scale 1.0. A minimum, not a cap. */
    val width: Dp = 204.dp,
    val searchSize: Dp = 56.dp,
    val gap: Dp = 8.dp,
    /** Distance above the system gesture/safe area (BOARD 03). */
    val bottomOffset: Dp = 12.dp,
    /** Active-item sand pill height inside the dock. */
    val activePillHeight: Dp = 44.dp,
    val innerPadding: Dp = 6.dp,
    /** Every dock target is at least this big even when the visual is smaller. */
    val minTarget: Dp = 56.dp,
    /** Navigation rail (adaptive-layouts.md 3): the same pill turned vertical. */
    val railWidth: Dp = 64.dp,
    /** Rail item: icon 20 plus label 11/14, 52 x 52. */
    val railItem: Dp = 52.dp,
    /** Rail distance from the start edge, after the display cutout inset. */
    val railStartOffset: Dp = 12.dp,
    /** Gap between the rail pill and the AI Search circle below it. */
    val railSearchGap: Dp = 12.dp,
    /** Tabletop posture: the rail starts this far below the hinge. */
    val railBelowHinge: Dp = 16.dp,
) {
    /** Start padding for root content beside the rail: 12 + 64 + 12 = 88dp. */
    val railContentStart: Dp
        get() = railStartOffset + railWidth + railStartOffset

    /** Bottom content padding on root screens, plus the system navigation inset. */
    val contentClearance: Dp
        get() = height + bottomOffset + 8.dp
}

@Immutable
class LumaLayout(
    /**
     * SPEC: 3 equal square columns, 4dp gutters, 8dp outer inset (All, scrub, selection, search).
     */
    val photoGrid: LumaGridSpec = LumaGridSpec(columns = 3, gutter = 4.dp, outerInset = 8.dp),
    /** Pinch densities. 3 is the default; the gutter and inset stay stable across densities. */
    val photoGridDensities: List<Int> = listOf(3, 4, 5, 7),
    /** SPEC: 2 equal square columns, 12dp gutters, 16dp outer inset. */
    val wardrobeGrid: LumaGridSpec = LumaGridSpec(columns = 2, gutter = 12.dp, outerInset = 16.dp),
    /** Folders and People: same rhythm as wardrobe (no spec value; matches mocks 04/07). */
    val coverGrid: LumaGridSpec = LumaGridSpec(columns = 2, gutter = 12.dp, outerInset = 16.dp),
    /** Evidence strips (source items, seen-in photos): 3 columns. */
    val evidenceStrip: LumaGridSpec = LumaGridSpec(columns = 3, gutter = 6.dp, outerInset = 16.dp),
    val dock: LumaDockSpec = LumaDockSpec(),
    val minTouchTarget: Dp = 48.dp,
    val listRowHeight: Dp = 72.dp,
    val compactRowHeight: Dp = 56.dp,
    /** Root header: display title block height, without status bar. */
    val rootHeaderHeight: Dp = 96.dp,
    val childAppBarHeight: Dp = 64.dp,
    val iconSize: Dp = 24.dp,
    val iconSizeSmall: Dp = 20.dp,
    val iconButtonVisual: Dp = 40.dp,
    val buttonHeight: Dp = 52.dp,
    val buttonHeightCompact: Dp = 40.dp,
    val chipHeight: Dp = 44.dp,
    val segmentedHeight: Dp = 48.dp,
    val fieldHeight: Dp = 56.dp,
    val selectionBadge: Dp = 24.dp,
    /** Gap between photo and selection outline when a tile is selected (mock 03). */
    val selectionInset: Dp = 4.dp,
    val selectionStrokeWidth: Dp = 2.dp,
    val focusRingWidth: Dp = 2.dp,
    val hairline: Dp = 1.dp,
    /** Readable line length for body copy and empty states. */
    val maxTextWidth: Dp = 560.dp,
)
