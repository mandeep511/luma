package app.luma.designsystem.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import app.luma.core.common.automation.AutomationTag
import app.luma.designsystem.foundation.LumaIcon
import app.luma.designsystem.foundation.LumaIndication
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.foundation.lumaNode
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme

/**
 * Search query field, "open" treatment (spec, board 03, mock 06): no box, a fine baseline, clear
 * button, and a trailing slot (image query). The baseline uses the 3:1 outline and turns accent
 * when focused. Focus it on entry with [focusRequester].
 */
@Composable
fun LumaSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "Search your photos",
    onBack: (() -> Unit)? = null,
    onSearch: (String) -> Unit = {},
    focusRequester: FocusRequester? = null,
    clearContentDescription: String = "Clear search",
    trailing: (@Composable () -> Unit)? = null,
    /** Stable agent/UiAutomator id for the editable field; null keeps the field untagged. */
    automationTag: String? = null,
    /** Stable id for the optional leading Back control; defaults to the shared child-screen id. */
    backAutomationTag: String? = AutomationTag.SCREEN_BACK,
) {
    val colors = LumaTheme.colors
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    // Kept as State and read in drawBehind: the focus animation redraws the line only.
    val baseline =
        animateColorAsState(
            if (focused) colors.focusRing else colors.outline,
            LumaTheme.motion.standard(),
            label = "baseline",
        )
    val title = LumaTheme.typography.title
    val searchStyle = remember(title, colors.content) { title.copy(color = colors.content) }
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null)
            LumaIconButton(
                LumaIcons.ArrowBack,
                "Back",
                onClick = onBack,
                modifier =
                    if (backAutomationTag == null) Modifier
                    else
                        Modifier.lumaNode(
                            id = backAutomationTag,
                            label = "Back",
                            role = "button",
                            onClick = onBack,
                        ),
            )
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier =
                Modifier.weight(1f)
                    .then(
                        if (focusRequester != null) Modifier.focusRequester(focusRequester)
                        else Modifier
                    )
                    .then(
                        if (automationTag == null) Modifier
                        else Modifier.lumaNode(id = automationTag, label = placeholder)
                    )
                    .heightIn(min = LumaTheme.layout.fieldHeight)
                    .drawBehind {
                        val y = size.height - 1.dp.toPx()
                        drawLine(
                            baseline.value,
                            Offset(0f, y),
                            Offset(size.width, y),
                            strokeWidth = (if (focused) 1.5.dp else 1.dp).toPx(),
                        )
                    },
            textStyle = searchStyle,
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSearch(value) }),
            interactionSource = source,
            cursorBrush = SolidColor(colors.accent),
            decorationBox = { inner ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f).padding(start = 8.dp)) {
                        if (value.isEmpty())
                            LumaText(
                                placeholder,
                                style = LumaTheme.typography.title,
                                color = colors.contentSecondary,
                                maxLines = 1,
                            )
                        inner()
                    }
                    if (value.isNotEmpty()) {
                        LumaIconButton(
                            LumaIcons.Close,
                            clearContentDescription,
                            onClick = { onValueChange("") },
                        )
                    }
                }
            },
        )
        if (trailing != null) {
            Spacer(Modifier.width(4.dp))
            trailing()
        }
    }
}

/**
 * Outlined field (board 07 C): floating label in the border notch, helper or error text below.
 * States: default (3:1 outline), focused (2dp accent), error (error border, error text, and an
 * error semantics node for TalkBack), disabled (disabled fill and content).
 */
@Composable
fun LumaTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    helper: String? = null,
    error: String? = null,
    enabled: Boolean = true,
    singleLine: Boolean = true,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    notchColor: androidx.compose.ui.graphics.Color = LumaTheme.colors.canvas,
    trailing: (@Composable () -> Unit)? = null,
) =
    LumaTextFieldImpl(
        value = value,
        onValueChange = onValueChange,
        label = label,
        modifier = modifier,
        helper = helper,
        error = error,
        enabled = enabled,
        singleLine = singleLine,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        notchColor = notchColor,
        customActions = emptyList(),
        trailing = trailing,
    )

@Composable
private fun LumaTextFieldImpl(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier,
    helper: String?,
    error: String?,
    enabled: Boolean,
    singleLine: Boolean,
    keyboardOptions: KeyboardOptions,
    keyboardActions: KeyboardActions,
    notchColor: androidx.compose.ui.graphics.Color,
    customActions: List<CustomAccessibilityAction>,
    trailing: (@Composable () -> Unit)?,
) {
    val t = LumaTheme.components.field
    val shape = LumaTheme.shapes.control
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val borderColor =
        when {
            !enabled -> t.disabledContainer
            error != null -> t.errorBorder
            focused -> t.focusedBorder
            else -> t.border
        }
    val borderWidth = if (focused || error != null) 2.dp else 1.dp
    val container = if (enabled) t.container else t.disabledContainer
    val content = if (enabled) t.content else t.disabledContent
    val title = LumaTheme.typography.title
    val fieldStyle = remember(title, content) { title.copy(color = content) }
    Column(modifier) {
        Box {
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                enabled = enabled,
                singleLine = singleLine,
                textStyle = fieldStyle,
                keyboardOptions = keyboardOptions,
                keyboardActions = keyboardActions,
                interactionSource = source,
                cursorBrush = SolidColor(t.cursor),
                modifier =
                    Modifier.fillMaxWidth()
                        .padding(top = 8.dp)
                        .heightIn(min = LumaTheme.layout.fieldHeight)
                        .background(container, shape)
                        .border(borderWidth, borderColor, shape)
                        .semantics {
                            contentDescription = label
                            if (error != null) this.error(error)
                            if (customActions.isNotEmpty()) this.customActions = customActions
                        },
                decorationBox = { inner ->
                    Row(
                        Modifier.padding(start = 16.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.weight(1f).padding(vertical = 14.dp)) { inner() }
                        if (trailing != null) trailing()
                    }
                },
            )
            // Notched label: sits on the border with the container colour behind it.
            LumaText(
                label,
                style = LumaTheme.typography.caption,
                color =
                    when {
                        !enabled -> t.disabledContent
                        error != null -> t.errorText
                        focused -> t.focusedBorder
                        else -> t.label
                    },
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
                style = LumaTheme.typography.body,
                color = if (error != null) t.errorText else LumaTheme.colors.contentSecondary,
                modifier = Modifier.padding(start = 4.dp, top = 6.dp),
            )
        }
    }
}

/**
 * Numeric field with stepper chevrons (board 07 C, custom crop ratio). [value] is text so partial
 * input ("", "1.") is allowed; validation and [error] belong to the caller.
 *
 * The chevrons stay visually compact (two 28dp halves of the 56dp field) but each has a full 48 x
 * 48dp touch target: the up target extends 20dp above the field and the down target 20dp below, so
 * they never overlap and the layout doesn't change. TalkBack gets two labelled buttons plus
 * "Increase/Decrease <label>" custom actions on the field itself, so stepping works without leaving
 * the field.
 */
@Composable
fun LumaNumberField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    onIncrement: () -> Unit,
    onDecrement: () -> Unit,
    modifier: Modifier = Modifier,
    error: String? = null,
    enabled: Boolean = true,
    notchColor: androidx.compose.ui.graphics.Color = LumaTheme.colors.canvas,
) {
    val increaseLabel = "Increase $label"
    val decreaseLabel = "Decrease $label"
    val currentIncrement by rememberUpdatedState(onIncrement)
    val currentDecrement by rememberUpdatedState(onDecrement)
    val actions =
        remember(enabled, increaseLabel, decreaseLabel) {
            if (!enabled) emptyList()
            else
                listOf(
                    CustomAccessibilityAction(increaseLabel) {
                        currentIncrement()
                        true
                    },
                    CustomAccessibilityAction(decreaseLabel) {
                        currentDecrement()
                        true
                    },
                )
        }
    LumaTextFieldImpl(
        value = value,
        onValueChange = onValueChange,
        label = label,
        modifier = modifier,
        helper = null,
        error = error,
        enabled = enabled,
        singleLine = true,
        keyboardOptions =
            KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions.Default,
        notchColor = notchColor,
        customActions = actions,
        trailing = {
            LumaStepperChevrons(
                increaseLabel = increaseLabel,
                decreaseLabel = decreaseLabel,
                onIncrement = onIncrement,
                onDecrement = onDecrement,
                enabled = enabled,
            )
        },
    )
}

/** Visual height of one chevron; two of them fill the 56dp field. */
private val StepperVisual = 28.dp

/**
 * Two stacked chevrons. Laid out as a 48 x 56dp column, but each button is a 48 x 48dp target
 * placed so its visual 28dp half sits inside the column and the rest hangs outside (up: 20dp above,
 * down: 20dp below). Compose hit-tests unclipped children outside their parent's bounds, so the
 * overhang is touchable without changing any layout.
 */
@Composable
private fun LumaStepperChevrons(
    increaseLabel: String,
    decreaseLabel: String,
    onIncrement: () -> Unit,
    onDecrement: () -> Unit,
    enabled: Boolean,
) {
    val target = LumaTheme.layout.minTouchTarget
    Layout(
        content = {
            StepperButton(
                LumaIcons.ChevronUp,
                increaseLabel,
                onIncrement,
                enabled,
                Alignment.BottomCenter,
            )
            StepperButton(
                LumaIcons.ChevronDown,
                decreaseLabel,
                onDecrement,
                enabled,
                Alignment.TopCenter,
            )
        }
    ) { measurables, _ ->
        val size = target.roundToPx()
        val half = StepperVisual.roundToPx()
        val fixed = Constraints.fixed(size, size)
        val up = measurables[0].measure(fixed)
        val down = measurables[1].measure(fixed)
        layout(size, half * 2) {
            up.place(0, half - size)
            down.place(0, half)
        }
    }
}

@Composable
private fun StepperButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    enabled: Boolean,
    visualAlignment: Alignment,
) {
    val colors = LumaTheme.colors
    val source = remember { MutableInteractionSource() }
    Box(
        Modifier.size(LumaTheme.layout.minTouchTarget)
            .clickable(
                interactionSource = source,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = visualAlignment,
    ) {
        Box(
            Modifier.size(StepperVisual).indication(source, LumaIndication.Circle),
            contentAlignment = Alignment.Center,
        ) {
            LumaIcon(
                icon,
                contentDescription = null,
                tint = if (enabled) colors.content else colors.contentDisabled,
                size = 18.dp,
            )
        }
    }
}
