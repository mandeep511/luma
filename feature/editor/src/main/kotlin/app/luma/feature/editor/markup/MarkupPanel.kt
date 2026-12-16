package app.luma.feature.editor.markup

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selectableGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonSize
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaDialog
import app.luma.designsystem.component.LumaSegmentedControl
import app.luma.designsystem.component.LumaTextField
import app.luma.designsystem.component.LumaToolbarAction
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.foundation.lumaClickable
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.editor.EditorSession
import app.luma.feature.editor.recipe.MarkupLimits
import app.luma.feature.editor.recipe.MarkupNode
import app.luma.feature.editor.recipe.RedactStyle
import app.luma.feature.editor.ui.EditorGlyphs
import kotlinx.coroutines.launch

private val RedactStyles = RedactStyle.entries.toList()
private val RedactLabels = listOf("Solid", "Pixelate", "Blur")
private val WidthLabels = MarkupWidth.entries.map { it.label }

/**
 * Markup controls (spec: pen, text, arrow and solid redaction first; highlight next): the tool row,
 * then the tool's options (colour and size, or redaction style), then selection actions. Controls
 * sit below or beside the canvas, never over the drawing area. Recomposes on taps only.
 */
@Composable
internal fun MarkupPanel(
    session: EditorSession,
    tools: MarkupTools,
    modifier: Modifier = Modifier,
    coverFaces: (suspend () -> String)? = null,
    coverText: (suspend () -> String)? = null,
) {
    val spacing = LumaTheme.spacing
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(spacing.m)) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).semantics {
                selectableGroup()
            },
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            for (t in MarkupTool.entries) {
                val selected = tools.tool == t
                LumaToolbarAction(
                    icon = iconFor(t),
                    label = t.label,
                    onClick = {
                        tools.tool = t
                        tools.selected = null
                    },
                    selected = selected,
                    modifier =
                        Modifier.semantics {
                            stateDescription = if (selected) "Selected" else "Not selected"
                        },
                )
            }
        }
        if (tools.tool == MarkupTool.Redact) {
            LumaSegmentedControl(
                labels = RedactLabels,
                selectedIndex = tools.redactStyle.ordinal,
                onSelect = { tools.redactStyle = RedactStyles[it] },
                modifier = Modifier.fillMaxWidth(),
            )
            LumaText(
                if (tools.redactStyle == RedactStyle.Solid) {
                    "Solid hides what's underneath in the exported copy."
                } else {
                    "Pixelate and Blur are for looks. Use Solid for anything secret."
                },
                style = LumaTheme.typography.caption,
                color = LumaTheme.colors.contentSecondary,
            )
            if (coverFaces != null && tools.redactStyle == RedactStyle.Solid) {
                val scope = rememberCoroutineScope()
                var pending by remember(session) { mutableStateOf<String?>(null) }
                var feedback by remember(session) { mutableStateOf("") }
                var checkedHistory by remember(session) { mutableStateOf(session.history) }
                fun check(target: String, action: suspend () -> String) {
                    if (pending != null) return
                    pending = target
                    tools.selected = null
                    scope.launch {
                        try {
                            feedback = action()
                            checkedHistory = session.history
                        } finally {
                            pending = null
                        }
                    }
                }
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                ) {
                    LumaButton(
                        text = "Cover faces",
                        enabled = pending == null,
                        onClick = { check("faces", coverFaces) },
                    )
                    if (coverText != null) {
                        LumaButton(
                            text = "Cover text",
                            enabled = pending == null,
                            onClick = { check("text", coverText) },
                        )
                    }
                }
                LumaText(
                    pending?.let { "Checking $it…" }
                        ?: feedback.takeIf { it.isNotEmpty() && checkedHistory === session.history }
                        ?: "Uses indexed detections. Check for misses before sharing.",
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    style = LumaTheme.typography.caption,
                    color = LumaTheme.colors.contentSecondary,
                )
            }
        } else {
            ColorRow(tools)
            LumaSegmentedControl(
                labels = WidthLabels,
                selectedIndex = tools.width.ordinal,
                onSelect = { tools.width = MarkupWidth.entries[it] },
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Size" },
            )
        }
        SelectionActions(session, tools)
    }
}

private fun iconFor(t: MarkupTool) =
    when (t) {
        MarkupTool.Pen -> LumaIcons.Pencil
        MarkupTool.Text -> EditorGlyphs.Text
        MarkupTool.Arrow -> EditorGlyphs.Arrow
        MarkupTool.Redact -> EditorGlyphs.Redact
        MarkupTool.Highlighter -> EditorGlyphs.Highlighter
    }

@Composable
private fun ColorRow(tools: MarkupTools) {
    val colors = LumaTheme.colors
    Row(
        Modifier.fillMaxWidth().semantics { selectableGroup() },
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (c in MarkupPalette) {
            val selected = tools.color == c
            Box(
                Modifier.size(48.dp)
                    .lumaClickable(shape = CircleShape, role = Role.RadioButton) { tools.color = c }
                    .semantics {
                        contentDescription = c.name
                        stateDescription = if (selected) "Selected" else "Not selected"
                    },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.size(if (selected) 34.dp else 28.dp)
                        .border(
                            if (selected) 2.dp else 1.dp,
                            if (selected) colors.accent else colors.outline,
                            CircleShape,
                        )
                        .padding(if (selected) 4.dp else 1.dp)
                        .background(Color(c.argb), CircleShape)
                )
            }
        }
    }
}

@Composable
private fun SelectionActions(session: EditorSession, tools: MarkupTools) {
    val selected = tools.selected?.takeIf { s -> session.markup.any { it === s } }
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(LumaTheme.spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selected != null) {
            LumaButton(
                text = "Delete",
                onClick = {
                    tools.selected = null
                    session.removeMarkup(selected)
                },
                style = LumaButtonStyle.Secondary,
                size = LumaButtonSize.Compact,
                leadingIcon = LumaIcons.Trash,
            )
            if (selected is MarkupNode.Text) {
                LumaButton(
                    text = "Edit text",
                    onClick = {
                        tools.textRequest =
                            TextRequest(
                                selected,
                                selected.cx * session.srcW,
                                selected.cy * session.srcH,
                                selected.rotation,
                                selected.mirror,
                            )
                    },
                    style = LumaButtonStyle.Secondary,
                    size = LumaButtonSize.Compact,
                    leadingIcon = LumaIcons.Pencil,
                )
            }
            Spacer(Modifier.weight(1f))
            LumaButton(
                text = "Done",
                onClick = { tools.selected = null },
                style = LumaButtonStyle.Text,
                size = LumaButtonSize.Compact,
            )
        } else {
            LumaText(
                when (tools.tool) {
                    MarkupTool.Text -> "Tap the photo to add text. Tap text to edit it."
                    MarkupTool.Redact -> "Drag over what to hide."
                    else -> "Draw on the photo. Tap a mark to select it."
                },
                style = LumaTheme.typography.caption,
                color = LumaTheme.colors.contentSecondary,
                modifier = Modifier.weight(1f),
            )
            LumaButton(
                text = "Clear all",
                onClick = {
                    tools.selected = null
                    session.clearMarkup()
                },
                style = LumaButtonStyle.Text,
                size = LumaButtonSize.Compact,
                enabled = session.markup.isNotEmpty(),
            )
        }
    }
}

/** Add or edit text. Text stays editable until export (it is stored as text, not pixels). */
@Composable
internal fun MarkupTextDialog(
    request: TextRequest,
    onApply: (String) -> Unit,
    onDelete: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    var text by rememberSaveable(request) { mutableStateOf(request.existing?.text.orEmpty()) }
    LumaDialog(
        title = if (request.existing == null) "Add text" else "Edit text",
        confirmLabel = if (request.existing == null) "Add" else "Done",
        onConfirm = { onApply(text) },
        onDismissRequest = onDismiss,
        details = {
            LumaTextField(
                value = text,
                onValueChange = { text = it.take(MarkupLimits.MaxTextLength) },
                label = "Text",
                singleLine = false,
                keyboardOptions =
                    KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            )
            if (onDelete != null) {
                Spacer(Modifier.height(8.dp))
                LumaButton(
                    text = "Remove text",
                    onClick = onDelete,
                    style = LumaButtonStyle.Text,
                    size = LumaButtonSize.Compact,
                    leadingIcon = LumaIcons.Trash,
                )
            }
        },
    )
}
