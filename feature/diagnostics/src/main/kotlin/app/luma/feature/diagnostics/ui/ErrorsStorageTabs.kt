package app.luma.feature.diagnostics.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.luma.core.telemetry.Level
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonSize
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaDialog
import app.luma.designsystem.component.LumaFilterChip
import app.luma.designsystem.component.LumaListRow
import app.luma.designsystem.component.LumaRadioCard
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.diagnostics.data.StorageBuilder
import app.luma.feature.diagnostics.model.CaptureUi
import app.luma.feature.diagnostics.model.ExportUi
import app.luma.feature.diagnostics.model.Gate
import app.luma.feature.diagnostics.model.MeterData
import app.luma.feature.diagnostics.state.DiagnosticsController
import app.luma.feature.diagnostics.state.DiagnosticsState

/** Errors tab (diagnostics.md section 4.5). */
internal fun LazyListScope.errorsTab(state: DiagnosticsState, controller: DiagnosticsController) {
    item(key = "er.process", contentType = "filters") { ProcessChips(state, controller) }
    section("er.exits", "Why the app stopped") { ExitsSlot(state) }
    section("er.crashes", "Crashes and ANRs") { CrashesSlot(state, controller) }
    section("er.table", "Errors and recoveries") { ErrorsSlot(state) }
}

@Composable
private fun ProcessChips(state: DiagnosticsState, controller: DiagnosticsController) {
    val p = state.errorProcess
    Row(
        Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        listOf("App and ML", "App", "ML process").forEachIndexed { i, l ->
            LumaFilterChip(l, p == i, { controller.setErrorProcess(i) })
        }
    }
}

@Composable
private fun ExitsSlot(state: DiagnosticsState) {
    val v = state.exits
    if (v.gate != Gate.Open) {
        LumaText(
            v.emptyText.ifEmpty { DiagCopy.NO_DATA },
            style = LumaTheme.typography.body,
            color = LumaTheme.colors.contentSecondary,
        )
        return
    }
    Column {
        v.rows.forEach { r ->
            Row(
                Modifier.fillMaxWidth().height(40.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LumaText(
                    r.label,
                    style = LumaTheme.typography.body,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                )
                MiniBars(r.series, r.unexpected)
                LumaText(
                    r.total,
                    style = LumaTheme.typography.bodyNumeric,
                    modifier = Modifier.padding(start = 12.dp),
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun CrashesSlot(state: DiagnosticsState, controller: DiagnosticsController) {
    val v = state.crashes
    if (v.gate != Gate.Open) {
        LumaText(
            "Nothing crashed in this range",
            style = LumaTheme.typography.body,
            color = LumaTheme.colors.contentSecondary,
        )
        return
    }
    Column {
        v.rows.forEach { r ->
            LumaListRow(
                title = r.title,
                supporting = "${r.kind}, ${r.process}",
                tertiary = r.whenText,
                showChevron = true,
                onClick = { controller.openCrash(r.id) },
            )
        }
    }
}

@Composable
private fun ErrorsSlot(state: DiagnosticsState) {
    val t = state.errors
    if (t.gate != Gate.Open) GateNotice(t.gate) else DataTable(t.table)
}

/** Storage and actions tab (diagnostics.md section 4.6). */
internal fun LazyListScope.storageTab(
    state: DiagnosticsState,
    controller: DiagnosticsController,
    onExport: () -> Unit,
) {
    section("st.disk", "Telemetry on disk") { DiskSlot(state) }
    section("st.other", "Everything else") { OtherSlot(state) }
    section("st.level", "Recording level") { LevelSlot(state, controller) }
    section("st.export", "Export bundle") { ExportSlot(state, onExport) }
    section("st.capture", "Capture trace") { CaptureSlot(state, controller) }
    section("st.exporter", "Exporter") {
        LumaText(
            "Not configured. Sending data needs the network module, and nothing is sent unless you set an endpoint.",
            style = LumaTheme.typography.body,
            color = LumaTheme.colors.contentSecondary,
        )
    }
    section("st.delete", "Delete telemetry") { DeleteSlot(state, controller) }
}

@Composable
private fun DiskSlot(state: DiagnosticsState) {
    val s = state.storage
    Column {
        Row(
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            HeroNumber(s.usedText)
            CaptionLeaf(s.capText)
        }
        MeterRow(
            MeterData("Used", s.usedText, s.ratio, tick = s.tick, note = "Cleanup starts at 7 MiB")
        )
        if (s.pausedNotice.isNotEmpty())
            LumaText(
                s.pausedNotice,
                style = LumaTheme.typography.body,
                color = LumaTheme.colors.contentSecondary,
            )
        Spacer(Modifier.height(8.dp))
        DataTable(s.tiers)
        if (state.deleted) CaptionLeaf("Telemetry was deleted")
    }
}

@Composable
private fun OtherSlot(state: DiagnosticsState) {
    DataTable(state.storage.others)
}

@Composable
private fun LevelSlot(state: DiagnosticsState, controller: DiagnosticsController) {
    val level = state.level
    var confirmOff by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        StorageBuilder.LevelDescriptions.forEach { (l, desc) ->
            LumaRadioCard(
                title = Level.name(l),
                selected = level == l,
                onClick = { if (l == Level.OFF) confirmOff = true else controller.setLevel(l) },
                supporting =
                    if (l == Level.DEBUG && state.storage.debugCountdown.isNotEmpty())
                        "$desc ${state.storage.debugCountdown}"
                    else desc,
            )
        }
    }
    if (confirmOff) {
        LumaDialog(
            title = "Turn recording off?",
            confirmLabel = "Turn off",
            onConfirm = {
                controller.setLevel(Level.OFF)
                confirmOff = false
            },
            onDismissRequest = { confirmOff = false },
            body = "Nothing new is recorded. Stored history stays readable until you delete it.",
        )
    }
}

@Composable
private fun ExportSlot(state: DiagnosticsState, onExport: () -> Unit) {
    Column {
        LumaButton(
            "Export bundle",
            onExport,
            style = LumaButtonStyle.Secondary,
            loading = state.export == ExportUi.Busy,
        )
        if (state.exportMessage.isNotEmpty() && state.export != ExportUi.Busy) {
            CaptionLeaf(state.exportMessage, Modifier.padding(top = 4.dp))
        }
    }
}

@Composable
private fun CaptureSlot(state: DiagnosticsState, controller: DiagnosticsController) {
    val c = state.capture
    val text =
        when (c) {
            CaptureUi.Unsupported -> "Needs Android 15 or newer."
            CaptureUi.Idle ->
                "Records a system trace for about 10 seconds. Use the app while it runs."
            CaptureUi.Busy -> "Capturing. Use the app now."
            CaptureUi.Done -> "Saved. ${state.captureCount} of 2 captures stored."
            CaptureUi.Failed -> "The capture failed. Try again."
            CaptureUi.LimitReached -> "Two traces are stored. They are deleted after 3 days."
        }
    Column {
        LumaButton(
            "Capture trace",
            { controller.requestCapture() },
            style = LumaButtonStyle.Secondary,
            enabled = c == CaptureUi.Idle || c == CaptureUi.Done || c == CaptureUi.Failed,
            loading = c == CaptureUi.Busy,
        )
        LumaText(
            text,
            style = LumaTheme.typography.body,
            color = LumaTheme.colors.contentSecondary,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

@Composable
private fun DeleteSlot(state: DiagnosticsState, controller: DiagnosticsController) {
    var confirm by remember { mutableStateOf(false) }
    LumaButton(
        "Delete telemetry",
        { confirm = true },
        style = LumaButtonStyle.Secondary,
        size = LumaButtonSize.Compact,
    )
    if (confirm) {
        LumaDialog(
            title = "Delete telemetry?",
            confirmLabel = "Delete",
            destructive = true,
            body =
                "This removes ${state.storage.usedText} of recorded history. Recording continues afterwards, and this cannot be undone.",
            onConfirm = {
                controller.deleteTelemetry()
                confirm = false
            },
            onDismissRequest = { confirm = false },
        )
    }
}
