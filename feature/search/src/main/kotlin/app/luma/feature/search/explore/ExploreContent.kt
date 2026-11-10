package app.luma.feature.search.explore

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.luma.core.imageloading.ThumbnailPipeline
import app.luma.core.imageloading.compose.ThumbnailPainter
import app.luma.core.imageloading.compose.thumbnail
import app.luma.core.model.ExploreSpace
import app.luma.core.model.ExploreSpaceKind
import app.luma.core.model.MediaId
import app.luma.core.model.PersonId
import app.luma.designsystem.component.FrameShape
import app.luma.designsystem.component.LumaBottomSheet
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaIconButton
import app.luma.designsystem.component.LumaIconWell
import app.luma.designsystem.component.LumaImage
import app.luma.designsystem.component.LumaLinkButton
import app.luma.designsystem.component.LumaListRow
import app.luma.designsystem.component.LumaPersonAvatar
import app.luma.designsystem.component.LumaRootHeader
import app.luma.designsystem.component.LumaSettingsAction
import app.luma.designsystem.component.LumaSpaceCard
import app.luma.designsystem.component.LumaStateKind
import app.luma.designsystem.component.LumaStateMaterial
import app.luma.designsystem.component.LumaStatePanel
import app.luma.designsystem.component.LumaStatePlacement
import app.luma.designsystem.foundation.LumaSurface
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.search.R
import app.luma.feature.search.data.PreviewRef
import app.luma.feature.search.ui.rememberCountFormat

internal const val EXPLORE_LIST_TAG = "explore-spaces"
private const val ADD_KEY = "add-space"
private const val HEADER_KEY = "header"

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
) {
    val dockSpec = LumaTheme.layout.dock
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    // Bottom inset lets the final row scroll above the dock (spec screen 05).
    val padding =
        remember(navBottom, dockSpec) {
            PaddingValues(bottom = navBottom + dockSpec.contentClearance + 8.dp)
        }
    val side = Modifier.padding(horizontal = LumaTheme.spacing.screenMargin)
    val list = rememberLazyListState()
    val editing = controller.editing
    val rows = controller.rows
    Box(modifier.fillMaxSize()) {
        if (controller.loaded && rows.isEmpty()) {
            Column(Modifier.fillMaxSize()) {
                ExploreHeader(controller, editing, onOpenSettings)
                LumaStatePanel(
                    kind = LumaStateKind.Empty,
                    title = stringResource(R.string.explore_empty_title),
                    body = stringResource(R.string.explore_empty_body),
                    modifier = Modifier.weight(1f).padding(padding),
                    material =
                        LumaStateMaterial.Frames(cells = 4, columns = 2, shape = FrameShape.Cover),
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
                Modifier.fillMaxSize().testTag(EXPLORE_LIST_TAG),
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
                item(key = ADD_KEY, contentType = ExploreRow.TYPE_ADD) {
                    AddSpaceRow(side, onClick = { controller.addSheetOpen = true })
                }
            }
        }
        Box(
            Modifier.align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = dockSpec.bottomOffset)
        ) {
            dock()
        }
        AddSpaceSheet(controller, onSetupSpace)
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
    LumaRootHeader(
        title = stringResource(R.string.explore_title),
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
 * preview. In edit mode the card gains pin, move and remove controls and stops opening.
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
    val onClick = remember(space, onOpenSpace, editing) { { if (!editing) onOpenSpace(space) } }
    LumaSpaceCard(
        title = space.title,
        onClick = onClick,
        modifier = modifier,
        caption = if (space.kind == ExploreSpaceKind.People) null else space.subtitle,
        seeAllLabel = if (editing) null else stringResource(R.string.explore_see_all),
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
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp),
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
        Spacer(Modifier.weight(1f))
        LumaIconButton(
            LumaIcons.Close,
            stringResource(R.string.explore_remove, space.title),
            onClick = { controller.remove(space.id) },
        )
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
            title = stringResource(R.string.explore_add_space),
            supporting = stringResource(R.string.explore_add_space_supporting),
            leading = { LumaIconWell(LumaIcons.Plus, size = 44.dp) },
            showChevron = true,
        )
    }
}

/** "Add a space": every available kind not yet added (Documents, Things, Cleanup, ...). */
@Composable
private fun AddSpaceSheet(controller: ExploreController, onSetupSpace: (ExploreSpaceKind) -> Unit) {
    LumaBottomSheet(
        visible = controller.addSheetOpen,
        onDismissRequest = { controller.addSheetOpen = false },
        title = stringResource(R.string.explore_add_space),
    ) {
        val kinds = controller.addable
        Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
            if (kinds.isEmpty()) {
                LumaText(
                    stringResource(R.string.explore_add_nothing),
                    Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
                    style = LumaTheme.typography.body,
                    color = LumaTheme.colors.contentSecondary,
                )
            }
            for (kind in kinds) {
                LumaListRow(
                    title = kindTitle(kind),
                    supporting = kindSupporting(kind),
                    leading = { LumaIconWell(kindIcon(kind), size = 44.dp) },
                    onClick = { controller.chooseSpace(kind, onSetupSpace) },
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
