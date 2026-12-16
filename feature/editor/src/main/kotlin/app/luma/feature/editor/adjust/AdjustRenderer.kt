package app.luma.feature.editor.adjust

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import app.luma.feature.editor.recipe.AdjustParam
import app.luma.feature.editor.recipe.Adjustments
import kotlin.math.max
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

interface AdjustRenderer {
    /**
     * Draw-phase call. matrix: bitmap px -> canvas px. params indexed by AdjustParam.ordinal
     * (-1..1). frame*: crop frame in canvas px (vignette centre/extent). Draws the whole bitmap.
     * Must not allocate.
     */
    fun draw(
        canvas: Canvas,
        matrix: Matrix,
        params: FloatArray,
        frameLeft: Float,
        frameTop: Float,
        frameRight: Float,
        frameBottom: Float,
    )
}

/**
 * The live adjust preview for [bitmap]. API 33+: one [RuntimeShader] ([AdjustShader]) over a
 * bilinear [BitmapShader]. API 29-32: [renderAdjusted] on a background dispatcher into reused
 * output bitmaps, conflated (latest params win); [onInvalidate] is called on the main thread when a
 * new result is ready. Neutral params draw the bitmap directly on both paths.
 */
@Composable
fun rememberAdjustRenderer(bitmap: Bitmap, onInvalidate: () -> Unit): AdjustRenderer {
    val currentOnInvalidate by rememberUpdatedState(onInvalidate)
    val renderer =
        remember(bitmap) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) ShaderAdjustRenderer(bitmap)
            else CpuAdjustRenderer(bitmap) { currentOnInvalidate() }
        }
    DisposableEffect(renderer) { onDispose { (renderer as? CpuAdjustRenderer)?.close() } }
    return renderer
}

private fun drawPlain(canvas: Canvas, bitmap: Bitmap, matrix: Matrix, paint: Paint) {
    canvas.drawBitmap(bitmap, matrix, paint)
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class ShaderAdjustRenderer(private val bitmap: Bitmap) : AdjustRenderer {
    private val plainPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val shader = RuntimeShader(AdjustShader.SOURCE)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val rowMajor = FloatArray(9)
    private val colMajor = FloatArray(9)
    private val w = bitmap.width.toFloat()
    private val h = bitmap.height.toFloat()

    init {
        val input = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        input.filterMode = BitmapShader.FILTER_MODE_LINEAR
        shader.setInputShader("image", input)
        paint.shader = shader
    }

    override fun draw(
        canvas: Canvas,
        matrix: Matrix,
        params: FloatArray,
        frameLeft: Float,
        frameTop: Float,
        frameRight: Float,
        frameBottom: Float,
    ) {
        if (AdjustMath.isNeutral(params)) {
            drawPlain(canvas, bitmap, matrix, plainPaint)
            return
        }
        matrix.getValues(rowMajor)
        // float3x3 uniforms are column-major.
        colMajor[0] = rowMajor[Matrix.MSCALE_X]
        colMajor[1] = rowMajor[Matrix.MSKEW_Y]
        colMajor[2] = rowMajor[Matrix.MPERSP_0]
        colMajor[3] = rowMajor[Matrix.MSKEW_X]
        colMajor[4] = rowMajor[Matrix.MSCALE_Y]
        colMajor[5] = rowMajor[Matrix.MPERSP_1]
        colMajor[6] = rowMajor[Matrix.MTRANS_X]
        colMajor[7] = rowMajor[Matrix.MTRANS_Y]
        colMajor[8] = rowMajor[Matrix.MPERSP_2]
        shader.setFloatUniform("localToCanvas", colMajor)
        shader.setFloatUniform("frame", frameLeft, frameTop, frameRight, frameBottom)
        shader.setFloatUniform(
            "p0",
            params[AdjustParam.Exposure.ordinal],
            params[AdjustParam.Contrast.ordinal],
            params[AdjustParam.Highlights.ordinal],
            params[AdjustParam.Shadows.ordinal],
        )
        shader.setFloatUniform(
            "p1",
            params[AdjustParam.Warmth.ordinal],
            params[AdjustParam.Tint.ordinal],
            params[AdjustParam.Saturation.ordinal],
            params[AdjustParam.Vibrance.ordinal],
        )
        shader.setFloatUniform(
            "p2",
            params[AdjustParam.Sharpness.ordinal],
            params[AdjustParam.Vignette.ordinal],
            params[AdjustParam.Whites.ordinal],
            params[AdjustParam.Blacks.ordinal],
        )
        val mixer = AdjustMath.mixerActive(params)
        shader.setFloatUniform(
            "curveMix",
            params[AdjustParam.CurveLow.ordinal],
            params[AdjustParam.CurveMid.ordinal],
            params[AdjustParam.CurveHigh.ordinal],
            if (mixer) 1f else 0f,
        )
        if (mixer) {
            shader.setFloatUniform(
                "band0",
                params[AdjustParam.RedHue.ordinal],
                params[AdjustParam.RedSaturation.ordinal],
                params[AdjustParam.RedLightness.ordinal],
            )
            shader.setFloatUniform(
                "band1",
                params[AdjustParam.YellowHue.ordinal],
                params[AdjustParam.YellowSaturation.ordinal],
                params[AdjustParam.YellowLightness.ordinal],
            )
            shader.setFloatUniform(
                "band2",
                params[AdjustParam.GreenHue.ordinal],
                params[AdjustParam.GreenSaturation.ordinal],
                params[AdjustParam.GreenLightness.ordinal],
            )
            shader.setFloatUniform(
                "band3",
                params[AdjustParam.CyanHue.ordinal],
                params[AdjustParam.CyanSaturation.ordinal],
                params[AdjustParam.CyanLightness.ordinal],
            )
            shader.setFloatUniform(
                "band4",
                params[AdjustParam.BlueHue.ordinal],
                params[AdjustParam.BlueSaturation.ordinal],
                params[AdjustParam.BlueLightness.ordinal],
            )
            shader.setFloatUniform(
                "band5",
                params[AdjustParam.MagentaHue.ordinal],
                params[AdjustParam.MagentaSaturation.ordinal],
                params[AdjustParam.MagentaLightness.ordinal],
            )
        }
        val save = canvas.save()
        canvas.concat(matrix)
        canvas.drawRect(0f, 0f, w, h, paint)
        canvas.restoreToCount(save)
    }
}

/**
 * API 29-32 fallback. The draw call only compares the request with the last one and, when it
 * changed, copies it and signals a conflated channel. A worker renders the latest request at
 * preview resolution (the bitmap, downscaled to at most [MAX_PIXELS]) into the back buffer, swaps,
 * and invalidates.
 */
private class CpuAdjustRenderer(private val bitmap: Bitmap, private val onReady: () -> Unit) :
    AdjustRenderer {
    private val plainPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val signal = Channel<Unit>(Channel.CONFLATED)
    private val lock = Any()

    // Request state, guarded by [lock]. Written in draw, read by the worker.
    private val reqParams = FloatArray(Adjustments.Count)
    private val reqMatrix = FloatArray(9)
    private val reqFrame = FloatArray(4)
    private var hasRequest = false

    // Draw-side scratch.
    private val values = FloatArray(9)
    private val drawMatrix = Matrix()

    // Worker-side copies.
    private val workParams = FloatArray(Adjustments.Count)
    private val workMatrix = FloatArray(9)
    private val workFrame = FloatArray(4)
    private val mapping = AdjustFrameMapping()
    private val buffers = AdjustRowBuffers()

    @Volatile private var front: Bitmap? = null
    @Volatile private var frontScale = 1f
    private var back: Bitmap? = null
    private var working: Bitmap? = null
    private var workingScale = 1f

    init {
        scope.launch { for (u in signal) renderLatest() }
    }

    override fun draw(
        canvas: Canvas,
        matrix: Matrix,
        params: FloatArray,
        frameLeft: Float,
        frameTop: Float,
        frameRight: Float,
        frameBottom: Float,
    ) {
        if (AdjustMath.isNeutral(params)) {
            drawPlain(canvas, bitmap, matrix, plainPaint)
            return
        }
        matrix.getValues(values)
        var changed = false
        synchronized(lock) {
            if (!hasRequest) changed = true
            for (i in 0 until Adjustments.Count) if (reqParams[i] != params[i]) changed = true
            for (i in 0 until 9) if (reqMatrix[i] != values[i]) changed = true
            if (
                reqFrame[0] != frameLeft ||
                    reqFrame[1] != frameTop ||
                    reqFrame[2] != frameRight ||
                    reqFrame[3] != frameBottom
            )
                changed = true
            if (changed) {
                params.copyInto(reqParams, 0, 0, Adjustments.Count)
                values.copyInto(reqMatrix)
                reqFrame[0] = frameLeft
                reqFrame[1] = frameTop
                reqFrame[2] = frameRight
                reqFrame[3] = frameBottom
                hasRequest = true
            }
        }
        if (changed) signal.trySend(Unit)
        val result = front
        if (result == null) {
            drawPlain(canvas, bitmap, matrix, plainPaint)
        } else {
            // Result is at preview scale: bitmap px = result px / frontScale.
            drawMatrix.set(matrix)
            val k = 1f / frontScale
            drawMatrix.preScale(k, k)
            canvas.drawBitmap(result, drawMatrix, plainPaint)
        }
    }

    private suspend fun renderLatest() {
        synchronized(lock) {
            reqParams.copyInto(workParams)
            reqMatrix.copyInto(workMatrix)
            reqFrame.copyInto(workFrame)
        }
        val src = ensureWorking()
        val target =
            back?.takeIf { it.width == src.width && it.height == src.height }
                ?: Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        mapping
            .setAffine(workMatrix)
            .preScale(1f / workingScale)
            .setFrame(workFrame[0], workFrame[1], workFrame[2], workFrame[3])
        renderAdjusted(src, target, workParams, mapping, buffers)
        back = front
        frontScale = workingScale
        front = target
        withContext(Dispatchers.Main) { onReady() }
    }

    private fun ensureWorking(): Bitmap {
        working?.let {
            return it
        }
        val pixels = bitmap.width.toLong() * bitmap.height
        val scale = if (pixels > MAX_PIXELS) sqrt(MAX_PIXELS.toDouble() / pixels).toFloat() else 1f
        val soft =
            if (bitmap.config == Bitmap.Config.HARDWARE) bitmap.copy(Bitmap.Config.ARGB_8888, false)
            else bitmap
        val result =
            if (scale < 1f)
                Bitmap.createScaledBitmap(
                    soft,
                    max(1, (bitmap.width * scale).toInt()),
                    max(1, (bitmap.height * scale).toInt()),
                    true,
                )
            else soft
        workingScale = result.width.toFloat() / bitmap.width
        working = result
        return result
    }

    fun close() {
        signal.close()
        scope.cancel()
    }

    private companion object {
        const val MAX_PIXELS = 1_500_000L
    }
}
