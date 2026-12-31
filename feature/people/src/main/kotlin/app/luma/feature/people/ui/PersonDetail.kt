package app.luma.feature.people.ui

import app.luma.core.imageloading.compose.originalPreview
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.luma.core.data.api.ShareFacts
import app.luma.core.imageloading.LoadPriority
import app.luma.core.imageloading.ThumbnailKey
import app.luma.core.imageloading.ThumbnailPipeline
import app.luma.core.imageloading.ThumbnailRequest
import app.luma.core.imageloading.prefetchThumbnails
import app.luma.core.imageloading.compose.ThumbnailPainter
import app.luma.core.imageloading.compose.thumbnail
import app.luma.core.model.MediaId
import app.luma.core.model.PersonPhoto
import app.luma.core.model.PhotoAction
import app.luma.core.model.PhotoSpace
import app.luma.designsystem.component.LumaSelectionDock
import app.luma.designsystem.component.LumaBanner
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonSize
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaDialog
import app.luma.designsystem.component.LumaIconButton
import app.luma.designsystem.component.LumaLinkButton
import app.luma.designsystem.component.LumaMediaBadges
import app.luma.designsystem.component.LumaMediaTile
import app.luma.designsystem.component.LumaShareFacts
import app.luma.designsystem.component.LumaShareReceiptSheet
import app.luma.designsystem.component.LumaSkeletonGrid
import app.luma.designsystem.component.LumaStateKind
import app.luma.designsystem.component.LumaStatePanel
import app.luma.designsystem.component.LumaTileExpandButton
import app.luma.designsystem.component.LumaTileSelection
import app.luma.designsystem.component.LumaToolbarAction
import app.luma.designsystem.component.LumaTopAppBar
import app.luma.designsystem.component.lumaScrollIndicator
import app.luma.designsystem.gesture.LumaGridDragSelection
import app.luma.designsystem.gesture.LumaGridGestureHandler
import app.luma.designsystem.gesture.lumaGridGestures
import app.luma.designsystem.foundation.LumaSurface
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.photo.LocalPhotoGridTarget
import app.luma.designsystem.photo.photoActionConfirmBody
import app.luma.designsystem.photo.photoActionConfirmLabel
import app.luma.designsystem.photo.photoActionConfirmTitle
import app.luma.designsystem.photo.photoActionLabel
import app.luma.designsystem.photo.rememberLazyPhotoGridTarget
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.people.R
import app.luma.feature.people.data.FaceImageLoader
import app.luma.feature.people.model.MergeSuggestion
import app.luma.feature.people.model.PersonCard
import app.luma.feature.people.model.PersonDetailModel
import app.luma.feature.people.model.PersonHeader
import java.text.NumberFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.PersistentSet
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toPersistentSet
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch

/** What a person page can ask of its host. */
@Immutable
internal class DetailActions(
    /** Null inside the list-detail pane (no back arrow there). */
    val onBack: (() -> Unit)?,
    val onOpenMedia: (MediaId) -> Unit,
    val onReview: () -> Unit,
    /** The person disappeared (merged away, hidden): a single-pane host pops back. */
    val onGone: () -> Unit,
    /**
     * An inferred nearby photo is not part of the person's face-neighbour set. Hosts open it as a
     * single item instead of a broken person pager; the face plates keep [onOpenMedia].
     */
    val onOpenNearby: (MediaId) -> Unit = onOpenMedia,
    /**
     * Collage from an explicit 2–9 photo selection on this person's page. Null hides the action;
     * the host owns the route, exactly like Folders and All.
     */
    val onCreateCollage: ((List<Long>) -> Unit)? = null,
)

/** Every person-page command, so the stateless body stays testable. */
@Immutable
internal class DetailCommands(
    val rename: (String) -> Unit,
    val setHidden: (Boolean) -> Unit,
    val setMe: (Boolean) -> Unit,
    val resetCover: () -> Unit,
    val mergeIn: (List<PersonCard>) -> Unit,
    val mergeInto: (PersonCard) -> Unit,
    val acceptSuggestion: (MergeSuggestion) -> Unit,
    val rejectSuggestion: (MergeSuggestion) -> Unit,
    val splitOff: (Collection<Long>) -> Unit,
    val removeFrom: (Collection<Long>) -> Unit,
    val moveTo: (Collection<Long>, PersonCard) -> Unit,
    val loadMore: () -> Unit,
)

/**
 * The normal photo actions available on a person page. The write itself lives in the host's
 * `PhotoActionSession`; this is only the seam the stateless body calls, so the page can be tested
 * without a catalog. [None] keeps screenshot and isolation tests honest.
 */
@Immutable
internal class PersonMediaActions(
    val shareFacts: suspend (LongArray) -> ShareFacts,
    val shareUris: suspend (LongArray) -> List<String>,
    val trash: (LongArray) -> Unit,
    val moveToLocked: (LongArray) -> Unit,
) {
    companion object {
        val None: PersonMediaActions =
            PersonMediaActions(
                shareFacts = { ShareFacts(0, 0, 0, 0) },
                shareUris = { emptyList() },
                trash = {},
                moveToLocked = {},
            )
    }
}

/**
 * A person page bound to its model. The whole page is one keyed composition per person: the
 * collected header, suggestions and "others" start from this model's state, and the page's own
 * selection/sheets/scroll are not shared with the person shown before. The key is also what keeps a
 * previous person's one-frame state out of the new page when both are cached.
 */
@Composable
internal fun PersonDetailPane(
    model: PersonDetailModel,
    images: FaceImageLoader,
    thumbnails: ThumbnailPipeline,
    actions: DetailActions,
    modifier: Modifier = Modifier,
    media: PersonMediaActions = PersonMediaActions.None,
) {
    key(model.id.value) {
        PersonDetailContent(model, images, thumbnails, actions, modifier, media)
    }
}

@Composable
private fun PersonDetailContent(
    model: PersonDetailModel,
    images: FaceImageLoader,
    thumbnails: ThumbnailPipeline,
    actions: DetailActions,
    modifier: Modifier = Modifier,
    media: PersonMediaActions = PersonMediaActions.None,
) {
    val header by model.header.collectAsStateWithLifecycle()
    val suggestions by model.suggestions.collectAsStateWithLifecycle()
    val others by model.others.collectAsStateWithLifecycle()
    val photos = model.photos
    val commands =
        remember(model) {
            DetailCommands(
                rename = model::rename,
                setHidden = { model.setHidden(it) },
                setMe = { model.setMe(it) },
                resetCover = { model.resetCover() },
                mergeIn = { model.mergeIn(it) },
                mergeInto = { model.mergeInto(it) },
                acceptSuggestion = model::acceptSuggestion,
                rejectSuggestion = model::rejectSuggestion,
                splitOff = { model.splitOff(it) },
                removeFrom = { model.removeFrom(it) },
                moveTo = { ids, to -> model.moveTo(ids, to) },
                loadMore = photos::loadMore,
            )
        }
    LaunchedEffect(model) { if (!photos.started) photos.loadMore() }
    val onGone by rememberUpdatedState(actions.onGone)
    LaunchedEffect(header.gone) { if (header.gone) onGone() }
    // A new person in the pane starts at the top; the same person keeps its scroll.
    val grid = rememberSaveable(model.id.value, saver = LazyGridState.Saver) { LazyGridState() }
    PersonDetailBody(
        header = header,
        photos = photos.items,
        nearbyCount = photos.nearbyCount,
        endReached = photos.endReached,
        started = photos.started,
        suggestions = suggestions,
        others = others,
        images = images,
        thumbnails = thumbnails,
        actions = actions,
        commands = commands,
        grid = grid,
        media = media,
        modifier = modifier,
    )
}

/** The photo count line shared by the normal and selection bars, so neither changes height. */
@Composable
private fun personSubtitle(card: PersonCard?, nearbyCount: Int): String? {
    val format = remember { NumberFormat.getIntegerInstance() }
    return card?.let {
        val count =
            if (nearbyCount > 0) {
                pluralStringResource(
                    R.plurals.people_photo_count_nearby,
                    it.photoCount + nearbyCount,
                    format.format(it.photoCount),
                    format.format(nearbyCount),
                )
            } else {
                pluralStringResource(
                    R.plurals.people_photo_count,
                    it.photoCount,
                    format.format(it.photoCount),
                )
            }
        if (it.isMe) stringResource(R.string.people_you_photo_count, count) else count
    }
}

/**
 * Person page (research: "media, search-within-person and an overflow for rename, cover, hide,
 * correction"): name and count, a "same person?" hint per unnamed look-alike group, the person's
 * review entry, and their photos (3 columns, newest first). Long press selects photos to split off,
 * remove ("Not Asha") or move; only this person's face in each photo is affected.
 */
@Composable
internal fun PersonDetailBody(
    header: PersonHeader,
    photos: ImmutableList<PersonPhoto>,
    nearbyCount: Int,
    endReached: Boolean,
    started: Boolean,
    suggestions: ImmutableList<MergeSuggestion>,
    others: ImmutableList<PersonCard>,
    images: FaceImageLoader,
    thumbnails: ThumbnailPipeline,
    actions: DetailActions,
    commands: DetailCommands,
    modifier: Modifier = Modifier,
    grid: LazyGridState = rememberLazyGridState(),
    media: PersonMediaActions = PersonMediaActions.None,
) {
    val card = header.card
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selection by
        rememberSaveable(stateSaver = MediaSelectionSaver) {
            mutableStateOf(persistentSetOf<Long>())
        }
    var menuOpen by rememberSaveable { mutableStateOf(false) }
    var selectionMenuOpen by rememberSaveable { mutableStateOf(false) }
    var nameOpen by rememberSaveable { mutableStateOf(false) }
    var mergePickOpen by rememberSaveable { mutableStateOf(false) }
    var mergeWith by rememberSaveable { mutableStateOf(NO_ID) }
    var movePickOpen by rememberSaveable { mutableStateOf(false) }
    var pendingTrash by remember { mutableStateOf<LongArray?>(null) }
    var shareRequest by remember { mutableStateOf<ShareRequest?>(null) }
    // Armed selection (entered from the menu) has no photos yet; it is still a mode, so Back and
    // the bar work before the first tap.
    var selecting by rememberSaveable { mutableStateOf(false) }
    val selectionMode = selecting || selection.isNotEmpty()
    fun endSelection() {
        selecting = false
        selection = persistentSetOf()
    }
    BackHandler(enabled = selectionMode) { endSelection() }
    LaunchedEffect(selectionMode) {
        if (!selectionMode) {
            selectionMenuOpen = false
            pendingTrash = null
            shareRequest = null
        }
    }

    Box(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            val unnamed = stringResource(R.string.people_unnamed)
            if (selectionMode) {
                // The same bar, voice changed: the count replaces the name and the photo count
                // stays as the subtitle. Nothing above the grid changes height.
                val allSelected =
                    photos.isNotEmpty() && photos.all { it.item.id.value in selection }
                val hasFace =
                    photos.any { !it.nearby && it.item.id.value in selection }
                LumaTopAppBar(
                    title =
                        if (selection.isEmpty() && selecting) {
                            stringResource(R.string.people_select_photos)
                        } else {
                            pluralStringResource(
                                R.plurals.people_selected,
                                selection.size,
                                selection.size,
                            )
                        },
                    onBack = { endSelection() },
                    subtitle = personSubtitle(card, nearbyCount),
                    backContentDescription = stringResource(R.string.people_cancel_selection),
                    navigationIcon = LumaIcons.Close,
                ) {
                    // Same rule as Folders: a collage is an arrangement of 2–9 chosen photos, so
                    // the link appears exactly then. Select-all is a scope and stays out of it, and
                    // the bar keeps its five-action width rather than squeezing a sixth control.
                    val collageIds = personCollageSelection(selection, allSelected)
                    if (collageIds != null && actions.onCreateCollage != null) {
                        LumaLinkButton(
                            stringResource(R.string.people_collage),
                            onClick = {
                                endSelection()
                                actions.onCreateCollage(collageIds)
                            },
                            modifier = Modifier.padding(end = 4.dp),
                        )
                    }
                    LumaLinkButton(
                        stringResource(
                            if (allSelected) R.string.people_select_none
                            else R.string.people_select_all
                        ),
                        onClick = {
                            if (allSelected) endSelection()
                            else
                                selection =
                                    photos.map { it.item.id.value }.toPersistentSet()
                        },
                    )
                    if (hasFace) {
                        LumaIconButton(
                            LumaIcons.MoreVert,
                            stringResource(R.string.people_selection_more),
                            onClick = { selectionMenuOpen = true },
                        )
                    }
                }
            } else {
                val you = stringResource(R.string.people_you)
                LumaTopAppBar(
                    title =
                        card?.name
                            ?: if (card?.isMe == true) you else unnamed,
                    subtitle = personSubtitle(card, nearbyCount),
                    onBack = actions.onBack,
                    backContentDescription = stringResource(R.string.people_back),
                ) {
                    if (card != null) {
                        LumaIconButton(
                            LumaIcons.MoreVert,
                            stringResource(R.string.people_more),
                            onClick = {
                                menuOpen = true
                            },
                        )
                    }
                }
            }
            when {
                !header.loaded ->
                    // The name and cover are one indexed read away; paint the grid's shape now.
                    LumaSkeletonGrid(
                        modifier = Modifier.fillMaxSize(),
                        columns = LumaTheme.layout.photoGrid.columns,
                        rows = 4,
                    )
                header.gone || card == null ->
                    LumaStatePanel(
                        kind = LumaStateKind.Unavailable,
                        title = stringResource(R.string.people_gone_title),
                        body = stringResource(R.string.people_gone_body),
                        icon = LumaIcons.People,
                    )
                else ->
                    PhotoGrid(
                        card = card,
                        photos = photos,
                        nearbyCount = nearbyCount,
                        endReached = endReached,
                        started = started,
                        suggestions = suggestions,
                        images = images,
                        thumbnails = thumbnails,
                        grid = grid,
                        selection = selection,
                        selecting = selecting,
                        onToggle = { id -> selection = selection.toggleId(id) },
                        onSetSelection = { id, on ->
                            selection = if (on) selection.add(id) else selection.remove(id)
                        },
                        onOpen = { id, nearby ->
                            if (nearby) actions.onOpenNearby(MediaId(id))
                            else actions.onOpenMedia(MediaId(id))
                        },
                        onName = { nameOpen = true },
                        onReview = actions.onReview,
                        commands = commands,
                    )
            }
        }

        if (selectionMode && card != null) {
            val faceSelection =
                remember(photos, selection) {
                    photos.any { !it.nearby && it.item.id.value in selection }
                }
            SelectionBar(
                card = card,
                faceActions = faceSelection,
                enabled = selection.isNotEmpty(),
                onShare = {
                    val ids = selection.toLongArray()
                    scope.launch {
                        if (ids.isEmpty()) return@launch
                        shareRequest = ShareRequest(ids, media.shareFacts(ids))
                    }
                },
                onMoveToLocked = {
                    if (selection.isNotEmpty()) media.moveToLocked(selection.toLongArray())
                    endSelection()
                },
                onSplit = {
                    if (faceSelection) commands.splitOff(selection)
                    endSelection()
                },
                onRemove = {
                    commands.removeFrom(selection)
                    endSelection()
                },
                onTrash = { pendingTrash = selection.toLongArray() },
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }

        if (card != null) {
            MenuSheet(
                visible = selectionMenuOpen,
                onDismiss = { selectionMenuOpen = false },
            ) {
                val faceSelection =
                    remember(photos, selection) {
                        photos.any { !it.nearby && it.item.id.value in selection }
                    }
                if (faceSelection) {
                    SheetRow(
                        stringResource(R.string.people_move_to),
                        onClick = {
                            selectionMenuOpen = false
                            movePickOpen = true
                        },
                        icon = LumaIcons.Person,
                    )
                }
            }

            MenuSheet(visible = menuOpen, onDismiss = { menuOpen = false }) {
                // The accessible entry into selection: the grid gesture owns long-press, so a
                // TalkBack user gets the same mode from here instead of a dead gesture.
                SheetRow(
                    stringResource(R.string.people_select_photos),
                    onClick = {
                        menuOpen = false
                        selection = persistentSetOf()
                        selecting = true
                    },
                    icon = LumaIcons.Check,
                )
                SheetRow(
                    stringResource(
                        if (card.named) R.string.people_rename else R.string.people_add_name
                    ),
                    onClick = {
                        menuOpen = false
                        nameOpen = true
                    },
                    icon = LumaIcons.Pencil,
                )
                SheetRow(
                    stringResource(
                        if (card.isMe) R.string.people_not_me else R.string.people_this_is_me
                    ),
                    onClick = {
                        menuOpen = false
                        commands.setMe(!card.isMe)
                    },
                    icon = LumaIcons.Person,
                )
                SheetRow(
                    stringResource(R.string.people_merge_with),
                    onClick = {
                        menuOpen = false
                        mergePickOpen = true
                    },
                    icon = LumaIcons.People,
                )
                if (card.coverPinned) {
                    SheetRow(
                        stringResource(R.string.people_reset_cover),
                        onClick = {
                            menuOpen = false
                            commands.resetCover()
                        },
                        icon = LumaIcons.Reset,
                    )
                }
                SheetRow(
                    stringResource(
                        if (card.hidden) R.string.people_unhide_person
                        else R.string.people_hide_person
                    ),
                    onClick = {
                        menuOpen = false
                        commands.setHidden(!card.hidden)
                    },
                    icon = LumaIcons.Lock,
                )
            }

            NameSheet(
                visible = nameOpen,
                initial = card.name,
                selfId = card.key,
                others = others,
                onSave = {
                    nameOpen = false
                    commands.rename(it)
                },
                onMergeWith = { other ->
                    nameOpen = false
                    mergeWith = other.key
                },
                onDismiss = { nameOpen = false },
            )

            PersonPickerSheet(
                visible = mergePickOpen,
                title = stringResource(R.string.people_merge_with),
                people = others,
                excludeId = card.key,
                suggestedId = null,
                images = images,
                confirmLabel = { stringResource(R.string.people_merge) },
                onPick = {
                    mergePickOpen = false
                    mergeWith = it.key
                },
                onDismiss = { mergePickOpen = false },
            )

            val other = others.firstOrNull { it.key == mergeWith }
            val pair =
                remember(card, other) {
                    if (other == null) persistentListOf() else persistentListOf(card, other)
                }
            MergeSheet(
                visible = other != null,
                people = pair,
                images = images,
                onMerge = { into ->
                    mergeWith = NO_ID
                    // Folding this person into the other ends this page (the host follows onGone).
                    if (into.key == card.key) commands.mergeIn(listOfNotNull(other))
                    else commands.mergeInto(into)
                },
                onDismiss = { mergeWith = NO_ID },
            )

            PersonPickerSheet(
                visible = movePickOpen,
                title = stringResource(R.string.people_move_title),
                people = others,
                excludeId = card.key,
                suggestedId = null,
                images = images,
                confirmLabel = { moveLabel(it) },
                onPick = { to ->
                    movePickOpen = false
                    commands.moveTo(selection, to)
                    endSelection()
                },
                onDismiss = { movePickOpen = false },
            )

            pendingTrash?.let { ids ->
                if (ids.isEmpty()) {
                    pendingTrash = null
                } else {
                    LumaDialog(
                        title =
                            photoActionConfirmTitle(
                                PhotoAction.Delete,
                                PhotoSpace.Library,
                                ids.size,
                            ) ?: return@let,
                        body = photoActionConfirmBody(PhotoAction.Delete, PhotoSpace.Library),
                        confirmLabel =
                            photoActionConfirmLabel(PhotoAction.Delete, PhotoSpace.Library)
                                .orEmpty(),
                        dismissLabel = stringResource(R.string.people_cancel),
                        icon = LumaIcons.Trash,
                        destructive = true,
                        onConfirm = {
                            pendingTrash = null
                            media.trash(ids)
                            endSelection()
                        },
                        onDismissRequest = { pendingTrash = null },
                    )
                }
            }

            shareRequest?.let { request ->
                val facts = request.facts
                LumaShareReceiptSheet(
                    visible = true,
                    facts =
                        LumaShareFacts(
                            count = facts.count,
                            bytes = facts.bytes,
                            withLocation = facts.withLocation,
                            locationUnknown = facts.locationUnknown,
                        ),
                    locked = false,
                    previewCount = facts.previews.size,
                    onRemovePreview = { index ->
                        val removed = facts.previews[index].id.value
                        val ids = request.ids.filterNot { it == removed }.toLongArray()
                        val updated = media.shareFacts(ids)
                        if (shareRequest === request) shareRequest = ShareRequest(ids, updated, request.originalIds)
                    },
                    onRestoreSelection =
                        if (request.ids.size == request.originalIds.size) null
                        else ({
                            val updated = media.shareFacts(request.originalIds)
                            if (shareRequest === request) shareRequest = ShareRequest(request.originalIds, updated)
                        }),
                    preview = { index, px -> thumbnails.originalPreview(facts.previews[index], px) },
                    onConfirm = {
                        shareRequest = null
                        scope.launch {
                            val uris = media.shareUris(request.ids)
                            if (uris.isNotEmpty()) context.share(uris)
                        }
                    },
                    onDismiss = { shareRequest = null },
                )
            }
        }
    }
}

@Composable
private fun PhotoGrid(
    card: PersonCard,
    photos: ImmutableList<PersonPhoto>,
    nearbyCount: Int,
    endReached: Boolean,
    started: Boolean,
    suggestions: ImmutableList<MergeSuggestion>,
    images: FaceImageLoader,
    thumbnails: ThumbnailPipeline,
    grid: LazyGridState,
    selection: PersistentSet<Long>,
    selecting: Boolean,
    onToggle: (Long) -> Unit,
    onSetSelection: (Long, Boolean) -> Unit,
    onOpen: (Long, Boolean) -> Unit,
    onName: () -> Unit,
    onReview: () -> Unit,
    commands: DetailCommands,
) {
    val spec = LumaTheme.layout.photoGrid
    val density = LocalDensity.current
    var cellPx by remember { mutableIntStateOf(0) }
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val selectionMode = selecting || selection.isNotEmpty()
    val loadMore by rememberUpdatedState(commands.loadMore)
    // Next page when the last loaded row nears the viewport (per row change, not per frame).
    LaunchedEffect(grid, photos.size, endReached) {
        if (endReached) return@LaunchedEffect
        snapshotFlow {
            val info = grid.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= info.totalItemsCount - PREFETCH_ITEMS
        }
            .distinctUntilChanged()
            .filter { it }
            .collect { loadMore() }
    }
    Box(Modifier.fillMaxSize()) {
        val dateFormat = remember { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM) }
        // A person's photos are date-sorted: consecutive items share a day. Format each day once
        // instead of once per row crossing while the thumb label is drawn.
        val dateLabels = remember { HashMap<Long, String>() }
        val headerCount =
            (if (!card.named) 1 else 0) +
                suggestions.size +
                (if (card.pendingReview > 0) 1 else 0)
        // The card knows the person's real photo count, and the nearby list arrives whole, so the
        // thumb maps to the whole person instead of the loaded keyset pages.
        val expectedItems = headerCount + card.photoCount + nearbyCount
        // Keep one prefetch instance across page appends. Keying the effect on the whole photo
        // list cancelled and rebuilt the prefetcher at every 120-photo page, which shows up as a
        // hitch while scrolling a large person page. The lookup reads the latest list through
        // state so the instance itself never restarts on an append.
        val currentPhotos by rememberUpdatedState(photos)
        val currentHeaderCount by rememberUpdatedState(headerCount)
        // Page appends must not rebuild every visible tile through a new callback identity.
        val latestOnToggle by rememberUpdatedState(onToggle)
        val latestOnOpen by rememberUpdatedState(onOpen)
        val nearbyPhotoLabel = stringResource(R.string.people_nearby_photo)
        val openInViewerLabel = stringResource(R.string.people_open_in_viewer)
        LaunchedEffect(grid, spec.columns, cellPx, thumbnails, photos, headerCount) {
            if (cellPx <= 0) return@LaunchedEffect
            grid.prefetchThumbnails(thumbnails, spec.columns) { gridIndex ->
                currentPhotos.getOrNull(gridIndex - currentHeaderCount)?.item?.let { item ->
                    ThumbnailRequest(
                        ThumbnailKey(item.id, item.revision, 0),
                        item.uri,
                        cellPx,
                        cellPx,
                        LoadPriority.Prefetch,
                    )
                }
            }
        }
        val contentPadding =
            PaddingValues(
                start = spec.outerInset,
                end = spec.outerInset,
                top = 4.dp,
                bottom = bottom + 96.dp,
            )
        // Shared-element hand-off for the person's photo grid. `:app` provides a holder per
        // navigation entry, so a viewer opened from this page flies from this tile, never from the
        // hidden People root behind it.
        val hiddenMediaId = remember { mutableStateOf<Long?>(null) }
        val indexOfMedia = remember {
            { id: Long ->
                currentPhotos
                    .indexOfFirst { it.item.id.value == id }
                    .takeIf { it >= 0 }
                    ?.plus(currentHeaderCount)
            }
        }
        val gridTarget =
            rememberLazyPhotoGridTarget(
                grid = grid,
                contentPadding = contentPadding,
                indexOf = indexOfMedia,
                hidden = hiddenMediaId,
            )
        val gridTargetHolder = LocalPhotoGridTarget.current
        DisposableEffect(gridTargetHolder, gridTarget) {
            gridTargetHolder?.target = gridTarget
            onDispose {
                if (gridTargetHolder?.target === gridTarget) gridTargetHolder.target = null
            }
        }
        // The same long-press + drag-to-select as All and the folder grids. Header rows map to
        // null, so the range pauses over them instead of selecting a banner.
        val drag = remember { LumaGridDragSelection() }
        drag.idAt = { index -> photos.getOrNull(index - headerCount)?.item?.id?.value }
        drag.isSelected = { id -> id in selection }
        drag.setSelected = onSetSelection
        val gesture = remember { LumaGridGestureHandler() }
        gesture.onLongPress = { index -> drag.begin(index) }
        gesture.onDragSelect = { index -> drag.move(index) }
        gesture.onDragSelectEnd = { drag.end() }
        LazyVerticalGrid(
            columns = GridCells.Fixed(spec.columns),
            state = grid,
            modifier =
                Modifier.fillMaxSize()
                    .lumaScrollIndicator(
                        state = grid,
                        insetEnd = bottom + 96.dp,
                        labelAt = { index ->
                            photos.getOrNull(index - headerCount)?.let { photo ->
                                val day = photo.item.day.toLong()
                                dateLabels
                                    .getOrPut(day) {
                                        runCatching {
                                                LocalDate.ofEpochDay(day).format(dateFormat)
                                            }
                                            .getOrNull()
                                            .orEmpty()
                                    }
                                    .takeIf { it.isNotEmpty() }
                            }
                        },
                        expectedItemCount = expectedItems,
                    )
                    .lumaGridGestures(state = grid, handler = gesture)
                    .onGloballyPositioned { gridTarget.rootOffset = it.positionInRoot() }
                    .onSizeChanged { size ->
                        val gutters =
                            with(density) {
                                (spec.outerInset * 2 + spec.gutter * (spec.columns - 1)).roundToPx()
                            }
                        val px = ((size.width - gutters) / spec.columns).coerceAtLeast(0)
                        if (px != cellPx) cellPx = px
                    },
            contentPadding = contentPadding,
            horizontalArrangement = Arrangement.spacedBy(spec.gutter),
            verticalArrangement = Arrangement.spacedBy(spec.gutter),
        ) {
            if (!card.named) {
                item(
                    key = KEY_NAME,
                    span = { GridItemSpan(maxLineSpan) },
                    contentType = TYPE_HEADER,
                ) {
                    WhoIsThis(onName, Modifier.padding(bottom = 8.dp))
                }
            }
            items(
                suggestions,
                key = { "s" + it.key },
                span = { GridItemSpan(maxLineSpan) },
                contentType = { TYPE_HEADER },
            ) { s ->
                SameMaybeCard(
                    s,
                    images,
                    onYes = { commands.acceptSuggestion(s) },
                    onNo = { commands.rejectSuggestion(s) },
                    modifier = Modifier.padding(bottom = 8.dp).animateItem(),
                )
            }
            if (card.pendingReview > 0) {
                item(
                    key = KEY_REVIEW,
                    span = { GridItemSpan(maxLineSpan) },
                    contentType = TYPE_HEADER,
                ) {
                    LumaBanner(
                        text =
                            pluralStringResource(
                                R.plurals.people_detail_review,
                                card.pendingReview,
                                card.pendingReview,
                            ),
                        icon = LumaIcons.People,
                        onClick = onReview,
                        modifier = Modifier.padding(bottom = 8.dp).animateItem(),
                    )
                }
            }
            items(photos, key = { it.item.id.value }, contentType = { TYPE_PHOTO }) { photo ->
                val painter = remember { ThumbnailPainter() }
                val item = photo.item
                val id = item.id.value
                val isHidden by
                    remember(id, hiddenMediaId) { derivedStateOf { hiddenMediaId.value == id } }
                val hidden = remember(id, isHidden) { { isHidden } }
                val selected = selectionMode && id in selection
                val compact = cellPx < with(density) { 96.dp.toPx() }
                Box(Modifier.fillMaxWidth()) {
                    LumaMediaTile(
                        painter = painter,
                        hidden = hidden,
                        onClick = {
                            if (selectionMode) latestOnToggle(id)
                            else latestOnOpen(id, photo.nearby)
                        },
                        modifier =
                            Modifier.thumbnail(
                                pipeline = thumbnails,
                                painter = painter,
                                mediaId = id,
                                revision = item.revision,
                                rotationDegrees = 0,
                                uri = item.uri,
                                sizePx = cellPx,
                            ),
                        badges =
                            if (photo.nearby) LumaMediaBadges.of(nearby = true)
                            else LumaMediaBadges.None,
                        contentDescription = if (photo.nearby) nearbyPhotoLabel else null,
                        selection =
                            when {
                                !selectionMode -> LumaTileSelection.None
                                selected -> LumaTileSelection.Selected
                                else -> LumaTileSelection.Unselected
                            },
                    )
                    LumaTileExpandButton(
                        visible = selectionMode,
                        contentDescription = openInViewerLabel,
                        onClick = { latestOnOpen(id, photo.nearby) },
                        compact = compact,
                        subdued = !selected,
                        modifier = Modifier.align(Alignment.BottomEnd),
                    )
                }
            }
            // In the grid, after the header rows: the empty message can never cover "Who is this?"
            // or a "Same person?" hint the way a centred overlay would.
            if (started && photos.isEmpty() && endReached) {
                item(
                    key = KEY_EMPTY,
                    span = { GridItemSpan(maxLineSpan) },
                    contentType = TYPE_HEADER,
                ) {
                    LumaStatePanel(
                        kind = LumaStateKind.Empty,
                        title = stringResource(R.string.people_photos_empty_title),
                        body = stringResource(R.string.people_photos_empty_body),
                        icon = LumaIcons.Image,
                        modifier = Modifier.padding(top = 24.dp),
                    )
                }
            }
        }
    }
}

/** Unnamed group: "Who is this?" with Add a name (names are user-provided only). */
@Composable
private fun WhoIsThis(onName: () -> Unit, modifier: Modifier = Modifier) {
    LumaSurface(
        modifier = modifier.fillMaxWidth(),
        shape = LumaTheme.shapes.card,
        color = LumaTheme.colors.surfaceTint,
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            LumaText(
                stringResource(R.string.people_who_is_this),
                style = LumaTheme.typography.section,
                modifier = Modifier.weight(1f),
            )
            LumaButton(
                stringResource(R.string.people_add_name),
                onClick = onName,
                size = LumaButtonSize.Compact,
                leadingIcon = LumaIcons.Pencil,
            )
        }
    }
}

/**
 * "Same person?" (motion.md face-group merge entry): the look-alike group's face and count, with
 * Same person / Not the same. Both are reversible from the snackbar.
 */
@Composable
private fun SameMaybeCard(
    s: MergeSuggestion,
    images: FaceImageLoader,
    onYes: () -> Unit,
    onNo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val format = remember { NumberFormat.getIntegerInstance() }
    LumaSurface(
        modifier = modifier.fillMaxWidth(),
        shape = LumaTheme.shapes.card,
        color = LumaTheme.colors.surface,
        border = androidx.compose.foundation.BorderStroke(1.dp, LumaTheme.colors.divider),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FaceDot(s.other, images, size = 56.dp)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    LumaText(
                        stringResource(R.string.people_same_person_title),
                        style = LumaTheme.typography.title,
                    )
                    LumaText(
                        pluralStringResource(
                            R.plurals.people_same_person_supporting,
                            s.other.photoCount,
                            format.format(s.other.photoCount),
                        ),
                        style = LumaTheme.typography.bodyNumeric,
                        color = LumaTheme.colors.contentSecondary,
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                LumaButton(
                    stringResource(R.string.people_same_person_no),
                    onClick = onNo,
                    style = LumaButtonStyle.Secondary,
                    size = LumaButtonSize.Compact,
                    modifier = Modifier.weight(1f),
                )
                LumaButton(
                    stringResource(R.string.people_same_person_yes),
                    onClick = onYes,
                    size = LumaButtonSize.Compact,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** Selected photos: Share, Move to Locked, Split off, Not {name}, Trash. */
@Composable
private fun SelectionBar(
    card: PersonCard,
    faceActions: Boolean,
    enabled: Boolean,
    onShare: () -> Unit,
    onMoveToLocked: () -> Unit,
    onSplit: () -> Unit,
    onRemove: () -> Unit,
    onTrash: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LumaSelectionDock(modifier) {
        LumaToolbarAction(
            LumaIcons.Share,
            photoActionLabel(PhotoAction.Share, PhotoSpace.Library),
            onShare,
            enabled = enabled,
            modifier = Modifier.weight(1f),
        )
        LumaToolbarAction(
            LumaIcons.Lock,
            photoActionLabel(PhotoAction.MoveToLocked, PhotoSpace.Library),
            onMoveToLocked,
            enabled = enabled,
            modifier = Modifier.weight(1f),
        )
        if (faceActions) {
            LumaToolbarAction(
                LumaIcons.Swap,
                stringResource(R.string.people_split_off),
                onSplit,
                enabled = enabled,
                modifier = Modifier.weight(1f),
            )
        }
        LumaToolbarAction(
            LumaIcons.Close,
            card.name?.let { stringResource(R.string.people_not_named, it) }
                ?: stringResource(R.string.people_not_this_person),
            onRemove,
            enabled = enabled,
            modifier = Modifier.weight(1f),
        )
        // Move to… is the rarer face action; it stays one tap away in the selection bar's More
        // sheet so the five actions above fit a 360dp phone without truncating the destructive one.
        LumaToolbarAction(
            LumaIcons.Trash,
            photoActionLabel(PhotoAction.Delete, PhotoSpace.Library),
            onTrash,
            enabled = enabled,
            modifier = Modifier.weight(1f),
        )
    }
}

private fun PersistentSet<Long>.toggleId(id: Long): PersistentSet<Long> =
    if (id in this) remove(id) else add(id)

/**
 * The exact photos a collage may use from a person page, or null when this selection cannot make
 * one. Select-all is a scope, not an arrangement of chosen photos; the editor itself holds 2–9.
 */
internal fun personCollageSelection(selection: Set<Long>, allSelected: Boolean): List<Long>? {
    if (allSelected) return null
    if (selection.size !in 2..9) return null
    return selection.toList()
}

/** The ids and receipt facts pinned when Share was tapped, before the chooser opens. */
private class ShareRequest(
    val ids: LongArray,
    val facts: ShareFacts,
    val originalIds: LongArray = ids,
)

/** The library's share chooser. One attachment uses SEND; several use SEND_MULTIPLE. */
private fun android.content.Context.share(uris: List<String>) {
    val parsed = uris.map(Uri::parse)
    if (parsed.isEmpty()) return
    val intent =
        if (parsed.size == 1) {
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, parsed[0])
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE)
                .putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(parsed))
        }
    intent.type = "*/*"
    intent.clipData =
        ClipData.newRawUri(null, parsed[0]).apply {
            parsed.drop(1).forEach { addItem(ClipData.Item(it)) }
        }
    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    startActivity(Intent.createChooser(intent, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

private val MediaSelectionSaver: Saver<PersistentSet<Long>, LongArray> =
    Saver(save = { it.toLongArray() }, restore = { it.toList().toPersistentSet() })

/** One full page of lead time, so a fast scroll reaches page N+1 after it already landed. */
private const val PREFETCH_ITEMS = 120
private const val KEY_NAME = "name"
private const val KEY_REVIEW = "review"
private const val KEY_EMPTY = "empty"
private const val TYPE_HEADER = 1
private const val TYPE_PHOTO = 2
