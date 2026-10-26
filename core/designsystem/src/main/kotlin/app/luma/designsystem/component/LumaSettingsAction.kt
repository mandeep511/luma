package app.luma.designsystem.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.luma.designsystem.R
import app.luma.designsystem.icons.LumaIcons

/** Quiet root utility with the standard 48dp target and an explicit accessible name. */
@Composable
fun LumaSettingsAction(onClick: () -> Unit) {
    LumaIconButton(LumaIcons.Settings, stringResource(R.string.luma_settings), onClick)
}
