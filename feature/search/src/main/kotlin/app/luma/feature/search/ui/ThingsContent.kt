package app.luma.feature.search.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.luma.core.imageloading.LoadPriority
import app.luma.core.imageloading.ThumbnailKey
import app.luma.core.imageloading.ThumbnailPipeline
import app.luma.core.imageloading.ThumbnailRequest
import app.luma.core.imageloading.compose.ThumbnailPainter
import app.luma.core.imageloading.compose.thumbnail
import app.luma.core.imageloading.prefetchThumbnails
import app.luma.designsystem.component.LumaImage
import app.luma.designsystem.component.LumaSkeletonGrid
import app.luma.designsystem.component.LumaStateKind
import app.luma.designsystem.component.LumaStatePanel
import app.luma.designsystem.component.LumaTopAppBar
import app.luma.designsystem.component.lumaScrollIndicator
import app.luma.designsystem.foundation.LumaSurface
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.search.R
import app.luma.feature.search.data.PreviewRef
import app.luma.feature.search.things.Thing
import app.luma.feature.search.things.ThingsController
import java.text.NumberFormat

internal const val THINGS_GRID_TAG = "things-labels"

/**
 * The Things space: one card per detected label, most common first, each showing the best photo
 * with that label and how many photos have it. Tapping a label opens its photos (a real object
 * search).
 */
@Composable
internal fun ThingsContent(
    controller: ThingsController,
    thumbnails: ThumbnailPipeline,
    onOpenLabel: (String) -> Unit,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize()) {
        LumaTopAppBar(
            title = stringResource(R.string.things_title),
            subtitle = stringResource(R.string.things_subtitle),
            onBack = onBack,
            backContentDescription = stringResource(R.string.things_back),
        )
        if (!controller.loaded) {
            // The label index is one read away; paint the two-column shape it will become.
            LumaSkeletonGrid(
                modifier = Modifier.fillMaxSize().padding(top = 8.dp),
                columns = 2,
                rows = 3,
                withLabels = true,
            )
        } else if (controller.things.isEmpty()) {
            LumaStatePanel(
                kind = LumaStateKind.Empty,
                title = stringResource(R.string.things_empty_title),
                body = stringResource(R.string.things_empty_body),
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            val things = controller.things
            val grid = rememberLazyGridState()
            val sizePx = with(LocalDensity.current) { 200.dp.roundToPx() }
            LaunchedEffect(grid, things, thumbnails, sizePx) {
                grid.prefetchThumbnails(thumbnails, 2) { index ->
                    things.getOrNull(index)?.previews?.firstOrNull()?.let { preview ->
                        ThumbnailRequest(
                            ThumbnailKey(preview.id, preview.revision, 0),
                            preview.uri, sizePx, sizePx, LoadPriority.Prefetch,
                        )
                    }
                }
            }
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                state = grid,
                modifier =
                    Modifier.fillMaxSize()
                        .lumaScrollIndicator(
                            state = grid,
                            insetEnd = 24.dp,
                            labelAt = { things.getOrNull(it)?.label },
                        )
                        .testTag(THINGS_GRID_TAG),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                items(things, key = { it.label }, contentType = { "thing" }) { thing ->
                    ThingCard(
                        thing = thing,
                        sizePx = sizePx,
                        thumbnails = thumbnails,
                        onClick = { onOpenLabel(thing.label) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ThingCard(thing: Thing, sizePx: Int, thumbnails: ThumbnailPipeline, onClick: () -> Unit) {
    val numbers = remember { NumberFormat.getIntegerInstance() }
    val count =
        pluralStringResource(
            R.plurals.explore_photos,
            thing.photoCount,
            numbers.format(thing.photoCount),
        )
    val openLabel = stringResource(R.string.things_open, thing.label)
    val painter = remember(thing.label) { ThumbnailPainter() }
    val preview: PreviewRef? = thing.previews.firstOrNull()
    LumaSurface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = openLabel },
        shape = LumaTheme.shapes.card,
        color = LumaTheme.colors.surface,
    ) {
        Column(Modifier.fillMaxWidth()) {
            LumaImage(
                painter,
                Modifier.fillMaxWidth()
                    .aspectRatio(1.15f)
                    .thumbnail(
                        pipeline = thumbnails,
                        painter = painter,
                        mediaId = preview?.id?.value ?: 0L,
                        revision = preview?.revision ?: 0L,
                        rotationDegrees = 0,
                        uri = preview?.uri.orEmpty(),
                        sizePx = sizePx,
                    ),
                shape = LumaTheme.shapes.image,
            )
            Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                LumaText(
                    thing.label.replaceFirstChar { it.titlecase() },
                    style = LumaTheme.typography.title,
                    maxLines = 1,
                )
                LumaText(
                    count,
                    style = LumaTheme.typography.caption,
                    color = LumaTheme.colors.contentSecondary,
                )
            }
        }
    }
}
