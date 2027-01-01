package io.github.nikkittap.timelineexporter.stats

import io.github.nikkittap.timelineexporter.parser.MovementGroup
import io.github.nikkittap.timelineexporter.parser.ParsedTimeline
import io.github.nikkittap.timelineexporter.parser.PathPoint
import io.github.nikkittap.timelineexporter.parser.Place
import io.github.nikkittap.timelineexporter.parser.Segment
import io.github.nikkittap.timelineexporter.parser.SegmentKind
import io.github.nikkittap.timelineexporter.trips.TripDetection
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone

class TimelineStatisticsTest {
    private val points = ArrayList<PathPoint>()
    private val segments = ArrayList<Segment>()

    private fun point(time: String, offset: Int? = 0) {
        points += PathPoint(Instant.parse(time), 50.0, 10.0, offset)
    }

    private fun move(time: String, type: String, km: Double, offset: Int? = 0) {
        val start = Instant.parse(time)
        segments += Segment(
            SegmentKind.ACTIVITY, start, Instant.fromEpochSeconds(start.epochSeconds + 600),
            activityType = type, distanceMeters = km * 1000, tzOffsetMinutes = offset,
        )
    }

    private fun visit(time: String, id: String, level: Int = 0, offset: Int? = 0) {
        val start = Instant.parse(time)
        segments += Segment(
            SegmentKind.VISIT, start, Instant.fromEpochSeconds(start.epochSeconds + 600),
            place = Place(id, null, 50.0, 10.0, hierarchyLevel = level), tzOffsetMinutes = offset,
        )
    }

    private fun statistics(trips: TripDetection? = TripDetection.NoHome): TimelineStatistics = statisticsOf(
        ParsedTimeline(points.sortedBy { it.timeUtc }, segments.size, 0, 0, 0, segments = segments.sortedBy { it.start }),
        trips,
        TimeZone.UTC,
    )

    @Test
    fun aPeriodIsTheMonthOnTheClockOfThePlace() {
        // 23:30 on 31 January in London is 08:30 on 1 February in Tokyo.
        point("2025-01-31T23:30:00Z", 540)
        point("2025-01-31T23:30:01Z", 0)
        val year = statistics().monthsOf(2025)
        assertEquals(listOf(1, 1, 0), year.take(3).map { it.daysWithData })
    }

    @Test
    fun aPointWithoutAnOffsetFollowsTheFallbackZone() {
        point("2025-01-31T23:30:00Z", null)
        val stats = statisticsOf(ParsedTimeline(points, 0, 0, 0, 0), null, TimeZone.of("Asia/Tokyo"))
        assertEquals(1, stats.monthsOf(2025)[1].daysWithData)
    }

    @Test
    fun theFirstAndLastPeriodsAreIncompleteAndCountOnlyTheDaysOfTheData() {
        point("2024-12-15T10:00:00Z")
        point("2025-06-01T10:00:00Z")
        point("2026-06-30T10:00:00Z")
        val stats = statistics()
        assertEquals(listOf(PeriodStatus.INCOMPLETE, PeriodStatus.COMPLETE, PeriodStatus.INCOMPLETE), stats.years.map { it.status })
        assertEquals(listOf(17, 365, 181), stats.years.map { it.calendarDays })
        assertTrue(stats.years[0].startsLate)
        assertFalse(stats.years[0].endsEarly)
        assertEquals(LocalDate(2026, 6, 30), stats.years[2].lastDay)
        // The last day of June is the last day of the data: June is whole.
        assertEquals(PeriodStatus.COMPLETE, stats.monthsOf(2026)[5].status)
        assertEquals(PeriodStatus.NO_DATA, stats.monthsOf(2026)[6].status)
        assertEquals(PeriodStatus.NO_DATA, stats.monthsOf(2025)[0].status)
    }

    @Test
    fun aPlaceIsCountedOnceInEveryPeriodAndContainersNever() {
        visit("2025-03-01T10:00:00Z", "home")
        visit("2025-03-05T10:00:00Z", "home")
        visit("2025-03-05T10:00:00Z", "mall", level = 1)
        visit("2025-04-05T10:00:00Z", "home")
        visit("2025-04-06T10:00:00Z", "cafe")
        val stats = statistics()
        assertEquals(listOf(1, 2), stats.monthsOf(2025).slice(2..3).map { it.places })
        assertEquals(2, stats.year(2025)?.places)
    }

    @Test
    fun flightsLeaveOnlyTheDistance() {
        move("2025-03-01T10:00:00Z", "FLYING", 1000.0)
        move("2025-03-02T10:00:00Z", "WALKING", 2.0)
        move("2025-03-03T10:00:00Z", "WALKING", 3.0)
        point("2025-03-01T10:00:00Z")
        val march = statistics().monthsOf(2025)[2]
        assertEquals(1005.0, march.value(StatMetric.DISTANCE, true))
        assertEquals(5.0, march.value(StatMetric.DISTANCE, false))
        assertEquals(listOf(MovementGroup.FLYING, MovementGroup.WALKING), march.movements(true).map { it.group })
        assertEquals(listOf(MovementGroup.WALKING), march.movements(false).map { it.group })
        assertEquals(1.0, march.value(StatMetric.DAYS, false))
    }

    @Test
    fun theSameActivityFromTwoExportsCountsOnce() {
        move("2025-03-01T10:00:00Z", "FLYING", 1000.0)
        move("2025-03-01T10:00:00Z", "FLYING", 1000.0)
        assertEquals(1_000_000.0, statistics().year(2025)?.meters(true))
    }

    @Test
    fun whatTheDataCannotTellIsMissingRatherThanZero() {
        point("2025-03-01T10:00:00Z")
        val year = statistics(TripDetection.NoHome).year(2025)!!
        assertNull(year.trips)
        assertNull(year.places)
        assertFalse(year.has(StatMetric.DISTANCE))
        assertEquals(0, statistics(TripDetection.Found(emptyList())).year(2025)?.trips)
        assertTrue(yearsCsv(statistics()).endsWith("2025,2025-03-01,2025-03-01,1,1,incomplete,,,,,,,,,,\r\n"))
    }

    @Test
    fun allOfTheDataIsOnePeriodWithEveryPlaceOnce() {
        visit("2024-12-30T10:00:00Z", "home")
        visit("2025-01-02T10:00:00Z", "home")
        visit("2025-01-03T10:00:00Z", "cafe")
        move("2024-12-31T10:00:00Z", "WALKING", 2.0)
        move("2025-01-01T10:00:00Z", "WALKING", 3.0)
        point("2024-12-30T10:00:00Z")
        point("2025-01-03T10:00:00Z")
        val stats = statistics()
        val all = stats.all!!
        assertEquals(2, all.places)
        assertEquals(3, stats.years.sumOf { it.places!! })
        assertEquals(5, all.calendarDays)
        assertEquals(2, all.daysWithData)
        assertEquals(5000.0, all.meters(true))
        assertEquals(PeriodStatus.COMPLETE, all.status)
        assertNull(all.trips)
    }

    @Test
    fun theDaysUnderTheFileNameAreTheDaysOfStatistics() {
        point("2025-01-31T23:30:00Z", 540)
        point("2025-01-31T23:30:01Z", 0)
        point("2025-02-01T10:00:00Z", 0)
        // A day with one point: no line on the map, but a day with data.
        point("2025-02-05T10:00:00Z", null)
        // And one with a visit alone, which has nothing to show on the map.
        visit("2025-02-08T10:00:00Z", "home")
        assertEquals(3, daysWithPoints(points, TimeZone.UTC))
        assertEquals(3, statistics().all!!.daysWithData)
    }

    @Test
    fun emptyMonthsShareARowNewestFirst() {
        point("2025-01-01T10:00:00Z")
        point("2025-05-31T10:00:00Z")
        val rows = periodRows(statistics().monthsOf(2025))
        assertEquals(listOf(6 to 12, 5 to 5, 2 to 4, 1 to 1), rows.map { it.from.month to it.to.month })
        assertEquals(listOf(false, true, false, true), rows.map { it.hasData })
    }

    @Test
    fun monthsCsvHasTwelveRowsWithEveryFigure() {
        point("2025-01-01T10:00:00Z")
        move("2025-01-01T10:00:00Z", "FLYING", 1000.5)
        move("2025-01-02T10:00:00Z", "IN_TRAIN", 20.0)
        visit("2025-02-10T10:00:00Z", "a")
        val lines = monthsCsv(statistics(TripDetection.Found(emptyList())), 2025).split("\r\n")
        assertEquals(14, lines.size)
        assertEquals("", lines.last())
        assertEquals(1, lines.dropLast(1).map { l -> l.count { it == ',' } }.distinct().size)
        assertEquals("2025-01,2025-01-01,2025-01-31,31,1,complete,1020.500,20.000,0.000,0.000,0.000,20.000,1000.500,0.000,0,0", lines[1])
        assertEquals("2025-02,2025-02-01,2025-02-10,10,0,incomplete,0.000,0.000,0.000,0.000,0.000,0.000,0.000,0.000,0,1", lines[2])
        assertEquals("2025-03,2025-03-01,2025-03-31,31,0,no_data,,,,,,,,,,", lines[3])
        assertEquals("Timeline_statistics_2025_months.csv", monthsCsvName(2025))
    }

    @Test
    fun aChartHasOneOrTwoRoundLines() {
        assertEquals(listOf(100.0, 200.0), chartLines(290.0, false))
        assertEquals(listOf(200.0), chartLines(306.0, false))
        assertEquals(listOf(10.0, 20.0), chartLines(29.0, true))
        assertEquals(listOf(1.0), chartLines(1.0, true))
        assertEquals(emptyList(), chartLines(0.0, true))
        for (i in 1..5000) assertTrue(chartLines(i * 0.7, false).size in 1..2)
    }

    @Test
    fun aChartsNumbersKeepOffTheTallBars() {
        val lines = listOf(5.0, 10.0)
        // The last bar but one is tall, and the number reaches over two.
        assertTrue(chartNumbersAtStart(listOf(3.0, 1.0, 10.5, 9.0, 1.0), lines, 2))
        assertFalse(chartNumbersAtStart(listOf(3.0, 1.0, 10.5, 9.0, 1.0), lines, 1))
        // Free at the end, or no better at the start: the usual place.
        assertFalse(chartNumbersAtStart(listOf(9.0, 1.0, 10.5, 3.0, 1.0), lines, 2))
        assertFalse(chartNumbersAtStart(listOf(9.0, 1.0, 1.0, 9.0), lines, 2))
        assertFalse(chartNumbersAtStart(listOf(9.0), lines, 3))
        assertFalse(chartNumbersAtStart(emptyList(), emptyList(), 2))
    }

    @Test
    fun showOnMapCoversTheWholeOfTheLastDay() {
        point("2025-03-10T10:00:00Z")
        point("2025-06-10T10:00:00Z")
        val range = statistics().monthsOf(2025)[2].instants(TimeZone.UTC)
        assertEquals(Instant.parse("2025-03-10T00:00:00Z"), range.start)
        assertTrue(Instant.parse("2025-03-31T23:59:59.999Z") in range)
        assertFalse(Instant.parse("2025-04-01T00:00:00Z") in range)
    }

    @Test
    fun nothingLoadedIsAnEmptyStatistics() {
        assertTrue(statistics().isEmpty)
        assertEquals(emptyList(), statistics().monthsOf(2025))
    }
}
