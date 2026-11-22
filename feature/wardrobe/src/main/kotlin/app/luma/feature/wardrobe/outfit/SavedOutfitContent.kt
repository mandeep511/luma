package app.luma.feature.wardrobe.outfit

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.luma.core.model.GenerationResult
import app.luma.core.model.WardrobeItem
import app.luma.designsystem.component.LumaAiSuggestion
import app.luma.designsystem.component.LumaBottomSheet
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaDialog
import app.luma.designsystem.component.LumaIconButton
import app.luma.designsystem.component.LumaImage
import app.luma.designsystem.component.LumaLinkButton
import app.luma.designsystem.component.LumaListRow
import app.luma.designsystem.component.LumaSegmentedControl
import app.luma.designsystem.component.LumaSkeletonTile
import app.luma.designsystem.component.LumaStateKind
import app.luma.designsystem.component.LumaStatePanel
import app.luma.designsystem.component.lumaScrollIndicator
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.foundation.lumaClickable
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.wardrobe.TripCapsuleRoute
import app.luma.feature.wardrobe.WardrobeNavigator
import app.luma.feature.wardrobe.generation.CompareHint
import app.luma.feature.wardrobe.generation.GeneratedPreviewPane
import app.luma.feature.wardrobe.generation.GenerationOverlays
import app.luma.feature.wardrobe.generation.GenerationStatus
import app.luma.feature.wardrobe.generation.RunState
import app.luma.feature.wardrobe.generation.generating
import app.luma.feature.wardrobe.generation.handleRecovery
import app.luma.feature.wardrobe.generation.rememberGlint
import app.luma.feature.wardrobe.generation.rememberReferenceSheetState
import app.luma.feature.wardrobe.ui.LocalWardrobeImages
import app.luma.feature.wardrobe.ui.WardrobeScaffold

private val Tabs = listOf("Collage", "AI preview")

/** Saved outfit (screen 17) and generated preview (screen 20). */
@Composable
fun SavedOutfitContent(
    c: SavedOutfitController,
    nav: WardrobeNavigator,
    modifier: Modifier = Modifier,
) {
    var overflow by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    val referenceSheet = rememberReferenceSheetState()
    val outfit = c.outfit
    WardrobeScaffold(
        title = outfit?.name ?: "Outfit",
        subtitle = c.subtitle,
        onBack = nav.back,
        messages = c.messages,
        onOpenSettings = nav.openSettings,
        modifier = modifier,
        actions = {
            if (outfit != null)
                LumaIconButton(LumaIcons.MoreVert, "Outfit options", onClick = { overflow = true })
        },
        overlays = {
            if (c.generationEnabled) GenerationOverlays(c.generation, nav, referenceSheet)
            LumaBottomSheet(
                visible = overflow,
                onDismissRequest = { overflow = false },
                title = "Outfit",
            ) {
                LumaListRow(
                    title = "Edit outfit",
                    onClick = {
                        overflow = false
                        nav.builder(outfit = c.id)
                    },
                )
                LumaListRow(
                    title = "Trip capsule",
                    supporting = "A packing view from this outfit",
                    onClick = {
                        overflow = false
                        nav.navigate(TripCapsuleRoute(listOf(c.id.value)))
                    },
                )
                LumaListRow(
                    title = "Delete outfit",
                    supporting = "Items and photos stay",
                    onClick = {
                        overflow = false
                        confirmDelete = true
                    },
                )
            }
            if (confirmDelete) {
                LumaDialog(
                    title = "Delete this outfit?",
                    body = "Its items, photos and saved previews in your library stay.",
                    confirmLabel = "Delete",
                    destructive = true,
                    onConfirm = {
                        confirmDelete = false
                        c.delete()
                    },
                    onDismissRequest = { confirmDelete = false },
                )
            }
        },
    ) {
        when {
            c.removed != null ->
                LumaStatePanel(
                    kind = LumaStateKind.Empty,
                    title = "Outfit deleted",
                    body = "Its items and photos are untouched.",
                    action = { LumaButton("Undo", onClick = c::undoDelete) },
                    secondaryAction = {
                        LumaButton("Back", onClick = nav.back, style = LumaButtonStyle.Text)
                    },
                )
            !c.loaded ->
                LumaSkeletonTile(Modifier.fillMaxWidth().aspectRatio(COLLAGE_ASPECT).padding(16.dp))
            outfit == null ->
                LumaStatePanel(
                    kind = LumaStateKind.Unavailable,
                    title = "This outfit isn't here any more",
                    action = { LumaButton("Back", onClick = nav.back) },
                )
            else -> Body(c, nav)
        }
    }
}

@Composable
private fun Body(c: SavedOutfitController, nav: WardrobeNavigator) {
    val margin = LumaTheme.spacing.screenMargin
    val gen = c.generation
    val pieces = remember(c.outfit, c.items) { collagePieces(c.outfit?.pieces.orEmpty(), c.items) }
    val running = gen.run is RunState.Running
    val glint = rememberGlint(running)
    val collage: @Composable BoxScope.() -> Unit = {
        OutfitCollage(
            pieces,
            Modifier.generating(running, gen.progress, glint, LumaTheme.colors.accent),
        )
    }
    val scroll = rememberScrollState()
    Column(
        Modifier.fillMaxWidth()
            .verticalScroll(scroll)
            .lumaScrollIndicator(scroll)
            .padding(bottom = 24.dp)
    ) {
        if (c.generationEnabled) {
            LumaSegmentedControl(
                labels = Tabs,
                selectedIndex = c.tab.ordinal,
                onSelect = { c.selectTab(OutfitTab.entries[it]) },
                modifier = Modifier.padding(horizontal = margin, vertical = 4.dp),
            )
        }
        val frame =
            Modifier.fillMaxWidth()
                .padding(horizontal = margin, vertical = 8.dp)
                .background(LumaTheme.colors.surfaceTint, LumaTheme.shapes.card)
                .padding(12.dp)
        val shown = c.shown
        val previewTab = c.generationEnabled && c.tab == OutfitTab.AiPreview
        when {
            previewTab && shown != null -> {
                GeneratedPreviewPane(
                    shown,
                    collage,
                    frame.aspectRatio(COLLAGE_ASPECT),
                    revealed = !c.justMade,
                )
                PreviewDetails(c, shown)
            }
            previewTab -> {
                Box(frame, content = collage)
                if (!running) {
                    LumaText(
                        "No preview yet. The collage above is exact; a preview is a generated interpretation.",
                        style = LumaTheme.typography.body,
                        color = LumaTheme.colors.contentSecondary,
                        modifier = Modifier.padding(horizontal = margin),
                    )
                }
            }
            else -> Box(frame, content = collage)
        }
        if (c.generationEnabled) {
            GenerationStatus(
                gen,
                onRecovery = { handleRecovery(it, nav) { nav.builder(outfit = c.id) } },
                onOpenSettings = nav.openSettings,
            )
        }
        SourceItems(c.pieceItems, nav)
        if (!previewTab || shown == null) {
            LumaButton(
                "Edit outfit",
                onClick = { nav.builder(outfit = c.id) },
                style = LumaButtonStyle.Secondary,
                leadingIcon = LumaIcons.Pencil,
                modifier = Modifier.fillMaxWidth().padding(horizontal = margin, vertical = 4.dp),
            )
            if (c.generationEnabled && !running) {
                LumaText(
                    "Create a studio preview",
                    style = LumaTheme.typography.section,
                    modifier =
                        Modifier.padding(start = margin, end = margin, top = 16.dp, bottom = 4.dp)
                            .semantics { heading() },
                )
                LumaAiSuggestion(
                    title = "Choose generation method",
                    supporting = "Generated image; details may change",
                    onClick = gen::openChoice,
                    modifier = Modifier.padding(horizontal = margin),
                )
            }
        }
    }
}

@Composable
private fun PreviewDetails(c: SavedOutfitController, r: GenerationResult) {
    val margin = LumaTheme.spacing.screenMargin
    val gen = c.generation
    CompareHint(Modifier.padding(horizontal = margin, vertical = 4.dp))
    c.referenceLine(r)?.let {
        LumaText(
            it,
            style = LumaTheme.typography.body,
            color = LumaTheme.colors.contentSecondary,
            modifier = Modifier.padding(horizontal = margin),
        )
    }
    if (c.earlierReference(r)) {
        Row(
            Modifier.padding(start = margin, end = margin - 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LumaText(
                "Made with an earlier reference",
                style = LumaTheme.typography.body,
                color = LumaTheme.colors.contentSecondary,
                modifier = Modifier.weight(1f),
            )
            LumaLinkButton("Redo with current", onClick = c::redoWithCurrent)
        }
    }
    if (r.record.providerSignalsFound == true) {
        LumaText(
            "Provider watermark present, left as returned.",
            style = LumaTheme.typography.controlSmallRegular,
            color = LumaTheme.colors.contentSecondary,
            modifier = Modifier.padding(horizontal = margin, vertical = 2.dp),
        )
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = margin, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        LumaButton(
            "Save preview",
            onClick = { gen.saveToLibrary(r) },
            leadingIcon = LumaIcons.Download,
            modifier = Modifier.weight(1f),
        )
        LumaButton(
            "Retry",
            onClick = gen::openRetry,
            style = LumaButtonStyle.Secondary,
            leadingIcon = LumaIcons.Retry,
            enabled = gen.run !is RunState.Running,
        )
    }
}

/** "Source items" strip: exactly the outfit's items; the reference is never listed here. */
@Composable
private fun SourceItems(items: List<WardrobeItem>, nav: WardrobeNavigator) {
    val margin = LumaTheme.spacing.screenMargin
    val images = LocalWardrobeImages.current
    if (items.isEmpty()) return
    Row(
        Modifier.fillMaxWidth().padding(start = margin, end = margin - 8.dp, top = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LumaText(
            "Source items",
            style = LumaTheme.typography.section,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        LumaLinkButton("View source items", onClick = { nav.item(items.first().id) }, quiet = true)
    }
    val gutter = LumaTheme.layout.evidenceStrip.gutter
    Row(
        Modifier.padding(horizontal = margin, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(gutter),
    ) {
        for (item in items.take(4)) {
            LumaImage(
                images.cutout(item.cover, item.colorArgb),
                Modifier.weight(1f)
                    .aspectRatio(1f)
                    .lumaClickable(
                        shape = LumaTheme.shapes.image,
                        onClickLabel = "Open ${item.name}",
                        onClick = { nav.item(item.id) },
                    ),
                contentScale = ContentScale.Fit,
                placeholder = LumaTheme.colors.surfaceTint,
            )
        }
        repeat((3 - items.size).coerceAtLeast(0)) { Spacer(Modifier.weight(1f)) }
    }
    Spacer(Modifier.height(4.dp))
}
