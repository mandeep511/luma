package app.luma.designsystem.component

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.luma.designsystem.foundation.LumaIndication
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.theme.LumaTheme

/** Page scopes: quiet text and a short selection rule, with full-size accessible targets. */
@Composable
fun LumaUnderlineTabs(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LumaTheme.colors
    val type = LumaTheme.typography
    val shape = LumaTheme.shapes.card
    val indication = remember(shape) { LumaIndication(shape) }
    var viewportWidth by remember { mutableIntStateOf(0) }
    Row(
        modifier.onSizeChanged { viewportWidth = it.width }
            .horizontalScroll(rememberScrollState()).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        labels.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            val reveal = remember { BringIntoViewRequester() }
            var tabWidth by remember { mutableIntStateOf(0) }
            LaunchedEffect(selected, viewportWidth, tabWidth) {
                if (selected && tabWidth > 0) reveal.bringIntoView()
            }
            Box(
                Modifier.widthIn(min = 48.dp)
                    .heightIn(min = 48.dp)
                    .bringIntoViewRequester(reveal)
                    .onSizeChanged { tabWidth = it.width }
                    .selectable(
                        selected = selected,
                        role = Role.Tab,
                        interactionSource = null,
                        indication = indication,
                        onClick = { onSelect(index) },
                    )
                    .padding(horizontal = 4.dp)
                    .drawBehind {
                        if (selected) {
                            val h = 2.dp.toPx()
                            drawRoundRect(
                                colors.contentSecondary,
                                topLeft = Offset(0f, size.height - h),
                                size = Size(size.width, h),
                                cornerRadius = CornerRadius(h / 2f),
                            )
                        }
                    }
                    .padding(top = 10.dp, bottom = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                LumaText(
                    label,
                    style = if (selected) type.control else type.controlRegular,
                    color = if (selected) colors.content else colors.contentSecondary,
                    maxLines = 1,
                )
            }
        }
    }
}
