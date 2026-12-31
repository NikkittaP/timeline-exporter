package io.github.nikkittap.timelineexporter.session

import io.github.nikkittap.timelineexporter.parser.ParsedTimeline
import io.github.nikkittap.timelineexporter.parser.PathPoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.datetime.TimeZone

class OpenFilesTest {
    private val zone = TimeZone.UTC

    /** A day of points on day [day] of May. */
    private fun timeline(vararg days: Int): ParsedTimeline {
        val points = days.flatMap { d ->
            (0 until 24).map { PathPoint(Instant.parse("2026-05-${d}T${it.toString().padStart(2, '0')}:00:00Z"), 50.0, 10.0, 0) }
        }
        return ParsedTimeline(points, 0, 0, 0, 0, segments = emptyList())
    }

    private fun good(name: String, vararg days: Int) = PickedFile(name, timeline(*days))
    private val bad = PickedFile("Settings.json", null, FileProblem.NOT_TIMELINE)

    private fun OpenFiles.names() = files.map { it.name }

    @Test
    fun addingPutsFilesTogether() {
        val one = assertNotNull(openFiles(null, listOf(good("a", 10)), false, zone))
        assertEquals(24, one.timeline.pathPoints.size)
        val two = assertNotNull(openFiles(one, listOf(good("b", 11), bad), false, zone))
        assertEquals(listOf<String?>("a", "b", "Settings.json"), two.names())
        assertEquals(48, two.timeline.pathPoints.size)
        assertEquals(2, two.openedCount)
        assertEquals(1, two.failedCount)
        assertEquals(24, one.timeline.pathPoints.size, "the earlier data is not touched")
    }

    @Test
    fun aFailureIsForgottenWithTheNextFiles() {
        val one = assertNotNull(openFiles(null, listOf(good("a", 10), bad), false, zone))
        assertEquals(listOf<String?>("a", "b"), openFiles(one, listOf(good("b", 11)), false, zone)?.names())
    }

    @Test
    fun replacingWithNothingThatOpensKeepsTheData() {
        val one = assertNotNull(openFiles(null, listOf(good("a", 10)), false, zone))
        val after = assertNotNull(openFiles(one, listOf(bad), true, zone))
        assertTrue(after.keptPrevious)
        assertSame(one.timeline, after.timeline)
        assertEquals(listOf<String?>("a", "Settings.json"), after.names())
        assertFalse(assertNotNull(openFiles(one, listOf(bad), false, zone)).keptPrevious)
        assertNull(openFiles(null, listOf(bad), true, zone))
    }

    @Test
    fun replacingTakesTheNewFiles() {
        val one = assertNotNull(openFiles(null, listOf(good("a", 10), good("b", 11)), false, zone))
        val after = assertNotNull(openFiles(one, listOf(good("c", 12), bad), true, zone))
        assertEquals(listOf<String?>("c", "Settings.json"), after.names())
        assertEquals(24, after.timeline.pathPoints.size)
    }

    @Test
    fun removingAFileMergesTheOthersAgain() {
        val three = assertNotNull(openFiles(null, listOf(good("a", 10), good("b", 10, 11), good("c", 12), bad), false, zone))
        assertEquals(72, three.timeline.pathPoints.size)
        assertEquals(24, three.repeatedPoints)
        val two = three.without(three.files[1])
        assertEquals(48, two.timeline.pathPoints.size)
        assertEquals(0, two.repeatedPoints)
        val noBad = two.without(two.files.last())
        assertSame(two.timeline, noBad.timeline)
        val one = noBad.without(noBad.files[0])
        assertEquals(listOf<String?>("c"), one.names())
        assertFalse(one.canRemove(one.files[0]))
        assertSame(one, one.without(one.files[0]))
    }
}
