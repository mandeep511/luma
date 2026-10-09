package app.luma.designsystem.catalog

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.luma.designsystem.theme.LumaFonts
import app.luma.designsystem.theme.LumaTheme

/**
 * Light and dark at font scale 1.0 and 1.3. Previews use platform fonts (layoutlib can't reach the
 * Play Services font provider), so judge type metrics on device.
 */
@Preview(name = "Light", widthDp = 360, showBackground = true, backgroundColor = 0xFFF6F2EB)
@Preview(
    name = "Dark",
    widthDp = 360,
    showBackground = true,
    backgroundColor = 0xFF12100D,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Preview(
    name = "Light 1.3x",
    widthDp = 360,
    fontScale = 1.3f,
    showBackground = true,
    backgroundColor = 0xFFF6F2EB,
)
@Preview(
    name = "Dark 1.3x",
    widthDp = 360,
    fontScale = 1.3f,
    showBackground = true,
    backgroundColor = 0xFF12100D,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
annotation class LumaPreviews

@Composable
internal fun PreviewFrame(content: @Composable ColumnScope.() -> Unit) {
    LumaTheme(fonts = LumaFonts.Bundled) {
        Column(
            Modifier.background(LumaTheme.colors.canvas).padding(vertical = 12.dp),
            content = content,
        )
    }
}

@LumaPreviews @Composable private fun ColorRolesPreview() = PreviewFrame { ColorRoles() }

@LumaPreviews @Composable private fun TypePreview() = PreviewFrame { TypeScale() }

@LumaPreviews @Composable private fun DockPreview() = PreviewFrame { DockSamples() }

@LumaPreviews @Composable private fun AppBarsPreview() = PreviewFrame { AppBarSamples() }

@LumaPreviews @Composable private fun ButtonsPreview() = PreviewFrame { ButtonSamples() }

@LumaPreviews @Composable private fun ChipsPreview() = PreviewFrame { ChipSamples() }

@LumaPreviews
@Composable
private fun SelectionControlsPreview() = PreviewFrame { SelectionControlSamples() }

@LumaPreviews @Composable private fun SlidersPreview() = PreviewFrame { SliderSamples() }

@LumaPreviews @Composable private fun FieldsPreview() = PreviewFrame { FieldSamples() }

@LumaPreviews @Composable private fun RowsPreview() = PreviewFrame { RowSamples() }

@LumaPreviews @Composable private fun CardsPreview() = PreviewFrame { CardSamples() }

@LumaPreviews @Composable private fun MediaTilesPreview() = PreviewFrame { MediaTileSamples() }

@LumaPreviews @Composable private fun DatesPreview() = PreviewFrame { DateSamples() }

@LumaPreviews @Composable private fun ProgressPreview() = PreviewFrame { ProgressSamples() }

@LumaPreviews @Composable private fun AiPreview() = PreviewFrame { AiSamples() }

@LumaPreviews @Composable private fun StatesPreview() = PreviewFrame { StateSamples() }

@LumaPreviews @Composable private fun OverlaysPreview() = PreviewFrame { OverlaySamples() }

@Preview(name = "Catalog", widthDp = 360, heightDp = 2400)
@Composable
private fun CatalogPreview() = DesignSystemCatalog(fonts = LumaFonts.Bundled)
