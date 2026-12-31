package app.luma.feature.search.explore

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.luma.core.imageloading.ThumbnailPipeline
import app.luma.core.imageloading.compose.ThumbnailPainter
import app.luma.core.imageloading.compose.thumbnail
import app.luma.core.model.ExploreSpace
import app.luma.core.model.ExploreSpaceKind
import app.luma.core.model.MediaId
import app.luma.core.model.PersonId
import app.luma.designsystem.component.LumaBottomSheet
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaIconButton
import app.luma.designsystem.component.LumaIconWell
import app.luma.designsystem.component.LumaImage
import app.luma.designsystem.component.LumaLinkButton
import app.luma.designsystem.component.LumaListRow
import app.luma.designsystem.component.LumaPersonAvatar
import app.luma.designsystem.component.LumaRootBar
import app.luma.designsystem.component.LumaRootScaffold
import app.luma.designsystem.component.LumaSettingsAction
import app.luma.designsystem.component.LumaSpaceCard
import app.luma.designsystem.component.LumaStateKind
import app.luma.designsystem.component.LumaStatePanel
import app.luma.designsystem.component.LumaStatePlacement
import app.luma.designsystem.component.LumaStatusLead
import app.luma.designsystem.component.LumaStatusLine
import app.luma.designsystem.component.LumaSwitchRow
import app.luma.designsystem.component.RootPaging
import app.luma.designsystem.component.lumaScrollIndicator
import app.luma.designsystem.foundation.LumaSurface
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.search.R
import app.luma.feature.search.data.PreviewRef
import app.luma.feature.search.ui.SEARCH_STATE_MATERIAL
import app.luma.feature.search.ui.rememberCountFormat

internal const val EXPLORE_LIST_TAG = "explore-spaces"
private const val ADD_KEY = "add-space"
private const val HEADER_KEY = "header"
private const val MEMORIES_KEY = "memories-space"

/**
 * Explore root (spec screen 05, mock 05): the serif "Explore" title with Edit, the user's pinned
 * spaces (People, Wardrobe, Documents, Collections, ...), then "Add a space". Spaces that are
 * unconfigured or unavailable are not listed, so this never becomes a dashboard of empty cards.
 *
 * Rows are keyed by space id with constant content types; pinning, reordering and removal move
 * rows. Previews bind thumbnails in draw (cell-sized decode), so a cover landing redraws one image.
 */
@Composable
internal fun ExploreContent(
    controller: ExploreController,
    thumbnails: ThumbnailPipeline,
    onOpenSpace: (ExploreSpace) -> Unit,
    modifier: Modifier = Modifier,
    dock: @Composable () -> Unit = {},
    onSetupSpace: (ExploreSpaceKind) -> Unit = {},
    onOpenSettings: (() -> Unit)? = null,
    onOpenSearch: (() -> Unit)? = null,
    /**
     * A tap on the active Explore tab: animate the list to the top (unless a sheet/Edit owns it).
     */
    reselectToken: Long = 0L,
    onReselectHandled: () -> Unit = {},
    /** The host's All / Folders / Explore swipe; null on non-root hosts. */
    paging: RootPaging? = null,
    /** The host's page-level Memories entry; Explore never imports the feature module. */
    memoriesEntry: (@Composable () -> Unit)? = null,
) {
    val side = Modifier.padding(horizontal = LumaTheme.spacing.screenMargin)
    val list = rememberLazyListState()
    val editing = controller.editing
    val rows = controller.rows
    // Edit mode and a sheet own the surface: reselect and the root swipe are inert there.
    val blocked = editing || controller.addSheetOpen || controller.explaining != null
    LaunchedEffect(reselectToken) {
        if (reselectToken == 0L) return@LaunchedEffect
        if (!blocked && rows.isNotEmpty()) list.animateScrollToItem(0)
        onReselectHandled()
    }
    // Root chrome (dock, its clearance, safe horizontal/bottom insets) comes from the central
    // scaffold; Explore used to read WindowInsets.navigationBars itself.
    LumaRootScaffold(
        modifier = modifier,
        dock = dock,
        swipe = paging?.swipe(enabled = !blocked, scrolling = list.isScrollInProgress),
        overlays = {
            SpacesSheet(controller, onSetupSpace, onOpenSpace)
            PlacesSheet(controller, onOpenSearch)
        },
    ) { insets ->
        // Bottom inset lets the final row scroll above the dock (spec screen 05).
        val padding = remember(insets) { PaddingValues(bottom = insets.contentBottom + 8.dp) }
        if (!controller.loaded) {
            // The first catalog answer can take a beat on a cold start. Say what is happening
            // instead of drawing a header over an empty surface; no fake cards, no spinner-only
            // screen.
            Column(Modifier.fillMaxSize()) {
                ExploreHeader(controller, editing = false, onOpenSettings)
                LumaStatePanel(
                    kind = LumaStateKind.Partial,
                    title = stringResource(R.string.explore_loading_title),
                    body = stringResource(R.string.explore_loading_body),
                    modifier = Modifier.weight(1f).padding(padding),
                    material = SEARCH_STATE_MATERIAL,
                    placement = LumaStatePlacement.LowerStart,
                    action = {
                        LumaStatusLine(
                            text =
                                AnnotatedString(stringResource(R.string.explore_loading_working)),
                            lead = LumaStatusLead.Indeterminate(),
                        )
                    },
                )
            }
        } else if (rows.isEmpty() && memoriesEntry == null) {
            Column(Modifier.fillMaxSize()) {
                ExploreHeader(controller, editing, onOpenSettings)
                LumaStatePanel(
                    kind = LumaStateKind.Empty,
                    title = stringResource(R.string.explore_empty_title),
                    body = stringResource(R.string.explore_empty_body),
                    modifier = Modifier.weight(1f).padding(padding),
                    // Copy only: four blank cover frames read as loading cards on a device.
                    material = SEARCH_STATE_MATERIAL,
                    placement = LumaStatePlacement.LowerStart,
                    action = {
                        LumaButton(
                            stringResource(R.string.explore_add_space),
                            onClick = { controller.addSheetOpen = true },
                            leadingIcon = LumaIcons.Plus,
                        )
                    },
                )
            }
        } else {
            LazyColumn(
                Modifier.fillMaxSize()
                    .lumaScrollIndicator(
                        state = list,
                        labelAt = { index ->
                            when (val row = rows.getOrNull(index - 1)) {
                                is ExploreRow.Full -> row.space.title
                                is ExploreRow.Twin -> row.first.title
                                null -> null
                            }
                        },
                        insetStart = insets.statusBar + 12.dp,
                        insetEnd = padding.calculateBottomPadding().coerceAtLeast(12.dp),
                    )
                    .testTag(EXPLORE_LIST_TAG),
                state = list,
                contentPadding = padding,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(key = HEADER_KEY, contentType = ExploreRow.TYPE_HEADER) {
                    ExploreHeader(controller, editing, onOpenSettings)
                }
                items(rows, key = { it.key }, contentType = { rowType(it) }) { row ->
                    when (row) {
                        is ExploreRow.Full ->
                            SpaceCard(
                                row.space,
                                controller,
                                thumbnails,
                                onOpenSpace,
                                editing,
                                wide = true,
                                modifier = side,
                            )
                        is ExploreRow.Twin ->
                            Row(side, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                SpaceCard(
                                    row.first,
                                    controller,
                                    thumbnails,
                                    onOpenSpace,
                                    editing,
                                    wide = false,
                                    modifier = Modifier.weight(1f),
                                )
                                val second = row.second
                                if (second != null)
                                    SpaceCard(
                                        second,
                                        controller,
                                        thumbnails,
                                        onOpenSpace,
                                        editing,
                                        wide = false,
                                        modifier = Modifier.weight(1f),
                                    )
                                else Spacer(Modifier.weight(1f))
                            }
                    }
                }
                if (memoriesEntry != null) {
                    item(key = MEMORIES_KEY, contentType = ExploreRow.TYPE_MEMORIES) {
                        memoriesEntry()
                    }
                }
                item(key = ADD_KEY, contentType = ExploreRow.TYPE_ADD) {
                    AddSpaceRow(side, onClick = { controller.addSheetOpen = true })
                }
            }
        }
    }
}

private fun rowType(row: ExploreRow): Int =
    if (row is ExploreRow.Full) ExploreRow.TYPE_FULL else ExploreRow.TYPE_TWIN

@Composable
private fun ExploreHeader(
    controller: ExploreController,
    editing: Boolean,
    onOpenSettings: (() -> Unit)?,
) {
    LumaRootBar(
        actions = {
            if (!editing) onOpenSettings?.let { LumaSettingsAction(it) }
            LumaLinkButton(
                stringResource(if (editing) R.string.explore_done else R.string.explore_edit),
                onClick = controller::toggleEditing,
            )
        },
    )
}

/**
 * One space. People and Wardrobe show their own previews (avatars, item row); the rest show a 2 × 2
 * preview. In edit mode the card gains pin and move controls and stops opening; what appears on
 * Explore is decided once, in the Spaces sheet.
 */
@Composable
private fun SpaceCard(
    space: ExploreSpace,
    controller: ExploreController,
    thumbnails: ThumbnailPipeline,
    onOpenSpace: (ExploreSpace) -> Unit,
    editing: Boolean,
    wide: Boolean,
    modifier: Modifier = Modifier,
) {
    val onClick =
        remember(space, onOpenSpace, editing, controller) {
            {
                if (!editing) {
                    if (spaceTap(space.kind) == SpaceTap.ExplainPlaces) controller.explain(space)
                    else onOpenSpace(space)
                }
            }
        }
    val grouping = controller.peopleGrouping
    LumaSpaceCard(
        title = space.title,
        onClick = onClick,
        modifier = modifier,
        caption =
            when {
                space.kind != ExploreSpaceKind.People -> space.subtitle
                grouping.regrouping -> peopleRegroupingCaption(grouping)
                else -> null
            },
        // "See all" implies a browse view; Places explains instead of pretending to open one.
        seeAllLabel =
            if (editing || space.kind == ExploreSpaceKind.Places) null
            else stringResource(R.string.explore_see_all),
    ) {
        when (space.kind) {
            ExploreSpaceKind.People -> PeoplePreview(space, controller, thumbnails)
            ExploreSpaceKind.Wardrobe ->
                RowPreview(space.previewMediaIds.take(3), controller, thumbnails)
            else -> GridPreview(space.previewMediaIds, controller, thumbnails, if (wide) 4 else 2)
        }
        if (editing) EditControls(space, controller)
    }
}

@Composable
private fun PeoplePreview(
    space: ExploreSpace,
    controller: ExploreController,
    thumbnails: ThumbnailPipeline,
) {
    val people = controller.peopleById
    val refs = controller.refs
    val unnamed = stringResource(R.string.explore_person_unnamed)
    val formatter = rememberCountFormat()
    val avatar = avatarSize()
    val sizePx = with(LocalDensity.current) { avatar.roundToPx() }
    // A rebuild keeps the last groups visible; a quiet fade marks them as the earlier preview.
    val previewAlpha = if (controller.peopleGrouping.regrouping) 0.68f else 1f
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp).graphicsLayer { alpha = previewAlpha },
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        for (id in space.previewPeople.take(3)) {
            val person = people[id]
            val cover = person?.coverMediaId?.let { refs[it] }
            val count = person?.photoCount ?: 0
            PersonPreview(
                id = id,
                name = person?.name ?: unnamed,
                caption =
                    pluralStringResource(R.plurals.explore_photos, count, formatter.format(count)),
                cover = cover,
                thumbnails = thumbnails,
                size = avatar,
                sizePx = sizePx,
            )
        }
    }
}

/** One calm caption; the count is the real learned-face count, omitted when none is reported. */
@Composable
private fun peopleRegroupingCaption(grouping: ExplorePeopleGrouping): String {
    val formatter = rememberCountFormat()
    val faces = grouping.faces
    return if (faces == null) {
        stringResource(R.string.explore_people_regrouping_caption)
    } else {
        pluralStringResource(
            R.plurals.explore_people_regrouping_faces,
            faces,
            formatter.format(faces),
        )
    }
}

@Composable
private fun PersonPreview(
    id: PersonId,
    name: String,
    caption: String,
    cover: PreviewRef?,
    thumbnails: ThumbnailPipeline,
    size: Dp,
    sizePx: Int,
) {
    val painter = remember(id) { ThumbnailPainter() }
    LumaPersonAvatar(
        name = name,
        cover = painter,
        caption = caption,
        size = size,
        modifier = Modifier.thumbnailOf(cover, painter, thumbnails, sizePx),
    )
}

/** Three avatars across the card with even gaps (mock 05: about 96dp on a 412dp phone). */
@Composable
private fun avatarSize(): Dp {
    val width = LocalConfiguration.current.screenWidthDp.dp
    return ((width - 32.dp - 32.dp - 24.dp) / 3).coerceIn(64.dp, 120.dp)
}

@Composable
private fun RowPreview(
    ids: List<MediaId>,
    controller: ExploreController,
    thumbnails: ThumbnailPipeline,
) {
    val refs = controller.refs
    val sizePx = with(LocalDensity.current) { 140.dp.roundToPx() }
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (id in ids) {
            PreviewImage(id, refs[id], thumbnails, sizePx, Modifier.weight(1f).height(150.dp))
        }
        repeat(3 - ids.size) { Spacer(Modifier.weight(1f)) }
    }
}

@Composable
private fun GridPreview(
    ids: List<MediaId>,
    controller: ExploreController,
    thumbnails: ThumbnailPipeline,
    columns: Int,
) {
    val refs = controller.refs
    val sizePx = with(LocalDensity.current) { 96.dp.roundToPx() }
    val shown = ids.take(4)
    val perRow = if (columns >= 4) 4 else 2
    Column(
        Modifier.fillMaxWidth().padding(top = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for (row in shown.chunked(perRow)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (id in row) {
                    val cell = Modifier.weight(1f).aspectRatio(1f)
                    PreviewImage(id, refs[id], thumbnails, sizePx, cell)
                }
                repeat(perRow - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun PreviewImage(
    id: MediaId,
    ref: PreviewRef?,
    thumbnails: ThumbnailPipeline,
    sizePx: Int,
    modifier: Modifier,
) {
    val painter = remember(id) { ThumbnailPainter() }
    LumaImage(painter, modifier.thumbnailOf(ref, painter, thumbnails, sizePx))
}

/** Binds [painter] to [ref]'s thumbnail; no ref yet = placeholder fill (id 0). */
private fun Modifier.thumbnailOf(
    ref: PreviewRef?,
    painter: ThumbnailPainter,
    thumbnails: ThumbnailPipeline,
    sizePx: Int,
): Modifier =
    thumbnail(
        pipeline = thumbnails,
        painter = painter,
        mediaId = ref?.id?.value ?: 0L,
        revision = ref?.revision ?: 0L,
        rotationDegrees = 0,
        uri = ref?.uri.orEmpty(),
        sizePx = sizePx,
    )

@Composable
private fun EditControls(space: ExploreSpace, controller: ExploreController) {
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LumaIconButton(
            LumaIcons.Pin,
            stringResource(if (space.pinned) R.string.explore_unpin else R.string.explore_pin),
            onClick = { controller.setPinned(space.id, !space.pinned) },
            tint = if (space.pinned) LumaTheme.colors.accent else LumaTheme.colors.contentSecondary,
        )
        if (space.pinned) {
            LumaIconButton(
                LumaIcons.ChevronUp,
                stringResource(R.string.explore_move_up),
                onClick = { controller.move(space.id, -1) },
            )
            LumaIconButton(
                LumaIcons.ChevronDown,
                stringResource(R.string.explore_move_down),
                onClick = { controller.move(space.id, 1) },
            )
        }
    }
}

@Composable
private fun AddSpaceRow(modifier: Modifier, onClick: () -> Unit) {
    LumaSurface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = LumaTheme.shapes.card,
        color = LumaTheme.colors.surface,
    ) {
        LumaListRow(
            title = stringResource(R.string.explore_spaces),
            supporting = stringResource(R.string.explore_spaces_supporting),
            leading = { LumaIconWell(LumaIcons.Plus, size = 44.dp) },
            showChevron = true,
        )
    }
}

/** "Spaces": one switch per space, both directions, so hiding and showing are one gesture. */
@Composable
private fun SpacesSheet(
    controller: ExploreController,
    onSetupSpace: (ExploreSpaceKind) -> Unit,
    onOpenSpace: (ExploreSpace) -> Unit,
) {
    LumaBottomSheet(
        visible = controller.addSheetOpen,
        onDismissRequest = { controller.addSheetOpen = false },
        title = stringResource(R.string.explore_spaces),
    ) {
        val spaces = controller.spaces
        val addable = controller.addable
        val onExplore = stringResource(R.string.explore_space_on)
        Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
            if (spaces.isEmpty() && addable.isEmpty()) {
                LumaText(
                    stringResource(R.string.explore_add_nothing),
                    Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
                    style = LumaTheme.typography.body,
                    color = LumaTheme.colors.contentSecondary,
                )
            }
            // On Explore: the card is visible now. Turning the switch off takes it away.
            for (space in spaces) {
                LumaSwitchRow(
                    title = space.title,
                    supporting = onExplore,
                    icon = kindIcon(space.kind),
                    checked = true,
                    onCheckedChange = { on -> if (!on) controller.remove(space.id) },
                )
            }
            // Not on Explore: choosing it adds it; setup kinds open their task, and the card
            // appears once that task makes the space available. A saved search is owned by its
            // collection, so it has no generic off switch to turn back on.
            for (kind in addable) {
                if (kind == ExploreSpaceKind.LiveCollection) continue
                val title = kindTitle(kind)
                LumaSwitchRow(
                    title = title,
                    supporting = kindSupporting(kind),
                    icon = kindIcon(kind),
                    checked = false,
                    onCheckedChange = { on ->
                        if (on)
                            controller.chooseSpace(
                                kind,
                                onSetup = onSetupSpace,
                                onOpen = { opened ->
                                    onOpenSpace(spaceRoute(opened, title))
                                },
                            )
                    },
                )
            }
        }
    }
}

/**
 * Places is honest: the catalog already has place names (typing one in Search matches them), but
 * there is no grouped browse view yet, so the card explains what is missing instead of running the
 * literal word "Places" as a query. The search action appears only when the host wires it.
 */
@Composable
private fun PlacesSheet(controller: ExploreController, onOpenSearch: (() -> Unit)?) {
    val current = controller.explaining
    // Plain holder (not state): keeps the last space drawn while the sheet animates out.
    val last = remember { arrayOfNulls<ExploreSpace>(1) }
    if (current != null) last[0] = current
    val space = current ?: last[0]
    LumaBottomSheet(
        visible = current != null,
        onDismissRequest = controller::dismissExplanation,
        title = stringResource(R.string.explore_space_places),
    ) {
        val shown = space ?: return@LumaBottomSheet
        val formatter = rememberCountFormat()
        val count = shown.count ?: 0
        val openSearch = onOpenSearch
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 24.dp)) {
            LumaText(
                if (count > 0)
                    pluralStringResource(
                        R.plurals.explore_places_known,
                        count,
                        formatter.format(count),
                    )
                else stringResource(R.string.explore_places_none),
                style = LumaTheme.typography.body,
                color = LumaTheme.colors.content,
            )
            Spacer(Modifier.height(8.dp))
            LumaText(
                stringResource(R.string.explore_places_missing),
                style = LumaTheme.typography.body,
                color = LumaTheme.colors.contentSecondary,
            )
            Spacer(Modifier.height(8.dp))
            LumaText(
                stringResource(R.string.explore_places_search_hint),
                style = LumaTheme.typography.body,
                color = LumaTheme.colors.contentSecondary,
            )
            Spacer(Modifier.height(20.dp))
            // Stacked, not a Row: the search label is long and must not clip at large font scales.
            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (openSearch != null)
                    LumaButton(
                        stringResource(R.string.explore_places_search),
                        onClick = {
                            controller.dismissExplanation()
                            openSearch()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                LumaLinkButton(
                    stringResource(R.string.explore_done),
                    onClick = controller::dismissExplanation,
                    quiet = true,
                )
            }
        }
    }
}

@Composable
internal fun kindTitle(kind: ExploreSpaceKind): String =
    stringResource(
        when (kind) {
            ExploreSpaceKind.People -> R.string.explore_space_people
            ExploreSpaceKind.Wardrobe -> R.string.explore_space_wardrobe
            ExploreSpaceKind.Documents -> R.string.explore_space_documents
            ExploreSpaceKind.Things -> R.string.explore_space_things
            ExploreSpaceKind.Collections -> R.string.explore_space_collections
            ExploreSpaceKind.LiveCollection -> R.string.explore_space_live
            ExploreSpaceKind.Cleanup -> R.string.explore_space_cleanup
            ExploreSpaceKind.Places -> R.string.explore_space_places
        }
    )

@Composable
private fun kindSupporting(kind: ExploreSpaceKind): String =
    stringResource(
        when (kind) {
            ExploreSpaceKind.People -> R.string.explore_space_people_add
            ExploreSpaceKind.Wardrobe -> R.string.explore_space_wardrobe_add
            ExploreSpaceKind.Documents -> R.string.explore_space_documents_add
            ExploreSpaceKind.Things -> R.string.explore_space_things_add
            ExploreSpaceKind.Collections -> R.string.explore_space_collections_add
            ExploreSpaceKind.LiveCollection -> R.string.explore_space_live_add
            ExploreSpaceKind.Cleanup -> R.string.explore_space_cleanup_add
            ExploreSpaceKind.Places -> R.string.explore_space_places_add
        }
    )

private fun kindIcon(kind: ExploreSpaceKind) =
    when (kind) {
        ExploreSpaceKind.People -> LumaIcons.People
        ExploreSpaceKind.Wardrobe -> LumaIcons.Hanger
        ExploreSpaceKind.Documents -> LumaIcons.Folder
        ExploreSpaceKind.Things -> LumaIcons.Frame
        ExploreSpaceKind.Collections -> LumaIcons.Collection
        ExploreSpaceKind.LiveCollection -> LumaIcons.SearchSparkle
        ExploreSpaceKind.Cleanup -> LumaIcons.Trash
        ExploreSpaceKind.Places -> LumaIcons.Compass
    }
