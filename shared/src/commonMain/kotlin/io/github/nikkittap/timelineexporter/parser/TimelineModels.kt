package io.github.nikkittap.timelineexporter.parser

import kotlin.time.Instant
import kotlinx.datetime.TimeZone

// ---------- Normalized model (what the rest of the app consumes) ----------
//
// The on-disk JSON is read by a streaming pull-parser (see TimelineParser),
// which extracts points token-by-token and discards each raw segment as soon
// as it has been processed. That means there are no @Serializable mirror
// classes here any more: nothing ever holds the whole file as an object tree,
// so memory stays proportional to the extracted points rather than to the
// file size. This is what lets very large exports load without OOM.

/**
 * A single GPS sample with a UTC timestamp.
 * Time is stored as Instant (a precise UTC moment) so downstream code never has
 * to think about timezones.
 *
 * [tzOffsetMinutes] is the offset from UTC that was in effect *where and when
 * the point was recorded* (e.g. 120 for +02:00). It is null for formats that
 * only store UTC (`Z` timestamps, epoch millis), and consumers must treat it
 * as "unknown" rather than assuming UTC.
 *
 * It is a `var` for exactly one reason: the offset a `timelinePath` point
 * arrives with is usually wrong, and the parser corrects it in a final pass
 * once the whole file has been read (see `backfillHistoricalOffsets`). The
 * property is assigned there and nowhere else — by the time a [PathPoint]
 * leaves the parser it is effectively immutable, and nothing outside the
 * parser package should write to it.
 */
data class PathPoint(
    val timeUtc: Instant,
    val latitude: Double,
    val longitude: Double,
    var tzOffsetMinutes: Int? = null,
    /**
     * The line does not run to this point from the one before it: they come
     * from different files and nobody recorded a way between them. Set only by
     * [io.github.nikkittap.timelineexporter.merge.mergeTimelines]; what draws
     * or measures a line stops here.
     */
    val breakBefore: Boolean = false,
)

/**
 * What a [Segment] turned out to describe.
 *
 * In a phone takeout these are mutually exclusive: measured over two real
 * exports (5432 and 4835 segments), not one segment carried more than one of
 * `timelinePath` / `activity` / `visit`. The enum encodes that fact rather
 * than pretending a segment can be several things at once.
 */
enum class SegmentKind {
    /** Carries `timelinePath`: the only kind with GPS points in it. */
    PATH,

    /** A trip: type of movement, distance, endpoints — but no track. */
    ACTIVITY,

    /** Time spent at a place. */
    VISIT,

    /** Anything else (e.g. `timelineMemory`), kept only so counts add up. */
    OTHER,
}

/**
 * Coarse grouping of Google's activity types, for filtering and for the
 * per-type distance breakdown.
 *
 * Google's raw string is kept on the segment; this is the bucket the UI shows.
 * Grouping rather than listing every type keeps the filter to a handful of
 * rows — the observed vocabulary alone is ten types, and Google adds more over
 * time. An unrecognized type lands in [OTHER] instead of disappearing.
 */
enum class MovementGroup {
    WALKING,
    CYCLING,
    DRIVING,
    TRANSIT,
    FLYING,
    OTHER;

    companion object {
        /** Bucket for Google's `activity.topCandidate.type`. */
        fun of(rawType: String?): MovementGroup = when (rawType?.uppercase()) {
            "WALKING", "ON_FOOT", "RUNNING", "HIKING" -> WALKING
            "CYCLING", "ON_BICYCLE" -> CYCLING
            "IN_PASSENGER_VEHICLE", "DRIVING", "IN_VEHICLE", "MOTORCYCLING",
            "IN_TAXI",
            -> DRIVING
            "IN_BUS", "IN_TRAIN", "IN_SUBWAY", "IN_TRAM", "IN_FERRY",
            "IN_CABLECAR", "IN_FUNICULAR",
            -> TRANSIT
            "FLYING" -> FLYING
            else -> OTHER
        }
    }
}

/**
 * One row of the per-movement breakdown: how far, over how many trips.
 *
 * [distanceMeters] is the sum of Google's own figures, not a total measured
 * off the track — see [Segment.distanceMeters] for why that matters.
 */
data class MovementStats(
    val group: MovementGroup,
    val trips: Int,
    val distanceMeters: Double,
)

/**
 * Trips and distance summed over the [groups] the user has ticked — the
 * figure for "how far did I go in these dates", which the per-group rows
 * answer only piecemeal. Null when nothing ticked is in the breakdown, so
 * the UI shows no total rather than a "0 km" that reads like a measurement.
 */
fun List<MovementStats>.totalFor(groups: Set<MovementGroup>): MovementStats? =
    filter { it.group in groups }
        .takeIf { it.isNotEmpty() }
        ?.let { rows ->
            MovementStats(
                group = MovementGroup.OTHER,
                trips = rows.sumOf { it.trips },
                distanceMeters = rows.sumOf { it.distanceMeters },
            )
        }

/**
 * Two activities overlapping by more than this are one stretch of time
 * recorded twice, not two journeys. Activities in a single export abut but
 * never overlap; a minute of slack keeps rounding in a merged file from
 * reading as a real overlap.
 */
private const val ACTIVITY_OVERLAP_TOLERANCE_SECONDS = 60L

/**
 * The activities in [segments] (sorted by start), skipping any that begins
 * before an already-kept one has ended: the first copy of a duplicated
 * stretch is kept, later copies are not.
 */
internal fun distinctActivities(segments: List<Segment>): List<Segment> {
    val out = ArrayList<Segment>()
    var lastEnd: Long? = null
    for (seg in segments) {
        if (seg.kind != SegmentKind.ACTIVITY) continue
        val previousEnd = lastEnd
        if (previousEnd != null && seg.start.epochSeconds < previousEnd - ACTIVITY_OVERLAP_TOLERANCE_SECONDS) continue
        out += seg
        if (previousEnd == null || seg.end.epochSeconds > previousEnd) lastEnd = seg.end.epochSeconds
    }
    return out
}

/**
 * A place Google matched a visit to.
 *
 * [probability] is Google's confidence in the visit itself. It is worth
 * surfacing but not worth filtering on by default: only 3% of visits in the
 * sample export scored below 0.5, so a confidence threshold changes almost
 * nothing while looking like it does something.
 *
 * [hierarchyLevel] is 0 for a place and 1 for a container it sits inside (a
 * shop and its mall, say), which is why the same stay can appear twice.
 */
data class Place(
    val placeId: String?,
    val semanticType: String?,
    val latitude: Double,
    val longitude: Double,
    val probability: Double? = null,
    val hierarchyLevel: Int? = null,
    /**
     * Human-readable place name, e.g. "Malmö Centralstation".
     *
     * Only the older Takeout "Semantic Location History" layout carries one.
     * The phone takeout — which is what nearly every user has — states a
     * `placeId` and nothing else: measured on the reference export, 273 of its
     * 282 distinct places are `semanticType` UNKNOWN with no name anywhere in
     * the file. So this is null far more often than not, and the UI must be
     * built around the nameless case rather than treating it as an exception.
     */
    val name: String? = null,
    /** Street address, same availability caveat as [name]. */
    val address: String? = null,
)

/**
 * One entry from the export, normalized.
 *
 * The important structural fact, and the reason this type exists: **movement
 * type and GPS track live in different segments.** A PATH segment has points
 * and no activity label; an ACTIVITY segment has a label, a distance and its
 * endpoints, but no track. To answer "show me only the cycling", points have
 * to be joined to activities by time.
 *
 * That join is exact. Measured on a year of real data: activity intervals
 * never overlap each other, and every single path point falls inside either an
 * activity interval (29%) or a visit interval (71%) — no gaps, no ambiguity.
 *
 * [distanceMeters] is Google's own figure for an activity. Prefer it over
 * summing haversine distances between points: the sample export's track adds
 * up to 14 986 km against Google's 14 501 km, and the difference is not error
 * to be cleaned up — the track is a downsampled version of the trip, with a
 * median gap of seven minutes between points.
 */
data class Segment(
    val kind: SegmentKind,
    val start: Instant,
    val end: Instant,
    /** Non-empty only for [SegmentKind.PATH]. */
    val points: List<PathPoint> = emptyList(),
    /** Google's raw activity type, e.g. "IN_PASSENGER_VEHICLE". */
    val activityType: String? = null,
    /** Google's own distance for an activity, in metres. */
    val distanceMeters: Double? = null,
    /** Confidence in [activityType] (`topCandidate.probability`). */
    val activityProbability: Double? = null,
    val place: Place? = null,
    val tzOffsetMinutes: Int? = null,
    /**
     * True when [tzOffsetMinutes] came from Google's explicit
     * `startTimeTimezoneUtcOffsetMinutes`, false when it was inferred from the
     * offset written into the ISO timestamp.
     *
     * The distinction matters because the two disagree. The explicit field
     * states the zone *where the segment happened*; the ISO offset states the
     * exporting phone's home zone. Only visit and activity segments carry the
     * explicit field, and only those are trustworthy enough to correct
     * everything else against — see `backfillHistoricalOffsets`.
     */
    val tzOffsetIsExplicit: Boolean = false,
) {
    /** Bucket for [activityType]; null for anything that isn't an activity. */
    val movement: MovementGroup?
        get() = if (kind == SegmentKind.ACTIVITY) MovementGroup.of(activityType) else null

    /** True when [time] falls inside this segment's half-open-ish range. */
    fun covers(time: Instant): Boolean = time >= start && time <= end
}

/**
 * Which on-disk layout a file turned out to be. Google has shipped several
 * incompatible "Timeline" / "Location History" formats over the years; we
 * detect and support all of them, and surface which one was used for
 * diagnostics in the UI.
 */
enum class TimelineFormat {
    /** Phone export: top-level object with `semanticSegments` / `rawSignals`. */
    PHONE_TAKEOUT,

    /** Phone export, iOS array variant: top-level is a bare array of segments. */
    PHONE_TAKEOUT_ARRAY,

    /** Takeout "Semantic Location History" monthly files: `timelineObjects`. */
    SEMANTIC_LOCATION_HISTORY,

    /** Takeout "Records.json": flat `locations` array of raw GPS pings. */
    RECORDS,

    /** Couldn't be matched to any known layout. */
    UNKNOWN,
}

/**
 * Result of parsing a Timeline export.
 * pathPoints are sorted ascending by time and ready to feed into filters / exporters.
 * The segment counts are useful diagnostics for the UI ("Parsed 678 segments: ...").
 *
 * [pathPoints] and [segments] are produced in the same pass and share the very
 * same [PathPoint] objects — a point reachable through a PATH segment is the
 * identical instance stored in the flat list, not a copy. The flat list costs
 * one extra reference per point (~2 MB on the largest export seen in the wild)
 * and is kept because every existing filter and exporter consumes it.
 *
 * [segments] is sorted ascending by start time and may be empty for formats
 * that carry no segment structure at all.
 */
data class ParsedTimeline(
    val pathPoints: List<PathPoint>,
    val totalSegments: Int,
    val pathSegments: Int,
    val visitSegments: Int,
    val activitySegments: Int,
    val format: TimelineFormat = TimelineFormat.PHONE_TAKEOUT,
    val segments: List<Segment> = emptyList(),
) {
    val isEmpty: Boolean get() = pathPoints.isEmpty()

    // Lazy rather than `get() =`: Compose reads these during recomposition, and
    // a plain getter would re-scan tens of thousands of segments every frame.

    /** Activity segments only, in time order. */
    val activities: List<Segment> by lazy { segments.filter { it.kind == SegmentKind.ACTIVITY } }

    /**
     * Activities with each stretch of time counted once: the ones every
     * distance total should sum.
     *
     * A single export never has overlapping activities (none in four
     * reference files). A merged one does: the 13-year reference file carries
     * 455 activities twice, one copy from each export that covered those
     * years, and summing all of them doubled every flight in the overlap.
     * [activities] keeps both copies, because joining a point to the activity
     * it falls in does not care which copy it finds.
     */
    val distinctActivities: List<Segment> by lazy { distinctActivities(segments) }

    /** Visit segments only, in time order. One stay may appear more than once. */
    val visits: List<Segment> by lazy { segments.filter { it.kind == SegmentKind.VISIT } }

    /**
     * Total distance per movement group, in metres, from Google's own
     * `distanceMeters`. Activities missing a distance contribute nothing
     * rather than being estimated from the track.
     */
    fun distanceByMovement(): Map<MovementGroup, Double> =
        distinctActivities.asSequence()
            .mapNotNull { seg -> seg.distanceMeters?.let { (seg.movement ?: MovementGroup.OTHER) to it } }
            .groupingBy { it.first }
            .fold(0.0) { acc, (_, meters) -> acc + meters }

    /**
     * Per-movement totals for the breakdown shown next to the filter, longest
     * distance first, groups with nothing in them omitted.
     *
     * [timeOfDay] keeps a trip whose span *touches* the window, on the clock
     * where it happened — the same test visits get, because a trip is a span
     * too. The distance stays the whole trip's: Google states one figure per
     * activity and there is no honest way to apportion it across a window, so
     * a morning filter reports the trips that started in the traffic, not the
     * kilometres driven before nine.
     *
     * [range] narrows the summary to activities that start inside it, so the
     * numbers track whatever date range the user has chosen rather than always
     * describing the whole file.
     */
    fun movementBreakdown(
        range: ClosedRange<Instant>? = null,
        timeOfDay: TimeOfDayWindow? = null,
        fallbackZone: TimeZone = TimeZone.currentSystemDefault(),
    ): List<MovementStats> =
        distinctActivities.asSequence()
            .filter { range == null || it.start in range }
            .filter { seg ->
                val window = timeOfDay?.takeIf { w -> !w.isWholeDay } ?: return@filter true
                window.overlaps(
                    localMinuteOfDay(seg.start, seg.tzOffsetMinutes, fallbackZone),
                    (seg.end.epochSeconds - seg.start.epochSeconds) / 60,
                )
            }
            .groupBy { it.movement ?: MovementGroup.OTHER }
            .map { (group, group_) ->
                MovementStats(
                    group = group,
                    trips = group_.size,
                    distanceMeters = group_.sumOf { it.distanceMeters ?: 0.0 },
                )
            }
            .sortedByDescending { it.distanceMeters }

    /**
     * Number of distinct places visited within [range].
     *
     * Counts exactly what `placeEntries` lists, containers included or
     * excluded on the same terms — a header that says "282 places" above a
     * 236-row list is a bug report waiting to happen. See `placeEntries` for
     * why level-1 places are left out by default.
     */
    fun placeCount(
        range: ClosedRange<Instant>? = null,
        includeContainers: Boolean = false,
        timeOfDay: TimeOfDayWindow? = null,
        fallbackZone: TimeZone = TimeZone.currentSystemDefault(),
    ): Int = segments.asSequence()
        .filter { it.kind == SegmentKind.VISIT }
        .filter { range == null || it.start in range }
        .filter { seg ->
            val window = timeOfDay?.takeIf { w -> !w.isWholeDay } ?: return@filter true
            window.overlaps(
                localMinuteOfDay(seg.start, seg.tzOffsetMinutes, fallbackZone),
                (seg.end.epochSeconds - seg.start.epochSeconds) / 60,
            )
        }
        .mapNotNull { it.place }
        .filter { includeContainers || (it.hierarchyLevel ?: 0) == 0 }
        .mapNotNull { it.placeId }
        .filter { it.isNotEmpty() }
        .toSet()
        .size
}
