package app.luma.feature.wardrobe.item

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.luma.core.model.GarmentCategory
import app.luma.core.model.Ownership
import app.luma.core.model.WardrobeItem
import app.luma.designsystem.component.LumaAiSuggestion
import app.luma.designsystem.component.LumaBottomSheet
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaDialog
import app.luma.designsystem.component.LumaDivider
import app.luma.designsystem.component.LumaFilterChip
import app.luma.designsystem.component.LumaIconButton
import app.luma.designsystem.component.LumaImage
import app.luma.designsystem.component.LumaLabelChip
import app.luma.designsystem.component.LumaLinkButton
import app.luma.designsystem.component.LumaListRow
import app.luma.designsystem.component.LumaRadioCard
import app.luma.designsystem.component.LumaSegment
import app.luma.designsystem.component.LumaSegmentedControl
import app.luma.designsystem.component.LumaSkeletonTile
import app.luma.designsystem.component.LumaStateKind
import app.luma.designsystem.component.LumaStatePanel
import app.luma.designsystem.component.LumaTextField
import app.luma.designsystem.component.LumaWardrobeItemCard
import app.luma.designsystem.component.lumaScrollIndicator
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.foundation.lumaClickable
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.wardrobe.WardrobeFormat
import app.luma.feature.wardrobe.WardrobeNavigator
import app.luma.feature.wardrobe.generation.CompareHint
import app.luma.feature.wardrobe.generation.GeneratedPreviewPane
import app.luma.feature.wardrobe.generation.GenerationController
import app.luma.feature.wardrobe.generation.GenerationOverlays
import app.luma.feature.wardrobe.generation.GenerationStatus
import app.luma.feature.wardrobe.generation.RunState
import app.luma.feature.wardrobe.generation.generating
import app.luma.feature.wardrobe.generation.handleRecovery
import app.luma.feature.wardrobe.generation.rememberGlint
import app.luma.feature.wardrobe.generation.rememberReferenceSheetState
import app.luma.feature.wardrobe.items.ItemsController
import app.luma.feature.wardrobe.ui.LocalWardrobeImages
import app.luma.feature.wardrobe.ui.WardrobeScaffold

private val Representations =
    listOf(
        LumaSegment("Source"),
        LumaSegment("Cutout"),
        LumaSegment("Studio", supporting = "Optional"),
    )

/** Item detail (screen 15). */
@Composable
fun ItemDetailContent(
    c: ItemDetailController,
    nav: WardrobeNavigator,
    modifier: Modifier = Modifier,
) {
    var overflow by rememberSaveable { mutableStateOf(false) }
    val referenceSheet = rememberReferenceSheetState()
    val item = c.item
    val gen = c.generation
    WardrobeScaffold(
        title = item?.name ?: "Item",
        onBack = nav.back,
        messages = c.messages,
        onOpenSettings = nav.openSettings,
        modifier = modifier,
        actions = {
            if (item != null)
                LumaIconButton(LumaIcons.MoreVert, "Item options", onClick = { overflow = true })
        },
        overlays = {
            if (item != null) {
                ItemSheets(c, item, overflow, onOverflowDismiss = { overflow = false })
                if (gen != null && c.generationEnabled) GenerationOverlays(gen, nav, referenceSheet)
            }
        },
    ) {
        when {
            c.removed != null ->
                LumaStatePanel(
                    kind = LumaStateKind.Empty,
                    title = "Removed from your wardrobe",
                    body = "Its photos are untouched.",
                    action = { LumaButton("Undo", onClick = c::undoRemove) },
                    secondaryAction = {
                        LumaButton("Back", onClick = nav.back, style = LumaButtonStyle.Text)
                    },
                )
            !c.loaded ->
                LumaSkeletonTile(
                    Modifier.fillMaxWidth().aspectRatio(1f).padding(LumaTheme.spacing.screenMargin)
                )
            item == null ->
                LumaStatePanel(
                    kind = LumaStateKind.Unavailable,
                    title = "This item isn't here any more",
                    body = "It may have been merged or removed. Your photos are untouched.",
                    action = { LumaButton("Back", onClick = nav.back) },
                )
            else -> Detail(c, item, gen, nav)
        }
    }
}

@Composable
private fun Detail(
    c: ItemDetailController,
    item: WardrobeItem,
    gen: GenerationController?,
    nav: WardrobeNavigator,
) {
    val margin = LumaTheme.spacing.screenMargin
    val images = LocalWardrobeImages.current
    val scroll = rememberScrollState()
    Column(
        Modifier.fillMaxWidth()
            .verticalScroll(scroll)
            .lumaScrollIndicator(scroll)
            .padding(bottom = 24.dp)
    ) {
        LumaSegmentedControl(
            segments = Representations,
            selectedIndex = c.representation.ordinal,
            onSelect = { c.show(Representation.entries[it]) },
            modifier = Modifier.padding(horizontal = margin, vertical = 4.dp),
        )
        Box(
            Modifier.fillMaxWidth().padding(horizontal = margin, vertical = 8.dp).aspectRatio(1f),
            contentAlignment = Alignment.Center,
        ) {
            when (c.representation) {
                Representation.Cutout ->
                    LumaImage(
                        images.cutout(item.cover, item.colorArgb),
                        Modifier.fillMaxSize(),
                        contentScale = ContentScale.Fit,
                        placeholder = LumaTheme.colors.surfaceTint,
                    )
                Representation.Source -> {
                    val obs = c.observations.getOrNull(c.sourceIndex)
                    LumaImage(
                        images.source(obs?.mediaId ?: item.cover?.sourceMediaId),
                        Modifier.fillMaxSize()
                            .lumaClickable(
                                shape = LumaTheme.shapes.image,
                                onClickLabel = "Open photo",
                                onClick = {
                                    (obs?.mediaId ?: item.cover?.sourceMediaId)?.let(nav.openMedia)
                                },
                            ),
                    )
                }
                Representation.Studio -> Studio(c, item, gen)
            }
        }
        if (c.representation == Representation.Studio && gen != null && c.generationEnabled) {
            GenerationStatus(
                gen,
                onRecovery = { handleRecovery(it, nav) },
                onOpenSettings = nav.openSettings,
            )
            val r = gen.run
            if (r !is RunState.Running) {
                if (r is RunState.Done) CompareHint(Modifier.padding(horizontal = margin))
                LumaAiSuggestion(
                    title =
                        if (r is RunState.Done) "Make another studio preview"
                        else "Create a studio preview",
                    supporting = "Generated image; details may change",
                    onClick = gen::openChoice,
                    dashed = r !is RunState.Done,
                    modifier = Modifier.padding(horizontal = margin, vertical = 8.dp),
                )
            }
        }
        Evidence(c, item, nav)
        Row(
            Modifier.padding(horizontal = margin, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LumaButton(
                "Use in outfit",
                onClick = { nav.builder(listOf(item.id)) },
                leadingIcon = LumaIcons.Hanger,
                modifier = Modifier.weight(1f),
            )
            LumaButton(
                "Find similar",
                onClick = c::findSimilar,
                style = LumaButtonStyle.Secondary,
                leadingIcon = LumaIcons.ImageQuery,
                modifier = Modifier.weight(1f),
            )
        }
        Similar(c, nav)
        Details(c, item)
    }
}

@Composable
private fun Studio(c: ItemDetailController, item: WardrobeItem, gen: GenerationController?) {
    val images = LocalWardrobeImages.current
    if (gen == null || !c.generationEnabled) {
        LumaStatePanel(
            kind = LumaStateKind.Unavailable,
            title = "Studio previews are off",
            body = "Turn on image generation in Settings to make one. The cutout stays the cover.",
        )
        return
    }
    val run = gen.run
    val cutout: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit = {
        val glint = rememberGlint(run is RunState.Running)
        LumaImage(
            images.cutout(item.cover, item.colorArgb),
            Modifier.fillMaxSize()
                .generating(run is RunState.Running, gen.progress, glint, LumaTheme.colors.accent),
            contentScale = ContentScale.Fit,
            placeholder = LumaTheme.colors.surfaceTint,
        )
    }
    if (run is RunState.Done) {
        GeneratedPreviewPane(run.result, collage = cutout, modifier = Modifier.fillMaxSize())
    } else {
        Box(Modifier.fillMaxSize(), content = cutout)
    }
}

@Composable
private fun Evidence(c: ItemDetailController, item: WardrobeItem, nav: WardrobeNavigator) {
    val margin = LumaTheme.spacing.screenMargin
    val images = LocalWardrobeImages.current
    val seen = item.seenInPhotos
    Row(
        Modifier.fillMaxWidth().padding(start = margin, end = margin - 8.dp, top = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LumaText(
            if (seen == 0) "Not seen in photos yet"
            else "Seen in ${WardrobeFormat.count(seen, "photo")}",
            style = LumaTheme.typography.section,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        if (c.observations.isNotEmpty())
            LumaLinkButton("View photos", onClick = { c.showSource(0) })
    }
    val strip = c.observations.take(3)
    if (strip.isNotEmpty()) {
        val gutter = LumaTheme.layout.evidenceStrip.gutter
        Row(
            Modifier.padding(horizontal = margin, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(gutter),
        ) {
            strip.forEachIndexed { i, obs ->
                LumaImage(
                    images.source(obs.mediaId),
                    Modifier.weight(1f)
                        .aspectRatio(1f)
                        .lumaClickable(
                            shape = LumaTheme.shapes.image,
                            onClickLabel = "Show source",
                            onLongClickLabel = "Open photo",
                            onLongClick = { nav.openMedia(obs.mediaId) },
                            onClick = { c.showSource(i) },
                        ),
                )
            }
            repeat(3 - strip.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun Similar(c: ItemDetailController, nav: WardrobeNavigator) {
    val list = c.similar ?: return
    val images = LocalWardrobeImages.current
    val margin = LumaTheme.spacing.screenMargin
    LumaText(
        if (list.isEmpty()) "Nothing similar yet" else "Similar in your wardrobe",
        style = LumaTheme.typography.title,
        modifier = Modifier.padding(horizontal = margin, vertical = 8.dp),
    )
    if (list.isEmpty()) return
    LazyRow(
        contentPadding = PaddingValues(horizontal = margin),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(list, key = { it.id.value }, contentType = { "item" }) { s ->
            LumaWardrobeItemCard(
                name = s.name,
                cutout = images.cutout(s.cover, s.colorArgb),
                onClick = { nav.item(s.id) },
                modifier = Modifier.width(120.dp),
            )
        }
    }
}

@Composable
private fun Details(c: ItemDetailController, item: WardrobeItem) {
    val margin = LumaTheme.spacing.screenMargin
    LumaDivider(Modifier.padding(vertical = 12.dp), inset = margin)
    LumaText(
        "Item details",
        style = LumaTheme.typography.section,
        modifier = Modifier.padding(horizontal = margin).semantics { heading() },
    )
    Row(
        Modifier.padding(horizontal = margin, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        LumaLabelChip(WardrobeFormat.ownership(item.ownership))
        LumaLabelChip(WardrobeFormat.slot(item.category.slot))
        LumaLabelChip(WardrobeFormat.categoryOf(item))
        item.notes?.let { LumaLabelChip(it) }
    }
    LumaListRow(
        title = "Ownership",
        supporting = WardrobeFormat.ownership(item.ownership),
        showChevron = true,
        onClick = { c.ownershipOpen = true },
    )
    LumaListRow(
        title = "Category",
        supporting = WardrobeFormat.categoryOf(item),
        showChevron = true,
        onClick = { c.categoryOpen = true },
    )
}

@Composable
private fun ItemSheets(
    c: ItemDetailController,
    item: WardrobeItem,
    overflow: Boolean,
    onOverflowDismiss: () -> Unit,
) {
    var confirmRemove by rememberSaveable { mutableStateOf(false) }
    LumaBottomSheet(visible = overflow, onDismissRequest = onOverflowDismiss, title = item.name) {
        LumaListRow(
            title = "Rename",
            onClick = {
                onOverflowDismiss()
                c.renaming = true
            },
        )
        LumaListRow(
            title = "Change category",
            onClick = {
                onOverflowDismiss()
                c.categoryOpen = true
            },
        )
        LumaListRow(
            title = "Owned, borrowed or retired",
            onClick = {
                onOverflowDismiss()
                c.ownershipOpen = true
            },
        )
        LumaListRow(
            title = "Remove from wardrobe",
            supporting = "Photos stay in your gallery",
            onClick = {
                onOverflowDismiss()
                confirmRemove = true
            },
        )
    }
    LumaBottomSheet(
        visible = c.ownershipOpen,
        onDismissRequest = { c.ownershipOpen = false },
        title = "Ownership",
    ) {
        Column(
            Modifier.padding(horizontal = LumaTheme.spacing.screenMargin),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (o in Ownership.entries) {
                LumaRadioCard(
                    title = WardrobeFormat.ownership(o),
                    supporting =
                        when (o) {
                            Ownership.Owned -> "Yours, ready to wear"
                            Ownership.Borrowed -> "Someone else's; kept with its memories"
                            Ownership.Retired -> "No longer worn; hidden from the grid, photos stay"
                        },
                    selected = item.ownership == o,
                    onClick = { c.setOwnership(o) },
                )
            }
            Spacer(Modifier.height(8.dp))
        }
    }
    LumaBottomSheet(
        visible = c.categoryOpen,
        onDismissRequest = { c.categoryOpen = false },
        title = "Category",
    ) {
        Column(Modifier.padding(bottom = 8.dp)) {
            for (slot in ItemsController.FilterSlots) {
                val list = GarmentCategory.entries.filter { it.slot == slot }
                if (list.isEmpty()) continue
                LumaText(
                    WardrobeFormat.slot(slot),
                    style = LumaTheme.typography.controlSmall,
                    color = LumaTheme.colors.contentSecondary,
                    modifier =
                        Modifier.padding(
                            horizontal = LumaTheme.spacing.screenMargin,
                            vertical = 6.dp,
                        ),
                )
                androidx.compose.foundation.layout.FlowRow(
                    Modifier.padding(horizontal = LumaTheme.spacing.screenMargin),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (cat in list) LumaFilterChip(
                        WardrobeFormat.category(cat),
                        item.category == cat,
                        onSelectedChange = { c.setCategory(cat) },
                    )
                }
            }
        }
    }
    if (c.renaming) {
        var draft by rememberSaveable(item.id.value) { mutableStateOf(item.name) }
        LumaDialog(
            title = "Rename",
            confirmLabel = "Save",
            onConfirm = { c.rename(draft) },
            onDismissRequest = { c.renaming = false },
            details = {
                LumaTextField(value = draft, onValueChange = { draft = it }, label = "Name")
            },
        )
    }
    if (confirmRemove) {
        LumaDialog(
            title = "Remove ${item.name}?",
            body =
                "It leaves your wardrobe and outfits. The photos it came from stay in your gallery.",
            confirmLabel = "Remove",
            destructive = true,
            onConfirm = {
                confirmRemove = false
                c.remove()
            },
            onDismissRequest = { confirmRemove = false },
        )
    }
}
