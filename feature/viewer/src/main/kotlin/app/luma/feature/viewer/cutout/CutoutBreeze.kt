package app.luma.feature.viewer.cutout

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import app.luma.core.model.NormPoint
import app.luma.designsystem.theme.LumaEasing
import app.luma.designsystem.theme.LumaTheme
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin

/** Photo-local arrival, inspired by the extracted dwell/fill/ring timing. No looping progress. */
@Composable
fun CutoutBreeze(
    point: NormPoint?,
    dwell: () -> Float,
    completion: () -> Float,
    modifier: Modifier = Modifier,
) {
    val color = LumaTheme.colors.accent
    val wave =
        remember(color) {
            android.graphics.Paint().apply {
                shader =
                    android.graphics.RadialGradient(
                        0f,
                        0f,
                        1f,
                        intArrayOf(
                            0,
                            color.copy(alpha = 0f).toArgb(),
                            color.copy(alpha = 0.15f).toArgb(),
                            0x38ffffff,
                            0x00ffffff,
                        ),
                        floatArrayOf(0f, 0.48f, 0.72f, 0.81f, 1f),
                        android.graphics.Shader.TileMode.CLAMP,
                    )
            }
        }
    val grain = remember {
        FloatArray(96) { index ->
            val angle = (index / 2) * 2.399963229728653
            if (index % 2 == 0) cos(angle).toFloat() else sin(angle).toFloat()
        }
    }
    Canvas(modifier.clipToBounds()) {
        val origin = Offset((point?.x ?: 0.5f) * size.width, (point?.y ?: 0.5f) * size.height)
        val held = dwell().coerceIn(0f, 1f)
        val p = completion().coerceIn(0f, 1f)
        if (held > 0f) {
            drawCircle(
                color,
                radius = 24.dp.toPx() * (0.6f + 0.4f * held),
                center = origin,
                alpha = 0.16f * held,
            )
            drawCircle(
                color,
                radius = 14.dp.toPx() * held,
                center = origin,
                alpha = 0.22f * held,
            )
        }
        if (p <= 0f || p >= 1f) return@Canvas
        val extent =
            hypot(max(origin.x, size.width - origin.x), max(origin.y, size.height - origin.y))
        val radius = extent * LumaEasing.Standard.transform(p)
        val ringAlpha = if (p < 0.2f) p / 0.2f else (1f - p) / 0.8f
        val fillAlpha = if (p < 0.15f) p / 0.15f else ((0.56f - p) / 0.41f).coerceAtLeast(0f)
        drawCircle(color, radius = radius * 1.25f, center = origin, alpha = fillAlpha * 0.10f)
        wave.alpha = (ringAlpha * 255).toInt()
        drawIntoCanvas { canvas ->
            val native = canvas.nativeCanvas
            val checkpoint = native.save()
            native.translate(origin.x, origin.y)
            native.scale(radius * 1.25f, radius * 1.25f)
            native.drawCircle(0f, 0f, 1f, wave)
            native.restoreToCount(checkpoint)
        }
        val grainAlpha = if (p < 0.1f) p / 0.1f else ((1f - p) / 0.9f)
        for (index in 0 until 48) {
            val offset = radius * (0.94f + (index % 7) * 0.02f)
            drawCircle(
                color,
                radius = 0.8.dp.toPx(),
                center =
                    Offset(
                        origin.x + grain[index * 2] * offset,
                        origin.y + grain[index * 2 + 1] * offset,
                    ),
                alpha = grainAlpha * 0.24f,
            )
        }
    }
}
