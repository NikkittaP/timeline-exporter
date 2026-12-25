#!/usr/bin/env bash
# Footage for the App Store previews from a simulator, in English.
#
#   tools/ios/promo_takes.sh screen|ipad             the app in use, on an iPhone
#                                                    or on an iPad on its side:
#       <take>.mp4        the screen, recorded during TimelineExporterUITests/PromoTakes
#       <take>-marks.txt  "<seconds> <name>" for each take. Only roughly where it
#                         is: the recorder drops time, up to 8 s in run 6
#   tools/ios/promo_takes.sh night|poster|passport   the trip video:
#       film-<style>.mp4   its first seconds, written by the app's recorder
#                          (TimelineExporterTests/PromoFilms)
#
# Into build/ios/promo. One thing per run, each on a runner of its own.
#
# The app is built before the simulator boots, as in ios.yml. Beside a
# simulator on its first boot the build hardly moves.
#
# On the image xcode-27 of 2026-12-16 a booted simulator does not come to rest
# (load 400 to 750, runs 1 to 5 failed of it;
# https://github.com/actions/runner-images/issues/15553). So the workflow films
# on macos-26, where it does after some ten minutes.
#
# Needs the generated ios/TimelineExporter.xcodeproj (xcodegen) and
# Shared.xcframework, as store_screenshots.sh does. Run from the repository
# root, on macOS. tools/promo_video/build.py cuts the clip out of it.
#
# TEST_LIMIT, BUILD_LIMIT, BOOT_LIMIT  environment: seconds one try may take.
set -euo pipefail

take="${1:-}"
# As far as tools/promo_video/build.py cuts, and a little more; 30 a second.
case "$take" in
  screen | ipad) scheme=StoreScreenshots; test=TimelineExporterUITests/PromoTakes; frames=0 limit=1200 ;;
  night) scheme=TimelineExporter; test=TimelineExporterTests/PromoFilms; frames=375 limit=2700 ;;
  poster | passport) scheme=TimelineExporter; test=TimelineExporterTests/PromoFilms; frames=300 limit=2700 ;;
  *) echo "usage: $0 screen|ipad|night|poster|passport"; exit 2 ;;
esac
limit="${TEST_LIMIT:-$limit}"
# frames=0 is a take of the screen; the films are written by the app.
filming=""
((frames)) || filming=1
device=iphone clocks=("9:41")
if [[ "$take" == ipad ]]; then
  device=ipad
  # The iPad's bar shows a date too; which spelling simctl takes depends on the
  # Xcode (store_screenshots.sh). Plain "9:41" leaves the runner's own date.
  clocks=("2026-07-01T09:41:00.000Z" "2026-07-01T09:41:00+00:00" "2026-07-01T09:41:00" "9:41")
fi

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

# Runs "$2..." for at most $1 seconds; 124 when that was not enough.
within() {
  local most="$1" pid
  shift
  "$@" &
  pid=$!
  if ends "$pid" "$most"; then
    wait "$pid"
    return
  fi
  kill -TERM "$pid" 2>/dev/null || true
  ends "$pid" 20 || kill -KILL "$pid" 2>/dev/null || true
  wait "$pid" 2>/dev/null || true
  return 124
}
# How the machine is doing, as an annotation: those can be read without a
# sign-in, and also when the job is cut off later.
vitals() {
  local load memory swap busy
  load="$(uptime | sed 's/.*load average[s]*: *//')" || true
  memory="$(memory_pressure 2>/dev/null | tail -n 1 | grep -oE '[0-9]+%')" || true
  swap="$(sysctl -n vm.swapusage 2>/dev/null | grep -oE 'used = [^ ]+')" || true
  busy="$(ps -A -r -o pcpu= -o rss= -o comm= 2>/dev/null | head -n 6 | awk '{ n = split($0, a, "/"); printf "%s%% %d MB %s; ", $1, $2 / 1024, n > 1 ? a[n] : $3 }')" || true
  echo "::notice title=Promo $take::$1 after $SECONDS s: load $load; memory free ${memory:-?}; swap ${swap:-?}; $busy"
}

recorder=""
start_recording() {
  # A shell script's background process ignores SIGINT, the one signal that
  # makes simctl finish the file, so it is given back first.
  python3 -c 'import os, signal, sys; signal.signal(signal.SIGINT, signal.SIG_DFL); os.execvp(sys.argv[1], sys.argv[1:])' \
    xcrun simctl io "$udid" recordVideo --codec=h264 --force "$out/$take.mp4" 2> "$talk/recorder.log" &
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
    echo "::warning title=Promo $take::the screen recorder did not stop when asked; $take.mp4 may be unreadable"
    kill -KILL "$recorder" 2>/dev/null || true
  fi
  wait "$recorder" 2>/dev/null || true
  recorder=""
}

sdk="$(xcrun --sdk iphonesimulator --show-sdk-version)"
pick="$(xcrun simctl list -j | python3 tools/ios/screenshot_device.py "$device" "$sdk")" || fail "no $device simulator for iOS $sdk"
read -r devtype runtime <<< "$pick"
udid="$(xcrun simctl create "Promo $take" "$devtype" "$runtime")" || fail "simctl create $devtype $runtime failed"
trap 'stop_recording; xcrun simctl shutdown "$udid" >/dev/null 2>&1 || true; xcrun simctl delete "$udid" >/dev/null 2>&1 || true' EXIT
echo "Simulator: $devtype, $runtime"

derived="$root/build/ios/promo-derived"
log="$logs/promo-$take-build.log"
build() {
  cd ios && exec xcodebuild build-for-testing -project TimelineExporter.xcodeproj -scheme "$scheme" \
    -configuration Debug -destination "platform=iOS Simulator,id=$udid" -derivedDataPath "$derived" \
    CODE_SIGNING_ALLOWED=NO
}
vitals "building"
status=0
within "${BUILD_LIMIT:-1500}" build > "$log" 2>&1 || status=$?
if ((status)); then
  vitals "build failed"
  { grep -E "error:|\*\* " "$log" || true; } | sort -u | head -n 5 | while read -r line; do echo "::warning title=Promo $take::$line"; done
  ((status == 124)) && fail "the build was not done in time, see $(basename "$log")"
  fail "build-for-testing failed, see $(basename "$log")"
fi
vitals built

status_bar() {
  local time
  for time in "${clocks[@]}"; do
    xcrun simctl status_bar "$udid" override --time "$time" --dataNetwork wifi --wifiMode active --wifiBars 3 \
      --cellularMode active --cellularBars 4 --batteryState discharging --batteryLevel 100 && return 0
  done
  return 1
}
# The image can lose a simulator just after it booted (store_screenshots.sh).
boot() {
  xcrun simctl boot "$udid" && within "${BOOT_LIMIT:-480}" xcrun simctl bootstatus "$udid" -b >/dev/null &&
    xcrun simctl ui "$udid" appearance light && status_bar
}
boot_retrying() {
  local i
  for i in 1 2 3; do
    boot && return 0
    xcrun simctl shutdown "$udid" >/dev/null 2>&1 || true
    sleep "${PAUSE:-30}"
  done
  fail "the simulator did not boot"
}
boot_retrying
vitals booted
# A first boot goes on working for some ten minutes after it says it is done.
# Run 5 filmed the screen well at a load of 13.
for ((i = 0; i < 90; i++)); do
  sysctl -n vm.loadavg 2>/dev/null | awk '{ exit !($2 > 13) }' || break
  sleep 10
done
vitals settled

# What the test tells while it runs, copied to the job's log.
told=0
tell() {
  local file="$talk/progress.txt" n
  [[ -n "$filming" ]] && file="$talk/marks.txt"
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
  # The workflow's step ends at 72 minutes; a failure has to be told before that.
  ((limit > 4000 - SECONDS)) && limit=$((4000 - SECONDS))
  rm -f "$talk/progress.txt" "$talk/marks.txt"
  told=0
  log="$logs/promo-$take-test-$1.log"
  [[ -n "$filming" ]] && start_recording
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
  [[ -e "$out/$take.mp4" && -n "$filming" ]] && mv "$out/$take.mp4" "$logs/$take-try-1.mp4"
  xcrun simctl shutdown "$udid" >/dev/null 2>&1 || true
  sleep "${PAUSE:-30}"
  boot_retrying
  status=0
  try_test 2 || status=$?
fi

if [[ -n "$filming" ]]; then
  if [[ -e "$talk/marks.txt" ]]; then
    python3 - "$talk/marks.txt" "$started" > "$out/$take-marks.txt" <<'PY'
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
  vitals failed
  { grep -oE "failed - .*|error: .*" "$log" || true; } | sort -u | head -n 8 | while read -r line; do echo "::warning title=Promo $take::$line"; done
  tail -n 15 "$log"
  ((status == 124)) && fail "out of time after $limit s; last: $(last_word)"
  fail "failed, see $(basename "$log"); last: $(last_word)"
fi
echo "::notice title=Promo $take::done after $SECONDS s; last: $(last_word)"
