package app.luma.feature.memories.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import app.luma.core.imageloading.ThumbnailPipeline
import app.luma.core.model.MemoryId
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaChildScaffold
import app.luma.designsystem.component.LumaIconButton
import app.luma.designsystem.component.LumaLinkButton
import app.luma.designsystem.component.LumaSnackbarHostState
import app.luma.designsystem.component.LumaSnackbarResult
import app.luma.designsystem.component.LumaStateKind
import app.luma.designsystem.component.LumaStateMaterial
import app.luma.designsystem.component.LumaStatePanel
import app.luma.designsystem.component.LumaStatePlacement
import app.luma.designsystem.component.LumaStatusLead
import app.luma.designsystem.component.LumaStatusLine
import app.luma.designsystem.component.lumaScrollIndicator
import app.luma.designsystem.icons.LumaIcons
import app.luma.feature.memories.state.MemoriesController
import app.luma.feature.memories.state.MemoriesPageState
import app.luma.feature.memories.state.MemoriesStateMapping
import app.luma.feature.memories.state.MemoryCardCopy
import kotlinx.coroutines.launch

internal const val MEMORIES_LIST_TAG = "memories-list"

/** A photographic lead and compact stories below it, drawn from the existing ranked feed. */
@Composable
internal fun MemoriesContent(
    controller: MemoriesController,
    thumbnails: ThumbnailPipeline,
    onBack: () -> Unit,
    onOpenStory: (MemoryId, FloatArray?) -> Unit,
    onOpenPerson: (MemoryId) -> Unit,
    onOpenAll: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenReminders: (Boolean) -> Unit = {},
    onOpenPeople: (() -> Unit)? = null,
    notice: Boolean = false,
) {
    val snackbar = remember { LumaSnackbarHostState() }
    val scope = rememberCoroutineScope()
    LaunchedEffect(controller) {
        controller.messages.collect { message ->
            val undo = message.undo
            val result = snackbar.show(message.text, if (undo != null) "Undo" else null)
            if (result == LumaSnackbarResult.ActionPerformed && undo != null) {
                scope.launch { undo() }
            }
        }
    }

    val state =
        MemoriesStateMapping.page(controller.feed, controller.materializing, controller.failed)
    var settings by remember { mutableStateOf(false) }
    var how by remember { mutableStateOf(false) }
    var sheetCard by remember { mutableStateOf<MemoryCardCopy?>(null) }
    var showNotice by rememberSaveable(notice) { mutableStateOf(notice) }

    LumaChildScaffold(
        title = "Memories",
        onBack = onBack,
        modifier = modifier,
        snackbar = snackbar,
        actions = {
            LumaIconButton(
                LumaIcons.MoreVert,
                contentDescription = "Memories settings",
                onClick = { settings = true },
            )
        },
        overlays = {
            MemorySettingsSheet(
                visible = settings,
                controller = controller,
                onDismiss = { settings = false },
                onHow = {
                    settings = false
                    how = true
                },
                onOpenReminders = onOpenReminders,
                onOpenPeople = onOpenPeople,
            )
            MemoryHowSheet(visible = how, onDismiss = { how = false })
            sheetCard?.let { card ->
                MemoryCardSheet(
                    card = card,
                    visible = true,
                    onDismiss = { sheetCard = null },
                    onHide = {
                        controller.dismiss(card.id)
                        sheetCard = null
                    },
                    onNotNow = {
                        controller.notNow(card.id)
                        sheetCard = null
                    },
                    onSettings = {
                        sheetCard = null
                        settings = true
                    },
                )
            }
        },
    ) {
        if (showNotice) {
            StateBody(
                kind = LumaStateKind.Empty,
                title = "This memory isn't here now.",
                body =
                    "It may have been hidden, or its photos moved. " +
                        "Other memories are in Memories.",
                primary = "Open Memories" to { showNotice = false },
                secondary = "Open All" to onOpenAll,
            )
        } else {
            when (state) {
                is MemoriesPageState.Loading -> LoadingBody(state.forDate)
                is MemoriesPageState.Ready ->
                    MemoryList(
                        cards = state.cards,
                        refreshing = state.refreshing,
                        thumbnails = thumbnails,
                        controller = controller,
                        onOpenStory = onOpenStory,
                        onOpenPerson = onOpenPerson,
                        onMore = { sheetCard = it },
                        onOpenAll = onOpenAll,
                    )
                MemoriesPageState.EmptyToday ->
                    StateBody(
                        kind = LumaStateKind.Empty,
                        title = "No memories yet",
                        body = "As your library grows, moments to revisit will appear here.",
                        primary = "Browse photos" to onOpenAll,
                        secondary = "Check again" to controller::refresh,
                    )
                MemoriesPageState.Disabled ->
                    StateBody(
                        kind = LumaStateKind.Empty,
                        title = "Memories are off",
                        body = "Choose which moments you'd like to see again.",
                        primary = "Memories settings" to { settings = true },
                        secondary = "Browse photos" to onOpenAll,
                    )
                MemoriesPageState.Failed ->
                    StateBody(
                        kind = LumaStateKind.Error,
                        title = "Gallery couldn't read your memories just now.",
                        body = "Your photos are unchanged. Dates and folders still work.",
                        primary = "Try again" to controller::refresh,
                        secondary = "How memories work" to { how = true },
                    )
            }
        }
    }
}

@Composable
private fun LoadingBody(forDate: String) {
    val text =
        remember(forDate) {
            AnnotatedString(
                if (forDate.isBlank()) "Looking through your photos."
                else "Looking through your photos for $forDate."
            )
        }
    LumaStatusLine(
        text = text,
        lead = LumaStatusLead.Indeterminate(),
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
    )
}

@Composable
private fun MemoryList(
    cards: kotlinx.collections.immutable.ImmutableList<MemoryCardCopy>,
    refreshing: Boolean,
    thumbnails: ThumbnailPipeline,
    controller: MemoriesController,
    onOpenStory: (MemoryId, FloatArray?) -> Unit,
    onOpenPerson: (MemoryId) -> Unit,
    onMore: (MemoryCardCopy) -> Unit,
    onOpenAll: () -> Unit,
) {
    val list = rememberLazyListState()
    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val columns = if (maxWidth >= 360.dp && fontScale <= 1.3f) 2 else 1
        LazyColumn(
            Modifier.fillMaxSize().lumaScrollIndicator(list).testTag(MEMORIES_LIST_TAG),
            state = list,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 48.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            if (refreshing) {
                item(key = "refreshing", contentType = 98) {
                    LumaStatusLine(
                        text = remember { AnnotatedString("Finding more moments") },
                        lead = LumaStatusLead.Indeterminate(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            cards.firstOrNull()?.let { first ->
                item(key = first.id.value, contentType = "lead") {
                    PageCard(
                        first,
                        thumbnails,
                        controller,
                        onOpenStory,
                        onOpenPerson,
                        onMore,
                        4f / 3f,
                    )
                }
            }
            items(
                cards.drop(1).chunked(columns),
                key = { row -> row.joinToString("|") { it.id.value } },
                contentType = { "stories-$columns" },
            ) { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    for (card in row) {
                        key(card.id) {
                            PageCard(
                                card,
                                thumbnails,
                                controller,
                                onOpenStory,
                                onOpenPerson,
                                onMore,
                                if (columns == 2) 1f else 3f / 2f,
                                Modifier.weight(1f),
                            )
                        }
                    }
                    if (row.size < columns) Spacer(Modifier.weight(1f))
                }
            }
            item(key = "browse", contentType = 99) {
                LumaLinkButton("Browse all photos", onClick = onOpenAll, quiet = true)
            }
        }
    }
}

@Composable
private fun PageCard(
    card: MemoryCardCopy,
    thumbnails: ThumbnailPipeline,
    controller: MemoriesController,
    onOpenStory: (MemoryId, FloatArray?) -> Unit,
    onOpenPerson: (MemoryId) -> Unit,
    onMore: (MemoryCardCopy) -> Unit,
    aspect: Float,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(card.id) { controller.impression(card.id) }
    MemoryCardView(
        copy = card,
        thumbnails = thumbnails,
        modifier = modifier,
        coverAspectRatio = aspect,
        onOpen = { rect ->
            if (card.type == app.luma.core.model.MemoryType.PersonOverYears) onOpenPerson(card.id)
            else
                onOpenStory(
                    card.id,
                    rect?.let { floatArrayOf(it.left, it.top, it.right, it.bottom) },
                )
        },
        onMore = { onMore(card) },
    )
}

@Composable
private fun StateBody(
    kind: LumaStateKind,
    title: String,
    body: String,
    primary: Pair<String, () -> Unit>,
    secondary: Pair<String, () -> Unit>? = null,
) {
    LumaStatePanel(
        kind = kind,
        title = title,
        body = body,
        material = LumaStateMaterial.None,
        placement = LumaStatePlacement.LowerStart,
        modifier = Modifier.fillMaxSize(),
        action = { LumaButton(primary.first, onClick = primary.second) },
        secondaryAction =
            secondary?.let { (label, action) -> { LumaLinkButton(label, onClick = action) } },
    )
}

/**
 * Compact reason line for the seeded kickers; kept here so tests can compare it without Compose.
 */
internal fun whyText(copy: MemoryCardCopy): String = copy.basis
