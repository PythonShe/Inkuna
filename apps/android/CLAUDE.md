# Inkuna Android

| Layer | Choice | Notes |
|---|---|---|
| UI | Android Views + Material Components (`com.google.android.material`) | programmatic layout in Kotlin; no Compose, no XML layouts |
| Structure | single activity, one `Fragment` per screen | fragments are the `UIViewController` analog; sheets are `BottomSheetDialogFragment` |
| Language | Kotlin built into AGP 9+ | no standalone `kotlin.android` plugin |
| Core | UniFFI Kotlin bindings + JNA | generated into `app/src/generated/kotlin` by `../../scripts/build-core-android.sh`; core methods are `suspend` |
| Rendering | `ui/reader/engine/PageView.kt` | draws core display-list glyph runs via `Canvas.drawGlyphs` (API 31+) |
| ABIs | local `arm64-v8a` + `x86_64`; CI release `arm64-v8a` | never armeabi-v7a; `ANDROID_ABIS` (core script) and `-PinkunaAbis` (Gradle) must agree |

```bash
../../scripts/build-core-android.sh   # after any core/FFI change
./gradlew assembleDebug               # must pass
./gradlew testDebugUnitTest           # must pass
./gradlew :benchmark:connectedBenchmarkAndroidTest   # perf work: on the one existing emulator/device
```

- `gradle.properties` pins `org.gradle.java.home` to Homebrew OpenJDK (CI
  strips that line); if Gradle lags the newest JDK, use Android Studio's JBR.
  `local.properties` is machine-local.
- Release signing reads `key.properties` + `app/upload-keystore.jks`
  (gitignored; CI writes them from `ANDROID_*` secrets). Without them
  `assembleRelease` falls back to debug signing.

## Benchmarks

The shell moved from Compose to Views to match the iOS UIKit shell (ADR
amendment 2026-12-10); `benchmark/results/` holds the before and after runs.

- A change to a screen's structure, a list or the reader must hold those
  numbers (startup, library scroll, tab switch, detail push/pop, reader
  page turns) or beat them; record the numbers in the commit body.
- Compose does not come back, not even for one screen.
- The iOS shell runs the same scenarios (`apps/ios/Benchmarks`);
  `../../scripts/shell-parity.py` compares the two. `ui/LaunchPerf.kt`
  logs the launch marks that comparison reads.

## Architecture

- Thin shell: all domain logic goes through the Rust core
  (`app.inkuna.core.Bookshelf`). Never duplicate parsing, DB access, or
  progress math in Kotlin.
- Package root `app.inkuna.android`; screens under `ui/<feature>/`, each a
  fragment plus its views; shared widgets in `ui/widget/`, View helpers in
  `ui/view/`, the navigator and screen base in `ui/nav/`.
- State flows down, events flow up. Core calls belong in ViewModels or
  stores, never in fragments or views. Fragments collect `StateFlow`s with
  `repeatOnLifecycle(STARTED)` on `viewLifecycleOwner` and push state into
  views; views expose callbacks, never reach for a ViewModel.
- Design tokens live in `ui/theme/` as plain Kotlin (colors, type, metrics);
  views read them, never hardcode a color, size or text style.

## Performance

UIKit parity is the bar; these are the habits that keep Views there.

- Lists are `RecyclerView` + `ListAdapter`/`DiffUtil` with stable IDs; never
  rebuild a whole adapter for a single-item change.
- Flat hierarchies: a custom `ViewGroup` with its own `onMeasure`/`onLayout`
  beats nested `LinearLayout` weights. Cells measure in one pass.
- No allocation, layout or core call inside `onDraw`, `onMeasure` or a scroll
  callback; preallocate `Paint`, `Path` and `Rect` fields.
- Bitmaps decode off the main thread at their display size and go through a
  shared cache; never decode on bind.
- Animate with `ViewPropertyAnimator`, `SpringAnimation` or
  `ValueAnimator` on `translation`/`alpha`/`scale` (RenderThread-friendly),
  never by requesting layout per frame.
- The baseline profile (`app/src/main/baseline-prof.txt`) ships with the
  app; regenerate it with `../../scripts/android-baseline-profile.sh` after
  a screen or reader change, never by hand.

## Conventions

- Android idiom (predictive back, edge-to-edge); this is not an iOS port.
- Correct in light and dark.
- User-visible strings go in `strings.xml` with translations in
  `values-<locale>/` (16 languages, per-app language via
  `res/xml/locales_config.xml`); never a hardcoded literal in a view.
- Icons are vector drawables in `res/drawable/` (Material Symbols), added one
  by one as needed.
