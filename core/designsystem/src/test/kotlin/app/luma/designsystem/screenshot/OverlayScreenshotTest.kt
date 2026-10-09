package app.luma.designsystem.screenshot

import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import app.luma.designsystem.component.LumaBottomSheet
import app.luma.designsystem.component.LumaDialog
import app.luma.designsystem.component.LumaDialogDetailRow
import app.luma.designsystem.component.LumaListRow
import app.luma.designsystem.component.LumaRootHeader
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Sheet, dialog and a predictive-back pose, full phone frame. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = PHONE)
class OverlayScreenshotTest {

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun bottomSheet() {
        val snap = Snapshotter(rule)
        for ((dark, theme) in Themes) {
            snap.shot("states/bottom_sheet_$theme", dark) { SheetScreen() }
        }
    }

    @Test
    fun bottomSheetPredictiveBackMidGesture() {
        val snap = Snapshotter(rule)
        snap.shot("states/bottom_sheet_back_60pct_light") {
            SheetScreen()
            BackGesture(rule.activity, progress = 0.6f)
        }
    }

    @Test
    fun dialog() {
        val snap = Snapshotter(rule)
        for ((dark, theme) in Themes) {
            snap.screen("states/dialog_$theme", dark) {
                Box(Modifier.fillMaxSize().background(LumaTheme.colors.canvas)) {
                    Column(Modifier.statusBarsPadding()) {
                        LumaRootHeader(title = "All", subtitle = "12,584 photos")
                        PhotoBackdrop(rows = 4)
                    }
                }
                LumaDialog(
                    title = "Move 1 copy to trash?",
                    body = "Downloads copy moves to trash. Camera copy stays.",
                    icon = LumaIcons.Trash,
                    destructive = true,
                    confirmLabel = "Move copy",
                    onConfirm = {},
                    onDismissRequest = {},
                    details = {
                        LumaDialogDetailRow("Keep · Camera · Internal", LumaIcons.Folder)
                        LumaDialogDetailRow(
                            "Trash · Downloads · Internal",
                            LumaIcons.Trash,
                            destructive = true,
                        )
                    },
                )
            }
        }
    }
}

/** Starts a back gesture once composed and holds it at [progress] (no release). */
@Composable
private fun BackGesture(activity: ComponentActivity, progress: Float) {
    androidx.compose.runtime.LaunchedEffect(Unit) {
        val d = activity.onBackPressedDispatcher
        d.dispatchOnBackStarted(BackEventCompat(0f, 1200f, 0f, BackEventCompat.EDGE_LEFT))
        d.dispatchOnBackProgressed(
            BackEventCompat(240f, 1200f, progress, BackEventCompat.EDGE_LEFT)
        )
    }
}

@Composable
internal fun SheetScreen(onDismiss: () -> Unit = {}) {
    var visible by remember { mutableStateOf(true) }
    Box(Modifier.fillMaxWidth().height(915.dp)) {
        Column(Modifier.statusBarsPadding()) {
            LumaRootHeader(title = "All", subtitle = "12,584 photos")
            PhotoBackdrop(rows = 5)
        }
        LumaBottomSheet(
            visible = visible,
            onDismissRequest = {
                visible = false
                onDismiss()
            },
            title = "Organize 3 photos",
        ) {
            LumaListRow(
                "Add to collection",
                supporting = "Keep photos where they are",
                showChevron = true,
                onClick = {},
            )
            LumaListRow(
                "Move to folder",
                supporting = "Change their storage location",
                showChevron = true,
                onClick = {},
            )
            LumaListRow(
                "Copy to folder",
                supporting = "Keep the original here too",
                showChevron = true,
                onClick = {},
            )
        }
    }
}
