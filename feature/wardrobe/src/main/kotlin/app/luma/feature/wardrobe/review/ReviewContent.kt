package app.luma.feature.wardrobe.review

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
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
import androidx.compose.ui.unit.dp
import app.luma.core.model.GarmentCategory
import app.luma.core.model.GarmentObservation
import app.luma.designsystem.component.LumaBottomSheet
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaFilterChip
import app.luma.designsystem.component.LumaIconButton
import app.luma.designsystem.component.LumaImage
import app.luma.designsystem.component.LumaLinkButton
import app.luma.designsystem.component.LumaListRow
import app.luma.designsystem.component.LumaSkeletonTile
import app.luma.designsystem.component.LumaStateKind
import app.luma.designsystem.component.LumaStatePanel
import app.luma.designsystem.component.LumaTextField
import app.luma.designsystem.component.LumaWardrobeItemCard
import app.luma.designsystem.component.lumaScrollIndicator
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.wardrobe.WardrobeFormat
import app.luma.feature.wardrobe.WardrobeNavigator
import app.luma.feature.wardrobe.items.ItemsController
import app.luma.feature.wardrobe.ui.LocalWardrobeImages
import app.luma.feature.wardrobe.ui.WardrobeScaffold

/** Wardrobe review (screen 13): source evidence stays reachable at every candidate. */
@Composable
fun ReviewContent(c: ReviewController, nav: WardrobeNavigator, modifier: Modifier = Modifier) {
    var overflow by rememberSaveable { mutableStateOf(false) }
    val current = c.current
    WardrobeScaffold(
        title = "Review items",
        subtitle = if (current != null) "${c.position} of ${c.total}" else null,
        onBack = nav.back,
        messages = c.messages,
        onOpenSettings = nav.openSettings,
        modifier = modifier,
        actions = {
            if (current != null)
                LumaIconButton(LumaIcons.MoreVert, "More choices", onClick = { overflow = true })
        },
        overlays = {
            SameAsSheet(c)
            CategorySheet(c)
            LumaBottomSheet(
                visible = overflow,
                onDismissRequest = { overflow = false },
                title = "More choices",
            ) {
                LumaListRow(
                    title = "Not clothing",
                    supporting = "It's not a garment. The photo stays as it is.",
                    onClick = {
                        overflow = false
                        c.notClothing()
                    },
                )
            }
        },
    ) {
        when {
            c.candidates == null ->
                LumaSkeletonTile(
                    Modifier.fillMaxWidth().aspectRatio(1f).padding(LumaTheme.spacing.screenMargin)
                )
            current == null ->
                LumaStatePanel(
                    kind = LumaStateKind.Empty,
                    title = "All reviewed",
                    body = "New possibilities appear here quietly as more photos are checked.",
                    action = { LumaButton("Open wardrobe", onClick = nav.back) },
                )
            else -> Candidate(current, c, nav)
        }
    }
}

@Composable
private fun Candidate(obs: GarmentObservation, c: ReviewController, nav: WardrobeNavigator) {
    val images = LocalWardrobeImages.current
    val margin = LumaTheme.spacing.screenMargin
    val scroll = rememberScrollState()
    Column(
        Modifier.fillMaxWidth()
            .verticalScroll(scroll)
            .lumaScrollIndicator(scroll)
            .padding(bottom = 16.dp)
    ) {
        LumaImage(
            images.cutout(obs.cutout, null),
            Modifier.fillMaxWidth().aspectRatio(1.05f).padding(horizontal = margin),
            contentScale = ContentScale.Fit,
            placeholder = LumaTheme.colors.surfaceTint,
        )
        Spacer(Modifier.height(12.dp))
        Row(Modifier.padding(horizontal = margin), verticalAlignment = Alignment.CenterVertically) {
            LumaImage(images.source(obs.mediaId), Modifier.size(width = 148.dp, height = 84.dp))
            Spacer(Modifier.width(16.dp))
            Column {
                LumaText(c.caption ?: " ", style = LumaTheme.typography.body, maxLines = 1)
                LumaLinkButton("View photo", onClick = { nav.openMedia(obs.mediaId) })
            }
        }
        Spacer(Modifier.height(12.dp))
        if (c.editingName) {
            LumaTextField(
                value = c.name,
                onValueChange = c::rename,
                label = "Name",
                modifier = Modifier.fillMaxWidth().padding(horizontal = margin),
            )
        } else {
            Row(
                Modifier.padding(start = margin, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LumaText(
                    c.name.ifEmpty { "Unnamed item" },
                    style = LumaTheme.typography.headline,
                    modifier = Modifier.weight(1f),
                )
                LumaIconButton(LumaIcons.Pencil, "Edit name", onClick = { c.editingName = true })
            }
        }
        Row(
            Modifier.padding(horizontal = margin - 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LumaLinkButton(
                c.category?.let { WardrobeFormat.category(it) } ?: "Choose a category",
                onClick = { c.categoryOpen = true },
                quiet = true,
            )
        }
        LumaText(
            "Confirm this belongs in your wardrobe.",
            style = LumaTheme.typography.body,
            color = LumaTheme.colors.contentSecondary,
            modifier = Modifier.padding(horizontal = margin),
        )
        Spacer(Modifier.height(16.dp))
        LumaButton(
            "Add item",
            onClick = c::add,
            leadingIcon = LumaIcons.PlusCircle,
            enabled = !c.busy,
            modifier = Modifier.fillMaxWidth().padding(horizontal = margin),
        )
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier.padding(horizontal = margin),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LumaButton(
                "Same item",
                onClick = { c.sameAsOpen = true },
                style = LumaButtonStyle.Secondary,
                leadingIcon = LumaIcons.Link,
                enabled = !c.busy && c.items.isNotEmpty(),
                modifier = Modifier.weight(1f),
            )
            // Not mine is a dismissal reason, not a deletion: no trash glyph.
            LumaButton(
                "Not mine",
                onClick = c::notMine,
                style = LumaButtonStyle.Secondary,
                leadingIcon = LumaIcons.Close,
                enabled = !c.busy,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun SameAsSheet(c: ReviewController) {
    val images = LocalWardrobeImages.current
    val suggested = c.suggested
    val ordered =
        remember(c.items, suggested) {
            listOfNotNull(suggested) + c.items.filter { it.id != suggested?.id }
        }
    LumaBottomSheet(
        visible = c.sameAsOpen,
        onDismissRequest = { c.sameAsOpen = false },
        title = "Same item as",
    ) {
        LumaText(
            "Same item as…",
            style = LumaTheme.typography.headline,
            modifier =
                Modifier.padding(horizontal = LumaTheme.spacing.screenMargin, vertical = 8.dp),
        )
        LumaText(
            if (suggested != null)
                "The first one looks like a match. Only link it if it's the same piece."
            else "Only link it if it's the same piece, not just a similar one.",
            style = LumaTheme.typography.body,
            color = LumaTheme.colors.contentSecondary,
            modifier = Modifier.padding(horizontal = LumaTheme.spacing.screenMargin),
        )
        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.heightIn(max = 420.dp),
        ) {
            items(ordered, key = { it.id.value }, contentType = { "item" }) { item ->
                LumaWardrobeItemCard(
                    name = item.name,
                    cutout = images.cutout(item.cover, item.colorArgb),
                    selected = item.id == suggested?.id,
                    onClick = { c.sameAs(item.id) },
                )
            }
        }
    }
}

@Composable
private fun CategorySheet(c: ReviewController) {
    val margin = LumaTheme.spacing.screenMargin
    val groups = remember { GarmentCategory.entries.groupBy { it.slot } }
    LumaBottomSheet(
        visible = c.categoryOpen,
        onDismissRequest = { c.categoryOpen = false },
        title = "Category",
    ) {
        Column {
            for (slot in ItemsController.FilterSlots) {
                val list = groups[slot] ?: continue
                LumaText(
                    WardrobeFormat.slot(slot),
                    style = LumaTheme.typography.controlSmall,
                    color = LumaTheme.colors.contentSecondary,
                    modifier = Modifier.padding(horizontal = margin, vertical = 8.dp),
                )
                FlowRow(
                    Modifier.padding(horizontal = margin),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (cat in list) {
                        LumaFilterChip(
                            WardrobeFormat.category(cat),
                            cat == c.category,
                            onSelectedChange = { c.chooseCategory(cat) },
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}
