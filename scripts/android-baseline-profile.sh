#!/usr/bin/env bash
#
# Regenerates the Android app's baseline profile on the one connected device
# or emulator and writes it to apps/android/app/src/main/baseline-prof.txt,
# which AGP compiles into every release APK.
#
#   scripts/android-baseline-profile.sh
#
# Needs the benchmark app seeded once (scripts/android-benchmark.sh <label>
# --seed). Leaves the unminified benchmark build installed; rerun after a
# screen or reader change, then remeasure with scripts/android-benchmark.sh,
# which reinstalls the minified one.

set -euo pipefail

root=$(cd "$(dirname "$0")/.." && pwd)
android="$root/apps/android"
runner="app.inkuna.android.benchmark/androidx.test.runner.AndroidJUnitRunner"
media="/sdcard/Android/media/app.inkuna.android.benchmark"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

# Unminified: the profile has to name source symbols, not R8's renames.
(cd "$android" && ./gradlew -q -PinkunaProfileSource=true :app:assembleBenchmark :benchmark:assembleBenchmark)
adb install -r -t "$android/app/build/outputs/apk/benchmark/app-benchmark.apk" >/dev/null
adb install -r -t "$android/benchmark/build/outputs/apk/benchmark/benchmark-benchmark.apk" >/dev/null

adb shell rm -rf "$media"
log=$(adb shell am instrument -w -r \
  -e androidx.benchmark.suppressErrors EMULATOR \
  -e latinBook "${BENCH_LATIN_BOOK:-Ayckbourn}" \
  -e class "app.inkuna.android.benchmark.BaselineProfileGenerator" "$runner")
if echo "$log" | grep -qE "FAILURES!!!|INSTRUMENTATION_FAILED|Process crashed"; then
  echo "$log" | tail -40 >&2
  exit 1
fi

adb pull "$media/." "$work/" >/dev/null
profile=$(find "$work" -name '*-baseline-prof.txt' | head -1)
if [[ -z "$profile" ]]; then
  echo "no profile produced; device output kept in $media" >&2
  exit 1
fi
cp "$profile" "$android/app/src/main/baseline-prof.txt"
echo "wrote $(wc -l < "$profile" | tr -d ' ') rules to apps/android/app/src/main/baseline-prof.txt"
