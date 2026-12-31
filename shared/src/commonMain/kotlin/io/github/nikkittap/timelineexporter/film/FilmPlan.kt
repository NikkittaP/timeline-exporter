package io.github.nikkittap.timelineexporter.film

import io.github.nikkittap.timelineexporter.parser.ParsedTimeline
import io.github.nikkittap.timelineexporter.parser.Segment
import io.github.nikkittap.timelineexporter.session.MAP_GAP_METERS
import io.github.nikkittap.timelineexporter.trips.FLIGHT_MIN_KMH
import io.github.nikkittap.timelineexporter.trips.FLIGHT_MIN_METERS
import io.github.nikkittap.timelineexporter.trips.Home
import io.github.nikkittap.timelineexporter.trips.Position
import io.github.nikkittap.timelineexporter.trips.TransportMode
import io.github.nikkittap.timelineexporter.trips.Trip
import io.github.nikkittap.timelineexporter.trips.haversineMeters
import io.github.nikkittap.timelineexporter.trips.homesOf
import io.github.nikkittap.timelineexporter.trips.positionsOf
import io.github.nikkittap.timelineexporter.trips.transportModeOf
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.UtcOffset
import kotlinx.datetime.asTimeZone
import kotlinx.datetime.toLocalDateTime

/** Films of ticked trips and of one year; a film of all years may have more. */
const val FILM_SCENES = 12
const val FILM_SCENES_ALL_YEARS = 20

/** Everything within this circle around a home is left out; its centre is moved, see [hiddenPlace]. */
private const val HIDDEN_KM = 7.0
private const val HIDDEN_SHIFT_MIN_KM = 1.5
private const val HIDDEN_SHIFT_MAX_KM = 4.5

/** A stop this close to home is home. */
private const val NEAR_HOME_KM = 15.0

/** How one point of a route was reached from the one before. */
internal enum class Link {
    /** Recorded on the ground: the only kind drawn as a line. */
    GROUND,

    /** A flight, drawn as an arc. */
    AIR,

    /** Nobody knows. Never drawn. */
    GAP,
}

/**
 * The route of one trip. [at] is the progress of the camera at every point,
 * 0 to 1; flights and gaps take less of it than their length. [share] is the
 * part of the ground distance covered by then, which drives the counter.
 */
internal class Route(
    val points: Array<DoubleArray>,
    val links: Array<Link>,
    val at: DoubleArray,
    val share: DoubleArray,
) {
    private fun before(part: Double): Int {
        var lo = 0
        var hi = at.size - 1
        while (hi - lo > 1) {
            val mid = (lo + hi) ushr 1
            if (at[mid] <= part) lo = mid else hi = mid
        }
        return lo
    }

    private fun <T> between(part: Double, value: (Int, Double) -> T): T {
        val i = before(part)
        val span = at[i + 1] - at[i]
        return value(i, if (span <= 0) 0.0 else ((part - at[i]) / span).coerceIn(0.0, 1.0))
    }

    fun point(part: Double): DoubleArray = between(part) { i, f -> Sphere.slerp(points[i], points[i + 1], f) }
    fun covered(part: Double): Double = between(part) { i, f -> share[i] + (share[i + 1] - share[i]) * f }
}

/** [latin] is the name as a passport would spell it. */
internal class Stop(val name: String, val latin: String, val place: DoubleArray, val part: Double)

internal class Title(val name: String, val latin: String)

/** One trip of the film. */
internal class Leg(
    val title: Title?,
    val from: LocalDate,
    val to: LocalDate,
    /** Moved aside when [hidden], see [hiddenPlace]. */
    val home: DoubleArray,
    val hidden: Boolean,
    /** Where the route begins: the airport of arrival, or the edge of the hidden circle. */
    val door: DoubleArray,
    val flown: Boolean,
    val route: Route,
    val stops: List<Stop>,
    val groundKm: Double,
) {
    val days: Int = (to.toEpochDays() - from.toEpochDays()).toInt() + 1
}

/**
 * What a film tells: which trips get a scene of their own and what is said
 * about all of them. The totals count every trip asked for, the [skipped]
 * ones too, so a film of a year never understates it.
 */
class FilmPlan internal constructor(
    internal val legs: List<Leg>,
    /** Where the trips without a scene went; dots on the globe at the end. */
    internal val others: List<DoubleArray>,
    val tripCount: Int,
    val dayCount: Int,
    val totalKm: Double,
    val firstYear: Int,
    val lastYear: Int,
    /** True for a film of several years, which announces every new one. */
    internal val chapters: Boolean,
) {
    val sceneCount: Int get() = legs.size
    val skipped: Int get() = tripCount - legs.size
}

/** The year a trip counts towards: the one it started in, on its own clock. */
fun filmYear(trip: Trip, zone: TimeZone = TimeZone.currentSystemDefault()): Int =
    day(trip.start, trip.startOffsetMinutes, zone).year

private fun day(time: Instant, offsetMinutes: Int?, zone: TimeZone): LocalDate =
    time.toLocalDateTime(offsetMinutes?.let { UtcOffset(seconds = it * 60).asTimeZone() } ?: zone).date

/**
 * Plans a film about [trips], or returns null when there is nothing to show.
 *
 * [secret] moves the hidden circles (see [hiddenPlace]). It is a random number
 * the app draws once and keeps, so that two films of the same person hide the
 * home behind the same circle: circles moved anew every time would point at
 * the home by their overlap.
 *
 * Meant for a background thread: a second or so for a large file.
 */
fun planFilm(
    timeline: ParsedTimeline,
    trips: List<Trip>,
    towns: Towns,
    allYears: Boolean = false,
    hideHome: Boolean = true,
    secret: Long = 0,
    zone: TimeZone = TimeZone.currentSystemDefault(),
): FilmPlan? {
    if (trips.isEmpty()) return null
    val positions = positionsOf(timeline)
    val homes = homesOf(timeline, positions, zone) ?: return null
    val planner = Planner(timeline, positions, homes, towns, hideHome, secret, zone)
    val chosen = pickScenes(trips, if (allYears) FILM_SCENES_ALL_YEARS else FILM_SCENES) { filmYear(it, zone) }
    val stops = when {
        chosen.size <= 4 -> 5
        chosen.size <= 8 -> 4
        else -> 3
    }
    val legs = chosen.mapNotNull { planner.leg(it, stops) }
    if (legs.isEmpty()) return null
    val shown = chosen.toSet()
    val days = HashSet<Long>()
    for (t in trips) {
        val last = day(t.end, t.endOffsetMinutes, zone).toEpochDays()
        for (d in day(t.start, t.startOffsetMinutes, zone).toEpochDays()..last) days += d
    }
    val years = trips.map { filmYear(it, zone) }
    return FilmPlan(
        legs = legs,
        others = trips.filter { it !in shown }.map { Sphere.unit(it.farthestLatitude, it.farthestLongitude) },
        tripCount = trips.size,
        dayCount = days.size,
        totalKm = trips.sumOf { it.travelledMeters } / 1000,
        firstYear = years.min(),
        lastYear = years.max(),
        chapters = years.distinct().size > 1 && allYears,
    )
}

/**
 * The trips worth a scene, in time order: far, long and to different places.
 * Every year keeps its best one while there is room.
 */
internal fun pickScenes(trips: List<Trip>, most: Int, yearOf: (Trip) -> Int): List<Trip> {
    val long = trips.filter { !it.isDayTrip }
    val pool = if (trips.size > most && long.size >= 3) long else trips
    if (pool.size <= most) return pool.sortedBy { it.start }
    fun worth(t: Trip) = ln(1 + t.maxDistanceMeters / 1000) +
        1.2 * ln(1 + t.durationSeconds / 86_400.0) - if (t.longAbsence) 3 else 0
    val picked = ArrayList<Trip>()
    fun best(from: List<Trip>): Trip? = from.filter { it !in picked }.maxByOrNull { t ->
        val again = picked.count {
            haversineMeters(it.farthestLatitude, it.farthestLongitude, t.farthestLatitude, t.farthestLongitude) < 150_000
        }
        worth(t) - 1.5 * again
    }
    val byYear = pool.groupBy(yearOf)
    for (year in byYear.keys.sortedByDescending { y -> byYear.getValue(y).maxOf(::worth) }) {
        if (picked.size < most) best(byYear.getValue(year))?.let { picked += it }
    }
    while (picked.size < most) picked += best(pool) ?: break
    return picked.sortedBy { it.start }
}

/**
 * The centre of the circle that hides a home: moved by a distance and a
 * direction that depend on [secret], so the middle of the emptiness is not
 * the home either.
 */
internal fun hiddenPlace(latitude: Double, longitude: Double, secret: Long): DoubleArray {
    val cell = (latitude * 50).roundToLong() * 100_003 + (longitude * 50).roundToLong()
    val dice = Random(secret xor cell * 0x5DEECE66DL)
    val km = HIDDEN_SHIFT_MIN_KM + (HIDDEN_SHIFT_MAX_KM - HIDDEN_SHIFT_MIN_KM) * dice.nextDouble()
    return Sphere.away(Sphere.unit(latitude, longitude), km, dice.nextDouble() * 2 * PI)
}

private class Planner(
    private val timeline: ParsedTimeline,
    private val positions: List<Position>,
    private val homes: List<Home>,
    private val towns: Towns,
    private val hideHome: Boolean,
    private val secret: Long,
    private val zone: TimeZone,
) {
    private class Spot(val time: Instant, val lat: Double, val lon: Double, var broken: Boolean = false) {
        val unit = Sphere.unit(lat, lon)
        var link = Link.GROUND
    }

    /** Every place that was ever home, once per kilometre or so. */
    private val hidden: List<DoubleArray> = if (!hideHome) emptyList() else {
        val seen = ArrayList<DoubleArray>()
        val centres = ArrayList<DoubleArray>()
        for (h in homes) {
            val u = Sphere.unit(h.latitude, h.longitude)
            if (seen.any { Sphere.km(it, u) < 1 }) continue
            seen += u
            centres += hiddenPlace(h.latitude, h.longitude, secret)
        }
        centres
    }

    private fun isHidden(p: DoubleArray) = hidden.any { Sphere.km(it, p) < HIDDEN_KM }

    private fun homeAt(time: Instant): Home = homes.lastOrNull { it.time <= time } ?: homes.first()

    fun leg(trip: Trip, mostStops: Int): Leg? {
        val home = homeAt(trip.start)
        val homeUnit = Sphere.unit(home.latitude, home.longitude)
        val flights = timeline.distinctActivities.filter { it.end > trip.start && it.start < trip.end && isFlight(it) }
        val all = spots(trip, flights)
        if (all.isEmpty()) return null

        // Pieces of the route between flights. The way to the airport, the
        // changes of planes and the way home from the airport are left out.
        val pieces = ArrayList<List<Spot>>()
        var from = 0
        for (i in 1..all.size) if (i == all.size || all[i].link == Link.AIR) {
            pieces += all.subList(from, i)
            from = i
        }
        fun aroundHome(p: List<Spot>) = p.all { Sphere.km(it.unit, homeUnit) < 250 }
        fun change(p: List<Spot>) = p.last().time.epochSeconds - p.first().time.epochSeconds < 8 * 3600 &&
            p.all { Sphere.km(it.unit, p.first().unit) < 40 }
        var a = 0
        var b = pieces.size - 1
        while (a < b && if (a == 0) aroundHome(pieces[a]) else change(pieces[a])) a++
        while (a < b && if (b == pieces.size - 1) aroundHome(pieces[b]) else change(pieces[b])) b--
        val flown = a > 0
        var spots: List<Spot> = pieces.subList(a, b + 1).flatten()
        if (a > 0 || b < pieces.size - 1) if (aroundHome(spots)) {
            // The file has nothing from the place itself but that it was visited.
            spots = listOf(Spot(trip.start, trip.farthestLatitude, trip.farthestLongitude))
        }

        val visible = ArrayList<Spot>()
        var broken = false
        for (s in spots) {
            if (isHidden(s.unit)) broken = visible.isNotEmpty() else {
                if (broken && s.link == Link.GROUND) s.link = Link.GAP
                broken = false
                visible += s
            }
        }
        if (visible.isEmpty()) return null
        if (visible.size == 1) {
            val p = visible[0]
            visible += Spot(p.time, p.lat + .01, p.lon).also { it.link = Link.GAP }
        }

        val stays = stays(trip, all, homeUnit)
        val route = route(visible)
        val centre = if (hideHome) hiddenPlace(home.latitude, home.longitude, secret) else homeUnit
        return Leg(
            title = title(trip, stays, home),
            from = day(trip.start, trip.startOffsetMinutes, zone),
            to = day(trip.end, trip.endOffsetMinutes, zone),
            home = centre,
            hidden = hideHome,
            door = route.points[0],
            flown = flown,
            route = route,
            stops = stops(stays, route, mostStops),
            groundKm = groundKm(trip, flights, all),
        )
    }

    private fun isFlight(s: Segment): Boolean {
        val meters = s.distanceMeters ?: 0.0
        val hours = (s.end.epochSeconds - s.start.epochSeconds).coerceAtLeast(60) / 3600.0
        return transportModeOf(s.activityType) == TransportMode.FLIGHT && meters !in 1.0..100_000.0 ||
            meters >= FLIGHT_MIN_METERS && meters / 1000 / hours >= FLIGHT_MIN_KMH
    }

    /** The positions of the trip with the way each was reached, flights as one link. */
    private fun spots(trip: Trip, flights: List<Segment>): List<Spot> {
        var lo = 0
        var hi = positions.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (positions[mid].time < trip.start) lo = mid + 1 else hi = mid
        }
        val raw = ArrayList<Spot>()
        while (lo < positions.size && positions[lo].time <= trip.end) {
            val p = positions[lo++]
            // Two readings that stay together say nothing new.
            val last = raw.lastOrNull()
            if (last != null && last.lat == p.latitude && last.lon == p.longitude &&
                raw.getOrNull(raw.size - 2)?.let { it.lat == p.latitude && it.lon == p.longitude } == true
            ) {
                raw.removeAt(raw.size - 1)
            }
            raw += Spot(p.time, p.latitude, p.longitude, p.breakBefore || last?.broken == true && last !== raw.lastOrNull())
        }

        fun hours(a: Spot, b: Spot) = (b.time.epochSeconds - a.time.epochSeconds).coerceAtLeast(30) / 3600.0
        // One wild reading: away and back faster than a plane.
        val clean = ArrayList<Spot>()
        for (i in raw.indices) {
            val p = clean.lastOrNull()
            val n = raw.getOrNull(i + 1)
            if (p != null && n != null) {
                val there = Sphere.km(p.unit, raw[i].unit)
                val back = Sphere.km(raw[i].unit, n.unit)
                if (min(there, back) > 3 && Sphere.km(p.unit, n.unit) < .3 * min(there, back) &&
                    there / hours(p, raw[i]) > FLIGHT_MIN_KMH
                ) {
                    n.broken = n.broken || raw[i].broken
                    continue
                }
            }
            clean += raw[i]
        }

        val out = ArrayList<Spot>()
        val byPlane = TransportMode.FLIGHT in trip.transport
        var i = 0
        while (i < clean.size) {
            val s = clean[i]
            val p = out.lastOrNull()
            if (p == null) {
                out += s
                i++
                continue
            }
            fun airborne(a: Spot, b: Spot): Boolean {
                val km = Sphere.km(a.unit, b.unit)
                val middle = Instant.fromEpochSeconds((a.time.epochSeconds + b.time.epochSeconds) / 2)
                return km > 5 && km / hours(a, b) >= FLIGHT_MIN_KMH || km > 1 && flights.any { it.covers(middle) } ||
                    km > 400 && byPlane
            }
            if (airborne(p, s)) {
                var j = i
                while (j + 1 < clean.size && airborne(clean[j], clean[j + 1])) j++
                val end = clean[j]
                if (Sphere.km(p.unit, end.unit) >= FLIGHT_MIN_METERS / 1000) {
                    end.link = Link.AIR
                    out += end
                    i = j + 1
                    continue
                }
            }
            if (s.broken || haversineMeters(p.lat, p.lon, s.lat, s.lon) > MAP_GAP_METERS) s.link = Link.GAP
            out += s
            i++
        }
        return out
    }

    /** Fewer points than recorded, as many as the picture can show. */
    private fun route(all: List<Spot>): Route {
        var south = 90.0
        var north = -90.0
        for (s in all) {
            south = min(south, s.lat)
            north = max(north, s.lat)
        }
        val reach = max((north - south) * 111.2, all.maxOf { Sphere.km(it.unit, all[0].unit) })
        val fine = max(.05, reach / 1500)
        val kept = ArrayList<Spot>()
        for ((i, s) in all.withIndex()) {
            val next = all.getOrNull(i + 1)
            val last = kept.lastOrNull()
            if (last == null || next == null || s.link != Link.GROUND || next.link != Link.GROUND ||
                Sphere.km(last.unit, s.unit) >= fine
            ) kept += s
        }
        val n = kept.size
        val km = DoubleArray(n) { if (it == 0) 0.0 else Sphere.km(kept[it - 1].unit, kept[it].unit) }
        val ground = (1 until n).sumOf { if (kept[it].link == Link.GROUND) km[it] else 0.0 }
        val at = DoubleArray(n)
        val share = DoubleArray(n)
        for (i in 1 until n) {
            val drawn = kept[i].link == Link.GROUND
            at[i] = at[i - 1] + if (drawn) km[i] else min(km[i] * .25, max(ground * .15, 5.0))
            share[i] = share[i - 1] + if (drawn && ground > 0) km[i] / ground else 0.0
        }
        val whole = at[n - 1].takeIf { it > 0 } ?: 1.0
        for (i in 0 until n) at[i] /= whole
        at[n - 1] = 1.0
        share[n - 1] = 1.0
        return Route(Array(n) { kept[it].unit }, Array(n) { kept[it].link }, at, share)
    }

    private class Stay(val town: Int, val first: Instant) {
        var hours = 0.0
        var place = DoubleArray(3)
        var longest = 0.0
    }

    /** Hours per town, from the visits; from the track when a file has none. */
    private fun stays(trip: Trip, all: List<Spot>, home: DoubleArray): List<Stay> {
        val byTown = HashMap<Int, Stay>()
        fun add(lat: Double, lon: Double, start: Instant, end: Instant) {
            val u = Sphere.unit(lat, lon)
            if (Sphere.km(u, home) < NEAR_HOME_KM || isHidden(u)) return
            val town = towns.near(lat, lon)
            if (town < 0) return
            val hours = (min(end.epochSeconds, trip.end.epochSeconds) - max(start.epochSeconds, trip.start.epochSeconds)) / 3600.0
            if (hours <= 0) return
            val s = byTown.getOrPut(town) { Stay(town, start) }
            s.hours += hours
            if (hours > s.longest) {
                s.longest = hours
                s.place = u
            }
        }
        for (v in timeline.visits) {
            val p = v.place ?: continue
            if (v.end > trip.start && v.start < trip.end && (p.hierarchyLevel ?: 0) == 0) add(p.latitude, p.longitude, v.start, v.end)
        }
        if (byTown.isEmpty()) for (i in 1 until all.size) {
            val a = all[i - 1]
            val b = all[i]
            if (Sphere.km(a.unit, b.unit) < 2) add(a.lat, a.lon, a.time, b.time)
        }
        return byTown.values.toList()
    }

    private fun town(i: Int) = Title(towns.name(i), towns.original(i))

    private fun title(trip: Trip, stays: List<Stay>, home: Home): Title? {
        if (stays.isEmpty()) {
            val t = towns.near(trip.farthestLatitude, trip.farthestLongitude)
            return if (t < 0) null else town(t)
        }
        val base = towns.near(home.latitude, home.longitude).takeIf { it >= 0 }?.let(towns::country)
        val hours = HashMap<String, Double>()
        for (s in stays) hours[towns.country(s.town)] = (hours[towns.country(s.town)] ?: 0.0) + s.hours
        val total = hours.values.sum()
        val abroad = hours.entries.filter { it.key != base && towns.countryName(it.key) != null }.sortedByDescending { it.value }
        if (abroad.isNotEmpty() && abroad.sumOf { it.value } > total * .35) {
            val names = abroad.take(2).filterIndexed { i, e -> i == 0 || e.value > abroad[0].value * .45 }
            return Title(
                names.joinToString(" – ") { towns.countryName(it.key)!! },
                names.joinToString(" ") { towns.countryName(it.key, "en")!! },
            )
        }
        return town(stays.maxBy { it.hours }.town)
    }

    private fun stops(stays: List<Stay>, route: Route, most: Int): List<Stop> {
        val reach = route.points.maxOf { Sphere.km(it, route.points[0]) }
        val apart = max(4.0, min(400.0, reach) * .15)
        val picked = ArrayList<Stay>()
        for (s in stays.sortedByDescending { sqrt(it.hours) * (1 + .15 * log10(towns.population[it.town] + 10.0)) }) {
            if (picked.size >= most) break
            // Too far from anything drawn: the file knows the place but not the way.
            if (route.points.minOf { Sphere.km(it, s.place) } > max(15.0, reach * .05)) continue
            if (picked.all { Sphere.km(it.place, s.place) > apart }) picked += s
        }
        var from = 0
        return picked.sortedBy { it.first }.map { s ->
            var best = from
            var least = Double.MAX_VALUE
            for (i in from until route.points.size) {
                val km = Sphere.km(route.points[i], s.place)
                if (km < least - 1e-3) {
                    least = km
                    best = i
                }
            }
            from = best
            Stop(towns.name(s.town), towns.original(s.town), s.place, route.at[best])
        }
    }

    /** The app's own distance of the trip without its flights. */
    private fun groundKm(trip: Trip, flights: List<Segment>, all: List<Spot>): Double {
        var air = flights.sumOf { it.distanceMeters ?: 0.0 }
        var drawn = 0.0
        for (i in 1 until all.size) {
            val meters = Sphere.km(all[i - 1].unit, all[i].unit) * 1000
            if (all[i].link == Link.GROUND) drawn += meters
            if (all[i].link != Link.AIR) continue
            val middle = Instant.fromEpochSeconds((all[i - 1].time.epochSeconds + all[i].time.epochSeconds) / 2)
            if (timeline.distinctActivities.none { it.covers(middle) }) air += meters
        }
        val rest = trip.travelledMeters - air
        return (if (rest > 0) rest else drawn) / 1000
    }
}

/** The smallest box around a route, measured from its middle; the 180° meridian does not split it. */
internal class Frame(points: Array<DoubleArray>) {
    val centre: DoubleArray
    val lat: Double
    val lon: Double

    /** The longer side in kilometres, the height counted for less because the picture is tall. */
    val extent: Double
    val tall: Double

    init {
        val sum = DoubleArray(3)
        for (p in points) for (j in 0..2) sum[j] += p[j]
        val middle = Sphere.lon(Sphere.normal(sum))
        var south = 90.0
        var north = -90.0
        var west = 180.0
        var east = -180.0
        for (p in points) {
            val a = Sphere.lat(p)
            val b = wrap(Sphere.lon(p) - middle, 360.0)
            south = min(south, a)
            north = max(north, a)
            west = min(west, b)
            east = max(east, b)
        }
        lat = (south + north) / 2
        lon = wrap(middle + (west + east) / 2, 360.0)
        centre = Sphere.unit(lat, lon)
        tall = (north - south) * 111.2
        extent = max((east - west) * 111.2 * abs(cos(radians(lat))), tall / 1.25)
    }
}
