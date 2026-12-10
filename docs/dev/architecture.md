# Architecture decision record — 2026-08-14

## Decision

Rust core (UniFFI) + two fully native shells: UIKit on iOS, Jetpack Compose
on Android (**the Android UI toolkit is superseded by the 2026-12-10
amendment below: Android Views**). Framework options evaluated: Flutter,
React Native, fully-native ×2, KMP core + native shells, Rust core + native
shells.

Rendering: originally via the Readium native toolkits — **superseded by the
2026-08-21 amendment below**.

## Amendment — 2026-08-21: core-owned reader engine

The "Rust core never renders" boundary is retired. Readium (navigator and
streamer, both shells) was replaced by our own engine; both shells dropped it
on 2026-08-23.

- **The core owns layout**: XHTML parse → opinionated style → text shaping
  (harfrust since 2026-08-23, originally rustybuzz; bundled fonts) → line
  breaking → fixed-point pagination →
  per-page glyph-run display lists.
- **The shells own drawing and interaction**: they rasterize glyph runs
  natively (Core Text / `Canvas.drawGlyphs`), map semantic color roles
  through their theme tokens, and keep the custom pager, selection UI, and
  chrome.

Why: public WebView APIs are out-of-process and asynchronous, so the shells
could never synchronously know layout state at interaction time (the root of
the pager's rescue-layer bug class and the open-jank on Android); Android's
native text stack cannot lay out vertical CJK at all; and identical
cross-platform pagination plus core-computed positions (search, bookmarks,
future annotations/TTS) require shaping to happen once, in core, against one
set of font bytes. Positions are content coordinates
`(spine_idx, char_offset)` into a canonical text projection.

The `core/` workspace is split into five crates — `inkuna-content` (EPUB
container), `inkuna-format` (import conversion), `inkuna-engine` (layout),
`inkuna-core` (services), `inkuna-ffi` (bindings, facade objects) — and the
reader FFI gains a `ReaderSession` object with a synchronous cache-only
interaction path. Full design:
`docs/repertoire/specs/2026-08-21-reader-engine-swap-spec.md`.

## Amendment — 2026-12-10: Android shell on Views

The Android shell moved from Jetpack Compose to Android Views with
programmatic layout in Kotlin: one `AppCompatActivity`, one fragment per
screen, Material Components only where the platform idiom calls for one,
and custom `ViewGroup`s for the design's own pieces. The reader engine's
pager and page canvas were already Views; only their host, chrome and
sheets moved.

Why: the iOS UIKit shell is the performance bar, and the Compose shell paid
for composition on top of the work Views already do: a 93 ms warm start to
first frame, 12 ms tab-switch tails, an 18 MB library heap, and 29 ms CJK
page-turn tails where every frame crossed a recomposition. Views give the
same direct control over measure, layout and draw that UIKit gives the iOS
shell, and drop the Compose runtime and its icon artifact from the app.

Outcome, from interleaved runs on one boot (the plan in
`docs/repertoire/plans/2026-12-10-android-views-rewrite/` has the table):
max heap halves on the library and drops a third in the reader, warm start
reaches first frame in about 30 ms, and frame CPU medians hold or improve
everywhere. The single-run tails above were partly host noise; controlled,
Compose's CJK P99 read about 15 ms, which Views matches rather than halves.
Against the iOS shell, run through mirrored suites on the same Mac,
scrolling, tab switches, push/pop and page turns meet a 60 Hz deadline
on both (Android drops no tab-switch frame even at 120 Hz once its tabs
are prebuilt, where iOS spends one 46-62 ms frame), and Android reaches
content from its first code in 244 ms against iOS's 449
(simulator; no device numbers yet).
Cold start shows content sooner (344 against 398 ms to full display);
the Views shell's later first-frame figure is its deliberate launch hold,
not slower work, since Compose's first frame was the empty window.
Before/after numbers from the `apps/android/benchmark` macrobenchmarks:
`docs/repertoire/plans/2026-12-10-android-views-rewrite/plan.md`.

## Why not Flutter / React Native

- No production-grade EPUB stack; Readium has no Flutter/RN toolkit.
- The Apple Books feel (spring physics, interruptible gestures, haptics,
  materials) is approximated, never exact. For a craft-first reader the
  last 5% is the product.

## Why not fully native ×2

All non-UI logic (library DB, import, progress, annotations, search, sync)
would be written and maintained twice and drift apart.

## Why Rust over KMP for the shared core

- **CJK ceiling**: tantivy + jieba for real Chinese full-text search; a
  native shaping and segmentation stack (harfrust, icu_segmenter) for our own
  typesetting engine, the only path to first-class vertical writing outside a
  WebView. Kotlin has no cross-platform equivalent.
- **Reuse**: the core compiles to WASM — the same annotation/progress/sync
  logic can run in a Cloudflare Worker or a future web/desktop reader.
  Kotlin/Native cannot credibly do this.
- **No GC runtime** embedded in the iOS binary; smaller and leaner than
  Kotlin/Native.
- KMP's remaining advantage (frictionless Android consumption) is small:
  UniFFI generates idiomatic-enough Kotlin, and the FFI plumbing cost is
  borne by tooling/agents, not the owner.

## Near-term vertical writing (superseded 2026-08-21)

Original position: Readium renders EPUB in a WebView; WebKit/Chromium support
`writing-mode: vertical-rl`, so vertical books work from day one and the
custom Rust engine is a long-term option. The amendment above makes the
engine the plan of record: vertical CJK, ruby, and RTL progression are
first-class engine features, not WebView behaviors.

## Version targets

- iOS: min 26 (Liquid Glass unconditionally), built with the newest Xcode
  and SDK (Xcode 27 in CI); iOS 27 APIs behind `if #available(iOS 27, *)`.
- Android: minSdk 33 (per-app language preferences for CJK users, single
  permission model, ~78% coverage), compile/target the newest SDK (37).
- IDs: `app.inkuna.ios`, `app.inkuna.android` (registered by owner).

## Format strategy (2026-08-14)

| Format | Import path | Rendering path |
|--------|------------|----------------|
| EPUB | native | core engine (`inkuna-engine` display lists → native drawing) |
| MOBI / AZW3 | convert to EPUB in core (DRM-free only) | core engine |
| TXT | charset detection (GB18030/Big5/Shift-JIS) + CJK chapter splitting → synthesized EPUB | core engine |
| Fixed-layout EPUB | imports; `pre-paginated` detected at open | rejected by the reader session (v1) |
| PDF | detected, rejected at import (`UnsupportedFormat`) | planned: PDFKit (iOS) / Pdfium (Android) navigator |
| CBZ / CBR | detected, rejected at import; planned: zip / unrar in core | planned: image navigator |

Everything reflowable becomes EPUB at import so there is exactly one text
rendering pipeline; fixed-layout formats bypass it. No DRM circumvention,
ever.

## Stack policy (2026-08-14)

Latest stable everything — Rust, Swift (Swift 6 language mode), Kotlin (AGP
built-in), Gradle, AGP, JDK, compile/target SDK, and all dependencies —
verified against the live registries at bump time. Prefer mainstream crates
over hand-rolling; a crate that pins another dependency below latest is
deferred (current example: refinery vs rusqlite — refinery-core 0.10 still
caps rusqlite at 0.41, so schema versioning is hand-rolled via `user_version`
until it catches up). Reserved crates for upcoming needs: deadpool-sqlite,
notify (watch-folder import), argon2 (if auth lands), lofty (if audio lands).
rayon, once reserved, is in use.

## Reading measure on tablets (2026-09-19)

The reader lays a chapter out across the full viewport width, with only
the user's page margins (16–48pt) insetting it. There is no column cap
and no multi-column mode, so line length is whatever the device is wide.

Measured through the engine's own shaper at the default 17.0pt body and
26pt margins, that puts an 11" iPad in landscape at ~125 Latin
characters per line and a 13" iPad at ~125 — against a comfortable band
of roughly 45–75 (CJK: ~60 against a band of ~25–40). Phones are the
opposite problem: a 360dp Android phone, the narrowest width we
support, reads ~34 characters per line at the same settings.

One type scale cannot serve both. The decision is that **the ceiling of
the text-size scale is set by the phone** — the 2026-09-19 large-print
steps stop at 25.5pt, where a 360dp phone still yields ~22 characters
per line — and that **tablets are fixed by capping the measure**, not by
growing the type. Growing the type to rescue a tablet would be a
workaround that strands anyone who chose it once the cap lands, since
their lines would abruptly halve.

Not yet implemented. It moves every tablet page boundary, so it needs
its own parity and progress-anchor pass rather than riding along with a
settings change.

## Roadmap (next steps)

1. Paginated reading — shipped on Readium, then moved to the core-owned
   engine (2026-08-21 amendment); Readium was removed from both shells on
   2026-08-23.
2. Import UI — shipped: document picker on both platforms, copied into app
   storage.
3. Reader chrome — themes (ink/moonlight) and typography controls shipped;
   a page scrubber is still open.
4. Reflowable formats — shipped (2026-08): MOBI6 + KF8/AZW3 (hand-rolled
   clean-room Palm/KF8 readers, DRM-free only) and TXT (chardetng charset
   detection, Legado-style CJK chapter rules) all normalize to EPUB at
   import via the core's own EPUB 3 writer.
5. Comics: CBZ and CBR via a dedicated image navigator, archives read in
   the core (zip; unrar for CBR).
6. Full-text search in core — shipped: tantivy + jieba library-wide index
   (plus a CJK-unigram field for single-char/substring queries) and an
   exact case-folded scan for in-book search, both over the
   `resource_text` corpus.
7. Sync: core logic compiled to WASM on Cloudflare Workers.
