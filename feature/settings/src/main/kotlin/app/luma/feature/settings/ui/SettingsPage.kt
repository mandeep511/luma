package app.luma.feature.settings.ui

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.luma.core.preferences.SettingDescriptor
import app.luma.core.preferences.SettingsPage
import app.luma.core.preferences.SettingsRegistry
import app.luma.core.preferences.SettingsSection
import app.luma.designsystem.component.LumaIconButton
import app.luma.designsystem.component.LumaScaffold
import app.luma.designsystem.component.lumaScrollIndicator
import app.luma.designsystem.foundation.LumaIcon
import app.luma.designsystem.foundation.LumaSurface
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.foundation.lumaClickable
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.settings.CustomRows
import app.luma.feature.settings.SettingsController
import app.luma.feature.settings.SettingsDestination
import app.luma.feature.settings.wardrobe.wardrobePageCollapsed
import kotlinx.coroutines.flow.map

/** One lazy-list item of a page. Keys are stable registry ids; content types are per kind. */
@Immutable
sealed class PageItem(val key: String, val contentType: Any) {
    class Header(val page: SettingsPage) : PageItem("header", "header")

    class Section(val title: String, k: String) : PageItem(k, "section")

    class More(val section: SettingsSection, val expanded: Boolean, val index: Int) :
        PageItem("more:$index", "more")

    class Row(val descriptor: SettingDescriptor) :
        PageItem(descriptor.id, CustomRows.contentType(descriptor))

    class Footnote(val text: String, k: String) : PageItem(k, "footnote")

    class Body(val page: SettingsPage) : PageItem("body:" + page.id, "body:" + page.id)
}

/**
 * [collapsed] keeps only the first section: AI previews off (the master switch), or no reference
 * photo yet (the empty state). It is a structural change, so this is the one place a page rebuilds.
 */
fun buildPageItems(
    page: SettingsPage,
    expanded: Set<Int>,
    collapsed: Boolean = false,
): List<PageItem> = buildList {
    add(PageItem.Header(page))
    if (CustomRows.pageBodies.containsKey(page.id)) add(PageItem.Body(page))
    page.sections.forEachIndexed { i, s ->
        if (collapsed && i > 0) return@forEachIndexed
        if (s.collapsible) {
            val open = i in expanded
            add(PageItem.More(s, open, i))
            if (!open) return@forEachIndexed
        } else if (s.title.isNotEmpty()) add(PageItem.Section(s.title, "section:$i"))
        s.keys.forEach { id -> SettingsRegistry.descriptor(id)?.let { add(PageItem.Row(it)) } }
        s.footnote?.let { add(PageItem.Footnote(it, "foot:$i")) }
    }
}

/** A child page: app bar, header, sections, return pill (section 2 frame). */
@Composable
fun SettingsChildPage(c: SettingsController, dest: SettingsDestination, onLeave: () -> Unit) {
    val page = SettingsRegistry.page(dest.pageId) ?: return
    var expanded by rememberSaveable(page.id) { mutableStateOf(setOf<Int>()) }
    // A deep link into a collapsed section opens it.
    val highlight = dest.highlight
    if (highlight != null) {
        val i = page.sections.indexOfFirst { it.collapsible && highlight in it.keys }
        if (i >= 0 && i !in expanded) expanded = expanded + i
    }
    val collapsed = wardrobePageCollapsed(page.id, c)
    val items = remember(page, expanded, collapsed) { buildPageItems(page, expanded, collapsed) }
    val listState = rememberLazyListState()
    var activeHighlight by remember(dest) { mutableStateOf<String?>(null) }

    LaunchedEffect(dest, items) {
        val target = dest.highlight ?: return@LaunchedEffect
        var index = items.indexOfFirst { it.key == target }
        // Hidden by a master switch: highlight the master row instead (docs section 11).
        if (index < 0 && collapsed) index = items.indexOfFirst { it is PageItem.Row }
        if (index < 0) return@LaunchedEffect
        listState.centreOn(index)
        activeHighlight = items[index].key
        c.consumeHighlight()
    }

    val title =
        remember(dest) { CustomRows.pageTitle(page, dest.arg, c) }.collectAsState(page.title)
    LumaScaffold(
        topBar = {
            SettingsAppBar(title = { title.value }, listState = listState, onBack = onLeave)
        }
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().lumaScrollIndicator(listState),
            contentPadding = PaddingValues(bottom = 96.dp),
        ) {
            items(items.size, key = { items[it].key }, contentType = { items[it].contentType }) { i
                ->
                when (val item = items[i]) {
                    is PageItem.Header -> PageHeader(item.page, title.value, c, dest)
                    is PageItem.Section -> SettingsSectionLabel(item.title)
                    is PageItem.More ->
                        MoreSectionHeader(item.section, item.expanded, c) {
                            expanded =
                                if (item.expanded) expanded - item.index else expanded + item.index
                        }
                    is PageItem.Row ->
                        Box(
                            Modifier.settingHighlight(activeHighlight == item.key) {
                                activeHighlight = null
                            }
                        ) {
                            CustomRows.Row(item.descriptor, c, dest.arg)
                        }
                    is PageItem.Footnote -> SettingsFootnote(item.text)
                    is PageItem.Body ->
                        CustomRows.pageBodies[item.page.id]?.invoke(item.page, c, dest.arg)
                }
            }
        }
        if (c.deepLinked && c.fromLabel != null && c.stack.size == 1) {
            ReturnPill(c.fromLabel, onLeave, Modifier.align(Alignment.BottomCenter))
        }
    }
}

/** Scrolls so item [index] is centred in the viewport. */
suspend fun LazyListState.centreOn(index: Int) {
    scrollToItem(index)
    val info = layoutInfo.visibleItemsInfo.firstOrNull { it.index == index } ?: return
    val viewport = layoutInfo.viewportEndOffset - layoutInfo.viewportStartOffset
    val delta = info.offset + info.size / 2 - viewport / 2
    scrollBy(delta.toFloat())
}

@Composable
private fun PageHeader(
    page: SettingsPage,
    title: String,
    c: SettingsController,
    dest: SettingsDestination,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        LumaText(
            title,
            Modifier.semantics { heading() },
            style = LumaTheme.typography.headline,
        )
        val path = remember(page.id) { SettingsRegistry.path(page.id).dropLast(1) }
        if (c.deepLinked && c.stack.size == 1 && path.isNotEmpty()) {
            Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                LumaText(
                    "In Settings",
                    style = LumaTheme.typography.caption,
                    color = LumaTheme.colors.contentSecondary,
                )
                path.forEach { p ->
                    LumaText(
                        " › ",
                        style = LumaTheme.typography.caption,
                        color = LumaTheme.colors.contentSecondary,
                    )
                    LumaText(
                        p.title,
                        Modifier.lumaClickable { c.replaceWithPath(p.id) },
                        style = LumaTheme.typography.caption,
                        color = LumaTheme.colors.accent,
                    )
                }
            }
        }
        page.lead?.let {
            LumaText(
                it,
                Modifier.padding(top = 8.dp).widthIn(max = 360.dp),
                style = LumaTheme.typography.body,
                color = LumaTheme.colors.contentSecondary,
            )
        }
    }
}

/** `LumaMoreSection` (TODO-move): "› Fine-tuning · 3 settings" with a change dot. */
@Composable
private fun MoreSectionHeader(
    section: SettingsSection,
    expanded: Boolean,
    c: SettingsController,
    onToggle: () -> Unit,
) {
    val changedIds = remember(section) { section.keys.toSet() }
    val changed =
        remember(section) { c.env.store.changed.map { set -> changedIds.any { it in set } } }
            .collectAsState(false)
    val accent = LumaTheme.colors.accent
    Row(
        Modifier.fillMaxWidth()
            .padding(top = 16.dp)
            .heightIn(min = 56.dp)
            .lumaClickable(
                onClickLabel = if (expanded) "Collapse" else "Expand",
                onClick = onToggle,
            )
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LumaIcon(
            LumaIcons.ChevronRight,
            null,
            Modifier.rotate(if (expanded) 90f else 0f),
            tint = LumaTheme.colors.contentSecondary,
        )
        LumaText(
            "${section.title} · ${section.keys.size} settings",
            Modifier.padding(start = 8.dp).drawBehind {
                if (changed.value)
                    drawCircle(
                        accent,
                        3.dp.toPx(),
                        Offset(size.width + 10.dp.toPx(), size.height / 2),
                    )
            },
            style = LumaTheme.typography.controlSmall,
            color = LumaTheme.colors.contentSecondary,
        )
    }
}

/** App bar: back, title fading in after 36dp of scroll, hairline (opacity only). */
@Composable
fun SettingsAppBar(title: () -> String, listState: LazyListState, onBack: () -> Unit) {
    val divider = LumaTheme.colors.divider
    val reveal by remember {
        derivedStateOf {
            if (listState.firstVisibleItemIndex > 0) 1f
            else (listState.firstVisibleItemScrollOffset / 96f).coerceIn(0f, 1f)
        }
    }
    LumaSurface(Modifier.fillMaxWidth(), color = LumaTheme.colors.canvas) {
        Row(
            Modifier.statusBarsPadding().height(56.dp).fillMaxWidth().drawBehind {
                drawLine(
                    divider,
                    Offset(0f, size.height),
                    Offset(size.width, size.height),
                    1.dp.toPx(),
                    alpha = reveal,
                )
            },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LumaIconButton(LumaIcons.ArrowBack, "Back", onBack)
            LumaText(
                title(),
                Modifier.graphicsLayer { alpha = reveal },
                style = LumaTheme.typography.title,
                maxLines = 1,
            )
        }
    }
}

/** `LumaReturnPill` (TODO-move): "‹ Back to {caller}", 24dp above the gesture area. */
@Composable
fun ReturnPill(caller: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    LumaSurface(
        modifier = modifier.navigationBarsPadding().padding(bottom = 24.dp),
        shape = LumaTheme.shapes.pill,
        color = LumaTheme.colors.surfaceRaised,
        onClick = onClick,
    ) {
        Row(
            Modifier.heightIn(min = 44.dp).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            LumaIcon(LumaIcons.ArrowBack, null, size = 18.dp)
            LumaText("Back to $caller", style = LumaTheme.typography.controlSmall)
        }
    }
}
