# Android shell: Compose to Views

Goal: rewrite the Android shell (`apps/android`) from Jetpack Compose to
Android Views with programmatic layout, so the shell matches the iOS UIKit
shell's performance. Rules for the rewrite live in `apps/android/CLAUDE.md`.

Measured by the `apps/android/benchmark` macrobenchmarks on the Pixel 10 Pro
XL emulator, before (`results/baseline-compose`) and after (`results/views-1`,
`results/views-2`, interleaved with `results/compose-rerun-1` and `-2`). Run
them with `scripts/android-benchmark.sh`.

## Approach

- One activity (`AppCompatActivity`) hosting fragments. A small navigator
  owns the back stack, the push/pop motion, `pushOnce` (drop a second tap
  during a transition) and `openReader` (pop back to an existing reader).
- Screens move one at a time. Until a screen moves, a bridge fragment hosts
  it in a `ComposeView`, so every commit builds and runs.
- Tokens become plain Kotlin (`@ColorInt` palettes, text styles, dp
  metrics). A palette controller animates day/night with one
  `ValueAnimator` and notifies views. Compose reads the same palettes
  until it is gone.
- Material Components only where the platform idiom calls for one
  (`BottomNavigationView`, `BottomSheetDialogFragment`, `MaterialSwitch`,
  `Slider`, dialogs). Custom `ViewGroup`s for the design's own pieces.
- The reader's engine (`ui/reader/engine/`, `ReaderPagerLayout`) is
  already Views and is kept. Only its Compose host, chrome, sheets and
  search panel move.

## Steps

- [x] 0. Rules: `apps/android/CLAUDE.md` names Views as the stack.
- [x] 1. Benchmark module, seed fixture, baseline on the Compose shell.
- [x] 2. Foundation: View tokens and palette controller, vector icons,
      `MainActivity` on fragments with the navigator, Compose bridge
      fragments for every screen.
- [x] 3. Shared components: button, chips, segmented control, search
      field, progress bar, cards, toast, cover view (off-thread decode,
      shared cache), shelf row, scroll screen scaffold.
- [x] 4. Onboarding (Welcome, Theme pick).
- [x] 5. Tab host on `BottomNavigationView`; Stats; Search.
- [x] 6. Tonight; Settings sheet (reminder, time picker, account, update).
- [x] 7. Library (`RecyclerView` grid/list, long-press menu, remove
      dialog); import sheet and `ImportIntentActivity`.
- [x] 8. Book detail.
- [x] 9. Reader: fragment host for the engine, jump/layout state machine,
      chrome, Theme & type and Contents sheets, search panel, key turns,
      accessibility actions.
- [x] 10. Remove Compose: plugin, BOM, icons artifact, Compose-only theme
      code, R8 notes, `gradle.properties` heap note.
- [x] 11. After benchmark, docs (ADR amendment, README, CLAUDE.md
      migration section), release APK size.

CodeRabbit (up to four seats): after step 3, after step 7, after step 9,
and a final pass after step 11.

## Baseline

Compose shell at `3f05a50`, Pixel 10 Pro XL emulator (API 37, arm64-v8a
image), 5 iterations each, `CompilationMode.Partial` with the baseline
profile when present. Medians, or P50/P90/P99 for frame CPU time. Raw data:
`apps/android/benchmark/results/baseline-compose/`.

| Scenario | Metric | Compose |
|---|---|---|
| Cold start | time to initial display | 166 ms |
| Cold start | time to full display (Tonight loaded) | 376 ms |
| Warm start | time to initial display | 93 ms |
| Warm start | time to full display | 158 ms |
| Library scroll (72 books, 6 flings) | frame CPU P50 / P90 / P99 | 4.41 / 5.86 / 10.90 ms |
| Library scroll | max heap | 17.9 MB |
| Reader page turns, Latin | frame CPU P50 / P90 / P99 | 3.66 / 5.03 / 6.71 ms |
| Reader page turns, CJK | frame CPU P50 / P90 / P99 | 4.17 / 15.68 / 28.72 ms |
| Tab switch | frame CPU P50 / P90 / P99 | 3.86 / 5.17 / 12.42 ms |
| Book detail push/pop | frame CPU P50 / P90 / P99 | 3.69 / 5.17 / 8.26 ms |

Emulator numbers swing between runs (warm start TTFD read 80 ms in an
earlier partial run); compare medians from back-to-back runs on the same
boot, never against a single figure.

## Progress

Interim runs on the same emulator, for the commit bodies; the final
comparison is under Result.

| Scenario | Compose | Shell on Views, reader still Compose (`views-step7`) |
|---|---|---|
| Cold start TTID / TTFD | 166 / 376 ms | 179 / 321 ms |
| Warm start TTID / TTFD | 93 / 158 ms | 30 / 90 ms |
| Library scroll frame CPU P50 / P90 / P99 | 4.41 / 5.86 / 10.90 ms | 3.80 / 5.08 / 9.98 ms |
| Library scroll max heap | 17.9 MB | 9.3 MB |
| Tab switch frame CPU P50 / P90 / P99 | 3.86 / 5.17 / 12.42 ms | 3.59 / 4.72 / 8.23 ms |
| Book detail push/pop frame CPU P50 / P90 / P99 | 3.69 / 5.17 / 8.26 ms | 3.73 / 5.73 / 11.86 ms |

`views-step7` ran while the detail page was still hosted in Compose; its
reader page-turn scenarios recorded no RenderThread frames through the
bridge and are omitted.

| Scenario | Compose | Reader on Views (`views-reader-latin`, `views-reader-cjk`) |
|---|---|---|
| Reader page turns, Latin, frame CPU P50 / P90 / P99 | 3.66 / 5.03 / 6.71 ms | 3.99 / 5.08 / 6.58 ms |
| Reader page turns, CJK, frame CPU P50 / P90 / P99 | 4.17 / 15.68 / 28.72 ms | 3.95 / 5.09 / 10.95 ms |

## Result

The host is shared, and other work on it bursts to several cores at
unpredictable times; a single run per shell is not a fair comparison (the
first `views` attempts read 2-3x tails in scenarios no code touched). The
final comparison interleaves the shells on one boot, Compose (`3f05a50`
worktree) then Views (`444d4f1`, baseline profile shipped) then Compose then
Views, with competing CPU sampled every 10 s (mean 54-115%, peaks 3-6
cores). Noise only adds time, so each cell is the cleaner of that shell's two
runs; P90/P99 within about 2x of each other are within this host's noise.

| Scenario | Compose (`compose-rerun-1`, `-2`) | Views (`views-1`, `-2`) |
|---|---|---|
| Cold start TTID / TTFD | 159 / 398 ms | 192 / 344 ms |
| Warm start TTID / TTFD | 50 / 75 ms | 29 / 77 ms |
| Library scroll frame CPU P50 / P90 / P99 | 4.05 / 5.31 / 6.71 ms | 3.83 / 5.15 / 10.83 ms |
| Library scroll max heap | 18.4 MB | 9.2 MB |
| Reader page turns, Latin, frame CPU P50 / P90 / P99 | 4.29 / 13.31 / 24.16 ms | 3.87 / 5.36 / 10.66 ms |
| Reader page turns, Latin, max heap | 17.3 MB | 11.6 MB |
| Reader page turns, CJK, frame CPU P50 / P90 / P99 | 3.52 / 5.05 / 14.88 ms | 3.57 / 5.08 / 12.84 ms |
| Reader page turns, CJK, max heap | 16.3 MB | 11.5 MB |
| Tab switch frame CPU P50 / P90 / P99 | 3.98 / 5.68 / 13.53 ms | 3.61 / 4.78 / 8.83 ms |
| Book detail push/pop frame CPU P50 / P90 / P99 | 3.95 / 5.27 / 7.33 ms | 3.68 / 5.03 / 6.22 ms |

- Memory is the clear, repeatable win: max heap halves on the library and
  drops by a third in the reader, identical across both rounds.
- Warm start reaches first frame in 29-37 ms against 50-134 ms.
- Frame CPU P50 is at parity or better in every scenario; tails follow the
  host's bursts more than the shell (Compose's Latin P90 read 13 ms in both
  its runs, Views' in one of two).
- Cold start TTID is not like for like. Compose set no content view until
  settings loaded, so its "first frame" was the empty window background;
  Views holds the first frame (an `OnPreDrawListener` in `MainActivity`,
  like the iOS launch screen) until the start screen is built, so its first
  frame is content. Removing only the hold from the same build
  (`results/cold-start-hold/`, interleaved twice) gives TTID 139 / 146 ms
  against 193 / 193 ms with it, below Compose's 159 ms, with TTFD unchanged
  (328-377 ms). The hold stays: content on screen, which TTFD measures,
  arrives sooner than on Compose (344 against 398 ms).
- Release APK (arm64-v8a + x86_64): 107.78 MB on Compose, 107.82 MB on
  Views with the profile. Dex shrinks 3.56 to 2.60 MB; Material Components
  and AppCompat resources add 0.93 MB; fonts and the Rust core dominate
  both.

## UIKit parity

The goal is the iOS UIKit shell's performance, so both shells run the same
interactions on the same Mac: `apps/ios/Benchmarks` (XCUITest, Release
build, iPhone 18 Pro Max simulator, seeded with the byte-identical 78 books
the Android benchmark app imports) mirrors `apps/android/benchmark`
scenario for scenario. `scripts/shell-parity.py` puts them on one scale.
Two interleaved rounds (iOS, Android, iOS, Android) under the host's usual
competing load (mean 1-2.7 cores); each cell is the cleaner round. Raw data:
`apps/ios/benchmark-results/ios-p1`, `-p2`,
`apps/android/benchmark/results/android-p1`, `-p2`.

The simulator reports no hitch metrics (XCTest does that on devices only)
and refreshes at 60 Hz, so the iOS app measures its own frames
(`PerfSignposts`: a display link per animation interval, late frames and
their time past the deadline). A display link sees main-thread hitches
only; Android's frameOverrunMs covers the whole pipeline, so the
comparison leans against Android. Android is shown against its real 120 Hz
deadline and against a 60 Hz one to match the simulator.

| Scenario, median per iteration | Android, 120 Hz deadline | Android, 60 Hz deadline | Android work over a 60 Hz budget | iOS, 60 Hz |
|---|---|---|---|---|
| Library scroll, 6 flings | 1 late frame, 0.2 ms | 0 late | 0 late | 1 late, 26.2 ms |
| Tab switch, 8 switches | 0 late | 0 late | 0 late | 1 late, 29.0 ms |
| Detail push/pop, 3 rounds | 0 late | 0 late | 0 late | 0 late |
| Page turns, Latin, 15 | 0 late | 0 late | 0 late | 0 late |
| Page turns, CJK, 15 | 6 late, 19.6 ms | 0 late | 2 late, 7.4 ms | 0 late |

"Work over a 60 Hz budget" is Android's frameDurationCpuMs (UI thread plus
render thread) past 16.7 ms: the closest match to what the iOS display link
sees, since it leaves out frames that only waited on the emulator's GPU.

| Startup, median ms from process start | to app code | to content | content minus app code |
|---|---|---|---|
| Android (34 cold launches) | 30 | 284 | 244 |
| iOS simulator (11 cold launches) | 1881 | 2305 | 449 |

- Scrolling, tab switches, push/pop and page turns, CJK included, meet a
  60 Hz deadline on both shells; at its own 120 Hz Android misses a
  handful of CJK frames by about 3 ms each.
- Tab switch: the first rounds read 4-5 late Android frames, one 150-290
  ms spike on the Library's first visit in nearly every iteration, with or
  without code changes (`results/tab2-*`). A system-wide trace placed it:
  the tap plays the system touch sound, the first one after a launch wakes
  the host's audio output, and the emulator's audio service runs 150-250
  ms while every virtual CPU stalls. A phone plays the sound without
  blocking and the simulator's tab bar plays none, so
  `scripts/android-benchmark.sh` now turns touch sounds off for a run. The
  row above is that run (`results/tab-nosound-2`): no late frame at either
  deadline, worst frame 7.9 ms of CPU, P99 5.2 ms (Compose baseline 12.4).
  What the app did on that first visit is also gone: MainFragment now
  builds the other tabs after Tonight has content, laid out but invisible,
  so the first visit finds its rows bound and covers decoded. Without it
  (`results/tab-nosound-noprebuild`, same conditions) the first Library
  frame takes 13-16 ms of CPU, over a 120 Hz frame, and P99 is 12.0 ms.
  iOS still spends one 46-62 ms frame there.
- Startup: from the app's first code to content, Android takes 244 ms and
  iOS 449 ms. Before that, the simulator's loader (dyld_sim) spends
  1.2-1.9 s on Inkuna, against 175 ms for an empty UIKit app on the same
  simulator; a device resolves that from cached launch closures, so the
  simulator's total is not a phone's.
- What this cannot show: either shell on a phone. Run both suites on
  comparable physical devices for absolute numbers; XCTest then also
  reports Apple's own hitch metrics for the iOS intervals.

