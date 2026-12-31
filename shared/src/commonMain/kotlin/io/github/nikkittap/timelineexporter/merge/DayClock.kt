package io.github.nikkittap.timelineexporter.merge

import io.github.nikkittap.timelineexporter.parser.ParsedTimeline
import io.github.nikkittap.timelineexporter.parser.SegmentKind
import kotlin.time.Instant
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime

private const val DAY = 86_400L

/**
 * One calendar for all the files being merged: which local day a moment
 * belongs to. The offset in force is the last one any file recorded before the
 * moment; with none recorded anywhere, the phone's zone. Two files must never
 * disagree on where a day ends, or neither would own the hours in between.
 *
 * The time is cut into [size] spans, each one day long or, where the offset
 * changed on the way, a part of it. A day flown across zones can have several.
 */
internal class DayClock private constructor(private val starts: LongArray, private val days: IntArray, private val until: Long) {
    val size: Int get() = starts.size
    fun start(span: Int): Long = starts[span]
    fun end(span: Int): Long = if (span + 1 < starts.size) starts[span + 1] else until
    fun day(span: Int): Int = days[span]

    fun spanAt(t: Long): Int {
        var low = 0
        var high = starts.size - 1
        while (low < high) {
            val mid = (low + high + 1) ushr 1
            if (starts[mid] <= t) low = mid else high = mid - 1
        }
        return low
    }

    fun dayAt(t: Long): Int = days[spanAt(t)]

    companion object {
        fun of(files: List<ParsedTimeline>, from: Long, to: Long, zone: TimeZone): DayClock {
            val starts = ArrayList<Long>()
            val days = ArrayList<Int>()
            fun add(start: Long, day: Int) {
                if (days.isEmpty() || days.last() != day) {
                    starts += start
                    days += day
                }
            }
            val anchors = files.asSequence().flatMap { it.segments }
                .filter { it.tzOffsetIsExplicit && it.tzOffsetMinutes != null && it.kind != SegmentKind.PATH }
                .map { it.start.epochSeconds to it.tzOffsetMinutes!! * 60L }
                .sortedWith(compareBy({ it.first }, { it.second }))
                .toList()
            if (anchors.isEmpty()) {
                var date = Instant.fromEpochSeconds(from).toLocalDateTime(zone).date
                while (true) {
                    val start = date.atStartOfDayIn(zone).epochSeconds
                    if (start > to) break
                    add(start, date.toEpochDays().toInt())
                    date = date.plus(1, DateTimeUnit.DAY)
                }
            } else {
                var i = 0
                var t = from
                var offset = anchors[0].second
                while (t <= to) {
                    while (i < anchors.size && anchors[i].first <= t) offset = anchors[i++].second
                    val day = (t + offset).floorDiv(DAY)
                    add(t, day.toInt())
                    val midnight = (day + 1) * DAY - offset
                    val change = if (i < anchors.size) anchors[i].first else Long.MAX_VALUE
                    t = minOf(midnight, change)
                }
            }
            return DayClock(starts.toLongArray(), days.toIntArray(), to + 1)
        }
    }
}
