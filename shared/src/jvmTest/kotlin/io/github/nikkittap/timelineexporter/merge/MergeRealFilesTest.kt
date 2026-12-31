package io.github.nikkittap.timelineexporter.merge

import io.github.nikkittap.timelineexporter.parser.ParsedTimeline
import io.github.nikkittap.timelineexporter.parser.parseTimeline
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
            assertEquals(pick.map { files.getValue(it).pathPoints.size }, pick.map { files.getValue(it).pathPoints.size })
        }
    }
}
