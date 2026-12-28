# Promo clips for the store pages

    python build.py play|ios|ipad TAKES_DIR WORK_DIR OUT.mp4

Needs ffmpeg, node, python with numpy, and `npm ci` in `../store_shots`
(Playwright and Inter come from there). Under a minute each.

- `clips.json` - canvas, phone position and captions of each store
- `layers.mjs` - background, captions, end card, as PNG layers
- `music.py` - the backing track, synthesised here: nothing to license or claim
- `build.py` - the shots and their timing

| | Google Play | App Store, iPhone | App Store, iPad |
|---|---|---|---|
| Picture | 1080x1920, 30 fps, through YouTube | 886x1920, 30 fps, H.264 High 4.0, 10-12 Mbit/s | 1600x1200, on its side like the store screenshots; the same |
| Sound | AAC | stereo AAC 256 kbit/s | the same |
| Length | the first 30 s autoplay, muted | 15-30 s | 15-30 s |
| Styles shown | Night flight and Poster, signed: Passport is a purchase | all three, no signature | all three, no signature |
| Never | prices, "free", "new", "download now" | prices, "free", device frames, hands | the same |

## Takes

`play`: `r1`-`r5`, `r1b` are `adb screenrecord` of a Pixel 7 emulator with the
demo history (`tools/generate_demo_timeline.py`), never a real Timeline.
Cut the system file picker out: it is in the system's language.
`lab_NIGHT_en.mp4`, `lab_POSTER_en.mp4` are the Norway trip from the debug
activity `FilmLab`. `saved.png` is the page after an export.

`ios`, `ipad`: from the workflow "iOS promo footage"
(`tools/ios/promo_takes.sh`), which uses the app itself, as Apple asks. Pick
what to film when starting it. A UI test uses the app while the simulator's
screen is recorded (`screen.mp4`, `ipad.mp4`), and the app's own recorder
writes the trip video without the signature (`film-<style>.mp4`, 900 wide),
only as many seconds as `build.py` cuts from; both clips use the same films.
Take the artifact `promo-takes`; the `promo-part-*` ones are its pieces.

The cuts in `build.py` are times in the recording, read off its frames. The
marks file beside it is only a guide: it was up to eight seconds late. Leave
out the home screen between launches, blank maps and "Loading map".

# Google Ads clips

    python ads.py recap|export TAKES_DIR OUT.mp4 [--headline TEXT] [--landscape]

15 s, 1080x1920 (or 1920x1080), H.264 and AAC, about a minute each; the same
requirements as above. The two clips do not need each other.

- `ads.json` - every word on screen and when it appears. `headline` is the line
  with the year: change it there, or pass `--headline "Where have you travelled?"`
- `ads.py` - the shots, cuts, camera and taps; `ads_layers.mjs` - text and end card

Takes, in `<root>/video/ads_2026/takes`; all of invented trips, never a real Timeline:

- `Timeline.json` - the history, 2025 and all of 2026: `python ad_timeline.py OUT.json`
  (`ad_routes.json` has its American roads, from OSRM, © OpenStreetMap contributors)
- `night_2026.mp4` (recap) - the 2026 film from the debug activity `FilmLab`,
  signed: a film without the signature is a purchase, and so is Passport
- `make.mp4`, `make2.mp4` (recap) - Create video from the tap to "Video is ready",
  then Save to gallery; `open.mp4`, `dates.mp4`, `colour2.mp4`, `export.mp4` (export) -
  all `adb screenrecord` of a Pixel 7 emulator, 1080x2400. The creation, two
  minutes long, runs through in under a second
- `colour2.mp4` is the full-screen map, moved and zoomed until no city's name
  was cut by the edge; another take needs the same

New takes need new cut times and tap positions in `SHOTS`. The system file
picker is cut out of `open` and `export`.

# Picture with the numbers, for a post

    node stats_card.mjs OUT.png

2160x3840, in the look of the September 2026 update video. The numbers are at
the top of the file, with where each comes from. Keep them equal to the text of
the post.
