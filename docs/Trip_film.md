# The trip video

A 9:16 MP4 of the user's trips on an animated globe, drawn and encoded on the
phone. Nothing leaves it.

## Where things are

| What | Where |
|---|---|
| The film itself: what to show, camera, map, text layout, three styles | `shared/.../film/` (common Kotlin, for Android and iOS) |
| What each platform supplies: `Gl`, `Typesetter`, `FilmMap`, `FilmWords` | Android: `app/.../film/` |
| The page, the recording job, the purchase | `app/.../ui/FilmScreen.kt`, `FilmViewModel.kt`, `FilmPurchase.kt` |
| Map, names and typefaces | `filmmap/src/main/assets/film/` |
| Words, 18 languages | `res/values*/strings_film.xml` |

A film is a pure function of time: `Scene` draws the frame at second *t*, the
preview calls it with the clock and the recorder with *n*/30. So a recording
is the preview, and a dropped preview frame costs nothing.

An iPhone version needs only the four platform interfaces, a page and the
words. OpenGL ES 3.0 is what the shaders are written for.

## The map is not in the store build yet

It weighs about 12 MB, which only those who make a video need, so the plan is
an on-demand Play asset pack behind `FilmMapSource`. Until that is there:

- a debug build carries the map inside;
- a release has none, and every way into the feature is hidden
  (`FilmMapState.Absent`);
- `-PfilmMap` puts it into a release, to test what R8 leaves.

`-PidSuffix=.film` installs a build beside the one from Play.

To look at single frames without the app's pages, debug builds have
`FilmLab`.

## The purchase

One-time product `trip_video` in Play Console. It unlocks the Passport style
and takes the app's name off the videos. Hiding home is free, always.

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
