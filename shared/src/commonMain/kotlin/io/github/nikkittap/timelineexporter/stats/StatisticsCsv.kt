package io.github.nikkittap.timelineexporter.stats

import io.github.nikkittap.timelineexporter.export.formatFixed
import io.github.nikkittap.timelineexporter.parser.MovementGroup

private const val HEADER = "period,first_day,last_day,calendar_days,days_with_data,status," +
    "distance_km,distance_without_flights_km," +
    "walking_km,cycling_km,driving_km,transit_km,flying_km,other_km,trips,places"

/** Every month of [year], one row each: `Timeline_statistics_2025_months.csv`. */
fun monthsCsv(statistics: TimelineStatistics, year: Int): String = csv(statistics.monthsOf(year))

fun monthsCsvName(year: Int): String = "Timeline_statistics_${year}_months.csv"

/** Every year of the data, one row each. */
fun yearsCsv(statistics: TimelineStatistics): String = csv(statistics.years)

const val YEARS_CSV_NAME = "Timeline_statistics_years.csv"

/**
 * All the figures, whatever the screen shows: neither the chosen metric nor
 * the flights switch changes the file. A figure the data cannot give is an
 * empty cell, never a zero; so is every figure of a period without data.
 */
private fun csv(periods: List<PeriodStats>): String = buildString {
    append(HEADER).append("\r\n")
    for (p in periods) {
        val km = if (!p.hasData || !p.hasDistance) List(2 + MovementGroup.entries.size) { "" }
        else listOf(p.meters(true), p.meters(false)).plus(MovementGroup.entries.map { p.meters(it) })
            .map { formatFixed(it / 1000, 3) }
        val cells = listOf(
            if (p.month == 0) "${p.year}" else "${p.year}-${p.month.toString().padStart(2, '0')}",
            "${p.firstDay}",
            "${p.lastDay}",
            "${p.calendarDays}",
            "${p.daysWithData}",
            p.status.name.lowercase(),
        ) + km + listOf(
            p.trips?.takeIf { p.hasData }?.toString().orEmpty(),
            p.places?.takeIf { p.hasData }?.toString().orEmpty(),
        )
        cells.joinTo(this, ",").append("\r\n")
    }
}
