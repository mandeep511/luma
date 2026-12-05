package app.luma.feature.memories.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.luma.core.imageloading.ThumbnailPipeline
import app.luma.core.imageloading.compose.ThumbnailPainter
import app.luma.core.imageloading.compose.thumbnail
import app.luma.core.model.MemoryCard
import app.luma.core.model.MemoryId
import app.luma.core.model.MemoryItem
import app.luma.core.model.PersonId
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaChildScaffold
import app.luma.designsystem.component.LumaImage
import app.luma.designsystem.component.LumaLinkButton
import app.luma.designsystem.component.LumaSkeletonGrid
import app.luma.designsystem.component.LumaStateKind
import app.luma.designsystem.component.LumaStateMaterial
import app.luma.designsystem.component.LumaStatePanel
import app.luma.designsystem.component.lumaScrollIndicator
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.foundation.lumaClickable
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.memories.state.MemoryCopy
import app.luma.feature.memories.state.MemoryStoryController
import app.luma.feature.memories.state.MemoryStoryState
import java.time.LocalDate

/**
 * Person over the years: a quiet chronology, one representative photo per year, not a pager of
 * every photo and not a transformation. The engine has already sampled the years; the UI only
 * states what it was given.
 */
@Composable
internal fun MemoriesPersonContent(
    controller: MemoryStoryController,
    thumbnails: ThumbnailPipeline,
    onBack: () -> Unit,
    onOpenItem: (MemoryId, Long) -> Unit,
    onOpenPeople: (PersonId) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state =
        app.luma.feature.memories.state.MemoriesStateMapping.story(
            controller.story,
            controller.loaded,
        )
    LumaChildScaffold(title = "Over the years", onBack = onBack, modifier = modifier) {
        when (state) {
            MemoryStoryState.Loading ->
                LumaSkeletonGrid(
                    modifier = Modifier.fillMaxSize().padding(16.dp),
                    columns = 2,
                    rows = 3,
                    withLabels = true,
                )
            MemoryStoryState.Unavailable ->
                LumaStatePanel(
                    kind = LumaStateKind.Empty,
                    title = "This memory isn't here now.",
                    body = "It may have been hidden, or its photos moved.",
                    material = LumaStateMaterial.None,
                    modifier = Modifier.fillMaxSize(),
                    action = { LumaButton("Back to Memories", onClick = onBack) },
                )
            is MemoryStoryState.Ready -> {
                val story = state.story
                val grouped =
                    remember(story.items) {
                        story.items
                            .groupBy { LocalDate.ofEpochDay(it.day.toLong()).year }
                            .toSortedMap(compareByDescending { it })
                    }
                val list = rememberLazyListState()
                LazyColumn(
                    Modifier.fillMaxSize().lumaScrollIndicator(list),
                    state = list,
                    contentPadding =
                        PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 48.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    item(key = "header", contentType = 0) {
                        PersonHeader(
                            card = story.card,
                            onOpenPeople = onOpenPeople,
                        )
                    }
                    for ((year, items) in grouped) {
                        items(items, key = { it.mediaId.value }, contentType = { 1 }) { item ->
                            YearRow(
                                year = year,
                                item = item,
                                thumbnails = thumbnails,
                                onOpen = { onOpenItem(story.card.id, item.mediaId.value) },
                            )
                        }
                    }
                    item(key = "footer", contentType = 2) {
                        LumaText(
                            "Years without a clear photo are left out.",
                            style = LumaTheme.typography.caption,
                            color = LumaTheme.colors.contentSecondary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PersonHeader(card: MemoryCard, onOpenPeople: (PersonId) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        LumaText(
            "Over the years",
            style = LumaTheme.typography.caption,
            color = LumaTheme.colors.contentSecondary,
        )
        Spacer(Modifier.height(6.dp))
        LumaText(
            card.title,
            style = LumaTheme.typography.headline,
            modifier = Modifier.semantics { heading() },
            maxLines = 2,
        )
        Spacer(Modifier.height(4.dp))
        LumaText(
            MemoryCopy.card(card).meta,
            style = LumaTheme.typography.body,
            color = LumaTheme.colors.contentSecondary,
        )
        Spacer(Modifier.height(12.dp))
        LumaText(
            "One photo from each year ${card.title} appears in.",
            style = LumaTheme.typography.body,
            color = LumaTheme.colors.contentSecondary,
        )
        val person = card.subjects.firstOrNull()
        if (person != null) {
            LumaLinkButton(
                "See all photos of ${card.title}",
                onClick = { onOpenPeople(person) },
                quiet = true,
            )
        }
    }
}

@Composable
private fun YearRow(
    year: Int,
    item: MemoryItem,
    thumbnails: ThumbnailPipeline,
    onOpen: () -> Unit,
) {
    val density = LocalDensity.current
    val sizePx = with(density) { 240.dp.toPx().toInt() }
    val painter = remember(item.mediaId) { ThumbnailPainter() }
    val date = MemoryCopy.itemDate(item)
    Column(
        Modifier.fillMaxWidth().lumaClickable(onClick = onOpen).semantics(mergeDescendants = true) {
            contentDescription = "$year. $date. Opens this memory."
            customActions =
                listOf(
                    CustomAccessibilityAction("Open this photo") {
                        onOpen()
                        true
                    }
                )
        }
    ) {
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            LumaText(
                year.toString(),
                style = LumaTheme.typography.date,
                modifier = Modifier.weight(1f).clearAndSetSemantics {},
            )
            LumaText(
                date.substringBeforeLast(" "),
                style = LumaTheme.typography.caption,
                color = LumaTheme.colors.contentSecondary,
                modifier = Modifier.clearAndSetSemantics {},
            )
        }
        Spacer(Modifier.height(6.dp))
        LumaImage(
            painter,
            shape = LumaTheme.shapes.image,
            contentScale = ContentScale.Crop,
            modifier =
                Modifier.fillMaxWidth()
                    .aspectRatio(3f / 2f)
                    .thumbnail(
                        pipeline = thumbnails,
                        painter = painter,
                        mediaId = item.mediaId.value,
                        revision = item.revision,
                        rotationDegrees = item.orientationDegrees,
                        uri = item.uri,
                        sizePx = sizePx,
                    ),
        )
    }
}
