package app.luma.feature.wardrobe.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.luma.designsystem.component.LumaSnackbarHost
import app.luma.designsystem.component.LumaSnackbarHostState
import app.luma.designsystem.component.LumaTopAppBar
import app.luma.designsystem.theme.LumaTheme

/**
 * Chrome shared by every wardrobe screen: a child task (back arrow, serif title, quiet actions, no
 * root dock), content, an optional bottom bar above the navigation bar, the snackbar for Undo and
 * notices, and [overlays] (sheets) drawn last so they sit above everything.
 */
@Composable
fun WardrobeScaffold(
    title: String,
    onBack: () -> Unit,
    messages: WardrobeMessages,
    onOpenSettings: (String) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    actions: @Composable RowScope.() -> Unit = {},
    bottomBar: (@Composable () -> Unit)? = null,
    overlays: @Composable BoxScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    val host = remember { LumaSnackbarHostState() }
    CollectMessages(messages, host, onOpenSettings)
    Box(modifier.fillMaxSize().background(LumaTheme.colors.canvas)) {
        Column(Modifier.fillMaxSize()) {
            LumaTopAppBar(title = title, onBack = onBack, subtitle = subtitle, actions = actions)
            Column(Modifier.weight(1f).fillMaxWidth(), content = content)
            if (bottomBar != null) {
                Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 8.dp)) {
                    bottomBar()
                }
            }
        }
        LumaSnackbarHost(
            host,
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 80.dp),
        )
        overlays()
    }
}
