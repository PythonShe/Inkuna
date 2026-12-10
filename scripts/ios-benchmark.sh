#!/usr/bin/env bash
#
# Runs the iOS shell benchmarks (apps/ios/Benchmarks) on one existing
# simulator and stores the results under apps/ios/benchmark-results/<label>/,
# the counterpart of scripts/android-benchmark.sh.
#
#   scripts/ios-benchmark.sh <label> [--seed] [--books DIR] [--only TEST]
#
#   --seed       reinstall the app (wiping its library), import every book in
#                the seed set and walk onboarding. Needed once per simulator.
#   --books DIR  the seed set. Default: pulled from the Android benchmark app
#                on the connected emulator (seeded by android-benchmark.sh
#                --seed), so both shells hold byte-identical libraries.
#   --only TEST  run one test, e.g. testStartupCold.
#
# The simulator is the first existing "iPhone 18 Pro Max", the counterpart
# of the Pixel 10 Pro XL emulator; set INKUNA_IOS_SIM to a UDID to pick
# another. The suite measures a Release build. Seeding installs a Debug
# build first, whose -inkuna.debugImportDocuments hook imports through the
# core; the Release build then installs over it and keeps the library.

set -euo pipefail

root=$(cd "$(dirname "$0")/.." && pwd)
ios="$root/apps/ios"
label=""
seed=0
books=""
only=""

while [[ $# -gt 0 ]]; do
  case "$1" in
    --seed) seed=1 ;;
    --books) books="$2"; shift ;;
    --only) only="$2"; shift ;;
    -*) echo "unknown option $1" >&2; exit 2 ;;
    *) label="$1" ;;
  esac
  shift
done
if [[ -z "$label" ]]; then
  echo "usage: $0 <label> [--seed] [--books DIR] [--only TEST]" >&2
  exit 2
fi

bundle="app.inkuna.ios"
sim="${INKUNA_IOS_SIM:-$(xcrun simctl list devices available -j | python3 -c '
import json, sys
devices = json.load(sys.stdin)["devices"]
print(next(d["udid"] for runtime in devices.values() for d in runtime if d["name"] == "iPhone 18 Pro Max"))
')}"
derived="${TMPDIR:-/tmp}/inkuna-ios-bench"
out="$ios/benchmark-results/$label"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

xcrun simctl boot "$sim" 2>/dev/null || true
xcrun simctl bootstatus "$sim" -b >/dev/null

(cd "$ios" && xcodegen generate -q)
build() {
  xcodebuild -project "$ios/Inkuna.xcodeproj" -destination "id=$sim" \
    -derivedDataPath "$derived" -quiet "$@"
}
build -scheme InkunaBenchmarks -configuration Release build-for-testing
xctestrun=$(find "$derived/Build/Products" -maxdepth 1 -name 'InkunaBenchmarks_*.xctestrun' | head -1)
test_run() {
  xcodebuild test-without-building -xctestrun "$xctestrun" -destination "id=$sim" "$@"
}

if [[ $seed == 1 ]]; then
  if [[ -z "$books" ]]; then
    books="$work/seed"
    mkdir -p "$books"
    adb exec-out run-as app.inkuna.android.benchmark tar -C files -cf - books | tar -xf - -C "$books"
    books="$books/books"
  fi
  build -scheme Inkuna -configuration Debug build
  xcrun simctl terminate "$sim" "$bundle" 2>/dev/null || true
  xcrun simctl uninstall "$sim" "$bundle" 2>/dev/null || true
  xcrun simctl install "$sim" "$derived/Build/Products/Debug-iphonesimulator/Inkuna.app"
  documents="$(xcrun simctl get_app_container "$sim" "$bundle" data)/Documents"
  mkdir -p "$documents"
  cp "$books"/* "$documents/"
  console="$work/import.log"
  xcrun simctl launch --console-pty "$sim" "$bundle" -inkuna.debugImportDocuments YES >"$console" 2>&1 &
  for _ in $(seq 1 450); do
    grep -qE "imported fixtures|fixture import failed" "$console" && break
    sleep 2
  done
  xcrun simctl terminate "$sim" "$bundle" 2>/dev/null || true
  wait || true
  # The core owns its own copies now.
  find "$documents" -maxdepth 1 -type f -delete
  if ! grep -q "imported fixtures" "$console"; then
    tail -20 "$console" >&2
    echo "the seed import did not finish" >&2
    exit 1
  fi
  test_run -only-testing:InkunaBenchmarks/SeedLibrary -quiet
fi

suite="InkunaBenchmarks/ShellBenchmarks"
rm -rf "$out"
mkdir -p "$out"
# Startup runs on its own so the log window holds only its launches; every
# frame scenario relaunches the app too.
if [[ -z "$only" || "$only" == testStartupCold ]]; then
  since=$(date '+%Y-%m-%d %H:%M:%S')
  test_run -only-testing:"$suite/testStartupCold" -resultBundlePath "$work/startup.xcresult" -quiet
  xcrun xcresulttool get test-results metrics --path "$work/startup.xcresult" >"$out/metrics-startup.json"
  xcrun simctl spawn "$sim" log show --start "$since" --style compact \
    --predicate 'subsystem == "app.inkuna.ios" AND category == "perf"' |
    grep -oE '(launch_to_app_ms|launch_to_content_ms)=[0-9.]+' >"$out/launch.txt" || true
fi
# Frame scenarios run one by one, so each one's frame lines (PerfSignposts
# logs one per animation interval) land in their own file.
if [[ "$only" != testStartupCold ]]; then
  tests=(testLibraryScroll testTabSwitch testBookDetailPushPop testReaderPageTurnsLatin testReaderPageTurnsCjk)
  [[ -n "$only" ]] && tests=("$only")
  for test in "${tests[@]}"; do
    since=$(date '+%Y-%m-%d %H:%M:%S')
    test_run -only-testing:"$suite/$test" -resultBundlePath "$work/$test.xcresult" -quiet
    xcrun xcresulttool get test-results metrics --path "$work/$test.xcresult" >"$out/metrics-$test.json"
    xcrun simctl spawn "$sim" log show --start "$since" --style compact \
      --predicate 'subsystem == "app.inkuna.ios" AND category == "perf"' |
      grep -oE 'frames name=.*' >"$out/frames-$test.txt" || true
  done
fi
echo "results: $out"
