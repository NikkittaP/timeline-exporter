package io.github.nikkittap.timelineexporter.merge

import io.github.nikkittap.timelineexporter.parser.ParsedTimeline
import io.github.nikkittap.timelineexporter.parser.PathPoint
import io.github.nikkittap.timelineexporter.parser.Segment
import io.github.nikkittap.timelineexporter.parser.SegmentKind
import io.github.nikkittap.timelineexporter.parser.TimelineFormat
import io.github.nikkittap.timelineexporter.trips.haversineMeters
import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone

/** Positions this far apart at one moment cannot both be the user's. */
private const val CONFLICT_METERS = 3_000.0
private const val CONFLICT_STEPS = 3

/** A day only a contradicted source recorded, this close to the contradiction, stays out too. */
private const val CONFLICT_REACH_DAYS = 14

/** A source moved when it covered this much, or half of the day's longest distance. */
private const val MOVED_METERS = 2_000.0

/** Another source's points are for the holes, not for in between. */
private const val HOLE_SECONDS = 15 * 60L

/** Apart from the previous source's last point by more, a line would be invented. */
private const val BREAK_METERS = 1_000.0

private const val ACTIVITY_OVERLAP = 60L

/** [timeline] holds the files as one; [repeatedPoints] of theirs were not needed. */
class MergeResult(
    val timeline: ParsedTimeline,
    val repeatedPoints: Int,
    /** Days the files put the user in different places; one file alone was used for them. */
    val conflictDays: List<LocalDate>,
)

/**
 * Several Timeline files as one timeline.
 *
 * Each day follows one file, the one that travelled and recorded most, and the
 * others fill the hours it says nothing about, where that is possible in space
 * and time. The rules are in
 * docs/superpowers/specs/2026-12-31-trip-files-merge-statistics-design.md.
 *
 * The files are not changed and the result does not depend on their order.
 * With one file that has anything in it, the result is that very instance.
 */
fun mergeTimelines(files: List<ParsedTimeline>, zone: TimeZone = TimeZone.currentSystemDefault()): MergeResult {
    val used = files.filter { it.pathPoints.isNotEmpty() || it.segments.isNotEmpty() }
    if (used.size <= 1) return MergeResult(used.firstOrNull() ?: files.first(), 0, emptyList())

    val sources = used.map { MergeSource(it) }.sortedWith(
        compareByDescending<MergeSource> { it.last }
            .thenByDescending { it.points.size }
            .thenBy { it.first }
            .thenByDescending { it.segments.size }
            .thenBy { it.fingerprint },
    )
    val clock = DayClock.of(used, sources.minOf { it.first }, sources.maxOf { it.last }, zone)

    var repeated = 0
    // Exports of one phone first. The latest is left as it is, the earlier ones
    // give what it no longer has: Google deletes old days by itself.
    val phones = groupSameSource(sources).map { group ->
        if (group.size == 1) return@map group[0]
        val days = group.map { it.days(clock) }
        val plan = DayPlan(days.flatMapTo(HashSet()) { it.keys }.associateWith { d -> group.indices.filter { d in days[it] } }, emptySet())
        val merged = Combine(group, clock, plan, onePhone = true).run()
        repeated += merged.skipped
        merged.source
    }
    val merged = if (phones.size == 1) {
        phones[0] to emptyList()
    } else {
        val plan = planDays(phones, clock)
        val c = Combine(phones, clock, plan, onePhone = false).run()
        repeated += c.skipped
        c.source to plan.conflicts.sorted().map { LocalDate.fromEpochDays(it) }
    }
    val segments = merged.first.segments
    return MergeResult(
        ParsedTimeline(
            pathPoints = merged.first.points,
            totalSegments = segments.size,
            pathSegments = segments.count { it.kind == SegmentKind.PATH },
            visitSegments = segments.count { it.kind == SegmentKind.VISIT },
            activitySegments = segments.count { it.kind == SegmentKind.ACTIVITY },
            format = used.map { it.format }.distinct().singleOrNull() ?: TimelineFormat.UNKNOWN,
            segments = segments,
        ),
        repeated,
        merged.second,
    )
}

private fun groupSameSource(sources: List<MergeSource>): List<List<MergeSource>> {
    val group = IntArray(sources.size) { it }
    for (i in sources.indices) for (j in 0 until i) {
        if (group[i] != group[j] && sameSource(sources[i], sources[j])) {
            val from = maxOf(group[i], group[j])
            val to = minOf(group[i], group[j])
            for (k in group.indices) if (group[k] == from) group[k] = to
        }
    }
    return sources.indices.groupBy { group[it] }.toList().sortedBy { it.first }.map { (_, m) -> m.map { sources[it] } }
}

/**
 * Who may speak for a day, best first. A source missing from [order] of a day
 * it has records for contradicts a better one and is not used.
 */
private class DayPlan(val order: Map<Int, List<Int>>, val conflicts: Set<Int>) {
    fun leader(day: Int): Int = order[day]?.firstOrNull() ?: -1
    fun allows(day: Int, source: Int): Boolean = order[day]?.contains(source) ?: false
}

private fun planDays(sources: List<MergeSource>, clock: DayClock): DayPlan {
    val records = sources.map { it.days(clock) }
    val all = records.flatMapTo(HashSet()) { it.keys }.sorted()
    val clashes = findClashes(sources, records, clock)

    fun rank(present: List<Int>, record: (Int) -> DayRecord): List<Int> {
        val longest = present.maxOf { record(it).meters }
        val enough = maxOf(MOVED_METERS, longest / 2)
        return present.sortedWith(
            compareByDescending<Int> { longest < MOVED_METERS || record(it).meters >= enough }
                .thenByDescending { record(it).steps }
                .thenByDescending { record(it).points }
                .thenByDescending { record(it).meters }
                .thenBy { it },
        )
    }

    val order = HashMap<Int, List<Int>>()
    var i = 0
    while (i < all.size) {
        val day = all[i]
        val present = sources.indices.filter { day in records[it] }
        if (day !in clashes) {
            order[day] = rank(present) { records[it].getValue(day) }
            i++
            continue
        }
        // Days in a row that contradict each other follow one phone, or the
        // user would jump between the two every night.
        var end = i
        while (end + 1 < all.size && all[end + 1] == all[end] + 1 && all[end + 1] in clashes) end++
        val sums = sources.map { DayRecord() }
        for (k in i..end) for (s in sources.indices) records[s][all[k]]?.let { sums[s] += it }
        val overall = rank(sources.indices.toList()) { sums[it] }
        for (k in i..end) {
            val d = all[k]
            val pairs = clashes.getValue(d)
            val kept = ArrayList<Int>()
            for (s in overall) {
                if (d in records[s] && kept.none { (minOf(it, s) to maxOf(it, s)) in pairs }) kept += s
            }
            order[d] = kept
        }
        i = end + 1
    }

    // The phone that was right ran out of battery for a day and the one left at
    // home did not: still not the user's day.
    val conflicts = clashes.keys.toHashSet()
    for (s in sources.indices) {
        val days = all.filter { s in order.getValue(it) || it in clashes && it in records[s] }
        var lastOut: Int? = null
        val pending = ArrayList<Int>()
        for (d in days) {
            val out = d in clashes && s !in order.getValue(d)
            if (out) {
                if (lastOut != null && d - lastOut <= CONFLICT_REACH_DAYS) {
                    for (p in pending) {
                        order[p] = emptyList()
                        conflicts += p
                    }
                }
                pending.clear()
                lastOut = d
            } else if (order.getValue(d) == listOf(s) && d !in clashes) {
                pending += d
            } else {
                pending.clear()
                lastOut = null
            }
        }
    }
    return DayPlan(order, conflicts)
}

/** The days two sources were in different places at once, with the pairs that were. */
private fun findClashes(
    sources: List<MergeSource>,
    records: List<Map<Int, DayRecord>>,
    clock: DayClock,
): Map<Int, Set<Pair<Int, Int>>> {
    val counts = HashMap<Int, HashMap<Pair<Int, Int>, Int>>()
    for (span in 0 until clock.size) {
        val day = clock.day(span)
        val present = sources.indices.filter { day in records[it] }
        if (present.size < 2) continue
        val start = clock.start(span)
        var t = (start + STEP_SECONDS - 1).floorDiv(STEP_SECONDS) * STEP_SECONDS
        while (t < clock.end(span)) {
            val at = present.map { sources[it].positionAt(t) }
            for (b in present.indices) for (a in 0 until b) {
                val p = at[a] ?: continue
                val q = at[b] ?: continue
                if (haversineMeters(p[0], p[1], q[0], q[1]) > CONFLICT_METERS) {
                    val pairs = counts.getOrPut(day) { HashMap() }
                    val pair = present[a] to present[b]
                    pairs[pair] = (pairs[pair] ?: 0) + 1
                }
            }
            t += STEP_SECONDS
        }
    }
    val out = HashMap<Int, Set<Pair<Int, Int>>>()
    for ((day, pairs) in counts) {
        val real = pairs.filterValues { it >= CONFLICT_STEPS }.keys
        if (real.isNotEmpty()) out[day] = real
    }
    return out
}

/** Whether one could get [meters] away in [seconds]: at a train's speed, or an airliner's over a long way. */
internal fun reachable(meters: Double, seconds: Long): Boolean {
    if (meters <= 2_000) return true
    val kmh = meters / 1000 / (maxOf(1L, seconds) / 3600.0)
    return kmh <= if (meters < 300_000) 200 else 950
}

private class Accepted(val source: Int, val segment: Segment) {
    val from = segment.from
    val to = segment.to
}

/** The segments taken so far, found by the six hours they touch. */
private class Taken {
    val all = ArrayList<Accepted>()
    private val buckets = HashMap<Long, ArrayList<Accepted>>()

    fun add(a: Accepted) {
        all += a
        for (b in a.from.floorDiv(BUCKET)..a.to.floorDiv(BUCKET)) buckets.getOrPut(b) { ArrayList(4) } += a
    }

    /** Every segment that touches the span, once, in the order they were taken. */
    fun touching(from: Long, to: Long): List<Accepted> {
        val out = LinkedHashSet<Accepted>()
        for (b in from.floorDiv(BUCKET)..to.floorDiv(BUCKET)) {
            buckets[b]?.forEach { if (it.from <= to && it.to >= from) out += it }
        }
        return out.toList()
    }

    private companion object {
        const val BUCKET = 6 * 3600L
    }
}

private class Combined(val source: MergeSource, val skipped: Int)

private class Combine(
    private val sources: List<MergeSource>,
    private val clock: DayClock,
    private val plan: DayPlan,
    private val onePhone: Boolean,
) {
    private val taken = Taken()

    fun run(): Combined {
        takeLeaders()
        val leaderPoints = leaderPoints()
        takeFillers(leaderPoints)
        takeContainers()
        val points = fillPoints(leaderPoints)
        return finish(points)
    }

    private fun overlap(a: Accepted, from: Long, to: Long) = maxOf(0L, minOf(a.to, to) - maxOf(a.from, from))

    /** Whether [s] of [source] can stand next to what the other sources already gave. */
    private fun fits(source: Int, s: Segment): Boolean {
        var shared = 0L
        for (a in taken.touching(s.from, s.to)) {
            if (a.source == source) continue
            if (s.from == s.to && a.from <= s.from && a.to >= s.to) return false
            val o = overlap(a, s.from, s.to)
            if (a.segment.isActivity && s.isActivity && o > ACTIVITY_OVERLAP) return false
            shared += o
        }
        val length = s.to - s.from
        return shared <= minOf(length / 2, maxOf(300L, minOf(length / 10, 1800L)))
    }

    private fun takeLeaders() {
        val own = ArrayList<Accepted>()
        for ((i, source) in sources.withIndex()) {
            for (s in source.segments) {
                if ((s.isActivity || s.isLeafVisit) && plan.leader(clock.dayAt(s.from)) == i) own += Accepted(i, s)
            }
        }
        own.sortWith(compareBy({ it.from }, { it.source }))
        // A way begun before midnight belongs to the day it began in, so the
        // journeys go first and the next day's segments have to fit around.
        val visits = ArrayList<Accepted>()
        for (a in own) {
            if (a.segment.isActivity) { if (fits(a.source, a.segment)) taken.add(a) } else visits += a
        }
        val byStart = visits.map { it.from }
        for (v in visits) {
            if (clock.spanAt(v.from) == clock.spanAt(v.to)) {
                if (fits(v.source, v.segment)) taken.add(v)
                continue
            }
            for (piece in cutAtOtherDays(v, visits, byStart)) {
                if (fits(v.source, piece)) taken.add(Accepted(v.source, piece))
            }
        }
    }

    /**
     * A visit that runs on into a day another source leads gives way there to
     * what that source recorded, from its first segment to its last. What is
     * left of the visit is a copy; the file's own segment stays whole.
     */
    private fun cutAtOtherDays(v: Accepted, visits: List<Accepted>, starts: List<Long>): List<Segment> {
        val holes = ArrayList<LongArray>()
        for (span in clock.spanAt(v.from)..clock.spanAt(v.to)) {
            val day = clock.day(span)
            val leader = plan.leader(day)
            if (leader == v.source) continue
            val from = maxOf(v.from, clock.start(span))
            val to = minOf(v.to, clock.end(span))
            if (!plan.allows(day, v.source) && plan.order[day] != null) {
                holes += longArrayOf(from, to)
                continue
            }
            var first = Long.MAX_VALUE
            var last = Long.MIN_VALUE
            fun see(a: Accepted) {
                if (a.source == v.source || a.from < from || a.from >= to) return
                first = minOf(first, a.from)
                last = maxOf(last, a.to)
            }
            taken.touching(from, to).forEach { if (it.segment.isActivity) see(it) }
            var i = lastAtOrBefore(starts.size, from - 1) { starts[it] } + 1
            while (i < starts.size && starts[i] < to) see(visits[i++])
            if (first < last) holes += longArrayOf(first, last)
        }
        if (holes.isEmpty()) return listOf(v.segment)
        val out = ArrayList<Segment>()
        var from = v.from
        for (h in holes + longArrayOf(v.to, v.to)) {
            val to = minOf(h[0], v.to)
            if (to - from >= STEP_SECONDS || from == v.from && to == v.to) out += v.segment.between(from, to)
            from = maxOf(from, h[1])
        }
        return out
    }

    private fun Segment.between(from: Long, to: Long): Segment =
        if (from == this.from && to == this.to) this else copy(
            start = if (from == this.from) start else Instant.fromEpochSeconds(from),
            end = if (to == this.to) end else Instant.fromEpochSeconds(to),
        )

    /**
     * The points of each day's leader, except where a journey of another
     * source that began the day before is still under way.
     */
    private fun leaderPoints(): List<Owned> {
        val out = ArrayList<Owned>()
        val journeys = taken.all.filter { it.segment.isActivity }.sortedBy { it.from }
        for ((i, source) in sources.withIndex()) {
            var j = 0
            var span = 0
            for ((n, p) in source.points.withIndex()) {
                val t = p.seconds
                while (t >= clock.end(span) && span + 1 < clock.size) span++
                while (j + 1 < journeys.size && journeys[j + 1].from <= t) j++
                val leader = plan.leader(clock.day(span))
                var owner = leader
                for (k in j downTo maxOf(0, j - 3)) {
                    val a = journeys.getOrNull(k) ?: break
                    if (a.from <= t && t < a.to && a.source != leader) owner = a.source
                }
                if (owner == i) out += Owned(p, i, n)
            }
        }
        out.sortWith(ByTime)
        return out
    }

    /** A moment and place the leaders vouch for, to hold a filler against. */
    private class Fix(val t: Long, val lat: Double, val lon: Double)

    private fun takeFillers(leaderPoints: List<Owned>) {
        val candidates = ArrayList<Accepted>()
        for ((i, source) in sources.withIndex()) {
            for (s in source.segments) {
                if (!s.isActivity && !s.isLeafVisit) continue
                val spans = clock.spanAt(s.from)..clock.spanAt(s.to)
                if (plan.leader(clock.day(spans.first)) == i) continue
                if (spans.all { plan.allows(clock.day(it), i) || plan.order[clock.day(it)] == null }) candidates += Accepted(i, s)
            }
        }
        if (candidates.isEmpty()) return
        val fixes = ArrayList<Fix>()
        if (!onePhone) {
            for (p in leaderPoints) fixes += Fix(p.point.seconds, p.point.latitude, p.point.longitude)
            for (a in taken.all) {
                val place = a.segment.place ?: continue
                fixes += Fix(a.from, place.latitude, place.longitude)
                fixes += Fix(a.to, place.latitude, place.longitude)
            }
            fixes.sortBy { it.t }
        }
        candidates.sortWith(compareBy({ it.from - it.to }, { it.from }, { it.source }))
        for (c in candidates) {
            if (fits(c.source, c.segment) && (onePhone || possible(c, fixes))) taken.add(c)
        }
    }

    /** The user could have come there from where the leaders last saw them, and gone on in time. */
    private fun possible(c: Accepted, fixes: List<Fix>): Boolean {
        val source = sources[c.source]
        // An overlap of a few minutes is allowed, so the neighbour may lie inside.
        val middle = (c.from + c.to) / 2
        val i = lastAtOrBefore(fixes.size, middle) { fixes[it].t }
        fun near(f: Fix?, t: Long): Boolean {
            f ?: return true
            val p = source.positionAt(t) ?: return true
            return reachable(haversineMeters(f.lat, f.lon, p[0], p[1]), maxOf(kotlin.math.abs(t - f.t), HOLE_SECONDS))
        }
        return near(fixes.getOrNull(i), c.from) && near(fixes.getOrNull(i + 1), c.to)
    }

    /** A mall goes with the shop inside it: taken where a visit of the same source was. */
    private fun takeContainers() {
        val inside = ArrayList<Accepted>()
        for ((i, source) in sources.withIndex()) for (s in source.segments) {
            if (s.kind != SegmentKind.VISIT || s.isLeafVisit) continue
            val held = taken.touching(s.from, s.to).filter { it.source == i && it.segment.isLeafVisit && overlap(it, s.from, s.to) > 0 }
            if (held.isEmpty()) continue
            val clear = taken.touching(s.from, s.to).none { it.source != i && overlap(it, s.from, s.to) > 300 }
            inside += Accepted(i, if (clear) s else s.between(maxOf(s.from, held.minOf { it.from }), minOf(s.to, held.maxOf { it.to })))
        }
        inside.forEach(taken::add)
    }

    private class Owned(val point: PathPoint, val source: Int, val index: Int)

    /** Stable by time, then by source and place in the file, so that no order depends on luck. */
    private object ByTime : Comparator<Owned> {
        override fun compare(a: Owned, b: Owned): Int {
            val t = a.point.timeUtc.compareTo(b.point.timeUtc)
            if (t != 0) return t
            return if (a.source != b.source) a.source.compareTo(b.source) else a.index.compareTo(b.index)
        }
    }

    /** The other sources' points, best source of each day first, into the holes that are left. */
    private fun fillPoints(leaderPoints: List<Owned>): List<Owned> {
        var kept = leaderPoints
        for (rank in 1 until sources.size) {
            val offered = ArrayList<Owned>()
            for ((i, source) in sources.withIndex()) {
                var span = 0
                var known = -1
                var ranked = false
                for ((n, p) in source.points.withIndex()) {
                    val t = p.seconds
                    while (t >= clock.end(span) && span + 1 < clock.size) span++
                    if (span != known) {
                        known = span
                        ranked = plan.order[clock.day(span)]?.getOrNull(rank) == i
                    }
                    if (ranked) offered += Owned(p, i, n)
                }
            }
            if (offered.isEmpty()) continue
            offered.sortWith(ByTime)
            val added = ArrayList<Owned>()
            var at = 0
            var k = 0
            while (at < offered.size) {
                val t = offered[at].point.seconds
                while (k < kept.size && kept[k].point.seconds <= t) k++
                val before = kept.getOrNull(k - 1)?.point
                val after = kept.getOrNull(k)?.point
                val run = ArrayList<Owned>()
                while (at < offered.size && (after == null || offered[at].point.seconds < after.seconds)) {
                    val o = offered[at++]
                    val s = o.point.seconds
                    if (before != null && s - before.seconds <= HOLE_SECONDS) continue
                    if (after != null && after.seconds - s <= HOLE_SECONDS) continue
                    if (agrees(o)) run += o
                }
                addReachable(run, before, after, added)
            }
            if (added.isNotEmpty()) kept = (kept + added).sortedWith(ByTime)
        }
        return kept
    }

    private fun addReachable(run: List<Owned>, before: PathPoint?, after: PathPoint?, out: MutableList<Owned>) {
        fun ok(a: PathPoint?, b: PathPoint?): Boolean = onePhone || a == null || b == null ||
            reachable(haversineMeters(a.latitude, a.longitude, b.latitude, b.longitude), b.seconds - a.seconds)
        var from = 0
        var to = run.size
        while (from < to && !ok(before, run[from].point)) from++
        while (to > from && !ok(run[to - 1].point, after)) to--
        for (i in from until to) out += run[i]
    }

    /** Inside a visit that was taken, a point has to be at that place. */
    private fun agrees(o: Owned): Boolean {
        if (onePhone) return true
        val t = o.point.seconds
        return taken.touching(t, t).all { a ->
            val place = a.segment.place
            place == null || a.source == o.source ||
                haversineMeters(place.latitude, place.longitude, o.point.latitude, o.point.longitude) <= BREAK_METERS
        }
    }

    private fun finish(points: List<Owned>): Combined {
        val used = sources.map { BooleanArray(it.points.size) }
        val out = ArrayList<PathPoint>(points.size)
        var previous: Owned? = null
        for (o in points) {
            used[o.source][o.index] = true
            val a = previous
            val p = o.point
            val cut = !onePhone && a != null && a.source != o.source &&
                haversineMeters(a.point.latitude, a.point.longitude, p.latitude, p.longitude) > BREAK_METERS
            out += if (cut && !p.breakBefore) p.copy(breakBefore = true) else p
            previous = o
        }

        // The raw pieces of track say nothing the points do not; the ones that
        // gave points stay, holding those points, so the counts add up.
        val segments = ArrayList<Segment>(taken.all.size)
        taken.all.mapTo(segments) { it.segment }
        var skipped = 0
        for ((i, source) in sources.withIndex()) {
            for ((n, p) in source.points.withIndex()) {
                if (!used[i][n]) {
                    val day = clock.dayAt(p.seconds)
                    if (day !in plan.conflicts) skipped++
                }
            }
            for (s in source.segments) {
                if (s.isActivity || s.kind == SegmentKind.VISIT) continue
                if (s.points.isEmpty()) {
                    if (plan.leader(clock.dayAt(s.from)) == i) segments += s
                    continue
                }
                val kept = s.points.filter { p ->
                    var n = lastAtOrBefore(source.points.size, p.seconds) { source.points[it].seconds }
                    while (n >= 0 && source.points[n].seconds == p.seconds && source.points[n] != p) n--
                    n >= 0 && source.points[n] == p && used[i][n]
                }
                if (kept.isNotEmpty()) segments += if (kept.size == s.points.size) s else s.copy(points = kept)
            }
        }
        // Stable: two activities that start together stay as the file has them,
        // which decides the one that counts.
        segments.sortBy { it.start }
        return Combined(MergeSource(out, segments), skipped)
    }
}
