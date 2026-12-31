package app.luma.feature.people.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.luma.core.model.FaceGroupingConsent
import app.luma.core.model.WaitReason
import app.luma.designsystem.component.LumaBanner
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaDialog
import app.luma.designsystem.component.LumaIconButton
import app.luma.designsystem.component.LumaLinkButton
import app.luma.designsystem.component.LumaProgressTone
import app.luma.designsystem.component.LumaSearchField
import app.luma.designsystem.component.LumaSkeletonGrid
import app.luma.designsystem.component.LumaStateKind
import app.luma.designsystem.component.LumaStateMaterial
import app.luma.designsystem.component.LumaStatePanel
import app.luma.designsystem.component.LumaStatePlacement
import app.luma.designsystem.component.LumaStatusLead
import app.luma.designsystem.component.LumaStatusLine
import app.luma.designsystem.component.LumaStatusLineDefaults
import app.luma.designsystem.component.LumaSwitchRow
import app.luma.designsystem.component.LumaTopAppBar
import app.luma.designsystem.component.lumaScrollIndicator
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaHapticEvent
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.people.R
import app.luma.feature.people.data.FaceImageLoader
import app.luma.feature.people.data.FaceIndexProgress
import app.luma.feature.people.model.PeopleGroupingMode
import app.luma.feature.people.model.PeopleGroupingState
import app.luma.feature.people.model.IndexScopeState
import app.luma.feature.people.model.PeopleList
import app.luma.feature.people.model.PeopleStage
import app.luma.feature.people.model.PeopleWait
import app.luma.feature.people.model.PersonCard
import app.luma.feature.people.model.fraction
import app.luma.feature.people.model.inProgress
import app.luma.feature.people.model.peopleGroupingState
import app.luma.feature.people.model.stablePeopleOrder
import app.luma.feature.people.model.wait
import java.text.NumberFormat
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.PersistentSet
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toPersistentSet
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Everything the People root can ask for. Built once per screen (remembered). */
@Immutable
internal class RootActions(
    val onBack: (() -> Unit)?,
    val onOpenPerson: (PersonCard) -> Unit,
    val onReview: () -> Unit,
    val onTurnOn: () -> Unit,
    /** Suspends until the decline is durable; the caller launches it. */
    val onNotNow: suspend () -> Unit,
    val onNameAFace: () -> Unit,
    val onOpenSettings: () -> Unit,
    val onMerge: (from: List<PersonCard>, into: PersonCard) -> Unit,
    val onHide: (List<PersonCard>) -> Unit,
    val onUnhide: (PersonCard) -> Unit,
    val onChooseMe: () -> Unit,
    val onPause: () -> Unit,
    val onResume: () -> Unit,
    val onTurnOff: (deleteData: Boolean) -> Unit,
    /** Display-only nearby photos; the preference persists and is off by default. */
    val onToggleNearby: (Boolean) -> Unit,
    /** Include or exclude a folder from on-device AI indexing. */
    val onSetFolderIndexed: (folderId: Long, indexed: Boolean) -> Unit = { _, _ -> },
)

/**
 * People root (mock 07, spec 07): title with search and options, "Review 4 matches", and the
 * 2-column person-cover grid, You first and then named people. Also every state: consent off, still
 * clustering (status line, covers fill frames as groups form), no groups yet, search with no match,
 * hidden people, and every folder out of AI scope. Long press selects covers for a whole-group merge
 * (its own review) or hide.
 *
 * Recomposition: [progress] is only read by the status line leaf and one `derivedStateOf` flag;
 * cells skip unless their own [PersonCard] changes.
 *
 * @param selectedId the person shown in the detail pane (list-detail), ringed in the grid.
 */
@Composable
internal fun PeopleRootContent(
    consent: FaceGroupingConsent?,
    list: PeopleList,
    reviewCount: Int,
    /** Read only by the menu switch; a toggle never recomposes the cover grid. */
    nearbyEnabled: State<Boolean>,
    progress: State<FaceIndexProgress>,
    stages: State<PeopleStage>,
    images: FaceImageLoader,
    actions: RootActions,
    modifier: Modifier = Modifier,
    selectedId: Long? = null,
    grid: LazyGridState = rememberLazyGridState(),
    indexScope: IndexScopeState = IndexScopeState.Loading,
) {
    PeopleProbe.hit(PeopleProbe.ROOT)
    var showHidden by rememberSaveable { mutableStateOf(false) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var selection by
        rememberSaveable(stateSaver = SelectionSaver) { mutableStateOf(persistentSetOf<Long>()) }
    var menuOpen by rememberSaveable { mutableStateOf(false) }
    var mergeOpen by rememberSaveable { mutableStateOf(false) }
    var confirmOff by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var indexScopeOpen by rememberSaveable { mutableStateOf(false) }
    // "Not now" owns the gate until the consent write commits (the pop must not cancel it).
    var notNowBusy by rememberSaveable { mutableStateOf(false) }
    // Merge motion (motion.md): covers being folded in, and the one receiving them.
    var absorbing by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var landing by remember { mutableLongStateOf(NO_ID) }
    val scope = rememberCoroutineScope()
    val reduced = LumaTheme.motion.reduced
    val view = LocalView.current
    val haptics = LumaTheme.haptics
    // Search is a task of its own: focus the field so the keyboard opens with it.
    val searchFocus = remember { FocusRequester() }
    LaunchedEffect(searching) {
        if (searching) runCatching { searchFocus.requestFocus() }
    }

    val clustering by remember(progress) { derivedStateOf { !progress.value.complete } }
    // Structural equality means the root only reacts when regrouping starts or stops, never to a
    // progress-stage tick that the leaf status line already handles.
    val grouping by
        remember(list.loaded, stages) {
            derivedStateOf { peopleGroupingState(list.loaded, stages.value) }
        }
    val source = if (showHidden) list.hidden else list.people
    val filtered: ImmutableList<PersonCard> =
        remember(source, query, searching) {
            val q = query.trim()
            if (!searching || q.isEmpty()) source
            else source.filter { it.name?.contains(q, ignoreCase = true) == true }.toImmutableList()
        }
    // Freeze the unnamed order for this visit: background count ticks must not move a card under
    // the finger between pointer-down and pointer-up. Named people stay first; new groups append.
    var lastOrder by remember { mutableStateOf<List<Long>>(emptyList()) }
    val shown =
        remember(filtered, lastOrder) { stablePeopleOrder(lastOrder, filtered).toImmutableList() }
    LaunchedEffect(shown) { lastOrder = shown.map { it.key } }
    val selectionMode = selection.isNotEmpty()

    BackHandler(enabled = selectionMode || searching || showHidden) {
        when {
            selectionMode -> selection = persistentSetOf()
            searching -> {
                searching = false
                query = ""
            }
            else -> showHidden = false
        }
    }

    Box(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            when {
                selectionMode ->
                    // The ordinary bar with a different voice, not a shorter contextual bar: the
                    // cover grid keeps its exact position when selection opens.
                    LumaTopAppBar(
                        title =
                            pluralStringResource(
                                R.plurals.people_selected,
                                selection.size,
                                selection.size,
                            ),
                        onBack = { selection = persistentSetOf() },
                        backContentDescription = stringResource(R.string.people_cancel_selection),
                        navigationIcon = LumaIcons.Close,
                    ) {
                        if (showHidden) {
                            LumaButton(
                                stringResource(R.string.people_show),
                                onClick = {
                                    source.filter { it.key in selection }.forEach(actions.onUnhide)
                                    selection = persistentSetOf()
                                },
                                style = LumaButtonStyle.Text,
                            )
                        } else {
                            LumaButton(
                                stringResource(R.string.people_hide),
                                onClick = {
                                    actions.onHide(source.filter { it.key in selection })
                                    selection = persistentSetOf()
                                },
                                style = LumaButtonStyle.Text,
                            )
                            LumaButton(
                                stringResource(R.string.people_merge),
                                onClick = { mergeOpen = true },
                                enabled = selection.size >= 2,
                                style = LumaButtonStyle.Text,
                            )
                        }
                    }
                searching ->
                    LumaSearchField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = stringResource(R.string.people_search_placeholder),
                        onBack = {
                            searching = false
                            query = ""
                        },
                        focusRequester = searchFocus,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                else ->
                    LumaTopAppBar(
                        title =
                            stringResource(
                                if (showHidden) R.string.people_hidden_title
                                else R.string.people_title
                            ),
                        onBack = if (showHidden) ({ showHidden = false }) else actions.onBack,
                        backContentDescription = stringResource(R.string.people_back),
                    ) {
                        if (consent == FaceGroupingConsent.Granted) {
                            LumaIconButton(
                                LumaIcons.Search,
                                stringResource(R.string.people_search),
                                onClick = {
                                    searching = true
                                },
                            )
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

            when (consent) {
                // The first answer is one read away. Paint the contact-sheet skeleton under the
                // same bar; the gate or the grid then replaces it without a blank frame.
                null ->
                    LumaSkeletonGrid(
                        modifier =
                            Modifier.fillMaxSize()
                                .padding(WindowInsets.navigationBars.asPaddingValues())
                                .padding(top = 8.dp),
                        columns = 2,
                        rows = 3,
                        withLabels = true,
                    )
                FaceGroupingConsent.Granted ->
                    if (list.loaded) {
                        PeopleGrid(
                            shown = shown,
                            showReview = !showHidden && !searching && reviewCount > 0,
                            reviewCount = reviewCount,
                            // A rebuild over an existing grid is an inline lead; an empty grid
                            // gets the full panel below instead, so the two never repeat.
                            showStatus = !showHidden && !searching && shown.isNotEmpty(),
                            scopeOff = !showHidden && !searching && indexScope.noneEnabled && shown.isNotEmpty(),
                            onOpenScope = { indexScopeOpen = true },
                            progress = progress,
                            stages = stages,
                            images = images,
                            grid = grid,
                            selection = selection,
                            selectedId = selectedId,
                            absorbing = absorbing,
                            landing = landing,
                            onOpen = { card ->
                                // A cover that is mid-merge is already being folded away; a tap
                                // there must not open a group that is about to disappear.
                                if (card.key !in absorbing) {
                                    if (selectionMode) {
                                        selection = selection.toggle(card.key)
                                        haptics.perform(
                                            view,
                                            if (card.key in selection) LumaHapticEvent.SelectionOn
                                            else LumaHapticEvent.SelectionOff,
                                        )
                                    } else actions.onOpenPerson(card)
                                }
                            },
                            onLongPress = { card ->
                                if (!selectionMode)
                                    haptics.perform(view, LumaHapticEvent.SelectionStart)
                                selection = selection.add(card.key)
                            },
                            onReview = actions.onReview,
                            onPause = actions.onPause,
                            onResume = actions.onResume,
                            empty = {
                                when {
                                    searching && query.isNotBlank() ->
                                        LumaStatePanel(
                                            kind = LumaStateKind.Empty,
                                            title =
                                                stringResource(
                                                    R.string.people_search_empty,
                                                    query.trim(),
                                                ),
                                            body =
                                                stringResource(R.string.people_search_empty_body),
                                            icon = LumaIcons.Search,
                                        )
                                    showHidden ->
                                        LumaStatePanel(
                                            kind = LumaStateKind.Empty,
                                            title =
                                                stringResource(R.string.people_hidden_empty_title),
                                            body =
                                                stringResource(R.string.people_hidden_empty_body),
                                            icon = LumaIcons.People,
                                        )
                                    indexScope.noneEnabled ->
                                        LumaStatePanel(
                                            kind = LumaStateKind.Empty,
                                            title =
                                                stringResource(R.string.people_no_indexed_folders_title),
                                            body =
                                                stringResource(R.string.people_no_indexed_folders_body),
                                            material = CoverFrames,
                                            placement = LumaStatePlacement.LowerStart,
                                            modifier = Modifier.fillMaxSize(),
                                            action = {
                                                LumaButton(
                                                    stringResource(R.string.people_index_scope_title),
                                                    onClick = { indexScopeOpen = true },
                                                )
                                            },
                                        )
                                    grouping.mode != PeopleGroupingMode.None ->
                                        RegroupingPanel(grouping)
                                    clustering ->
                                        LumaStatePanel(
                                            kind = LumaStateKind.Partial,
                                            title =
                                                stringResource(
                                                    R.string.people_clustering_first_title
                                                ),
                                            body =
                                                stringResource(
                                                    R.string.people_clustering_first_body
                                                ),
                                            material = CoverFrames,
                                            placement = LumaStatePlacement.LowerStart,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    else ->
                                        LumaStatePanel(
                                            kind = LumaStateKind.Empty,
                                            title = stringResource(R.string.people_none_title),
                                            body = stringResource(R.string.people_none_body),
                                            material = CoverFrames,
                                            placement = LumaStatePlacement.LowerStart,
                                            modifier = Modifier.fillMaxSize(),
                                            action = {
                                                LumaButton(
                                                    stringResource(R.string.people_name_a_face),
                                                    onClick = actions.onNameAFace,
                                                )
                                            },
                                            secondaryAction = {
                                                LumaButton(
                                                    stringResource(R.string.people_settings),
                                                    onClick = actions.onOpenSettings,
                                                    style = LumaButtonStyle.Text,
                                                )
                                            },
                                        )
                                }
                            },
                        )
                    } else if (grouping.mode == PeopleGroupingMode.FullPage) {
                        // The first list has not arrived while the stored vectors are being
                        // regrouped: say so instead of drawing a blank surface.
                        RegroupingPanel(
                            grouping,
                            Modifier.fillMaxSize()
                                .padding(WindowInsets.navigationBars.asPaddingValues()),
                        )
                    } else {
                        // The first page is one indexed read away. Show the contact-sheet shape it
                        // will become instead of an empty surface, so the page has already painted
                        // when the names land (no blank frame, no layout jump).
                        LumaSkeletonGrid(
                            modifier =
                                Modifier.fillMaxSize()
                                    .padding(WindowInsets.navigationBars.asPaddingValues())
                                    .padding(top = 8.dp),
                            columns = 2,
                            rows = 3,
                            withLabels = true,
                        )
                    }
                else ->
                    // faces_off: NotAsked or Declined. Nothing runs until the user says yes.
                    LumaStatePanel(
                        kind = LumaStateKind.Empty,
                        title = stringResource(R.string.people_faces_off_title),
                        body = stringResource(R.string.people_faces_off_body),
                        material = CoverFrames,
                        placement = LumaStatePlacement.LowerStart,
                        modifier =
                            Modifier.fillMaxSize()
                                .padding(WindowInsets.navigationBars.asPaddingValues()),
                        action = {
                            LumaButton(
                                stringResource(R.string.people_faces_off_primary),
                                onClick = actions.onTurnOn,
                            )
                        },
                        secondaryAction =
                            if (consent == FaceGroupingConsent.NotAsked) {
                                {
                                    LumaButton(
                                        stringResource(R.string.people_not_now),
                                        onClick = {
                                            if (!notNowBusy)
                                                scope.launch {
                                                    notNowBusy = true
                                                    actions.onNotNow()
                                                    notNowBusy = false
                                                }
                                        },
                                        enabled = !notNowBusy,
                                        style = LumaButtonStyle.Text,
                                    )
                                }
                            } else null,
                    )
            }
        }

        MenuSheet(visible = menuOpen, onDismiss = { menuOpen = false }) {
            if (!showHidden) {
                val format = remember { NumberFormat.getIntegerInstance() }
                val scopeSupporting =
                    when {
                        !indexScope.loaded -> null
                        indexScope.total == 0 -> stringResource(R.string.people_index_scope_no_folders)
                        indexScope.enabled == indexScope.total ->
                            pluralStringResource(
                                R.plurals.people_index_scope_folders,
                                indexScope.total,
                                format.format(indexScope.total),
                                format.format(indexScope.total),
                            )
                        else ->
                            pluralStringResource(
                                R.plurals.people_index_scope_folders,
                                indexScope.total,
                                format.format(indexScope.enabled),
                                format.format(indexScope.total),
                            )
                    }
                SheetRow(
                    stringResource(R.string.people_menu_hidden),
                    onClick = {
                        menuOpen = false
                        showHidden = true
                    },
                    icon = LumaIcons.Lock,
                    supporting =
                        if (list.hidden.isEmpty()) null
                        else NumberFormat.getIntegerInstance().format(list.hidden.size),
                )
                SheetRow(
                    stringResource(R.string.people_menu_index_folders),
                    onClick = {
                        menuOpen = false
                        indexScopeOpen = true
                    },
                    icon = LumaIcons.Folder,
                    supporting = scopeSupporting,
                )
                LumaSwitchRow(
                    title = stringResource(R.string.people_nearby_toggle),
                    checked = nearbyEnabled.value,
                    onCheckedChange = actions.onToggleNearby,
                    supporting = stringResource(R.string.people_nearby_toggle_supporting),
                    icon = LumaIcons.Clock,
                )
            }
            SheetRow(
                stringResource(R.string.people_menu_choose_me),
                onClick = {
                    menuOpen = false
                    actions.onChooseMe()
                },
                icon = LumaIcons.Person,
            )
            if (clustering) {
                val paused = progress.value.paused
                SheetRow(
                    stringResource(
                        if (paused) R.string.people_menu_resume else R.string.people_menu_pause
                    ),
                    onClick = {
                        menuOpen = false
                        if (paused) actions.onResume() else actions.onPause()
                    },
                    icon = if (paused) LumaIcons.Play else LumaIcons.Pause,
                )
            }
            SheetRow(
                stringResource(R.string.people_menu_turn_off),
                onClick = {
                    menuOpen = false
                    confirmOff = true
                },
                icon = LumaIcons.Close,
            )
            SheetRow(
                stringResource(R.string.people_menu_delete),
                onClick = {
                    menuOpen = false
                    confirmDelete = true
                },
                icon = LumaIcons.Trash,
                destructive = true,
            )
        }

        val chosen =
            remember(selection, source) { source.filter { it.key in selection }.toImmutableList() }
        MergeSheet(
            visible = mergeOpen,
            people = chosen,
            images = images,
            onMerge = { into ->
                mergeOpen = false
                val from = chosen.filter { it.key != into.key }
                selection = persistentSetOf()
                if (reduced) {
                    actions.onMerge(from, into)
                } else {
                    absorbing = from.mapTo(HashSet()) { it.key }
                    landing = into.key
                    scope.launch {
                        // The absorbed covers glide out first; the commit then reflows the grid.
                        // NonCancellable: leaving People mid-glide must never drop the merge.
                        withContext(NonCancellable) {
                            delay(MERGE_GLIDE_MS)
                            actions.onMerge(from, into)
                            delay(MERGE_SETTLE_MS)
                            absorbing = emptySet()
                            landing = NO_ID
                        }
                    }
                }
            },
            onDismiss = { mergeOpen = false },
        )

        if (confirmOff) {
            LumaDialog(
                title = stringResource(R.string.people_turn_off_title),
                body = stringResource(R.string.people_turn_off_body),
                confirmLabel = stringResource(R.string.people_turn_off_confirm),
                dismissLabel = stringResource(R.string.people_cancel),
                icon = LumaIcons.People,
                onConfirm = {
                    confirmOff = false
                    actions.onTurnOff(false)
                },
                onDismissRequest = { confirmOff = false },
            )
        }
        if (confirmDelete) {
            LumaDialog(
                title = stringResource(R.string.people_delete_title),
                body = stringResource(R.string.people_delete_body),
                confirmLabel = stringResource(R.string.people_delete_confirm),
                dismissLabel = stringResource(R.string.people_cancel),
                icon = LumaIcons.Trash,
                destructive = true,
                onConfirm = {
                    confirmDelete = false
                    actions.onTurnOff(true)
                },
                onDismissRequest = { confirmDelete = false },
            )
        }
        IndexedFoldersSheet(
            visible = indexScopeOpen,
            scope = indexScope,
            onSetIndexed = actions.onSetFolderIndexed,
            onDismiss = { indexScopeOpen = false },
        )
    }
}

/** The cover grid with its full-width header rows. */
@Composable
private fun PeopleGrid(
    shown: ImmutableList<PersonCard>,
    showReview: Boolean,
    reviewCount: Int,
    showStatus: Boolean,
    scopeOff: Boolean,
    onOpenScope: () -> Unit,
    progress: State<FaceIndexProgress>,
    stages: State<PeopleStage>,
    images: FaceImageLoader,
    grid: LazyGridState,
    selection: PersistentSet<Long>,
    selectedId: Long?,
    absorbing: Set<Long>,
    landing: Long,
    onOpen: (PersonCard) -> Unit,
    onLongPress: (PersonCard) -> Unit,
    onReview: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    empty: @Composable () -> Unit,
) {
    val spec = LumaTheme.layout.coverGrid
    val density = LocalDensity.current
    var coverPx by remember { mutableIntStateOf(0) }
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val selectionMode = selection.isNotEmpty()
    val unnamed = stringResource(R.string.people_unnamed)
    val you = stringResource(R.string.people_you)
    // The grid puts the status and review banners before the covers; labels must line up with
    // those rows, not with the cover list.
    val headerCount =
        (if (scopeOff) 1 else 0) +
            (if (showStatus && stages.value != PeopleStage.Nothing) 1 else 0) +
            (if (showReview) 1 else 0)
    PrefetchFaceCovers(grid, shown, headerCount, images, coverPx, spec.columns)
    Box(Modifier.fillMaxSize()) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(spec.columns),
            state = grid,
            modifier =
                Modifier.fillMaxSize()
                    .lumaScrollIndicator(
                        state = grid,
                        insetEnd = bottom + 96.dp,
                        labelAt = { index ->
                            shown.getOrNull(index - headerCount)?.let {
                                it.name ?: if (it.isMe) you else unnamed
                            }
                        },
                    )
                    .onSizeChanged { size ->
                        val inner =
                            size.width -
                                with(density) { (spec.outerInset * 2 + spec.gutter).roundToPx() }
                        val px = (inner / spec.columns).coerceAtLeast(0)
                        if (px != coverPx) coverPx = px
                    },
            contentPadding =
                PaddingValues(
                    start = spec.outerInset,
                    end = spec.outerInset,
                    top = 4.dp,
                    bottom = bottom + 96.dp,
                ),
            horizontalArrangement = Arrangement.spacedBy(spec.gutter),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            if (scopeOff) {
                item(
                    key = KEY_SCOPE_OFF,
                    span = { GridItemSpan(maxLineSpan) },
                    contentType = TYPE_SCOPE_OFF,
                ) {
                    LumaBanner(
                        text = stringResource(R.string.people_no_indexed_folders_title),
                        supporting =
                            stringResource(R.string.people_no_indexed_folders_banner),
                        icon = LumaIcons.Folder,
                        onClick = onOpenScope,
                        modifier = Modifier.animateItem(),
                    )
                }
            }
            if (showStatus && stages.value != PeopleStage.Nothing) {
                item(
                    key = KEY_STATUS,
                    span = { GridItemSpan(maxLineSpan) },
                    contentType = TYPE_STATUS,
                ) {
                    PeopleStatusLine(progress, stages, onPause, onResume, Modifier.animateItem())
                }
            }
            if (showReview) {
                item(
                    key = KEY_REVIEW,
                    span = { GridItemSpan(maxLineSpan) },
                    contentType = TYPE_REVIEW,
                ) {
                    LumaBanner(
                        text =
                            pluralStringResource(
                                R.plurals.people_review_matches,
                                reviewCount,
                                reviewCount,
                            ),
                        supporting = stringResource(R.string.people_review_supporting),
                        icon = LumaIcons.People,
                        onClick = onReview,
                        modifier = Modifier.animateItem(),
                    )
                }
            }
            items(shown, key = { it.key }, contentType = { TYPE_COVER }) { card ->
                PersonCoverCell(
                    card = card,
                    images = images,
                    coverPx = coverPx,
                    onClick = { onOpen(card) },
                    onLongClick = { onLongPress(card) },
                    selectionMode = selectionMode,
                    selected = card.key in selection || (!selectionMode && card.key == selectedId),
                    mergeRole =
                        when (card.key) {
                            landing -> MergeRole.Landing
                            in absorbing -> MergeRole.Absorbing
                            else -> MergeRole.None
                        },
                    // Merge reflow: FLIP on glide (placement only; never animates layout size).
                    modifier = Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null),
                )
            }
        }
        if (shown.isEmpty()) {
            Box(
                Modifier.fillMaxSize().padding(top = if (showStatus || showReview) 72.dp else 0.dp)
            ) {
                empty()
            }
        }
    }
}

/**
 * The rebuild copy for both surfaces: one line of what is happening, one honest supporting line.
 * The count is the catalog's real learned-face count and is omitted when it is not positive.
 */
@Composable
private fun regroupingBody(grouping: PeopleGroupingState): String {
    val format = remember { NumberFormat.getIntegerInstance() }
    val faces = grouping.faces
    return if (faces == null) {
        stringResource(R.string.people_stage_regrouping_body)
    } else {
        pluralStringResource(
            R.plurals.people_stage_regrouping_faces,
            faces,
            format.format(faces),
        )
    }
}

/** Full-page rebuild state: no list has arrived, so the message is the page. */
@Composable
private fun RegroupingPanel(grouping: PeopleGroupingState, modifier: Modifier = Modifier) {
    LumaStatePanel(
        kind = LumaStateKind.Partial,
        title = stringResource(R.string.people_stage_regrouping),
        body = regroupingBody(grouping),
        material = CoverFrames,
        placement = LumaStatePlacement.LowerStart,
        modifier = modifier,
        // A real wait with no known percentage: one indeterminate line, not a fake bar. It also
        // tells the eye that the page is alive while the grid stays useful.
        action = {
            LumaStatusLine(
                text = AnnotatedString(stringResource(R.string.people_stage_regrouping_working)),
                lead = LumaStatusLead.Indeterminate(),
            )
        },
    )
}

/**
 * `people_clustering`: the honest two-stage status. Detection (photos scanned) and learning
 * (identity vectors) are different stages, so they get different numbers and only the active one
 * gets the determinate ring. While detection runs, the second line states both real counts; while
 * learning runs, it explains why groups already exist. Both complete is a quiet check line, never a
 * full bar.
 *
 * Recomposition: [progress] and [stages] are passed as `State` and read only in this item's derived
 * text/lead; a tick never recomposes the grid.
 */
@Composable
internal fun PeopleStatusLine(
    progress: State<FaceIndexProgress>,
    stages: State<PeopleStage>,
    onPause: () -> Unit,
    onResume: () -> Unit,
    modifier: Modifier = Modifier,
) {
    PeopleProbe.hit(PeopleProbe.STATUS)
    val resources = LocalContext.current.resources
    val colors = LumaTheme.colors
    val emphasis = remember(colors) { LumaStatusLineDefaults.emphasis(colors) }
    val format = remember { NumberFormat.getIntegerInstance() }

    val stage = stages.value
    if (stage == PeopleStage.Nothing) return

    if (stage is PeopleStage.Regrouping) {
        // A rebuild keeps the stale grid useful, so this is a lead above it, not a blank page.
        // No fraction exists: the ring is indeterminate and only the real face count is shown.
        val grouping =
            PeopleGroupingState(
                PeopleGroupingMode.AboveGrid,
                stage.faces.takeIf { it > 0 },
            )
        val title =
            remember(stage, resources) {
                AnnotatedString(resources.getString(R.string.people_stage_regrouping))
            }
        val lead = remember { LumaStatusLead.Indeterminate(LumaProgressTone.Acquiring) }
        Column(modifier.fillMaxWidth()) {
            LumaStatusLine(text = title, lead = lead, modifier = Modifier.fillMaxWidth())
            LumaText(
                AnnotatedString(regroupingBody(grouping)),
                style = LumaTheme.typography.bodyNumeric,
                color = LumaTheme.colors.contentSecondary,
                modifier = Modifier.padding(start = 28.dp, end = 16.dp, bottom = 4.dp),
            )
        }
        return
    }

    if (!stage.inProgress()) {
        val text =
            remember(stage, resources) {
                AnnotatedString(
                    resources.getString(
                        when (stage) {
                            is PeopleStage.ModelMissing -> R.string.people_stage_model_missing
                            else -> R.string.people_stage_up_to_date
                        }
                    )
                )
            }
        val lead =
            remember(stage) {
                if (stage is PeopleStage.ModelMissing) LumaStatusLead.ErrorGlyph(LumaIcons.Alert)
                else LumaStatusLead.Glyph(LumaIcons.Check)
            }
        LumaStatusLine(text = text, lead = lead, modifier = modifier.fillMaxWidth())
        return
    }

    val text: State<AnnotatedString> =
        remember(stages, resources, emphasis) {
            derivedStateOf {
                val s = stages.value
                val hold = s.wait()
                buildAnnotatedString {
                    append(
                        resources.getString(
                            when (hold) {
                                null ->
                                    if (s is PeopleStage.Scanning)
                                        R.string.people_stage_scanning_prefix
                                    else R.string.people_stage_learning_prefix
                                else -> waitPrefix(hold, scanning = s is PeopleStage.Scanning)
                            }
                        )
                    )
                    withStyle(emphasis) {
                        when (s) {
                            is PeopleStage.Scanning ->
                                append(
                                    resources.getQuantityString(
                                        R.plurals.people_stage_scanning_count,
                                        s.photos,
                                        format.format(s.scanned),
                                        format.format(s.photos),
                                    )
                                )
                            is PeopleStage.Learning ->
                                append(
                                    resources.getQuantityString(
                                        R.plurals.people_stage_learning_count,
                                        s.detected,
                                        format.format(s.learned),
                                        format.format(s.detected),
                                    )
                                )
                            else -> Unit
                        }
                    }
                }
            }
        }
    // A held stage (waiting for a device condition or paused) keeps its real fraction but drops
    // the success tone: the ring is a position, not a promise that it is moving. Keyed on the
    // hold, so a running/wait transition rebuilds the lead while progress ticks do not.
    val hold = stage.wait()
    val lead =
        remember(stages, hold) {
            LumaStatusLead.Progress(
                { stages.value.fraction() },
                if (hold != null) LumaProgressTone.Held else LumaProgressTone.Learning,
            )
        }
    val paused by remember(progress) { derivedStateOf { progress.value.paused } }

    Column(modifier.fillMaxWidth()) {
        LumaStatusLine(
            text = { text.value },
            lead = lead,
            modifier = Modifier.fillMaxWidth(),
            action = {
                LumaLinkButton(
                    stringResource(if (paused) R.string.people_resume else R.string.people_pause),
                    onClick = if (paused) onResume else onPause,
                )
            },
        )
        val supporting: State<AnnotatedString?> =
            remember(stages, resources, emphasis) {
                derivedStateOf {
                    when (val s = stages.value) {
                        is PeopleStage.Scanning ->
                            AnnotatedString(
                                resources.getQuantityString(
                                    R.plurals.people_stage_faces_so_far,
                                    s.found,
                                    format.format(s.found),
                                    format.format(s.learned),
                                )
                            )
                        is PeopleStage.Learning ->
                            AnnotatedString(resources.getString(R.string.people_stage_partial))
                        else -> null
                    }
                }
            }
        supporting.value?.let {
            LumaText(
                it,
                style = LumaTheme.typography.bodyNumeric,
                color = LumaTheme.colors.contentSecondary,
                modifier = Modifier.padding(start = 28.dp, end = 16.dp, bottom = 4.dp),
            )
        }
    }
}

/**
 * The wait prefix names the runtime's real reason, not a generic "grouping". [scanning] only picks
 * the paused wording: the counts after the prefix already say which stage is held.
 */
private fun waitPrefix(wait: PeopleWait, scanning: Boolean): Int =
    when (wait) {
        PeopleWait.Paused ->
            if (scanning) R.string.people_stage_scanning_paused_prefix
            else R.string.people_stage_learning_paused_prefix
        is PeopleWait.Waiting ->
            when (wait.reason) {
                WaitReason.Charger -> R.string.people_stage_wait_charger_prefix
                WaitReason.BatteryLow -> R.string.people_stage_wait_battery_prefix
                WaitReason.PowerSaver -> R.string.people_stage_wait_power_saver_prefix
                WaitReason.Thermal -> R.string.people_stage_wait_thermal_prefix
                WaitReason.DeviceInUse -> R.string.people_stage_wait_device_in_use_prefix
                WaitReason.Model -> R.string.people_stage_wait_model_prefix
                WaitReason.Consent -> R.string.people_stage_wait_consent_prefix
                WaitReason.Storage -> R.string.people_stage_wait_storage_prefix
            }
    }

private fun PersistentSet<Long>.toggle(id: Long): PersistentSet<Long> =
    if (id in this) remove(id) else add(id)

private val SelectionSaver: Saver<PersistentSet<Long>, LongArray> =
    Saver(save = { it.toLongArray() }, restore = { it.toList().toPersistentSet() })

/**
 * Copy-only state material. Four blank cover frames read as "still loading" in the empty,
 * clustering and faces-off states (emulator walk, 12 November 2026); a state panel should look like
 * an answer, not a skeleton.
 */
internal val CoverFrames: LumaStateMaterial = LumaStateMaterial.None

internal const val NO_ID = Long.MIN_VALUE
private const val MERGE_GLIDE_MS = 300L
private const val MERGE_SETTLE_MS = 450L
private const val KEY_STATUS = "status"
private const val KEY_REVIEW = "review"
private const val KEY_SCOPE_OFF = "scope-off"
private const val TYPE_STATUS = 1
private const val TYPE_REVIEW = 2
private const val TYPE_COVER = 3
private const val TYPE_SCOPE_OFF = 4
