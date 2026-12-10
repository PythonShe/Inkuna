# Android shell: Compose to Views

Goal: rewrite the Android shell (`apps/android`) from Jetpack Compose to
Android Views with programmatic layout, so the shell matches the iOS UIKit
shell's performance. Rules for the rewrite live in `apps/android/CLAUDE.md`.

Measured by the `apps/android/benchmark` macrobenchmarks on the Pixel 10 Pro
XL emulator, before (`results/baseline-compose`) and after
(`results/views`). Run them with `scripts/android-benchmark.sh`.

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
- [ ] 11. After benchmark, docs (ADR amendment, README, CLAUDE.md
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
comparison is the `views` run.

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
