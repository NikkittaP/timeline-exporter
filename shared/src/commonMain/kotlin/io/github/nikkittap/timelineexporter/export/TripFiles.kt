package io.github.nikkittap.timelineexporter.export

import io.github.nikkittap.timelineexporter.trips.Trip
import kotlin.time.Instant
import kotlinx.datetime.FixedOffsetTimeZone
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.UtcOffset
import kotlinx.datetime.toLocalDateTime
import kotlinx.io.Buffer
import kotlinx.io.Sink
import kotlinx.io.readByteArray

/** MIME type of the archive [writeTripFiles] writes. */
const val ZIP_MIME_TYPE = "application/zip"

/** File extension of that archive, without the dot. */
const val ZIP_EXTENSION = "zip"

/**
 * The archive's name: `Timeline_trips_8_gpx.zip`. The format is in it because
 * the extension no longer says it, and a GPX and a KML archive of the same
 * trips would otherwise replace each other.
 */
fun tripArchiveName(tripCount: Int, format: Exporter): String =
    "Timeline_trips_${tripCount}_${format.fileExtension}.$ZIP_EXTENSION"

/**
 * Whether [format] can write a file for [trip]. A line format has nothing to
 * draw for a trip whose points were all filtered away; its row still belongs
 * in a CSV. The same rule as in the one-file export.
 */
fun hasTripFile(trip: ExportTrip, format: Exporter): Boolean = format === CsvExporter || trip.points.isNotEmpty()

/**
 * One file name per trip, in the order given, by the trip's own local dates:
 * `Timeline_trip_2026-05-12_2026-05-23.gpx`, or a single date for a trip
 * within one day.
 *
 * Trips that would share a name all get their local start time (`_0915`), so
 * neither looks like the main one. If that is still not enough, `_2`, `_3`
 * follow.
 */
internal fun tripFileNames(trips: List<Trip>, extension: String, zone: TimeZone): List<String> {
    val stems = trips.map { trip ->
        val from = localDateTime(trip.start, trip.startOffsetMinutes, zone).date
        val to = localDateTime(trip.end, trip.endOffsetMinutes, zone).date
        if (from == to) "Timeline_trip_$from" else "Timeline_trip_${from}_$to"
    }
    val shared = stems.groupingBy { it }.eachCount()
    val timed = trips.mapIndexed { i, trip ->
        if (shared.getValue(stems[i]) == 1) {
            stems[i]
        } else {
            val start = localDateTime(trip.start, trip.startOffsetMinutes, zone)
            "${stems[i]}_${twoDigits(start.hour)}${twoDigits(start.minute)}"
        }
    }
    val used = HashMap<String, Int>()
    return timed.map { stem ->
        val n = (used[stem] ?: 0) + 1
        used[stem] = n
        if (n == 1) "$stem.$extension" else "${stem}_$n.$extension"
    }
}

/**
 * Write [trips] into [out] as a ZIP with one [format] file per trip, and
 * return how many files it holds. Each file is what exporting that trip alone
 * gives, titled with the trip's dates.
 *
 * One trip at a time is held in memory, never the whole archive.
 */
fun writeTripFiles(trips: List<ExportTrip>, format: Exporter, out: Sink, zone: TimeZone = TimeZone.currentSystemDefault()): Int {
    val written = trips.filter { hasTripFile(it, format) }
    val names = tripFileNames(written.map { it.trip }, format.fileExtension, zone)
    val zip = ZipWriter(out)
    written.forEachIndexed { i, trip ->
        val buffer = Buffer()
        val text = SinkAppendable(buffer)
        format.export(ExportContent.Trips(listOf(trip)), trip.name, text)
        text.flush()
        zip.add(names[i], localDateTime(trip.trip.end, trip.trip.endOffsetMinutes, zone), buffer.readByteArray())
    }
    zip.finish()
    out.flush()
    return written.size
}

private fun localDateTime(instant: Instant, offsetMinutes: Int?, zone: TimeZone): LocalDateTime =
    instant.toLocalDateTime(if (offsetMinutes != null) FixedOffsetTimeZone(UtcOffset(seconds = offsetMinutes * 60)) else zone)

private fun twoDigits(n: Int): String = n.toString().padStart(2, '0')
