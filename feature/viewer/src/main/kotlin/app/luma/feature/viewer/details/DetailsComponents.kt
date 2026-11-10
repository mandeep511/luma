package app.luma.feature.viewer.details

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.luma.designsystem.foundation.LumaIcon
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.foundation.lumaClickable
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaColors
import app.luma.designsystem.theme.LumaTheme
import app.luma.designsystem.theme.LumaTypography

/**
 * Text roles the details sheet needs that LumaTypography doesn't name (spec §4: 15/20 row titles,
 * 13/16 names, 14/22 quotes). Built once per typography so nothing calls TextStyle.copy() in
 * composition.
 */
// TODO-move: core/designsystem (agent a83103ef9778a3280) as LumaTypography roles if reused.
@Immutable
internal class DetailsStyles(t: LumaTypography) {
    val headline: TextStyle = t.headline.copy(lineBreak = LineBreak.Heading)
    val body: TextStyle = t.body
    val bodyStruck: TextStyle =
        t.body.copy(textDecoration = androidx.compose.ui.text.style.TextDecoration.LineThrough)
    val bodyNumeric: TextStyle = t.bodyNumeric
    val bodyMedium: TextStyle = t.bodyNumeric.copy(fontWeight = FontWeight.Medium)
    val caption: TextStyle = t.caption
    val badge: TextStyle = t.badge.copy(letterSpacing = 0.2.sp)
    /** When row value: title 18/24 serif, lining figures. */
    val whenValue: TextStyle = t.date.copy(fontFeatureSettings = "lnum, tnum")
    val rowTitle: TextStyle = t.control.copy(fontSize = 15.sp, lineHeight = 20.sp)
    val sectionTitle: TextStyle = rowTitle
    val small: TextStyle = t.controlSmall
    val smallRegular: TextStyle = t.controlSmallRegular
    val personName: TextStyle = t.controlSmall.copy(fontSize = 13.sp, lineHeight = 16.sp)
    val mapName: TextStyle = t.controlSmall.copy(lineHeight = 18.sp)
    val quote: TextStyle = t.body.copy(lineHeight = 22.sp, fontFeatureSettings = "tnum")
    val barTitle: TextStyle = t.title
}

internal val LocalDetailsStyles = staticCompositionLocalOf<DetailsStyles> { error("DetailsStyles") }

internal object DetailsDimens {
    val Margin = 24.dp
    val RowIndent = 64.dp
    val KeyColumn = 112.dp
    val ChipVisual = 36.dp
    val Target = 48.dp
}

/**
 * Date-source pill (§5.3): solid sand for trusted sources, 1dp outline for fallbacks, so a fallback
 * reads without colour. The label is text; TalkBack hears [description].
 */
// TODO-move: core/designsystem (agent a83103ef9778a3280)
@Composable
internal fun LumaSourceTag(label: String, trusted: Boolean, modifier: Modifier = Modifier) {
    val colors = LumaTheme.colors
    val shape = LumaTheme.shapes.pill
    Box(
        modifier
            .then(
                if (trusted) Modifier.background(colors.accentContainer, shape)
                else Modifier.border(1.dp, colors.outline, shape)
            )
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        LumaText(
            label,
            style = LocalDetailsStyles.current.badge,
            color = if (trusted) colors.onAccentContainer else colors.content,
            maxLines = 1,
        )
    }
}

/**
 * Evidence tier badge (§6): radius 6, Badge 11/14; Verified/Recorded on sand, the rest outlined.
 */
// TODO-move: core/designsystem (agent a83103ef9778a3280)
@Composable
internal fun LumaEvidenceBadge(label: String, solid: Boolean, modifier: Modifier = Modifier) {
    val colors = LumaTheme.colors
    val shape = EvidenceShape
    Box(
        modifier
            .then(
                if (solid) Modifier.background(colors.accentContainer, shape)
                else Modifier.border(1.dp, colors.outline, shape)
            )
            .padding(horizontal = 7.dp, vertical = 2.dp)
    ) {
        LumaText(
            label,
            style = LocalDetailsStyles.current.badge,
            color = if (solid) colors.onAccentContainer else colors.contentSecondary,
            maxLines = 1,
        )
    }
}

private val EvidenceShape = RoundedCornerShape(6.dp)

/**
 * Expandable fact row (§5.8): 24dp icon, 15/20 title, one-line summary, optional trailing badge,
 * chevron that turns 180°. Only this row animates its size (animateContentSize), and only on tap;
 * the chevron turns in graphicsLayer.
 */
// TODO-move: core/designsystem (agent a83103ef9778a3280)
@Composable
internal fun LumaFactRow(
    icon: ImageVector,
    title: String,
    summary: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    badge: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val colors = LumaTheme.colors
    val styles = LocalDetailsStyles.current
    val reduced = LumaTheme.motion.reduced
    val turn by
        animateFloatAsState(
            if (expanded) 180f else 0f,
            if (reduced) snap() else tween(240),
            label = "chevron",
        )
    val state = if (expanded) "Expanded" else "Collapsed"
    Column(
        modifier
            .fillMaxWidth()
            .then(if (reduced) Modifier else Modifier.animateContentSize(tween(240)))
    ) {
        Row(
            Modifier.fillMaxWidth()
                .heightIn(min = 64.dp)
                .lumaClickable(
                    onClickLabel = if (expanded) "Collapse" else "Expand",
                    onClick = onToggle,
                )
                .semantics(mergeDescendants = true) { stateDescription = state }
                .padding(horizontal = DetailsDimens.Margin, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LumaIcon(icon, null, tint = colors.contentSecondary)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                LumaText(title, style = styles.rowTitle, color = colors.content, maxLines = 1)
                LumaText(
                    summary,
                    style = styles.body,
                    color = colors.contentSecondary,
                    maxLines = 1,
                )
            }
            if (badge != null) {
                Spacer(Modifier.width(8.dp))
                badge()
            }
            Spacer(Modifier.width(6.dp))
            LumaIcon(
                LumaIcons.ChevronDown,
                null,
                Modifier.graphicsLayer { rotationZ = turn },
                tint = colors.contentSecondary,
                size = 20.dp,
            )
        }
        if (expanded) {
            Box(
                Modifier.fillMaxWidth()
                    .padding(
                        start = DetailsDimens.RowIndent,
                        end = DetailsDimens.Margin,
                        bottom = 16.dp,
                    )
            ) {
                content()
            }
        }
    }
}

/**
 * Offline place thumbnail (§5.5): a soft stylised coast drawn on device (no tiles, no network), a
 * pin with ring and halo, and a label card. Paths are built once per size in drawWithCache.
 */
// TODO-move: core/designsystem (agent a83103ef9778a3280)
@Composable
internal fun LumaPlaceMap(
    name: String,
    region: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LumaTheme.colors
    val styles = LocalDetailsStyles.current
    val tones = remember(colors) { MapTones.of(colors) }
    val shape = LumaTheme.shapes.card
    Box(
        modifier
            .fillMaxWidth()
            .height(148.dp)
            .graphicsLayer {
                this.shape = shape
                clip = true
            }
            .lumaClickable(shape = shape, onClickLabel = "Open in Maps", onClick = onClick)
            .clearAndSetSemantics {
                contentDescription = "$name, $region. Open in Maps"
                role = Role.Button
            }
            .drawWithCache {
                val w = size.width
                val h = size.height
                // The prototype's 364 x 148 composition, scaled to the box.
                val sx = w / 364f
                val sy = h / 148f
                val coastX = 150f * sx
                val water =
                    Path().apply {
                        moveTo(coastX, 0f)
                        cubicTo(
                            coastX - 10f * sx,
                            30f * sy,
                            coastX - 4f * sx,
                            52f * sy,
                            coastX + 6f * sx,
                            70f * sy,
                        )
                        cubicTo(
                            coastX + 18f * sx,
                            88f * sy,
                            coastX + 22f * sx,
                            114f * sy,
                            coastX + 10f * sx,
                            h,
                        )
                        lineTo(w, h)
                        lineTo(w, 0f)
                        close()
                    }
                val coast =
                    Path().apply {
                        moveTo(coastX, 0f)
                        cubicTo(
                            coastX - 10f * sx,
                            30f * sy,
                            coastX - 4f * sx,
                            52f * sy,
                            coastX + 6f * sx,
                            70f * sy,
                        )
                        cubicTo(
                            coastX + 18f * sx,
                            88f * sy,
                            coastX + 22f * sx,
                            114f * sy,
                            coastX + 10f * sx,
                            h,
                        )
                    }
                val roads =
                    Path().apply {
                        moveTo(0f, 40f * sy)
                        lineTo(120f * sx, 40f * sy)
                        moveTo(30f * sx, 0f)
                        lineTo(30f * sx, h)
                        moveTo(0f, 104f * sy)
                        cubicTo(40f * sx, 98f * sy, 80f * sx, 100f * sy, 140f * sx, 110f * sy)
                        moveTo(88f * sx, 0f)
                        cubicTo(92f * sx, 40f * sy, 98f * sx, 80f * sy, 88f * sx, h)
                    }
                val lanes =
                    Path().apply {
                        moveTo(56f * sx, 40f * sy)
                        lineTo(60f * sx, 104f * sy)
                        moveTo(0f, 70f * sy)
                        lineTo(88f * sx, 72f * sy)
                    }
                val roadStroke = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
                val laneStroke = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round)
                val coastStroke = Stroke(width = 2.dp.toPx())
                val pin = Offset(160f * sx, 66f * sy)
                val halo = 22.dp.toPx()
                val ring = 10.dp.toPx()
                val dot = 7.dp.toPx()
                onDrawBehind {
                    drawRect(tones.land)
                    drawPath(lanes, tones.lane, style = laneStroke)
                    drawPath(roads, tones.road, style = roadStroke)
                    drawPath(water, tones.water)
                    drawPath(coast, tones.coast, style = coastStroke)
                    drawCircle(tones.halo, halo, pin)
                    drawCircle(tones.ring, ring, pin)
                    drawCircle(tones.pin, dot, pin)
                }
            }
    ) {
        Column(
            Modifier.align(Alignment.BottomStart)
                .padding(12.dp)
                .background(colors.surface, LumaTheme.shapes.control)
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            LumaText(name, style = styles.mapName, color = colors.content, maxLines = 1)
            LumaText(region, style = styles.caption, color = colors.contentSecondary, maxLines = 1)
        }
    }
}

/** Map tones derived from theme roles; no new colour tokens. */
@Immutable
private class MapTones(
    val land: Color,
    val road: Color,
    val lane: Color,
    val water: Color,
    val coast: Color,
    val halo: Color,
    val ring: Color,
    val pin: Color,
) {
    companion object {
        // A cool sea hue mixed into the warm grounds so water reads as water in both themes.
        // TODO-move: core/designsystem (agent a83103ef9778a3280) as map tokens with LumaPlaceMap.
        private val Sea = Color(0xFF7FA6A6)

        fun of(c: LumaColors): MapTones =
            if (c.isDark)
                MapTones(
                    land = lerp(c.surface, c.surfaceTint, 0.55f),
                    road = lerp(c.surface, c.divider, 0.9f),
                    lane = lerp(c.surface, c.divider, 0.5f),
                    water = lerp(c.surface, Sea, 0.16f),
                    coast = lerp(c.surface, Sea, 0.32f),
                    halo = c.accent.copy(alpha = 0.16f),
                    ring = c.surfaceRaised,
                    pin = c.accent,
                )
            else
                MapTones(
                    land = lerp(c.canvas, c.surfaceTint, 0.75f),
                    road = lerp(c.surfaceTint, c.surfacePlaceholder, 0.55f),
                    lane = lerp(c.surfaceTint, c.surfacePlaceholder, 0.3f),
                    water = lerp(c.canvas, Sea, 0.26f),
                    coast = lerp(c.canvas, Sea, 0.45f),
                    halo = c.accent.copy(alpha = 0.12f),
                    ring = c.surfaceRaised,
                    pin = c.accent,
                )
    }
}

/** Chip button (§4): 36dp visual inside a 48dp target; sand fill or 1dp outline. */
@Composable
internal fun DetailsChipButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    outline: Boolean = false,
    enabled: Boolean = true,
    icon: ImageVector? = null,
) {
    val colors = LumaTheme.colors
    val shape = LumaTheme.shapes.pill
    val content = if (enabled) colors.content else colors.contentDisabled
    Box(
        modifier
            .heightIn(min = DetailsDimens.Target)
            .lumaClickable(shape = shape, enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.heightIn(min = DetailsDimens.ChipVisual)
                .then(
                    when {
                        !enabled -> Modifier.border(1.dp, colors.divider, shape)
                        outline -> Modifier.border(1.dp, colors.outline, shape)
                        else -> Modifier.background(colors.accentContainer, shape)
                    }
                )
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (icon != null) LumaIcon(icon, null, tint = content, size = 18.dp)
            LumaText(text, style = LocalDetailsStyles.current.small, color = content, maxLines = 1)
        }
    }
}

/** Thing chip (§5.7): 36dp visual, 1dp outline; selected draws a 1.5dp accent boundary. */
@Composable
internal fun DetailsThingChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LumaTheme.colors
    val shape = LumaTheme.shapes.pill
    Box(
        modifier
            .heightIn(min = DetailsDimens.Target)
            .lumaClickable(shape = shape, role = Role.Checkbox, onClick = onClick)
            .semantics { stateDescription = if (selected) "Outlined in photo" else "" },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.heightIn(min = DetailsDimens.ChipVisual)
                .border(
                    if (selected) 1.5.dp else 1.dp,
                    if (selected) colors.accent else colors.outline,
                    shape,
                )
                .padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            LumaText(
                label,
                style = LocalDetailsStyles.current.smallRegular,
                color = colors.content,
                maxLines = 1,
            )
        }
    }
}

/** Section header (§4): 32dp high, 20dp icon + 10 gap, 15/20 title, optional trailing count. */
@Composable
internal fun DetailsSectionHeader(
    icon: ImageVector,
    title: String,
    modifier: Modifier = Modifier,
    trailing: String? = null,
) {
    val colors = LumaTheme.colors
    val styles = LocalDetailsStyles.current
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 32.dp)
            .padding(horizontal = DetailsDimens.Margin)
            .semantics(mergeDescendants = true) { heading() },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LumaIcon(icon, null, tint = colors.contentSecondary, size = 20.dp)
        Spacer(Modifier.width(10.dp))
        LumaText(title, Modifier.weight(1f), style = styles.sectionTitle, color = colors.content)
        if (trailing != null)
            LumaText(trailing, style = styles.caption, color = colors.contentSecondary)
    }
}

/** Key/value ledger line (B's layout inside A's rows): 112dp key column. */
@Composable
internal fun DetailsKeyValue(key: String, value: String, modifier: Modifier = Modifier) {
    val colors = LumaTheme.colors
    val styles = LocalDetailsStyles.current
    Row(modifier.fillMaxWidth().padding(vertical = 4.dp).semantics(mergeDescendants = true) {}) {
        LumaText(
            key,
            Modifier.width(DetailsDimens.KeyColumn),
            style = styles.body,
            color = colors.contentSecondary,
        )
        Spacer(Modifier.width(12.dp))
        LumaText(value, Modifier.weight(1f), style = styles.bodyNumeric, color = colors.content)
    }
}

/** Grabber (§4): 32 x 4, 8 from the top, 16 below; outline at half strength. */
@Composable
internal fun DetailsGrabber(modifier: Modifier = Modifier) {
    val color = LumaTheme.colors.outline.copy(alpha = 0.5f)
    Box(
        modifier.fillMaxWidth().padding(top = 8.dp, bottom = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(width = 32.dp, height = 4.dp).background(color, LumaTheme.shapes.pill))
    }
}

/** 2dp accent-ruled flag note under the date caption. */
@Composable
internal fun DetailsFlagNote(text: String, modifier: Modifier = Modifier) {
    val colors = LumaTheme.colors
    val rule = colors.accent
    val fill = colors.accentContainer.copy(alpha = 0.45f)
    Box(
        modifier
            .fillMaxWidth()
            .drawWithCache {
                val ruleW = 2.dp.toPx()
                val r = 10.dp.toPx()
                onDrawBehind {
                    drawRoundRect(fill, cornerRadius = CornerRadius(r))
                    drawRect(rule, size = Size(ruleW, size.height))
                }
            }
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        LumaText(text, style = LocalDetailsStyles.current.body, color = colors.content)
    }
}

/** Width helper for the people row columns. */
internal val PersonColumn: Dp = 72.dp

@Composable
internal fun Modifier.detailsMaxText(): Modifier = this.widthIn(max = LumaTheme.layout.maxTextWidth)
