package app.luma.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.luma.designsystem.foundation.LumaSurface
import app.luma.designsystem.theme.LumaTheme

/** Keep the system gesture area opaque while the actions stay safely above it. */
@Composable
fun LumaSelectionDock(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    LumaSurface(
        modifier = modifier.widthIn(max = 640.dp).fillMaxWidth(),
        shape = LumaTheme.shapes.sheet,
        color = LumaTheme.colors.surfaceRaised,
    ) {
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}
