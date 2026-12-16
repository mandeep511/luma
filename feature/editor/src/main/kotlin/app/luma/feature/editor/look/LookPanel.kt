package app.luma.feature.editor.look

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.luma.designsystem.component.LumaAdjustmentSlider
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonSize
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaProgressRing
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.editor.EditorSession
import app.luma.feature.editor.recipe.AdjustParam
import kotlin.math.roundToInt

/**
 * The Look rail: measured Auto first, then seven fixed looks. Each tile uses the real preview,
 * filtered by the same `renderAdjusted` path the export uses, so it cannot promise a colour the
 * file will not contain. Tiles are 104 x 124 dp in a horizontal scroller, never a squeezed grid.
 */
@Composable
fun LookPanel(
    session: EditorSession,
    auto: EditLook?,
    previews: Map<String, Bitmap>,
    loading: Boolean,
    onApply: (EditLook) -> Unit,
    modifier: Modifier = Modifier,
) {
    val looks = remember(auto) { listOfNotNull(auto) + EditLooks.fixed }
    val current = session.history.present.recipe.adjustments
    val selected =
        remember(looks, current) {
            looks.firstOrNull { it.values == current }
                ?: looks.firstOrNull { it.strengthFor(current) != null }
        }
    Column(modifier.fillMaxWidth()) {
        LazyRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
        ) {
            items(looks, key = { it.name }, contentType = { 0 }) { look ->
                LookTile(
                    look = look,
                    bitmap = previews[look.name],
                    selected = selected == look,
                    loading = loading && previews[look.name] == null,
                    onClick = { onApply(look) },
                )
            }
        }
        if (selected != null && !selected.values.isNeutral) {
            LookStrength(session, selected)
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LumaText(
                selected?.description ?: "Custom adjustments",
                style = LumaTheme.typography.caption,
                color = LumaTheme.colors.contentSecondary,
                maxLines = 2,
                modifier = Modifier.weight(1f),
            )
            if (loading && previews.isEmpty()) {
                LumaProgressRing(progress = null, size = 18.dp, strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                LumaText(
                    "Measuring",
                    style = LumaTheme.typography.caption,
                    color = LumaTheme.colors.contentSecondary,
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LumaButton(
                text = "Reset adjustments",
                onClick = {
                    session.comparing = false
                    session.resetAllAdjust()
                },
                style = LumaButtonStyle.Text,
                size = LumaButtonSize.Compact,
                enabled = !current.isNeutral,
            )
            PhotoPresets(session)
        }
    }
}

@Composable
private fun LookTile(
    look: EditLook,
    bitmap: Bitmap?,
    selected: Boolean,
    loading: Boolean,
    onClick: () -> Unit,
) {
    val colors = LumaTheme.colors
    val shape = remember { RoundedCornerShape(12.dp) }
    Column(
        Modifier.width(104.dp)
            .selectable(
                selected = selected,
                role = Role.RadioButton,
                interactionSource = null,
                indication = app.luma.designsystem.foundation.LumaIndication(shape),
                onClick = onClick,
            )
            .semantics {
                role = Role.RadioButton
                this.selected = selected
                contentDescription =
                    if (look.measured) "${look.name}, measured from this photo" else look.name
            },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(width = 104.dp, height = 96.dp)
                .clip(shape)
                .background(colors.surfacePlaceholder)
                .border(
                    if (selected) 2.dp else 1.dp,
                    if (selected) colors.accent else colors.divider,
                    shape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (bitmap != null && !bitmap.isRecycled) {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                LumaText(
                    if (loading) "Loading preview" else "No preview",
                    style = LumaTheme.typography.caption,
                    color = colors.contentDisabled,
                    modifier = Modifier.padding(8.dp),
                )
            }
            if (look.measured) {
                Box(
                    Modifier.align(Alignment.TopStart)
                        .padding(6.dp)
                        .size(20.dp)
                        .background(colors.mediaControl, LumaTheme.shapes.circle),
                    contentAlignment = Alignment.Center,
                ) {
                    app.luma.designsystem.foundation.LumaIcon(
                        LumaIcons.Sparkle,
                        contentDescription = null,
                        tint = colors.accent,
                        size = 13.dp,
                    )
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        LumaText(
            look.name,
            style =
                if (selected) LumaTheme.typography.controlSmall
                else LumaTheme.typography.controlSmallRegular,
            color = if (selected) colors.content else colors.contentSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun LookStrength(session: EditorSession, look: EditLook) {
    val open = remember(session) { BooleanArray(1) }
    val anchor = remember(look) { AdjustParam.entries.maxBy { kotlin.math.abs(look.values[it]) } }
    fun finish() {
        if (open[0]) {
            open[0] = false
            session.endManipulation()
        }
    }
    DisposableEffect(session) { onDispose { finish() } }
    LumaAdjustmentSlider(
        label = look.name + " strength",
        modifier = Modifier.padding(horizontal = 16.dp),
        valueRange = 0f..100f,
        neutral = 100f,
        value = { (100f * session.adjust(anchor) / look.values[anchor]).coerceIn(0f, 100f) },
        valueText = { it.roundToInt().toString() + "%" },
        onValueChangeStarted = {
            session.comparing = false
            if (!open[0]) {
                open[0] = true
                session.beginManipulation()
            }
        },
        onValueChange = { amount ->
            for (param in AdjustParam.entries) session.setAdjust(
                param,
                look.values[param] * (amount / 100f),
            )
        },
        onValueChangeFinished = ::finish,
    )
}
