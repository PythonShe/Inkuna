<p align="center">
  <img src="assets/brand/appicon-glass-256.png" alt="Inkuna app icon" width="128">
</p>

# Inkuna

<!-- Dynamic badges: versions are read from the files on main, so they update
     with every scripts/bump-version.sh commit — no README edit needed. The
     three components version independently; iOS and Android each get their
     own badge because their release trains do not move in lockstep. -->
[![core](https://img.shields.io/badge/dynamic/toml?url=https%3A%2F%2Fraw.githubusercontent.com%2FPythonShe%2FInkuna%2Fmain%2Fcore%2FCargo.toml&query=%24.workspace.package.version&prefix=v&label=core&logo=rust&color=b45309)](core/)
[![ios](https://img.shields.io/badge/dynamic/yaml?url=https%3A%2F%2Fraw.githubusercontent.com%2FPythonShe%2FInkuna%2Fmain%2Fapps%2Fios%2Fproject.yml&query=%24.settings.base.MARKETING_VERSION&prefix=v&label=ios&logo=apple&color=475569)](apps/ios/)
[![android](https://img.shields.io/badge/dynamic/regex?url=https%3A%2F%2Fraw.githubusercontent.com%2FPythonShe%2FInkuna%2Fmain%2Fapps%2Fandroid%2Fapp%2Fbuild.gradle.kts&search=versionName%20%3D%20%22%28.*%29%22&replace=v%241&label=android&logo=android&color=2f7d5a)](apps/android/)
[![license](https://img.shields.io/badge/license-AGPL--3.0-333333)](LICENSE)

A minimalist book reader where ink meets moonlight. Crafted, quiet, literary.

Website: [inkuna.app](https://inkuna.app)

## Architecture

One Rust core, two native shells. All non-UI logic (library database, import,
format detection, metadata, reading progress, search — later annotations and
sync) lives in Rust and is exposed to both platforms through
[UniFFI](https://mozilla.github.io/uniffi-rs/). The core also owns the reader
itself: a layout engine that parses, styles, shapes, and paginates each
chapter into per-page glyph-run display lists, which the shells draw natively
(Core Text on iOS, `Canvas.drawGlyphs` on Android) and drive with their own
gesture and spring physics. Each shell is thin and fully native so the
reading experience feels at home on its platform.

```
core/           Rust workspace
  crates/inkuna-content/  EPUB container: archive reads, OPF/spine, TOC
  crates/inkuna-format/   import-side conversion (MOBI/AZW3/TXT -> EPUB)
  crates/inkuna-engine/   reader layout engine: DOM -> style -> shape ->
                          paginate -> display lists (CJK + vertical writing)
  crates/inkuna-core/     domain services: library, DB, import, search
  crates/inkuna-ffi/      UniFFI surface -> Swift + Kotlin bindings
apps/ios/       UIKit shell (min iOS 18, Liquid Glass gated on iOS 26)
apps/android/   Jetpack Compose shell (minSdk 33, targetSdk 37)
assets/         brand assets (icon sources + Icon Composer layers)
scripts/        core cross-build, bindings, version bumps, icons, parity diff
website/        Astro static site for inkuna.app (Cloudflare Pages)
docs/           project documentation
```

Formats: EPUB, MOBI, AZW3 (DRM-free), and TXT ship today — reflowable
formats normalize to EPUB at import. PDF and CBZ/CBR comics are planned as
fixed-layout formats with dedicated navigators. CJK typography — including
vertical writing and CJK-aware search — is a first-class goal.

## Building

Requires the latest stable rustup toolchain (with iOS/Android targets),
cargo-ndk, Xcode, XcodeGen, Android SDK + NDK, and a current JDK.

```sh
# Core (tests)
cd core && cargo test

# iOS
./scripts/build-core-ios.sh
cd apps/ios && xcodegen generate && open Inkuna.xcodeproj

# Android
./scripts/build-core-android.sh
cd apps/android && ./gradlew assembleDebug
```

## Website

[inkuna.app](https://inkuna.app) is an Astro site in `website/` (fully static
output, zero client JS) on Cloudflare Pages. Pushes to `main` that touch
`website/` build and deploy automatically via GitHub Actions; locally, run
`pnpm install`, then `pnpm dev` / `pnpm build` inside `website/`. pnpm is the
only supported package manager here — the pinned version comes from the
`packageManager` field in `website/package.json` (`corepack enable pnpm` once,
and the right version is fetched for you), and `pnpm-lock.yaml` is the
committed lockfile.

## Releases

Releases are tag-driven, one tag per platform: `ios-vX.Y.Z+N` and
`android-vX.Y.Z+N` (X.Y.Z marketing version, N a date-based `YYMMDDNN`
build number).
`scripts/bump-version.sh <component> <major|minor|patch|X.Y.Z> [--tag]` bumps a
component's version and mints the tag; pushing the tag builds the Rust core
and shell in CI, generates release notes from the commit log, and publishes
(TestFlight for iOS, a GitHub release with the APK for Android).

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md). Pull requests require a signed
[Contributor License Agreement](https://gist.github.com/PythonShe/3c97ab17f679a42d675ffbebf62f42a2).

## License

[AGPL-3.0](LICENSE)
