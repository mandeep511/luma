package app.luma.feature.wardrobe.outfit

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.luma.core.model.WardrobeItem
import app.luma.designsystem.component.LumaAddTile
import app.luma.designsystem.component.LumaAiSuggestion
import app.luma.designsystem.component.LumaBottomSheet
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonSize
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaDialog
import app.luma.designsystem.component.LumaLinkButton
import app.luma.designsystem.component.LumaReferenceChip
import app.luma.designsystem.component.LumaReferenceStatus
import app.luma.designsystem.component.LumaReferenceVariant
import app.luma.designsystem.component.LumaStateKind
import app.luma.designsystem.component.LumaStateMaterial
import app.luma.designsystem.component.LumaStatePanel
import app.luma.designsystem.component.LumaTextField
import app.luma.designsystem.component.LumaWardrobeItemCard
import app.luma.designsystem.component.lumaScrollIndicator
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.wardrobe.WardrobeFormat
import app.luma.feature.wardrobe.WardrobeNavigator
import app.luma.feature.wardrobe.generation.GeneratedPreviewPane
import app.luma.feature.wardrobe.generation.GenerationController
import app.luma.feature.wardrobe.generation.GenerationOverlays
import app.luma.feature.wardrobe.generation.GenerationStatus
import app.luma.feature.wardrobe.generation.RunState
import app.luma.feature.wardrobe.generation.generating
import app.luma.feature.wardrobe.generation.handleRecovery
import app.luma.feature.wardrobe.generation.openReference
import app.luma.feature.wardrobe.generation.rememberGlint
import app.luma.feature.wardrobe.generation.rememberReferenceSheetState
import app.luma.feature.wardrobe.ui.LocalWardrobeImages
import app.luma.feature.wardrobe.ui.WardrobeScaffold

/** Outfit builder (screen 16). */
@Composable
fun OutfitBuilderContent(
    c: BuilderController,
    nav: WardrobeNavigator,
    modifier: Modifier = Modifier,
) {
    var confirmLeave by rememberSaveable { mutableStateOf(false) }
    val referenceSheet = rememberReferenceSheetState()
    val leave: () -> Unit = {
        if (c.dirty) {
            confirmLeave = true
        } else {
            nav.back()
        }
    }
    BackHandler(enabled = c.dirty) { confirmLeave = true }
    WardrobeScaffold(
        title = c.name,
        onBack = leave,
        messages = c.messages,
        onOpenSettings = nav.openSettings,
        modifier = modifier,
        actions = {
            LumaButton(
                "Save",
                onClick = { c.save() },
                enabled = c.pieces.isNotEmpty(),
                loading = c.saving,
                style = LumaButtonStyle.Secondary,
                size = LumaButtonSize.Compact,
            )
            Spacer(Modifier.width(8.dp))
        },
        overlays = {
            AddSheet(c)
            SwapSheet(c)
            if (c.generationEnabled) GenerationOverlays(c.generation, nav, referenceSheet)
            if (c.nameOpen) {
                var draft by rememberSaveable { mutableStateOf(c.name) }
                LumaDialog(
                    title = "Name this outfit",
                    confirmLabel = "Done",
                    onConfirm = {
                        c.name = draft.trim().ifEmpty { c.name }
                        c.nameOpen = false
                    },
                    onDismissRequest = { c.nameOpen = false },
                    details = {
                        LumaTextField(value = draft, onValueChange = { draft = it }, label = "Name")
                    },
                )
            }
            if (confirmLeave) {
                LumaDialog(
                    title = "Leave without saving?",
                    body = "This outfit isn't saved yet.",
                    confirmLabel = "Discard",
                    destructive = true,
                    dismissLabel = "Keep editing",
                    onConfirm = {
                        confirmLeave = false
                        nav.back()
                    },
                    onDismissRequest = { confirmLeave = false },
                )
            }
        },
    ) {
        Body(c, nav, onReference = { openReference(c.generation, referenceSheet, nav) })
    }
}

@Composable
private fun Body(c: BuilderController, nav: WardrobeNavigator, onReference: () -> Unit) {
    val margin = LumaTheme.spacing.screenMargin
    val gen = c.generation
    val scroll = rememberScrollState()
    Column(
        Modifier.fillMaxWidth()
            .verticalScroll(scroll)
            .lumaScrollIndicator(scroll)
            .padding(bottom = 16.dp)
    ) {
        Row(
            Modifier.padding(start = margin, end = margin - 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                LumaText(
                    WardrobeFormat.count(c.pieces.size, "item"),
                    style = LumaTheme.typography.titleNumeric,
                )
                LumaText(
                    "Exact cutouts",
                    style = LumaTheme.typography.body,
                    color = LumaTheme.colors.contentSecondary,
                )
            }
            LumaLinkButton("Rename", onClick = { c.nameOpen = true }, quiet = true)
        }
        Canvas(c)
        if (c.generationEnabled) {
            GenerationStatus(
                gen,
                onRecovery = { handleRecovery(it, nav) },
                onOpenSettings = nav.openSettings,
            )
            if (gen.run !is RunState.Running && c.pieces.isNotEmpty()) AiRow(c, gen, onReference)
        }
        val sel = c.selectedItem
        if (sel != null) {
            Row(
                Modifier.padding(horizontal = margin, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LumaButton(
                    "Swap ${sel.name.lowercase()}",
                    onClick = { c.swapOpen = true },
                    style = LumaButtonStyle.Secondary,
                    leadingIcon = LumaIcons.Swap,
                    modifier = Modifier.weight(1f),
                )
                val pinned = c.pieces.firstOrNull { it.itemId == sel.id }?.pinned == true
                LumaButton(
                    if (pinned) "Unpin" else "Pin item",
                    onClick = { c.togglePin(sel.id) },
                    style = LumaButtonStyle.Secondary,
                    leadingIcon = LumaIcons.Pin,
                    modifier = Modifier.weight(1f),
                )
            }
            Row(Modifier.padding(horizontal = margin - 8.dp)) {
                if (c.pieces.size > 2)
                    LumaLinkButton("Pin the rest", onClick = c::pinRest, quiet = true)
                LumaLinkButton(
                    "Remove ${sel.name.lowercase()}",
                    onClick = { c.remove(sel.id) },
                    quiet = true,
                )
            }
        }
        Tray(c)
    }
}

@Composable
private fun Canvas(c: BuilderController) {
    val margin = LumaTheme.spacing.screenMargin
    val gen = c.generation
    val run = gen.run
    val collagePieces = remember(c.pieces, c.items) { collagePieces(c.pieces, c.items) }
    val canvasModifier = Modifier.fillMaxWidth().padding(horizontal = margin, vertical = 8.dp)
    if (c.pieces.isEmpty()) {
        LumaStatePanel(
            kind = LumaStateKind.Empty,
            title = "Start with one piece",
            body = "Add items and they're placed straight away.",
            material = LumaStateMaterial.SingleFrame(0.8f),
            action = { LumaButton("Add item", onClick = { c.addOpen = true }) },
        )
        return
    }
    val glint = rememberGlint(run is RunState.Running)
    val collage: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit = {
        OutfitCollage(
            collagePieces,
            Modifier.generating(
                run is RunState.Running,
                gen.progress,
                glint,
                LumaTheme.colors.accent,
            ),
            selected = c.selected,
            onPieceClick = if (run is RunState.Done) null else c::select,
        )
    }
    if (run is RunState.Done) {
        Column {
            GeneratedPreviewPane(run.result, collage, canvasModifier.aspectRatio(COLLAGE_ASPECT))
            Row(Modifier.padding(horizontal = margin - 8.dp)) {
                LumaLinkButton("Back to collage", onClick = gen::clearResult, quiet = true)
                LumaLinkButton("Save preview", onClick = { gen.saveToLibrary(run.result) })
            }
        }
    } else {
        Box(canvasModifier, content = collage)
    }
}

@Composable
private fun AiRow(c: BuilderController, gen: GenerationController, onReference: () -> Unit) {
    val margin = LumaTheme.spacing.screenMargin
    val ref = gen.reference
    // No reference yet shows the None chip only until the user skipped it once.
    val showChip = !(ref.status == LumaReferenceStatus.None && c.referenceSkipped)
    val images = LocalWardrobeImages.current
    Row(
        Modifier.padding(horizontal = margin, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LumaAiSuggestion(
            title = "Preview with AI",
            supporting = gen.resultLabel + " · optional",
            onClick = gen::openChoice,
            modifier = Modifier.weight(1f),
        )
        if (showChip) {
            Spacer(Modifier.width(8.dp))
            LumaReferenceChip(
                status = ref.status,
                included = gen.include,
                onIncludedChange = gen::updateInclude,
                onClick = onReference,
                variant = LumaReferenceVariant.Avatar,
                photo = images.reference(ref.photo),
                sendingProgress = gen.progress,
            )
        }
    }
}

@Composable
private fun Tray(c: BuilderController) {
    val images = LocalWardrobeImages.current
    val margin = LumaTheme.spacing.screenMargin
    val pieceItems =
        remember(c.pieces, c.items) {
            c.pieces.mapNotNull { p -> c.items[p.itemId]?.let { it to p.pinned } }
        }
    LazyRow(
        contentPadding = PaddingValues(horizontal = margin, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(pieceItems, key = { it.first.id.value }, contentType = { "piece" }) { (item, pinned)
            ->
            LumaWardrobeItemCard(
                name = null,
                cutout = images.cutout(item.cover, item.colorArgb),
                selected = item.id == c.selected,
                pinned = pinned,
                onClick = { c.select(item.id) },
                modifier = Modifier.width(84.dp),
            )
        }
        item(key = "add", contentType = "add") {
            LumaAddTile(
                "Add item",
                onClick = { c.addOpen = true },
                modifier = Modifier.width(84.dp).aspectRatio(0.84f),
            )
        }
    }
}

@Composable
private fun AddSheet(c: BuilderController) {
    val list =
        remember(c.items, c.pieces) {
            val have = c.pieces.mapTo(HashSet()) { it.itemId }
            c.items.values.filter {
                it.id !in have && it.ownership != app.luma.core.model.Ownership.Retired
            }
        }
    PickerSheet(
        "Add item",
        c.addOpen,
        list,
        onDismiss = { c.addOpen = false },
        onPick = { c.add(it.id) },
    )
}

@Composable
private fun SwapSheet(c: BuilderController) {
    val sel = c.selectedItem
    val list = remember(c.items, c.pieces, sel) { c.swapCandidates() }
    PickerSheet(
        if (sel != null) "Swap ${sel.name.lowercase()}" else "Swap",
        c.swapOpen,
        list,
        onDismiss = { c.swapOpen = false },
        onPick = { c.swap(it.id) },
        empty = "Nothing else of this kind yet.",
    )
}

@Composable
private fun PickerSheet(
    title: String,
    visible: Boolean,
    items: List<WardrobeItem>,
    onDismiss: () -> Unit,
    onPick: (WardrobeItem) -> Unit,
    empty: String = "Everything is already in this outfit.",
) {
    val images = LocalWardrobeImages.current
    LumaBottomSheet(visible = visible, onDismissRequest = onDismiss, title = title) {
        LumaText(
            title,
            style = LumaTheme.typography.headline,
            modifier =
                Modifier.padding(horizontal = LumaTheme.spacing.screenMargin, vertical = 8.dp),
        )
        if (items.isEmpty()) {
            LumaText(
                empty,
                style = LumaTheme.typography.body,
                color = LumaTheme.colors.contentSecondary,
                modifier = Modifier.padding(LumaTheme.spacing.screenMargin),
            )
            Spacer(Modifier.height(16.dp))
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                contentPadding = PaddingValues(16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.heightIn(max = 460.dp),
            ) {
                items(items, key = { it.id.value }, contentType = { "item" }) { item ->
                    LumaWardrobeItemCard(
                        name = item.name,
                        cutout = images.cutout(item.cover, item.colorArgb),
                        onClick = { onPick(item) },
                    )
                }
            }
        }
    }
}
