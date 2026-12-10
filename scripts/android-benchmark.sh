#!/usr/bin/env bash
#
# Runs the Android shell macrobenchmarks (apps/android/benchmark) on the one
# connected device or emulator and stores the results under
# apps/android/benchmark/results/<label>/.
#
#   scripts/android-benchmark.sh <label> [--seed] [--books DIR] [--class NAME]
#
#   --seed        reset the benchmark app (app.inkuna.android.bench, never the
#                 dev install) and import the synthetic shelf plus every
#                 .epub/.azw3 in --books (default ~/Downloads). Needed once
#                 per device, and again after anything that changes the
#                 library schema.
#   --class NAME  run one test class or method instead of ShellBenchmarks,
#                 e.g. ShellBenchmarks#startupCold.
#
# The reader scenarios open books whose titles contain "Ayckbourn" and
# "Beauvoir" (the author of 名士风流); pass other fragments through BENCH_LATIN_BOOK / BENCH_CJK_BOOK.

set -euo pipefail

root=$(cd "$(dirname "$0")/.." && pwd)
android="$root/apps/android"
label=""
seed=0
books="$HOME/Downloads"
class="ShellBenchmarks"

while [[ $# -gt 0 ]]; do
  case "$1" in
    --seed) seed=1 ;;
    --books) books="$2"; shift ;;
    --class) class="$2"; shift ;;
    -*) echo "unknown option $1" >&2; exit 2 ;;
    *) label="$1" ;;
  esac
  shift
done
if [[ -z "$label" ]]; then
  echo "usage: $0 <label> [--seed] [--books DIR] [--class NAME]" >&2
  exit 2
fi

runner="app.inkuna.android.benchmark/androidx.test.runner.AndroidJUnitRunner"
media="/sdcard/Android/media/app.inkuna.android.benchmark"
out="$android/benchmark/results/$label"

(cd "$android" && ./gradlew -q :app:assembleBenchmark :benchmark:assembleBenchmark)
adb install -r -t "$android/app/build/outputs/apk/benchmark/app-benchmark.apk" >/dev/null
adb install -r -t "$android/benchmark/build/outputs/apk/benchmark/benchmark-benchmark.apk" >/dev/null

instrument() {
  # am instrument exits 0 even when a test fails; the status lines say.
  local log
  log=$(adb shell am instrument -w -r \
    -e androidx.benchmark.suppressErrors EMULATOR \
    -e latinBook "${BENCH_LATIN_BOOK:-Ayckbourn}" \
    -e cjkBook "${BENCH_CJK_BOOK:-Beauvoir}" \
    -e class "app.inkuna.android.benchmark.$1" "$runner")
  echo "$log" | grep -E "INSTRUMENTATION_STATUS: (test|stack)=|Time:|OK \(|FAILURES|INSTRUMENTATION_FAILED" || true
  if echo "$log" | grep -qE "FAILURES!!!|INSTRUMENTATION_FAILED|Process crashed"; then
    echo "$log" | tail -40 >&2
    return 1
  fi
}

if [[ $seed -eq 1 ]]; then
  adb shell rm -rf /data/local/tmp/inkuna-bench-books
  adb shell mkdir -p /data/local/tmp/inkuna-bench-books
  n=0
  shopt -s nullglob nocaseglob
  for book in "$books"/*.epub "$books"/*.azw3; do
    n=$((n + 1))
    ext=$(printf %s "${book##*.}" | tr "[:upper:]" "[:lower:]")
    # Shell-safe names on the device; the title comes from the book itself.
    adb push "$book" "/data/local/tmp/inkuna-bench-books/book-$(printf %02d $n).$ext" >/dev/null
  done
  shopt -u nullglob nocaseglob
  echo "seeding with $n real book(s) from $books plus the synthetic shelf"
  instrument SeedLibrary
fi

# Every tab tap plays the system touch sound. On the emulator the first one
# wakes the host's audio output and freezes the VM for 150-250 ms, which
# lands on the frame after the tap; a phone plays it without blocking, and
# the iOS simulator's tab bar plays none. Off for the run, then restored.
sounds=$(adb shell settings get system sound_effects_enabled | tr -d '\r')
adb shell settings put system sound_effects_enabled 0
trap 'adb shell settings put system sound_effects_enabled "${sounds:-1}" >/dev/null 2>&1 || true' EXIT

adb shell rm -rf "$media"
adb logcat -c
status=0
instrument "$class" || status=$?

# Pulled even after a failure: timeout-*.png/xml show what the screen held.
mkdir -p "$out"
adb pull "$media/." "$out/" >/dev/null
find "$out" \( -name '*.perfetto-trace' -o -name 'temporaryScript_*' \) -delete
# The app's launch marks (ui/LaunchPerf.kt), one pair per cold process in
# the run; run --class ShellBenchmarks#startupCold for startup alone.
adb logcat -d -s InkunaPerf:I | grep -oE '(launch_to_app_ms|launch_to_content_ms)=[0-9]+' >"$out/launch.txt" || true

json=$(find "$out" -name '*benchmarkData.json' | head -1)
if [[ -z "$json" ]]; then
  echo "no results; see $out" >&2
  exit 1
fi
jq -r '
  .benchmarks[] | .name as $n | .metrics | to_entries[]
  | "\($n)\t\(.key)\tmedian=\(.value.median)\tmin=\(.value.minimum)\tmax=\(.value.maximum)"
' "$json"
jq -r '
  .benchmarks[] | .name as $n | (.sampledMetrics // {}) | to_entries[]
  | "\($n)\t\(.key)\tP50=\(.value.P50)\tP90=\(.value.P90)\tP99=\(.value.P99)"
' "$json"
echo "results: $out"
exit $status
