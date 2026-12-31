package io.github.nikkittap.timelineexporter.export

import io.github.nikkittap.timelineexporter.parser.PathPoint
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.offsetAt

// What a day of the track is and what colour it is drawn in, shared by the
// map's `Color by day` mode and the exporters that write the same colours into
// the file. It lives here rather than next to the map because the exporters
// must not depend on the UI, and because "the file looks like the preview" is
// only true for as long as both read one definition.

internal val TRACK_DAY_COLORS = listOf(
    "#0072B2", "#D55E00", "#009E73", "#CC79A7", "#7560CF", "#B58A00", "#009FB5",
)

/**
 * How many weeks of shading the seven hues cycle through. Three tiers - as
 * authored, lighter, darker - buy a repeat every three weeks instead of every
 * one, without asking a colour-blind reader to tell twenty-one hues apart.
 */
private const val TRACK_DAY_SHADES = 3

/** How far a shaded tier moves toward white or black. */
private const val TRACK_DAY_SHADE_AMOUNT = 0.30f

/**
 * The colour of one day, as `#RRGGBB`, and as a pure function of the date so
 * that narrowing the filter never repaints what stayed on screen - and so that
 * an export of one week shows each day in the colour the preview gave it.
 *
 * Seven hues alone would make the colour a synonym for the weekday: every
 * Monday of the year identical, and a two-week range putting two identical
 * swatches in the legend with no way to tell which line belongs to which
 * date. The hue still turns over weekly - that is what keeps neighbouring
 * days apart, which is what the eye actually needs - but each week shifts to
 * the next shade, so a colour does not come round again for three weeks.
 * Public for the app module.
 */
fun trackDayColor(date: LocalDate): String {
    val epochDay = date.toEpochDays()
    val hues = TRACK_DAY_COLORS.size.toLong()
    val hue = TRACK_DAY_COLORS[epochDay.mod(hues).toInt()]
    val week = epochDay.floorDiv(hues)
    return when (week.mod(TRACK_DAY_SHADES.toLong()).toInt()) {
        0 -> hue
        1 -> hue.shiftedToward(0xFF)
        else -> hue.shiftedToward(0x00)
    }
}

/** Move an `#RRGGBB` string a fixed fraction of the way to white or black. */
private fun String.shiftedToward(target: Int): String {
    val rgb = substring(1).toInt(16)
    fun channel(shift: Int): Int {
        val value = (rgb shr shift) and 0xFF
        return (value + (target - value) * TRACK_DAY_SHADE_AMOUNT).toInt().coerceIn(0, 0xFF)
    }
    fun hex(value: Int) = value.toString(16).uppercase().padStart(2, '0')
    return "#" + hex(channel(16)) + hex(channel(8)) + hex(channel(0))
}

/**
 * The local day a sample belongs to, counted in days since the epoch.
 *
 * Integer arithmetic rather than [kotlinx.datetime.toLocalDateTime]: the caller runs
 * this once per edge of a track that can hold hundreds of thousands of
 * samples, and a LocalDateTime per sample is a few million short-lived
 * objects for a number we then throw away.
 * Public for the app module.
 */
fun PathPoint.trackEpochDay(fallbackZone: TimeZone): Long {
    val offsetSeconds = tzOffsetMinutes?.times(60)
        ?: fallbackZone.offsetAt(timeUtc).totalSeconds
    return (timeUtc.epochSeconds + offsetSeconds).floorDiv(DAY_SECONDS)
}

/** Public for the app module. */
fun PathPoint.trackDate(fallbackZone: TimeZone): LocalDate =
    LocalDate.fromEpochDays(trackEpochDay(fallbackZone))

private const val DAY_SECONDS = 86_400L

/**
 * One unbroken stretch of a single local day: the samples at indices
 * [first]..[last] (both inclusive) of the list it was cut from.
 *
 * Indices rather than a copy of the samples, because the exporters cut a
 * whole file this way and then only walk each stretch once.
 * Public for the app module.
 */
data class TrackDaySpan(val date: LocalDate, val first: Int, val last: Int)

/**
 * Cut [points] into one run per local day, in track order. Each edge belongs
 * to its starting sample's local day, and neighbouring runs share their
 * boundary sample, so midnight never deletes an edge and no midnight GPS fix
 * is invented. Every run therefore has at least two samples, and fewer than
 * two samples in all give no runs. The exception is a merged timeline: a run
 * also ends where the line is broken ([PathPoint.breakBefore]), and a sample
 * with a break on both sides is a run of its own.
 *
 * A date can come back later in the list - flying west across the date line
 * lands on a local date the track has already left - and it is then a second
 * run with the same date. Callers that want one entry per date group them.
 * Public for the app module.
 */
fun trackDaySpans(points: List<PathPoint>, fallbackZone: TimeZone): List<TrackDaySpan> {
    if (points.size < 2) return emptyList()
    val result = mutableListOf<TrackDaySpan>()
    // Compare days as longs and build the LocalDate once per run, not once
    // per sample: only the boundaries ever become a date anyone reads.
    var day = points.first().trackEpochDay(fallbackZone)
    var first = 0
    for (i in 1 until points.size) {
        if (points[i].breakBefore) {
            result += TrackDaySpan(LocalDate.fromEpochDays(day), first, i - 1)
            day = points[i].trackEpochDay(fallbackZone)
            first = i
            continue
        }
        val edgeDay = points[i - 1].trackEpochDay(fallbackZone)
        if (edgeDay != day) {
            result += TrackDaySpan(LocalDate.fromEpochDays(day), first, i - 1)
            day = edgeDay
            first = i - 1
        }
    }
    result += TrackDaySpan(LocalDate.fromEpochDays(day), first, points.lastIndex)
    return result
}

/**
 * Every run of one local date, in the order the date first appears. Almost
 * always a single run; see [trackDaySpans] for when it is more.
 */
internal data class TrackDay(val date: LocalDate, val runs: List<TrackDaySpan>) {
    val color: String get() = trackDayColor(date)
}

/** [trackDaySpans], grouped into one [TrackDay] per date. */
internal fun trackDays(points: List<PathPoint>, fallbackZone: TimeZone): List<TrackDay> =
    trackDaySpans(points, fallbackZone)
        .groupBy { it.date }
        .map { (date, runs) -> TrackDay(date, runs) }
