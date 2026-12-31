package io.github.nikkittap.timelineexporter.merge

import io.github.nikkittap.timelineexporter.parser.ParsedTimeline
import io.github.nikkittap.timelineexporter.parser.PathPoint
import io.github.nikkittap.timelineexporter.parser.Segment
import io.github.nikkittap.timelineexporter.parser.SegmentKind
import io.github.nikkittap.timelineexporter.parser.distinctActivities
import io.github.nikkittap.timelineexporter.trips.haversineMeters

/** Positions are compared, and coverage is counted, every ten minutes. */
internal const val STEP_SECONDS = 600L

/** A position between two samples is believed when they are this close. */
private const val MAX_BRACKET_SECONDS = 20 * 60L

/** Faster than any airliner: a typo in the file, not a way travelled. */
private const val MAX_SPEED_MPS = 1100 / 3.6

/** Track noise of a phone at rest, when the distance has to come from points. */
private const val MIN_LEG_METERS = 300.0

internal val PathPoint.seconds: Long get() = timeUtc.epochSeconds
internal val Segment.from: Long get() = start.epochSeconds
internal val Segment.to: Long get() = end.epochSeconds
internal val Segment.isLeafVisit: Boolean
    get() = kind == SegmentKind.VISIT && (place?.hierarchyLevel ?: 0) == 0
internal val Segment.isActivity: Boolean get() = kind == SegmentKind.ACTIVITY

/** What one source recorded on one day. */
internal class DayRecord(var meters: Double = 0.0, var steps: Int = 0, var points: Int = 0) {
    operator fun plusAssign(o: DayRecord) {
        meters += o.meters
        steps += o.steps
        points += o.points
    }
}

/**
 * One file, or several exports of the same phone already put together. The
 * lists are the parser's own, sorted by time; nothing here writes to them.
 */
internal class MergeSource(val points: List<PathPoint>, val segments: List<Segment>) {
    val first: Long = minOf(points.firstOrNull()?.seconds ?: Long.MAX_VALUE, segments.firstOrNull()?.from ?: Long.MAX_VALUE)
    val last: Long = maxOf(points.lastOrNull()?.seconds ?: Long.MIN_VALUE, segments.maxOfOrNull { it.to } ?: Long.MIN_VALUE)

    /** Tells apart two files that agree on dates and size. */
    val fingerprint: Long by lazy {
        var h = -3750763034362895579L
        fun mix(v: Long) {
            h = (h xor v) * 1099511628211L
        }
        for (p in points) {
            mix(p.seconds)
            mix(p.latitude.toRawBits())
            mix(p.longitude.toRawBits())
        }
        for (s in segments) {
            mix(s.from)
            mix(s.to)
            mix(s.kind.ordinal.toLong())
            mix((s.distanceMeters ?: 0.0).toRawBits())
            mix((s.activityType ?: s.place?.placeId).hashCode().toLong())
        }
        h
    }

    private val leafVisits: List<Segment> by lazy { segments.filter { it.isLeafVisit && it.place != null } }

    /** Where this source puts its owner at [t], or null when it does not say. */
    fun positionAt(t: Long): DoubleArray? {
        val visits = leafVisits
        var i = lastAtOrBefore(visits.size, t) { visits[it].from }
        var tries = 0
        while (i >= 0 && tries < 4) {
            if (visits[i].to >= t) return visits[i].place!!.let { doubleArrayOf(it.latitude, it.longitude) }
            i--
            tries++
        }
        val at = lastAtOrBefore(points.size, t) { points[it].seconds }
        val a = points.getOrNull(at) ?: return null
        if (a.seconds == t) return doubleArrayOf(a.latitude, a.longitude)
        val b = points.getOrNull(at + 1) ?: return null
        val span = b.seconds - a.seconds
        // Across the antimeridian the middle of the two is the wrong side of the world.
        if (span > MAX_BRACKET_SECONDS || kotlin.math.abs(a.longitude - b.longitude) > 180) return null
        val f = (t - a.seconds).toDouble() / span
        return doubleArrayOf(
            a.latitude + (b.latitude - a.latitude) * f,
            a.longitude + (b.longitude - a.longitude) * f,
        )
    }

    fun days(clock: DayClock): Map<Int, DayRecord> {
        val out = HashMap<Int, DayRecord>()
        fun day(t: Long) = out.getOrPut(clock.dayAt(t)) { DayRecord() }

        var span = 0
        for (p in points) {
            val t = p.seconds
            while (t >= clock.end(span) && span + 1 < clock.size) span++
            out.getOrPut(clock.day(span)) { DayRecord() }.points++
        }

        var step = Long.MIN_VALUE
        fun cover(from: Long, to: Long) {
            var k = maxOf(from.floorDiv(STEP_SECONDS), step + 1)
            val end = to.floorDiv(STEP_SECONDS)
            while (k <= end) {
                day((k * STEP_SECONDS).coerceAtLeast(first)).steps++
                step = k++
            }
        }
        var i = 0
        for (s in segments) {
            if (!s.isActivity && !s.isLeafVisit) continue
            while (i < points.size && points[i].seconds < s.from) points[i++].seconds.let { cover(it, it) }
            cover(s.from, s.to)
        }
        while (i < points.size) points[i++].seconds.let { cover(it, it) }

        val moves = distinctActivities(segments)
        if (moves.isNotEmpty()) {
            for (m in moves) {
                val meters = m.distanceMeters ?: continue
                if (meters <= MAX_SPEED_MPS * maxOf(60L, m.to - m.from)) day(m.from).meters += meters
            }
        } else {
            // Records.json has no activities: the track is all there is to measure.
            var from = points.firstOrNull()
            for (p in points) {
                val a = from ?: break
                val leg = haversineMeters(a.latitude, a.longitude, p.latitude, p.longitude)
                if (leg < MIN_LEG_METERS || leg > MAX_SPEED_MPS * maxOf(60L, p.seconds - a.seconds)) continue
                day(p.seconds).meters += leg
                from = p
            }
        }
        return out
    }
}

/** Index of the last of [size] sorted values that is <= [t], or -1. */
internal inline fun lastAtOrBefore(size: Int, t: Long, at: (Int) -> Long): Int {
    var low = 0
    var high = size - 1
    var found = -1
    while (low <= high) {
        val mid = (low + high) ushr 1
        if (at(mid) <= t) {
            found = mid
            low = mid + 1
        } else {
            high = mid - 1
        }
    }
    return found
}

/**
 * Two exports of one phone: at least half of what they recorded in the time
 * they share is the same to the second. Two phones carried by one person never
 * get near that, their visits start and end at different moments.
 */
internal fun sameSource(a: MergeSource, b: MergeSource): Boolean {
    val from = maxOf(a.first, b.first)
    val to = minOf(a.last, b.last)
    if (from > to) return false
    fun labelled(s: MergeSource) = s.segments.filter { (it.isLeafVisit || it.isActivity) && it.from >= from && it.to <= to }
    val sa = labelled(a)
    val sb = labelled(b)
    if (sa.isNotEmpty() && sb.isNotEmpty()) {
        fun key(s: Segment) = Triple(s.from, s.to, if (s.isActivity) s.distanceMeters else s.place?.latitude)
        val keys = sa.mapTo(HashSet(), ::key)
        return sb.count { key(it) in keys } * 2 >= maxOf(sa.size, sb.size)
    }
    var i = lastAtOrBefore(a.points.size, from - 1) { a.points[it].seconds } + 1
    var j = lastAtOrBefore(b.points.size, from - 1) { b.points[it].seconds } + 1
    var na = 0
    var nb = 0
    var same = 0
    while (true) {
        val p = a.points.getOrNull(i)?.takeIf { it.seconds <= to }
        val q = b.points.getOrNull(j)?.takeIf { it.seconds <= to }
        if (p == null && q == null) break
        if (p != null && q != null && p.seconds == q.seconds) {
            if (p.latitude == q.latitude && p.longitude == q.longitude) same++
            i++; j++; na++; nb++
        } else if (q == null || p != null && p.seconds < q.seconds) {
            i++; na++
        } else {
            j++; nb++
        }
    }
    return same > 0 && same * 2 >= maxOf(na, nb)
}

internal fun MergeSource(t: ParsedTimeline): MergeSource =
    MergeSource(t.pathPoints, if (t.segments.any { it.end < it.start }) t.segments.filter { it.end >= it.start } else t.segments)
