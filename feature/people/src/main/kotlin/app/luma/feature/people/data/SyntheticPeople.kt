package app.luma.feature.people.data

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import app.luma.core.model.NormBox

/**
 * Procedural stand-ins for the in-memory People fixture: soft portraits for covers and a two-person
 * "photo" for review, deterministic per media id. Painted on the decode thread (IO), never in
 * composition. Faces are drawn exactly where [LEFT_FACE] and [RIGHT_FACE] say, so the fixture's
 * face boxes line up with the pixels.
 */
object SyntheticPeople {
    const val SCHEME: String = "luma-synthetic://people/"

    /** The two face slots of a synthetic scene (displayed coordinates). */
    val LEFT_FACE: NormBox = NormBox(0.20f, 0.24f, 0.38f, 0.52f)
    val RIGHT_FACE: NormBox = NormBox(0.58f, 0.22f, 0.75f, 0.49f)

    /** Synthetic scenes are 4:3 landscape. */
    const val SCENE_WIDTH: Int = 1600
    const val SCENE_HEIGHT: Int = 1200

    fun uri(mediaId: Long): String = SCHEME + mediaId

    fun isSynthetic(uri: String): Boolean = uri.startsWith(SCHEME)

    fun seedOf(uri: String): Long =
        uri.substringAfterLast('/').toLongOrNull() ?: uri.hashCode().toLong()

    private val skies =
        intArrayOf(
            0xFFF3C6A0.toInt(),
            0xFFE9B49A.toInt(),
            0xFFF1D4B3.toInt(),
            0xFFC9D5DB.toInt(),
            0xFFE6C3A8.toInt(),
            0xFFD9C7B0.toInt(),
        )
    private val skins =
        intArrayOf(
            0xFFC68B63.toInt(),
            0xFFB07650.toInt(),
            0xFFD7A07A.toInt(),
            0xFF9C6644.toInt(),
            0xFFE0B08C.toInt(),
            0xFF8A5A3C.toInt(),
        )
    private val hairs =
        intArrayOf(
            0xFF2B1D16.toInt(),
            0xFF3A271C.toInt(),
            0xFF1E1714.toInt(),
            0xFF4A3426.toInt(),
        )
    private val shirts =
        intArrayOf(
            0xFFF4EFE6.toInt(),
            0xFF6B8A9A.toInt(),
            0xFFB86B4B.toInt(),
            0xFF4F6B57.toInt(),
            0xFFDCC9A6.toInt(),
        )

    private fun mix(seed: Long): Long {
        var h = seed * -0x61c8864680b583ebL
        h = h xor (h ushr 31)
        return h
    }

    private fun pick(table: IntArray, h: Long, shift: Int): Int =
        table[(((h ushr shift) and 0x7FFF).toInt()) % table.size]

    /** Square head-and-shoulders portrait of [sizePx], for covers and avatars. */
    fun portrait(seed: Long, sizePx: Int): Bitmap {
        val size = sizePx.coerceAtLeast(8)
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val h = mix(seed)
        val s = size.toFloat()
        val sky = pick(skies, h, 3)
        p.shader = LinearGradient(0f, 0f, 0f, s, sky, darken(sky, 0.25f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, s, s, p)
        p.shader = null
        drawPerson(c, p, h, RectF(0.30f * s, 0.20f * s, 0.70f * s, 0.62f * s))
        return bmp
    }

    /** A 4:3 two-person scene scaled to fit [maxSidePx], faces at [LEFT_FACE] / [RIGHT_FACE]. */
    fun scene(seed: Long, maxSidePx: Int): Bitmap {
        val scale = (maxSidePx.toFloat() / SCENE_WIDTH).coerceAtMost(1f)
        val w = (SCENE_WIDTH * scale).toInt().coerceAtLeast(8)
        val hgt = (SCENE_HEIGHT * scale).toInt().coerceAtLeast(6)
        val bmp = Bitmap.createBitmap(w, hgt, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val h = mix(seed)
        val fw = w.toFloat()
        val fh = hgt.toFloat()
        val sky = pick(skies, h, 5)
        val horizon = fh * 0.58f
        p.shader = LinearGradient(0f, 0f, 0f, horizon, sky, lighten(sky), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, fw, horizon, p)
        p.shader =
            RadialGradient(
                fw * 0.12f,
                horizon * 0.7f,
                fw * 0.12f,
                0xDDFFF3E0.toInt(),
                0x00FFF3E0,
                Shader.TileMode.CLAMP,
            )
        c.drawCircle(fw * 0.12f, horizon * 0.7f, fw * 0.12f, p)
        p.shader =
            LinearGradient(
                0f,
                horizon,
                0f,
                fh,
                0xFF7C8E96.toInt(),
                0xFF4D5E66.toInt(),
                Shader.TileMode.CLAMP,
            )
        c.drawRect(0f, horizon, fw, fh, p)
        p.shader = null
        drawPerson(c, p, h, LEFT_FACE.toRect(fw, fh))
        drawPerson(c, p, mix(h), RIGHT_FACE.toRect(fw, fh))
        return bmp
    }

    /** Head inside [face] (pixel rect), hair behind it, shoulders below. */
    private fun drawPerson(c: Canvas, p: Paint, h: Long, face: RectF) {
        val skin = pick(skins, h, 9)
        val hair = pick(hairs, h, 13)
        val shirt = pick(shirts, h, 17)
        val fw = face.width()
        val fh = face.height()
        // Shoulders.
        p.color = shirt
        c.drawOval(
            RectF(
                face.left - fw * 0.75f,
                face.bottom + fh * 0.05f,
                face.right + fw * 0.75f,
                face.bottom + fh * 1.6f,
            ),
            p,
        )
        // Hair (behind the head, a little larger).
        p.color = hair
        c.drawOval(
            RectF(
                face.left - fw * 0.12f,
                face.top - fh * 0.12f,
                face.right + fw * 0.12f,
                face.bottom - fh * 0.15f,
            ),
            p,
        )
        // Neck and head.
        p.color = darken(skin, 0.12f)
        c.drawRect(
            face.centerX() - fw * 0.16f,
            face.bottom - fh * 0.2f,
            face.centerX() + fw * 0.16f,
            face.bottom + fh * 0.15f,
            p,
        )
        p.color = skin
        c.drawOval(
            RectF(
                face.left + fw * 0.06f,
                face.top + fh * 0.04f,
                face.right - fw * 0.06f,
                face.bottom,
            ),
            p,
        )
        // Eyes and smile, quietly.
        p.color = 0xFF2A1E18.toInt()
        val eyeY = face.top + fh * 0.45f
        c.drawCircle(face.left + fw * 0.34f, eyeY, fw * 0.035f, p)
        c.drawCircle(face.right - fw * 0.34f, eyeY, fw * 0.035f, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = fw * 0.03f
        c.drawArc(
            RectF(
                face.left + fw * 0.34f,
                face.top + fh * 0.55f,
                face.right - fw * 0.34f,
                face.top + fh * 0.75f,
            ),
            20f,
            140f,
            false,
            p,
        )
        p.style = Paint.Style.FILL
    }

    private fun NormBox.toRect(w: Float, h: Float) = RectF(left * w, top * h, right * w, bottom * h)

    private fun lighten(c: Int): Int = blend(c, 0xFFFFFFFF.toInt(), 0.35f)

    private fun darken(c: Int, t: Float): Int = blend(c, 0xFF000000.toInt(), t)

    private fun blend(a: Int, b: Int, t: Float): Int {
        fun ch(shift: Int) =
            (((a ushr shift) and 0xFF) * (1 - t) + ((b ushr shift) and 0xFF) * t).toInt()
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }
}
