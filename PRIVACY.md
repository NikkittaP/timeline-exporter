---
layout: privacy
---
# Privacy Policy — Timeline Exporter

**Last updated:** 2026-12-24

This policy covers Timeline Exporter for Android and for iPhone / iPad.

## Summary

Your Timeline is processed on your device. Your original Timeline files are
processed locally and never uploaded to our servers — the developer runs no
servers for the app and receives nothing from it automatically. There are no
accounts, no analytics, no ads and no tracking.

The app does use the internet in a few specific ways, described below:

- **Map tiles** for the in-app map, loaded from OpenFreeMap. This happens
  automatically whenever a map is on screen.
- **Things you choose to do**: saving or sharing an export, opening a place in
  Google Maps, or sending the developer a feedback email.
- **Google Play (Android only)**, for purchases, update checks and, if you ask
  for it, the world map used by the trip video.

These services receive the requests the app sends them and may keep logs under
their own privacy policies, summarized below.

## What the app processes

- **The Timeline file you choose** (usually `Timeline.json`; some iPhones name
  it `location-history.json`). The app reads it locally to extract
  GPS points, trips and places. Filtering, the map overlay (routes, markers,
  places) and exporting all happen on your device. The file and its contents
  are never uploaded anywhere by the app.
- **The exported file you save.** Saved through the system file picker
  (Android's Storage Access Framework, the Files app on iOS) to the location
  you pick (local storage, iCloud Drive, Google Drive, Dropbox, etc.), or
  handed to the system share sheet. The app writes the file there and
  forgets about it. Where it goes after that — a cloud drive, a messaging app,
  another person — is your choice and is governed by that destination's own
  policy.
- **Map tile requests.** To draw the in-app map and map images, the app's map
  library (MapLibre) fetches map data over HTTPS from `tiles.openfreemap.org`,
  a free, donation-funded OpenStreetMap tile service. The map style itself is
  built into the app; what is downloaded is the tile index, vector tiles and
  label fonts.
  - Each tile request contains only the tile's zoom level and grid position
    (for example `/14/8796/5374.pbf`), plus standard HTTP headers such as the
    app's name and version, the map library version and the OS version. As
    with any internet connection, the server also sees your IP address.
  - No Timeline file, GPS points, routes, timestamps, user account or device ID
    is sent. Your routes and places are drawn on top of the map on your device
    and cause no extra requests.
  - Tiles are requested for whatever area the map shows. Because the map
    centers on the trips and places you select, the tiles requested correspond
    to the areas you view, at the resolution of a map tile (the most detailed
    tiles cover roughly 1–2.5 km; closer zoom levels reuse those tiles).
  - OpenFreeMap delivers its tiles through **Cloudflare**'s content delivery
    network, so requests pass through Cloudflare under
    [Cloudflare's privacy policy](https://www.cloudflare.com/privacypolicy/).
  - According to [OpenFreeMap's privacy policy](https://openfreemap.org/privacy/):
    its regular **access logs are anonymized and do not contain IP
    addresses**; **error logs may include the IP address and the requested URL**
    and, like all its server logs, are deleted automatically after **7 days**;
    when abuse or an attack is detected, **IP logging may be enabled
    temporarily**, with those logs deleted once the issue is resolved or after
    at most **30 days**. OpenFreeMap states that it uses no cookies or tracking
    technologies and has no user accounts. Please refer to its policy for the
    current details.
  - Map tiles already viewed may be cached on your device. Without an internet
    connection, import, filtering and export still work; the map shows only
    tiles that are already cached.
- **Opening a place in Google Maps.** If you tap the option to open a visited
  place in Google Maps, the app opens a Google Maps link containing that
  place's coordinates (and Google's place ID, if the Timeline has one). The
  link is handled by the Google Maps app or your browser, so **those
  coordinates are sent to Google** under Google's
  [privacy policy](https://policies.google.com/privacy). Nothing is sent
  unless you tap it, and only for that one place.
- **Feedback emails.** If you use the app's feedback option, the app prepares
  an email in your own mail app, addressed to the developer. Nothing is sent
  until you send it yourself, and you can read and edit everything first. Besides
  what you write, the email can include:
  - the app version and build number, and the platform (Android or iOS);
  - the device model (for example `iPhone17,2` or `Pixel 7`), the Android or
    iOS version, and the device's language/region setting;
  - if a Timeline file is loaded: its format and the number of points in it
    (not the points themselves).

  On iOS, a feature request carries only the app version; the device details
  are added to problem reports and can be switched off before writing the
  email. On Android, the details are shown in an editable field in the
  feedback dialog, and you can also choose to file the feedback as a public
  GitHub issue in your browser instead, under
  [GitHub's privacy statement](https://docs.github.com/site-policy/privacy-policies/github-general-privacy-statement).
  The developer receives your email address (or GitHub username) as the
  sender and uses the message only to reply to you and to fix problems or plan
  features.
- **Trip videos.** A video of your trips is drawn and encoded on your device.
  It is saved or shared only when you choose to. On iPhone and iPad the world
  map it needs is part of the app, so nothing is downloaded for it.
- **Google Play (Android only).** Tips and the trip video extras are bought
  through Google Play Billing, and the app asks Google Play whether a newer
  version is available. On Android the trip video needs a world map, which Google Play
  downloads once when you tap Download; it is the same file for everyone and
  says nothing about where you have been. All of this goes through the Google
  Play app on your device under Google's own
  [privacy policy](https://policies.google.com/privacy); the app receives only
  whether a purchase went through, whether an update exists and the map
  itself, and no Timeline data is part of any of these requests.

## What the app does NOT do

- No analytics
- No telemetry
- No advertising or advertising IDs
- No user accounts
- No tracking, and no selling or sharing of data with data brokers
- No location tracking (the app reads your existing Timeline; it does not
  read your device's current location or collect new location data)
- No crash reporting beyond what you may have enabled at the OS level
  (crash reports Apple or Google share with developers only if you opted in
  to that in your device settings)
- No uploading of your Timeline files to the developer or anyone else

The third-party services above (OpenFreeMap, Cloudflare, Google) may log the
requests they receive as described in their own policies; the developer has
no access to those logs.

## Permissions

- **Internet** — used to fetch map tiles from `tiles.openfreemap.org` (and,
  on Android, by the Google Play services above).
- **Foreground service, wake lock, start at boot** (Android only) — brought by
  Google Play's download library, to finish unpacking the trip video's map.

On iPhone and iPad, if you choose to save a map picture or a trip video to
Photos, iOS asks once whether the app may add photos to your library (add only: the app
cannot see your photos).

Other than that, the app does not request location, storage, contacts,
camera, microphone, or any other permission. File picking uses the system file
picker (Android's Storage Access Framework, the Files app on iOS), which
doesn't require app-side permissions because the user explicitly grants
per-file access.

## Open source

The source code is available at
[github.com/NikkittaP/timeline-exporter](https://github.com/NikkittaP/timeline-exporter).
You can verify any of the above claims by reading it.

## Contact

For questions about this policy or the app's behavior, contact
**nikitapetrovapps@gmail.com**.

## Changes

If this policy ever changes, the new version will be published in the same
location with an updated "Last updated" date. The repository's git history
records the diff.
