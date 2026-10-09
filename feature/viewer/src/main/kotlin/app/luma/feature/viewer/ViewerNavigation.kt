package app.luma.feature.viewer

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import app.luma.core.model.MediaId
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.viewer.transition.ViewerReturnTarget
import dev.zacsweers.metrox.viewmodel.metroViewModel
import kotlinx.serialization.Serializable

/**
 * Navigation 3 key for this feature. Ids are raw longs so the key stays trivially serializable.
 * [details] opens with the details sheet up (`gallery://viewer/{id}/details`).
 */
@Serializable data class ViewerRoute(val mediaId: Long, val details: Boolean = false) : NavKey

/**
 * Full-screen viewer: opens from the grid tile's cached thumbnail, refines progressively, pages
 * through the collection, and flies home to the tile on close.
 *
 * Navigation out of the feature is a callback; `:app` owns the back stack. Pass [onBack] to let the
 * viewer own Back (predictive back, close animation); it is called after the close lands. Pass
 * [returnTarget] (the grid's tile bounds by id) for the shared-element open and close; without it
 * the viewer fades in and out.
 */
@Composable
fun ViewerScreen(
    mediaId: MediaId,
    onEdit: (MediaId) -> Unit,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    returnTarget: ViewerReturnTarget? = null,
    openDetails: Boolean = false,
    viewModel: ViewerViewModel = metroViewModel(),
) {
    val pager = viewModel.pager
    LaunchedEffect(mediaId) { pager.start(mediaId) }
    val window = pager.window
    when {
        pager.missing ->
            Box(
                modifier.fillMaxSize().background(LumaTheme.colors.canvas),
                contentAlignment = Alignment.Center,
            ) {
                LumaText(
                    stringResource(R.string.viewer_missing),
                    style = LumaTheme.typography.body,
                    color = LumaTheme.colors.contentSecondary,
                    modifier = Modifier.padding(24.dp),
                )
            }
        window.size == 0 -> Box(modifier.fillMaxSize())
        else ->
            ViewerContent(
                window = window,
                initialId = mediaId,
                favourite = pager.favourite,
                images = viewModel.images,
                detailsSource = viewModel.details,
                onPageSettled = pager::onPageSettled,
                onToggleFavourite = pager::toggleFavourite,
                onEdit = onEdit,
                onBack = onBack,
                modifier = modifier,
                returnTarget = returnTarget,
                startWithDetails = openDetails,
            )
    }
}
