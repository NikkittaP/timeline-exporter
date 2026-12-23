package io.github.nikkittap.timelineexporter.film

import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** The world map file on this phone. */
interface FilmMap {
    fun read(offset: Long, size: Int): ByteArray
    fun gunzip(bytes: ByteArray): ByteArray
}

/** Units along the side of a tile. */
private const val TILE = 32000

/** Tiles of the world: Natural Earth at two sizes, 4 by 4 and 64 by 64. */
internal class Tiles(private val map: FilmMap) {
    private class Entry(val offset: Long, val size: Int)

    private val index = HashMap<Int, Entry>()

    init {
        val head = Bytes(map.read(0, 8))
        require(head.i32() == MAGIC) { "Not a map file" }
        val n = head.i32()
        val b = Bytes(map.read(8, n * ROW))
        var at = 8L + n * ROW
        repeat(n) {
            val z = if (b.i8() == 0) 2 else 6
            val x = b.i16()
            val y = b.i16()
            val size = b.i32()
            index[key(z, x, y)] = Entry(at, size)
            at += size
        }
    }

    /** Vertices of a tile. The layers are land, lakes and towns; the lines borders, highways and roads. */
    class Part(val fills: ShortArray, val indices: IntArray, val lines: ShortArray, val fill: IntArray, val line: IntArray)

    fun load(z: Int, x: Int, y: Int): Part? {
        val e = index[key(z, x, y)] ?: return null
        val b = Bytes(map.gunzip(map.read(e.offset, e.size)))
        var points = 0
        var corners = 0
        repeat(3) {
            val v = b.i32()
            val k = b.i32()
            points += v
            corners += k
            b.skip(v * 4 + k * 2)
        }
        var pieces = 0
        repeat(3) {
            repeat(b.i32()) {
                val c = b.u16()
                pieces += c - 1
                b.skip(c * 4)
            }
        }
        b.at = 0
        val fills = ShortArray(points * 2)
        val indices = IntArray(corners)
        val lines = ShortArray(pieces * 4)
        val fill = IntArray(4)
        val line = IntArray(4)
        points = 0
        corners = 0
        for (i in 0..2) {
            val v = b.i32()
            val k = b.i32()
            for (j in points * 2 until (points + v) * 2) fills[j] = b.i16().toShort()
            for (j in corners until corners + k) indices[j] = points + b.u16()
            points += v
            corners += k
            fill[i + 1] = corners
        }
        var at = 0
        for (i in 0..2) {
            repeat(b.i32()) {
                val c = b.u16()
                var px = b.i16().toShort()
                var py = b.i16().toShort()
                repeat(c - 1) {
                    lines[at++] = px
                    lines[at++] = py
                    px = b.i16().toShort()
                    py = b.i16().toShort()
                    lines[at++] = px
                    lines[at++] = py
                }
            }
            line[i + 1] = at / 4
        }
        return Part(fills, indices, lines, fill, line)
    }

    companion object {
        private const val MAGIC = 0x50573031
        private const val ROW = 9
        fun key(z: Int, x: Int, y: Int): Int = (z shl 16) or (x shl 8) or y
    }
}

/**
 * Paints windows of the flat map into textures: red is land, green borders,
 * blue towns, alpha roads. One holds the whole world, two follow the camera.
 */
internal class Ground(private val gl: Gl, map: FilmMap) {
    private class Tile(val fills: Int, val indices: Int, val lines: Int, val fill: IntArray, val line: IntArray) {
        var used = 0
    }

    private class Placed(val tile: Tile, val x: Double, val y: Double)

    private val pack = Tiles(map)
    private val tiles = HashMap<Int, Tile?>()
    private val textures = IntArray(3)
    private val frames = IntArray(4)
    private var fill = 0
    private var line = 0
    private var turn = 0

    /** Middle relative to the camera's target and size of the two windows, in map units. */
    val near = FloatArray(3)
    val middle = FloatArray(3)

    fun create() {
        fill = gl.program(Looks.FILL, Looks.FLAT)
        line = gl.program(Looks.LINE, Looks.CAPSULE)
        for (i in 0..2) {
            textures[i] = gl.texture()
            gl.bindTexture(0, textures[i])
            var levels = 1
            while (SIZES[i] shr levels > 0) levels++
            gl.textureStorage(levels, SIZES[i])
            gl.textureParameter(Gl.TEXTURE_MIN_FILTER, Gl.LINEAR_MIPMAP_LINEAR)
            gl.textureParameter(Gl.TEXTURE_MAG_FILTER, Gl.LINEAR)
            gl.textureParameter(Gl.TEXTURE_WRAP_S, if (i == 0) Gl.REPEAT else Gl.CLAMP_TO_EDGE)
            gl.textureParameter(Gl.TEXTURE_WRAP_T, Gl.CLAMP_TO_EDGE)
            gl.textureParameter(Gl.TEXTURE_MAX_ANISOTROPY, 4)
            frames[i] = gl.framebuffer()
            gl.bindFramebuffer(Gl.FRAMEBUFFER, frames[i])
            gl.attachTexture(textures[i])
        }
        frames[3] = gl.framebuffer()
        gl.bindFramebuffer(Gl.FRAMEBUFFER, frames[3])
        gl.attachSamples(4, SIZES[NEAR])
        paint(WORLD, .5, .5, 1.0, 14000.0)
    }

    fun bind() {
        for (i in 0..2) gl.bindTexture(i, textures[i])
    }

    /** Prepares the map for this view. */
    fun look(v: View) {
        turn++
        near.fill(0f)
        middle.fill(0f)
        val x = Flat.x(degrees(v.lon))
        val y = Flat.y(degrees(v.lat))
        val wide = v.width * 1000 * Flat.metre(y)
        val size = wide * 2.3
        if (size >= .85) return
        val ahead = .32 * wide * sin(v.tilt)
        follow(near, NEAR, v, x, y, ahead, size, v.width)
        if (size < .3) follow(middle, MIDDLE, v, x, y, ahead * 3, size * 4.5, v.width * 3)
        if (tiles.size > 90) {
            val old = tiles.filterValues { it == null || it.used < turn - 40 }
            for ((key, t) in old) {
                if (t == null) continue
                gl.deleteBuffer(t.fills)
                gl.deleteBuffer(t.indices)
                gl.deleteBuffer(t.lines)
                tiles.remove(key)
            }
        }
    }

    private fun follow(window: FloatArray, which: Int, v: View, x: Double, y: Double, ahead: Double, size: Double, km: Double) {
        val cx = x + sin(v.turn) * ahead
        val cy = y - cos(v.turn) * ahead
        window[0] = (cx - x).toFloat()
        window[1] = (cy - y).toFloat()
        window[2] = size.toFloat()
        paint(which, cx, cy, size, km)
    }

    private fun tile(z: Int, x: Int, y: Int): Tile? = tiles.getOrPut(Tiles.key(z, x, y)) {
        val part = pack.load(z, x, y) ?: return null
        val t = Tile(gl.buffer(), gl.buffer(), gl.buffer(), part.fill, part.line)
        gl.bindBuffer(Gl.ARRAY_BUFFER, t.fills)
        gl.bufferData(Gl.ARRAY_BUFFER, part.fills, Gl.STATIC_DRAW)
        gl.bindBuffer(Gl.ELEMENT_ARRAY_BUFFER, t.indices)
        gl.bufferData(Gl.ELEMENT_ARRAY_BUFFER, part.indices, Gl.STATIC_DRAW)
        gl.bindBuffer(Gl.ARRAY_BUFFER, t.lines)
        gl.bufferData(Gl.ARRAY_BUFFER, part.lines, Gl.STATIC_DRAW)
        t
    }?.also { it.used = turn }

    private fun paint(which: Int, cx: Double, cy: Double, size: Double, km: Double) {
        val pixels = SIZES[which]
        val z = if (size < .2) 6 else 2
        val n = 1 shl z
        val shown = ArrayList<Placed>()
        val top = max(0, floor((cy - size / 2) * n).toInt())
        val bottom = min(n - 1, floor((cy + size / 2) * n - 1e-9).toInt())
        for (y in top..bottom) {
            for (x in floor((cx - size / 2) * n).toInt()..floor((cx + size / 2) * n - 1e-9).toInt()) {
                tile(z, x.mod(n), y)?.let { shown += Placed(it, x.toDouble() / n, y.toDouble() / n) }
            }
        }
        gl.bindFramebuffer(Gl.FRAMEBUFFER, frames[if (which == NEAR) 3 else which])
        gl.viewport(pixels, pixels)
        gl.enable(Gl.DEPTH_TEST, false)
        gl.colorMask(true, true, true, true)
        gl.clear()

        val unit = (2 / (size * n * TILE)).toFloat()
        fun put(program: Int, p: Placed) {
            gl.uniform(gl.place(program, "place"), unit, 0f, 0f, -unit)
            gl.uniform(gl.place(program, "home"), ((p.x - cx) * 2 / size).toFloat(), (-(p.y - cy) * 2 / size).toFloat())
        }
        gl.use(fill)
        gl.enable(Gl.BLEND, false)
        for (i in 0..2) {
            // Land is drawn, lakes wipe out everything, towns are added.
            val lake = i == 1
            gl.colorMask(i < 2, lake, i > 0, lake)
            val on = if (lake) 0f else 1f
            gl.uniform(gl.place(fill, "color"), on, on, on, on)
            for (p in shown) {
                val from = p.tile.fill[i]
                val count = p.tile.fill[i + 1] - from
                if (count == 0) continue
                put(fill, p)
                gl.bindBuffer(Gl.ARRAY_BUFFER, p.tile.fills)
                gl.attribute(0, 2, Gl.SHORT, 4, 0, 0)
                gl.bindBuffer(Gl.ELEMENT_ARRAY_BUFFER, p.tile.indices)
                gl.drawTriangles(count, from * 4)
            }
        }
        gl.enable(Gl.BLEND, true)
        gl.blend(Gl.SRC_ALPHA, Gl.ONE_MINUS_SRC_ALPHA, Gl.ONE, Gl.ONE_MINUS_SRC_ALPHA)
        gl.use(line)
        gl.uniform(gl.place(line, "screen"), pixels * .5f, pixels * .5f)
        fun strokes(kind: Int, width: Double) {
            val w = (width * pixels / 2560 * 2.3).toFloat()
            if (w < .12f) return
            gl.uniform(gl.place(line, "width"), max(1f, w))
            gl.uniform(gl.place(line, "color"), 1f, 1f, 1f, min(1f, w))
            for (p in shown) {
                val from = p.tile.line[kind]
                val count = p.tile.line[kind + 1] - from
                if (count == 0) continue
                put(line, p)
                gl.bindBuffer(Gl.ARRAY_BUFFER, p.tile.lines)
                gl.attribute(0, 4, Gl.SHORT, 8, from * 8, 1)
                gl.drawStrips(4, count)
            }
        }
        gl.colorMask(false, false, false, true)
        strokes(1, min(1.6, 170 / km))
        strokes(2, min(1.9, 700 / km))
        gl.colorMask(false, true, false, false)
        strokes(0, if (which == WORLD) .7 else 1.25)
        gl.colorMask(true, true, true, true)
        gl.disableAttribute(0)
        gl.blend(Gl.SRC_ALPHA, Gl.ONE_MINUS_SRC_ALPHA)
        if (which == NEAR) {
            gl.bindFramebuffer(Gl.READ_FRAMEBUFFER, frames[3])
            gl.bindFramebuffer(Gl.DRAW_FRAMEBUFFER, frames[NEAR])
            gl.blit(pixels)
        }
        gl.bindTexture(0, textures[which])
        gl.mipmap()
    }

    private companion object {
        const val WORLD = 0
        const val MIDDLE = 1
        const val NEAR = 2
        val SIZES = intArrayOf(4096, 2048, 2560)
    }
}
