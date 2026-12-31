package app.luma.feature.people.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.luma.core.model.FaceGroupingConsent
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaSkeletonGrid
import app.luma.designsystem.component.LumaStateKind
import app.luma.designsystem.component.LumaStatePanel
import app.luma.designsystem.component.LumaStatePlacement
import app.luma.designsystem.component.LumaTopAppBar
import app.luma.designsystem.component.lumaScrollIndicator
import app.luma.designsystem.foundation.LumaSurface
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.theme.LumaElevationLevel
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.people.R
import app.luma.feature.people.data.FaceImageLoader
import app.luma.feature.people.model.PeopleList
import app.luma.feature.people.model.PersonCard

/**
 * "Which one is you?" (wardrobe setup and People options). One choice, ringed; "None of these"
 * clears it. Used later by Wardrobe for the wearer and reference suggestions; it never leaves the
 * phone.
 */
@Composable
internal fun ChooseMeContent(
    consent: FaceGroupingConsent?,
    list: PeopleList,
    images: FaceImageLoader,
    onChoose: (PersonCard?) -> Unit,
    onTurnOn: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val current = remember(list) { list.people.firstOrNull { it.isMe }?.key ?: NO_ID }
    var chosen by rememberSaveable(current) { mutableLongStateOf(current) }
    val spec = LumaTheme.layout.coverGrid
    val density = LocalDensity.current
    val grid = rememberLazyGridState()
    var coverPx by remember { mutableIntStateOf(0) }
    Box(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            LumaTopAppBar(
                title = stringResource(R.string.people_choose_me_title),
                onBack = onBack,
                backContentDescription = stringResource(R.string.people_back),
            )
            when {
                consent == null || !list.loaded && consent == FaceGroupingConsent.Granted ->
                    // The people answer / first page is one read away; paint the contact-sheet
                    // shape rather than a blank body under the bar.
                    LumaSkeletonGrid(
                        modifier = Modifier.fillMaxSize().padding(top = 8.dp),
                        columns = spec.columns,
                        rows = 3,
                        withLabels = true,
                    )
                consent != FaceGroupingConsent.Granted ->
                    LumaStatePanel(
                        kind = LumaStateKind.Empty,
                        title = stringResource(R.string.people_faces_off_title),
                        body = stringResource(R.string.people_faces_off_body),
                        material = CoverFrames,
                        placement = LumaStatePlacement.LowerStart,
                        modifier = Modifier.fillMaxSize(),
                        action = {
                            LumaButton(
                                stringResource(R.string.people_faces_off_primary),
                                onClick = onTurnOn,
                            )
                        },
                    )
                list.people.isEmpty() ->
                    LumaStatePanel(
                        kind = LumaStateKind.Empty,
                        title = stringResource(R.string.people_none_title),
                        body = stringResource(R.string.people_none_body),
                        material = CoverFrames,
                        placement = LumaStatePlacement.LowerStart,
                        modifier = Modifier.fillMaxSize(),
                    )
                else -> {
                    PrefetchFaceCovers(grid, list.people, 1, images, coverPx, spec.columns)
                    LazyVerticalGrid(
                        state = grid,
                        columns = GridCells.Fixed(spec.columns),
                        modifier =
                            Modifier.fillMaxSize()
                                .lumaScrollIndicator(state = grid, insetEnd = 160.dp)
                                .onSizeChanged { size ->
                                    val inner =
                                        size.width -
                                            with(density) {
                                                (spec.outerInset * 2 + spec.gutter).roundToPx()
                                            }
                                    val px = (inner / spec.columns).coerceAtLeast(0)
                                    if (px != coverPx) coverPx = px
                                },
                        contentPadding =
                            PaddingValues(
                                start = spec.outerInset,
                                end = spec.outerInset,
                                bottom = 160.dp,
                            ),
                        horizontalArrangement = Arrangement.spacedBy(spec.gutter),
                        verticalArrangement = Arrangement.spacedBy(20.dp),
                    ) {
                        item(key = "body", span = { GridItemSpan(maxLineSpan) }, contentType = 1) {
                            LumaText(
                                stringResource(R.string.people_choose_me_body),
                                style = LumaTheme.typography.body,
                                color = LumaTheme.colors.contentSecondary,
                                modifier = Modifier.padding(horizontal = 4.dp),
                            )
                        }
                        items(list.people, key = { it.key }, contentType = { 2 }) { card ->
                            PersonCoverCell(
                                card = card,
                                images = images,
                                coverPx = coverPx,
                                onClick = { chosen = if (chosen == card.key) NO_ID else card.key },
                                selectionMode = true,
                                selected = chosen == card.key,
                            )
                        }
                    }
                }
            }
        }
        if (consent == FaceGroupingConsent.Granted && list.people.isNotEmpty()) {
            LumaSurface(
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
                color = LumaTheme.colors.surfaceRaised,
                elevation = LumaElevationLevel.Floating,
            ) {
                Row(
                    Modifier.windowInsetsPadding(WindowInsets.navigationBars).padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    LumaButton(
                        stringResource(R.string.people_choose_me_none),
                        onClick = { onChoose(null) },
                        style = LumaButtonStyle.Secondary,
                        modifier = Modifier.weight(1f),
                    )
                    LumaButton(
                        stringResource(R.string.people_choose_me_confirm),
                        onClick = { onChoose(list.people.firstOrNull { it.key == chosen }) },
                        enabled = chosen != NO_ID,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}
