package io.github.nikkittap.timelineexporter.film

import io.github.nikkittap.timelineexporter.parser.ParsedTimeline
import io.github.nikkittap.timelineexporter.parser.PathPoint
import io.github.nikkittap.timelineexporter.parser.Place
import io.github.nikkittap.timelineexporter.parser.Segment
import io.github.nikkittap.timelineexporter.parser.SegmentKind
import io.github.nikkittap.timelineexporter.trips.Trip
import io.github.nikkittap.timelineexporter.trips.TripDetection
import io.github.nikkittap.timelineexporter.trips.detectTrips
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.datetime.TimeZone

/** Invented people around invented homes, on a map of a dozen real cities. */
class FilmPlanTest {
    private val zone = TimeZone.UTC
    private val t0 = Instant.parse("2025-01-01T00:00:00Z")
    private val malmo = 55.60 to 13.00
    private val gothenburg = 57.70 to 11.97
    private val stockholm = 59.33 to 18.07
    private val rome = 41.89 to 12.48
    private val florence = 43.77 to 11.25
    private val auckland = -36.85 to 174.76
    private val suva = -18.14 to 178.44
    private val apia = -13.83 to -171.76

    private val towns = Towns(
        townsFile(
            Town("Stockholm", 59.33, 18.07, 1_500_000, "SE", "ru" to "Стокгольм"),
            Town("Roma", 41.89, 12.48, 2_300_000, "IT", "en" to "Rome", "ru" to "Рим"),
            Town("Auckland", -36.85, 174.76, 1_400_000, "NZ"),
            Town("Göteborg", 57.70, 11.97, 570_000, "SE", "en" to "Gothenburg", "ru" to "Гётеборг"),
            Town("Firenze", 43.77, 11.25, 370_000, "IT", "en" to "Florence", "ru" to "Флоренция"),
            Town("Malmö", 55.60, 13.00, 300_000, "SE", "ru" to "Мальмё"),
            Town("Suva", -18.14, 178.44, 90_000, "FJ"),
            Town("Apia", -13.83, -171.76, 40_000, "WS"),
        ),
        "en",
    )

    private fun h(hours: Number) = t0 + (hours.toDouble() * 3600).toLong().seconds
    private fun visit(a: Number, b: Number, at: Pair<Double, Double>, type: String = "UNKNOWN") = Segment(
        SegmentKind.VISIT, h(a), h(b), place = Place("p$a", type, at.first, at.second, hierarchyLevel = 0),
    )
    private fun flight(a: Number, b: Number, meters: Double) =
        Segment(SegmentKind.ACTIVITY, h(a), h(b), activityType = "FLYING", distanceMeters = meters)
    private fun drive(a: Number, b: Number, from: Pair<Double, Double>, to: Pair<Double, Double>, n: Int = 60) =
        List(n + 1) {
            val f = it / n.toDouble()
            PathPoint(
                h(a.toDouble() + (b.toDouble() - a.toDouble()) * f),
                from.first + (to.first - from.first) * f, from.second + (to.second - from.second) * f,
            )
        }

    private fun timeline(segments: List<Segment>, points: List<PathPoint> = emptyList()) = ParsedTimeline(
        points.sortedBy { it.timeUtc }, segments.size, 0,
        segments.count { it.kind == SegmentKind.VISIT }, segments.count { it.kind == SegmentKind.ACTIVITY },
        segments = segments.sortedBy { it.start },
    )

    private fun trips(t: ParsedTimeline): List<Trip> = (detectTrips(t, zone) as TripDetection.Found).trips
    private fun plan(t: ParsedTimeline, all: Boolean = false, hide: Boolean = true) =
        planFilm(t, trips(t), towns, all, hide, secret = 42, zone = zone)

    /** Home, then a trip of [away] every 100 hours, [n] times. */
    private fun commuter(n: Int, away: List<Pair<Double, Double>>, every: Int = 100): ParsedTimeline {
        val s = ArrayList<Segment>()
        for (i in 0 until n) {
            s += visit(i * every, i * every + 40, malmo, "HOME")
            s += visit(i * every + 45, i * every + every - 5, away[i % away.size])
        }
        s += visit(n * every, n * every + 30, malmo, "HOME")
        return timeline(s)
    }

    private val roadTrip = timeline(
        listOf(visit(0, 10, malmo, "HOME"), visit(14, 40, gothenburg), visit(48, 80, stockholm), visit(88, 100, malmo, "HOME")),
        drive(10, 14, malmo, gothenburg) + drive(40, 48, gothenburg, stockholm) + drive(80, 88, stockholm, malmo),
    )

    private val italy = timeline(
        listOf(
            visit(0, 10, malmo, "HOME"), flight(12, 14.5, 1_530_000.0), visit(15, 60, rome),
            visit(64, 90, florence), flight(92, 94.5, 1_320_000.0), visit(96, 120, malmo, "HOME"),
        ),
        drive(10, 11, malmo, 55.61 to 12.65) + drive(60, 64, rome, florence) + drive(95, 96, 55.61 to 12.65, malmo),
    )

    @Test
    fun aRoadTripHasItsStopsInOrder() {
        val leg = assertNotNull(plan(roadTrip)).legs.single()
        assertEquals(listOf("Gothenburg", "Stockholm"), leg.stops.map { it.name })
        assertEquals("Stockholm", leg.title?.name)
        assertFalse(leg.flown)
        assertTrue(leg.stops[0].part < leg.stops[1].part)
        assertTrue(leg.route.links.all { it == Link.GROUND })
    }

    @Test
    fun aTripByPlaneStartsWhereThePlaneLanded() {
        val leg = assertNotNull(plan(italy)).legs.single()
        assertTrue(leg.flown)
        assertEquals("Italy", leg.title?.name)
        assertEquals(listOf("Rome", "Florence"), leg.stops.map { it.name })
        assertTrue(Sphere.km(leg.door, Sphere.unit(rome.first, rome.second)) < 5)
        assertTrue(leg.route.points.all { Sphere.lat(it) < 45 })
    }

    @Test
    fun namesFollowTheLanguage() {
        val ru = Towns(townsFile(Town("Roma", 41.89, 12.48, 2_300_000, "IT", "en" to "Rome", "ru" to "Рим")), "ru")
        assertEquals("Рим", ru.name(ru.near(41.9, 12.5)))
        assertEquals("Roma", ru.original(0))
        assertEquals("IT-ru", ru.countryName("IT"))
        assertEquals(-1, ru.near(0.0, 0.0))
    }

    @Test
    fun theHomeIsNowhereInTheFilm() {
        val home = Sphere.unit(malmo.first, malmo.second)
        for (secret in 0L until 200) {
            val leg = planFilm(roadTrip, trips(roadTrip), towns, secret = secret, zone = zone)!!.legs.single()
            val shift = Sphere.km(leg.home, home)
            assertTrue(shift in 1.4..4.6, "circle moved by $shift")
            val nearest = leg.route.points.minOf { Sphere.km(it, home) }
            assertTrue(nearest > 2.4, "the route comes within $nearest km")
        }
        val same = List(2) { planFilm(roadTrip, trips(roadTrip), towns, secret = 7, zone = zone)!!.legs[0].home.toList() }
        assertEquals(same[0], same[1])
        val open = plan(roadTrip, hide = false)!!.legs.single()
        assertTrue(Sphere.km(open.route.points[0], home) < .5)
    }

    @Test
    fun aHoleInTheRecordingIsNotDrawn() {
        val t = timeline(
            listOf(visit(0, 10, malmo, "HOME"), visit(14, 40, gothenburg), visit(60, 80, stockholm), visit(100, 110, malmo, "HOME")),
        )
        val route = plan(t)!!.legs.single().route
        for (i in 1 until route.points.size) {
            val km = Sphere.km(route.points[i - 1], route.points[i])
            assertTrue(route.links[i] != Link.GROUND || km <= 80, "$km km drawn")
        }
        assertTrue(Link.GAP in route.links)
    }

    @Test
    fun crossingTheDateLineStaysTogether() {
        val t = timeline(
            listOf(visit(0, 30, suva, "HOME"), visit(60, 100, apia), visit(130, 150, suva, "HOME")),
            drive(30, 60, suva, -13.83 to 188.24).map { it.copy(longitude = wrap(it.longitude, 360.0)) },
        )
        val leg = plan(t)!!.legs.single()
        val frame = Frame(leg.route.points)
        assertTrue(frame.extent < 2000, "${frame.extent} km")
        assertTrue(abs(frame.lon) > 170)
    }

    @Test
    fun aHundredTripsKeepTheBestOnes() {
        val t = commuter(100, listOf(gothenburg, stockholm, rome))
        val all = trips(t)
        assertEquals(100, all.size)
        val year = plan(t)!!
        assertEquals(FILM_SCENES, year.sceneCount)
        assertEquals(100 - FILM_SCENES, year.skipped)
        assertEquals(100, year.tripCount)
        assertEquals(year.legs.map { it.from }, year.legs.map { it.from }.sorted())
        val years = plan(t, all = true)!!
        assertEquals(FILM_SCENES_ALL_YEARS, years.sceneCount)
        assertEquals(setOf(2025, 2026), years.legs.map { it.from.year }.toSet())
        assertTrue(years.chapters && !year.chapters)
    }

    @Test
    fun everyYearHasAScene() {
        val t = commuter(60, listOf(gothenburg), every = 1500)
        val years = plan(t, all = true)!!
        assertEquals((years.firstYear..years.lastYear).toSet(), years.legs.map { it.from.year }.toSet())
    }

    @Test
    fun aTripOverNewYearBelongsToTheYearItStarted() {
        val start = 364 * 24 + 5
        val t = timeline(listOf(visit(0, start, malmo, "HOME"), visit(start + 5, start + 90, rome), visit(start + 96, start + 120, malmo, "HOME")))
        assertEquals(2025, filmYear(trips(t).single(), zone))
        val p = plan(t)!!
        assertEquals(2025, p.firstYear)
        assertEquals(2026, p.legs.single().to.year)
        assertEquals(p.legs.single().days, p.dayCount)
    }

    @Test
    fun anUnfinishedTripWorks() {
        val t = timeline(listOf(visit(0, 200, malmo, "HOME"), visit(206, 260, rome)))
        assertNotNull(plan(t))
    }

    @Test
    fun passportLinesAreLatinCapitals() {
        assertEquals("GOETEBORG", machineReadable("Göteborg"))
        assertEquals("LODZ", machineReadable("Łódź"))
        assertEquals("SAO<PAULO", machineReadable("São Paulo"))
        assertEquals("HA<NOI", machineReadable("Hà Nội"))
        assertEquals("ISTANBUL", machineReadable("İstanbul"))
        val lines = machineLines(plan(italy)!!.legs.single())
        assertTrue(lines.all { it.length == 30 })
        assertTrue(lines[0].startsWith("P<ITALY<<ROMA<FIRENZE"), lines[0])
    }

    @Test
    fun nothingToShowIsNull() {
        val t = timeline(listOf(visit(0, 100, malmo, "HOME")))
        assertNull(plan(t))
        assertNull(planFilm(timeline(emptyList()), emptyList(), towns))
    }

    @Test
    fun theCameraIsSoundInEveryFrame() {
        val films = listOf(
            plan(roadTrip)!!, plan(italy)!!, plan(commuter(1, listOf(auckland)))!!, plan(commuter(100, listOf(gothenburg, rome, auckland)), all = true)!!,
        )
        for (film in films) for (style in FilmStyle.entries) {
            val reel = Reel(film, style)
            assertTrue(reel.length in 15f..125f, "${reel.length} s")
            var last = reel.view(0f)
            for (i in 0..reel.frames) {
                val v = reel.view(i / 30f)
                assertTrue((v.eye + v.up + v.target).all { it.isFinite() })
                assertTrue(v.width in 100.0..14000.0, "${v.width} km wide")
                assertTrue(v.c > 0, "the eye is under the ground")
                // No jumps: never more than a fifth of the picture between two frames.
                assertTrue(Sphere.km(v.target, last.target) < v.width * .2, "jump of ${Sphere.km(v.target, last.target)} km at ${i / 30f} of $style, ${v.width} km wide, film ${films.indexOf(film)}")
                last = v
            }
        }
    }
}

internal class Town(val name: String, val lat: Double, val lon: Double, val people: Int, val iso: String, vararg val names: Pair<String, String>)

/** The same bytes `tools/film_towns.py` writes. */
internal fun townsFile(vararg towns: Town): ByteArray {
    val out = ArrayList<Byte>()
    fun int(v: Int) = repeat(4) { out += (v shr (24 - 8 * it)).toByte() }
    fun text(s: String, sized: Boolean = true) {
        val b = s.encodeToByteArray()
        if (sized) out += b.size.toByte()
        out.addAll(b.toList())
    }
    text("TN02", false)
    int(towns.size)
    for (t in towns.sortedByDescending { it.people }) {
        int((t.lat * 1e6).toInt())
        int((t.lon * 1e6).toInt())
        int(t.people)
        text(t.iso, false)
        text(t.name)
        out += t.names.size.toByte()
        for ((l, n) in t.names) {
            out += Towns.LANGUAGES.indexOf(l).toByte()
            text(n)
        }
    }
    val lands = mapOf("SE" to "Sweden", "IT" to "Italy", "NZ" to "New Zealand", "FJ" to "Fiji", "WS" to "Samoa")
    int(lands.size)
    for ((iso, name) in lands) {
        int(0)
        int(0)
        out += 1.toByte()
        text(iso, false)
        for (l in Towns.LANGUAGES) text(if (l == "en") name else "$iso-$l")
    }
    return out.toByteArray()
}
