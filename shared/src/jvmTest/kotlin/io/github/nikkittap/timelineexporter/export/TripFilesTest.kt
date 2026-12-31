package io.github.nikkittap.timelineexporter.export

import io.github.nikkittap.timelineexporter.parser.PathPoint
import io.github.nikkittap.timelineexporter.trips.Trip
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream
import kotlin.random.Random
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.io.Buffer
import kotlinx.io.readByteArray
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Separate file per trip: names, archive, and each file's contents. */
class TripFilesTest {

    private fun trip(start: String, end: String, offset: Int? = 0) = Trip(
        start = Instant.parse(start), end = Instant.parse(end),
        startOffsetMinutes = offset, endOffsetMinutes = offset,
        maxDistanceMeters = 100_000.0, farthestLatitude = 1.0, farthestLongitude = 1.0,
        travelledMeters = 200_000.0, travelledEstimated = false, placeCount = 1,
        movements = emptyList(), openStart = false, openEnd = false,
    )

    private fun names(vararg trips: Trip, zone: TimeZone = TimeZone.UTC) = tripFileNames(trips.toList(), "gpx", zone)

    private fun unzip(bytes: ByteArray): Map<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            generateSequence { zip.nextEntry }.forEach { out[it.name] = zip.readBytes() }
        }
        return out
    }

    @Test
    fun `a trip is named by its local dates, one day by one date`() {
        assertEquals(
            listOf("Timeline_trip_2026-05-12_2026-05-23.gpx", "Timeline_trip_2026-06-13.gpx"),
            names(trip("2026-05-12T08:00:00Z", "2026-05-23T20:00:00Z"), trip("2026-06-13T08:00:00Z", "2026-06-13T20:00:00Z")),
        )
    }

    @Test
    fun `the recorded offset decides the date, the zone only fills in`() {
        assertEquals(listOf("Timeline_trip_2026-06-14.gpx"), names(trip("2026-06-13T20:00:00Z", "2026-06-14T06:00:00Z", offset = 540)))
        assertEquals(
            listOf("Timeline_trip_2026-06-14.gpx"),
            names(trip("2026-06-13T20:00:00Z", "2026-06-14T06:00:00Z", offset = null), zone = TimeZone.of("Asia/Tokyo")),
        )
    }

    @Test
    fun `trips on the same dates all get their start time, then a number`() {
        assertEquals(
            listOf(
                "Timeline_trip_2026-06-13_0915.gpx", "Timeline_trip_2026-06-13_1800.gpx",
                "Timeline_trip_2026-06-13_1800_2.gpx", "Timeline_trip_2026-06-14.gpx",
            ),
            names(
                trip("2026-06-13T09:15:00Z", "2026-06-13T12:00:00Z"),
                trip("2026-06-13T18:00:00Z", "2026-06-13T20:00:00Z"),
                trip("2026-06-13T18:00:30Z", "2026-06-13T21:00:00Z"),
                trip("2026-06-14T09:15:00Z", "2026-06-14T12:00:00Z"),
            ),
        )
    }

    @Test
    fun `the archive says how many trips and which format`() {
        assertEquals("Timeline_trips_8_gpx.zip", tripArchiveName(8, GpxExporter))
        assertEquals("Timeline_trips_2_geojson.zip", tripArchiveName(2, GeoJsonExporter))
    }

    @Test
    fun `every file is what exporting that trip alone gives`() {
        val a = trip("2026-05-12T08:00:00Z", "2026-05-14T08:00:00Z")
        val b = trip("2026-06-13T08:00:00Z", "2026-06-13T20:00:00Z")
        val empty = trip("2026-07-01T08:00:00Z", "2026-07-02T20:00:00Z")
        val points = listOf(a, b).flatMap { t -> (0..60).map { PathPoint(t.start + (it * 10).minutes, 50.0 + it / 100.0, 10.0) } }
        val trips = exportTrips(listOf(a, b, empty), points, TimeZone.UTC)
        for (format in AllExporters) {
            val buffer = Buffer()
            val count = writeTripFiles(trips, format, buffer, TimeZone.UTC)
            val files = unzip(buffer.readByteArray())
            // The empty trip has no line to draw, but it does have a CSV row.
            assertEquals(format.displayName, if (format === CsvExporter) 3 else 2, count)
            assertEquals(count, files.size)
            files.values.forEachIndexed { i, bytes ->
                val alone = StringBuilder().also { format.export(ExportContent.Trips(listOf(trips[i])), trips[i].name, it) }
                assertEquals(alone.toString(), bytes.toString(Charsets.UTF_8))
            }
        }
    }

    @Test
    fun `java reads back what the writer wrote`() {
        val time = LocalDateTime(2026, 5, 23, 20, 14, 36)
        val contents = mapOf(
            "text.gpx" to "point ".repeat(50_000).toByteArray(),
            "noise.bin" to Random(1).nextBytes(20_000),
            "empty.csv" to ByteArray(0),
        )
        val buffer = Buffer()
        val zip = ZipWriter(buffer)
        contents.forEach { (name, data) -> zip.add(name, time, data) }
        zip.finish()
        val bytes = buffer.readByteArray()
        assertTrue("text is compressed", bytes.size < 25_000)

        // ZipFile reads the central directory, ZipInputStream the local headers.
        val file = java.io.File.createTempFile("trips", ".zip")
        try {
            file.writeBytes(bytes)
            java.util.zip.ZipFile(file).use { z ->
                assertEquals(contents.keys.toList(), z.entries().toList().map { it.name })
                for ((name, data) in contents) {
                    assertArrayEquals(data, z.getInputStream(z.getEntry(name)).readBytes())
                    assertEquals(java.time.LocalDateTime.of(2026, 5, 23, 20, 14, 36), z.getEntry(name).timeLocal)
                }
            }
        } finally {
            file.delete()
        }
        contents.forEach { (name, data) -> assertArrayEquals(data, unzip(bytes).getValue(name)) }
    }
}
