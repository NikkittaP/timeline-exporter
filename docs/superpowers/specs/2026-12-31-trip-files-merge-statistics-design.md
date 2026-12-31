# Separate trip files, several Timeline files, Statistics

Approved 2026-12-31 together with the second round of mockups. Built in four
stages: trip files, merging, statistics, then translations and regressions.
All calculations live in `:shared`; Android and iOS only draw them.

## 1. Separate file per trip

Trips mode only, off by default, remembered. With two or more trips ticked and
the switch on, Save and Share produce one ZIP: `Timeline_trips_8_gpx.zip`.

- `export/TripFiles.kt`: `tripFileNames(trips, extension, zone)` and the ZIP
  writer. Inside: `Timeline_trip_2026-05-12_2026-05-23.gpx`, a one-day trip
  `Timeline_trip_2026-06-13.gpx`. Names that collide all get the local start
  time (`_0915`); names that still collide get `_2`, `_3`.
- Each file is exactly what exporting that one trip gives (CSV: header and one
  row). Trips without points are left out of GPX, KML and GeoJSON; the reported
  count is the number of files written.
- Entries are deflated (`java.util.zip` on the JVM, `platform.zlib` on iOS) and
  stamped with the trip's local end.
- Map image and Trip video are not affected.

## 2. Several Timeline files

`merge/TimelineMerge.kt`, `mergeTimelines(files, zone)`. One usable file is
returned as the very same instance. Sources are never changed, the merged
timeline shares their points; excluding a file merges the rest again.

1. **Order.** Files are sorted by first time, last time, point count and a
   content hash, so the order of picking them does not matter.
2. **Same source.** Two files are one source when at least half of the segments
   in their common interval are identical. The later file is the base and is
   left untouched, the earlier ones only add what it does not have.
3. **Leader of a day.** Local days come from one clock (the nearest earlier
   recorded offset of any source). The leader is the source that moved (at least
   the larger of 2 km and half of the day's longest distance), then covers more
   ten-minute steps, then has more points, then distance, then the hash. So a
   phone left at home does not win by recording all day.
4. **Conflict.** Positions are compared every ten minutes; more than 3 km apart
   for three steps in a day makes it a conflict day. Such a day uses its leader
   only, consecutive conflict days share one leader, and the user is told.
5. **Segments.** Leaders' first, then the fillers, longest first. A filler is
   taken if it overlaps accepted segments of other sources by no more than
   max(5 min, a tenth of it, 30 min at most); two activities, by no more than
   the 60 s that `distinctActivities` allows. Long visits reaching into another
   leader's day are cut there (in a copy).
6. **Points.** A moment belongs to the source of the segment that covers it,
   otherwise to the day's leader. Another source's point is taken only when the
   owner has none within 15 minutes, it agrees with a covering visit (1 km) and
   can be reached from both neighbours at a plausible speed.
7. **No invented routes.** Where the source changes and the points are over 1 km
   apart, the later point carries `breakBefore`. Map, video, distance of the
   drawn line, GPX, KML and GeoJSON stop the line there. Files without breaks
   export byte for byte as before.

Trips, places and statistics are computed from the merged timeline. Files that
cannot be read are listed with an error; cancelling or failing keeps the loaded
data.

## 3. Statistics

`stats/TimelineStatistics.kt`, months and years of all loaded data, filters do
not apply. A period is a month or year of the recorded local date.

- Distance: `distinctActivities`, by local start; days: distinct local dates of
  points; trips: the local month they start in; places: distinct level-0 places
  in the period, each counted once.
- Incomplete: the first or last day of data falls inside the period. Days are
  "157 of 182", counted only up to the end of the data.
- Include flights changes only the distance on screen; remembered, on by default.
- CSV: `period, first_day, last_day, calendar_days, days_with_data, status,
  distance_km, distance_without_flights_km`, a column for each kind of movement,
  `trips, places`. Months writes all twelve rows of the year, Years one row a
  year. The switch and the chosen metric do not change it.
- Show on map sets the date range; the filter works in the phone's zone, so at
  the edge of a month spent abroad it can differ by a few points.

## Checks

Three and more files, every order, midnight, time zones, partial overlaps, one
file twice, exclusion, cancel and failure, memory and time on large files;
golden exports unchanged; small screens, large text, RTL, both themes, tablets.
