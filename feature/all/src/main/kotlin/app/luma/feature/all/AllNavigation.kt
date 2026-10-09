package app.luma.feature.all

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import app.luma.core.model.MediaId
import dev.zacsweers.metrox.viewmodel.metroViewModel
import kotlinx.serialization.Serializable

/** Navigation 3 key: the root All surface. */
@Serializable data object AllRoute : NavKey

/** Resource id used by Macrobenchmark / Baseline Profile journeys. Keep in sync with :benchmark. */
const val ALL_GRID_TEST_TAG: String = "all_grid"

/**
 * All: the stable photographic surface. Placeholder grid that only proves the wiring (Metro
 * ViewModel -> repository -> Room). Real cells, date rail and paging come later.
 */
@Composable
fun AllScreen(
    onOpenMedia: (MediaId) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: AllViewModel = metroViewModel(),
) {
    val itemCount by viewModel.itemCount.collectAsStateWithLifecycle()
    LazyVerticalGrid(
        columns = GridCells.Fixed(4),
        modifier = modifier.fillMaxSize().testTag(ALL_GRID_TEST_TAG),
    ) {
        items(count = itemCount, key = { it }) { Box(Modifier.aspectRatio(1f)) }
    }
}
