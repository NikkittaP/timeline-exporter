# The trip video

An MP4 of the user's trips on an animated globe, upright or wide, drawn and
encoded on the device. Nothing leaves it.

## Where things are

| What | Where |
|---|---|
| The film itself: what to show, camera, map, text layout, three styles | `shared/.../film/` (common Kotlin, for Android and iOS) |
| What each platform supplies: `Gl`, `Typesetter`, `FilmMap`, `FilmWords` | Android: `app/.../film/`; iOS: `shared/src/iosMain/.../film/` |
| The page, the recording job, the purchase | `app/.../ui/FilmScreen.kt`, `FilmViewModel.kt`, `FilmPurchase.kt`; iOS: `ios/TimelineExporter/Film/` |
| Map, names and typefaces | `filmmap/src/main/assets/film/`; Roboto for iOS: `ios/FilmFonts/` |
| Words, 18 languages | `res/values*/strings_film.xml`, for iOS too |

A film is a pure function of time: `Scene` draws the frame at second *t*, the
preview calls it with the clock and the recorder with *n*/30. So a recording
is the preview, and a dropped preview frame costs nothing.

## Vertical, social media, landscape

The page offers two formats. "For social media" is a switch under Vertical,
"4K" one under Landscape.

`FilmLayout` says where the words go. FULL uses the whole picture. SOCIAL
keeps every word inside `SafeZone` (`Layout.kt`), which the buttons and
captions of Instagram leave free: on 1080x1920, 150 from the top, 280 from the
bottom, 64 on the left, 150 on the right. They were measured on screenshots of
Reels (113 at the top, 255 at the bottom with one line of caption, 147 on the
right) and Stories (144 at the top). Instagram publishes no margins for them;
Meta's 14% and 35% are for ads. The first margins, 200 and 540, left the words
near the middle. The map fills the picture in both.

WIDE is 1920x1080. The words stand in a column, 900 wide, on the side reading
starts at, and the globe and the trip on the other; in Arabic the picture is
mirrored (`Film.rightToLeft`). Poster has its title over the whole width behind
the horizon. The camera's smoothing looks ahead, which on a fast ride put the
tip of the route under the words, so in WIDE `Reel.follow` pulls the camera to
the tip. Names on the map near the words are left out.

The styles have one set of numbers, for the whole picture. In SOCIAL a `Sheet`
lays them smaller into the zone: `Sheet.top` for what belongs to the top,
`Sheet.bottom` for the rest. `Stage` in `Reel.kt` moves the camera, so that
the globe and the route are seen between the words. In FULL the sheet changes
nothing.

`SafeZoneTest` draws whole films of all styles with a fake `Gl` and fails when
a word leaves the zone, so new text has to go through a sheet too. The rubber
stamp of Passport is a drawing: it may cross the border for a moment as it lands.

The borders in the preview are drawn by the page over the player (`guides()`
in `FilmScreen.kt`, `FilmGuides` in `FilmPreview.swift`). They are no part of
the film, so a recording cannot have them.

## The preview and the recording

Pictures are measured by their short side: 1080, or 2160 for 4K. The files ask
for H.264 High, level 4.0 or 5.1.

The shaders are written for OpenGL ES 3.0, on both platforms.

The page turns with the device: upright the preview is on top, on its side it
is on the left and the settings are on the right. A recording goes on through
a turn.

On iOS four of the faces are not cut from the one variable Roboto at run time,
as on Android: on an iPad they lost letters and digits. `tools/film_fonts.py`
makes a font file of each; run it when `roboto.ttf` changes.

The iOS preview has as many pixels as its view, up to the film's own at 1080 lines, and
prepares larger ones when a turn makes the view larger.

On iOS the map is inside the app, all three styles are open and there is no
purchase; the next two sections are about Android.

## 4K

Landscape only. `BigFilm.kt` decides who is offered it: a hardware H.264 encoder
for 3840x2160 at 30 frames, OpenGL that can draw so large, and 4 GB of memory (3.5
as the system reports it). The memory limit is on the careful side: a Mi 5s of
2016 with 3 GB is not offered 4K, yet records it when told to, the 36.6 s test
film in 154 s against 92 s in 1080p. On iOS memory decides alone (`BigFilm` in `FilmModel.swift`).

When a recording in 4K fails, the app makes the video in 1080p without asking,
says so in the result, and does not offer 4K again until its next version.
Cancelling or a full disk is no failure of 4K.

## How the map gets to the phone

It weighs about 13 MB, which only those who make a video need. So `filmmap` is
an on-demand Play asset pack: the bundle carries it, Play keeps it, and the
video page downloads it once, on a tap. `FilmMapSource` is the only place that
knows this.

- a store bundle downloads it;
- a debug build carries it inside, since only Play can send a pack;
- `-PfilmMap` puts it into a release too, for an APK installed by hand.

Play's part can be tried without Play: `bundletool build-apks
--local-testing`, then `install-apks`. The pack then comes from a folder on
the phone (`Android/data/<app>/files/local_testing`) at once, so progress,
Cancel and Play's question about mobile data show only on a real test track.

The Asset Delivery library brings WorkManager and Room, which need the two
keep rules in `proguard-rules.pro`: without them a release crashes at launch.
It also adds a `dataSync` foreground service and its permissions; Play Console
may ask to declare that service (App content, Foreground service permissions).

`-PidSuffix=.film` installs a build beside the one from Play.

To look at single frames without the app's pages, debug builds have
`FilmLab`: `--ez social true` or `--ez wide true` for the layout, `--ei side 2160`
for 4K, `--ez fallback true --ez broken true` for a 4K recording that fails halfway.

## The purchase

One-time product `trip_video` in Play Console. It unlocks the Passport style
and landscape videos in 4K, and takes the app's name off the videos. Without it the app's icon and "Made with Timeline
Exporter" are in every frame, except in Passport: only those who paid can record that, so
it is never signed, not even in the preview. It is offered
with Passport, with 4K and, as "Remove watermark", under every free style and every
finished video; a video finished before the purchase is then made again. Hiding home is free, always.

Its name and description, 18 languages, are in
`fastlane/products/trip_video/listings.json`; `bundle exec fastlane android
upload_product_listings` sends them to Play and touches nothing else (add
`dry_run:true` to only see what would change). The file wins over texts
edited in Play Console. The icon, `playstore/trip_video-icon.png`, is drawn
by `tools/product_icon/render.mjs` and uploaded by hand.

## Sources

- `world.pe`: land, water, borders, roads and urban areas from **Natural
  Earth** 1:10m and 1:50m (public domain), and settlements from **GeoNames** (CC BY
  4.0). Built by `tools/world.py` of the Pocket Earth project; the file is
  its output, unchanged.
- `towns.pe`: settlements over 1000 people from **GeoNames** `cities500`
  (CC BY 4.0), names in 18 languages and countries from **Natural Earth**.
  Built by `tools/film_towns.py`, which describes the format.
- Typefaces: Roboto, Noto Serif, JetBrains Mono, all SIL OFL 1.1, cut down to
  the characters needed; the licence lies beside them in `fonts/OFL.txt`.
  Scripts they lack are drawn with the phone's own fonts.

The film's last scene names GeoNames and Natural Earth, paid or not; the
page in the app names the licences too.
