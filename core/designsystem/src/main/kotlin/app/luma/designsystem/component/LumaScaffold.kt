package app.luma.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.luma.designsystem.theme.LumaTheme

/**
 * The single place screens compose their chrome and window insets.
 *
 * [topBar] is laid out *above* the content in a Column, so a bar can never cover the first row and
 * screens never add a magic top padding that has to track the status-bar inset. A bar that is
 * already inset-aware (`LumaTopAppBar` uses `WindowInsets.statusBars`) simply works. [bottomBar]
 * sits above the gesture/navigation bar; [snackbar] and [overlays] draw last, above both.
 *
 * Screens that deliberately draw edge-to-edge (viewer, editor) do not use this scaffold.
 */
@Composable
fun LumaScaffold(
    modifier: Modifier = Modifier,
    topBar: @Composable () -> Unit = {},
    bottomBar: (@Composable () -> Unit)? = null,
    snackbar: LumaSnackbarHostState? = null,
    overlays: @Composable BoxScope.() -> Unit = {},
    content: @Composable BoxScope.() -> Unit,
) {
    Box(modifier.fillMaxSize().background(LumaTheme.colors.canvas)) {
        Column(Modifier.fillMaxSize()) {
            topBar()
            Box(Modifier.weight(1f).fillMaxWidth()) { content() }
            if (bottomBar != null) {
                Box(
                    Modifier.fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(bottom = 8.dp)
                ) {
                    bottomBar()
                }
            }
        }
        if (snackbar != null) {
            LumaSnackbarHost(
                snackbar,
                Modifier.align(Alignment.BottomCenter)
                    // Union, not sum: the keyboard covers the navigation bar.
                    .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
                    .padding(bottom = if (bottomBar == null) 16.dp else 80.dp),
            )
        }
        overlays()
    }
}

/**
 * Child-task chrome: back arrow, editorial title, optional subtitle and quiet actions. The content
 * is placed below the bar by [LumaScaffold]; it never needs its own top padding.
 */
@Composable
fun LumaChildScaffold(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    backContentDescription: String = "Back",
    actions: @Composable RowScope.() -> Unit = {},
    bottomBar: (@Composable () -> Unit)? = null,
    snackbar: LumaSnackbarHostState? = null,
    overlays: @Composable BoxScope.() -> Unit = {},
    content: @Composable BoxScope.() -> Unit,
) {
    LumaScaffold(
        modifier = modifier,
        topBar = {
            LumaTopAppBar(
                title = title,
                onBack = onBack,
                subtitle = subtitle,
                backContentDescription = backContentDescription,
                actions = actions,
            )
        },
        bottomBar = bottomBar,
        snackbar = snackbar,
        overlays = overlays,
        content = content,
    )
}
