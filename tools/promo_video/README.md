# Promo clips for the store pages

    python build.py play|ios TAKES_DIR WORK_DIR OUT.mp4

Needs ffmpeg, node, python with numpy, and `npm ci` in `../store_shots`
(Playwright and Inter come from there). Under a minute each.

- `clips.json` - canvas, phone position and captions of each store
- `layers.mjs` - background, captions, end card, as PNG layers
- `music.py` - the backing track, synthesised here: nothing to license or claim
- `build.py` - the shots and their timing

| | Google Play | App Store, iPhone |
|---|---|---|
| Picture | 1080x1920, 30 fps, through YouTube | 886x1920, 30 fps, H.264 High 4.0, 10-12 Mbit/s |
| Sound | AAC | stereo AAC 256 kbit/s |
| Length | the first 30 s autoplay, muted | 15-30 s |
| Styles shown | Night flight and Poster, signed: Passport is a purchase | all three, no signature |
| Never | prices, "free", "new", "download now" | prices, "free", device frames, hands |

## Takes

`play`: `r1`-`r5`, `r1b` are `adb screenrecord` of a Pixel 7 emulator with the
demo history (`tools/generate_demo_timeline.py`), never a real Timeline.
Cut the system file picker out: it is in the system's language.
`lab_NIGHT_en.mp4`, `lab_POSTER_en.mp4` are the Norway trip from the debug
activity `FilmLab`. `saved.png` is the page after an export.

`ios`: for now stills of the iPhone simulator
(`fastlane/screenshots_raw/en-US/iphone`) and the same films without the
signature, `film-<style>.mp4`, drawn by the shared code on Android. Apple asks
for footage of the app itself, so the final clip is to be cut from the workflow
"iOS promo footage" (`tools/ios/promo_takes.sh`): it records the simulator's
screen while a UI test uses the app, and the app's own recorder writes the
films, only as many seconds as `build.py` cuts from. Take the artifact
`promo-takes`; the `promo-part-*` ones are its pieces. Then
replace the `still(...)` parts in `build.py` using the times in `marks.txt`.
