package io.github.nikkittap.timelineexporter.film

import io.github.nikkittap.timelineexporter.parser.ParsedTimeline
import io.github.nikkittap.timelineexporter.parser.PathPoint
import io.github.nikkittap.timelineexporter.parser.Place
import io.github.nikkittap.timelineexporter.parser.Segment
import io.github.nikkittap.timelineexporter.parser.SegmentKind
import io.github.nikkittap.timelineexporter.trips.TripDetection
import io.github.nikkittap.timelineexporter.trips.detectTrips
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone

/** Draws whole films on paper that only remembers where the words went. */
class SafeZoneTest {
    private val malmo = 55.60 to 13.00
    private val far = 57.70 to 11.97
    private val rome = 41.89 to 12.48
    private val t0 = Instant.parse("2024-11-01T00:00:00Z")
    private fun h(hours: Number) = t0 + (hours.toDouble() * 3600).toLong().seconds

    private val towns = Towns(
        townsFile(
            Town("Llanfairpwllgwyngyllgogerychwyrndrobwll", 57.70, 11.97, 570_000, "SE"),
            Town("Rome", 41.89, 12.48, 2_300_000, "IT"),
            Town("Malmo", 55.60, 13.00, 300_000, "SE"),
            Town("Halmstad", 56.67, 12.86, 70_000, "SE"),
            Town("Varberg", 57.10, 12.25, 35_000, "SE"),
        ),
        "en",
    )

    /** A drive to a town with a very long name, then a flight to Rome in the next year. */
    private val plan: FilmPlan = plan(far, 5)

    /** The same with the drive to [far] and back taking [hours] each way. */
    private fun plan(far: Pair<Double, Double>, hours: Int): FilmPlan {
        val visits = listOf(
            Triple(0, 40, malmo), Triple(40 + hours, 95, far), Triple(95 + hours, 1600, malmo), Triple(1606, 1700, rome), Triple(1706, 1760, malmo),
        ).map { (a, b, at) ->
            Segment(
                SegmentKind.VISIT, h(a), h(b),
                place = Place("p$a", if (at == malmo) "HOME" else "UNKNOWN", at.first, at.second, hierarchyLevel = 0),
            )
        }
        val flights = listOf(1601 to 1604, 1702 to 1705).map { (a, b) ->
            Segment(SegmentKind.ACTIVITY, h(a), h(b), activityType = "FLYING", distanceMeters = 1_530_000.0)
        }
        val road = listOf(Triple(40, malmo, far), Triple(95, far, malmo)).flatMap { (a, from, to) ->
            (0..60).map {
                val f = it / 60.0
                PathPoint(h(a + hours * f), from.first + (to.first - from.first) * f, from.second + (to.second - from.second) * f)
            }
        }
        val all = (visits + flights).sortedBy { it.start }
        val timeline = ParsedTimeline(road, all.size, 0, visits.size, flights.size, segments = all)
        val trips = (detectTrips(timeline, TimeZone.UTC) as TripDetection.Found).trips
        return planFilm(timeline, trips, towns, true, true, secret = 42, zone = TimeZone.UTC)!!
    }

    private class Words(override val rightToLeft: Boolean, signed: Boolean) : FilmWords {
        override val title = listOf("All my very long", "and winding trips")
        override val untitled = "Trip"
        override val sign = if (signed) "Made with Timeline Exporter" else null
        override val sources = "GeoNames, Natural Earth"
        override fun number(km: Long) = "1 234 567 890"
        override fun distance(km: Long) = "$km kilometres"
        override fun dates(from: LocalDate, to: LocalDate) = "from $from up to and including $to"
        override fun ground(days: Int) = "kilometres on the ground in $days wonderful days of travelling"
        override val world = "kilometres around the world, which is a very long way to go"
        override fun totals(trips: Int, days: Int) = "$trips trips and $days days of being away from home altogether"
        override fun days(days: Int) = "$days days"
        override fun years(first: Int, last: Int) = if (first == last) "$first" else "$first–$last"
        override fun upper(text: String) = text.uppercase()
    }

    private object Letters : Typesetter {
        /** What was drawn last, for [Paper] to know the picture it is handed next. */
        var last: Pair<String, Float>? = null

        override fun measure(text: String, face: FilmFace, size: Float, squeeze: Float, spacing: Float) = text.length * size * .5f * squeeze
        override fun draw(text: String, face: FilmFace, size: Float, squeeze: Float, spacing: Float): Lettering {
            last = text to size
            val wide = measure(text, face, size, squeeze, spacing)
            val w = wide.toInt().coerceAtLeast(1)
            val h = (size * .95f).toInt().coerceAtLeast(1)
            return Lettering(w, h, ByteArray(w * h), 0f, size * .75f, wide)
        }
    }

    private object NoMap : FilmMap {
        override fun read(offset: Long, size: Int) =
            if (size == 8) byteArrayOf(0x50, 0x57, 0x30, 0x31, 0, 0, 0, 0) else ByteArray(size)
        override fun gunzip(bytes: ByteArray) = bytes
    }

    /** What was drawn, on a picture whose short side is 1080: [text] in the size [size], or a strip. */
    private class Mark(
        val left: Float, val top: Float, val right: Float, val bottom: Float, val a: Float, val behind: Boolean,
        val text: String?, val size: Float,
    ) {
        fun over(o: Mark) = min(right, o.right) - max(left, o.left) > SLACK && min(bottom, o.bottom) - max(top, o.top) > SLACK
        override fun toString() = "$text $left $top $right $bottom a $a"
    }

    private class Paper(private val scale: Float) : Gl {
        val marks = ArrayList<Mark>()
        private val names = ArrayList<String>()
        private val sizes = HashMap<Int, Pair<Int, Int>>()
        private val texts = HashMap<Int, Pair<String, Float>>()
        private var last = 0
        private var bound = 0
        private var place = FloatArray(4)
        private var a = 0f
        private var layer = 1f
        private var words = false

        override fun program(vertex: String, fragment: String) = ++last
        override fun use(program: Int) { words = false }
        override fun place(program: Int, name: String): Int {
            if (name !in names) names += name
            return names.indexOf(name)
        }
        override fun uniform(place: Int, x: Int) = Unit
        override fun uniform(place: Int, x: Float) { if (names[place] == "layer") layer = x }
        override fun uniform(place: Int, x: Float, y: Float) = Unit
        override fun uniform(place: Int, x: Float, y: Float, z: Float) = Unit
        override fun uniform(place: Int, x: Float, y: Float, z: Float, w: Float) {
            when (names[place]) {
                "place" -> { this.place = floatArrayOf(x, y, z, w); words = true }
                "tint" -> a = w
            }
        }
        override fun uniform3(place: Int, values: FloatArray) = Unit
        override fun uniformMatrix3(place: Int, columns: FloatArray) = Unit
        override fun texture() = ++last
        override fun bindTexture(unit: Int, texture: Int) { if (unit == 0) bound = texture }
        override fun textureParameter(name: Int, value: Int) = Unit
        override fun textureStorage(levels: Int, size: Int) = Unit
        override fun textureAlpha(width: Int, height: Int, bytes: ByteArray) {
            sizes[bound] = width to height
            Letters.last?.let { texts[bound] = it }
            Letters.last = null
        }
        override fun mipmap() = Unit
        override fun deleteTexture(texture: Int) = Unit
        override fun framebuffer() = ++last
        override fun bindFramebuffer(target: Int, framebuffer: Int) = Unit
        override fun attachTexture(texture: Int) = Unit
        override fun attachSamples(samples: Int, size: Int) = Unit
        override fun blit(size: Int) = Unit
        override fun buffer() = ++last
        override fun bindBuffer(target: Int, buffer: Int) = Unit
        override fun bufferData(target: Int, data: FloatArray, count: Int, usage: Int) = Unit
        override fun bufferData(target: Int, data: ShortArray, usage: Int) = Unit
        override fun bufferData(target: Int, data: IntArray, usage: Int) = Unit
        override fun deleteBuffer(buffer: Int) = Unit
        override fun attribute(index: Int, size: Int, type: Int, stride: Int, offset: Int, divisor: Int) = Unit
        override fun disableAttribute(index: Int) = Unit
        override fun drawStrip(first: Int, count: Int) {
            if (!words) return
            words = false
            val (w, h) = sizes[bound] ?: return
            // Fades, lights, dots, planes and the rubber stamp are pictures on the map, not words.
            val s = scale
            fun near(n: Int, m: Int) = abs(n - m * s) <= 1
            if (w == 4 || h == 4 || w == h && (near(w, 128) || near(w, 120)) || near(w, 640) && near(h, 400)) return
            marks += Mark(
                (place[0] - place[2] / 2) / s, (place[1] - place[3] / 2) / s, (place[0] + place[2] / 2) / s, (place[1] + place[3] / 2) / s,
                a, layer == 0f, texts[bound]?.first, (texts[bound]?.second ?: 0f) / s,
            )
        }
        override fun drawStrips(count: Int, instances: Int) = Unit
        override fun drawPoints(count: Int) = Unit
        override fun drawTriangles(count: Int, offset: Int) = Unit
        override fun enable(what: Int, on: Boolean) = Unit
        override fun blend(source: Int, target: Int, sourceAlpha: Int, targetAlpha: Int) = Unit
        override fun blendEquation(mode: Int) = Unit
        override fun colorMask(red: Boolean, green: Boolean, blue: Boolean, alpha: Boolean) = Unit
        override fun clear() = Unit
        override fun viewport(width: Int, height: Int) = Unit
        override fun scissor(x: Int, y: Int, width: Int, height: Int) = Unit
    }

    /** Every place where a word leaves the zone, as "second: left top right bottom". */
    private fun outside(style: FilmStyle, layout: FilmLayout, rightToLeft: Boolean = false, signed: Boolean = true, scale: Float = .25f): List<String> {
        val film = Film(plan, style, layout, rightToLeft)
        val gl = Paper(scale)
        val painter = FilmPainter(film, FilmKit(towns, NoMap, Letters, Words(rightToLeft, signed)), gl)
        painter.create((1080 * scale).toInt(), (1920 * scale).toInt())
        val out = ArrayList<String>()
        var seen = 0
        for (i in 0 until film.frames step 3) {
            gl.marks.clear()
            painter.draw(i / 30f, 0)
            for (m in gl.marks) if (m.a > .02f) {
                seen++
                // A poster's headline comes from behind the globe, which hides what is below.
                val low = !m.behind && m.bottom > SafeZone.BOTTOM + SLACK
                if (m.left < SafeZone.LEFT - SLACK || m.right > SafeZone.RIGHT + SLACK || m.top < SafeZone.TOP - SLACK || low) {
                    out += "$style ${i / 30f}: ${m.left} ${m.top} ${m.right} ${m.bottom} a ${m.a}"
                }
            }
        }
        assertTrue(seen > film.frames / 3, "only $seen words in ${film.frames} frames")
        return out
    }

    @Test
    fun socialWordsStayInTheZone() {
        for (style in FilmStyle.entries) for (rightToLeft in listOf(false, true)) {
            val out = outside(style, FilmLayout.SOCIAL, rightToLeft)
            assertEquals(emptyList(), out.take(12), "${out.size} words outside, right to left: $rightToLeft")
        }
    }

    @Test
    fun socialWordsStayInTheZoneWithoutTheSignAndAtAnotherSize() {
        for (style in FilmStyle.entries) {
            assertEquals(emptyList(), outside(style, FilmLayout.SOCIAL, signed = false, scale = 1 / 3f).take(12))
        }
    }

    /** Runs [check] on a third of the pictures of a wide film. */
    private fun wide(style: FilmStyle, rightToLeft: Boolean, plan: FilmPlan = this.plan, signed: Boolean = true, check: (Float, List<Mark>) -> Unit) {
        val scale = .25f
        val film = Film(plan, style, FilmLayout.WIDE, rightToLeft)
        val gl = Paper(scale)
        val painter = FilmPainter(film, FilmKit(towns, NoMap, Letters, Words(rightToLeft, signed)), gl)
        val (width, height) = film.size((1080 * scale).toInt())
        assertEquals(480 to 270, width to height)
        painter.create(width, height)
        for (i in 0 until film.frames step 3) {
            gl.marks.clear()
            painter.draw(i / 30f, 0)
            check(i / 30f, gl.marks.filter { it.a > .02f })
        }
    }

    /** Names on the map move with it, and are smaller than all other names. */
    private val Mark.onMap get() = size in 25f..52f && (text in listOf("Rome", "Malmo", "Halmstad", "Varberg") || text!!.startsWith("Llanfair"))

    @Test
    fun wideWordsStayInTheColumn() {
        for (style in FilmStyle.entries) for (rightToLeft in listOf(false, true)) {
            val out = ArrayList<String>()
            var seen = 0
            wide(style, rightToLeft, signed = false) { t, marks ->
                for (m in marks) if (m.text != null && !m.onMap) {
                    seen++
                    val all = m.behind || style == FilmStyle.PASSPORT && m.size in 66f..68f
                    // The machine readable lines and a poster's headline take the whole width.
                    val from = if (rightToLeft && !all) 1920 - Sheet.COLUMN_WIDTH else 24f
                    val to = if (!rightToLeft && !all) Sheet.COLUMN_WIDTH else 1896f
                    // The big words of a poster come from above and below.
                    val moves = style == FilmStyle.POSTER
                    if (m.left < from || m.right > to || !moves && (m.top < 20 || m.bottom > 1064)) out += "$style $t: $m"
                }
            }
            assertTrue(seen > 100, "$style: $seen words")
            assertEquals(emptyList(), out.take(12), "${out.size} words outside, right to left: $rightToLeft")
        }
    }

    @Test
    fun wideNamesOnTheMapGiveWayToTheWords() {
        for (style in FilmStyle.entries) for (rightToLeft in listOf(false, true)) {
            val out = ArrayList<String>()
            wide(style, rightToLeft) { t, marks ->
                val (names, words) = marks.filter { it.a > .3f && it.text != null && !it.behind }.partition { it.onMap }
                for (n in names) for (w in words) if (n.over(w)) out += "$style $t: $n over $w"
            }
            assertEquals(emptyList(), out.take(12), "${out.size} names under words, right to left: $rightToLeft")
        }
    }

    @Test
    fun aPassportIsNeverSigned() {
        for (rightToLeft in listOf(false, true)) wide(FilmStyle.PASSPORT, rightToLeft) { t, marks ->
            assertTrue(marks.none { it.text?.startsWith("Made with") == true }, "$t")
        }
        var signed = 0
        wide(FilmStyle.NIGHT, false) { _, marks -> signed += marks.count { it.text?.startsWith("Made with") == true } }
        assertTrue(signed > 100)
    }

    /** Where a point of the globe is on a wide picture. */
    private fun View.at(p: DoubleArray): Pair<Double, Double> = screen(local(p, 1.0)).let { (it[0] + 1) * 960 to (1 - it[1]) * 540 }

    @Test
    fun wideTripsStayBesideTheWords() {
        // A short trip, a long one to the south and a long one to the east.
        for (plan in listOf(plan, plan(36.7 to -4.4, 40), plan(55.75 to 37.6, 40))) for (style in FilmStyle.entries) for (rightToLeft in listOf(false, true)) {
            val out = ArrayList<String>()
            val reel = Film(plan, style, FilmLayout.WIDE, rightToLeft).reel
            // Away from the side of the words, whichever that is.
            fun off(x: Double) = if (rightToLeft) 1920 - x else x
            for (act in reel.acts) {
                val route = act.leg.route
                for (n in (act.land * FILM_FPS).toInt() + 1..(act.ride * FILM_FPS).toInt()) {
                    val t = n / FILM_FPS.toFloat()
                    val (x, y) = reel.view(t).at(route.point(act.ridden(t)))
                    val from = if (style == FilmStyle.POSTER) 400.0 else 900.0
                    if (off(x) !in from..1860.0 || y !in 250.0..900.0) out += "tip ${off(x)} $y, $t s"
                }
                val rest = reel.view(act.ride + (act.end - act.ride) * .7f)
                for (n in 0..60) {
                    val (x, y) = rest.at(route.point(n / 60.0))
                    if (off(x) !in 900.0..1890.0 || y !in 30.0..1050.0) out += "route ${off(x)} $y, ${act.ride} s"
                }
            }
            assertEquals(emptyList(), out.take(12), "$style, right to left: $rightToLeft, way ${plan.legs.first().route.points.size}, ${out.size} out of place")
        }
    }

    @Test
    fun fullScreenWordsGoFurther() {
        for (style in FilmStyle.entries) assertTrue(outside(style, FilmLayout.FULL).size > 100)
    }

    @Test
    fun allLayoutsTakeTheSameTime() {
        for (style in FilmStyle.entries) for (layout in FilmLayout.entries) {
            assertEquals(Film(plan, style).seconds, Film(plan, style, layout).seconds, "$style $layout")
        }
    }

    @Test
    fun theSheetsFillTheZone() {
        val top = Sheet.top(FilmLayout.SOCIAL)
        val bottom = Sheet.bottom(FilmLayout.SOCIAL)
        assertEquals(SafeZone.LEFT, top.x(56f), .01f)
        assertEquals(SafeZone.RIGHT, bottom.x(1024f), .01f)
        assertEquals(SafeZone.TOP, top.y(42f), .01f)
        assertEquals(SafeZone.BOTTOM, bottom.y(1878f), .01f)
        // Right to left mirrors the page before it is laid down, so the buttons stay clear.
        assertEquals(SafeZone.RIGHT, top.x(1080 - 56f), .01f)
        for (sheet in listOf(Sheet.top(FilmLayout.FULL), Sheet.bottom(FilmLayout.FULL))) {
            for (n in listOf(.1f, 56f, 1706.33f)) {
                assertEquals(n, sheet.x(n))
                assertEquals(n, sheet.y(n))
            }
        }
    }

    private companion object {
        /** A rounded pixel of a picture a quarter of the size. */
        const val SLACK = 5f
    }
}
