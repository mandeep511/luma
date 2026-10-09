package app.luma.designsystem.foundation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.SideEffect

/**
 * Test hook for the performance rules: components with streaming inputs call [lumaProbe] in their
 * body, and recomposition-count tests install a [listener] to assert that a ticking value
 * recomposes only its leaf. With no listener (always, in the app) it is one field read per
 * composition and nothing else.
 */
internal object LumaRecompositionProbe {
    @Volatile var listener: ((String) -> Unit)? = null
}

// Non-restartable, so it is never skipped: it runs every time the calling body runs.
@Composable
@NonRestartableComposable
internal fun lumaProbe(name: String) {
    val listener = LumaRecompositionProbe.listener ?: return
    SideEffect { listener(name) }
}
