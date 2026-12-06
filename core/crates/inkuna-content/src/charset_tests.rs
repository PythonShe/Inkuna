use std::borrow::Cow;

use encoding_rs::{GBK, SHIFT_JIS, WINDOWS_1252};

use super::*;
use crate::opf::parse_opf;
use crate::toc::parse_ncx;

/// `text` encoded as UTF-16LE with a leading BOM.
fn utf16le_with_bom(text: &str) -> Vec<u8> {
    let mut bytes = vec![0xFF, 0xFE];
    bytes.extend(text.encode_utf16().flat_map(u16::to_le_bytes));
    bytes
}

/// `text` encoded as BOM-less UTF-16BE.
fn utf16be(text: &str) -> Vec<u8> {
    text.encode_utf16().flat_map(u16::to_be_bytes).collect()
}

fn encode(encoding: &'static Encoding, text: &str) -> Vec<u8> {
    let (bytes, _, unmappable) = encoding.encode(text);
    assert!(
        !unmappable,
        "fixture not representable in {}",
        encoding.name()
    );
    bytes.into_owned()
}

#[test]
fn plain_utf8_is_borrowed_unchanged() {
    let xml = r#"<?xml version="1.0" encoding="UTF-8"?><p>月光</p>"#;
    let decoded = decode_xml(xml.as_bytes());
    assert!(matches!(decoded, Cow::Borrowed(_)));
    assert_eq!(decoded, xml);
}

#[test]
fn utf8_bom_is_stripped() {
    let bytes = [b"\xEF\xBB\xBF".as_slice(), "<p>書</p>".as_bytes()].concat();
    assert_eq!(decode_xml(&bytes), "<p>書</p>");
}

#[test]
fn utf16le_with_bom_is_transcoded() {
    let xml = r#"<?xml version="1.0" encoding="UTF-16"?><p>第一章 月光</p>"#;
    assert_eq!(decode_xml(&utf16le_with_bom(xml)), xml);
}

#[test]
fn bomless_utf16be_is_detected_from_the_prolog() {
    let xml = r#"<?xml version="1.0" encoding="UTF-16"?><p>夜</p>"#;
    assert_eq!(decode_xml(&utf16be(xml)), xml);
}

#[test]
fn declared_latin1_is_transcoded() {
    let xml = r#"<?xml version='1.0' encoding = 'ISO-8859-1' ?><p>Les Misérables, café</p>"#;
    // WHATWG maps the ISO-8859-1 label to windows-1252, a superset.
    assert_eq!(decode_xml(&encode(WINDOWS_1252, xml)), xml);
}

#[test]
fn declared_shift_jis_is_transcoded() {
    let xml = r#"<?xml version="1.0" encoding="Shift_JIS"?><p>吾輩は猫である。</p>"#;
    assert_eq!(decode_xml(&encode(SHIFT_JIS, xml)), xml);
}

/// A declaration that claims UTF-16 was itself just read as ASCII, so the
/// label is wrong and the document is decoded as UTF-8.
#[test]
fn ascii_readable_utf16_label_falls_back_to_utf8() {
    let xml = r#"<?xml version="1.0" encoding="UTF-16"?><p>本</p>"#;
    assert_eq!(decode_xml(xml.as_bytes()), xml);
}

#[test]
fn unknown_label_falls_back_to_utf8() {
    let xml = r#"<?xml version="1.0" encoding="x-no-such-charset"?><p>本</p>"#;
    assert_eq!(decode_xml(xml.as_bytes()), xml);
}

/// One malformed byte costs one character, never the document.
#[test]
fn malformed_utf8_is_replaced_not_rejected() {
    let bytes = [b"<p>a".as_slice(), b"\xFF", b"b</p>"].concat();
    assert_eq!(decode_xml(&bytes), "<p>a\u{FFFD}b</p>");
}

/// The OPF path: a Latin-1 package document keeps its accented title.
#[test]
fn latin1_opf_parses_to_the_right_title() {
    let xml = r#"<?xml version="1.0" encoding="ISO-8859-1"?>
<package xmlns="http://www.idpf.org/2007/opf" version="2.0">
  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
    <dc:title>Les Misérables</dc:title><dc:creator>Victor Hugo</dc:creator>
  </metadata>
  <manifest><item id="c1" href="c1.xhtml" media-type="application/xhtml+xml"/></manifest>
  <spine><itemref idref="c1"/></spine>
</package>"#;
    let opf = parse_opf(&decode_xml(&encode(WINDOWS_1252, xml))).unwrap();
    assert_eq!(opf.metadata.title.as_deref(), Some("Les Misérables"));
}

/// The NCX path: a GBK table of contents keeps its CJK labels, and the
/// stale `encoding="GBK"` left in the transcoded prolog is inert.
#[test]
fn gbk_ncx_parses_to_the_right_labels() {
    let xml = r#"<?xml version="1.0" encoding="GBK"?>
<ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1"><navMap>
  <navPoint id="n1"><navLabel><text>第一章 天地玄黄</text></navLabel><content src="c1.xhtml"/></navPoint>
</navMap></ncx>"#;
    let toc = parse_ncx(&decode_xml(&encode(GBK, xml)), "OEBPS/toc.ncx");
    assert_eq!(toc.len(), 1);
    assert_eq!(toc[0].title, "第一章 天地玄黄");
    assert_eq!(toc[0].href, "OEBPS/c1.xhtml");
}
