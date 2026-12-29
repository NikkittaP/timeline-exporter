package io.github.nikkittap.timelineexporter.film

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.random.Random
import kotlinx.datetime.LocalDate

/**
 * Everything a film says, in its language. The app fills it in, because words,
 * dates, digits and plurals are the phone's business.
 */
interface FilmWords {
    /** What the film opens with, one or two short lines. */
    val title: List<String>

    /** Stands in for a trip whose place has no name. */
    val untitled: String

    /** "Made with …", drawn beside the app's icon, or null in a film without the sign. */
    val sign: String?

    /** Whose map it is; always shown. */
    val sources: String
    val rightToLeft: Boolean

    fun number(km: Long): String
    fun distance(km: Long): String
    fun dates(from: LocalDate, to: LocalDate): String

    /** Under the big number of a trip, "km on the ground in 5 days". */
    fun ground(days: Int): String

    /** Under the big number of the whole film, "km around the world". */
    val world: String
    fun totals(trips: Int, days: Int): String
    fun days(days: Int): String
    fun years(first: Int, last: Int): String
    fun upper(text: String): String
}

/** What a poster is printed with. */
private class Inks(val sky: Int, val sea: Int, val shoal: Int, val land: Int, val ink: Int, val way: Int) {
    val flat = listOf(sky, sea, shoal, land, ink)
}

private val OPENING_INKS = Inks(0xffc21f, 0x1c35b8, 0x3f6bf0, 0xff6f61, 0x0d1550, 0xffffff)
private val OUTRO_INKS = Inks(0xff6b3d, 0x0e2a6b, 0x2c62c9, 0xffd34d, 0x081538, 0xffffff)
private val TRIP_INKS = listOf(
    Inks(0xff9fc0, 0x07575b, 0x2f9c8c, 0xb9e6c4, 0x04292f, 0xff4b1f),
    Inks(0xffd978, 0xe5402a, 0xff7a55, 0xffd9b8, 0x5a0f2c, 0x1a2fa0),
    Inks(0xb8f0e2, 0x3b2bc4, 0x7d6bff, 0xff97cd, 0x1a1060, 0xfff04a),
    Inks(0xffcf9e, 0x0f6e84, 0x39a3ae, 0xffb43d, 0x06303d, 0xd9264a),
    Inks(0xa6dcff, 0x7a1f4e, 0xb5476f, 0xffd27a, 0x350a26, 0x1746a2),
    Inks(0xffb3a1, 0x24306e, 0x4a63b8, 0xd7ecff, 0x121a45, 0xff3d2e),
)

/** Draws any moment of a film in one of three styles. All calls belong to the thread of its [gl]. */
internal class Scene(
    val reel: Reel,
    private val towns: Towns,
    map: FilmMap,
    type: Typesetter,
    private val gl: Gl,
    private val words: FilmWords,
) {
    private class Name(val text: String, val place: DoubleArray)

    /** Titles as they are written, once per trip. */
    private class Texts(val title: String, val dates: String, val names: List<Name>, val sides: IntArray)

    private val style = reel.style
    private val plan = reel.plan
    private val acts = reel.acts
    private val ground = Ground(gl, map)
    private val ink = Ink(gl, type, words.rightToLeft)
    private val social = reel.layout == FilmLayout.SOCIAL
    private val wide = reel.layout == FilmLayout.WIDE
    private val across = reel.layout.across
    private val mirrored = reel.rightToLeft

    /** What the column of words of a wide picture leaves to the trip. */
    private val freeLeft = if (wide && !mirrored) Sheet.COLUMN_WIDTH else 0f
    private val freeRight = if (wide && mirrored) across - Sheet.COLUMN_WIDTH else across
    private val top = Sheet.top(reel.layout, mirrored)
    private val bottom = Sheet.bottom(reel.layout, mirrored)
    private val texts = ArrayList<Texts>()
    private var width = 0
    private var height = 0
    private var u = 1f

    /** Height of the picture when it is [across] wide. */
    private var tall = reel.layout.down
    private var sky = 0
    private var way = 0
    private var lights = 0
    private var town = 0
    private var lamps = 0
    private var stream = 0
    private var data = FloatArray(1 shl 14)
    private var filled = 0

    fun create(width: Int, height: Int) {
        this.width = width
        this.height = height
        u = width / across
        tall = height / u
        ground.create()
        ink.create(width, height)
        sky = gl.program(
            Looks.SCREEN,
            when (style) {
                FilmStyle.NIGHT -> Looks.NIGHT
                FilmStyle.POSTER -> Looks.POSTER
                FilmStyle.PASSPORT -> Looks.PASS
            },
        )
        way = gl.program(Looks.WAY, Looks.THREAD)
        stream = gl.buffer()
        if (style == FilmStyle.NIGHT) lights()
        texts.clear()
        acts.forEach { texts += prepare(it) }
    }

    /** Every town becomes a handful of lights spread as wide as such a town usually is. */
    private fun lights() {
        lights = gl.program(Looks.LIGHTS, Looks.LIGHT)
        val dice = Random(3)
        val out = FloatArray(4 * (towns.size + 260_000))
        var at = 0
        for (i in 0 until towns.size) {
            val lat = towns.lat[i].toDouble()
            val lon = towns.lon[i].toDouble()
            val people = max(300, towns.population[i]) / 1000.0
            val n = (people / 22).coerceIn(1.0, 90.0).toInt()
            val reach = .55 * people.pow(.42) / 111
            val power = (people.pow(.62) / n.toDouble().pow(.8) * .085).toFloat()
            for (j in 0 until n) {
                if (at + 4 > out.size) break
                val a = dice.nextDouble() * 2 * PI
                // Distance from the middle: half of a bell curve.
                val r = if (j == 0) 0.0 else reach * .8 * abs(sqrt(-2 * ln(1 - dice.nextDouble())) * cos(2 * PI * dice.nextDouble()))
                val p = Sphere.unit(lat + sin(a) * r, lon + cos(a) * r / cos(radians(lat)))
                for (k in 0..2) out[at++] = p[k].toFloat()
                out[at++] = power * (.5f + dice.nextFloat())
            }
        }
        lamps = at / 4
        town = gl.buffer()
        gl.bindBuffer(Gl.ARRAY_BUFFER, town)
        gl.bufferData(Gl.ARRAY_BUFFER, out, at, Gl.STATIC_DRAW)
    }

    // ---- Names that stay for the whole trip, so nothing flickers while the camera moves.

    private val tag = when (style) {
        FilmStyle.NIGHT -> FilmFace.PLAIN
        FilmStyle.POSTER -> FilmFace.BOLD
        FilmStyle.PASSPORT -> FilmFace.ITALIC
    }
    private val tagSize = when (style) {
        FilmStyle.NIGHT -> 38f
        FilmStyle.POSTER -> 50f
        FilmStyle.PASSPORT -> 44f
    }

    private class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
        fun over(b: Box): Float {
            val w = min(right, b.right) - max(left, b.left)
            val h = min(bottom, b.bottom) - max(top, b.top)
            return if (w > 0 && h > 0) w * h * .01f + 10 else 0f
        }
    }

    private fun around(x: Float, y: Float, r: Float) = Box(x - r, y - r, x + r, y + r)

    /** A name on the map is only made smaller where it has to fit between borders. */
    private fun tagSize(name: String) = if (social) ink.fit(name, tag, tagSize, SafeZone.RIGHT - SafeZone.LEFT - 8) else tagSize

    private fun box(x: Float, y: Float, name: String, side: Int): Box {
        val h = tagSize(name)
        val w = ink.measure(name, tag, h)
        val left = when (side) {
            0, 1 -> x - w / 2
            2 -> x + 30
            else -> x - 30 - w
        }
        val top = when (side) {
            0 -> y - 30 - h
            1 -> y + 28
            else -> y - h / 2
        }
        return Box(left, top, left + w, top + h)
    }

    /** Names on the map stay between these heights, clear of the other words, where the words are close together. */
    private val ceiling = when (style) {
        FilmStyle.PASSPORT -> top.y(350f)
        else -> top.y(110f)
    }
    private val floor = when (style) {
        FilmStyle.NIGHT -> bottom.y(1480f)
        FilmStyle.POSTER -> bottom.y(1745f)
        FilmStyle.PASSPORT -> bottom.y(1700f)
    }

    /** On a picture [across] wide: x, y and the depth. */
    private fun View.on(p: DoubleArray, lift: Double = 1.0): FloatArray = spot(screen(local(p, lift)))
    private fun spot(q: DoubleArray) =
        floatArrayOf(((q[0] + 1) * across / 2).toFloat(), ((1 - q[1]) * tall / 2).toFloat(), q[2].toFloat())

    private fun prepare(act: Act): Texts {
        val leg = act.leg
        val frame = act.frame
        val candidates = ArrayList<Name>()
        val used = leg.stops.map { it.place }.toMutableList()
        if (style != FilmStyle.POSTER) for (i in towns.around(frame.lat, frame.lon, min(3000.0, frame.extent * .8 + 60), 600)) {
            if (candidates.size >= 9) break
            if (!towns.speaks(i)) continue
            val name = towns.name(i)
            if (name.length > 14) continue
            val p = Sphere.unit(towns.lat[i].toDouble(), towns.lon[i].toDouble())
            // A village next to the hidden circle would say too much.
            if (leg.hidden && towns.population[i] < 100_000 && Sphere.km(p, leg.home) < 15) continue
            if (used.any { Sphere.km(p, it) < frame.extent * .17 }) continue
            used += p
            candidates += Name(name, p)
        }

        // Which side of its point every stop's name takes.
        val v = reel.view(act.time(RIDE + 1.6f))
        val at = leg.stops.map { v.on(it.place) }
        val road = (0..80).map { v.on(leg.route.point(it / 80.0)) }
        val sides = IntArray(at.size)
        for (i in at.indices) {
            var best = Float.MAX_VALUE
            for (side in 0..3) {
                val a = box(at[i][0], at[i][1], leg.stops[i].name, side)
                var cost = side * .5f
                for (j in at.indices) if (j != i) {
                    cost += a.over(around(at[j][0], at[j][1], 24f)) * 2
                    if (j < i) cost += a.over(box(at[j][0], at[j][1], leg.stops[j].name, sides[j])) * 2
                }
                for (p in road) if (p[0] > a.left && p[0] < a.right && p[1] > a.top && p[1] < a.bottom) cost += 5
                val out = when {
                    social -> a.left < SafeZone.LEFT || a.right > SafeZone.RIGHT || a.top < ceiling || a.bottom > floor
                    wide -> a.left < max(20f, freeLeft) || a.right > min(across - 20, freeRight) || a.top < 110 || a.bottom > 1050
                    else -> a.left < 20 || a.right > across - 20
                }
                if (out) cost += 500
                if (cost < best) {
                    best = cost
                    sides[i] = side
                }
            }
        }
        // Other towns give way to the route and to the names on it, all the time
        // they are seen: what is apart from above may meet on a tilted map.
        val taken = listOf(.4f, 1.8f, 3.2f, RIDE + 1.6f).map { c ->
            val w = reel.view(act.time(c))
            val on = leg.stops.map { w.on(it.place) }
            val boxes = on.indices.map { box(on[it][0], on[it][1], leg.stops[it].name, sides[it]) }.toMutableList()
            (0..80).mapTo(boxes) { i -> w.on(leg.route.point(i / 80.0)).let { around(it[0], it[1], 12f) } }
            w to boxes
        }
        val names = candidates.filter { n ->
            val w = ink.measure(n.text, tag, 29f) / 2
            val own = taken.map { (view, _) ->
                view.on(n.place).let { Box(it[0] - w - 8, it[1] - 22, it[0] + w + 8, it[1] + 22) }
            }
            val free = own.indices.all { i -> taken[i].second.none { own[i].over(it) > 0 } }
            if (free) own.forEachIndexed { i, b -> taken[i].second += b }
            free
        }
        return Texts(leg.title?.name ?: words.untitled, words.dates(leg.from, leg.to), names, sides)
    }

    // ---- One frame.

    /** Writes on a [sheet]; everything outside goes straight on the film. */
    private inline fun on(sheet: Sheet, write: () -> Unit) {
        val before = ink.sheet
        ink.sheet = sheet
        write()
        ink.sheet = before
    }

    private lateinit var v: View
    private var t = 0f

    /** 1 close to the ground, 0 when the globe is in view. */
    private var near = 0f
    private var sun = DoubleArray(3)

    fun draw(time: Float, target: Int) {
        t = time
        v = reel.view(t)
        near = 1 - far(900.0, 6000.0)
        ink.nextFrame()
        ground.look(v)
        gl.bindFramebuffer(Gl.FRAMEBUFFER, target)
        gl.viewport(width, height)
        gl.enable(Gl.DEPTH_TEST, false)
        gl.enable(Gl.BLEND, false)
        light()
        turnover()
        globe(0)
        gl.enable(Gl.BLEND, true)
        if (style == FilmStyle.POSTER) {
            // The name of a trip rises from behind the horizon.
            headline()
            gl.blend(Gl.ONE, Gl.ONE_MINUS_SRC_ALPHA)
            globe(1)
            gl.blend(Gl.SRC_ALPHA, Gl.ONE_MINUS_SRC_ALPHA)
        }
        if (style == FilmStyle.NIGHT) shine()
        ways()
        when (style) {
            FilmStyle.NIGHT -> night()
            FilmStyle.POSTER -> poster()
            FilmStyle.PASSPORT -> passport()
        }
    }

    /** 0 to 1 while the picture widens from [a] to [b] kilometres. */
    private fun far(a: Double, b: Double) = step(ln(a), ln(b), ln(v.width))

    private fun light() {
        sun = if (style == FilmStyle.NIGHT) {
            val a = v.turn + .62 - .3 * near
            val e = radians(-24 + 18.5 * near)
            doubleArrayOf(sin(a) * cos(e), cos(a) * cos(e), sin(e))
        } else {
            DoubleArray(3) { v.right[it] * -.55 + v.up[it] * .55 - v.forward[it] * .63 }
        }
    }

    private fun set(program: Int, name: String, a: DoubleArray) =
        gl.uniform(gl.place(program, name), a[0].toFloat(), a[1].toFloat(), a[2].toFloat())

    private fun set(program: Int, name: String, a: Float) = gl.uniform(gl.place(program, name), a)

    private fun look(program: Int) {
        gl.use(program)
        set(program, "eye", v.eye)
        set(program, "right", v.right)
        set(program, "up", v.up)
        set(program, "fwd", v.forward)
        gl.uniform(gl.place(program, "lens"), v.lens.x.toFloat(), v.lens.y.toFloat(), v.shift.toFloat(), v.side.toFloat())
        set(program, "c", v.c.toFloat())
        gl.uniform(gl.place(program, "screen"), width.toFloat(), height.toFloat())
    }

    private fun globe(layer: Int) {
        look(sky)
        set(sky, "unit", u)
        set(sky, "time", t)
        set(sky, "near", near)
        gl.uniform(
            gl.place(sky, "base"), sin(v.lat).toFloat(), cos(v.lat).toFloat(),
            Flat.x(degrees(v.lon)).toFloat(), Flat.y(degrees(v.lat)).toFloat(),
        )
        gl.uniform3(gl.place(sky, "winB"), ground.near)
        gl.uniform3(gl.place(sky, "winM"), ground.middle)
        set(sky, "sun", sun)
        ground.bind()
        gl.uniform(gl.place(sky, "A"), 0)
        gl.uniform(gl.place(sky, "M"), 1)
        gl.uniform(gl.place(sky, "B"), 2)
        if (style == FilmStyle.POSTER) {
            val colors = old.flat + new.flat
            gl.uniform3(gl.place(sky, "pal"), FloatArray(30) {
                val c = colors[it / 3]
                when (it % 3) { 0 -> Ink.red(c); 1 -> Ink.green(c); else -> Ink.blue(c) }
            })
            gl.uniform(gl.place(sky, "wipe"), wipeX, height - wipeY, wipe)
            set(sky, "layer", layer.toFloat())
        }
        if (style == FilmStyle.PASSPORT) set(sky, "page", page())
        gl.drawStrip(0, 4)
    }

    /** How much of the picture the passport's cover still hides. */
    private fun page(): Float = 1 - ease((t - 2.55f) / .95f) * 1.02f

    // ---- Poster: the new colours spread from the place of arrival.

    private var old = OPENING_INKS
    private var new = OPENING_INKS
    private var wipeX = 0f
    private var wipeY = 0f
    private var wipe = 0f
    private val inks get() = if (wipe > 1300 * u) new else old
    private fun inksOf(trip: Int) = TRIP_INKS[trip % TRIP_INKS.size]

    private fun turnover() {
        if (style != FilmStyle.POSTER) return
        old = OPENING_INKS
        new = OPENING_INKS
        wipe = 0f
        for (i in 0..acts.size) {
            val act = acts.getOrNull(i)
            val since = if (act != null) act.clock(t) + 1.35f else t - reel.outro - .05f
            if (since < 0) break
            old = if (i == 0) OPENING_INKS else inksOf(i - 1)
            new = if (act != null) inksOf(i) else OUTRO_INKS
            val f = ease(since)
            wipe = f * f * 2600 * u
            val q = if (act != null) v.screen(v.local(act.leg.door, 1.0)) else doubleArrayOf(0.0, 0.0)
            wipeX = (q[0].coerceIn(-1.2, 1.2) + 1).toFloat() * width / 2
            wipeY = (1 - q[1].coerceIn(-1.2, 1.2)).toFloat() * height / 2
            if (f >= 1) {
                old = new
                wipe = 0f
            }
        }
    }

    // ---- Ways.

    private var thick = 1f

    private fun add(a: DoubleArray, b: DoubleArray, s: Double, e: Double) {
        if (filled + 8 > data.size) data = data.copyOf(data.size * 2)
        for (i in 0..2) {
            data[filled + i] = a[i].toFloat()
            data[filled + 3 + i] = b[i].toFloat()
        }
        data[filled + 6] = s.toFloat()
        data[filled + 7] = e.toFloat()
        filled += 8
    }

    private fun send() {
        if (filled == 0) return
        gl.bindBuffer(Gl.ARRAY_BUFFER, stream)
        gl.bufferData(Gl.ARRAY_BUFFER, data, filled, Gl.STREAM_DRAW)
    }

    /**
     * Draws the pieces that were sent, up to [to]. The first [fade] of the way
     * fades in, the last [fresh] turns to the colour [hot].
     */
    private fun line(
        width: Float, rgb: Int, a: Float, soft: Boolean = false, to: Float = 2f, fade: Float = 0f,
        fresh: Float = 0f, hot: Int = 0, dash: Float = 0f, dx: Float = 0f, dy: Float = 0f,
    ) {
        if (a <= .003f || to <= 0 || filled == 0) return
        look(way)
        set(way, "width", width * thick * u)
        set(way, "soft_", if (soft) 1f else 0f)
        set(way, "dash", dash)
        gl.uniform(gl.place(way, "nudge"), dx * u, -dy * u)
        gl.uniform(gl.place(way, "color"), Ink.red(rgb), Ink.green(rgb), Ink.blue(rgb), a)
        gl.uniform(gl.place(way, "fresh"), Ink.red(hot), Ink.green(hot), Ink.blue(hot), a)
        gl.uniform(gl.place(way, "span"), 0f, to, fade, fresh)
        gl.bindBuffer(Gl.ARRAY_BUFFER, stream)
        gl.attribute(0, 3, Gl.FLOAT, 32, 0, 1)
        gl.attribute(1, 3, Gl.FLOAT, 32, 12, 1)
        gl.attribute(2, 2, Gl.FLOAT, 32, 24, 1)
        // The glow of neighbouring pieces must not add up where they meet.
        if (soft) gl.blendEquation(Gl.MAX)
        gl.drawStrips(4, filled / 8)
        gl.blendEquation(Gl.FUNC_ADD)
        for (i in 0..2) gl.disableAttribute(i)
    }

    private fun ways() {
        val end = ease((t - reel.outro - .2f) / .8f)
        for ((i, act) in acts.withIndex()) {
            if (t < act.start) break
            thick = 1 - .5f * far(900.0, 7000.0)
            road(act)
            thick = 1 - .1f * far(2500.0, 9000.0)
            val route = act.leg.route
            val done = act.ridden(t)
            val c = act.clock(t)
            // Flights in the middle of a trip.
            val stay = max(1 - ease((c - RIDE - CARD) / .7f), end)
            for (k in 1 until route.points.size) if (route.links[k] == Link.AIR && done > route.at[k - 1]) {
                val span = max(1e-6, route.at[k] - route.at[k - 1])
                arc(route.points[k - 1], route.points[k], ((done - route.at[k - 1]) / span).coerceIn(0.0, 1.0).toFloat(), stay, 0f)
            }
            if (!act.leg.flown) continue
            val outro = t >= reel.outro - .1f
            val a = if (outro) end else 1 - ease((c - .1f) / .7f)
            val head = if (outro) ease((t - reel.outro - .25f - i * min(.28f, 1.7f / acts.size)) / 1.3f) else act.flown(t)
            // The beginning fades in, so the arc does not point at the home.
            arc(act.leg.home, act.leg.door, head, a, .13f)
        }
        if (end > 0) for ((i, p) in (acts.filter { !it.leg.flown }.map { it.leg.route.points.last() } + plan.others).withIndex()) {
            val a = ease((t - reel.outro - .5f - (i % 40) * .04f) / .5f)
            val q = v.on(p)
            if (q[2] > 0) dot(q[0], q[1], a)
        }
    }

    private fun dot(x: Float, y: Float, a: Float) = when (style) {
        FilmStyle.NIGHT -> glow(x, y, 20f, 0xdfeaff, a)
        FilmStyle.POSTER -> disc(x, y, 9f, inks.way, a)
        FilmStyle.PASSPORT -> disc(x, y, 7f, RED, a)
    }

    private fun road(act: Act) {
        val route = act.leg.route
        val to = act.ridden(t)
        if (to <= 0) return
        filled = 0
        var p = v.local(route.points[0], LIFT)
        for (k in 1 until route.points.size) {
            val s = route.at[k - 1]
            val e = route.at[k]
            if (s >= to) break
            val n = v.local(if (e > to) route.point(to) else route.points[k], LIFT)
            if (route.links[k] == Link.GROUND) add(p, n, s, min(e, to))
            p = n
        }
        send()
        val hot = if (act.clock(t) < RIDE + .4f) .10f else 0f
        when (style) {
            FilmStyle.NIGHT -> {
                line(58f, 0x3f7dff, .42f, soft = true)
                line(20f, 0x9fd4ff, .7f, soft = true, to = max(to.toFloat(), 1e-4f), fresh = hot, hot = 0xffffff)
                line(6f, 0xf4faff, 1f)
            }
            FilmStyle.POSTER -> {
                line(17f, inks.ink, .85f, dx = 7f, dy = 8f)
                line(17f, inks.way, 1f)
            }
            FilmStyle.PASSPORT -> {
                line(15f, 0xfff4f4, .85f)
                line(8f, RED, 1f)
            }
        }
    }

    /** A flight up to its part [head], with the plane there. */
    private fun arc(from: DoubleArray, to: DoubleArray, head: Float, a: Float, fade: Float) {
        if (a <= 0 || head <= 0) return
        val angle = Sphere.angle(from, to)
        val km = angle * EARTH_KM
        val rise = angle * if (km > 4000) .13 else .22
        fun over(f: Double) = v.local(Sphere.slerp(from, to, f), 1 + rise * 4 * f * (1 - f))
        filled = 0
        val n = max(48.0, angle * 110).toInt()
        var p = over(0.0)
        for (k in 1..n) {
            val f = min(k / n.toDouble(), head.toDouble())
            val q = over(f)
            add(p, q, (k - 1.0) / n, f)
            p = q
            if (f >= head) break
        }
        send()
        val outro = t >= reel.outro - .1f
        val dash = if (!outro && km < 4000) 26f else max(9.0, angle * 46).toFloat()
        when (style) {
            FilmStyle.NIGHT -> {
                line(58f, 0x4a78ff, .36f * a, soft = true, to = head, fade = fade, fresh = .35f, hot = 0xff9db0)
                line(20f, 0xa8d0ff, .6f * a, soft = true, to = head, fade = fade, fresh = .2f, hot = 0xffffff)
                line(6f, 0xf2f8ff, a, to = head, fade = fade)
            }
            FilmStyle.POSTER -> {
                line(13f, inks.ink, .55f * a, to = head, fade = fade, dash = dash, dx = 9f, dy = 14f)
                line(13f, inks.way, a, to = head, fade = fade, dash = dash)
            }
            FilmStyle.PASSPORT -> line(6.5f, if (t < 3.1f) 0xffe3a0 else RED, a, to = head, fade = fade, dash = dash * 1.3f)
        }
        if (head >= 1 || outro) return
        val q = v.screen(over(head.toDouble()))
        if (q[2] <= 0) return
        val b = v.screen(over(max(0.0, head - .012)))
        val s = ease(head * 8) * ease((1 - head) * 9)
        plane(spot(q), atan2(-(q[1] - b[1]) * tall, (q[0] - b[0]) * across).toFloat(), s, a)
    }

    private fun plane(at: FloatArray, angle: Float, s: Float, a: Float) {
        val x = at[0]
        val y = at[1]
        when (style) {
            FilmStyle.NIGHT -> {
                glow(x, y, 95f, 0xffc4cf, a * .8f * s)
                glow(x, y, 26f, 0xffffff, a * s)
            }
            FilmStyle.POSTER -> {
                ink.stamp(ink.plane(), (x + 10) * u, (y + 15) * u, 1.05f * s, angle, inks.ink, .6f * a)
                ink.stamp(ink.plane(), x * u, y * u, 1.05f * s, angle, inks.way, a)
            }
            FilmStyle.PASSPORT -> ink.stamp(ink.plane(), x * u, y * u, .62f * s, angle, RED, a)
        }
    }

    private fun glow(x: Float, y: Float, r: Float, rgb: Int, a: Float) = ink.stamp(ink.glow(), x * u, y * u, r / 64, 0f, rgb, a)
    private fun disc(x: Float, y: Float, r: Float, rgb: Int, a: Float) = ink.stamp(ink.disc(), x * u, y * u, r / 62, 0f, rgb, a)

    private fun shine() {
        look(lights)
        set(lights, "target", v.target)
        set(lights, "sun", sun)
        gl.uniformMatrix3(gl.place(lights, "turn"), FloatArray(9) {
            when (it % 3) { 0 -> v.east; 1 -> v.north; else -> v.target }[it / 3].toFloat()
        })
        // Closer lights are bigger; from afar thousands of them add up, so each is weaker.
        set(lights, "scale", (v.d * (2.2 + 7.5 * near) * u * u).toFloat())
        set(lights, "power", .62f + .35f * near)
        gl.blend(Gl.ONE, Gl.ONE)
        gl.bindBuffer(Gl.ARRAY_BUFFER, town)
        gl.attribute(0, 4, Gl.FLOAT, 16, 0, 0)
        gl.drawPoints(lamps)
        gl.disableAttribute(0)
        gl.blend(Gl.SRC_ALPHA, Gl.ONE_MINUS_SRC_ALPHA)
    }

    // ---- Names on the map.

    private fun names(own: Int, other: Int, halo: Int?) {
        for ((i, act) in acts.withIndex()) {
            val c = act.clock(t)
            if (c > RIDE + CARD || t < act.start) continue
            val shown = ease((c + .5f) / .7f) * (1 - ease((c - RIDE - CARD + .25f) / .35f))
            if (shown <= 0) continue
            for (n in texts[i].names) {
                val q = v.on(n.place)
                if (q[2] < 0) continue
                val x = q[0]
                val y = q[1]
                val edge = shown * if (social) {
                    val half = ink.measure(n.text, tag, 29f) / 2 + 4
                    clamp(min(x - half - SafeZone.LEFT, SafeZone.RIGHT - half - x) / 50) * clamp((y - ceiling - 40) / 90) * clamp((floor - 30 - y) / 90)
                } else {
                    val floor = tall * if (style == FilmStyle.NIGHT) .70f else .80f
                    clamp(min(x - max(70f, freeLeft), min(across - 70, freeRight) - x) / 50) * clamp((y - tall * .23f) / 90) * clamp((floor - y) / 90)
                }
                if (halo != null) for (g in 0..3) {
                    ink.middle(n.text, tag, 29f, x + (g and 1) * 6 - 3, y + 9 + (g shr 1) * 6 - 3, halo, edge * .7f)
                }
                ink.middle(n.text, tag, 29f, x, y + 9, other, edge * if (style == FilmStyle.NIGHT) .62f else .8f)
            }
            val done = act.ridden(t)
            for ((k, s) in act.leg.stops.withIndex()) if (done >= s.part - .004 && c >= -.1f) stop(act, s, texts[i].sides[k], shown, own, halo)
        }
    }

    /** When the way reaches a stop, on the act's clock. */
    private fun born(act: Act, s: Stop): Float {
        var c = 0f
        while (c < RIDE && act.ridden(act.time(c)) < s.part - .004) c += .05f
        return c
    }

    private fun stop(act: Act, s: Stop, side: Int, a: Float, own: Int, halo: Int?) {
        val q = v.on(s.place)
        if (q[2] < 0) return
        val x = q[0]
        val y = q[1]
        val e = act.clock(t) - born(act, s)
        val pop = 1 - (1 - clamp(e / .45f)).pow(3)
        val wave = clamp(e / .9f)
        when (style) {
            FilmStyle.NIGHT -> {
                glow(x, y, 30 + 150 * wave, 0x9fd0ff, (1 - wave) * .6f * a)
                glow(x, y, 34f, 0xffffff, a * pop)
                disc(x, y, 8.5f * pop, 0xffffff, a)
            }
            FilmStyle.POSTER -> {
                disc(x + 6, y + 8, 27 * pop, inks.ink, a * .6f)
                disc(x, y, 27 * pop, inks.way, a)
                disc(x, y, 13 * pop, inks.ink, a)
            }
            FilmStyle.PASSPORT -> {
                disc(x, y, 17 * pop, RED, a)
                disc(x, y, 10 * pop, 0xfff2f2, a)
            }
        }
        val b = box(x, y, s.name, side)
        // Pushed inside while its point is on the picture.
        val low = if (social) SafeZone.LEFT + 4 else 30f
        val high = if (social) SafeZone.RIGHT - 4 else across - 30
        val left = b.left + if (social || x > -40 && x < across + 40) max(0f, low - b.left) - max(0f, b.right - high) else 0f
        val size = tagSize(s.name)
        val base = b.top + size * .84f + (1 - pop) * 14
        // A name leaves with its point when that goes under the other words or off the picture.
        val seen = when {
            social -> clamp((b.top - ceiling) / 20) * clamp((floor - b.bottom - 14) / 20) * clamp((min(x, across - x) + 40) / 40)
            wide -> beside(left, left + b.right - b.left, b, act.clock(t) > RIDE)
            else -> 1f
        }
        val shade = a * pop * seen
        if (halo != null) for (g in 0..7) {
            val w = g * PI / 4
            ink.left(s.name, tag, size, left + (cos(w) * 4).toFloat(), base + (sin(w) * 4).toFloat(), halo, shade * .8f)
        }
        ink.left(s.name, tag, size, left, base, own, shade)
    }

    /** How much of a name on a wide picture is seen: it gives way to the words, which are lower or higher in each style. */
    private fun beside(left: Float, right: Float, b: Box, summary: Boolean): Float {
        val aside = clamp(min(left - freeLeft, freeRight - right) / 40)
        return when (style) {
            FilmStyle.NIGHT -> max(aside, clamp((640 - b.bottom) / 30))
            FilmStyle.POSTER -> max(aside, clamp(((if (summary) 470 else 900) - b.bottom) / 30))
            // The machine readable lines take the whole width.
            FilmStyle.PASSPORT -> max(aside, clamp((b.top - 300) / 30)) * clamp((870 - b.bottom) / 30)
        }
    }

    // ---- What all styles say.

    private fun km(act: Act): Long = (act.leg.groundKm * act.leg.route.covered(act.ridden(t))).roundToLong()

    /** The dates, in a wide picture with the [km] behind them. */
    private fun caption(act: Act, i: Int, km: Long = km(act)) =
        if (wide && act.leg.counts()) texts[i].dates + "  ·  " + words.distance(km) else texts[i].dates

    /** The longest the caption gets: a size fitted to it does not change while the kilometres run. */
    private fun longest(act: Act, i: Int) = caption(act, i, act.leg.groundKm.roundToLong())
    private val years = words.years(plan.firstYear, plan.lastYear)
    private val totalKm = plan.totalKm.roundToLong()
    private fun totals() = words.totals(plan.tripCount, plan.dayCount)

    /** A trip whose way is not in the file has days to tell about, not kilometres. */
    private fun Leg.counts() = groundKm >= 1

    /** The year on its own while the camera flies into it. */
    private fun chapter(act: Act): Float {
        if (!act.chapter || t < act.start) return 0f
        return ease((t - act.start - .1f) / .3f) * (1 - ease((act.clock(t) + 1.75f) / .3f))
    }

    /** Whose map it is, in the last scene. */
    private fun credit(face: FilmFace, rgb: Int, z: Float, y: Float = 1862f) {
        if (z <= 0) return
        val a = ease((z - 1) / .6f)
        ink.start(words.sources, face, 22f, if (style == FilmStyle.POSTER) 60f else 76f, y, rgb, .5f * a)
    }

    /**
     * The app's icon and name, unless paid off: at the top of every frame above
     * all the titles, or in the lower corner of a wide one, away from the words.
     * The icon is a [tile] with the [track] on it, in the colours of the style.
     * A passport has none: only those who paid can make one.
     */
    private fun mark(face: FilmFace, rgb: Int, tile: Int, track: Int, strip: Int? = null) = on(if (wide) Sheet.WHOLE else top) {
        val name = words.sign ?: return@on
        val size = ink.fit(name, face, 40f, 820f)
        val icon = if (strip == null) Ink.LOGO.toFloat() else 40f
        val long = icon + 14 + ink.measure(name, face, size)
        // The name is Latin in every language, so the icon is always on its left.
        val left = if (!wide) 540 - long / 2 else if (mirrored) 56f else across - 56 - long
        val middle = if (wide) 1009f else 71f
        val x = left + icon + 14
        if (strip != null) ink.stretch(ink.block(), left - 12, middle - 29, long + 28, 58f, strip, 1f)
        ink.stretch(ink.tile(), left, middle - icon / 2, icon, icon, tile, 1f)
        ink.stretch(ink.track(), left, middle - icon / 2, icon, icon, track, 1f)
        ink.left(name, face, size, x, middle + 13, rgb, .9f)
    }

    /** A shade over the words' side of a wide picture, from its edge inwards. */
    private fun shade(shade: Ink.Word, reach: Float, rgb: Int, a: Float) =
        if (mirrored) ink.stretch(shade, across, 0f, -reach, tall, rgb, a) else ink.stretch(shade, 0f, 0f, reach, tall, rgb, a)

    // ---- 1. Night flight. Letters light up one by one like windows.

    private fun letters(s: String, size: Float, x: Float, y: Float, rgb: Int, since: Float, a: Float) {
        if (a <= 0 || since <= 0) return
        if (words.rightToLeft || !ink.splits(s)) {
            ink.start(s, FilmFace.THIN, size, x, y, rgb, ease(since / .7f) * a)
            return
        }
        val dice = Random(s.hashCode())
        for (i in s.indices) {
            val k = ease((since - dice.nextFloat() * .55f) / .32f) * a
            if (s[i].isWhitespace()) continue
            ink.left(s.substring(i, i + 1), FilmFace.THIN, size, x + ink.measure(s.substring(0, i), FilmFace.THIN, size), y, rgb, k)
        }
    }

    private fun night() {
        val white = 0xf4f6ff
        val quiet = 0xbcc6ee
        val middle = ease((t - acts[0].start - .6f) / .8f) * (1 - ease((t - reel.outro + .6f) / .6f))
        val ends = max(1 - ease((t - 2.4f) / .8f), ease((t - reel.outro) / .8f))
        val dark = .86f * max(middle, .85f * ends)
        if (wide) {
            shade(ink.aside("dusk side", 0f, .95f, .3f, .82f, .7f, .3f, 1f, 0f), 1250f, 0x0a0d2b, dark)
        } else {
            val dusk = if (social) ink.fade("dusk", 0f, 0f, .26f, .33f, .55f, .87f, .73f, 1f, 1f, .75f) else ink.fade("dusk", 0f, 0f, .35f, .33f, .75f, .87f, 1f, 1f)
            val from = bottom.y(1180f)
            ink.stretch(dusk, 0f, from, 1080f, tall - from, 0x0a0d2b, dark)
        }
        names(0xffffff, 0xcdd5f5, 0x17143c)
        on(bottom) { nightWords(white, quiet) }
        mark(FilmFace.PLAIN, white, tile = 0x1976d2, track = 0xffffff)
    }

    private fun nightWords(white: Int, quiet: Int) {
        val a = 1 - ease((t - 2.5f) / .45f)
        if (a > 0) {
            val size = words.title.minOf { ink.fit(it, FilmFace.THIN, 200f, 950f) }
            for ((i, s) in words.title.withIndex()) {
                letters(s, size, 64f, 1706 - (words.title.size - 1 - i) * size * .93f, white, t - .35f - i * .15f, a)
            }
            ink.start(years, FilmFace.PLAIN, 46f, 76f, 1796f, quiet, a * ease((t - 1.1f) / .5f))
        }
        for ((i, act) in acts.withIndex()) {
            val c = act.clock(t)
            if (t < act.start || c > RIDE + CARD) continue
            letters(words.years(act.leg.from.year, act.leg.from.year), 216f, 64f, 1650f, white, t - act.start, chapter(act))
            if (c < -1.35f) continue
            val leg = act.leg
            val b = 1 - ease((c - RIDE - .05f) / .35f)
            letters(texts[i].title, ink.fit(texts[i].title, FilmFace.THIN, 216f, 940f), 64f, 1650f, white, c + 1.35f, b)
            ink.start(caption(act, i), FilmFace.PLAIN, ink.fit(longest(act, i), FilmFace.PLAIN, 46f, if (wide) 930f else 640f), 76f, 1738f, quiet, ease((c + .85f) / .5f) * b)
            if (!wide && leg.counts()) ink.end(words.distance(km(act)), FilmFace.PLAIN, 46f, 70f, 1738f, white, ease((c - .1f) / .4f) * b)
            val off = 1 - ease((c - RIDE - CARD + .3f) / .3f)
            val d = ease((c - RIDE - .3f) / .35f) * off
            if (d <= 0) continue
            val (big, line) = summary(leg)
            letters(big, ink.fit(big, FilmFace.THIN, 290f, 950f), 54f, 1650f, white, c - RIDE - .25f, off)
            if (line != null) ink.start(line, FilmFace.PLAIN, ink.fit(line, FilmFace.PLAIN, 46f, 930f), 76f, 1738f, quiet, d)
        }
        val z = t - reel.outro - .9f
        if (z > 0) {
            val s = words.number(totalKm)
            letters(s, ink.fit(s, FilmFace.THIN, 290f, 950f), 54f, 1610f, white, z, 1f)
            ink.start(words.world, FilmFace.PLAIN, ink.fit(words.world, FilmFace.PLAIN, 46f, 930f), 76f, 1698f, quiet, ease((z - .5f) / .5f))
            ink.start(totals(), FilmFace.PLAIN, ink.fit(totals(), FilmFace.PLAIN, 46f, 930f), 76f, 1760f, quiet, ease((z - .7f) / .5f))
        }
        credit(FilmFace.PLAIN, 0xffffff, z)
    }

    /** The big words of a trip's summary and the line under them. */
    private fun summary(leg: Leg): Pair<String, String?> =
        if (leg.counts()) words.number(leg.groundKm.roundToLong()) to words.ground(leg.days) else words.days(leg.days) to null

    // ---- 2. Poster.

    /** Overshoots nothing and never quite stops. */
    private fun glide(v: Float): Float = if (v <= 0) 0f else if (v >= 1) 1f else (1 - 2f.pow(-10 * v)) * 1.001f

    /** Height of the horizon straight ahead. */
    private fun horizon(): Float {
        val e = sqrt(v.c + 1)
        val along = Sphere.dot(v.forward, v.eye) + v.forward[2]
        val angle = asin(min(1.0, 1 / e)) - acos((-along / e).coerceIn(-1.0, 1.0))
        return ((1 - (tan(angle) / v.lens.y + v.shift)) * tall / 2).toFloat()
    }

    private fun headline() = on(top) {
        val heavy = FilmFace.HEAVY
        val a = 1 - ease((t - 2.6f) / .5f)
        if (a > 0) {
            val lines = words.title.map(words::upper)
            val size = lines.minOf { ink.fit(it, heavy, if (lines.size > 1) 365f else 460f, 960f) }
            for ((i, s) in lines.withIndex()) {
                val k = glide((t - .25f - i * .2f) / 1.0f)
                ink.start(s, heavy, size, 56f, 120 + size * (.72f + .8f * i) + (1 - k) * 900 - if (social) 0f else (1 - a) * 160, OPENING_INKS.ink, if (social) a else 1f)
            }
        }
        val edge = top.back(horizon())
        for ((i, act) in acts.withIndex()) {
            val c = act.clock(t)
            if (t < act.start || c > RIDE + .8f) continue
            val news = chapter(act)
            if (news > 0) {
                val s = words.years(act.leg.from.year, act.leg.from.year)
                ink.start(s, heavy, 380f, 56f, 400f, inks.ink, news)
            }
            if (c < -.55f) continue
            val s = words.upper(texts[i].title)
            val size = ink.fit(s, heavy, 560f, 968f)
            val cap = size * .711f
            val k = glide((c + .55f) / 1.15f)
            val gone = ease((c - RIDE) / .6f)
            if (wide) {
                on(Sheet.WHOLE) { banner(s, i, k, gone) }
                continue
            }
            // Leaves over the top, or, where buttons may be, the way it came and never above the sign.
            val y = if (social) max(edge, cap + 120) + cap * .03f + max(1 - k, gone) * cap * 1.25f
            else edge + cap * .03f + (1 - k) * cap * 1.25f - gone * (edge + 100)
            ink.middle(s, heavy, size, 540f, y, inksOf(i).ink, 1f)
        }
        if (t > reel.outro + .7f) {
            val drop = (1 - glide((t - reel.outro - .8f) / 1.1f)) * 900
            val s = words.number(totalKm)
            val size = ink.fit(s, heavy, if (social) 430f else 560f, 968f)
            ink.start(s, heavy, size, 56f, 110 + size * .74f + drop, OUTRO_INKS.ink, 1f)
            ink.start(words.world, FilmFace.BOLD, ink.fit(words.world, FilmFace.BOLD, 66f, 960f), 60f, 110 + size * .92f + 58 + drop, OUTRO_INKS.ink, 1f)
            // Below the globe there is no room for the rest between borders.
            if (social) {
                ink.start(totals(), heavy, ink.fit(totals(), heavy, 96f, 960f), 58f, 110 + size * .92f + 160 + drop, OUTRO_INKS.ink, 1f)
                credit(FilmFace.BOLD, OUTRO_INKS.ink, t - reel.outro - .9f, 110 + size * .92f + 204 + drop)
            }
        }
    }

    /** The name of a trip over the whole width of a wide poster: [k] of it has risen, [gone] of it has left. */
    private fun banner(s: String, trip: Int, k: Float, gone: Float) {
        val size = ink.fit(s, FilmFace.HEAVY, 620f, 1800f)
        val cap = size * .711f
        val edge = horizon()
        ink.middle(s, FilmFace.HEAVY, size, across / 2, edge + cap * .03f + (1 - k) * cap * 1.25f - gone * (edge + 100), inksOf(trip).ink, 1f)
    }

    private fun poster() {
        names(0xffffff, 0, inks.ink)
        on(bottom) { posterWords() }
        mark(FilmFace.BOLD, inks.sky, tile = inks.sky, track = inks.ink, strip = inks.ink)
    }

    private fun posterWords() {
        val opened = ease((t - 1.1f) / .4f) * (1 - ease((t - 2.5f) / .4f))
        // Between borders the globe is behind it, as dark as the ink.
        if (social) slab(years, false, 1812f, OPENING_INKS, opened, 600f)
        else ink.start(years, FilmFace.HEAVY, ink.fit(years, FilmFace.HEAVY, 190f, 960f), 56f, 1836f, OPENING_INKS.ink, opened)
        for ((i, act) in acts.withIndex()) {
            val c = act.clock(t)
            if (t < act.start || c < -.2f || c > RIDE + CARD) continue
            val q = inksOf(i)
            val leg = act.leg
            val b = ease((c - .1f) / .4f) * (1 - ease((c - RIDE) / .3f))
            slab(caption(act, i), false, 1812f, q, b, if (wide) 940f else 600f, longest(act, i))
            if (!wide && leg.counts()) slab(words.distance(km(act)), true, 1812f, q, b, 320f)
            val d = c - RIDE - .25f
            if (d <= 0) continue
            val (big, line) = summary(leg)
            val s = words.upper(big)
            val size = ink.fit(s, FilmFace.HEAVY, 600f, 960f)
            val away = 1 - glide(d / .9f) + ease((c - RIDE - CARD + .3f) / .3f)
            // Comes from below the picture, or out of the air where buttons may be below.
            val drop = away * if (social) 45 else 620
            val shown = if (social) clamp(1 - away) else 1f
            val y = (if (line != null) 1700 else if (social) 1715 else 1790) + drop
            ink.start(s, FilmFace.HEAVY, size, if (words.rightToLeft) 48f else 68f, y + 13, q.ink, shown)
            ink.start(s, FilmFace.HEAVY, size, 58f, y, 0xffffff, shown)
            if (line != null) slab(line, false, 1812 + drop, q, shown, 940f)
        }
        val z = t - reel.outro - .9f
        if (z > 0 && !social) {
            val s = totals()
            ink.start(s, FilmFace.HEAVY, ink.fit(s, FilmFace.HEAVY, 120f, 960f), 58f, 1790f, OUTRO_INKS.ink, ease((z - .4f) / .4f))
            credit(FilmFace.BOLD, OUTRO_INKS.ink, z)
        }
    }

    /**
     * Text on a strip of ink, 60 from the side it begins at or, with [last],
     * ends at. The strip is wider than other words, so between borders it moves in.
     */
    private fun slab(s: String, last: Boolean, y: Float, q: Inks, a: Float, widest: Float, longest: String = s) {
        if (a <= 0) return
        val inset = if (social) 74f else 60f
        val size = ink.fit(longest, FilmFace.BOLD, 52f, if (social) widest * (1080 - 2 * inset) / 960 else widest)
        val w = ink.measure(s, FilmFace.BOLD, size)
        val left = if (last != words.rightToLeft) 1080 - inset - w else inset
        ink.stretch(ink.block(), left - 18, y - 52, w + 36, 72f, q.ink, a)
        ink.left(s, FilmFace.BOLD, size, left, y - (52 - size) * .35f, q.sky, a)
    }

    // ---- 3. Passport. A cover, a page per trip, a machine readable line and a stamp.

    private fun passport() {
        val gold = 0xe9c779
        val dark = 0x123a5c
        val cover = page()
        if (cover > 0) {
            // The words are printed on the cover and leave together with it.
            gl.enable(Gl.SCISSOR_TEST, true)
            gl.scissor(0, 0, (cover * width).toInt(), height)
            val s = words.title.joinToString(" ")
            val a = ease((t - .2f) / .5f)
            on(top) { ink.middle(s, FilmFace.SERIF, ink.fit(s, FilmFace.SERIF, 128f, 900f), 540f, if (wide) 620f else 300f, gold, a) }
            // Above the globe or below it, wherever the globe leaves room.
            on(if (social || wide) top else bottom) { ink.middle(years, FilmFace.SERIF, 58f, 540f, if (wide) 730f else if (social) 388f else 1690f, gold, a) }
            gl.enable(Gl.SCISSOR_TEST, false)
        }
        names(0x5c0b27, 0x3a5c78, 0xfdf1f3)
        for ((i, act) in acts.withIndex()) {
            val c = act.clock(t)
            if (t < act.start || c > RIDE + CARD) continue
            val news = chapter(act)
            if (news > 0) {
                veil(news)
                on(top) { ink.start(words.years(act.leg.from.year, act.leg.from.year), FilmFace.SERIF, 190f, 60f, 262f, dark, news) }
            }
            if (c < -1.2f) continue
            val leg = act.leg
            val out = 1 - ease((c - RIDE - CARD + .3f) / .3f)
            val a = ease((c + 1.2f) / .5f) * out
            veil(a)
            on(top) {
                ink.start(texts[i].title, FilmFace.SERIF, ink.fit(texts[i].title, FilmFace.SERIF, 150f, 940f), 68f, 232f, dark, a)
                ink.start(caption(act, i), FilmFace.ITALIC, ink.fit(longest(act, i), FilmFace.ITALIC, 50f, if (wide) 930f else 640f), 72f, 312f, dark, a * .9f)
                if (!wide && leg.counts()) ink.end(words.distance(km(act)), FilmFace.ITALIC, 50f, 70f, 312f, dark, a * .9f * ease(c / .4f))
            }
            val typed = clamp((c + .6f) / RIDE)
            if (wide) codes(leg, WIDE_CODE, typed * 90, 67f, 72f, 956f, 78, a)
            else on(bottom) { codes(leg, CODE, typed * 62, 52.6f, 60f, 1782f, 74, a) }
            val d = c - RIDE - .55f
            if (d <= 0) continue
            val hit = clamp(d / .13f)
            val shake = if (d > .13f && d < .35f) .018f * sin((d - .13f) * 50) * (1 - (d - .13f) / .22f) else 0f
            val rubber = ink.rubber(
                "stamp$i", words.upper(texts[i].title), texts[i].dates,
                if (leg.counts()) words.distance(leg.groundKm.roundToLong()) + ", " + words.days(leg.days) else words.days(leg.days), i,
            )
            ink.stamp(
                rubber, stampX * u, stampY * u, (1.55f - .55f * hit * hit + shake) * bottom.scale, floatArrayOf(-.16f, .11f, -.09f)[i % 3],
                intArrayOf(0x5a2a86, 0x0b6b4f, 0x1f3f9c)[i % 3], hit * .88f * out,
            )
        }
        val z = t - reel.outro - .8f
        if (z > 0) veil(ease(z / .5f))
        if (z <= 0) return
        val s = words.number(totalKm)
        on(top) {
            ink.start(s, FilmFace.SERIF, ink.fit(s, FilmFace.SERIF, 190f, 940f), 60f, 262f, dark, ease(z / .5f))
            ink.start(words.world, FilmFace.ITALIC, ink.fit(words.world, FilmFace.ITALIC, 50f, 930f), 72f, 346f, dark, ease((z - .25f) / .5f))
        }
        on(bottom) { ink.start(totals(), FilmFace.ITALIC, ink.fit(totals(), FilmFace.ITALIC, 50f, 930f), 72f, 1740f, dark, ease((z - .4f) / .5f)) }
        on(bottom) { credit(FilmFace.ITALIC, dark, z) }
    }

    /** Where the stamp hits: under the trip, or under the words of a wide page. */
    private val stampX = if (!wide) bottom.x(684f) else if (mirrored) across - 480 else 480f
    private val stampY = if (wide) 590f else bottom.y(1400f)

    /** The machine readable lines, [typed] signs of them so far. */
    private fun codes(leg: Leg, signs: Int, typed: Float, size: Float, x: Float, y: Float, line: Int, a: Float) =
        machineLines(leg, signs).forEachIndexed { r, text ->
            val n = (typed.toInt() - r * signs).coerceIn(0, signs)
            if (n > 0) ink.left(text.substring(0, n), FilmFace.CODE, size, x, y + r * line, 0x15233f, a)
        }

    private fun veil(a: Float) {
        // The paper reaches the edges of the picture wherever the words are.
        if (wide) {
            shade(ink.aside("page side", 0f, .96f, .55f, .9f, 1f, 0f), 1080f, 0xf6e4ea, a * .92f)
            ink.stretch(ink.fade("page foot", 0f, 0f, .25f, .93f, 1f, 1f), 0f, 850f, across, 230f, 0xe4f1f0, a * .97f)
            return
        }
        val above = if (social) ink.fade("page top", 0f, .8f, .3f, 1f, .69f, .8f, 1f, 0f) else ink.fade("page top", 0f, 1f, .6f, .8f, 1f, 0f)
        val below = if (social) ink.fade("page bottom", 0f, 0f, .15f, .93f, .49f, 1f, 1f, .75f) else ink.fade("page bottom", 0f, 0f, .3f, .93f, 1f, 1f)
        val from = bottom.y(1660f)
        ink.stretch(above, 0f, 0f, 1080f, top.y(470f), 0xf6e4ea, a * .9f)
        ink.stretch(below, 0f, from, 1080f, tall - from, 0xe4f1f0, a * .95f)
    }

    private companion object {
        const val RED = 0xc4103f

        /** Signs in a line of the machine readable zone: of an identity card, and of a passport's wide page. */
        const val CODE = 30
        const val WIDE_CODE = 44

        /** Ways lie a little above the ground, or the globe would cover them. */
        const val LIFT = 1.00004
    }
}

/** The two lines at the bottom of a passport page, [signs] each. */
internal fun machineLines(leg: Leg, signs: Int = 30): List<String> {
    val names = "P<" + machineReadable(leg.title?.latin ?: "") + "<" + leg.stops.joinToString("") { "<" + machineReadable(it.latin) }
    fun day(d: LocalDate) = d.toString().replace("-", "").takeLast(6)
    val numbers = day(leg.from) + "<" + day(leg.to) + "<<" + leg.groundKm.roundToInt().toString().padStart(6, '0') + "KM"
    return listOf(names, numbers).map { it.padEnd(signs, '<').substring(0, signs) }
}

/** Latin capitals without marks, as passports spell names; anything else is a filler. */
internal fun machineReadable(name: String): String = buildString {
    for (c in name.uppercase()) {
        val at = MARKED.indexOf(c)
        append(
            when {
                c in 'A'..'Z' || c in '0'..'9' -> c
                c == 'Æ' || c == 'Ä' -> "AE"
                c == 'Ø' || c == 'Ö' || c == 'Œ' -> "OE"
                c == 'Å' -> "AA"
                c == 'Ü' -> "UE"
                c == 'Þ' -> "TH"
                at >= 0 -> PLAIN[at]
                c == '\'' || c == '’' || c == 'ʻ' || c == '‘' || c == '.' -> ""
                else -> '<'
            },
        )
    }
}

private const val MARKED = "ÀÁÂÃĀĂĄÇĆĈĊČĎĐÐÈÉÊËĒĔĖĘĚĜĞĠĢĤĦÌÍÎÏĨĪĬĮİĴĶĹĻĽĿŁÑŃŅŇÒÓÔÕŌŎŐŔŖŘŚŜŞŠȘŢŤŦȚÙÚÛŨŪŬŮŰŲŴÝŶŸŹŻŽƏẠẢẤẦẨẪẬẮẰẲẴẶẸẺẼẾỀỂỄỆỈỊỌỎỐỒỔỖỘỚỜỞỠỢỤỦỨỪỬỮỰỲỴỶỸƠƯḨḤṬṢẔ"
private const val PLAIN = "AAAAAAACCCCCDDDEEEEEEEEEGGGGHHIIIIIIIIIJKLLLLLNNNNOOOOOOORRRSSSSSTTTTUUUUUUUUUWYYYZZZEAAAAAAAAAAAAEEEEEEEEIIOOOOOOOOOOOOUUUUUUUYYYYOUHHTSZ"
