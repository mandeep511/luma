package app.luma.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import app.luma.designsystem.foundation.stationaryPageHeader
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.luma.core.common.automation.AutomationTag
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.foundation.lumaNode
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme

/**
 * Optional static header light (spec: "faint diagonal light motif confined to the header"). Three
 * soft diagonal bands drawn once per size from cached brushes. No animation, no blur, never behind
 * media. Nearly invisible in dark mode by design.
 */
fun Modifier.lumaHeaderLight(color: Color, strength: Float = 1f): Modifier =
    this then HeaderLightElement(color, strength)

/** Equal by value, so recomposing a caller reuses the node and its cached brushes. */
private data class HeaderLightElement(val color: Color, val strength: Float) :
    ModifierNodeElement<HeaderLightNode>() {
    override fun create() = HeaderLightNode(color, strength)

    override fun update(node: HeaderLightNode) {
        node.update(color, strength)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "lumaHeaderLight"
    }
}

private class HeaderLightNode(private var color: Color, private var strength: Float) :
    Modifier.Node(), DrawModifierNode {
    private var cachedFor = Size.Unspecified
    private var bands: Array<Brush>? = null

    fun update(color: Color, strength: Float) {
        if (color == this.color && strength == this.strength) return
        this.color = color
        this.strength = strength
        bands = null
        invalidateDraw()
    }

    private fun bandsFor(size: Size): Array<Brush> {
        val cached = bands
        if (cached != null && cachedFor == size) return cached
        cachedFor = size
        val band = size.width * 0.18f
        val spec = floatArrayOf(0.52f, 0.55f, 0.70f, 0.35f, 0.86f, 0.45f)
        return Array(3) { i ->
                val x = size.width * spec[i * 2]
                Brush.linearGradient(
                    0f to Color.Transparent,
                    0.5f to color.copy(alpha = color.alpha * spec[i * 2 + 1] * strength),
                    1f to Color.Transparent,
                    start = Offset(x - band / 2f, 0f),
                    end = Offset(x + band / 2f, 0f),
                )
            }
            .also { bands = it }
    }

    override fun ContentDrawScope.draw() {
        val brushes = bandsFor(size)
        rotate(degrees = -28f, pivot = Offset(size.width, 0f)) {
            val topLeft = Offset(0f, -size.height)
            val area = Size(size.width * 1.6f, size.height * 3f)
            for (b in brushes) drawRect(b, topLeft = topLeft, size = area)
        }
        drawContent()
    }
}

/** Header light tuned for the current theme. */
@Composable
fun Modifier.lumaHeaderLight(): Modifier {
    val colors = LumaTheme.colors
    val light =
        if (colors.isDark) colors.content.copy(alpha = 0.035f) else Color.White.copy(alpha = 0.75f)
    return lumaHeaderLight(light)
}

/**
 * Root screen header (mocks 01/04/05): serif display title, optional muted subtitle ("12,584
 * photos"), trailing actions (View options, Edit). No global search here: the dock's AI Search
 * circle owns it (spec).
 */
@Composable
fun LumaRootHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    windowInsets: WindowInsets = WindowInsets.statusBars,
    /**
     * Horizontal nudge for the title block only, so a grid-hosted header can sit on the same
     * optical margin as a fixed one without moving its trailing actions.
     */
    titleOffsetX: androidx.compose.ui.unit.Dp = 0.dp,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val type = LumaTheme.typography
    Row(
        modifier
            .stationaryPageHeader()
            .fillMaxWidth()
            .windowInsetsPadding(windowInsets)
            .padding(
                start = LumaTheme.spacing.screenMargin,
                end = 8.dp,
                top = 16.dp,
                bottom = 8.dp,
            ),
        verticalAlignment = Alignment.Top,
    ) {
        Column(Modifier.weight(1f).offset(x = titleOffsetX)) {
            LumaText(
                title,
                style = type.display,
                modifier =
                    Modifier.semantics { heading() }
                        .lumaNode(id = AutomationTag.HEADER_TITLE, label = title),
                maxLines = 1,
            )
            if (subtitle != null) {
                Spacer(Modifier.padding(top = 2.dp))
                LumaText(
                    subtitle,
                    style = type.bodyNumeric,
                    color = LumaTheme.colors.contentSecondary,
                    maxLines = 1,
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, content = actions)
    }
}

/**
 * Root bar: the dock already names this destination, so a root does not repeat its own name in
 * display type. What remains is the one line worth keeping — a real count — and the root's actions.
 * A null [leading] leaves the actions alone at the end, as on Explore.
 *
 * The bar keeps [LumaRootHeader]'s optical margin and marks the stationary header boundary for the
 * root-body arrival. It is not a heading: the dock's selected tab is the page identity.
 */
@Composable
fun LumaRootBar(
    modifier: Modifier = Modifier,
    leading: String? = null,
    windowInsets: WindowInsets = WindowInsets.statusBars,
    /** Same optical nudge as [LumaRootHeader.titleOffsetX], for grid-hosted headers. */
    leadingOffsetX: Dp = 0.dp,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier
            .stationaryPageHeader()
            .fillMaxWidth()
            .windowInsetsPadding(windowInsets)
            .padding(
                start = LumaTheme.spacing.screenMargin,
                end = 8.dp,
                top = 10.dp,
                bottom = 6.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) {
            LumaText(
                leading,
                style = LumaTheme.typography.bodyNumeric,
                color = LumaTheme.colors.contentSecondary,
                maxLines = 1,
                modifier = Modifier.weight(1f).offset(x = leadingOffsetX),
            )
        } else {
            Spacer(Modifier.weight(1f))
        }
        Row(verticalAlignment = Alignment.CenterVertically, content = actions)
    }
}

/**
 * Child task app bar (mocks 06-21): back, serif headline title (optionally with a sans subtitle
 * such as "1 of 8"), trailing actions. [large] puts the title on its own line in display size (mock
 * 21 "Review copies", mock 12 "Whose clothes?").
 */
@Composable
fun LumaTopAppBar(
    title: String,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    large: Boolean = false,
    backContentDescription: String = "Back",
    /** The leading glyph. Selection uses [LumaIcons.Close]; the geometry stays identical. */
    navigationIcon: ImageVector = LumaIcons.ArrowBack,
    windowInsets: WindowInsets = WindowInsets.statusBars,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val type = LumaTheme.typography
    Column(modifier.fillMaxWidth().windowInsetsPadding(windowInsets).padding(vertical = 8.dp)) {
        Row(
            Modifier.fillMaxWidth()
                .heightIn(min = LumaTheme.layout.childAppBarHeight)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onBack != null) {
                LumaIconButton(
                    navigationIcon,
                    backContentDescription,
                    onClick = onBack,
                    modifier =
                        Modifier.lumaNode(
                            id = AutomationTag.SCREEN_BACK,
                            label = backContentDescription,
                            role = "button",
                            onClick = onBack,
                        ),
                )
            } else {
                Spacer(Modifier.width(12.dp))
            }
            if (!large) {
                Column(Modifier.weight(1f).padding(start = 8.dp)) {
                    LumaText(
                        title,
                        style = type.headline,
                        modifier = Modifier.semantics { heading() },
                        maxLines = 2,
                    )
                    if (subtitle != null)
                        LumaText(
                            subtitle,
                            style = type.body,
                            color = LumaTheme.colors.contentSecondary,
                            maxLines = 1,
                        )
                }
            } else {
                Spacer(Modifier.weight(1f))
            }
            Row(verticalAlignment = Alignment.CenterVertically, content = actions)
        }
        if (large) {
            Column(Modifier.padding(horizontal = LumaTheme.spacing.screenMargin)) {
                LumaText(title, style = type.display, modifier = Modifier.semantics { heading() })
                if (subtitle != null)
                    LumaText(subtitle, style = type.body, color = LumaTheme.colors.contentSecondary)
            }
        }
    }
}

/**
 * Editor bar (mock 10): Cancel (quiet ink text), centred serif title, Done as a compact sand pill.
 * Done saves the recipe; export lives elsewhere (spec).
 */
@Composable
fun LumaEditorTopBar(
    title: String,
    onCancel: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    cancelLabel: String = "Cancel",
    doneLabel: String = "Done",
    doneEnabled: Boolean = true,
    doneLoading: Boolean = false,
    windowInsets: WindowInsets = WindowInsets.statusBars,
) {
    Box(
        modifier
            .fillMaxWidth()
            .windowInsetsPadding(windowInsets)
            .heightIn(min = LumaTheme.layout.childAppBarHeight)
            .padding(horizontal = 8.dp)
    ) {
        LumaButton(
            onClick = onCancel,
            style = LumaButtonStyle.Text,
            modifier = Modifier.align(Alignment.CenterStart),
        ) {
            LumaText(cancelLabel, color = LumaTheme.colors.content)
        }
        LumaText(
            title,
            style = LumaTheme.typography.headline,
            textAlign = TextAlign.Center,
            modifier = Modifier.align(Alignment.Center).semantics { heading() },
            maxLines = 1,
        )
        LumaButton(
            text = doneLabel,
            onClick = onDone,
            size = LumaButtonSize.Compact,
            enabled = doneEnabled,
            loading = doneLoading,
            modifier = Modifier.align(Alignment.CenterEnd),
        )
    }
}

/** Selection mode bar (mock 03): close and a sans count. Replaces the root header; no dock. */
@Composable
fun LumaSelectionTopBar(
    title: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    closeContentDescription: String = "Cancel selection",
    windowInsets: WindowInsets = WindowInsets.statusBars,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier
            .fillMaxWidth()
            .windowInsetsPadding(windowInsets)
            .heightIn(min = LumaTheme.layout.childAppBarHeight)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start,
    ) {
        LumaIconButton(LumaIcons.Close, closeContentDescription, onClick = onClose)
        Spacer(Modifier.width(16.dp))
        LumaText(
            title,
            style = LumaTheme.typography.selectionTitle,
            modifier = Modifier.weight(1f),
            maxLines = 1,
        )
        Row(verticalAlignment = Alignment.CenterVertically, content = actions)
    }
}
