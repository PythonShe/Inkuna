//! Shared face-parsing helpers: memory mapping, identity, and metric
//! extraction over `read-fonts`, used by both the bundled manifest
//! loader and the dynamically registered system faces.

use std::fs::File;
use std::path::Path;
use std::sync::Arc;

use harfrust::font::Variation;
use harfrust::Font;
use memmap2::Mmap;
use read_fonts::tables::os2::SelectionFlags;
use read_fonts::types::{NameId, Tag};
use read_fonts::{FontRef, TableProvider};

use crate::error::EngineError;

use super::registry::{FontAxis, LoadedFace};

pub(super) const WGHT: Tag = Tag::new(b"wght");

/// The owned shaping font for face `collection_index` of a mapped
/// file. The blob shares the map (an `Arc` clone, no byte copy), and
/// harfrust caches the parsed layout tables on the font the first time
/// it shapes, so build ONE per face at load and clone it (cheap, shared
/// cache) rather than rebuilding per shape call. `None` when the bytes
/// hold no font at that index.
pub(super) fn shaping_font(data: &Arc<Mmap>, collection_index: u32) -> Option<Font> {
    let blob: Arc<dyn AsRef<[u8]> + Send + Sync> = Arc::clone(data) as _;
    Font::new(blob, collection_index)
}

/// `base` placed at a face's variation coordinates. Derived instances
/// share `base`'s parsed tables and layout cache; empty `axes` (static
/// faces, default instances) is `base` itself.
pub(super) fn instance_font(base: &Font, axes: &[FontAxis]) -> Font {
    if axes.is_empty() {
        return base.clone();
    }
    base.instance_builder()
        .variations(axes.iter().filter_map(|axis| {
            let tag: [u8; 4] = axis.tag.as_bytes().try_into().ok()?;
            Some(Variation::new(harfrust::Tag::new(&tag), axis.value as f32))
        }))
        .build()
}

pub(super) fn map_font(path: &Path, name: &str) -> Result<Mmap, EngineError> {
    let file = File::open(path).map_err(|e| missing(name, &e))?;
    // SAFETY: iOS maps read-only app-bundle resources and Android maps read-only
    // extracted assets in noBackupFilesDir, so the mapped font file cannot
    // mutate. System font files are the platform's own read-only font
    // directories, immutable for the process lifetime by the same argument.
    unsafe { Mmap::map(&file) }.map_err(|e| missing(name, &e))
}

pub(super) fn post_script_name(
    font: &FontRef<'_>,
) -> Result<Option<String>, read_fonts::ReadError> {
    Ok(name_value(font, NameId::POSTSCRIPT_NAME))
}

/// Preference order for `name`-table records: Windows Unicode BMP
/// (platform 3, encoding 1), then Windows full Unicode (3, 10), then
/// Mac Roman (1, 0), then anything decodable — matching the shells'
/// name-table parsers, so publisher PostScript/family names come out
/// unmangled instead of whichever record happens to be first.
fn name_record_rank(platform: u16, encoding: u16) -> u8 {
    match (platform, encoding) {
        (3, 1) => 0,
        (3, 10) => 1,
        (1, 0) => 2,
        _ => 3,
    }
}

/// The best non-empty string for a name id, by
/// [`name_record_rank`]'s platform/encoding preference.
pub(super) fn name_value(font: &FontRef<'_>, id: NameId) -> Option<String> {
    let names = font.name().ok()?;
    let data = names.string_data();
    let mut best: Option<(u8, String)> = None;
    for record in names.name_record() {
        if record.name_id() != id {
            continue;
        }
        let rank = name_record_rank(record.platform_id(), record.encoding_id());
        if best.as_ref().is_some_and(|(b, _)| *b <= rank) {
            continue;
        }
        if let Ok(value) = record.string(data) {
            let value = value.to_string();
            if !value.is_empty() {
                let done = rank == 0;
                best = Some((rank, value));
                if done {
                    break;
                }
            }
        }
    }
    best.map(|(_, value)| value)
}

/// Matches ttf-parser's default-instance horizontal metric selection:
/// `USE_TYPO_METRICS`, then hhea, then OS/2 typo metrics, then Windows
/// metrics. Weight-instance ids reuse their base face's default-instance
/// metrics deliberately (no MVAR application) — line metrics stay
/// weight-independent.
pub(super) fn font_metrics(
    font: &FontRef<'_>,
) -> Result<(u16, i32, i32), read_fonts::ReadError> {
    let upem = font.head()?.units_per_em();
    let hhea = font.hhea()?;
    let mut ascender = i32::from(hhea.ascender().to_i16());
    let mut descender = i32::from(hhea.descender().to_i16());
    if let Ok(os2) = font.os2() {
        if os2
            .fs_selection()
            .contains(SelectionFlags::USE_TYPO_METRICS)
        {
            return Ok((
                upem,
                i32::from(os2.s_typo_ascender()),
                i32::from(os2.s_typo_descender()).saturating_neg(),
            ));
        }
        if ascender == 0 {
            ascender = i32::from(os2.s_typo_ascender());
            if ascender == 0 {
                ascender = i32::from(os2.us_win_ascent());
            }
        }
        if descender == 0 {
            descender = i32::from(os2.s_typo_descender());
            if descender == 0 {
                descender = -i32::from(os2.us_win_descent());
            }
        }
    }
    Ok((upem, ascender, descender.saturating_neg()))
}

/// The `wght` axis user-space range from a variable face's fvar, or
/// `None` when the face is static or has no weight axis.
pub(super) fn wght_range(font: &FontRef<'_>) -> Option<(f64, f64)> {
    let fvar = font.fvar().ok()?;
    let axes = fvar.axes().ok()?;
    let axis = axes.iter().find(|axis| axis.axis_tag() == WGHT)?;
    Some((
        axis.min_value().to_f64(),
        axis.max_value().to_f64(),
    ))
}

pub(super) fn missing(file: &str, cause: &dyn std::fmt::Display) -> EngineError {
    EngineError::UnsupportedContent {
        detail: format!("font missing: {file} ({cause})"),
    }
}

impl std::fmt::Debug for LoadedFace {
    // Hand-written: `Font` has no `Debug`, and it is fully determined
    // by the other fields anyway.
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("LoadedFace")
            .field("upem", &self.upem)
            .field("ascender", &self.ascender)
            .field("descender", &self.descender)
            .field("collection_index", &self.collection_index)
            .field("axes", &self.axes)
            .finish_non_exhaustive()
    }
}
