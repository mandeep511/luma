package app.luma.feature.editor.ui

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Paint
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import app.luma.designsystem.component.LumaSavedActions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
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
import app.luma.core.model.ExportFormat
import app.luma.core.model.ExportOptions
import app.luma.designsystem.component.LumaBottomSheet
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaDialog
import app.luma.designsystem.component.LumaLinearProgress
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
import app.luma.feature.editor.data.FrameSuggestion
import app.luma.feature.editor.export.ExportMath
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
    onWallpaper: () -> Unit,
    onDismiss: () -> Unit,
) {
    LumaBottomSheet(visible = visible, onDismissRequest = onDismiss, title = "More ratios") {
        val check: @Composable () -> Unit = { LumaIcon(LumaIcons.Check, "Selected") }
        LumaListRow(
            title = "3:2",
            supporting = "Classic 35mm and most cameras",
            leading = { LumaIcon(LumaIcons.Ratio32, null) },
            trailing = if (aspect.preset == RatioPreset.ThreeTwo) check else null,
            onClick = { onSelect(RatioPreset.ThreeTwo) },
        )
        LumaListRow(
            title = "16:9",
            supporting = "Widescreen, TV and video",
            leading = { LumaIcon(LumaIcons.Ratio169, null) },
            trailing = if (aspect.preset == RatioPreset.SixteenNine) check else null,
            onClick = { onSelect(RatioPreset.SixteenNine) },
        )
        LumaListRow(
            title = "Wallpaper",
            supporting = "This screen's shape, with the clock and icon areas shown",
            leading = { LumaIcon(LumaIcons.Phone, null) },
            trailing = if (aspect.wallpaper) check else null,
            onClick = onWallpaper,
        )
        LumaListRow(
            title = "Custom…",
            supporting =
                if (aspect.preset == RatioPreset.Custom && !aspect.wallpaper)
                    "Now ${aspectLabel(aspect)}"
                else "Any ratio, such as 5:4 for prints",
            leading = { LumaIcon(EditorGlyphs.Custom, null) },
            trailing =
                if (aspect.preset == RatioPreset.Custom && !aspect.wallpaper) check else null,
            onClick = onCustom,
        )
        Spacer(Modifier.height(8.dp))
    }
}

/** Two whole-number fields; Apply is enabled only for a sensible ratio (1..100 each, ≤ 10:1). */
@Composable
internal fun CustomRatioDialog(
    initial: AspectChoice,
    onApply: (Int, Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var w by rememberSaveable {
        mutableStateOf(maxOf(initial.customW, initial.customH).coerceAtMost(100).toString())
    }
    var h by rememberSaveable {
        mutableStateOf(minOf(initial.customW, initial.customH).coerceAtMost(100).toString())
    }
    val wi = w.toIntOrNull()
    val hi = h.toIntOrNull()
    val valid =
        wi != null &&
            hi != null &&
            wi in 1..100 &&
            hi in 1..100 &&
            maxOf(wi, hi) <= 10 * minOf(wi, hi)
    LumaDialog(
        title = "Custom ratio",
        confirmLabel = "Apply",
        onConfirm = { if (valid) onApply(wi!!, hi!!) },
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
                LumaText(
                    ":",
                    modifier = Modifier.padding(horizontal = 12.dp),
                    style = LumaTheme.typography.title,
                )
                LumaTextField(
                    value = h,
                    onValueChange = { h = it.filter(Char::isDigit).take(3) },
                    label = "Height",
                    modifier = Modifier.weight(1f),
                    error =
                        if (!valid && w.isNotEmpty() && h.isNotEmpty()) "Use 1–100, at most 10:1"
                        else null,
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
        onConfirm = { if (valid) onApply(value!!) },
        onDismissRequest = onDismiss,
        details = {
            LumaTextField(
                value = text,
                onValueChange = { s ->
                    text = s.filter { it.isDigit() || it == '.' || it == ',' || it == '-' }.take(6)
                },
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
                    "No suggestion would improve this frame. It stays as it is.",
                    color = LumaTheme.colors.contentSecondary,
                    modifier = Modifier.padding(vertical = 24.dp),
                )
            else -> {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    for (s in suggestions) {
                        Column(
                            Modifier.weight(1f)
                                .lumaClickable(shape = LumaTheme.shapes.card, role = Role.Button) {
                                    onApply(s)
                                }
                                .semantics { contentDescription = "${s.title}. ${s.reason}. Apply" }
                                .padding(4.dp)
                        ) {
                            SuggestionThumb(preview, srcW, srcH, s.geometry)
                            Spacer(Modifier.height(8.dp))
                            LumaText(
                                s.title,
                                style = LumaTheme.typography.controlSmall,
                                maxLines = 1,
                            )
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

/** The candidate rendered through the same transform the export uses (built once per size). */
@Composable
private fun SuggestionThumb(preview: Bitmap, srcW: Int, srcH: Int, g: Geometry) {
    val out = CropMath.outputSize(g, srcW, srcH)
    val shape = LumaTheme.shapes.image
    Box(
        Modifier.fillMaxWidth()
            .aspectRatio(out.width.toFloat() / out.height)
            .clip(shape)
            .border(1.dp, LumaTheme.colors.divider, shape)
            .drawWithCache {
                val a = Affine().postScale(srcW.toFloat() / preview.width)
                a.postConcat(
                    CropMath.orientedToOutput(g, srcW, srcH, size.width / out.width, Affine())
                )
                val values = FloatArray(9).also(a::toValues)
                val m = Matrix().apply { setValues(values) }
                val paint = Paint(Paint.FILTER_BITMAP_FLAG)
                onDrawBehind { drawIntoCanvas { it.nativeCanvas.drawBitmap(preview, m, paint) } }
            }
    )
}

private val FormatChoices = listOf(ExportFormat.Original, ExportFormat.Jpeg, ExportFormat.Png)
private val FormatLabels = listOf("Original", "JPEG", "PNG")
private val SizeChoices = listOf<Int?>(null, 4096, 2048)
private val SizeLabels = listOf("Full", "4096", "2048")
private val QualityChoices = listOf(95, 85, 75)
private val QualityLabels = listOf("High", "Standard", "Smaller")

/**
 * Export copy (spec: "Export copy creates interoperable pixels"): real output size, format, size,
 * quality, metadata policy and HDR keep-or-flatten, then progress with Cancel. Option state is
 * local to the sheet (saveable); [cap] is the view model's sizing so the readout is what export
 * writes.
 */
@Composable
internal fun ExportSheet(
    visible: Boolean,
    requested: IntSize2,
    sourceMime: String,
    hasHdr: Boolean,
    cap: (IntSize2, Int?, Boolean) -> IntSize2,
    destination: String,
    state: ExportUi,
    onExport: (ExportOptions) -> Unit,
    onCancelExport: () -> Unit,
    onOpenCopy: () -> Unit,
    onDismiss: () -> Unit,
    openError: String? = null,
) {
    var formatIndex by rememberSaveable { mutableIntStateOf(0) }
    var sizeIndex by rememberSaveable { mutableIntStateOf(0) }
    var qualityIndex by rememberSaveable { mutableIntStateOf(0) }
    var keepExif by rememberSaveable { mutableStateOf(true) }
    var removeLocation by rememberSaveable { mutableStateOf(false) }
    var keepHdr by rememberSaveable { mutableStateOf(true) }
    val resolved = ExportMath.resolveFormat(FormatChoices[formatIndex], sourceMime)
    val hdrKept = hasHdr && keepHdr && resolved.carriesHdr
    val capped = cap(requested, SizeChoices[sizeIndex], hdrKept)
    val options =
        ExportOptions(
            format = FormatChoices[formatIndex],
            quality = QualityChoices[qualityIndex],
            maxLongEdgePx = SizeChoices[sizeIndex],
            keepExif = keepExif,
            removeLocation = removeLocation,
            keepHdr = hasHdr && keepHdr,
        )
    LumaBottomSheet(
        visible = visible,
        onDismissRequest = onDismiss,
        title = if (state is ExportUi.Done) "Copy saved" else "Export copy",
    ) {
        if (state is ExportUi.Done) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                LumaText(
                    state.displayName,
                    color = LumaTheme.colors.contentSecondary,
                    modifier = Modifier.padding(top = 8.dp, bottom = 16.dp),
                )
                if (openError != null) {
                    LumaText(
                        openError,
                        color = LumaTheme.colors.error,
                        modifier = Modifier.padding(bottom = 12.dp),
                    )
                }
                if (state.uri.isNotEmpty()) {
                    LumaSavedActions(android.net.Uri.parse(state.uri), "image/*", "Open copy", onOpenCopy)
                    Spacer(Modifier.height(8.dp))
                }
                LumaButton(
                    "Keep editing",
                    onClick = onDismiss,
                    style = LumaButtonStyle.Text,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            return@LumaBottomSheet
        }
        if (state is ExportUi.Running) {
            LumaText(
                "${state.stage}…",
                style = LumaTheme.typography.body,
                color = LumaTheme.colors.contentSecondary,
            )
            Spacer(Modifier.height(16.dp))
            LumaLinearProgress(
                progress = { state.fraction },
                contentDescription = "Exporting, ${(state.fraction * 100).roundToInt()} percent",
            )
            LumaText(
                "Your original stays unchanged.",
                color = LumaTheme.colors.contentSecondary,
                modifier = Modifier.padding(vertical = 16.dp),
            )
            LumaButton(
                "Cancel export",
                onClick = onCancelExport,
                style = LumaButtonStyle.Secondary,
                modifier = Modifier.fillMaxWidth(),
            )
            return@LumaBottomSheet
        }
        LumaText(
            "Makes a new image other apps can open. The original and your edit stay as they are.",
            color = LumaTheme.colors.contentSecondary,
        )
        Spacer(Modifier.height(12.dp))
        val memoryCut = capped != ExportMath.capLongEdge(requested, SizeChoices[sizeIndex])
        LumaListRow(
            title =
                "${formatPx(capped.width)} × ${formatPx(capped.height)} px · ${resolved.name.uppercase()}",
            supporting =
                when {
                    memoryCut -> "Reduced to fit this device's memory"
                    capped == requested -> "${megapixels(capped)} · full resolution of your crop"
                    else -> megapixels(capped)
                },
            leading = { LumaIcon(LumaIcons.Crop, null) },
        )
        LumaListRow(
            title = "Saved to $destination",
            supporting = "Next to the original when that folder allows it",
            leading = { LumaIcon(LumaIcons.Folder, null) },
        )
        Spacer(Modifier.height(8.dp))
        LumaSegmentedControl(
            FormatLabels,
            formatIndex,
            { formatIndex = it },
            Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        LumaSegmentedControl(SizeLabels, sizeIndex, { sizeIndex = it }, Modifier.fillMaxWidth())
        if (resolved.lossy) {
            Spacer(Modifier.height(8.dp))
            LumaSegmentedControl(
                QualityLabels,
                qualityIndex,
                { qualityIndex = it },
                Modifier.fillMaxWidth(),
            )
        }
        Spacer(Modifier.height(8.dp))
        LumaSwitchRow(
            title = "Keep photo details",
            supporting =
                if (keepExif) "Date, camera and settings are copied"
                else "The copy has no metadata",
            checked = keepExif,
            onCheckedChange = { keepExif = it },
        )
        LumaSwitchRow(
            title = "Remove location",
            supporting =
                if (removeLocation || !keepExif) "The copy has no location"
                else "The copy keeps where it was taken",
            checked = removeLocation || !keepExif,
            enabled = keepExif,
            onCheckedChange = { removeLocation = it },
        )
        if (hasHdr) {
            LumaSwitchRow(
                title = "Keep HDR",
                supporting =
                    when {
                        !resolved.carriesHdr ->
                            "${resolved.name.uppercase()} can't hold HDR; the copy is flattened"
                        keepHdr -> "Bright highlights stay bright on HDR screens"
                        else -> "Flattened to a standard image"
                    },
                checked = keepHdr && resolved.carriesHdr,
                enabled = resolved.carriesHdr,
                onCheckedChange = { keepHdr = it },
            )
        }
        Spacer(Modifier.height(16.dp))
        when (state) {
            is ExportUi.Failed -> {
                LumaText(
                    state.reason,
                    color = LumaTheme.colors.error,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                LumaButton(
                    "Try again",
                    onClick = { onExport(options) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            else ->
                LumaButton(
                    "Export copy",
                    onClick = { onExport(options) },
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
