package app.luma.feature.settings.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import app.luma.designsystem.component.LumaLinkButton
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.theme.LumaTheme

/**
 * Outlined secret field with a Show/Hide toggle. `LumaTextField` has no visual transformation yet,
 * so keys use this local copy of its look (notched label, 12dp radius, 2dp accent when focused).
 * TODO-move: add `visualTransformation` to `LumaTextField` and delete this.
 */
@Composable
fun SecretTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    show: Boolean,
    onToggleShow: () -> Unit,
    modifier: Modifier = Modifier,
    helper: String? = null,
    error: String? = null,
    notchColor: androidx.compose.ui.graphics.Color = LumaTheme.colors.canvas,
) {
    val colors = LumaTheme.colors
    val shape = LumaTheme.shapes.control
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val border =
        when {
            error != null -> colors.error
            focused -> colors.accent
            else -> colors.outline
        }
    val style = LumaTheme.typography.title.copy(color = colors.content)
    Column(modifier) {
        Box {
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = style,
                visualTransformation =
                    if (show) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                interactionSource = source,
                cursorBrush = SolidColor(colors.accent),
                modifier =
                    Modifier.fillMaxWidth()
                        .padding(top = 8.dp)
                        .heightIn(min = LumaTheme.layout.fieldHeight)
                        .background(colors.surface, shape)
                        .border(if (focused || error != null) 2.dp else 1.dp, border, shape)
                        .semantics {
                            contentDescription = label
                            if (error != null) this.error(error)
                        },
                decorationBox = { inner ->
                    Row(
                        Modifier.padding(start = 16.dp, end = 4.dp),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        Box(Modifier.weight(1f).padding(vertical = 14.dp)) { inner() }
                        LumaLinkButton(if (show) "Hide" else "Show", onToggleShow, quiet = true)
                    }
                },
            )
            LumaText(
                label,
                style = LumaTheme.typography.caption,
                color =
                    if (error != null) colors.error
                    else if (focused) colors.accent else colors.contentSecondary,
                modifier =
                    Modifier.padding(start = 12.dp)
                        .background(notchColor)
                        .padding(horizontal = 4.dp),
            )
        }
        val below = error ?: helper
        if (below != null) {
            LumaText(
                below,
                Modifier.padding(start = 4.dp, top = 6.dp),
                style = LumaTheme.typography.body,
                color = if (error != null) colors.error else colors.contentSecondary,
            )
        }
    }
}
