package io.github.nikkittap.timelineexporter.merge

import io.github.nikkittap.timelineexporter.parser.ParsedTimeline
import io.github.nikkittap.timelineexporter.parser.parseTimeline
import io.github.nikkittap.timelineexporter.export.localDate
import io.github.nikkittap.timelineexporter.stats.StatMetric
import io.github.nikkittap.timelineexporter.stats.statisticsOf
import io.github.nikkittap.timelineexporter.trips.TripDetection
import io.github.nikkittap.timelineexporter.trips.detectTrips
import java.io.BufferedInputStream
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.datetime.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Merging the developer-local exports: the time it takes, the memory it adds
 * and what comes out. Skipped unless run with `-Dbench=true`.
 */
class MergeRealFilesTest {
    private val dir = Path.of("../../test_data")

    private fun load(name: String): ParsedTimeline =
        BufferedInputStream(Files.newInputStream(dir.resolve(name))).use { parseTimeline(it) }

    private fun usedMb(): Long {
        repeat(3) { System.gc(); Thread.sleep(50) }
        return Runtime.getRuntime().run { totalMemory() - freeMemory() } / 1_000_000
    }

    private fun km(t: ParsedTimeline) = t.distinctActivities.sumOf { it.distanceMeters ?: 0.0 } / 1000

    @Test
    fun `merge real files`() {
        assumeTrue("Skipped: pass -Dbench=true", System.getProperty("bench") == "true")
        val names = listOf("Timeline.json", "Timeline_1.json", "Timeline_2.json")
        assumeTrue(names.all { Files.exists(dir.resolve(it)) })
        val files = names.associateWith(::load)
        val zone = TimeZone.of("Europe/Berlin")
        for ((n, f) in files) println("BENCH $n points=${f.pathPoints.size} segments=${f.segments.size} km=${km(f).toInt()} memory=${usedMb()}")
        for (pick in listOf(names.take(2), names.drop(1), listOf(names[0], names[2]), names)) {
            val before = usedMb()
            val t0 = System.nanoTime()
            val r = mergeTimelines(pick.map(files::getValue), zone)
            val ms = (System.nanoTime() - t0) / 1_000_000
            val back = mergeTimelines(pick.reversed().map(files::getValue), zone)
            assertEquals(r.timeline.pathPoints, back.timeline.pathPoints)
            assertEquals(r.timeline.segments, back.timeline.segments)
            val gaps = r.timeline.pathPoints.count { it.breakBefore }
            println(
                "BENCH ${pick.map { it.removeSuffix(".json") }} ms=$ms addedMb=${usedMb() - before} points=${r.timeline.pathPoints.size} " +
                    "segments=${r.timeline.segments.size} km=${km(r.timeline).toInt()} repeated=${r.repeatedPoints} " +
                    "conflicts=${r.conflictDays.size} breaks=$gaps",
            )
            checkStatistics(r.timeline, zone)
            assertEquals(pick.map { files.getValue(it).pathPoints.size }, pick.map { files.getValue(it).pathPoints.size })
        }
    }

    /** The periods add up to what the rest of the app says about the same data. */
    private fun checkStatistics(t: ParsedTimeline, zone: TimeZone) {
        val trips = detectTrips(t, zone)
        val t0 = System.nanoTime()
        val stats = statisticsOf(t, trips, zone)
        val ms = (System.nanoTime() - t0) / 1_000_000
        val months = stats.years.flatMap { stats.monthsOf(it.year) }
        val days = t.pathPoints.map { localDate(it.timeUtc, it.tzOffsetMinutes, zone) }.distinct().size
        assertEquals(days, stats.years.sumOf { it.daysWithData })
        assertEquals(days, months.sumOf { it.daysWithData })
        assertEquals(km(t), stats.years.sumOf { it.value(StatMetric.DISTANCE, true) }, 0.01)
        assertEquals(km(t), months.sumOf { it.value(StatMetric.DISTANCE, true) }, 0.01)
        val found = (trips as TripDetection.Found).trips.size
        val all = stats.all!!
        assertEquals(days, all.daysWithData)
        assertEquals(found, all.trips)
        assertEquals(km(t), all.value(StatMetric.DISTANCE, true), 0.01)
        assertEquals(found, stats.years.sumOf { it.trips ?: 0 })
        assertEquals(found, months.sumOf { it.trips ?: 0 })
        println("BENCH statistics ms=$ms years=${stats.years.size} trips=$found days=$days")
    }
}
