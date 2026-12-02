package app.luma.designsystem.foundation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import app.luma.core.common.automation.AutomationRegistry

/**
 * Makes one control addressable by a stable [id] for agents, UI tests and assistive technology.
 *
 * This is the single way a component joins the automation surface:
 * - [id] becomes the Compose test tag, which `testTagsAsResourceId` exposes to UiAutomator as
 *   `By.res(id)`, and which the in-app provider reports in its node tree.
 * - [label] is the human name an agent reads (pass it for icon-only controls; omit it when the
 *   visible text already names the control).
 * - [onClick] is the **production action** to run when an agent invokes the node. Passing it is what
 *   lets an agent act without coordinates, hit testing or animation waits. Omit it on
 *   non-interactive nodes.
 * - The latest window [Rect] is recorded so a client that only knows how to tap pixels still can;
 *   that is the fallback, never the primary path.
 *
 * Registration lives and dies with the composition. Cached root screens stay composed too, so the
 * registry tolerates duplicate ids and prefers the most recently placed visible instance.
 */
@Composable
fun Modifier.lumaNode(
    id: String,
    label: String? = null,
    role: String? = null,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
): Modifier {
    val node = remember(id) { AutomationRegistry.attach(id, label, role) }
    SideEffect {
        node.onClick = onClick
        node.enabled = enabled
    }
    DisposableEffect(node) { onDispose { AutomationRegistry.detach(node) } }
    val semanticRole =
        when (role) {
            "button" -> Role.Button
            "tab" -> Role.Tab
            "checkbox" -> Role.Checkbox
            "switch" -> Role.Switch
            "image" -> Role.Image
            else -> null
        }
    val base = testTag(id)
    val withRole = if (semanticRole == null) base else base.semantics { this.role = semanticRole }
    return withRole.onGloballyPositioned { coordinates ->
        val rect: Rect = coordinates.boundsInWindow()
        node.place(rect.left, rect.top, rect.right, rect.bottom)
    }
}
