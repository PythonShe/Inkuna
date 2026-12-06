//! The single harfrust pass, owning direction, features, and run
//! orientation. In vertical mode, CJK-class items shape top-to-bottom
//! with `vert`+`vrt2` (the font applies vertical presentation forms)
//! and stay upright; horizontal-script items shape horizontally with
//! the same face and are marked `SidewaysRotated` — their advance is
//! consumed along the vertical line axis and the shells rotate per run.

use std::cell::RefCell;

use unicode_script::Script;

use super::itemize::Item;
use super::shape::{RawGlyph, RunOrientation, ShapeContext};

thread_local! {
    /// One shaping buffer per thread, reused across calls so the hot
    /// path does not allocate its input/output storage per shape.
    static BUFFER: RefCell<harfrust::Buffer> = RefCell::new(harfrust::Buffer::new());
}

/// One harfrust pass over one slice with one face (the registry's
/// cached shaping font, already at the face's variation instance).
/// Clusters are explicit global char offsets.
pub(super) fn shape_once(
    slice: &str,
    start_char: usize,
    font_id: u32,
    item: &Item,
    ctx: &ShapeContext,
) -> (Vec<RawGlyph>, RunOrientation) {
    let upright = ctx.vertical && item_upright(item.script, slice);
    let orientation = if !ctx.vertical || upright {
        RunOrientation::Upright
    } else {
        RunOrientation::SidewaysRotated
    };

    let shaper = harfrust::ShaperFont::new(&ctx.fonts.face(font_id).font);
    let vertical_features = [
        harfrust::Feature::new(harfrust::Tag::new(b"vert"), 1, ..),
        harfrust::Feature::new(harfrust::Tag::new(b"vrt2"), 1, ..),
    ];
    let (direction, features): (_, &[harfrust::Feature]) = if upright {
        (harfrust::Direction::TopToBottom, &vertical_features)
    } else if item.bidi_level % 2 == 1 {
        // Sideways-rotated runs shape HORIZONTALLY with the same face.
        (harfrust::Direction::RightToLeft, &[])
    } else {
        (harfrust::Direction::LeftToRight, &[])
    };
    let language = ctx.lang.and_then(|l| l.parse::<harfrust::Language>().ok());

    BUFFER.with_borrow_mut(|buf| {
        // `reset`, not `clear`: no state from the previous shape may
        // leak into this one (determinism); the allocation is kept.
        buf.reset();
        for (k, ch) in slice.chars().enumerate() {
            buf.push(u32::from(ch), (start_char + k) as u32);
        }
        buf.set_direction(direction);
        buf.set_script(rb_script(item.script));
        buf.set_language(language);
        if let Err(e) = harfrust::shape(
            &shaper,
            buf,
            harfrust::ShapeOptions::new().features(features),
        ) {
            // Unreachable with a set direction and no supplied plan;
            // an empty result keeps the caller's no-glyph path.
            log::warn!("harfrust shaping failed for font {font_id}: {e}");
            return (Vec::new(), orientation);
        }
        let raw = buf
            .glyph_infos()
            .iter()
            .zip(buf.glyph_positions())
            .map(|(info, pos)| RawGlyph {
                glyph_id: info.glyph_id,
                cluster: info.cluster,
                x_advance: pos.x_advance,
                y_advance: pos.y_advance,
                x_offset: pos.x_offset,
                y_offset: pos.y_offset,
            })
            .collect();
        (raw, orientation)
    })
}

/// Whether an item stays upright in vertical writing: the CJK scripts,
/// plus Common/Inherited items made purely of CJK symbols/punctuation,
/// vertical/compat forms, or full-width forms. (Common punctuation
/// adjacent to a real script merged into that script's item at
/// itemization, so this only decides isolated punctuation items.)
fn item_upright(script: Script, slice: &str) -> bool {
    match script {
        Script::Han | Script::Hiragana | Script::Katakana | Script::Hangul | Script::Bopomofo => {
            true
        }
        Script::Common | Script::Inherited => slice.chars().all(upright_char),
        _ => false,
    }
}

/// CJK Symbols and Punctuation, Vertical Forms, CJK Compatibility
/// Forms, Halfwidth and Fullwidth Forms.
fn upright_char(c: char) -> bool {
    matches!(
        c as u32,
        0x3000..=0x303F | 0xFE10..=0xFE1F | 0xFE30..=0xFE4F | 0xFF00..=0xFFEF
    )
}

/// The harfrust script for a unicode-script value, via ISO 15924.
fn rb_script(script: Script) -> Option<harfrust::Script> {
    let bytes: [u8; 4] = script.short_name().as_bytes().try_into().ok()?;
    harfrust::Script::from_iso15924_tag(harfrust::Tag::new(&bytes))
}
