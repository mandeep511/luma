package app.luma.designsystem.foundation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Registers an agent action that has no visible control of its own.
 *
 * Use it for real product verbs that are gestures or hardware keys rather than buttons: the
 * viewer's next/previous photo, for example. The node is one invisible dp, so it never affects
 * layout, but it appears in `luma tree` with a stable id and calling it runs [onClick] exactly as
 * the gesture would.
 */
@Composable
fun AutomationAction(
    id: String,
    label: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Box(
        Modifier.size(1.dp)
            .lumaNode(id = id, label = label, role = "button", enabled = enabled, onClick = onClick)
    )
}
