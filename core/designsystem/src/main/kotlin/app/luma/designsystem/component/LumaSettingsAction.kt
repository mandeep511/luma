package app.luma.designsystem.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.luma.core.common.automation.AutomationTag
import app.luma.designsystem.R
import app.luma.designsystem.foundation.lumaNode
import app.luma.designsystem.icons.LumaIcons

/** Quiet root utility with the standard 48dp target and an explicit accessible name. */
@Composable
fun LumaSettingsAction(onClick: () -> Unit) {
    LumaIconButton(
        icon = LumaIcons.Settings,
        contentDescription = stringResource(R.string.luma_settings),
        onClick = onClick,
        modifier =
            Modifier.lumaNode(
                id = AutomationTag.HEADER_SETTINGS,
                label = stringResource(R.string.luma_settings),
                role = "button",
                onClick = onClick,
            ),
    )
}
