package app.luma.feature.editor.ui

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Paint
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.luma.designsystem.component.LumaBottomSheet
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaDialog
import app.luma.designsystem.component.LumaListRow
import app.luma.designsystem.component.LumaSegmentedControl
import app.luma.designsystem.component.LumaSwitchRow
import app.luma.designsystem.component.LumaTextField
import app.luma.designsystem.foundation.LumaIcon
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.foundation.lumaClickable
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.editor.ExportUi
import app.luma.feature.editor.data.ExportFormat
import app.luma.feature.editor.data.FrameSuggestion
import app.luma.feature.editor.recipe.Affine
import app.luma.feature.editor.recipe.AspectChoice
import app.luma.feature.editor.recipe.CropMath
import app.luma.feature.editor.recipe.Geometry
import app.luma.feature.editor.recipe.IntSize2
import app.luma.feature.editor.recipe.RatioPreset
import kotlin.math.roundToInt

@Composable
internal fun MoreRatiosSheet(
    visible: Boolean,
    aspect: AspectChoice,
    onSelect: (RatioPreset) -> Unit,
    onCustom: () -> Unit,
    onDismiss: () -> Unit,
) {
    LumaBottomSheet(visible = visible, onDismissRequest = onDismiss, title = "More ratios") {
        val check: @Composable () -> Unit = { LumaIcon(LumaIcons.Check, "Selected") }
        LumaListRow(
            title = "3:2",
            supporting = "Classic 35mm and most cameras",
            leading = { LumaIcon(EditorGlyphs.Ratio32, null) },
            trailing = if (aspect.preset == RatioPreset.ThreeTwo) check else null,
            onClick = { onSelect(RatioPreset.ThreeTwo) },
        )
        LumaListRow(
            title = "16:9",
            supporting = "Widescreen, TV and video",
            leading = { LumaIcon(EditorGlyphs.Ratio169, null) },
            trailing = if (aspect.preset == RatioPreset.SixteenNine) check else null,
            onClick = { onSelect(RatioPreset.SixteenNine) },
        )
        LumaListRow(
            title = "Custom…",
            supporting =
                if (aspect.preset == RatioPreset.Custom) "Now ${aspectLabel(aspect)}"
                else "Any ratio, such as 5:4 for prints",
            leading = { LumaIcon(EditorGlyphs.Custom, null) },
            trailing = if (aspect.preset == RatioPreset.Custom) check else null,
            onClick = onCustom,
        )
        Spacer(Modifier.height(8.dp))
    }
}

/** Two whole-number fields; Apply is enabled only for a sensible ratio (1..100 each, ≤ 10:1). */
@Composable
internal fun CustomRatioDialog(initial: AspectChoice, onApply: (Int, Int) -> Unit, onDismiss: () -> Unit) {
    var w by rememberSaveable { mutableStateOf(maxOf(initial.customW, initial.customH).toString()) }
    var h by rememberSaveable { mutableStateOf(minOf(initial.customW, initial.customH).toString()) }
    val wi = w.toIntOrNull()
    val hi = h.toIntOrNull()
    val valid =
        wi != null && hi != null && wi in 1..100 && hi in 1..100 && maxOf(wi, hi) <= 10 * minOf(wi, hi)
    LumaDialog(
        title = "Custom ratio",
        confirmLabel = "Apply",
        onConfirm = { if (valid) onApply(wi, hi) },
        onDismissRequest = onDismiss,
        body = "Width to height. The swap button turns it to portrait.",
        details = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LumaTextField(
                    value = w,
                    onValueChange = { w = it.filter(Char::isDigit).take(3) },
                    label = "Width",
                    modifier = Modifier.weight(1f),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                LumaText(":", modifier = Modifier.padding(horizontal = 12.dp), style = LumaTheme.typography.title)
                LumaTextField(
                    value = h,
                    onValueChange = { h = it.filter(Char::isDigit).take(3) },
                    label = "Height",
                    modifier = Modifier.weight(1f),
                    error = if (!valid && w.isNotEmpty() && h.isNotEmpty()) "Use 1–100, at most 10:1" else null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
            }
        },
    )
}

/** Numeric straighten entry (spec: "Tapping an angle permits numeric entry"). */
@Composable
internal fun StraightenDialog(current: Float, onApply: (Float) -> Unit, onDismiss: () -> Unit) {
    var text by rememberSaveable { mutableStateOf(((current * 10).roundToInt() / 10f).toString()) }
    val value = text.replace(',', '.').toFloatOrNull()
    val valid = value != null && value in -CropMath.MaxStraighten..CropMath.MaxStraighten
    LumaDialog(
        title = "Straighten",
        confirmLabel = "Apply",
        onConfirm = { if (valid) onApply(value) },
        onDismissRequest = onDismiss,
        details = {
            LumaTextField(
                value = text,
                onValueChange = { s -> text = s.filter { it.isDigit() || it == '.' || it == ',' || it == '-' }.take(6) },
                label = "Degrees",
                helper = "From −45° to 45°. Positive turns the photo clockwise.",
                error = if (!valid && text.isNotEmpty()) "Enter a value from −45 to 45" else null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            )
        },
    )
}

@Composable
internal fun SuggestFrameSheet(
    visible: Boolean,
    suggestions: List<FrameSuggestion>?,
    preview: Bitmap,
    srcW: Int,
    srcH: Int,
    onApply: (FrameSuggestion) -> Unit,
    onDismiss: () -> Unit,
) {
    LumaBottomSheet(visible = visible, onDismissRequest = onDismiss, title = "Suggest frame") {
        when {
            suggestions == null ->
                LumaText(
                    "Looking at the photo…",
                    color = LumaTheme.colors.contentSecondary,
                    modifier = Modifier.padding(vertical = 24.dp),
                )
            suggestions.isEmpty() ->
                LumaText(
                    "No confident suggestion for this photo. Your frame stays as it is.",
                    color = LumaTheme.colors.contentSecondary,
                    modifier = Modifier.padding(vertical = 24.dp),
                )
            else -> {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    for (s in suggestions) {
                        Column(
                            Modifier.weight(1f)
                                .lumaClickable(shape = LumaTheme.shapes.card, role = Role.Button) { onApply(s) }
                                .semantics { contentDescription = "${s.title}. ${s.reason}. Apply" }
                                .padding(4.dp)
                        ) {
                            SuggestionThumb(preview, srcW, srcH, s.geometry)
                            Spacer(Modifier.height(8.dp))
                            LumaText(s.title, style = LumaTheme.typography.controlSmall, maxLines = 1)
                            LumaText(
                                s.reason,
                                style = LumaTheme.typography.caption,
                                color = LumaTheme.colors.contentSecondary,
                                maxLines = 2,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                LumaText(
                    "Tap one to apply. Undo returns your exact frame.",
                    style = LumaTheme.typography.caption,
                    color = LumaTheme.colors.contentSecondary,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

/** The candidate rendered through the same transform the export uses. */
@Composable
private fun SuggestionThumb(preview: Bitmap, srcW: Int, srcH: Int, g: Geometry) {
    val out = CropMath.outputSize(g, srcW, srcH)
    val shape = LumaTheme.shapes.image
    androidx.compose.foundation.layout.Box(
        Modifier.fillMaxWidth()
            .aspectRatio(out.width.toFloat() / out.height, matchHeightConstraintsFirst = false)
            .clip(shape)
            .border(1.dp, LumaTheme.colors.divider, shape)
            .drawWithCache {
                val a = Affine().postScale(srcW.toFloat() / preview.width)
                a.postConcat(CropMath.orientedToOutput(g, srcW, srcH, size.width / out.width, Affine()))
                val values = FloatArray(9).also(a::toValues)
                val m = Matrix().apply { setValues(values) }
                val paint = Paint(Paint.FILTER_BITMAP_FLAG)
                onDrawBehind { drawIntoCanvas { it.nativeCanvas.drawBitmap(preview, m, paint) } }
            }
    )
}

@Composable
internal fun ExportSheet(
    visible: Boolean,
    requested: IntSize2,
    capped: IntSize2,
    destination: String,
    state: ExportUi,
    onExport: (ExportFormat, Boolean) -> Unit,
    onCancelExport: () -> Unit,
    onDismiss: () -> Unit,
) {
    var formatIndex by rememberSaveable { mutableStateOf(0) }
    var keepLocation by rememberSaveable { mutableStateOf(true) }
    val formats = remember { ExportFormat.entries.toList() }
    LumaBottomSheet(visible = visible, onDismissRequest = onDismiss, title = "Export copy") {
        LumaText(
            "Makes a new image other apps can open. The original and your edit stay as they are.",
            color = LumaTheme.colors.contentSecondary,
        )
        Spacer(Modifier.height(16.dp))
        LumaListRow(
            title = "${formatPx(capped.width)} × ${formatPx(capped.height)} px",
            supporting =
                when {
                    capped != requested -> "Reduced from ${formatPx(requested.width)} × ${formatPx(requested.height)} to fit this device's memory"
                    else -> "${megapixels(capped)} · full resolution of your crop"
                },
            leading = { LumaIcon(LumaIcons.Crop, null) },
        )
        LumaListRow(
            title = "Saved to $destination",
            supporting = "Next to the original",
            leading = { LumaIcon(LumaIcons.Folder, null) },
        )
        Spacer(Modifier.height(8.dp))
        LumaSegmentedControl(
            labels = formats.map { it.label },
            selectedIndex = formatIndex,
            onSelect = { formatIndex = it },
        )
        Spacer(Modifier.height(8.dp))
        LumaSwitchRow(
            title = "Keep location",
            supporting = if (keepLocation) "The copy keeps where the photo was taken" else "Location is removed from the copy only",
            checked = keepLocation,
            onCheckedChange = { keepLocation = it },
        )
        Spacer(Modifier.height(16.dp))
        when (state) {
            is ExportUi.Running -> {
                LumaText(
                    "${state.stage}…",
                    style = LumaTheme.typography.body,
                    color = LumaTheme.colors.contentSecondary,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                Row {
                    LumaButton("Cancel", onClick = onCancelExport, style = app.luma.designsystem.component.LumaButtonStyle.Secondary)
                    Spacer(Modifier.width(12.dp))
                    LumaButton("Exporting", onClick = {}, loading = true, modifier = Modifier.weight(1f))
                }
            }
            is ExportUi.Failed -> {
                LumaText(state.reason, color = LumaTheme.colors.error, modifier = Modifier.padding(bottom = 8.dp))
                LumaButton("Try again", onClick = { onExport(formats[formatIndex], keepLocation) }, modifier = Modifier.fillMaxWidth())
            }
            else ->
                LumaButton(
                    "Export copy",
                    onClick = { onExport(formats[formatIndex], keepLocation) },
                    leadingIcon = EditorGlyphs.Export,
                    modifier = Modifier.fillMaxWidth(),
                )
        }
        Spacer(Modifier.height(8.dp))
    }
}

internal fun formatPx(v: Int): String = "%,d".format(v)

internal fun megapixels(s: IntSize2): String {
    val mp = s.pixels / 1_000_000f
    return if (mp >= 10f) "${mp.roundToInt()} MP" else "${(mp * 10).roundToInt() / 10f} MP"
}
