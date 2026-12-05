package app.luma.feature.diagnostics

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewModelScope
import androidx.navigation3.runtime.NavKey
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.telemetry.DiagnosticsHost
import app.luma.core.telemetry.UiContext
import app.luma.core.telemetry.catalog.UiScreen
import app.luma.designsystem.component.LumaBottomSheet
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonSize
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaTopAppBar
import app.luma.designsystem.component.lumaScrollIndicator
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.diagnostics.model.DiagTab
import app.luma.feature.diagnostics.model.RangeId
import app.luma.feature.diagnostics.state.DiagnosticsController
import app.luma.feature.diagnostics.state.DiagnosticsState
import app.luma.feature.diagnostics.ui.CaptionLeaf
import app.luma.feature.diagnostics.ui.DiagnosticsRibbon
import app.luma.feature.diagnostics.ui.DiagnosticsTabs
import app.luma.feature.diagnostics.ui.LiveDot
import app.luma.feature.diagnostics.ui.RangeChips
import app.luma.feature.diagnostics.ui.errorsTab
import app.luma.feature.diagnostics.ui.framesTab
import app.luma.feature.diagnostics.ui.mediaTab
import app.luma.feature.diagnostics.ui.mlTab
import app.luma.feature.diagnostics.ui.overviewTab
import app.luma.feature.diagnostics.ui.storageTab
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import dev.zacsweers.metrox.viewmodel.metroViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.serialization.Serializable

/** Entry: Settings, About, tap Version 7 times, Labs, Diagnostics (diagnostics.md section 2). */
@Serializable data object DiagnosticsRoute : NavKey

@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class)
class DiagnosticsViewModel(
    host: DiagnosticsHost,
    @Dispatcher(LumaDispatcher.IO) io: CoroutineDispatcher,
) : ViewModel() {
    val controller = DiagnosticsController(host, viewModelScope, io)
}

@Composable
fun DiagnosticsScreen(onBack: () -> Unit, viewModel: DiagnosticsViewModel = metroViewModel()) {
    DiagnosticsContent(viewModel.controller, onBack)
}

/** Stateless entry for screenshot tests: give it a controller over a fake host. */
@Composable
fun DiagnosticsContent(controller: DiagnosticsController, onBack: () -> Unit) {
    val state = controller.state
    val context = LocalContext.current

    // The one ticker runs only while resumed: a backgrounded app does zero updates (section 7).
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { controller.onResume() }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { controller.onPause() }
    DisposableEffect(Unit) {
        // Tag our own frames so they never pollute the product numbers.
        val previous = UiContext.packed
        UiContext.set(UiScreen.Diagnostics.ordinal, UiContext.mode)
        onDispose {
            controller.onPause()
            UiContext.packed = previous
        }
    }

    val listState = rememberLazyListState()
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }.collect { controller.scrolling = it }
    }

    val export =
        rememberLauncherForActivityResult(
            ActivityResultContracts.CreateDocument("application/octet-stream")
        ) { uri ->
            if (uri != null) {
                controller.export(uri.lastPathSegment ?: "bundle") {
                    context.contentResolver.openOutputStream(uri)
                }
            }
        }
    val tab = state.tab
    val onChangeLevel = remember(controller) { { controller.selectTab(DiagTab.Storage) } }

    Box(Modifier.fillMaxSize().background(LumaTheme.colors.canvas)) {
        Column(Modifier.fillMaxSize()) {
            LumaTopAppBar(title = "Diagnostics", onBack = onBack, actions = { TopBarStatus(state) })
            DiagnosticsRibbon(state, state.deadlineUs)
            DiagnosticsTabs(tab, controller::selectTab)
            if (tab != DiagTab.Storage)
                RangeChips(state.range, controller::selectRange, Modifier.padding(bottom = 4.dp))
            LazyColumn(
                state = listState,
                modifier =
                    Modifier.weight(1f)
                        .navigationBarsPadding()
                        .lumaScrollIndicator(listState),
            ) {
                when (tab) {
                    DiagTab.Overview -> overviewTab(state, onChangeLevel)
                    DiagTab.Frames -> framesTab(state, controller, onChangeLevel)
                    DiagTab.Media -> mediaTab(state)
                    DiagTab.Ml -> mlTab(state, controller)
                    DiagTab.Errors -> errorsTab(state, controller)
                    DiagTab.Storage ->
                        storageTab(state, controller) {
                            val stamp = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date())
                            export.launch("gallery-$stamp.lumatel")
                        }
                }
            }
        }
        CrashSheet(state, controller) { text ->
            context.startActivity(
                Intent.createChooser(
                    Intent(Intent.ACTION_SEND)
                        .setType("text/plain")
                        .putExtra(Intent.EXTRA_TEXT, text),
                    "Share report",
                )
            )
        }
    }
}

@Composable
private fun TopBarStatus(state: DiagnosticsState) {
    Row(Modifier.padding(end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        LiveDot(live = state.range == RangeId.Live)
        Spacer(Modifier.width(6.dp))
        CaptionLeaf(if (state.range == RangeId.Live) "Live" else state.range.label)
    }
}

@Composable
private fun CrashSheet(
    state: DiagnosticsState,
    controller: DiagnosticsController,
    onShare: (String) -> Unit,
) {
    val d = state.crashDetail
    LumaBottomSheet(
        visible = d != null,
        onDismissRequest = controller::closeCrash,
        title = d?.title,
    ) {
        if (d != null) {
            CaptionLeaf(d.meta)
            LumaText(
                d.text,
                style = LumaTheme.typography.caption,
                modifier = Modifier.padding(vertical = 12.dp),
            )
            LumaButton(
                "Share report",
                { onShare(d.title + "\n" + d.meta + "\n" + d.text) },
                style = LumaButtonStyle.Secondary,
                size = LumaButtonSize.Compact,
            )
        }
    }
}
