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

`ipad` is still a draft made of `fastlane/screenshots_raw/en-US/ipad`.
