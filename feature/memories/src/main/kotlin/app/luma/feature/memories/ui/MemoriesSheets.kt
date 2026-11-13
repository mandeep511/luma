package app.luma.feature.memories.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.luma.designsystem.component.LumaBottomSheet
import app.luma.designsystem.component.LumaDialog
import app.luma.designsystem.component.LumaDivider
import app.luma.designsystem.component.LumaIconWell
import app.luma.designsystem.component.LumaLinkButton
import app.luma.designsystem.component.LumaListRow
import app.luma.designsystem.component.LumaSwitchRow
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.memories.state.MemoriesController
import app.luma.feature.memories.state.MemoriesReminderSettings
import app.luma.feature.memories.state.MemoryCardCopy
import app.luma.feature.memories.state.MemoryCopy
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/** The card sheet: reason, the two dismissals, and the door to the full settings. */
@Composable
internal fun MemoryCardSheet(
    card: MemoryCardCopy,
    visible: Boolean,
    onDismiss: () -> Unit,
    onHide: () -> Unit,
    onNotNow: () -> Unit,
    onSettings: () -> Unit,
) {
    LumaBottomSheet(visible = visible, onDismissRequest = onDismiss, title = "More actions") {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)
        ) {
            LumaListRow(
                title = "Why this",
                supporting = whyText(card),
                leading = { LumaIconWell(LumaIcons.Info, size = 40.dp) },
            )
            LumaListRow(
                title = "Hide this memory",
                supporting = "It won't appear again. The photos stay in All.",
                leading = { LumaIconWell(LumaIcons.Close, size = 40.dp) },
                onClick = onHide,
            )
            LumaListRow(
                title = "Not now",
                supporting = "Hide this for a while",
                leading = { LumaIconWell(LumaIcons.Clock, size = 40.dp) },
                onClick = onNotNow,
            )
            LumaDivider(inset = 16.dp)
            LumaListRow(
                title = "Memories settings",
                supporting = "What appears, hidden dates and history",
                leading = { LumaIconWell(LumaIcons.Settings, size = 40.dp) },
                onClick = onSettings,
                showChevron = true,
            )
        }
    }
}

/** Settings › Library › Memories, in the page until the room exists. */
@Composable
internal fun MemorySettingsSheet(
    visible: Boolean,
    controller: MemoriesController,
    onDismiss: () -> Unit,
    onHow: () -> Unit,
    onOpenReminders: (Boolean) -> Unit,
    onOpenPeople: (() -> Unit)?,
) {
    var clearing by remember { mutableStateOf(false) }
    LumaBottomSheet(visible = visible, onDismissRequest = onDismiss, title = "Memories") {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)
        ) {
            LumaText(
                "Memories are built on this phone from your photos' dates. Nothing is uploaded.",
                style = LumaTheme.typography.body,
                color = LumaTheme.colors.contentSecondary,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
            LumaSwitchRow(
                title = "Show on All",
                supporting = "One line above your photos when there's a memory from today.",
                checked = controller.showOnAll,
                onCheckedChange = controller::setShowOnAllEnabled,
            )
            SectionTitle("What appears")
            for (type in MemoryCopy.settingsTypes) {
                LumaSwitchRow(
                    title = MemoryCopy.typeLabel(type),
                    checked = controller.policy.isTypeEnabled(type),
                    onCheckedChange = { enabled -> controller.setTypeEnabled(type, enabled) },
                )
            }
            LumaText(
                "People memories need face grouping turned on. Without it, date memories still work.",
                style = LumaTheme.typography.body,
                color = LumaTheme.colors.contentSecondary,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
            if (onOpenPeople != null) {
                LumaListRow(
                    title = "Hidden people",
                    supporting = "Opens People. One list for both.",
                    leading = { LumaIconWell(LumaIcons.People, size = 40.dp) },
                    onClick = onOpenPeople,
                    showChevron = true,
                )
            }
            SectionTitle("Reminders")
            ReminderSwitch(onOpenReminders = onOpenReminders)
            SectionTitle("Hidden")
            LumaText(
                "Hidden dates. Memories skip photos taken in these ranges.",
                style = LumaTheme.typography.body,
                color = LumaTheme.colors.contentSecondary,
                modifier = Modifier.padding(horizontal = 20.dp),
            )
            val ranges = controller.policy.hiddenRanges
            if (ranges.isEmpty()) {
                LumaText(
                    "No hidden dates.",
                    style = LumaTheme.typography.body,
                    color = LumaTheme.colors.contentSecondary,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )
            } else {
                for (range in ranges) {
                    LumaListRow(
                        title = MemoryCopy.hiddenRange(range.startDay, range.endDay),
                        supporting = "Photos in this range stay in All.",
                        trailing = {
                            LumaLinkButton(
                                "Show",
                                onClick = { controller.unhideDateRange(range.id) },
                            )
                        },
                    )
                }
            }
            SectionTitle("History")
            LumaListRow(
                title = "Clear what you've seen",
                supporting = "Memories will open from the start again. Photos aren't changed.",
                leading = { LumaIconWell(LumaIcons.Undo, size = 40.dp) },
                onClick = { clearing = true },
                showChevron = true,
            )
            LumaListRow(
                title = "How memories work",
                supporting = "Dates, places, people and what is never included.",
                leading = { LumaIconWell(LumaIcons.Info, size = 40.dp) },
                onClick = onHow,
                showChevron = true,
            )
        }
    }
    if (clearing) {
        LumaDialog(
            title = "Clear what you've seen?",
            body = "Memories will open from the start again. Photos aren't changed.",
            confirmLabel = "Clear",
            dismissLabel = "Cancel",
            onConfirm = {
                clearing = false
                controller.clearSeen()
            },
            onDismissRequest = { clearing = false },
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Spacer(Modifier.height(20.dp))
    LumaText(
        text,
        style = LumaTheme.typography.section,
        modifier = Modifier.padding(horizontal = 20.dp).semantics { heading() },
    )
    Spacer(Modifier.height(8.dp))
}

/** The short honest explanation, reachable from every empty state and from settings. */
@Composable
internal fun MemoryHowSheet(visible: Boolean, onDismiss: () -> Unit) {
    LumaBottomSheet(visible = visible, onDismissRequest = onDismiss, title = "How memories work") {
        Column(
            Modifier.fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            body(
                "On this day uses the date each photo was taken. A file's changed date never " +
                    "moves it."
            )
            body("29 February matches 29 February only. There is no 28 February substitution.")
            body(
                "Photos with no capture date, in Trash, or in an excluded or locked source never " +
                    "appear. Hidden dates and hidden people are applied before a card exists."
            )
            body(
                "People memories need face grouping turned on and a name you gave. Without it, " +
                    "date memories still work."
            )
            body(
                "A memory cools down after it appears, so the same one does not greet you twice " +
                    "in a week. Hiding it or choosing Not now keeps it away longer."
            )
            body(
                "Nothing is uploaded. There are no reminders, no video and no music in this " +
                    "version."
            )
        }
    }
}

@Composable
private fun ReminderSwitch(onOpenReminders: (Boolean) -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val settings = remember(context) { MemoriesReminderSettings(context.applicationContext) }
    var enabled by remember { mutableStateOf(false) }
    var denied by remember { mutableStateOf(false) }
    LaunchedEffect(settings) { settings.enabled.collect { enabled = it } }
    val launcher =
        androidx.activity.compose.rememberLauncherForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
        ) { granted ->
            if (granted) {
                scope.launch {
                    settings.setEnabled(true)
                    enabled = true
                    onOpenReminders(true)
                }
            } else {
                denied = true
            }
        }
    fun enable() {
        val needsPermission =
            android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
                context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
                    android.content.pm.PackageManager.PERMISSION_GRANTED
        if (needsPermission) {
            launcher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        } else {
            scope.launch {
                settings.setEnabled(true)
                enabled = true
                onOpenReminders(true)
            }
        }
    }
    LumaSwitchRow(
        title = "A quiet reminder",
        supporting =
            if (denied) "Notifications are off in Android settings."
            else "One memory a week, at most. It never makes a sound.",
        checked = enabled,
        onCheckedChange = { next ->
            if (next) enable()
            else {
                scope.launch {
                    settings.setEnabled(false)
                    enabled = false
                    onOpenReminders(false)
                }
            }
        },
    )
    LumaText(
        "Never before 9am or after 8pm. The lock screen only says \"A memory from 2019\".",
        style = LumaTheme.typography.caption,
        color = LumaTheme.colors.contentSecondary,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
    )
}

@Composable
private fun body(text: String) {
    LumaText(text, style = LumaTheme.typography.body, color = LumaTheme.colors.content)
}
