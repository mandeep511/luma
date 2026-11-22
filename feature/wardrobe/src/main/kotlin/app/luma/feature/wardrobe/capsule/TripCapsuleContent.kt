package app.luma.feature.wardrobe.capsule

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.luma.designsystem.component.LumaCheckbox
import app.luma.designsystem.component.LumaImage
import app.luma.designsystem.component.LumaListRow
import app.luma.designsystem.component.LumaSkeletonGrid
import app.luma.designsystem.component.LumaStateKind
import app.luma.designsystem.component.LumaStatePanel
import app.luma.designsystem.component.lumaScrollIndicator
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.foundation.lumaClickable
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.wardrobe.WardrobeFormat
import app.luma.feature.wardrobe.WardrobeNavigator
import app.luma.feature.wardrobe.outfit.OutfitCollage
import app.luma.feature.wardrobe.outfit.collagePieces
import app.luma.feature.wardrobe.ui.LocalWardrobeImages
import app.luma.feature.wardrobe.ui.WardrobeScaffold

/** Trip capsule: the chosen outfits, then one deduplicated packing list. */
@Composable
fun TripCapsuleContent(
    c: CapsuleController,
    nav: WardrobeNavigator,
    modifier: Modifier = Modifier,
) {
    val outfits = c.outfits
    WardrobeScaffold(
        title = "Trip capsule",
        subtitle =
            outfits?.let {
                "${WardrobeFormat.count(it.size, "outfit")} · ${WardrobeFormat.count(c.pieceCount, "piece")} · ${c.packed.size} packed"
            },
        onBack = nav.back,
        messages = c.messages,
        onOpenSettings = nav.openSettings,
        modifier = modifier,
    ) {
        when {
            outfits == null ->
                LumaSkeletonGrid(columns = 2, rows = 2, modifier = Modifier.padding(16.dp))
            outfits.isEmpty() ->
                LumaStatePanel(
                    kind = LumaStateKind.Empty,
                    title = "No outfits chosen",
                    body = "Pick outfits in Wardrobe › Outfits.",
                )
            else -> PackList(c, nav)
        }
    }
}

@Composable
private fun PackList(c: CapsuleController, nav: WardrobeNavigator) {
    val images = LocalWardrobeImages.current
    val margin = LumaTheme.spacing.screenMargin
    val outfits = c.outfits.orEmpty()
    val list = rememberLazyListState()
    LazyColumn(
        Modifier.fillMaxSize().lumaScrollIndicator(list),
        state = list,
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        item(key = "outfits", contentType = "outfits") {
            LazyRow(
                contentPadding = PaddingValues(horizontal = margin, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(outfits, key = { it.id.value }, contentType = { "outfit" }) { o ->
                    Column(
                        Modifier.width(120.dp)
                            .background(LumaTheme.colors.surfaceTint, LumaTheme.shapes.image)
                            .lumaClickable(
                                shape = LumaTheme.shapes.image,
                                onClick = { nav.outfit(o.id) },
                            )
                            .padding(6.dp)
                    ) {
                        OutfitCollage(
                            remember(o.pieces, c.items) { collagePieces(o.pieces, c.items) }
                        )
                        LumaText(o.name, style = LumaTheme.typography.caption, maxLines = 1)
                    }
                }
            }
        }
        for (g in c.groups) {
            item(key = "h-${g.slot.name}", contentType = "header") {
                LumaText(
                    WardrobeFormat.slot(g.slot),
                    style = LumaTheme.typography.section,
                    modifier =
                        Modifier.padding(start = margin, end = margin, top = 16.dp, bottom = 4.dp)
                            .semantics { heading() },
                )
            }
            items(g.lines, key = { it.item.id.value }, contentType = { "line" }) { line ->
                val packed = line.item.id in c.packed
                LumaListRow(
                    title = line.item.name,
                    supporting =
                        if (line.outfits.size > 1) "In ${line.outfits.size} outfits"
                        else "In 1 outfit",
                    leading = {
                        LumaImage(
                            images.cutout(line.item.cover, line.item.colorArgb),
                            Modifier.size(48.dp),
                            contentScale = ContentScale.Fit,
                            placeholder = LumaTheme.colors.surfaceTint,
                        )
                    },
                    trailing = {
                        LumaCheckbox(
                            checked = packed,
                            onCheckedChange = { c.togglePacked(line.item.id) },
                        )
                    },
                    onClick = { c.togglePacked(line.item.id) },
                )
            }
        }
    }
}
