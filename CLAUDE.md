# Inkuna

Minimalist book reader for iOS and Android: EPUB, MOBI, AZW3 and TXT today,
PDF and CBZ/CBR planned.
Apple Books-level feel is the quality bar. CJK support (vertical writing,
CJK-aware search) is a core product goal. License AGPL-3.0. Site `inkuna.app`.

| Directory | Stack | Role |
|---|---|---|
| `core/` | Rust workspace + UniFFI | All non-UI logic: library DB, import, formats, metadata, progress, search, reader layout engine |
| `apps/ios/` | UIKit + XcodeGen | iOS shell (`app.inkuna.ios`), min iOS 26 |
| `apps/android/` | Kotlin + Jetpack Compose | Android shell (`app.inkuna.android`), minSdk 33 |
| `website/` | Astro (static) + pnpm | Marketing site, Cloudflare Pages |
| `scripts/` | bash | Core cross-builds, UniFFI bindings, version bumps, icons, parity diff |

- Reader boundary: the Rust core owns layout (XHTML parse, style, shaping with
  bundled fonts, line breaking, pagination) and emits per-page glyph-run
  display lists; the shells own drawing (Core Text / `Canvas.drawGlyphs`) and
  all interaction. Both shells must render the same pages.
- Each component has its own `CLAUDE.md` with its commands and rules.
- `docs/dev/architecture.md` is the architecture decision record; read it
  before structural changes.
- No component-specific source or config at the repo root.

## Policy

- Newest stable everything (Rust, Swift, Kotlin, Gradle, AGP, JDK, SDKs,
  deps). A dependency that caps another below latest loses.
- Reflowable formats (EPUB, MOBI, AZW3, TXT) normalize to EPUB at import;
  fixed-layout (PDF, CBZ/CBR) get dedicated navigators. MOBI/AZW3 are
  DRM-free only; never implement or integrate DRM circumvention.

## Gates

No CI runs on pushes to `main` (only the website deploy), so the local gates
in each touched component's `CLAUDE.md` are the only check before commit.

- After any `core/crates/inkuna-ffi` change, rerun BOTH
  `scripts/build-core-ios.sh` and `scripts/build-core-android.sh`, then build
  both shells.
- After a layout-engine or page-drawing change, run the cross-device parity
  recipe in the header of `scripts/parity-compare.sh`.
- Cross-compiles need rustup's stable, not Homebrew's rustc. The core scripts
  pin `RUSTC` and wrap `rustup run stable cargo`; any new cross-compiling
  cargo call must do the same (plus `RUSTDOC` for doctests) or fail with
  E0463.

## Release

- Tag-driven: `ios-vX.Y.Z+N` uploads to TestFlight, `android-vX.Y.Z+N`
  attaches a signed APK to a GitHub release; both run core tests first.
- Bump versions only via
  `scripts/bump-version.sh <core|ios|android> <major|minor|patch|X.Y.Z> [--tag]`;
  release workflows fail on a tag/file mismatch.

## Commit scopes

`core`, `ios`, `android`, `website`, `docs`, `workspace` (root files,
`scripts/`). Combine for cross-component work (`core,ios`); refine with a
sub-scope (`core/epub`, `ios/reader`).
