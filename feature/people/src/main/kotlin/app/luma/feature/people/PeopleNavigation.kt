package app.luma.feature.people

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.navigation3.runtime.NavKey
import app.luma.core.model.MediaId
import kotlinx.serialization.Serializable

/** Navigation 3 key for this feature. Ids are raw longs so the key stays trivially serializable. */
@Serializable data object PeopleRoute : NavKey

/**
 * People: conservative face groups with review and corrections.
 *
 * Placeholder entry point. Navigation out of the feature is a callback; `:app` owns the back stack.
 */
@Composable
fun PeopleScreen(
    onOpenMedia: (MediaId) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { BasicText("People") }
}
