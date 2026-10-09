package app.luma.designsystem.foundation

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import app.luma.designsystem.theme.LocalLumaMotion
import app.luma.designsystem.theme.LumaSprings

/**
 * Shared-element plumbing. Screens don't pass scopes through every signature: the app wraps
 * navigation in [LumaSharedTransitionLayout] and each destination in
 * [ProvideLumaAnimatedVisibilityScope]. Components then opt in with [lumaSharedMedia], which is a
 * no-op when no scope is present (previews, tests, reduced motion).
 *
 * Grid to viewer: give the grid tile and the viewer image the same [LumaSharedKey.Media]. The
 * return trip lands on the tile with that id (spec: return by identity, not pixel position).
 */
@OptIn(ExperimentalSharedTransitionApi::class)
val LocalLumaSharedTransitionScope = staticCompositionLocalOf<SharedTransitionScope?> { null }
val LocalLumaAnimatedVisibilityScope = compositionLocalOf<AnimatedVisibilityScope?> { null }

/** Stable, typed keys so media and covers never collide. */
@Immutable
sealed interface LumaSharedKey {
    data class Media(val mediaId: Long) : LumaSharedKey

    data class FolderCover(val folderId: Long) : LumaSharedKey

    data class PersonCover(val personId: Long) : LumaSharedKey

    data class Item(val itemId: Long) : LumaSharedKey
}

/**
 * Critically damped bounds spring ([LumaSprings.glide], about 300ms, no overshoot), interruptible
 * mid-flight: a new target retargets from the current bounds and velocity.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
val LumaBoundsTransform = BoundsTransform { _, _ ->
    spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = LumaSprings.GLIDE,
        visibilityThreshold = Rect.VisibilityThreshold,
    )
}

/**
 * Container transforms that should land a little sooner than a photo (AI Search circle to field,
 * folder cover to header): [LumaSprings.glide] as well, named separately so the two can be tuned
 * apart on devices (motion.md 10.2).
 */
@OptIn(ExperimentalSharedTransitionApi::class)
val LumaContainerBoundsTransform = BoundsTransform { _, _ ->
    spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = LumaSprings.GLIDE,
        visibilityThreshold = Rect.VisibilityThreshold,
    )
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun LumaSharedTransitionLayout(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    SharedTransitionLayout(modifier) {
        CompositionLocalProvider(LocalLumaSharedTransitionScope provides this) { content() }
    }
}

@Composable
fun ProvideLumaAnimatedVisibilityScope(
    scope: AnimatedVisibilityScope,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalLumaAnimatedVisibilityScope provides scope, content = content)
}

/**
 * Marks media content (tile image, viewer image) as a shared element. The same key on both screens
 * morphs bounds; content isn't cross-faded, so the photo stays one continuous object. Disabled
 * under reduced motion: navigation falls back to a short fade.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.lumaSharedMedia(key: LumaSharedKey, enabled: Boolean = true): Modifier {
    val shared = LocalLumaSharedTransitionScope.current
    val visibility = LocalLumaAnimatedVisibilityScope.current
    if (!enabled || shared == null || visibility == null || LocalLumaMotion.current.reduced)
        return this
    return with(shared) {
        this@lumaSharedMedia.sharedElement(
            shared.rememberSharedContentState(key),
            visibility,
            boundsTransform = LumaBoundsTransform,
        )
    }
}

/**
 * Containers that change content (folder card to folder screen header): bounds morph with
 * crossfade.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.lumaSharedContainer(key: LumaSharedKey, enabled: Boolean = true): Modifier {
    val shared = LocalLumaSharedTransitionScope.current
    val visibility = LocalLumaAnimatedVisibilityScope.current
    if (!enabled || shared == null || visibility == null || LocalLumaMotion.current.reduced)
        return this
    return with(shared) {
        this@lumaSharedContainer.sharedBounds(
            shared.rememberSharedContentState(key),
            visibility,
            enter = fadeIn(LumaSprings.focus),
            exit = fadeOut(LumaSprings.lock),
            boundsTransform = LumaContainerBoundsTransform,
        )
    }
}
