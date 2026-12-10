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
- [ ] 1. Benchmark module, seed fixture, baseline on the Compose shell.
- [ ] 2. Foundation: View tokens and palette controller, vector icons,
      `MainActivity` on fragments with the navigator, Compose bridge
      fragments for every screen.
- [ ] 3. Shared components: button, chips, segmented control, search
      field, progress bar, cards, toast, cover view (off-thread decode,
      shared cache), shelf row, scroll screen scaffold.
- [ ] 4. Onboarding (Welcome, Theme pick).
- [ ] 5. Tab host on `BottomNavigationView`; Stats; Search.
- [ ] 6. Tonight; Settings sheet (reminder, time picker, account, update).
- [ ] 7. Library (`RecyclerView` grid/list, long-press menu, remove
      dialog); import sheet and `ImportIntentActivity`.
- [ ] 8. Book detail.
- [ ] 9. Reader: fragment host for the engine, jump/layout state machine,
      chrome, Theme & type and Contents sheets, search panel, key turns,
      accessibility actions.
- [ ] 10. Remove Compose: plugin, BOM, icons artifact, Compose-only theme
      code, R8 notes, `gradle.properties` heap note.
- [ ] 11. After benchmark, docs (ADR amendment, README, CLAUDE.md
      migration section), release APK size.

CodeRabbit (up to four seats): after step 3, after step 7, after step 9,
and a final pass after step 11.

## Baseline

Filled in from `results/baseline-compose` once the run completes.
