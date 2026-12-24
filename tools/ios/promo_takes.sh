#!/usr/bin/env bash
# Footage for the App Store preview from an iPhone simulator, in English:
#   screen.mp4             the takes of ios/TimelineExporterUITests/PromoTakes
#   marks.txt              "<seconds into screen.mp4> <name>" for each of them
#   film-<style>.mp4       the trip video as the app saves it, in every style
#
#   tools/ios/promo_takes.sh [OUT_DIR]     (build/ios/promo by default)
#
# Needs the generated ios/TimelineExporter.xcodeproj (xcodegen) and
# Shared.xcframework, as store_screenshots.sh does. Run from the repository
# root, on macOS. tools/promo_video/build.py cuts the clip out of it.
set -euo pipefail

root="$(pwd)"
out="${1:-$root/build/ios/promo}"
logs="${LOGS:-$root/build/ios/logs}"
talk="$root/build/ios/promo-talk"
rm -rf "$out" "$talk"
mkdir -p "$out" "$logs" "$talk"
fail() {
  echo "::error title=Promo takes::$1"
  exit 1
}
[[ -d ios/TimelineExporter.xcodeproj ]] || fail "ios/TimelineExporter.xcodeproj is missing: run xcodegen first"

sdk="$(xcrun --sdk iphonesimulator --show-sdk-version)"
pick="$(xcrun simctl list -j | python3 tools/ios/screenshot_device.py iphone "$sdk")" || fail "no iPhone simulator for iOS $sdk"
read -r devtype runtime <<< "$pick"
udid="$(xcrun simctl create "Promo takes" "$devtype" "$runtime")" || fail "simctl create $devtype $runtime failed"
recorder=""
trap '[[ -n "$recorder" ]] && kill -INT "$recorder" 2>/dev/null; xcrun simctl shutdown "$udid" >/dev/null 2>&1; xcrun simctl delete "$udid" >/dev/null 2>&1 || true' EXIT

# The image can lose a simulator just after it booted (store_screenshots.sh).
boot() {
  xcrun simctl boot "$udid" && xcrun simctl bootstatus "$udid" -b >/dev/null &&
    xcrun simctl ui "$udid" appearance light &&
    xcrun simctl status_bar "$udid" override --time "9:41" --dataNetwork wifi --wifiMode active --wifiBars 3 \
      --cellularMode active --cellularBars 4 --batteryState discharging --batteryLevel 100
}
for i in 1 2 3; do
  boot && break
  ((i < 3)) || fail "the simulator did not boot"
  xcrun simctl shutdown "$udid" >/dev/null 2>&1 || true
  sleep 30
done

derived="$root/build/ios/promo-derived"
log="$logs/promo-build.log"
if ! (cd ios && xcodebuild build-for-testing -project TimelineExporter.xcodeproj -scheme StoreScreenshots \
    -configuration Debug -destination "platform=iOS Simulator,id=$udid" -derivedDataPath "$derived" \
    CODE_SIGNING_ALLOWED=NO) > "$log" 2>&1; then
  grep -E "error:|\*\* " "$log" | sort -u | head -n 20 | while read -r line; do echo "::warning title=Promo takes::$line"; done
  fail "build-for-testing failed, see $(basename "$log")"
fi
app="$(find "$derived/Build/Products" -maxdepth 2 -name '*.app' ! -name '*Runner.app' | head -n 1)"
[[ -n "$app" ]] || fail "the built app is not in $derived/Build/Products"
bundle="$(/usr/libexec/PlistBuddy -c 'Print :CFBundleIdentifier' "$app/Info.plist")"

# The recorder says "Recording started" once frames are being written.
xcrun simctl io "$udid" recordVideo --codec=h264 --force "$out/screen.mp4" 2> "$talk/recorder.log" &
recorder=$!
started=""
for _ in $(seq 1 100); do
  if grep -qi "recording started" "$talk/recorder.log"; then
    started="$(python3 -c 'import time; print(time.time())')"
    break
  fi
  sleep 0.1
done
[[ -n "$started" ]] || fail "the screen recording did not start: $(tr '\n' ' ' < "$talk/recorder.log" | cut -c1-200)"

log="$logs/promo-test.log"
(cd ios && TEST_RUNNER_PROMO_DIR="$talk" \
    xcodebuild test-without-building -project TimelineExporter.xcodeproj -scheme StoreScreenshots \
    -destination "platform=iOS Simulator,id=$udid" -derivedDataPath "$derived" \
    -only-testing:TimelineExporterUITests/PromoTakes \
    -resultBundlePath "$root/build/ios/promo.xcresult") > "$log" 2>&1 &
test=$!

# SIGINT makes simctl finish the file; anything else leaves it unreadable.
stop_recording() {
  [[ -n "$recorder" ]] || return 0
  kill -INT "$recorder" 2>/dev/null || true
  wait "$recorder" || true
  recorder=""
}
while kill -0 "$test" 2>/dev/null; do
  [[ -e "$talk/stop" ]] && stop_recording
  for flag in "$talk"/film-*; do
    [[ -e "$flag" ]] || continue
    style="$(basename "$flag")"
    data="$(xcrun simctl get_app_container "$udid" "$bundle" data)"
    film="$(find "$data/tmp" -name '*.mp4' -print0 2>/dev/null | xargs -0 ls -t 2>/dev/null | head -n 1 || true)"
    if [[ -n "$film" ]]; then
      cp "$film" "$out/$style.mp4"
    else
      echo "::warning title=Promo takes::$style: no mp4 in the app's temporary folder"
    fi
    rm -f "$flag"
  done
  sleep 1
done
status=0
wait "$test" || status=$?
stop_recording

[[ -e "$talk/marks.txt" ]] && python3 - "$talk/marks.txt" "$started" > "$out/marks.txt" <<'PY'
import sys
for line in open(sys.argv[1]):
    at, name = line.split(maxsplit=1)
    print(f"{float(at) - float(sys.argv[2]):.3f} {name.strip()}")
PY
ls -l "$out"
cat "$out/marks.txt" 2>/dev/null || true
if ((status)); then
  grep -oE "failed - .*|error: .*" "$log" | sort -u | head -n 20 | while read -r line; do echo "::warning title=Promo takes::$line"; done
  tail -n 15 "$log"
  fail "some takes failed (see $(basename "$log")); what was recorded is in the artifact"
fi
