package io.github.nikkittap.timelineexporter.film

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * The typefaces of the film. [file] is in the film's fonts folder and has the
 * Latin and Cyrillic letters; the other scripts come from the phone's own
 * fonts, at [weight].
 */
enum class FilmFace(
    val file: String,
    val weight: Int,
    /** Axes of a variable font, or null. */
    val axes: String?,
    internal val squeeze: Float,
    internal val spacing: Float,
) {
    THIN("roboto", 200, "'wght' 200, 'wdth' 100", 1f, -.03f),
    PLAIN("roboto", 400, "'wght' 400, 'wdth' 100", 1f, 0f),
    HEAVY("roboto", 900, "'wght' 900, 'wdth' 75", .66f, -.012f),
    BOLD("roboto", 800, "'wght' 800, 'wdth' 75", 1f, 0f),
    SERIF("serif", 400, null, 1f, -.02f),
    ITALIC("serifitalic", 400, null, 1f, 0f),
    CODE("mono", 500, null, 1f, 0f),
}

/** A line of text as a picture: one byte of cover per pixel, the text begins at [left] on the line [base]. */
class Lettering(val width: Int, val height: Int, val cover: ByteArray, val left: Float, val base: Float, val advance: Float)

/** Turns text into pictures with the phone's own text engine, which knows every script. */
interface Typesetter {
    /** [size], and what is returned, in pixels; [squeeze] narrows the letters, [spacing] is in ems. */
    fun measure(text: String, face: FilmFace, size: Float, squeeze: Float, spacing: Float): Float
    fun draw(text: String, face: FilmFace, size: Float, squeeze: Float, spacing: Float): Lettering
}

/** Letters that keep their shape next to any other: these may appear one at a time, narrowed or apart. */
private fun standsAlone(c: Char): Boolean = c < '\u0530' || c in '\u1e00'..'\u20cf' || c == '№'
private fun isEast(c: Char): Boolean = c in '\u2e80'..'\u9fff' || c in '\uac00'..'\ud7af' || c in '\uff00'..'\uffef'

/**
 * Words and small pictures as textures. Sizes and places are for a picture
 * 1080 wide. A right-to-left film is laid out from the right by [start] and
 * [end]; the map itself never turns around. All of it lands where the [sheet]
 * puts it, except what is given in pixels.
 */
internal class Ink(private val gl: Gl, private val type: Typesetter, private val rightToLeft: Boolean) {
    class Word(val texture: Int, val w: Float, val h: Float, val side: Float, val base: Float, val advance: Float) {
        var used = 0
    }

    private val words = HashMap<String, Word>()
    private val widths = HashMap<String, Float>()
    private var program = 0
    private var width = 0
    private var height = 0
    private var turn = 0
    var u = 1f
        private set
    var sheet = Sheet.WHOLE

    fun create(width: Int, height: Int) {
        this.width = width
        this.height = height
        u = min(width, height) / 1080f
        program = gl.program(Looks.WORD, Looks.INK)
    }

    /** Forgets words that were not drawn lately; the counters make a new one for every frame. */
    fun nextFrame() {
        turn++
        if (words.size < 120) return
        val old = words.filterValues { it.used < turn - 30 }
        for ((key, w) in old) {
            gl.deleteTexture(w.texture)
            words.remove(key)
        }
        if (widths.size > 2000) widths.clear()
    }

    /** Whether the letters of [text] may light up one by one. */
    fun splits(text: String): Boolean = text.all { standsAlone(it) || isEast(it) }

    private fun squeeze(text: String, face: FilmFace) = if (text.all(::standsAlone)) face.squeeze else 1f
    private fun spacing(text: String, face: FilmFace) = if (text.all(::standsAlone)) face.spacing else 0f

    fun measure(text: String, face: FilmFace, size: Float): Float = measured(text, face, size * sheet.scale) / sheet.scale

    private fun measured(text: String, face: FilmFace, size: Float): Float = widths.getOrPut("$face/$size/$text") {
        type.measure(text, face, size * u, squeeze(text, face), spacing(text, face)) / u
    }

    fun fit(text: String, face: FilmFace, size: Float, width: Float): Float {
        val m = measure(text, face, size)
        return if (m > width) size * width / m else size
    }

    /** How far the text reaches on the sheet. */
    private fun advance(text: String, face: FilmFace, size: Float) = word(text, face, size * sheet.scale).advance / sheet.scale

    /** [size] is that on the film. */
    private fun word(text: String, face: FilmFace, size: Float): Word = words.getOrPut("$face/$size/$text") {
        val l = type.draw(text, face, size * u, squeeze(text, face), spacing(text, face))
        Word(upload(l.width, l.height, l.cover), l.width.toFloat(), l.height.toFloat(), l.left, l.base, l.advance / u)
    }.also { it.used = turn }

    fun letters(text: String, face: FilmFace, size: Float): Lettering =
        type.draw(text, face, size, squeeze(text, face), spacing(text, face))

    /** A picture made once, [w] by [h]; [cover] is given pixels of the scaled picture. */
    fun art(key: String, w: Int, h: Int, scaled: Boolean = true, cover: (Int, Int) -> ByteArray): Word =
        words.getOrPut(key) {
            val a = if (scaled) max(1, (w * u).roundToInt()) else w
            val b = if (scaled) max(1, (h * u).roundToInt()) else h
            Word(upload(a, b, cover(a, b)), w * u, h * u, 0f, 0f, 0f)
        }.also { it.used = turn }

    private fun upload(w: Int, h: Int, cover: ByteArray): Int {
        val id = gl.texture()
        gl.bindTexture(0, id)
        gl.textureParameter(Gl.TEXTURE_MIN_FILTER, Gl.LINEAR_MIPMAP_LINEAR)
        gl.textureParameter(Gl.TEXTURE_MAG_FILTER, Gl.LINEAR)
        gl.textureParameter(Gl.TEXTURE_WRAP_S, Gl.CLAMP_TO_EDGE)
        gl.textureParameter(Gl.TEXTURE_WRAP_T, Gl.CLAMP_TO_EDGE)
        gl.textureAlpha(w, h, cover)
        gl.mipmap()
        return id
    }

    /** A line of text from its left edge; [y] is the line the letters stand on. */
    fun left(text: String, face: FilmFace, size: Float, x: Float, y: Float, rgb: Int, a: Float) {
        if (a <= NOTHING || text.isEmpty()) return
        val w = word(text, face, size * sheet.scale)
        stamp(w, sheet.x(x) * u - w.side + w.w / 2, sheet.y(y) * u - w.base + w.h / 2, 1f, 0f, rgb, a)
    }

    private fun right(text: String, face: FilmFace, size: Float, x: Float, y: Float, rgb: Int, a: Float) {
        if (a > NOTHING) left(text, face, size, x - advance(text, face, size), y, rgb, a)
    }

    /** From the side reading starts at, [x] away from it. */
    fun start(text: String, face: FilmFace, size: Float, x: Float, y: Float, rgb: Int, a: Float) =
        if (rightToLeft) right(text, face, size, 1080 - x, y, rgb, a) else left(text, face, size, x, y, rgb, a)

    /** Up to the side reading ends at, [x] away from it. */
    fun end(text: String, face: FilmFace, size: Float, x: Float, y: Float, rgb: Int, a: Float) =
        if (rightToLeft) left(text, face, size, x, y, rgb, a) else right(text, face, size, 1080 - x, y, rgb, a)

    fun middle(text: String, face: FilmFace, size: Float, x: Float, y: Float, rgb: Int, a: Float) {
        if (a > NOTHING) left(text, face, size, x - advance(text, face, size) / 2, y, rgb, a)
    }

    /** Any picture around its centre, in pixels. */
    fun stamp(w: Word, x: Float, y: Float, scale: Float, angle: Float, rgb: Int, a: Float) =
        draw(w, x, y, w.w * scale, w.h * scale, angle, rgb, a)

    /** A picture pulled over a rectangle. */
    fun stretch(w: Word, x: Float, y: Float, wide: Float, high: Float, rgb: Int, a: Float) =
        draw(w, sheet.x(x + wide / 2) * u, sheet.y(y + high / 2) * u, wide * sheet.scale * u, high * sheet.scale * u, 0f, rgb, a)

    private fun draw(word: Word, x: Float, y: Float, w: Float, h: Float, angle: Float, rgb: Int, a: Float) {
        if (a <= NOTHING) return
        gl.use(program)
        gl.blend(Gl.ONE, Gl.ONE_MINUS_SRC_ALPHA)
        gl.bindTexture(0, word.texture)
        gl.uniform(gl.place(program, "image"), 0)
        gl.uniform(gl.place(program, "place"), x, y, w, h)
        gl.uniform(gl.place(program, "turn"), cos(angle), sin(angle), 0f, 0f)
        gl.uniform(gl.place(program, "screen"), width.toFloat(), height.toFloat())
        gl.uniform(gl.place(program, "tint"), red(rgb), green(rgb), blue(rgb), a)
        gl.drawStrip(0, 4)
        gl.blend(Gl.SRC_ALPHA, Gl.ONE_MINUS_SRC_ALPHA)
    }

    // ---- Pictures.

    private fun paint(w: Int, h: Int, cover: (Float, Float) -> Float) = ByteArray(w * h) {
        (clamp(cover(it % w + .5f, it / w + .5f)) * 255).roundToInt().toByte()
    }

    fun glow(): Word = art("glow", 128, 128) { w, h ->
        paint(w, h) { x, y -> ramp(hypot(x - w / 2f, y - h / 2f) / (w / 2f), GLOW) }
    }

    fun disc(): Word = art("disc", 128, 128) { w, h ->
        paint(w, h) { x, y -> w * .484f - hypot(x - w / 2f, y - h / 2f) + .5f }
    }

    fun block(): Word = art("block", 16, 16) { w, h -> paint(w, h) { _, _ -> 1f } }

    /** The app's icon in two layers of one size, each in a colour of its own: the tile. */
    fun tile(): Word = art("tile", LOGO, LOGO) { w, h ->
        val half = w / 2f
        val r = w * .27f
        paint(w, h) { x, y ->
            val a = abs(x - half) - (half - r)
            val b = abs(y - half) - (half - r)
            r - hypot(max(0f, a), max(0f, b)) - min(0f, max(a, b)) + .5f
        }
    }

    /** And the track on it, as in ic_launcher_foreground.xml but bolder, to be read this small. */
    fun track(): Word = art("track", LOGO, LOGO) { w, h ->
        val s = w / 86f
        paint(w, h) { px, py ->
            val x = px / s + 15
            val y = py / s + 14
            var near = Float.MAX_VALUE
            for (i in 0 until TRACK.size - 2 step 2) {
                val bx = TRACK[i + 2] - TRACK[i]
                val by = TRACK[i + 3] - TRACK[i + 1]
                val f = clamp(((x - TRACK[i]) * bx + (y - TRACK[i + 1]) * by) / (bx * bx + by * by))
                near = min(near, hypot(x - TRACK[i] - bx * f, y - TRACK[i + 1] - by * f) - 3.8f)
            }
            for (i in intArrayOf(0, TRACK.size - 2)) near = min(near, hypot(x - TRACK[i], y - TRACK[i + 1]) - 8.5f)
            .5f - near * s
        }
    }

    /** A vertical fade through [stops]: place and strength in turn. */
    fun fade(key: String, vararg stops: Float): Word = art(key, 4, 256, scaled = false) { w, h ->
        paint(w, h) { _, y -> ramp(y / h, stops) }
    }

    /** The same from the left to the right. */
    fun aside(key: String, vararg stops: Float): Word = art(key, 256, 4, scaled = false) { w, h ->
        paint(w, h) { x, _ -> ramp(x / w, stops) }
    }

    fun plane(): Word = art("plane", 120, 120) { w, h ->
        paint(w, h) { x, y ->
            var sum = 0
            for (i in 0 until 16) if (inPlane((x - .375f + i % 4 * .25f) * 120 / w - 60, (y - .375f + i / 4 * .25f) * 120 / h - 60)) sum++
            sum / 16f
        }
    }

    private fun inPlane(x: Float, y0: Float): Boolean {
        val y = -abs(y0)
        var inside = false
        var near = Float.MAX_VALUE
        val n = PLANE.size / 2
        for (i in 0 until n) {
            val ax = PLANE[i * 2]
            val ay = PLANE[i * 2 + 1]
            val bx = PLANE[(i + 1) % n * 2]
            val by = PLANE[(i + 1) % n * 2 + 1]
            if ((ay > y) != (by > y) && x < (bx - ax) * (y - ay) / (by - ay) + ax) inside = !inside
            val l = (bx - ax) * (bx - ax) + (by - ay) * (by - ay)
            val f = clamp(((x - ax) * (bx - ax) + (y - ay) * (by - ay)) / l)
            near = min(near, hypot(x - ax - (bx - ax) * f, y - ay - (by - ay) * f))
        }
        return inside || near < 2.5f
    }

    /** A rubber stamp, 640 by 400: a frame, three lines and the wear of long use. */
    fun rubber(key: String, title: String, first: String, second: String, shape: Int): Word = art(key, 640, 400) { w, h ->
        val s = w / 640f
        val round = when (shape % 3) { 0 -> 34f; 1 -> 180f; else -> 90f }
        fun frame(x: Float, y: Float, inset: Float, r: Float): Float {
            val a = max(0f, abs(x - 320) - (320 - inset - r))
            val b = max(0f, abs(y - 200) - (200 - inset - r))
            return abs(hypot(a, b) - r + min(0f, max(abs(x - 320) - (320 - inset - r), abs(y - 200) - (200 - inset - r))))
        }
        val out = paint(w, h) { px, py ->
            val x = px / s
            val y = py / s
            max((5.5f - frame(x, y, 20f, round)) * s + .5f, (1.75f - frame(x, y, 37f, max(12f, round - 15))) * s + .5f)
        }
        fun line(text: String, size: Float, base: Float, widest: Float) {
            val wide = measure(text, FilmFace.BOLD, 100f)
            val l = letters(text, FilmFace.BOLD, min(size, 100 * widest / max(1f, wide)) * s)
            val left = (w / 2f - l.advance / 2 - l.left).roundToInt()
            val top = (base * s - l.base).roundToInt()
            for (y in max(0, -top) until min(l.height, h - top)) for (x in max(0, -left) until min(l.width, w - left)) {
                val i = (y + top) * w + x + left
                out[i] = max(out[i].toInt() and 255, l.cover[y * l.width + x].toInt() and 255).toByte()
            }
        }
        line(title, 112f, 188f, 470f)
        line(first, 47f, 254f, 480f)
        line(second, 47f, 314f, 480f)
        val dice = Random(shape + 4)
        fun wear(x: Float, y: Float, r: Float, a: Float) {
            for (j in max(0, ((y - r) * s).toInt())..min(h - 1, ceil((y + r) * s).toInt())) {
                for (i in max(0, ((x - r) * s).toInt())..min(w - 1, ceil((x + r) * s).toInt())) {
                    val k = clamp((r - hypot((i + .5f) / s - x, (j + .5f) / s - y)) * s + .5f) * a
                    val at = j * w + i
                    if (k > 0) out[at] = ((out[at].toInt() and 255) * (1 - k)).roundToInt().toByte()
                }
            }
        }
        repeat(900) {
            wear(dice.nextFloat() * 640, dice.nextFloat() * 400, .6f + dice.nextFloat() * dice.nextFloat() * 3.4f, .24f + dice.nextFloat() * .7f)
        }
        repeat(14) { wear(dice.nextFloat() * 640, dice.nextFloat() * 400, 18 + dice.nextFloat() * 34, .18f) }
        out
    }

    private fun ramp(at: Float, stops: FloatArray): Float {
        var i = 0
        while (i + 2 < stops.size && stops[i + 2] < at) i += 2
        if (i + 2 >= stops.size) return stops[stops.size - 1]
        val f = clamp((at - stops[i]) / (stops[i + 2] - stops[i]))
        return stops[i + 1] + (stops[i + 3] - stops[i + 1]) * f
    }

    companion object {
        private const val NOTHING = .003f
        /** The icon's side. */
        const val LOGO = 50
        private val TRACK = floatArrayOf(32f, 78f, 44f, 60f, 58f, 66f, 66f, 48f, 78f, 54f, 84f, 36f)
        private val GLOW = floatArrayOf(0f, 1f, .22f, .4f, .55f, .094f, 1f, 0f)
        private val PLANE = floatArrayOf(56f, 0f, 44f, -6f, 20f, -7f, -6f, -46f, -17f, -46f, -5f, -7f, -30f, -6f, -40f, -19f, -48f, -19f, -42f, 0f)
        fun red(rgb: Int) = (rgb shr 16 and 255) / 255f
        fun green(rgb: Int) = (rgb shr 8 and 255) / 255f
        fun blue(rgb: Int) = (rgb and 255) / 255f
    }
}
