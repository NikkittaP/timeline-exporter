#!/usr/bin/env bash
# Raw App Store screenshots from one simulator, every language.
#
#   tools/ios/store_screenshots.sh iphone|ipad|iphone-small [LOCALES] [SCENES]
#
# LOCALES  comma list of tools/store_shots locales (en-US,ru-RU,...); empty = all
# SCENES   comma list of ScreenshotMode scenes (map,days,...); empty = all
# SHARD    environment, optional "i/n": take every n-th locale from the i-th
#          (1-based), so n runners share the languages
# ORIENTATION  environment, optional: empty is the store set, the iPhone upright
#          and the iPad turned (its landscape layout, the map beside the lists,
#          is what the iPad set shows), in <locale>/<kind>. "portrait" or
#          "landscape" is a layout check the other way, written to
#          <locale>/<kind>-<orientation>, apart from the store set
# APPEARANCE  environment, optional "dark": the simulator in dark mode, to
#          check the dark theme; writes to <locale>/<kind>[-landscape]-dark
#
# One xcodebuild test run takes every language: a run per language spent
# about a minute and a half each on start-up and the result bundle.
#
# The app is built before the simulator boots, and the test waits until the
# simulator has come to rest: a first boot keeps the machine busy for some ten
# minutes (promo_takes.sh). On the image xcode-27 of 2026-12-16 it never rests
# (https://github.com/actions/runner-images/issues/15553; run 30 was cut off
# after 150 minutes in three of four jobs), so the workflow uses macos-26.
#
# BUILD_LIMIT, BOOT_LIMIT, TOTAL_LIMIT  environment: seconds the build, one boot
# and the whole script may take. TOTAL_LIMIT ends the test before the workflow
# ends the step, so that the reason is told and the shots so far are uploaded.
#
# Needs the generated ios/TimelineExporter.xcodeproj (xcodegen) and
# Shared.xcframework. Writes fastlane/screenshots_raw/<locale>/<kind>/<name>.png,
# which `node tools/store_shots/render.mjs --platform ios` frames. Run from the
# repository root, on macOS. Failures are annotated for GitHub Actions.
set -euo pipefail

kind="${1:?usage: store_screenshots.sh iphone|ipad|iphone-small [LOCALES] [SCENES]}"
locales="${2:-}"
scenes="${3:-}"
root="$(pwd)"
config="$root/tools/store_shots/config.json"
logs="${LOGS:-$root/build/ios/logs}"
mkdir -p "$logs"
appearance="${APPEARANCE:-light}"
[[ "$appearance" == light || "$appearance" == dark ]] || { echo "APPEARANCE must be light or dark, got '$appearance'"; exit 1; }
fail() {
  echo "::error title=Screenshots ($kind)::$1"
  exit 1
}
total="${TOTAL_LIMIT:-7200}"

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
  local load memory
  load="$(uptime | sed 's/.*load average[s]*: *//')" || true
  memory="$(memory_pressure 2>/dev/null | tail -n 1 | grep -oE '[0-9]+%')" || true
  echo "::notice title=Screenshots ($kind)::$1 after $SECONDS s: load $load; memory free ${memory:-?}" >&2
}

case "${ORIENTATION:-}" in
  "")
    shots="$kind"
    [[ "$kind" == ipad ]] && turn=landscape || turn=""
    ;;
  portrait | landscape)
    shots="$kind-$ORIENTATION"
    [[ "$ORIENTATION" == landscape ]] && turn=landscape || turn=""
    ;;
  *) fail "ORIENTATION must be empty, portrait or landscape, got '$ORIENTATION'" ;;
esac
# Dark shots check the dark theme; like the layout checks, they are kept apart from the store set.
[[ "$appearance" == dark ]] && shots="$shots-dark"
# The status bar every store screenshot shows. The iPad's carries the date as
# well: an ISO time sets both, the last day of the demo history (a plain "9:41"
# left the runner's own date there).
clocks=("9:41")
# Xcode 27.1 took "...T09:41:00.000Z" and drew "Sat Jul 1": the iPad's date is
# read back from a screenshot (tools/ios/status_bar_text.swift) and the next
# spelling tried until the bar says what the date is.
expect_date=""
if [[ "$kind" == ipad ]]; then
  clocks=("2026-07-01T09:41:00+00:00" "2026-07-01T09:41:00" "2026-07-01T09:41:00.000+00:00"
    "2026-07-01T09:41:00+0000" "2026-07-01 09:41:00 +0000" "2026-07-01T09:41:00.000Z" "9:41")
  expect_date="$(python3 -c 'import datetime; print(datetime.date(2026, 7, 1).strftime("%a %b %-d"))')"
fi

[[ -f "$config" ]] || fail "run from the repository root ($config not found)"
[[ -d ios/TimelineExporter.xcodeproj ]] || fail "ios/TimelineExporter.xcodeproj is missing: run xcodegen first"

if [[ -z "$locales" ]]; then
  locales="$(python3 -c 'import json,sys; print(",".join(json.load(open(sys.argv[1]))["locales"]))' "$config")"
fi
if [[ -n "${SHARD:-}" ]]; then
  locales="$(python3 -c '
import sys
i, n = (int(x) for x in sys.argv[2].split("/"))
print(",".join(sys.argv[1].split(",")[i - 1::n]))' "$locales" "$SHARD")" || fail "SHARD must be i/n, got '$SHARD'"
  [[ -n "$locales" ]] || { echo "Shard $SHARD has no locales"; exit 0; }
fi
# locale=language pairs for the test, e.g. en-US=en,zh-CN=zh-Hans.
pairs="$(python3 -c '
import json, sys
ios = json.load(open(sys.argv[1]))["ios"]["locales"]
missing = [l for l in sys.argv[2].split(",") if l not in ios]
if missing:
    sys.exit("no ios.locales entry for " + ", ".join(missing))
print(",".join(l + "=" + ios[l]["language"] for l in sys.argv[2].split(",")))' "$config" "$locales")"   || fail "config.json lacks ios.locales entries for some of: $locales"
echo "Locales: $locales"

# --- the simulator: a fresh one, so no earlier run's state leaks in.
sdk="$(xcrun --sdk iphonesimulator --show-sdk-version)"
pick="$(xcrun simctl list -j | python3 tools/ios/screenshot_device.py "$kind" "$sdk")" \
  || fail "no simulator for $kind on iOS $sdk (tools/ios/screenshot_device.py)"
read -r devtype runtime <<< "$pick"
name="Store screenshots $kind"
xcrun simctl list devices -j | python3 -c '
import json, sys
for devs in json.load(sys.stdin)["devices"].values():
    for d in devs:
        if d["name"] == sys.argv[1]:
            print(d["udid"])' "$name" | while read -r old; do xcrun simctl delete "$old" || true; done
udid="$(xcrun simctl create "$name" "$devtype" "$runtime")" || fail "simctl create $devtype $runtime failed"
echo "Simulator: $udid ($devtype, $runtime)"
trap 'xcrun simctl shutdown "$udid" >/dev/null 2>&1 || true; xcrun simctl delete "$udid" >/dev/null 2>&1 || true' EXIT

# Each step says what failed: the logs need a sign-in, the annotation does not.
boot_simulator() {
  local out
  out="$(xcrun simctl boot "$udid" 2>&1)" || { echo "boot: $out"; return 1; }
  out="$(within "${BOOT_LIMIT:-480}" xcrun simctl bootstatus "$udid" -b 2>&1 >/dev/null)" || { echo "bootstatus: $out"; return 1; }
  vitals booted
  # Up to 15 minutes; the promo footage was filmed well at a load of 13.
  local i
  for ((i = 0; i < 90; i++)); do
    sysctl -n vm.loadavg 2>/dev/null | awk '{ exit !($2 > 13) }' || break
    sleep "${SETTLE_PAUSE:-10}"
  done
  vitals settled
  out="$(xcrun simctl ui "$udid" appearance "$appearance" 2>&1)" || { echo "appearance: $out"; return 1; }
  # Discharging, not "charged": a charged battery is drawn green with a bolt.
  # simctl knows only charging, charged and discharging.
  local bar=(--dataNetwork wifi --wifiMode active --wifiBars 3 --cellularMode active --cellularBars 4
    --batteryState discharging --batteryLevel 100)
  # Xcode 27.1 refused "...T09:41:00Z" (EINVAL); the spellings are tried in
  # turn, and the first one taken is reported. Plain "9:41" leaves the date.
  local tried=() time fallback="" seen
  for time in "${clocks[@]}"; do
    if ! out="$(xcrun simctl status_bar "$udid" override --time "$time" "${bar[@]}" 2>&1)"; then
      tried+=("'$time' (refused)")
      continue
    fi
    [[ -z "$expect_date" ]] && return 0
    [[ -z "$fallback" ]] && fallback="$time"
    sleep 3
    seen="$(bar_text)"
    if grep -qF "$expect_date" <<< "$seen"; then
      ((${#tried[@]})) &&
        echo "::notice title=Screenshots ($kind)::status bar: '$time' shows $expect_date; before it ${tried[*]}" >&2
      return 0
    fi
    tried+=("'$time' (drew: $(tr '\n' ' ' <<< "$seen" | cut -c1-60))")
  done
  if [[ -n "$fallback" ]]; then
    xcrun simctl status_bar "$udid" override --time "$fallback" "${bar[@]}" >/dev/null 2>&1 || true
    echo "::warning title=Screenshots ($kind)::status bar never showed '$expect_date': ${tried[*]}; '$fallback' used" >&2
    return 0
  fi
  echo "status_bar: $out"
  return 1
}

# The status bar's text as the simulator draws it, read from a screenshot.
bar_text() {
  local shot="$logs/status-bar-$kind.png"
  xcrun simctl io "$udid" screenshot "$shot" >/dev/null 2>&1 || return 0
  xcrun swift "$root/tools/ios/status_bar_text.swift" "$shot" 2>/dev/null || true
}
# The image can also lose a simulator just after it booted: bootstatus said it
# was up and the next simctl call found it "Shutdown" (run 27, iPhone 1/2).
# Down, a pause for CoreSimulatorService, and a fresh boot.
boot_retrying() {
  local i why=""
  for i in 1 2 3; do
    why="$(boot_simulator)" && return 0
    echo "::warning title=Screenshots ($kind)::boot $i of 3 failed: $(echo "$why" | tr '\n' ' ' | cut -c1-200)" >&2
    xcrun simctl shutdown "$udid" >/dev/null 2>&1 || true
    sleep 30
  done
  echo "$why"
  return 1
}

# --- build once, before the simulator boots: beside a first boot it hardly moves.
derived="$root/build/ios/screens-$kind"
log="$logs/screens-build-$kind.log"
build() {
  cd ios && exec xcodebuild build-for-testing -project TimelineExporter.xcodeproj -scheme StoreScreenshots \
    -configuration Debug -destination "platform=iOS Simulator,id=$udid" -derivedDataPath "$derived" \
    CODE_SIGNING_ALLOWED=NO
}
status=0
within "${BUILD_LIMIT:-1500}" build > "$log" 2>&1 || status=$?
if ((status)); then
  vitals "build failed"
  grep -E "error:|\*\* " "$log" | head -n 40 || true
  tail -n 30 "$log"
  ((status == 124)) && fail "the build was not done in time, see $(basename "$log")"
  fail "build-for-testing failed, see $(basename "$log")"
fi
vitals built
why="$(boot_retrying)" || fail "the simulator $udid did not boot: $(echo "$why" | tr '\n' ' ' | cut -c1-300)"

# --- run once: every language in one test.
IFS=',' read -r -a list <<< "$locales"
for locale in "${list[@]}"; do
  rm -rf "$root/fastlane/screenshots_raw/$locale/$shots"
done
rm -rf "$root/fastlane/screenshots_raw/_failed"
suffix="${SHARD:+-${SHARD/\//of}}"
log="$logs/screens-$kind$suffix.log"
bundle="$root/build/ios/screens-$kind$suffix.xcresult"
taken() {
  { find "$root/fastlane/screenshots_raw" -path "*/$shots/*.png" 2>/dev/null || true; } | wc -l | tr -d ' '
}
# A failed run is not the end of the shard. The test writes only good shots to
# the set (failed ones go to _failed/), so a rerun with SCREENSHOT_RESUME takes
# just the missing ones. What it covers:
#  - the macOS image can lose the simulator before the test runner is installed
#    (SimLaunchHost crashes, "Mach error -308 - (ipc/mig) server died");
#  - XCTest stops the whole test when the app stops answering accessibility
#    queries ("Failed to get matching snapshot: Timed out while evaluating UI
#    query", run 27 iPad 1/2: two of nine languages done, the rest lost);
#  - a scene that failed both its tries in the test.
# A rerun that adds no shot ends it: the same scenes fail every time, and
# taking them again only costs time.
runs=4
resume=""
run_test() {
  cd ios && export TEST_RUNNER_SCREENSHOT_DIR="$root/fastlane/screenshots_raw" TEST_RUNNER_SCREENSHOT_KIND="$shots" \
    TEST_RUNNER_SCREENSHOT_ORIENTATION="$turn" TEST_RUNNER_SCREENSHOT_RESUME="$resume" \
    TEST_RUNNER_SCREENSHOT_LOCALES="$pairs" TEST_RUNNER_SCREENSHOT_SCENES="$scenes" &&
    exec xcodebuild test-without-building -project TimelineExporter.xcodeproj -scheme StoreScreenshots \
      -destination "platform=iOS Simulator,id=$udid" -derivedDataPath "$derived" \
      -only-testing:TimelineExporterUITests/StoreScreenshots \
      -resultBundlePath "$bundle"
}
before=0
for ((run = 1; ; run++)); do
  status=0
  left=$((total - SECONDS))
  ((left > 0)) || left=1
  within "$left" run_test > "$log" 2>&1 || status=$?
  ((status)) || break
  ((status != 124)) || break
  ((run < runs)) || break
  now="$(taken)"
  if grep -q "Failed to install or launch the test runner" "$log"; then
    reason="the test runner could not be installed, the simulator went down"
  elif ((now > before)); then
    reason="$((now - before)) shot(s) taken, then it failed; taking the missing ones again"
  else
    break
  fi
  before="$now"
  echo "::warning title=Screenshots ($kind)::run $run of $runs: $reason"
  # Kept for the logs artifact, and xcodebuild refuses an existing bundle path.
  mv "$log" "${log%.log}-run$run.log"
  mv "$bundle" "${bundle%.xcresult}-run$run.xcresult" 2>/dev/null || true
  xcrun simctl shutdown "$udid" >/dev/null 2>&1 || true
  # CoreSimulatorService needs about 20 s to reconnect to a new SimLaunchHost.
  sleep 30
  why="$(boot_retrying)" ||
    fail "the simulator $udid did not boot again after run $run: $(echo "$why" | tr '\n' ' ' | cut -c1-300)"
  resume=1
done

counts=()
most=0
for locale in "${list[@]}"; do
  # A run that died early leaves folders missing, and pipefail must not stop
  # the script here: the reason is reported below.
  n="$({ find "$root/fastlane/screenshots_raw/$locale/$shots" -name '*.png' 2>/dev/null || true; } | wc -l | tr -d ' ')"
  echo "== $locale: $n shot(s)"
  counts+=("$locale=$n")
  if ((n > most)); then most="$n"; fi
done
# Counted, not read from the log: that is the last run's alone, and it named
# one language when four were short of shots.
short=""
for pair in ${counts[@]+"${counts[@]}"}; do
  ((${pair##*=} == most)) || short+="${pair%=*} (${pair##*=} of $most) "
done
[[ -z "$short" ]] || echo "::warning title=Screenshots ($kind)::short of shots: $short"
count="$(taken)"
echo "$count raw $shots screenshot(s)"
vitals "$count shot(s) taken"

if ((status)); then
  # The test's messages read "[de-DE] 03_map_fullscreen: the map never appeared".
  # The "[locale]" part first: the same line starts with "...swift:104: error:",
  # which one alternation matched instead, and the annotation named no locale.
  errors="$({
    grep -oE "failed - \[[^]]+\] .*" "$log" | sed 's/^failed - //'
    grep -E "error: " "$log" | grep -v "failed - \[" | grep -oE "error: .*"
  } | sort -u || true)"
  echo "$errors" | head -n 40
  # No "[locale]" line at all is the case to explain: the test runner crashed.
  { echo "$errors" | grep -E '^\[' || true; } | head -n 20 | while read -r line; do
    echo "::warning title=Screenshots ($kind)::$line"
  done
  bad="$(echo "$errors" | grep -oE '^\[[^]]+\]' | tr -d '[]' | sort -u | tr '\n' ' ' || true)"
  tail -n 15 "$log"
  ((status == 124)) && fail "out of time after $SECONDS s with $count shot(s) taken, see $(basename "$log")"
  fail "the capture failed${bad:+ for: $bad}(see $(basename "$log"))"
fi
