package app.luma.feature.wardrobe.items

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import app.luma.core.model.Outfit
import app.luma.core.model.OutfitId
import app.luma.core.model.Ownership
import app.luma.core.model.WardrobeItem
import app.luma.core.model.WardrobeItemId
import app.luma.designsystem.component.LumaBanner
import app.luma.designsystem.component.LumaBottomSheet
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonSize
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaFilterChip
import app.luma.designsystem.component.LumaIconButton
import app.luma.designsystem.component.LumaIconWell
import app.luma.designsystem.component.LumaImage
import app.luma.designsystem.component.LumaListRow
import app.luma.designsystem.component.LumaSearchField
import app.luma.designsystem.component.LumaSegmentedControl
import app.luma.designsystem.component.LumaSkeletonGrid
import app.luma.designsystem.component.LumaStateKind
import app.luma.designsystem.component.LumaStateMaterial
import app.luma.designsystem.component.LumaStatePanel
import app.luma.designsystem.component.LumaWardrobeItemCard
import app.luma.designsystem.component.lumaScrollIndicator
import app.luma.designsystem.foundation.LumaIcon
import app.luma.designsystem.foundation.LumaSurface
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.foundation.lumaClickable
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.wardrobe.TripCapsuleRoute
import app.luma.feature.wardrobe.WardrobeFormat
import app.luma.feature.wardrobe.WardrobeNavigator
import app.luma.feature.wardrobe.WardrobeReviewRoute
import app.luma.feature.wardrobe.WardrobeSetupRoute
import app.luma.feature.wardrobe.outfit.OutfitCollage
import app.luma.feature.wardrobe.outfit.collagePieces
import app.luma.feature.wardrobe.reference.REFERENCE_SETTINGS_KEY
import app.luma.feature.wardrobe.ui.LocalWardrobeImages
import app.luma.feature.wardrobe.ui.WardrobeScaffold
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableMap

private val Tabs = listOf("Items", "Outfits")

/** Wardrobe home (screen 14). */
@Composable
fun ItemsContent(c: ItemsController, nav: WardrobeNavigator, modifier: Modifier = Modifier) {
    var overflow by rememberSaveable { mutableStateOf(false) }
    var categories by rememberSaveable { mutableStateOf(false) }
    WardrobeScaffold(
        title = "Wardrobe",
        onBack = nav.back,
        messages = c.messages,
        onOpenSettings = nav.openSettings,
        modifier = modifier,
        actions = {
            LumaIconButton(
                LumaIcons.Search,
                "Search wardrobe",
                onClick = { c.openSearch(!c.searchOpen) },
            )
            LumaIconButton(LumaIcons.MoreVert, "More options", onClick = { overflow = true })
        },
        bottomBar = { BottomBar(c, nav) },
        overlays = {
            FilterSheet(c)
            CategorySheet(categories, c, onDismiss = { categories = false })
            OverflowSheet(overflow, c.candidateCount, nav, onDismiss = { overflow = false })
        },
    ) {
        LumaSegmentedControl(
            labels = Tabs,
            selectedIndex = c.tab.ordinal,
            onSelect = { c.selectTab(WardrobeTab.entries[it]) },
            modifier =
                Modifier.padding(horizontal = LumaTheme.spacing.screenMargin, vertical = 4.dp),
        )
        if (c.searchOpen) {
            LumaSearchField(
                value = c.query,
                onValueChange = c::updateQuery,
                placeholder = "Search your wardrobe",
                onBack = { c.openSearch(false) },
                modifier =
                    Modifier.padding(horizontal = LumaTheme.spacing.screenMargin, vertical = 4.dp),
            )
        }
        when (c.tab) {
            WardrobeTab.Items -> ItemsTab(c, nav, onCategories = { categories = true })
            WardrobeTab.Outfits -> OutfitsTab(c, nav)
        }
    }
}

@Composable
private fun ItemsTab(c: ItemsController, nav: WardrobeNavigator, onCategories: () -> Unit) {
    val items = c.items
    val margin = LumaTheme.spacing.screenMargin
    if (c.candidateCount > 0 && c.selection == null) {
        LumaBanner(
            text = WardrobeFormat.count(c.candidateCount, "possible addition"),
            supporting = "Review them when you like",
            icon = LumaIcons.Hanger,
            onClick = { nav.navigate(WardrobeReviewRoute) },
            modifier = Modifier.padding(horizontal = margin, vertical = 4.dp),
        )
    }
    Row(
        Modifier.fillMaxWidth().padding(start = margin - 8.dp, end = margin - 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.lumaClickable(shape = LumaTheme.shapes.pill, onClick = onCategories)
                .padding(horizontal = 8.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LumaText(
                if (c.slots.size == 1) WardrobeFormat.slot(c.slots.first())
                else if (c.slots.isEmpty()) "All items" else "${c.slots.size} groups",
                style = LumaTheme.typography.controlRegular,
            )
            Spacer(Modifier.width(4.dp))
            LumaIcon(LumaIcons.ChevronDown, null, size = 18.dp)
        }
        Spacer(Modifier.weight(1f))
        LumaIconButton(
            LumaIcons.Filter,
            if (c.filtered) "Filters, on" else "Filters",
            onClick = { c.filtersOpen = true },
            tint = if (c.filtered) LumaTheme.colors.accent else LumaTheme.colors.content,
        )
    }
    when {
        items == null ->
            LumaSkeletonGrid(
                columns = 2,
                rows = 3,
                withLabels = true,
                modifier = Modifier.padding(horizontal = margin),
            )
        items.isEmpty() && c.filtered ->
            LumaStatePanel(
                kind = LumaStateKind.Empty,
                title = "Nothing matches",
                body = "Try fewer filters.",
                action = {
                    LumaButton(
                        "Clear filters",
                        onClick = c::clearFilters,
                        style = LumaButtonStyle.Secondary,
                    )
                },
            )
        items.isEmpty() ->
            LumaStatePanel(
                kind = LumaStateKind.Empty,
                title = "Your wardrobe starts here",
                body =
                    if (c.candidateCount > 0)
                        "Some clothes were found in your photos. Review them to add the ones that are yours."
                    else
                        "Choose yourself or a few photos, and the clothes in them are suggested for review.",
                material = LumaStateMaterial.Frames(cells = 4, columns = 2, emphasiseFirst = true),
                action = {
                    if (c.candidateCount > 0)
                        LumaButton("Review items", onClick = { nav.navigate(WardrobeReviewRoute) })
                    else
                        LumaButton(
                            "Set up wardrobe",
                            onClick = { nav.navigate(WardrobeSetupRoute) },
                        )
                },
            )
        else -> ItemGrid(items, c, nav)
    }
}

@Composable
private fun ItemGrid(
    items: ImmutableList<WardrobeItem>,
    c: ItemsController,
    nav: WardrobeNavigator,
) {
    val spec = LumaTheme.layout.wardrobeGrid
    val images = LocalWardrobeImages.current
    val selection = c.selection
    val grid = rememberLazyGridState()
    LazyVerticalGrid(
        columns = GridCells.Fixed(spec.columns),
        state = grid,
        contentPadding =
            PaddingValues(
                start = spec.outerInset,
                end = spec.outerInset,
                top = 4.dp,
                bottom = 24.dp,
            ),
        horizontalArrangement = Arrangement.spacedBy(spec.gutter),
        verticalArrangement = Arrangement.spacedBy(spec.gutter),
        modifier = Modifier.fillMaxSize().lumaScrollIndicator(grid, labelAt = { items.getOrNull(it)?.name }),
    ) {
        items(items, key = { it.id.value }, contentType = { "item" }) { item ->
            val selected = selection != null && item.id in selection
            LumaWardrobeItemCard(
                name = item.name,
                cutout = images.cutout(item.cover, item.colorArgb),
                source = if (selected) images.source(item.cover?.sourceMediaId) else null,
                selected = selected,
                onClick = { if (selection != null) c.toggle(item.id) else nav.item(item.id) },
                onLongClick = {
                    if (selection == null) c.startSelection(item.id) else c.toggle(item.id)
                },
            )
        }
    }
}

@Composable
private fun OutfitsTab(c: ItemsController, nav: WardrobeNavigator) {
    val outfits = c.outfits
    val margin = LumaTheme.spacing.screenMargin
    when {
        outfits == null ->
            LumaSkeletonGrid(
                columns = 2,
                rows = 2,
                withLabels = true,
                modifier = Modifier.padding(horizontal = margin),
            )
        outfits.isEmpty() ->
            LumaStatePanel(
                kind = LumaStateKind.Empty,
                title = "No outfits yet",
                body = "Pick a few items and they're arranged into an exact collage straight away.",
                action = { LumaButton("Create outfit", onClick = { nav.builder() }) },
            )
        else -> OutfitGrid(outfits, c.allItems, c, nav)
    }
}

@Composable
private fun OutfitGrid(
    outfits: ImmutableList<Outfit>,
    items: ImmutableMap<WardrobeItemId, WardrobeItem>,
    c: ItemsController,
    nav: WardrobeNavigator,
) {
    val spec = LumaTheme.layout.coverGrid
    val selection = c.outfitSelection
    val grid = rememberLazyGridState()
    LazyVerticalGrid(
        columns = GridCells.Fixed(spec.columns),
        state = grid,
        contentPadding =
            PaddingValues(
                start = spec.outerInset,
                end = spec.outerInset,
                top = 8.dp,
                bottom = 24.dp,
            ),
        horizontalArrangement = Arrangement.spacedBy(spec.gutter),
        verticalArrangement = Arrangement.spacedBy(spec.gutter),
        modifier = Modifier.fillMaxSize().lumaScrollIndicator(grid, labelAt = { outfits.getOrNull(it)?.name }),
    ) {
        items(outfits, key = { it.id.value }, contentType = { "outfit" }) { o ->
            val selected = selection != null && o.id in selection
            OutfitCard(
                o,
                items,
                selected,
                onClick = { if (selection != null) c.toggleOutfit(o.id) else nav.outfit(o.id) },
                onLongClick = {
                    if (selection == null) c.startOutfitSelection(o.id) else c.toggleOutfit(o.id)
                },
            )
        }
        if (selection == null && outfits.size > 1) {
            item(span = { GridItemSpan(maxLineSpan) }, key = "capsule", contentType = "capsule") {
                LumaListRow(
                    title = "Plan a trip",
                    supporting = "Pick outfits to see one packing list",
                    leading = { LumaIconWell(LumaIcons.Collection, size = 40.dp) },
                    showChevron = true,
                    onClick = { c.startOutfitSelection() },
                )
            }
        }
    }
}

@Composable
private fun OutfitCard(
    o: Outfit,
    items: ImmutableMap<WardrobeItemId, WardrobeItem>,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val colors = LumaTheme.colors
    val shape = LumaTheme.shapes.image
    Column {
        Box(
            Modifier.fillMaxWidth()
                .background(colors.surfaceTint, shape)
                .then(
                    if (selected) Modifier.border(2.dp, colors.selectionStroke, shape) else Modifier
                )
                .lumaClickable(shape = shape, onLongClick = onLongClick, onClick = onClick)
                .padding(8.dp)
        ) {
            OutfitCollage(remember(o.pieces, items) { collagePieces(o.pieces, items) })
            if (o.previews.isNotEmpty()) {
                LumaIcon(
                    LumaIcons.Sparkle,
                    "Has a generated preview",
                    tint = colors.accent,
                    size = 16.dp,
                    modifier = Modifier.align(Alignment.TopEnd),
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        LumaText(
            o.name,
            style = LumaTheme.typography.itemName,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        LumaText(
            WardrobeFormat.count(o.pieces.size, "item"),
            style = LumaTheme.typography.caption,
            color = colors.contentSecondary,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
}

@Composable
private fun BottomBar(c: ItemsController, nav: WardrobeNavigator) {
    val margin = LumaTheme.spacing.screenMargin
    when (c.tab) {
        WardrobeTab.Items -> {
            val selection = c.selection
            if (selection == null) {
                if (!c.items.isNullOrEmpty()) {
                    LumaButton(
                        "Create outfit",
                        onClick = { c.startSelection() },
                        style = LumaButtonStyle.Secondary,
                        leadingIcon = LumaIcons.Hanger,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = margin),
                    )
                }
            } else {
                SelectionTray(selection, c, nav)
            }
        }
        WardrobeTab.Outfits -> {
            val selection = c.outfitSelection ?: return
            TrayBar(
                text =
                    if (selection.isEmpty()) "Choose outfits for the trip"
                    else WardrobeFormat.count(selection.size, "outfit"),
                primary = "Trip capsule",
                enabled = selection.isNotEmpty(),
                onPrimary = {
                    nav.navigate(TripCapsuleRoute(selection.map(OutfitId::value)))
                    c.endOutfitSelection()
                },
                onClose = c::endOutfitSelection,
            )
        }
    }
}

/** The temporary outfit tray (screen 14): only during selection, never permanent builder chrome. */
@Composable
private fun SelectionTray(
    selection: ImmutableList<WardrobeItemId>,
    c: ItemsController,
    nav: WardrobeNavigator,
) {
    val images = LocalWardrobeImages.current
    val all = c.allItems
    Column {
        if (selection.isNotEmpty()) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = LumaTheme.spacing.screenMargin),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(bottom = 8.dp),
            ) {
                items(selection, key = { it.value }, contentType = { "tray" }) { id ->
                    val item = all[id]
                    LumaImage(
                        images.cutout(item?.cover, item?.colorArgb),
                        Modifier.size(52.dp)
                            .lumaClickable(
                                shape = LumaTheme.shapes.image,
                                onClick = { c.toggle(id) },
                            ),
                        contentScale = ContentScale.Fit,
                        placeholder = LumaTheme.colors.surfaceTint,
                    )
                }
            }
        }
        TrayBar(
            text =
                if (selection.isEmpty()) "Tap items to add them"
                else WardrobeFormat.count(selection.size, "item"),
            primary = "Build outfit",
            enabled = selection.isNotEmpty(),
            onPrimary = {
                nav.builder(selection)
                c.endSelection()
            },
            onClose = c::endSelection,
        )
    }
}

@Composable
private fun TrayBar(
    text: String,
    primary: String,
    enabled: Boolean,
    onPrimary: () -> Unit,
    onClose: () -> Unit,
) {
    LumaSurface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = LumaTheme.spacing.screenMargin),
        shape = LumaTheme.shapes.card,
        color = LumaTheme.colors.surfaceRaised,
    ) {
        Row(
            Modifier.padding(start = 4.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LumaIconButton(LumaIcons.Close, "Cancel selection", onClick = onClose)
            LumaText(text, style = LumaTheme.typography.bodyNumeric, modifier = Modifier.weight(1f))
            LumaButton(
                primary,
                onClick = onPrimary,
                enabled = enabled,
                size = LumaButtonSize.Compact,
            )
        }
    }
}

@Composable
private fun FilterSheet(c: ItemsController) {
    val margin = LumaTheme.spacing.screenMargin
    LumaBottomSheet(
        visible = c.filtersOpen,
        onDismissRequest = { c.filtersOpen = false },
        title = "Filters",
    ) {
        LumaText(
            "Filters",
            style = LumaTheme.typography.headline,
            modifier = Modifier.padding(horizontal = margin, vertical = 8.dp),
        )
        SheetLabel("Category")
        FlowRow(
            Modifier.padding(horizontal = margin),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (slot in ItemsController.FilterSlots) {
                LumaFilterChip(
                    WardrobeFormat.slot(slot),
                    slot in c.slots,
                    onSelectedChange = { c.toggleSlot(slot) },
                )
            }
        }
        SheetLabel("Ownership")
        FlowRow(
            Modifier.padding(horizontal = margin),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (o in Ownership.entries) {
                LumaFilterChip(
                    WardrobeFormat.ownership(o),
                    o in c.ownership,
                    onSelectedChange = { c.toggleOwnership(o) },
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = margin, vertical = 12.dp),
            horizontalArrangement = Arrangement.End,
        ) {
            LumaButton(
                "Clear",
                onClick = c::clearFilters,
                style = LumaButtonStyle.Text,
                enabled = c.filtered,
            )
            Spacer(Modifier.width(8.dp))
            LumaButton("Done", onClick = { c.filtersOpen = false })
        }
    }
}

@Composable
private fun SheetLabel(text: String) {
    LumaText(
        text,
        style = LumaTheme.typography.controlSmall,
        color = LumaTheme.colors.contentSecondary,
        modifier = Modifier.padding(horizontal = LumaTheme.spacing.screenMargin, vertical = 10.dp),
    )
}

@Composable
private fun CategorySheet(visible: Boolean, c: ItemsController, onDismiss: () -> Unit) {
    LumaBottomSheet(visible = visible, onDismissRequest = onDismiss, title = "Show") {
        LumaListRow(
            title = "All items",
            trailing = {
                if (c.slots.isEmpty())
                    LumaIcon(LumaIcons.Check, "Selected", tint = LumaTheme.colors.accent)
            },
            onClick = {
                c.showOnly(null)
                onDismiss()
            },
        )
        for (slot in ItemsController.FilterSlots) {
            LumaListRow(
                title = WardrobeFormat.slot(slot),
                trailing = {
                    if (c.slots.size == 1 && slot in c.slots)
                        LumaIcon(LumaIcons.Check, "Selected", tint = LumaTheme.colors.accent)
                },
                onClick = {
                    c.showOnly(slot)
                    onDismiss()
                },
            )
        }
    }
}

@Composable
private fun OverflowSheet(
    visible: Boolean,
    candidates: Int,
    nav: WardrobeNavigator,
    onDismiss: () -> Unit,
) {
    fun go(block: () -> Unit) {
        onDismiss()
        block()
    }
    LumaBottomSheet(visible = visible, onDismissRequest = onDismiss, title = "Wardrobe") {
        LumaListRow(
            title = "Review possible items",
            supporting =
                if (candidates > 0) WardrobeFormat.count(candidates, "item") + " waiting"
                else "Nothing waiting",
            leading = { LumaIconWell(LumaIcons.Hanger, size = 40.dp) },
            enabled = candidates > 0,
            onClick = { go { nav.navigate(WardrobeReviewRoute) } },
        )
        LumaListRow(
            title = "Find more clothes",
            supporting = "Choose whose clothes and which photos",
            leading = { LumaIconWell(LumaIcons.Image, size = 40.dp) },
            onClick = { go { nav.navigate(WardrobeSetupRoute) } },
        )
        LumaListRow(
            title = "Your reference",
            supporting = "Optional photos to see outfits on you",
            leading = { LumaIconWell(LumaIcons.Person, size = 40.dp) },
            onClick = { go { nav.picker() } },
        )
        LumaListRow(
            title = "Wardrobe settings",
            supporting = "Reference photo, image generation",
            leading = { LumaIconWell(LumaIcons.Lock, size = 40.dp) },
            showChevron = true,
            onClick = { go { nav.openSettings(REFERENCE_SETTINGS_KEY) } },
        )
    }
}
