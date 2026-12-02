package app.luma.feature.settings.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.luma.core.common.automation.AutomationTag
import app.luma.core.preferences.SettingKeys
import app.luma.core.preferences.SettingsPage
import app.luma.core.preferences.SettingsRegistry
import app.luma.designsystem.component.LumaFilterChip
import app.luma.designsystem.component.LumaLinkButton
import app.luma.designsystem.component.LumaSearchField
import app.luma.designsystem.component.LumaSwitch
import app.luma.designsystem.component.lumaScrollIndicator
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.foundation.lumaClickable
import app.luma.designsystem.foundation.lumaNode
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.settings.SettingsController
import app.luma.feature.settings.SettingsCopy
import app.luma.feature.settings.ai.openAppNotificationSettings
import app.luma.feature.settings.ai.rememberNotificationPermission
import app.luma.feature.settings.search.SearchResult
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.flow.stateIn

@OptIn(FlowPreview::class)
private fun statusSentences(c: SettingsController): StateFlow<Pair<String, String>> =
    combine(
            c.observe(SettingKeys.AiUnderstandEnabled),
            c.env.facts.indexing.sample(250.milliseconds),
            c.observe(SettingKeys.AiChargingOnly),
            c.observe(SettingKeys.AiBatteryFloor),
        ) { on, idx, chargingOnly, floor ->
            SettingsCopy.statusSentence(on, idx, chargingOnly, floor)
        }
        .stateIn(
            c.scope,
            SharingStarted.WhileSubscribed(),
            SettingsCopy.statusSentence(
                c.observe(SettingKeys.AiUnderstandEnabled).value,
                c.env.facts.indexing.value,
                c.observe(SettingKeys.AiChargingOnly).value,
                c.observe(SettingKeys.AiBatteryFloor).value,
            ),
        )

fun roomIcon(icon: String?): ImageVector =
    when (icon) {
        "appearance" -> LumaIcons.Adjust
        "library" -> LumaIcons.Collection
        "editing" -> LumaIcons.Crop
        "ai" -> LumaIcons.Sparkle
        "wardrobe" -> LumaIcons.Hanger
        "privacy" -> LumaIcons.Lock
        else -> LumaIcons.Info
    }

private val EmptyChips = listOf("battery", "dark", "location", "API key", "storage")

/** Root: title, search, status sentence, action links, six rooms plus About (section 1.3). */
@Composable
fun RootPage(c: SettingsController, onLeave: () -> Unit) {
    val search = c.search
    val results by search.results.collectAsState()
    val searching = search.query.isNotBlank()
    val listState = rememberLazyListState()
    // This page is edge-to-edge; the title item pads itself, the viewport does not.
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    LazyColumn(
        Modifier.fillMaxSize().lumaScrollIndicator(listState, insetStart = statusTop + 12.dp),
        state = listState,
        contentPadding = PaddingValues(bottom = 96.dp),
    ) {
        item(key = "title", contentType = "title") {
            Column(Modifier.statusBarsPadding().padding(top = 36.dp, start = 16.dp, end = 16.dp)) {
                LumaText("Settings", style = LumaTheme.typography.display)
                Spacer(Modifier.height(16.dp))
            }
        }
        item(key = "search", contentType = "search") {
            LumaSearchField(
                value = search.query,
                onValueChange = { search.query = it },
                placeholder = "Search settings",
                onBack = onLeave,
                automationTag = AutomationTag.SETTINGS_SEARCH,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        if (searching) {
            if (results.isEmpty()) {
                item(key = "empty", contentType = "empty") {
                    SearchEmpty(search.query) { search.query = it }
                }
            } else {
                items(
                    results,
                    key = { it.key },
                    contentType = { if (it.isSwitch) "result-switch" else "result" },
                ) {
                    SearchResultRow(it, c)
                }
            }
        } else {
            item(key = "status", contentType = "status") { StatusSentence(c) }
            item(key = "links", contentType = "links") { StatusLinks(c) }
            items(SettingsRegistry.rooms, key = { it.id }, contentType = { "room" }) { room ->
                if (room.id == "about") Spacer(Modifier.height(16.dp))
                RoomRow(room, c)
            }
            item(key = "version", contentType = "version") {
                LumaText(
                    "Gallery ${c.env.facts.versionName}",
                    Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
                    style = LumaTheme.typography.caption,
                    color = LumaTheme.colors.contentSecondary,
                )
            }
        }
    }
}

@OptIn(FlowPreview::class)
@Composable
private fun StatusSentence(c: SettingsController) {
    val content = LumaTheme.colors.content
    val secondary = LumaTheme.colors.contentSecondary
    // 4 Hz is plenty for a sentence; whole-photo counts are already coarse.
    val sentence by remember(c) { statusSentences(c) }.collectAsStateWithLifecycle()
    val text =
        remember(sentence, content) {
            buildAnnotatedString {
                withStyle(SpanStyle(color = content)) { append(sentence.first) }
                withStyle(SpanStyle(color = secondary)) { append(sentence.second) }
            }
        }
    BasicText(
        text,
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 24.dp).semantics {
            liveRegion = LiveRegionMode.Polite
        },
        style = LumaTheme.typography.section,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StatusLinks(c: SettingsController) {
    val changed by c.env.store.changed.collectAsState()
    val waiting by remember {
        combine(
            c.env.facts.indexing,
            c.observe(SettingKeys.AiUnderstandEnabled),
            c.observe(SettingKeys.AiChargingOnly),
        ) { i, on, only ->
            on &&
                i.left > 0 &&
                (i.waitReason == app.luma.core.model.WaitReason.BatteryLow ||
                    (i.waitReason == app.luma.core.model.WaitReason.Charger &&
                        only &&
                        i.firstPassDone))
        }
    }
        .collectAsState(false)
    val chargingOnly by c.state(SettingKeys.AiChargingOnly)
    val nearLimit by remember {
        combine(c.env.facts.spentCents, c.observe(SettingKeys.GenMonthlyCap)) { spent, cap ->
            spent != null && cap != null && cap > 0 && spent * 10 >= cap * 8
        }
    }
        .collectAsState(false)
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        if (changed.isNotEmpty()) {
            val n = changed.size
            LumaLinkButton(
                "$n setting${if (n == 1) "" else "s"} changed from default",
                { c.open("changed") },
            )
        }
        if (waiting)
            LumaLinkButton(
                if (chargingOnly) "Change Only while charging" else "Change when it works",
                { c.openSetting(if (chargingOnly) "ai.charging_only" else "ai.battery_floor") },
            )
        if (nearLimit)
            LumaLinkButton("Close to your preview limit", { c.openSetting("gen.monthly_cap") })
    }
}

@Composable
private fun RoomRow(room: SettingsPage, c: SettingsController) {
    val summary = remember(room.id) { SettingsCopy.roomSummary(room.id, c) }.collectAsState(null)
    val changed = remember(room.id) { c.pageChanged(room.id) }.collectAsState()
    SettingRow(
        label = room.title,
        modifier =
            Modifier.lumaNode(
                id = AutomationTag.settingsRoom(room.id),
                label = room.title,
                role = "button",
                onClick = { c.open(room.id) },
            ),
        subtitle = summary,
        changed = changed,
        leadingIcon = roomIcon(room.icon),
        onClick = { c.open(room.id) },
    )
}

@Composable
private fun SearchResultRow(r: SearchResult, c: SettingsController) {
    val accent = LumaTheme.colors.accent
    val label =
        remember(r, accent) {
            buildAnnotatedString {
                append(r.label)
                r.highlights.forEach {
                    if (it.last < r.label.length) {
                        addStyle(
                            SpanStyle(color = accent, textDecoration = TextDecoration.Underline),
                            it.first,
                            it.last + 1,
                        )
                    }
                }
            }
        }
    val d = r.descriptor
    val open = { if (d != null) c.openSetting(d.id) else r.page?.let { c.open(it.id) } }
    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = 72.dp)
            .lumaClickable(onClick = { open() })
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            if (r.path.isNotEmpty()) {
                LumaText(
                    r.path,
                    style = LumaTheme.typography.caption,
                    color = LumaTheme.colors.contentSecondary,
                )
            }
            LumaText(label, style = LumaTheme.typography.controlRegular)
            if (d != null) ResultValue(r, c)
        }
        if (d != null && r.isSwitch) {
            val key = d.keyFor<Boolean>(null)
            if (key != null) {
                val checked = c.state(key)
                Spacer(Modifier.width(16.dp))
                if (key.id == SettingKeys.AiUnderstandEnabled.id)
                    UnderstandSwitch(key, checked.value, c)
                else LumaSwitch(checked.value, { c.set(key, it) })
            }
        }
    }
}

/**
 * "Understand my photos" is the moment the app may outlive the screen, so it is the right place to
 * ask for notification permission once (design/notifications.md §2). Declining still enables
 * understanding; only away-from-app progress is unavailable, and the snackbar links to Android.
 */
@Composable
private fun UnderstandSwitch(
    key: app.luma.core.preferences.SettingKey<Boolean>,
    checked: Boolean,
    c: SettingsController,
) {
    val context = LocalContext.current
    val askNotifications = rememberNotificationPermission()
    LumaSwitch(
        checked,
        onCheckedChange = { next ->
            if (!next) {
                c.set(key, false)
            } else {
                askNotifications { allowed ->
                    c.set(key, true)
                    if (!allowed)
                        c.message(
                            "Photo understanding is on. Notifications are off, so background " +
                                "progress stays in the app.",
                            actionLabel = "Settings",
                            onAction = { openAppNotificationSettings(context) },
                        )
                }
            }
        },
    )
}

@Composable
private fun ResultValue(r: SearchResult, c: SettingsController) {
    val d = r.descriptor ?: return
    val sub = c.subtitleState(d, null)
    val text = sub?.value ?: d.subtitle ?: return
    LumaText(
        text,
        style = LumaTheme.typography.body,
        color = LumaTheme.colors.contentSecondary,
        maxLines = 2,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SearchEmpty(query: String, onPick: (String) -> Unit) {
    Column(Modifier.padding(16.dp)) {
        LumaText("No setting matches “$query”", style = LumaTheme.typography.title)
        LumaText(
            "Try a simpler word, like one of these.",
            Modifier.padding(top = 4.dp, bottom = 12.dp),
            style = LumaTheme.typography.body,
            color = LumaTheme.colors.contentSecondary,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            EmptyChips.forEach {
                LumaFilterChip(it, selected = false, onSelectedChange = { _ -> onPick(it) })
            }
        }
    }
}
