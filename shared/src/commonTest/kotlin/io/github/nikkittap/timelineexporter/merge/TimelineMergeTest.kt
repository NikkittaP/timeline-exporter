package io.github.nikkittap.timelineexporter.merge

import io.github.nikkittap.timelineexporter.export.ExportContent
import io.github.nikkittap.timelineexporter.export.GeoJsonExporter
import io.github.nikkittap.timelineexporter.export.GpxExporter
import io.github.nikkittap.timelineexporter.export.KmlExporter
import io.github.nikkittap.timelineexporter.filter.TimelineFilter
import io.github.nikkittap.timelineexporter.filter.applyFilter
import io.github.nikkittap.timelineexporter.parser.ParsedTimeline
import io.github.nikkittap.timelineexporter.parser.PathPoint
import io.github.nikkittap.timelineexporter.parser.Place
import io.github.nikkittap.timelineexporter.parser.Segment
import io.github.nikkittap.timelineexporter.parser.SegmentKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone

/** Home at 50.0, 10.0; a hundredth of a degree of latitude is 1.1 km. */
private const val HOME = 50.0

class TimelineMergeTest {
    private val zone = TimeZone.UTC

    private class Builder(val offset: Int?) {
        val points = ArrayList<PathPoint>()
        val segments = ArrayList<Segment>()

        fun at(s: String) = Instant.parse("2026-$s:00Z")

        fun visit(from: String, to: String, lat: Double, id: String = "p$lat", level: Int = 0) {
            segments += Segment(
                SegmentKind.VISIT, at(from), at(to),
                place = Place(id, null, lat, 10.0, hierarchyLevel = level),
                tzOffsetMinutes = offset, tzOffsetIsExplicit = offset != null,
            )
        }

        /** A drive with a point every [every] minutes. */
        fun drive(from: String, to: String, a: Double, b: Double, km: Double, every: Int = 5) {
            val s = at(from)
            val e = at(to)
            segments += Segment(
                SegmentKind.ACTIVITY, s, e, activityType = "IN_PASSENGER_VEHICLE", distanceMeters = km * 1000,
                tzOffsetMinutes = offset, tzOffsetIsExplicit = offset != null,
            )
            val n = ((e.epochSeconds - s.epochSeconds) / (every * 60)).toInt()
            for (i in 0..n) {
                val t = Instant.fromEpochSeconds(s.epochSeconds + i * every * 60L)
                points += PathPoint(t, a + (b - a) * i / n, 10.0, offset)
            }
        }

        fun point(t: String, lat: Double) {
            points += PathPoint(at(t), lat, 10.0, offset)
        }
    }

    private fun file(offset: Int? = 0, build: Builder.() -> Unit): ParsedTimeline {
        val b = Builder(offset).apply(build)
        b.points.sortBy { it.timeUtc }
        b.segments.sortBy { it.start }
        return ParsedTimeline(
            b.points, b.segments.size, 0,
            b.segments.count { it.kind == SegmentKind.VISIT },
            b.segments.count { it.kind == SegmentKind.ACTIVITY },
            segments = b.segments,
        )
    }

    /** A day at home, a drive out, a visit and the drive back. */
    private fun Builder.outing(day: String, jitter: Double = 0.0, late: Int = 0) {
        val m = late.toString().padStart(2, '0')
        visit("${day}T00:00", "${day}T09:$m", HOME + jitter)
        drive("${day}T09:$m", "${day}T10:$m", HOME + jitter, 50.4, 45.0)
        visit("${day}T10:$m", "${day}T15:$m", 50.4 + jitter)
        drive("${day}T15:$m", "${day}T16:$m", 50.4, HOME + jitter, 45.0)
        visit("${day}T16:$m", "${day}T23:59", HOME + jitter)
    }

    private fun km(t: ParsedTimeline) = t.distinctActivities.sumOf { it.distanceMeters ?: 0.0 } / 1000

    private fun assertSameResult(a: ParsedTimeline, b: ParsedTimeline) {
        assertEquals(a.pathPoints, b.pathPoints)
        assertEquals(a.segments, b.segments)
    }

    @Test
    fun oneFileIsReturnedAsItIs() {
        val only = file { outing("05-10") }
        val r = mergeTimelines(listOf(only), zone)
        assertSame(only, r.timeline)
        assertEquals(0, r.repeatedPoints)
        assertSame(only, mergeTimelines(listOf(file { }, only), zone).timeline)
    }

    @Test
    fun theSameFileTwiceAddsNothing() {
        val a = file { outing("05-10"); outing("05-11") }
        val b = file { outing("05-10"); outing("05-11") }
        val r = mergeTimelines(listOf(a, b), zone)
        assertSameResult(a, r.timeline)
        assertEquals(a.pathPoints.size, r.repeatedPoints)
        assertTrue(r.conflictDays.isEmpty())
        assertSameResult(a, mergeTimelines(listOf(a, a, b), zone).timeline)
    }

    @Test
    fun aLaterExportIsLeftAloneAndTheEarlierOneGivesTheDaysItLost() {
        val old = file { for (d in 10..14) outing("05-$d") }
        val new = file { for (d in 12..18) outing("05-$d") }
        val r = mergeTimelines(listOf(old, new), zone)
        assertSameResult(file { for (d in 10..18) outing("05-$d") }, r.timeline)
        assertEquals(9 * 90.0, km(r.timeline), 0.001)
        assertFalse(r.timeline.pathPoints.any { it.breakBefore })
    }

    @Test
    fun twoPhonesOnOnePersonCountEachDriveOnce() {
        val a = file { for (d in 10..13) outing("05-$d") }
        val b = file { for (d in 10..13) outing("05-$d", jitter = 0.0002, late = 3) }
        val r = mergeTimelines(listOf(a, b), zone)
        assertEquals(4 * 90.0, km(r.timeline), 0.001)
        assertTrue(r.conflictDays.isEmpty())
        assertEquals(a.pathPoints.size, r.repeatedPoints)
    }

    @Test
    fun theOrderOfTheFilesDoesNotMatter() {
        val files = listOf(
            file { for (d in 10..13) outing("05-$d") },
            file { for (d in 11..15) outing("05-$d", jitter = 0.0002, late = 7) },
            file { visit("05-12T00:00", "05-17T12:00", HOME) },
            file(offset = null) { for (h in 10..20) point("05-16T$h:00", 50.001) },
        )
        val expected = mergeTimelines(files, zone)
        for (order in permutations(files.indices.toList())) {
            val r = mergeTimelines(order.map { files[it] }, zone)
            assertSameResult(expected.timeline, r.timeline)
            assertEquals(expected.repeatedPoints, r.repeatedPoints)
            assertEquals(expected.conflictDays, r.conflictDays)
        }
    }

    private fun permutations(of: List<Int>): List<List<Int>> =
        if (of.isEmpty()) listOf(emptyList()) else of.flatMap { x -> permutations(of - x).map { listOf(x) + it } }

    @Test
    fun aPhoneLeftAtHomeDoesNotWinByRecordingAllDay() {
        val used = file {
            drive("05-10T09:00", "05-10T10:00", HOME, 50.4, 45.0)
            visit("05-10T10:00", "05-10T15:00", 50.4)
            drive("05-10T15:00", "05-10T16:00", 50.4, HOME, 45.0)
        }
        val atHome = file {
            visit("05-10T00:00", "05-10T23:59", HOME)
            for (h in 10..23) for (m in 10..50 step 10) point("05-10T$h:$m", HOME)
        }
        val r = mergeTimelines(listOf(atHome, used), zone)
        assertSameResult(used, r.timeline)
        assertEquals(listOf(LocalDate(2026, 5, 10)), r.conflictDays)
        assertEquals(0, r.repeatedPoints, "contradicting points are not repeated ones")
    }

    @Test
    fun aDayTheUsedPhoneWasOffIsNotSpentAtHome() {
        val used = file {
            visit("05-10T08:00", "05-10T22:00", 53.0)
            drive("05-10T22:00", "05-10T23:00", 53.0, 53.2, 25.0)
            visit("05-12T08:00", "05-12T22:00", 53.0)
            drive("05-12T22:00", "05-12T23:00", 53.0, 53.2, 25.0)
        }
        val atHome = file { for (d in 10..12) visit("05-${d}T00:00", "05-${d}T23:59", HOME) }
        val r = mergeTimelines(listOf(used, atHome), zone)
        assertSameResult(used, r.timeline)
        assertEquals((10..12).map { LocalDate(2026, 5, it) }, r.conflictDays)
    }

    @Test
    fun holesAreFilledFromTheOtherFile() {
        val a = file {
            outing("05-10")
            visit("05-11T00:00", "05-11T09:00", HOME)
            // Off from nine to three.
            visit("05-11T15:00", "05-11T23:59", HOME)
            drive("05-11T18:00", "05-11T19:00", HOME, HOME, 60.0)
        }
        val b = file {
            drive("05-11T09:10", "05-11T10:10", HOME, 50.4, 45.0)
            visit("05-11T10:10", "05-11T13:30", 50.4)
            drive("05-11T13:30", "05-11T14:30", 50.4, HOME, 45.0)
        }
        val t = mergeTimelines(listOf(a, b), zone).timeline
        assertEquals(90.0 + 60 + 90, km(t), 0.001)
        assertTrue(b.segments.all { it in t.segments })
        assertEquals(a.pathPoints.size + b.pathPoints.size, t.pathPoints.size)
    }

    @Test
    fun aFillerThatCouldNotBeReachedIsLeftOut() {
        val a = file {
            drive("05-11T08:00", "05-11T09:00", HOME, 50.4, 45.0)
            drive("05-11T10:00", "05-11T11:00", 50.4, HOME, 45.0)
        }
        // Three hundred kilometres away in the hour between.
        val b = file {
            visit("05-11T09:20", "05-11T09:40", 53.0)
            point("05-11T09:20", 53.0); point("05-11T09:30", 53.0); point("05-11T09:40", 53.0)
        }
        assertSameResult(a, mergeTimelines(listOf(a, b), zone).timeline)
    }

    @Test
    fun aDriveOverMidnightIsCountedOnce() {
        val a = file {
            drive("05-10T23:00", "05-11T01:00", HOME, 50.8, 90.0)
            visit("05-10T00:00", "05-10T23:00", HOME)
        }
        // The other phone cuts the same way at midnight and leads the next day.
        val b = file {
            drive("05-10T23:30", "05-10T23:59", 50.2, 50.4, 20.0)
            drive("05-11T00:01", "05-11T01:00", 50.4, 50.8, 45.0)
            visit("05-11T01:00", "05-11T12:00", 50.8)
            drive("05-11T12:00", "05-11T13:00", 50.8, 51.2, 45.0)
        }
        val r = mergeTimelines(listOf(a, b), zone)
        assertEquals(135.0, km(r.timeline), 0.001)
        assertTrue(r.conflictDays.isEmpty())
        val times = r.timeline.pathPoints.map { it.timeUtc }
        assertEquals(times.sorted(), times)
        assertEquals(times.size, times.toSet().size)
    }

    @Test
    fun aVisitRunningIntoAnotherFilesDayGivesWayToWhatHappenedThere() {
        val a = file {
            drive("05-10T08:00", "05-10T10:00", 50.8, HOME, 90.0)
            visit("05-10T10:00", "05-11T20:00", HOME)
        }
        val b = file {
            visit("05-11T09:00", "05-11T10:00", HOME + 0.0001)
            drive("05-11T10:00", "05-11T10:20", HOME, 50.02, 2.5)
            drive("05-11T10:20", "05-11T10:40", 50.02, HOME, 2.5)
            visit("05-11T10:40", "05-11T12:00", HOME + 0.0001)
        }
        val t = mergeTimelines(listOf(a, b), zone).timeline
        assertEquals(95.0, km(t), 0.001)
        val spans = t.segments.sortedBy { it.start }
        for ((p, q) in spans.zipWithNext()) assertTrue(p.end <= q.start, "$p overlaps $q")
        assertEquals(34 * 3600L, spans.filter { it.kind == SegmentKind.VISIT }.sumOf { it.end.epochSeconds - it.start.epochSeconds } + 2400)
        assertEquals(b.segments[0].start, spans[2].start)
        assertEquals(Instant.parse("2026-05-11T20:00:00Z"), a.segments[1].end, "the file's own visit is not touched")
    }

    @Test
    fun daysAreLocalOnes() {
        // New York: the evening of the 10th is the 11th in UTC.
        val a = file(offset = -240) {
            drive("05-10T14:00", "05-10T15:00", HOME, 50.4, 45.0)
            visit("05-10T15:00", "05-11T02:00", 50.4)
            drive("05-11T02:00", "05-11T03:00", 50.4, HOME, 45.0)
        }
        val b = file(offset = -240) {
            visit("05-10T13:00", "05-10T14:00", HOME)
            drive("05-11T13:00", "05-11T15:00", HOME, 50.8, 90.0)
        }
        val r = mergeTimelines(listOf(a, b), TimeZone.of("Asia/Tokyo"))
        assertEquals(180.0, km(r.timeline), 0.001)
        assertTrue(a.segments.all { it in r.timeline.segments })
    }

    @Test
    fun threePhonesFillEachOther() {
        val a = file { outing("05-10") }
        val b = file { outing("05-11", late = 2) }
        val c = file { outing("05-10", jitter = 0.0003, late = 5); outing("05-12", late = 4) }
        val r = mergeTimelines(listOf(a, b, c), zone)
        assertEquals(270.0, km(r.timeline), 0.001)
        assertEquals(TimelineSum(3, 9), TimelineSum(r.timeline))
    }

    private data class TimelineSum(val days: Int, val visits: Int) {
        constructor(t: ParsedTimeline) : this(
            t.pathPoints.map { it.timeUtc.toString().take(10) }.toSet().size,
            t.visits.size,
        )
    }

    @Test
    fun noLineIsDrawnFromOneFileToAnother() {
        val a = file { drive("05-10T09:00", "05-10T10:00", HOME, 50.4, 45.0) }
        val b = file {
            drive("05-10T14:00", "05-10T14:20", 50.6, 50.7, 11.0)
        }
        val t = mergeTimelines(listOf(a, b), zone).timeline
        val at = t.pathPoints.single { it.breakBefore }
        assertEquals(b.pathPoints.first().timeUtc, at.timeUtc)
        assertFalse(b.pathPoints.first().breakBefore, "the file's own point is not touched")

        val track = ExportContent.Track(t.pathPoints)
        fun text(e: io.github.nikkittap.timelineexporter.export.Exporter) = StringBuilder().also { e.export(track, "x", it) }.toString()
        assertEquals(2, text(GpxExporter).split("<trkseg>").size - 1)
        assertEquals(2, text(KmlExporter).split("<LineString>").size - 1)
        assertTrue("MultiLineString" in text(GeoJsonExporter))

        // A filter that drops the point keeps the break.
        val later = applyFilter(t.pathPoints, TimelineFilter(dateRange = Instant.DISTANT_PAST..Instant.DISTANT_FUTURE, dropRepeatedPoints = true))
        assertEquals(1, later.count { it.breakBefore })
        val without = t.pathPoints.toMutableList()
        val i = without.indexOf(at)
        without[i] = at.copy(latitude = without[i - 1].latitude, longitude = without[i - 1].longitude)
        val kept = applyFilter(without, TimelineFilter(dropRepeatedPoints = true))
        assertEquals(without[i + 1].timeUtc, kept.single { it.breakBefore }.timeUtc)
    }

    @Test
    fun aMallGoesWithItsShop() {
        val a = file { outing("05-10") }
        val b = file {
            visit("05-11T10:00", "05-11T12:00", 50.01, id = "mall", level = 1)
            visit("05-11T10:30", "05-11T11:00", 50.01, id = "shop")
            visit("05-10T11:00", "05-10T13:00", 50.4, id = "mall2", level = 1)
        }
        val t = mergeTimelines(listOf(a, b), zone).timeline
        val ids = t.visits.mapNotNull { it.place?.placeId }
        assertTrue("mall" in ids && "shop" in ids)
        assertFalse("mall2" in ids)
    }
}
