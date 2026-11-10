package app.luma.feature.wardrobe.ui

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import app.luma.designsystem.component.LumaScaffold
import app.luma.designsystem.component.LumaSnackbarHostState
import app.luma.designsystem.component.LumaTopAppBar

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
    LumaScaffold(
        modifier = modifier,
        topBar = {
            LumaTopAppBar(title = title, onBack = onBack, subtitle = subtitle, actions = actions)
        },
        bottomBar = bottomBar,
        snackbar = host,
        overlays = overlays,
    ) {
        Column(Modifier.fillMaxSize(), content = content)
    }
}
