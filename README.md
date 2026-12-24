# Timeline Exporter

An Android, iPhone and iPad app for parsing, filtering, and exporting Google
Maps Timeline data to standard GPS formats — GPX, KML, GeoJSON, CSV.

- Android: [Google Play](https://play.google.com/store/apps/details?id=io.github.nikkittap.timelineexporter) (free)
- iPhone and iPad: [App Store](https://apps.apple.com/us/app/timeline-exporter-gpx-kml/id6831775690) ($1.99, iOS 17 or later)
- Website: <https://nikitapetrovapps.com/timeline-exporter/>

Since late 2024 Google stores Maps Timeline on-device only, with no cloud
backup and no Google Takeout export. This app gives you a phone-side tool to
slice that data by date and feed it to anything that reads GPS tracks
(Strava, Garmin, Komoot, OsmAnd, Google Earth, QGIS, your own scripts, …).

## Features

- Parses Google's `semanticSegments` JSON format (timelinePath, visit,
  activity) — handles degree-symbol coordinate strings and timezone-offset
  timestamps
- Date-range filter with quick-select chips (Last 7 / 30 / 90 days, All data)
- Live map preview of the filtered track via MapLibre + OpenStreetMap tiles
- Export to **GPX**, **KML**, **GeoJSON**, or **CSV**
- Trip video: a trip, a year or all years as a vertical MP4 on an animated globe, in three styles and all
  18 languages, drawn on the device, on Android and iPhone / iPad — see [docs/Trip_film.md](docs/Trip_film.md)
- Receives shared `.json` files from the Android share sheet — no need to
  use the in-app file picker every time
- On-device Timeline processing: no analytics, no telemetry, no ads; the
  only automatic network traffic is map tiles from OpenFreeMap. Import and
  export work offline.

## Requirements

- Android 8.0 (API 26) or later
- A `Timeline.json` exported from Google Maps. In Android Settings:
  **Location → Location services → Timeline → Export Timeline data**.
  The app's in-screen Help dialog also walks you through this.

## Build

- Android Studio Panda 4 (2025.3.4) or later
- Clone, open the project, let Gradle sync, hit ▶ Run
- First Gradle sync downloads MapLibre native libs (~6 MB) and Compose
  artifacts — give it a few minutes on a fresh machine

## Tech stack

- **Kotlin 2.2** + **Jetpack Compose** (Material 3)
- **kotlinx.serialization** for the JSON parser
- **MapLibre Native Android 11.8** for the map preview, with vector tiles
  from [OpenFreeMap](https://openfreemap.org) (Liberty style)
- Targets API 36 (Android 16), min API 26 (Android 8.0)

### Why MapLibre 11.8 and not 13.x

MapLibre 13.7.1 was tried in November 2026 and rolled back. On a Xiaomi
Mi 5s (Android 8.0, Adreno 530, GPU driver from April 2018), 13.x does not
draw the track at all. You see only the dashed gap lines and the endpoint
dots. Logcat shows over a hundred `Adreno: Shader compilation failed`
lines and no crash. The same phone draws the track with 11.8.0, and newer
GPUs (OnePlus 7 Pro, Pixel 7 AVD) draw it with either version. Old Adreno
drivers also shipped on Android 10 phones, and 13.x gave the app nothing
visible: the map teardown bug maplibre-native#4622 that `textureMode`
works around is still open there, and the AAB grows by 3.3 MB. So 11.8 is
pinned in `gradle/libs.versions.toml`. Before bumping it, check the map
on an old-driver Adreno phone and grep logcat for
`Shader compilation failed`.

## Architecture

```
shared/     — Kotlin Multiplatform core (JVM plus iOS targets), no Android types
  json/     — JsonReader, a streaming JSON reader in common Kotlin
  parser/   — Timeline parser, unit-tested on real 60 MB exports
  filter/   — TimelineFilter spec + applyFilter pure function
  export/   — Exporter strategy interface + GPX/KML/GeoJSON/CSV objects
  trips/    — trip detection over the parsed track
  film/     — the trip video: what it shows, camera, map, text
app/        — the Android app, which depends on shared
  ui/       — Compose screens, ViewModel, MapLibre wrapper, dialogs
  film/     — the trip video on Android: OpenGL ES, text, H.264 encoder
filmmap/    — the trip video's world map, place names and typefaces
              (a Play asset pack, downloaded on request)
```

Each layer is independently unit-testable. UI never touches MapLibre or
ContentResolver types directly; the ViewModel mediates.

The `json`, `parser`, `filter`, `export` and `trips` layers live in the
Kotlin Multiplatform module `shared` (JVM plus iOS targets), which the
Android app depends on; the `shared` workflow runs its tests on the JVM and
on the iOS simulator.

## Attribution

- Map tiles: **OpenFreeMap** (donation-funded), based on **OpenStreetMap**
  data © OSM contributors, ODbL.
- Trip video: **GeoNames** (CC BY 4.0) and **Natural Earth** (public
  domain); Roboto, Noto Serif and JetBrains Mono (SIL OFL 1.1).
- Rendering: **MapLibre Native** (BSD-2-Clause).
- Built with: Jetpack Compose, kotlinx.serialization (both Apache 2.0).

## License

Source code is released under the MIT License — see [LICENSE](LICENSE).
