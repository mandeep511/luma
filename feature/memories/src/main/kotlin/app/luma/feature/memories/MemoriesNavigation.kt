package app.luma.feature.memories

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.navigation3.runtime.NavKey
import app.luma.core.model.MemoryId
import app.luma.core.model.PersonId
import app.luma.feature.memories.ui.MemoriesContent
import app.luma.feature.memories.ui.MemoriesPersonContent
import app.luma.feature.memories.ui.MemoriesStoryContent
import dev.zacsweers.metrox.viewmodel.metroViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/**
 * The finite reading list. A child task above Explore, never a fourth root. [notice] is a deep link
 * that could not resolve to a ready story; the page shows the neutral copy, not a title.
 */
@Serializable data class MemoriesRoute(val notice: Boolean = false) : NavKey

/** A person's chronology: one representative photo per year, not a pager of every photo. */
@Serializable data class MemoriesPersonRoute(val storyId: String) : NavKey

/**
 * One story, pushed above the page as an overlay. [origin*] are the tapped card's bounds in root
 * pixels; all four are -1 when there is no source card (the All line, a link, a widget), which
 * makes the plate fade in place instead of pretending to fly.
 */
@Serializable
data class MemoriesStoryRoute(
    val storyId: String,
    val originLeft: Float = -1f,
    val originTop: Float = -1f,
    val originRight: Float = -1f,
    val originBottom: Float = -1f,
    /** A chronology row opened this story; resume there instead of at the first unseen item. */
    val startAtItemId: Long? = null,
) : NavKey {
    val hasOrigin: Boolean
        get() = originRight > originLeft && originBottom > originTop
}

/**
 * The page. [onOpenStory] receives the story id and the card's root bounds so the plate can fly
 * from the card; [onOpenPerson] opens a person chronology; [onOpenAll] is the honest destination
 * for the end card.
 */
@Composable
fun MemoriesScreen(
    onBack: () -> Unit,
    onOpenStory: (MemoryId, FloatArray?) -> Unit,
    onOpenPerson: (MemoryId) -> Unit,
    onOpenAll: () -> Unit,
    modifier: Modifier = Modifier,
    notice: Boolean = false,
    onOpenReminders: (Boolean) -> Unit = {},
    onOpenPeople: (() -> Unit)? = null,
    viewModel: MemoriesViewModel = metroViewModel(),
) {
    val controller = viewModel.controller
    LaunchedEffect(controller) { controller.start() }
    MemoriesContent(
        controller = controller,
        thumbnails = viewModel.thumbnails,
        onBack = onBack,
        onOpenStory = onOpenStory,
        onOpenPerson = onOpenPerson,
        onOpenAll = onOpenAll,
        onOpenReminders = onOpenReminders,
        onOpenPeople = onOpenPeople,
        notice = notice,
        modifier = modifier,
    )
}

/**
 * The story plate. Back lands on the page exactly where it was; the page stays composed beneath.
 */
@Composable
fun MemoriesStoryScreen(
    route: MemoriesStoryRoute,
    onBack: () -> Unit,
    onOpenAll: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: MemoryStoryViewModel = metroViewModel(),
) {
    val controller = viewModel.controller
    val context = LocalContext.current
    LaunchedEffect(controller, route.storyId) { controller.start(MemoryId(route.storyId)) }
    MemoriesStoryContent(
        controller = controller,
        thumbnails = viewModel.thumbnails,
        origin =
            if (route.hasOrigin)
                floatArrayOf(
                    route.originLeft,
                    route.originTop,
                    route.originRight,
                    route.originBottom,
                )
            else null,
        startAtItemId = route.startAtItemId,
        onBack = onBack,
        onOpenAll = onOpenAll,
        modifier = modifier,
        onSharePhoto = { id ->
            try {
                val rawUri = viewModel.shareUri(id)
                if (rawUri == null) {
                    controller.shareUnavailable()
                } else {
                    val uri = Uri.parse(rawUri)
                    val mime = withContext(Dispatchers.IO) { context.contentResolver.getType(uri) }
                    val intent =
                        Intent(Intent.ACTION_SEND).apply {
                            type = mime ?: "image/*"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            clipData = ClipData.newRawUri("Photo", uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                    context.startActivity(Intent.createChooser(intent, null))
                }
            } catch (_: android.content.ActivityNotFoundException) {
                controller.shareUnavailable()
            } catch (_: SecurityException) {
                controller.shareUnavailable()
            } catch (_: IllegalArgumentException) {
                controller.shareUnavailable()
            }
        },
    )
}

/** The person chronology. Tapping a year opens the same memory at that item. */
@Composable
fun MemoriesPersonScreen(
    route: MemoriesPersonRoute,
    onBack: () -> Unit,
    onOpenStory: (MemoryId, Long) -> Unit,
    onOpenPeople: (PersonId) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: MemoryStoryViewModel = metroViewModel(),
) {
    val controller = viewModel.controller
    LaunchedEffect(controller, route.storyId) { controller.start(MemoryId(route.storyId)) }
    MemoriesPersonContent(
        controller = controller,
        thumbnails = viewModel.thumbnails,
        onBack = onBack,
        onOpenItem = onOpenStory,
        onOpenPeople = onOpenPeople,
        modifier = modifier,
    )
}
