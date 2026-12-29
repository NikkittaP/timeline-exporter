# Landscape trip video, 1080p and 4K: design

Date: 2026-12-29. Status: approved by the owner on
2026-12-29 with two changes, both in here: two formats instead of three, and
iOS is made together with Android.

## Goal

A trip video that fills a computer screen or a television: 1920x1080 for
everyone, 3840x2160 on devices that can make it. Vertical videos stay as they
are and stay the default.

## What the probe showed

Branch `landscape-probe` (throwaway). OnePlus 7 Pro, Poster, a film of 36.6 s:

| | Recording | File |
|---|---|---|
| 1920x1080 | 71 s | 44 MB |
| 3840x2160 | 86 s | 162 MB |

All three styles hold in 16:9. Not measured: other styles in 4K, other phones, iOS.

## Decisions

| Topic | Decision |
|---|---|
| Choice of format | Two segments: Vertical and Landscape. "For social media" becomes a switch under Vertical, off by default; "4K" is the switch in its place under Landscape. |
| 4K | Only with Landscape and only on a capable device. Off by default. |
| Price, Android | Landscape in 1080p is free, signed like other free videos. 4K belongs to Trip Video Pro, the same product and price. |
| Price, iOS | Everything is open. |
| Watermark | Never in Passport, not even in the preview before the purchase: the preview shows what is sold. Night and Poster are signed until Pro is bought. |
| 4K for vertical | Not now. Phones and social networks do not gain from it. |
| Codec | H.264 as today: it plays everywhere. |
| Release | After the "Social media" layout, which does not wait for this. |

## 1. Picture (`shared`, film package)

`FilmLayout.WIDE` carries its own size (1920x1080 on the scale of the styles).
The probe's camera and lens code is rewritten cleanly here, not merged.

- The globe and the trip are on the right, the words on the left. Poster keeps
  its title behind the horizon over the full width; Passport is a wide page
  with 44-sign lines.
- Right-to-left languages mirror this: the words go right and the camera
  shifts to the other side.
- On long trips the route passed under the words. While a trip is travelled,
  the moving tip of the route stays inside the free part of the picture. In
  the summary the whole route does. The part already travelled may leave the
  picture; where it passes behind words, the fade under them hides it more.
- A film lasts equally long in every layout.

The sign is decided in one place: `signed = !owned && style != PASSPORT`.

## 2. Recording on Android

`FilmRecorder.record` gets the wanted short side: 2160 or 1080, with 720 below
1080 as today. `size()` counts the real pixels, so the check for free space is
right for 4K (about 180 MB for 37 s, plus the 50 MB reserve).

The H.264 profile and level are now asked for explicitly (High; 4.0 for 1080p,
5.1 for 4K). Files made today carry the level 1.0, which strict players may
refuse. If an encoder rejects that, it is configured without them, as now.

### Which devices are offered 4K

All of these, checked once in the background:

1. a hardware H.264 encoder supports 3840x2160 at 30 frames a second;
2. OpenGL can draw into a picture 3840 wide;
3. the device has 4 GB of memory or more (`totalMem` of at least 3.5 GB) and
   is not a low-memory device;
4. 4K has not failed on it before.

The encoder alone is not enough. A Mi 5s (Snapdragon 821, 3 GB, Android 8)
declares H.264 up to 4096x2160 at that rate. It is the test case for rule 3:
forced 4K is measured there, and the memory limit moves if the result says so.

### When 4K fails

If the encoder refuses to start, or the recording breaks off, the app deletes
the file and records again in 1080p by itself. The result says that the device
could not do 4K, and the switch is not offered again until the app is updated.
Cancelling or a lack of space is not a failure and changes nothing.

## 3. Screen on Android

- The preview shows 16:9 inside the same area, so the controls do not jump.
  It draws at most 1280 pixels across.
- Under the format there is one row with a switch and a note. Vertical: "For
  social media" with its present note. Landscape: "4K" with a note about a
  computer or a television and the bigger file. Where 4K is not offered,
  landscape has no row. Each format remembers its switch while the screen is open.
- Without Pro the 4K switch has a lock and opens the existing offer. The offer
  gets a third point, "Landscape videos in 4K", only on devices that can do it.
  If Play cannot sell, the switch is hidden.
- Changing 4K keeps the plan and the preview, and drops a finished video.
- New texts go into all 17 translations.

## 4. iOS

- `FilmFraming` gets `wide`; the 9:16 in the preview and the 16/9 in the
  recorder and stills come from the layout.
- `FilmRecorder` takes the short side; the 4K switch has no lock.
- 4K is offered from 3.5 GB of memory; the same fallback to 1080p applies.
- CI records landscape in the simulator. That proves the picture and not the
  speed. The owner tries it on an iPad through TestFlight before it ships.

## 5. Checks

Shared tests, for every style, both directions of writing, with and without a sign:

- words stay inside the margins of the wide picture;
- the tip of the route stays in the free part, the whole route in a summary;
- the length is equal in all layouts; vertical layouts keep their numbers;
- Passport is never signed.

Android unit tests: the estimate of the size, the rules for offering 4K, the
fallback (4K fails, 1080p succeeds; cancel does not fall back).

On phones, all three styles, short and long trips:

| Phone | What for |
|---|---|
| OnePlus 7 Pro | 1080p and 4K, time, size, heat |
| Mi 5s | 1080p works, 4K is not offered; forced 4K and a forced failure show the fallback |

The 4K files are also played on the computer, and their level is read back.

## Order of work

1. Watermark rule and the H.264 level.
2. The wide layout with its tests, then the format on the Android screen.
3. 4K on Android: rules, switch, purchase, fallback.
4. iOS, checked in CI.
5. `docs/Trip_film.md`. Store texts and the description of the Pro product are
   prepared but published only on the owner's word.

## Not included

Sound, HEVC, 60 frames, vertical 4K, a separate price for 4K.
