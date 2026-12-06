//! Character-set detection and transcoding for XML documents (container,
//! OPF, NCX, nav and XHTML content documents).
//!
//! quick-xml reads UTF-8 only and rejects anything else outright, while
//! real EPUBs ship UTF-16 and legacy-encoded (Latin-1, Shift_JIS, GBK,
//! Big5) parts. Every XML byte stream is therefore transcoded here, once,
//! before it reaches a parser. Detection follows XML 1.0 Appendix F in the
//! order that can be trusted: byte order mark, then the byte pattern of a
//! BOM-less UTF-16 `<?xml`, then the declaration's `encoding="..."`,
//! defaulting to UTF-8.

use std::borrow::Cow;

use encoding_rs::{Encoding, REPLACEMENT, UTF_16BE, UTF_16LE, UTF_8};

/// How far into the document the XML declaration's closing `?>` is
/// searched for. A declaration is a few dozen bytes; the bound keeps a
/// declaration-less multi-megabyte chapter from being scanned twice.
const MAX_DECL_BYTES: usize = 1024;

/// Decodes an XML document to UTF-8 text.
///
/// Zero-copy for the common case (valid UTF-8 without a BOM). Malformed
/// sequences become U+FFFD instead of failing the document, so one bad
/// byte costs a character, not a chapter or a whole book.
///
/// The returned text keeps its original declaration (`encoding="GBK"`
/// stays in the prolog); parse it with `quick_xml::Reader::from_str`,
/// which pins the reader to UTF-8 so the stale label is never acted on.
pub fn decode_xml(bytes: &[u8]) -> Cow<'_, str> {
    let (encoding, body) = detect(bytes);
    encoding.decode_without_bom_handling(body).0
}

/// The document's encoding and its bytes with any BOM stripped.
fn detect(bytes: &[u8]) -> (&'static Encoding, &[u8]) {
    if let Some((encoding, bom_len)) = Encoding::for_bom(bytes) {
        return (encoding, &bytes[bom_len..]);
    }
    match bytes {
        [b'<', 0, b'?', 0, ..] => return (UTF_16LE, bytes),
        [0, b'<', 0, b'?', ..] => return (UTF_16BE, bytes),
        _ => {}
    }
    (declared_encoding(bytes).unwrap_or(UTF_8), bytes)
}

/// The encoding named by an ASCII-compatible XML declaration, if any.
fn declared_encoding(bytes: &[u8]) -> Option<&'static Encoding> {
    let head = &bytes[..bytes.len().min(MAX_DECL_BYTES)];
    let decl = head.strip_prefix(b"<?xml")?;
    let decl = &decl[..find(decl, b"?>")?];
    let after = &decl[find(decl, b"encoding")? + b"encoding".len()..];
    let after = after
        .trim_ascii_start()
        .strip_prefix(b"=")?
        .trim_ascii_start();
    let (&quote, rest) = after.split_first()?;
    if quote != b'"' && quote != b'\'' {
        return None;
    }
    let label = &rest[..rest.iter().position(|&b| b == quote)?];
    match Encoding::for_label(label)? {
        // The declaration was just read as ASCII, so the bytes cannot
        // really be UTF-16: the label is wrong (common in converter
        // output) and the document is ASCII-compatible.
        enc if enc == UTF_16LE || enc == UTF_16BE => None,
        // Labels mapped to the replacement encoding (ISO-2022-KR, HZ)
        // would decode the whole document to a single U+FFFD.
        enc if enc == REPLACEMENT => None,
        enc => Some(enc),
    }
}

fn find(haystack: &[u8], needle: &[u8]) -> Option<usize> {
    haystack.windows(needle.len()).position(|w| w == needle)
}

#[cfg(test)]
#[path = "charset_tests.rs"]
mod tests;
