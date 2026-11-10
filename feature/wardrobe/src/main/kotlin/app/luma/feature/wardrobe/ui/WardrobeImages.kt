package app.luma.feature.wardrobe.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.Painter
import app.luma.core.model.CutoutRef
import app.luma.core.model.MediaId
import app.luma.core.model.ReferencePhoto
import app.luma.core.model.ReferenceSuggestion

/**
 * Where wardrobe pixels come from. Every function returns a painter remembered per key whose pixels
 * arrive later through snapshot state read only in draw (the `ThumbnailPainter` pattern of
 * :core:imageloading), so an arriving bitmap invalidates one tile's draw and recomposes nothing.
 * Null means "placeholder fill" (the design-system image placeholder).
 *
 * TODO(wiring): the app provides a real implementation through [LocalWardrobeImages]: library
 *   thumbnails through `ThumbnailPipeline`, and cutouts, renders and reference thumbnails through
 *   an app-private decoder in :core:data (cutout and render files are app-private keys, not content
 *   URIs; reference thumbnails are decrypted in memory only and never cached on disk).
 */
@Stable
interface WardrobeImages {
    @Composable fun cutout(ref: CutoutRef?, tint: Int?): Painter?

    @Composable fun source(id: MediaId?): Painter?

    @Composable fun render(imageKey: String?): Painter?

    @Composable fun reference(photo: ReferencePhoto?): Painter?

    @Composable fun suggestion(s: ReferenceSuggestion): Painter?
}

/** Draws nothing: every image shows its placeholder fill. The default until the app wires one. */
object PlaceholderWardrobeImages : WardrobeImages {
    @Composable override fun cutout(ref: CutoutRef?, tint: Int?): Painter? = null

    @Composable override fun source(id: MediaId?): Painter? = null

    @Composable override fun render(imageKey: String?): Painter? = null

    @Composable override fun reference(photo: ReferencePhoto?): Painter? = null

    @Composable override fun suggestion(s: ReferenceSuggestion): Painter? = null
}

/**
 * Flat colour swatches: a cutout shows its item colour as a soft garment-shaped block, everything
 * else a warm tone derived from the key. Deterministic, for previews and screenshot tests.
 */
object SwatchWardrobeImages : WardrobeImages {
    @Composable
    override fun cutout(ref: CutoutRef?, tint: Int?): Painter? {
        ref ?: return null
        val color = tint?.let { Color(it) } ?: tone(ref.key.hashCode())
        return remember(ref.key, color) { SwatchPainter(color, inset = 0.18f) }
    }

    @Composable
    override fun source(id: MediaId?): Painter? {
        id ?: return null
        return remember(id) { SwatchPainter(tone(id.value.toInt()), inset = 0f) }
    }

    @Composable
    override fun render(imageKey: String?): Painter? {
        imageKey ?: return null
        return remember(imageKey) { SwatchPainter(Color(0xFFD9CDBB), inset = 0.1f) }
    }

    @Composable
    override fun reference(photo: ReferencePhoto?): Painter? {
        photo ?: return null
        return remember(photo.id, photo.revision) { SwatchPainter(Color(0xFFB98D6E), inset = 0f) }
    }

    @Composable
    override fun suggestion(s: ReferenceSuggestion): Painter? =
        remember(s.mediaId) { SwatchPainter(tone(s.mediaId.value.toInt()), inset = 0f) }

    private val tones =
        listOf(0xFFC9B79C, 0xFFA7B5A0, 0xFF9FB3C8, 0xFFD2A68A, 0xFFB7A6C0, 0xFFC4C0AE)

    private fun tone(seed: Int): Color = Color(tones[Math.floorMod(seed, tones.size)])
}

private class SwatchPainter(private val color: Color, private val inset: Float) : Painter() {
    override val intrinsicSize: Size
        get() = Size.Unspecified

    override fun DrawScope.onDraw() {
        val dx = size.width * inset
        val dy = size.height * inset
        drawRoundRect(
            color,
            topLeft = androidx.compose.ui.geometry.Offset(dx, dy),
            size = Size(size.width - 2 * dx, size.height - 2 * dy),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.minDimension * 0.06f),
        )
    }
}

val LocalWardrobeImages = staticCompositionLocalOf<WardrobeImages> { PlaceholderWardrobeImages }
