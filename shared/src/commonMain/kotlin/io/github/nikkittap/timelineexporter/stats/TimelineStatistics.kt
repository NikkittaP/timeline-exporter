package io.github.nikkittap.timelineexporter.stats

import io.github.nikkittap.timelineexporter.export.localDate
import io.github.nikkittap.timelineexporter.parser.MovementGroup
import io.github.nikkittap.timelineexporter.parser.MovementStats
import io.github.nikkittap.timelineexporter.parser.ParsedTimeline
import io.github.nikkittap.timelineexporter.parser.PathPoint
import io.github.nikkittap.timelineexporter.parser.SegmentKind
import io.github.nikkittap.timelineexporter.parser.placeKey
import io.github.nikkittap.timelineexporter.trips.TripDetection
import kotlin.math.pow
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Instant
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.daysUntil
import kotlinx.datetime.minus
import kotlinx.datetime.number
import kotlinx.datetime.plus

/** What one tile, one bar and one column of figures is about. */
enum class StatMetric { DISTANCE, DAYS, TRIPS, PLACES }

enum class PeriodStatus {
    COMPLETE,

    /** The data begins or ends inside the period. */
    INCOMPLETE,

    /** Nothing was recorded in the period. */
    NO_DATA,
}

/**
 * One month, or one year when [month] is 0, or everything when [year] is 0
 * too. [firstDay]..[lastDay] is the part
 * of it between the first and the last day of the data; the whole period when
 * the data does not reach it at all.
 *
 * [trips] and [places] are null when the data cannot answer: no home was found
 * to count trips from, or the file holds no visits.
 */
class PeriodStats internal constructor(
    val year: Int,
    val month: Int,
    val firstDay: LocalDate,
    val lastDay: LocalDate,
    val status: PeriodStatus,
    /** The data begins after the period does. */
    val startsLate: Boolean,
    /** The data ends before the period does. */
    val endsEarly: Boolean,
    val daysWithData: Int,
    val trips: Int?,
    val places: Int?,
    private val movements: List<MovementStats>?,
) {
    val calendarDays: Int get() = firstDay.daysUntil(lastDay) + 1
    val hasData: Boolean get() = status != PeriodStatus.NO_DATA
    val hasDistance: Boolean get() = movements != null

    /** For Swift, which has no LocalDate: days since 1970-01-01. */
    val firstEpochDay: Int get() = firstDay.toEpochDays().toInt()
    val lastEpochDay: Int get() = lastDay.toEpochDays().toInt()

    /** Metres; 0 when the data has no distances. */
    fun meters(includeFlights: Boolean): Double = movements(includeFlights).sumOf { it.distanceMeters }

    internal fun meters(group: MovementGroup): Double =
        movements.orEmpty().filter { it.group == group }.sumOf { it.distanceMeters }

    /** Ways of moving, longest distance first. */
    fun movements(includeFlights: Boolean): List<MovementStats> =
        movements.orEmpty().filter { includeFlights || it.group != MovementGroup.FLYING }

    fun has(metric: StatMetric): Boolean = hasData && when (metric) {
        StatMetric.DISTANCE -> hasDistance
        StatMetric.DAYS -> true
        StatMetric.TRIPS -> trips != null
        StatMetric.PLACES -> places != null
    }

    /** What the bar stands for: kilometres, or a count. 0 when [has] is false. */
    fun value(metric: StatMetric, includeFlights: Boolean): Double = when (metric) {
        StatMetric.DISTANCE -> meters(includeFlights) / 1000
        StatMetric.DAYS -> daysWithData.toDouble()
        StatMetric.TRIPS -> (trips ?: 0).toDouble()
        StatMetric.PLACES -> (places ?: 0).toDouble()
    }
}

/** A line of the list of periods: one with data, or a run of empty ones, [from] the earlier. */
class PeriodRow internal constructor(val from: PeriodStats, val to: PeriodStats) {
    val hasData: Boolean get() = from.hasData
}

/**
 * Months and years of everything that is loaded; the filters do not apply.
 * Every date is the one on the clock where it happened, so a day abroad
 * belongs to the month it had there.
 */
class TimelineStatistics internal constructor(
    /** The whole of the data as one period; null when there is none. */
    val all: PeriodStats?,
    /** From the first year with data to the last, none left out. */
    val years: List<PeriodStats>,
    private val months: Map<Int, List<PeriodStats>>,
) {
    val isEmpty: Boolean get() = years.isEmpty()

    /** All twelve; empty for a year outside [years]. */
    fun monthsOf(year: Int): List<PeriodStats> = months[year].orEmpty()

    fun year(year: Int): PeriodStats? = years.firstOrNull { it.year == year }
}

/** Newest first, neighbouring periods without data folded into one row. */
fun periodRows(periods: List<PeriodStats>): List<PeriodRow> {
    val rows = ArrayList<PeriodRow>()
    for (p in periods.asReversed()) {
        val last = rows.lastOrNull()
        if (last != null && !p.hasData && !last.hasData) rows[rows.lastIndex] = PeriodRow(p, last.to) else rows += PeriodRow(p, p)
    }
    return rows
}

/** The one or two values a chart that reaches [max] has its dashed lines at: 1, 2 or 5 and zeros. */
fun chartLines(max: Double, wholeNumbers: Boolean): List<Double> {
    if (max.isNaN() || max.isInfinite() || max <= 0) return emptyList()
    var power = if (wholeNumbers) 0 else -3
    while (true) {
        for (digit in intArrayOf(1, 2, 5)) {
            val step = digit * 10.0.pow(power)
            if (max < step * 3) return listOf(step, step * 2).filter { it <= max }
        }
        power++
    }
}

/**
 * Whether the numbers of [lines] go to the chart's start and not to its end,
 * where they usually are: when fewer of them run into a bar there. [covered]
 * is how many bars the widest number reaches over from the edge.
 */
fun chartNumbersAtStart(values: List<Double>, lines: List<Double>, covered: Int): Boolean {
    fun hits(bars: List<Double>) = lines.count { line -> bars.any { it > line } }
    return hits(values.take(covered)) < hits(values.takeLast(covered))
}

/** From the first moment of the period to the last, on the clock of [zone]: what "Show on map" filters by. */
fun PeriodStats.instants(zone: TimeZone = TimeZone.currentSystemDefault()): ClosedRange<Instant> =
    firstDay.atStartOfDayIn(zone)..(lastDay.plus(1, DateTimeUnit.DAY).atStartOfDayIn(zone) - 1.nanoseconds)

/**
 * Days with at least one point, on the clock each point was recorded on: the
 * number under the file's name, and the same one [PeriodStats.daysWithData]
 * comes to for the whole of the data.
 */
fun daysWithPoints(points: List<PathPoint>, zone: TimeZone = TimeZone.currentSystemDefault()): Int {
    val days = HashSet<LocalDate>()
    for (p in points) days += localDate(p.timeUtc, p.tzOffsetMinutes, zone)
    return days.size
}

private class Tally {
    val days = HashSet<Int>()
    val places = HashSet<String>()
    val meters = DoubleArray(MovementGroup.entries.size)
    val moves = IntArray(MovementGroup.entries.size)
    var trips = 0
    var any = false
}

/**
 * The statistics of [parsed]. [trips] is what `detectTrips` found, asked for
 * rather than searched again because both apps already have it; null when the
 * search failed. Meant for a background thread.
 */
fun statisticsOf(
    parsed: ParsedTimeline,
    trips: TripDetection?,
    zone: TimeZone = TimeZone.currentSystemDefault(),
): TimelineStatistics {
    val years = HashMap<Int, Tally>()
    val months = HashMap<Int, Tally>()
    var first = Int.MAX_VALUE
    var last = Int.MIN_VALUE
    var dayAt = Int.MIN_VALUE
    var year = Tally()
    var month = Tally()
    val all = Tally()

    // Hundreds of thousands of points fall on the same day as the one before:
    // the tallies are looked up only when the day changes.
    fun moveTo(time: Instant, offsetMinutes: Int?) {
        val day = if (offsetMinutes != null) (time.epochSeconds + offsetMinutes * 60L).floorDiv(86_400L).toInt()
        else localDate(time, null, zone).toEpochDays().toInt()
        if (day == dayAt) return
        dayAt = day
        val date = LocalDate.fromEpochDays(day)
        year = years.getOrPut(date.year) { Tally() }
        month = months.getOrPut(date.year * 12 + date.month.number - 1) { Tally() }
        year.any = true
        month.any = true
        if (day < first) first = day
        if (day > last) last = day
    }

    for (p in parsed.pathPoints) {
        moveTo(p.timeUtc, p.tzOffsetMinutes)
        for (t in arrayOf(all, year, month)) t.days += dayAt
    }
    val activities = parsed.distinctActivities
    for (a in activities) {
        moveTo(a.start, a.tzOffsetMinutes)
        val group = (a.movement ?: MovementGroup.OTHER).ordinal
        for (t in arrayOf(all, year, month)) {
            t.meters[group] += a.distanceMeters ?: 0.0
            t.moves[group]++
        }
    }
    var hasPlaces = false
    for (s in parsed.segments) {
        if (s.kind != SegmentKind.VISIT) continue
        val place = s.place ?: continue
        if ((place.hierarchyLevel ?: 0) > 0) continue
        hasPlaces = true
        moveTo(s.start, s.tzOffsetMinutes)
        val key = placeKey(place)
        for (t in arrayOf(all, year, month)) t.places += key
    }
    if (first > last) return TimelineStatistics(null, emptyList(), emptyMap())

    all.any = true
    val found = (trips as? TripDetection.Found)?.trips
    all.trips = found.orEmpty().size
    for (t in found.orEmpty()) {
        val date = localDate(t.start, t.startOffsetMinutes, zone)
        years[date.year]?.let { it.trips++ }
        months[date.year * 12 + date.month.number - 1]?.let { it.trips++ }
    }

    val dataFirst = LocalDate.fromEpochDays(first)
    val dataLast = LocalDate.fromEpochDays(last)
    fun period(year: Int, month: Int, tally: Tally?): PeriodStats {
        val from = if (year == 0) dataFirst else LocalDate(year, if (month == 0) 1 else month, 1)
        val to = if (year == 0) dataLast
        else from.plus(1, if (month == 0) DateTimeUnit.YEAR else DateTimeUnit.MONTH).minus(1, DateTimeUnit.DAY)
        val inside = from <= dataLast && to >= dataFirst
        val late = inside && dataFirst > from
        val early = inside && dataLast < to
        val t = tally?.takeIf { it.any }
        return PeriodStats(
            year = year,
            month = month,
            firstDay = if (late) dataFirst else from,
            lastDay = if (early) dataLast else to,
            status = if (t == null) PeriodStatus.NO_DATA else if (late || early) PeriodStatus.INCOMPLETE else PeriodStatus.COMPLETE,
            startsLate = late,
            endsEarly = early,
            daysWithData = t?.days?.size ?: 0,
            trips = if (found == null) null else t?.trips ?: 0,
            places = if (hasPlaces) t?.places?.size ?: 0 else null,
            movements = if (activities.isEmpty()) null
            else MovementGroup.entries
                .map { MovementStats(it, t?.moves?.get(it.ordinal) ?: 0, t?.meters?.get(it.ordinal) ?: 0.0) }
                .filter { it.trips > 0 }
                .sortedByDescending { it.distanceMeters },
        )
    }
    val range = dataFirst.year..dataLast.year
    return TimelineStatistics(
        all = period(0, 0, all),
        years = range.map { period(it, 0, years[it]) },
        months = range.associateWith { y -> (1..12).map { period(y, it, months[y * 12 + it - 1]) } },
    )
}
