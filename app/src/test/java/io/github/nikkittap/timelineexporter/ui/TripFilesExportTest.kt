package io.github.nikkittap.timelineexporter.ui

import io.github.nikkittap.timelineexporter.export.CsvExporter
import io.github.nikkittap.timelineexporter.export.ExportContent
import io.github.nikkittap.timelineexporter.export.GpxExporter
import io.github.nikkittap.timelineexporter.export.exportTrips
import io.github.nikkittap.timelineexporter.trips.Trip
import kotlin.time.Instant
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TripFilesExportTest {
    private val trip = Trip(
        start = Instant.parse("2026-06-13T08:00:00Z"), end = Instant.parse("2026-06-13T20:00:00Z"),
        startOffsetMinutes = 0, endOffsetMinutes = 0,
        maxDistanceMeters = 1.0, farthestLatitude = 1.0, farthestLongitude = 1.0,
        travelledMeters = 1.0, travelledEstimated = false, placeCount = 0,
        movements = emptyList(), openStart = false, openEnd = false,
    )
    private val pointless = ExportContent.Trips(exportTrips(listOf(trip, trip), emptyList()))

    @Test
    fun `an archive that would hold no file is not written`() {
        assertTrue(nothingToWrite(GpxExporter, pointless, asTripFiles = true))
        assertFalse("a CSV has a row for each trip", nothingToWrite(CsvExporter, pointless, asTripFiles = true))
        assertFalse("one file of trips stays as it was", nothingToWrite(GpxExporter, pointless, asTripFiles = false))
    }

    @Test
    fun `no trips is nothing either way`() {
        val none = ExportContent.Trips(emptyList())
        assertTrue(nothingToWrite(CsvExporter, none, asTripFiles = true))
        assertTrue(nothingToWrite(CsvExporter, none, asTripFiles = false))
    }
}
