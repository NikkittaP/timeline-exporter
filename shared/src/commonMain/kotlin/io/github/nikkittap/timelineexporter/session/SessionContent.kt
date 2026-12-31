package io.github.nikkittap.timelineexporter.session

import io.github.nikkittap.timelineexporter.export.ExportContent
import io.github.nikkittap.timelineexporter.export.ExportPlace
import io.github.nikkittap.timelineexporter.export.exportTrips
import io.github.nikkittap.timelineexporter.export.hasTripFile
import io.github.nikkittap.timelineexporter.export.tripArchiveName
import io.github.nikkittap.timelineexporter.export.writeTripFiles
import io.github.nikkittap.timelineexporter.export.googleMapsUrl
import io.github.nikkittap.timelineexporter.export.localDate
import io.github.nikkittap.timelineexporter.export.trackDayColor
import io.github.nikkittap.timelineexporter.export.trackEpochDay
import io.github.nikkittap.timelineexporter.parser.PathPoint
import io.github.nikkittap.timelineexporter.parser.PlaceEntry
import io.github.nikkittap.timelineexporter.parser.formatCoordinates
import io.github.nikkittap.timelineexporter.parser.placeEntries
import io.github.nikkittap.timelineexporter.trips.Trip
import io.github.nikkittap.timelineexporter.trips.TripDetection
import io.github.nikkittap.timelineexporter.trips.haversineMeters
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.offsetAt
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem

// Trips, places and the map's geometry for the iOS app, in the same
// plain-value style as TimelineSession.kt: epoch milliseconds, epoch days,
// strings, primitive arrays.

/**
 * One detected trip. [startEpochDay] / [endEpochDay] are the local dates where
 * it began and ended (LocalDate.toEpochDays), the dates the Android list shows.
 * [transport] names TransportMode entries, at most two, often none.
 */
class TripInfo(
    val key: Long,
    val startMillis: Long,
    val endMillis: Long,
    val startEpochDay: Long,
    val endEpochDay: Long,
    val durationSeconds: Long,
    val isDayTrip: Boolean,
    val maxDistanceMeters: Double,
    val travelledMeters: Double,
    val travelledEstimated: Boolean,
    val placeCount: Int,
    val openStart: Boolean,
    val openEnd: Boolean,
    val longAbsence: Boolean,
    val transport: List<String>,
    /** The day colour of its first local date, as the trips export draws it. */
    val color: String,
) {
    /** Calendar days touched, "19 July - 1 August" being 14. */
    val dayCount: Int get() = (endEpochDay - startEpochDay + 1).toInt()
}

/** Every trip in the file, oldest first. [noHome]: no home to measure from. */
class TripList(val noHome: Boolean, val trips: List<TripInfo>)

/**
 * One place, as the Places list shows it. [name] is Google's name, or null:
 * the display name (user label, Home, Work, coordinates) is the app's to pick.
 */
class PlaceInfo(
    val key: String,
    val placeId: String?,
    val latitude: Double,
    val longitude: Double,
    val semanticType: String?,
    val name: String?,
    val address: String?,
    val hierarchyLevel: Int,
    val visits: Int,
    val firstVisitMillis: Long,
    val lastVisitMillis: Long,
    val totalSeconds: Long,
    val isHome: Boolean,
    val isWork: Boolean,
    /** "55.59462, 13.00655", the fallback name. */
    val coordinates: String,
    val mapsUrl: String,
)

/**
 * A track ready for the map: points in [latitudes] / [longitudes], cut into
 * pieces. Piece i runs from pieceStarts[i] to pieceStarts[i + 1] - 1 (the
 * last to the end) and is drawn in pieceColors[i], "" meaning the app's own
 * track colour. Thinned to a point budget; [sourcePoints] is the count before.
 */
class MapTrack(
    val latitudes: DoubleArray,
    val longitudes: DoubleArray,
    val pieceStarts: IntArray,
    val pieceColors: List<String>,
    val sourcePoints: Int,
    /** Each piece's local day (epoch day), or [MAP_NO_DAY] when not cut by day. */
    val pieceDays: LongArray = LongArray(pieceStarts.size) { MAP_NO_DAY },
    /**
     * The dashed connectors: four numbers each, latitude and longitude of the
     * sample before a jump and of the sample after it. Neither has to be among
     * [latitudes]: the far side of a jump may be a sample with no line.
     */
    val gapCoordinates: DoubleArray = DoubleArray(0),
    /** First latitude, longitude, last latitude, longitude; empty for no track. */
    val endpoints: DoubleArray = DoubleArray(0),
) {
    val pointCount: Int get() = latitudes.size
    val pieceCount: Int get() = pieceStarts.size
    val gapCount: Int get() = gapCoordinates.size / 4
}

/** In [MapTrack.pieceDays]: the piece does not belong to one day. */
const val MAP_NO_DAY = Long.MIN_VALUE

/** A jump longer than this is a gap (a flight, a missing week), not a line. */
const val MAP_GAP_METERS = 80_000.0

fun TimelineSession.tripList(): TripList = when (val detection = trips) {
    is TripDetection.Found -> TripList(false, detection.trips.sortedBy { it.start }.map { it.info(zone) })
    TripDetection.NoHome -> TripList(true, emptyList())
    null -> TripList(false, emptyList())
}

private fun Trip.info(zone: TimeZone): TripInfo {
    val startDate = localDate(start, startOffsetMinutes, zone)
    return TripInfo(
        key = key,
        startMillis = start.toEpochMilliseconds(),
        endMillis = end.toEpochMilliseconds(),
        startEpochDay = startDate.toEpochDays(),
        endEpochDay = localDate(end, endOffsetMinutes, zone).toEpochDays(),
        durationSeconds = durationSeconds,
        isDayTrip = isDayTrip,
        maxDistanceMeters = maxDistanceMeters,
        travelledMeters = travelledMeters,
        travelledEstimated = travelledEstimated,
        placeCount = placeCount,
        openStart = openStart,
        openEnd = openEnd,
        longAbsence = longAbsence,
        transport = transport.map { it.name },
        color = trackDayColor(startDate),
    )
}

/**
 * The trips touching the filter's date range (all without one), oldest first;
 * when [keys] is not empty, only those. "Touch", as on Android: a holiday that
 * began the day before the range is still the one the user is looking at.
 */
private fun TimelineSession.selectTrips(spec: FilterSpec, keys: LongArray): List<Trip> {
    val all = (trips as? TripDetection.Found)?.trips ?: return emptyList()
    val range = spec.toFilter().dateRange
    val wanted = keys.toSet()
    return all.filter { range == null || (it.end >= range.start && it.start <= range.endInclusive) }
        .filter { wanted.isEmpty() || it.key in wanted }
        .sortedBy { it.start }
}

/** Places visited in the filter's range and time of day, most visited first. */
fun TimelineSession.places(spec: FilterSpec, includeContainers: Boolean): List<PlaceInfo> {
    val filter = spec.toFilter()
    return timeline.placeEntries(filter.dateRange, includeContainers, filter.timeOfDay, zone).map { it.info() }
}

private fun PlaceEntry.info() = PlaceInfo(
    key = key,
    placeId = placeId,
    latitude = latitude,
    longitude = longitude,
    semanticType = semanticType,
    name = name?.takeIf { it.isNotBlank() },
    address = address,
    hierarchyLevel = hierarchyLevel,
    visits = visits,
    firstVisitMillis = firstVisit.toEpochMilliseconds(),
    lastVisitMillis = lastVisit.toEpochMilliseconds(),
    totalSeconds = totalSeconds,
    isHome = isHome,
    isWork = isWork,
    coordinates = formatCoordinates(latitude, longitude),
    mapsUrl = googleMapsUrl(latitude, longitude, placeId),
)

/**
 * Write the trips touching the range ([keys] picks some; empty is every one),
 * each with its slice of the filtered track. Returns how many were written.
 */
fun TimelineSession.exportTripsResult(
    spec: FilterSpec,
    keys: LongArray,
    format: ExportFormat,
    name: String,
    path: String,
): ExportResult = try {
    val chosen = selectTrips(spec, keys)
    if (chosen.isEmpty()) {
        ExportResult(0, null, null)
    } else {
        val trips = exportTrips(chosen, filteredPoints(spec), zone)
        writeExport(format, ExportContent.Trips(trips), name, path)
        ExportResult(trips.size, null, null)
    }
} catch (e: Throwable) {
    ExportResult(0, e::class.simpleName ?: "Throwable", e.message)
}

/**
 * The trips of [exportTripsResult] as a ZIP with one file per trip at [path].
 * Returns how many files it holds; when no trip has anything to write, nothing
 * is written and the count is 0.
 */
fun TimelineSession.exportTripFilesResult(
    spec: FilterSpec,
    keys: LongArray,
    format: ExportFormat,
    path: String,
): ExportResult = try {
    val trips = exportTrips(selectTrips(spec, keys), filteredPoints(spec), zone)
    if (trips.none { hasTripFile(it, format.exporter) }) {
        ExportResult(0, null, null)
    } else {
        val count = SystemFileSystem.sink(Path(path)).buffered().use { writeTripFiles(trips, format.exporter, it, zone) }
        ExportResult(count, null, null)
    }
} catch (e: Throwable) {
    ExportResult(0, e::class.simpleName ?: "Throwable", e.message)
}

/** The archive's file name; see [tripArchiveName]. */
fun suggestTripArchiveName(tripCount: Int, format: ExportFormat): String = tripArchiveName(tripCount, format.exporter)

/**
 * Write the places of [places] for the filter. [names] maps a place key to
 * the name to write (the app resolves labels, Home and Work in its language);
 * a place missing from it is written under its coordinates.
 */
fun TimelineSession.exportPlacesResult(
    spec: FilterSpec,
    includeContainers: Boolean,
    names: Map<String, String>,
    format: ExportFormat,
    name: String,
    path: String,
): ExportResult = try {
    val filter = spec.toFilter()
    val entries = timeline.placeEntries(filter.dateRange, includeContainers, filter.timeOfDay, zone)
    if (entries.isEmpty()) {
        ExportResult(0, null, null)
    } else {
        val places = entries.map { e ->
            ExportPlace(
                name = names[e.key] ?: formatCoordinates(e.latitude, e.longitude),
                latitude = e.latitude,
                longitude = e.longitude,
                placeId = e.placeId,
                category = e.semanticType,
                address = e.address,
                visits = e.visits,
                firstVisit = e.firstVisit,
                lastVisit = e.lastVisit,
                firstVisitOffsetMinutes = e.firstVisitOffsetMinutes,
                lastVisitOffsetMinutes = e.lastVisitOffsetMinutes,
                totalSeconds = e.totalSeconds,
            )
        }
        writeExport(format, ExportContent.Places(places), name, path)
        ExportResult(places.size, null, null)
    }
} catch (e: Throwable) {
    ExportResult(0, e::class.simpleName ?: "Throwable", e.message)
}

/**
 * The filtered track for the map. [colorByDay] cuts it at local midnight and
 * gives each day its export colour; otherwise pieces carry "".
 */
fun TimelineSession.mapTrack(spec: FilterSpec, colorByDay: Boolean, budget: Int): MapTrack {
    val points = filteredPoints(spec)
    val runs = if (colorByDay) dayRuns(points) else listOf(Run(points, ""))
    return buildMapTrack(runs, budget, journeys = listOf(points))
}

/**
 * The trips' slices of the filtered track for the map, each in its trip's
 * colour. [keys] as for [exportTripsResult].
 */
fun TimelineSession.mapTrips(spec: FilterSpec, keys: LongArray, budget: Int): MapTrack {
    val chosen = selectTrips(spec, keys)
    if (chosen.isEmpty()) return buildMapTrack(emptyList(), budget)
    val trips = exportTrips(chosen, filteredPoints(spec), zone)
    return buildMapTrack(trips.map { Run(it.points, it.color) }, budget)
}

internal class Run(val points: List<PathPoint>, val color: String, val day: Long = MAP_NO_DAY)

private fun TimelineSession.dayRuns(points: List<PathPoint>): List<Run> {
    val runs = ArrayList<Run>()
    var start = 0
    var day = Long.MIN_VALUE
    for ((i, p) in points.withIndex()) {
        val d = p.trackEpochDay(zone)
        if (i > 0 && d != day) {
            runs += Run(points.subList(start, i), trackDayColor(LocalDate.fromEpochDays(day)), day)
            start = i
        }
        day = d
    }
    if (start < points.size) runs += Run(points.subList(start, points.size), trackDayColor(LocalDate.fromEpochDays(day)), day)
    return runs
}

/**
 * Thin [runs] to about [budget] points (every n-th, each piece's ends kept)
 * and cut them further wherever consecutive samples are a gap apart. [journeys]
 * are the unbroken tracks the runs were cut from, which the connectors follow.
 */
internal fun buildMapTrack(
    runs: List<Run>,
    budget: Int,
    journeys: List<List<PathPoint>> = runs.map { it.points },
): MapTrack {
    val total = runs.sumOf { it.points.size }
    val stride = if (budget > 0 && total > budget) (total + budget - 1) / budget else 1
    val lats = ArrayList<Double>(minOf(total, budget.coerceAtLeast(1) + runs.size * 2))
    val lons = ArrayList<Double>(lats.size)
    val starts = ArrayList<Int>()
    val colors = ArrayList<String>()
    val days = ArrayList<Long>()
    for (run in runs) {
        val pts = run.points
        if (pts.isEmpty()) continue
        var pieceLength = 0
        fun cut() {
            starts += lats.size
            colors += run.color
            days += run.day
            pieceLength = 0
        }
        /** A piece of one point draws nothing; drop it. */
        fun dropLonePiece() {
            if (pieceLength >= 2) return
            lats.subList(lats.size - pieceLength, lats.size).clear()
            lons.subList(lons.size - pieceLength, lons.size).clear()
            starts.removeAt(starts.lastIndex)
            colors.removeAt(colors.lastIndex)
            days.removeAt(days.lastIndex)
        }
        cut()
        // Jumps are measured on the samples as recorded, as on Android: every
        // 100th point of a motorway is 100 km apart without being a gap, and
        // the two samples a jump runs between have to survive the thinning.
        var jumpBefore = false
        for ((i, p) in pts.withIndex()) {
            val jumpAfter = i < pts.lastIndex && isMapGap(p, pts[i + 1])
            if (i % stride == 0 || i == pts.lastIndex || jumpBefore || jumpAfter) {
                if (jumpBefore) {
                    dropLonePiece()
                    cut()
                }
                lats += p.latitude
                lons += p.longitude
                pieceLength++
            }
            jumpBefore = jumpAfter
        }
        dropLonePiece()
    }
    return MapTrack(
        lats.toDoubleArray(),
        lons.toDoubleArray(),
        starts.toIntArray(),
        colors,
        total,
        days.toLongArray(),
        mapGaps(journeys),
        mapEndpoints(journeys),
    )
}

private fun isMapGap(a: PathPoint, b: PathPoint): Boolean =
    b.breakBefore || haversineMeters(a.latitude, a.longitude, b.latitude, b.longitude) > MAP_GAP_METERS

/**
 * Inside each journey only, so two trips that both leave from home are two
 * lines, and over whole journeys rather than day pieces, so a flight across
 * midnight keeps its connector.
 */
private fun mapGaps(journeys: List<List<PathPoint>>): DoubleArray {
    val out = ArrayList<Double>()
    for (journey in journeys) {
        for (i in 1 until journey.size) {
            val a = journey[i - 1]
            val b = journey[i]
            if (isMapGap(a, b)) {
                out += a.latitude
                out += a.longitude
                out += b.latitude
                out += b.longitude
            }
        }
    }
    return out.toDoubleArray()
}

private fun mapEndpoints(journeys: List<List<PathPoint>>): DoubleArray {
    val first = journeys.firstOrNull { it.isNotEmpty() }?.first() ?: return DoubleArray(0)
    val last = journeys.last { it.isNotEmpty() }.last()
    return doubleArrayOf(first.latitude, first.longitude, last.latitude, last.longitude)
}

/**
 * The figures on the map image, for the selection the map shows. Dates are
 * the session zone's; [dayCount] counts the days that have points, each in
 * the zone it was recorded in, as the day colours do; [distanceMeters] sums
 * the drawn line only, skipping the jumps the map breaks at.
 */
class MapImageStats(
    val firstEpochDay: Long,
    val lastEpochDay: Long,
    val dayCount: Int,
    val distanceMeters: Double,
)

/** Stats for the filtered track, or null when nothing matches. */
fun TimelineSession.trackImageStats(spec: FilterSpec): MapImageStats? =
    imageStats(listOf(filteredPoints(spec)))

/** Stats for the trips [mapTrips] draws with the same [keys]. */
fun TimelineSession.tripsImageStats(spec: FilterSpec, keys: LongArray): MapImageStats? {
    val chosen = selectTrips(spec, keys)
    if (chosen.isEmpty()) return null
    return imageStats(exportTrips(chosen, filteredPoints(spec), zone).map { it.points })
}

private fun TimelineSession.imageStats(runs: List<List<PathPoint>>): MapImageStats? {
    var first = Long.MAX_VALUE
    var last = Long.MIN_VALUE
    val days = HashSet<Long>()
    var meters = 0.0
    for (run in runs) {
        for ((i, p) in run.withIndex()) {
            val local = (p.timeUtc.epochSeconds + zone.offsetAt(p.timeUtc).totalSeconds).floorDiv(86_400L)
            if (local < first) first = local
            if (local > last) last = local
            days += p.trackEpochDay(zone)
            if (i > 0) {
                val q = run[i - 1]
                val d = haversineMeters(q.latitude, q.longitude, p.latitude, p.longitude)
                if (d <= MAP_GAP_METERS && !p.breakBefore) meters += d
            }
        }
    }
    if (days.isEmpty()) return null
    return MapImageStats(first, last, days.size, meters)
}
