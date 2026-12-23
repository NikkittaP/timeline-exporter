package io.github.nikkittap.timelineexporter.film

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import java.nio.ByteBuffer
import java.util.Locale
import kotlin.math.max

/**
 * Letters by Android's own text engine. What a film's typeface does not have
 * (Arabic, Hindi, Chinese, Japanese, Korean) the engine takes from the phone.
 */
internal class AndroidTypesetter(private val files: FilmFiles, private val locale: Locale) : Typesetter {
    private val paints = HashMap<FilmFace, Paint>()

    private fun paint(face: FilmFace, size: Float, squeeze: Float, spacing: Float): Paint = paints.getOrPut(face) {
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG).apply {
            typeface = try {
                files.typeface(face.file).setWeight(face.weight).apply { face.axes?.let(::setFontVariationSettings) }.build()
            } catch (_: RuntimeException) {
                null
            } ?: if (face.weight >= 700) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            textLocale = locale
            fontFeatureSettings = "'tnum'"
        }
    }.apply {
        textSize = size
        textScaleX = squeeze
        letterSpacing = spacing
    }

    override fun measure(text: String, face: FilmFace, size: Float, squeeze: Float, spacing: Float): Float =
        paint(face, size, squeeze, spacing).measureText(text)

    override fun draw(text: String, face: FilmFace, size: Float, squeeze: Float, spacing: Float): Lettering {
        val p = paint(face, size, squeeze, spacing)
        val box = Rect()
        p.getTextBounds(text, 0, text.length, box)
        // A clear edge, so the smaller copies of the texture do not smear at its border.
        val w = max(1, box.width()) + 2 * EDGE
        val h = max(1, box.height()) + 2 * EDGE
        val left = EDGE - box.left.toFloat()
        val base = EDGE - box.top.toFloat()
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ALPHA_8)
        Canvas(bitmap).drawText(text, left, base, p)
        val rows = ByteArray(bitmap.rowBytes * h)
        bitmap.copyPixelsToBuffer(ByteBuffer.wrap(rows))
        val cover = if (bitmap.rowBytes == w) rows else ByteArray(w * h).also {
            for (y in 0 until h) rows.copyInto(it, y * w, y * bitmap.rowBytes, y * bitmap.rowBytes + w)
        }
        bitmap.recycle()
        return Lettering(w, h, cover, left, base, p.measureText(text))
    }

    private companion object {
        const val EDGE = 6
    }
}
