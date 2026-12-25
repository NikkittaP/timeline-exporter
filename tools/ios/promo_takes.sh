#!/usr/bin/env bash
# Footage for the App Store preview from an iPhone simulator, in English.
#
#   tools/ios/promo_takes.sh screen                  the app in use:
#       screen.mp4   the screen, recorded during TimelineExporterUITests/PromoTakes
#       marks.txt    "<seconds into screen.mp4> <name>" for each take
#   tools/ios/promo_takes.sh night|poster|passport   the trip video:
#       film-<style>.mp4   its first seconds, written by the app's recorder
#                          (TimelineExporterTests/PromoFilms)
#
# Into build/ios/promo. One thing per run, each on a runner of its own: a
# simulator draws and encodes on the processor, and all of it in one go did
# not end within 90 minutes (run 1, 2026-12-24).
#
# Needs the generated ios/TimelineExporter.xcodeproj (xcodegen) and
# Shared.xcframework, as store_screenshots.sh does. Run from the repository
# root, on macOS. tools/promo_video/build.py cuts the clip out of it.
#
# TEST_LIMIT  environment: seconds one try of the test may take.
set -euo pipefail

take="${1:-}"
# As far as tools/promo_video/build.py cuts, and a little more; 30 a second.
case "$take" in
  screen) scheme=StoreScreenshots; test=TimelineExporterUITests/PromoTakes; frames=0 limit=900 ;;
  night) scheme=TimelineExporter; test=TimelineExporterTests/PromoFilms; frames=375 limit=3000 ;;
  poster | passport) scheme=TimelineExporter; test=TimelineExporterTests/PromoFilms; frames=300 limit=3000 ;;
  *) echo "usage: $0 screen|night|poster|passport"; exit 2 ;;
esac
limit="${TEST_LIMIT:-$limit}"

root="$(pwd)"
out="$root/build/ios/promo"
logs="${LOGS:-$root/build/ios/logs}"
talk="$root/build/ios/promo-talk"
rm -rf "$out" "$talk"
mkdir -p "$out" "$logs" "$talk"
fail() {
  echo "::error title=Promo $take::$1"
  exit 1
}
[[ -d ios/TimelineExporter.xcodeproj ]] || fail "ios/TimelineExporter.xcodeproj is missing: run xcodegen first"

# Waits up to $2 seconds for process $1 to end.
ends() {
  local i
  for ((i = 0; i < $2; i++)); do
    kill -0 "$1" 2>/dev/null || return 0
    sleep 1
  done
  ! kill -0 "$1" 2>/dev/null
}

recorder=""
start_recording() {
  # A shell script's background process ignores SIGINT, the one signal that
  # makes simctl finish the file, so it is given back first.
  python3 -c 'import os, signal, sys; signal.signal(signal.SIGINT, signal.SIG_DFL); os.execvp(sys.argv[1], sys.argv[1:])' \
    xcrun simctl io "$udid" recordVideo --codec=h264 --force "$out/screen.mp4" 2> "$talk/recorder.log" &
  recorder=$!
  local _
  for _ in $(seq 1 300); do
    # Said once frames are being written.
    if grep -qi "recording started" "$talk/recorder.log"; then
      started="$(python3 -c 'import time; print(time.time())')"
      return 0
    fi
    sleep 0.1
  done
  fail "the screen recording did not start: $(tr '\n' ' ' < "$talk/recorder.log" | cut -c1-200)"
}
stop_recording() {
  [[ -n "$recorder" ]] || return 0
  kill -INT "$recorder" 2>/dev/null || true
  if ! ends "$recorder" 60; then
    echo "::warning title=Promo $take::the screen recorder did not stop when asked; screen.mp4 may be unreadable"
    kill -KILL "$recorder" 2>/dev/null || true
  fi
  wait "$recorder" 2>/dev/null || true
  recorder=""
}

sdk="$(xcrun --sdk iphonesimulator --show-sdk-version)"
pick="$(xcrun simctl list -j | python3 tools/ios/screenshot_device.py iphone "$sdk")" || fail "no iPhone simulator for iOS $sdk"
read -r devtype runtime <<< "$pick"
udid="$(xcrun simctl create "Promo $take" "$devtype" "$runtime")" || fail "simctl create $devtype $runtime failed"
trap 'stop_recording; xcrun simctl shutdown "$udid" >/dev/null 2>&1 || true; xcrun simctl delete "$udid" >/dev/null 2>&1 || true' EXIT

# The image can lose a simulator just after it booted (store_screenshots.sh).
boot() {
  xcrun simctl boot "$udid" && xcrun simctl bootstatus "$udid" -b >/dev/null &&
    xcrun simctl ui "$udid" appearance light &&
    xcrun simctl status_bar "$udid" override --time "9:41" --dataNetwork wifi --wifiMode active --wifiBars 3 \
      --cellularMode active --cellularBars 4 --batteryState discharging --batteryLevel 100
}
boot_retrying() {
  local i
  for i in 1 2 3; do
    boot && return 0
    xcrun simctl shutdown "$udid" >/dev/null 2>&1 || true
    sleep 30
  done
  fail "the simulator did not boot"
}
boot_retrying

derived="$root/build/ios/promo-derived"
log="$logs/promo-$take-build.log"
echo "Building"
if ! (cd ios && xcodebuild build-for-testing -project TimelineExporter.xcodeproj -scheme "$scheme" \
    -configuration Debug -destination "platform=iOS Simulator,id=$udid" -derivedDataPath "$derived" \
    CODE_SIGNING_ALLOWED=NO) > "$log" 2>&1; then
  grep -E "error:|\*\* " "$log" | sort -u | head -n 20 | while read -r line; do echo "::warning title=Promo $take::$line"; done
  fail "build-for-testing failed, see $(basename "$log")"
fi
echo "Built after $SECONDS s"

# What the test tells while it runs, copied to the job's log.
told=0
tell() {
  local file="$talk/progress.txt" n
  [[ "$take" == screen ]] && file="$talk/marks.txt"
  [[ -e "$file" ]] || return 0
  n="$(wc -l < "$file" | tr -d ' ')"
  ((n > told)) || return 0
  sed -n "$((told + 1)),${n}p" "$file"
  told="$n"
}
last_word() {
  cat "$talk/progress.txt" "$talk/marks.txt" 2>/dev/null | tail -n 1 || true
}

# One try: 0 passed, 124 out of time, anything else failed.
try_test() {
  local begun=$SECONDS status=0 pid
  rm -f "$talk/progress.txt" "$talk/marks.txt"
  told=0
  log="$logs/promo-$take-test-$1.log"
  [[ "$take" == screen ]] && start_recording
  (cd ios && export TEST_RUNNER_PROMO_DIR="$talk" TEST_RUNNER_PROMO_LOOK="$take" TEST_RUNNER_PROMO_FRAMES="$frames" &&
    exec xcodebuild test-without-building -project TimelineExporter.xcodeproj -scheme "$scheme" \
      -destination "platform=iOS Simulator,id=$udid" -derivedDataPath "$derived" \
      -only-testing:"$test" -resultBundlePath "$root/build/ios/promo-$take-$1.xcresult") > "$log" 2>&1 &
  pid=$!
  while kill -0 "$pid" 2>/dev/null; do
    tell
    if ((SECONDS - begun > limit)); then
      kill -TERM "$pid" 2>/dev/null || true
      ends "$pid" 20 || kill -KILL "$pid" 2>/dev/null || true
      status=124
      break
    fi
    sleep 2
  done
  if ((status)); then wait "$pid" 2>/dev/null || true; else wait "$pid" || status=$?; fi
  stop_recording
  tell
  return "$status"
}

status=0
try_test 1 || status=$?
if ((status)) && ((status != 124)); then
  echo "::warning title=Promo $take::try 1 failed after: $(last_word). Once more"
  [[ -e "$out/screen.mp4" ]] && mv "$out/screen.mp4" "$logs/screen-try-1.mp4"
  xcrun simctl shutdown "$udid" >/dev/null 2>&1 || true
  sleep "${PAUSE:-30}"
  boot_retrying
  status=0
  try_test 2 || status=$?
fi

if [[ "$take" == screen ]]; then
  if [[ -e "$talk/marks.txt" ]]; then
    python3 - "$talk/marks.txt" "$started" > "$out/marks.txt" <<'PY'
import sys
for line in open(sys.argv[1]):
    at, name = line.split(maxsplit=1)
    print(f"{float(at) - float(sys.argv[2]):.3f} {name.strip()}")
PY
  fi
elif [[ -e "$talk/film-$take.mp4" ]] && ((status == 0)); then
  cp "$talk/film-$take.mp4" "$out/"
fi
ls -l "$out"
if ((status)); then
  { grep -oE "failed - .*|error: .*" "$log" || true; } | sort -u | head -n 8 | while read -r line; do echo "::warning title=Promo $take::$line"; done
  tail -n 15 "$log"
  ((status == 124)) && fail "out of time after $limit s; last: $(last_word)"
  fail "failed, see $(basename "$log"); last: $(last_word)"
fi
echo "::notice title=Promo $take::done after $SECONDS s; last: $(last_word)"
