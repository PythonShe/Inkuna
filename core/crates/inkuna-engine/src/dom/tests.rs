use std::time::{Duration, Instant};

use super::{
    parse, Document, ElementName, NodeId, NodeKind, StylesheetSource, MAX_DEPTH, MAX_DOM_NODES,
    MAX_STYLESHEET_BYTES, MAX_TEXT_BYTES,
};
use crate::test_support::{CJK_HORIZONTAL_DOC, MALFORMED_DOC};
use crate::EngineError;

/// All element nodes with the given name, in document order.
fn find_all(doc: &Document, name: &ElementName) -> Vec<NodeId> {
    (0..doc.nodes.len() as u32)
        .map(NodeId)
        .filter(|&id| doc.element(id).is_some_and(|data| data.name == *name))
        .collect()
}

/// The concatenated text of a subtree, markup seams flattened.
fn subtree_text(doc: &Document, id: NodeId) -> String {
    let mut out = String::new();
    let mut stack = vec![id];
    while let Some(id) = stack.pop() {
        let node = doc.node(id);
        if let NodeKind::Text(text) = &node.kind {
            out.push_str(text);
        }
        for &child in node.children.iter().rev() {
            stack.push(child);
        }
    }
    out
}

#[test]
fn parses_well_formed_cjk_doc() {
    let doc = parse(CJK_HORIZONTAL_DOC.as_bytes()).unwrap();
    assert!(!doc.truncated);

    let paragraphs = find_all(&doc, &ElementName::P);
    assert_eq!(paragraphs.len(), 2);
    assert_eq!(
        subtree_text(&doc, paragraphs[0]),
        "月光洒在窗台上，屋里一片寂静。"
    );
    assert_eq!(
        subtree_text(&doc, paragraphs[1]),
        "他放下手中的书，望向远处的群山。"
    );
    let headings = find_all(&doc, &ElementName::H1);
    assert_eq!(headings.len(), 1);
    assert_eq!(subtree_text(&doc, headings[0]), "第一章");
    // The <title> lives in head and must produce no arena nodes.
    assert!(!subtree_text(&doc, doc.root).contains("中文"));
}

#[test]
fn recovers_unclosed_inline() {
    let doc = parse(MALFORMED_DOC.as_bytes()).unwrap();
    let emphases = find_all(&doc, &ElementName::Em);
    assert_eq!(emphases.len(), 1);
    assert_eq!(
        subtree_text(&doc, emphases[0]),
        "unclosed emphasis runs on."
    );
    // The stray & survives as literal text.
    assert!(subtree_text(&doc, doc.root).contains("Fish & chips."));
}

#[test]
fn skips_script_scans_head() {
    let doc = parse(
        br#"<html><head>
<title>HeadTitle</title>
<link rel="STYLESHEET" type="text/css" href="css/main.css"/>
<style>p { color: red; }</style>
</head>
<body><p>kept</p><script>var dropped = 1;</script></body></html>"#,
    )
    .unwrap();

    assert_eq!(
        doc.stylesheets,
        vec![
            StylesheetSource::Linked("css/main.css".to_string()),
            StylesheetSource::Inline("p { color: red; }".to_string()),
        ]
    );
    let text = subtree_text(&doc, doc.root);
    assert!(text.contains("kept"));
    assert!(!text.contains("dropped"));
    assert!(
        !text.contains("HeadTitle"),
        "head title text leaked: {text}"
    );
}

#[test]
fn anchor_map_collects_ids() {
    let doc = parse(
        br#"<html><body>
<div id="outer"><p id="first">a</p><p>b</p><span id="inner">c</span></div>
<p id="last">d</p>
</body></html>"#,
    )
    .unwrap();

    let ids: Vec<&str> = doc.anchors.iter().map(|(id, _)| id.as_str()).collect();
    assert_eq!(ids, vec!["outer", "first", "inner", "last"]);
    for (id, node) in &doc.anchors {
        assert_eq!(doc.element(*node).unwrap().id.as_deref(), Some(id.as_str()));
    }
}

#[test]
fn node_budget_truncates_not_errors() {
    let mut xhtml = String::from("<html><body>");
    for _ in 0..300_000 {
        xhtml.push_str("<p>x</p>");
    }
    xhtml.push_str("</body></html>");

    let doc = parse(xhtml.as_bytes()).unwrap();
    assert!(doc.truncated);
    assert!(doc.nodes.len() <= MAX_DOM_NODES);
    // The prefix is intact and renderable.
    assert!(!find_all(&doc, &ElementName::P).is_empty());
}

#[test]
fn html_void_tags_in_head_never_swallow_body() {
    // <meta> and <link> written HTML-style, without `/>`: the head must
    // still end at </head> and the body must parse as body.
    let doc = parse(
        br#"<html><head><meta charset="utf-8"><link rel="stylesheet" href="a.css"><title>T</title></head><body><p>body text</p></body></html>"#,
    )
    .unwrap();

    assert!(!doc.truncated);
    let text = subtree_text(&doc, doc.root);
    assert!(
        text.contains("body text"),
        "body swallowed by head: {text:?}"
    );
    assert!(!text.contains('T'), "head title leaked: {text:?}");
    // The HTML-style <link> is still scanned as a stylesheet source.
    assert_eq!(
        doc.stylesheets,
        vec![StylesheetSource::Linked("a.css".to_string())]
    );
    assert_eq!(find_all(&doc, &ElementName::P).len(), 1);
}

#[test]
fn unclosed_style_recovers_at_head_end() {
    // </head> while <style> is still open: the captured CSS is kept and
    // the body parses normally.
    let doc =
        parse(br#"<html><head><style>p { color: red }</head><body><p>after</p></body></html>"#)
            .unwrap();

    assert_eq!(
        doc.stylesheets,
        vec![StylesheetSource::Inline("p { color: red }".to_string())]
    );
    assert!(subtree_text(&doc, doc.root).contains("after"));
    assert_eq!(find_all(&doc, &ElementName::P).len(), 1);
}

#[test]
fn unclosed_style_recovers_at_body_start() {
    // Neither </style> nor </head>: <body> itself is the recovery point.
    let doc =
        parse(br#"<html><head><style>em { font-style: normal }<body><p>kept</p></body></html>"#)
            .unwrap();

    assert_eq!(
        doc.stylesheets,
        vec![StylesheetSource::Inline(
            "em { font-style: normal }".to_string()
        )]
    );
    assert!(subtree_text(&doc, doc.root).contains("kept"));
}

#[test]
fn unclosed_style_flushes_at_eof() {
    let doc = parse(br#"<html><head><style>p { color: red }"#).unwrap();
    assert_eq!(
        doc.stylesheets,
        vec![StylesheetSource::Inline("p { color: red }".to_string())]
    );
}

#[test]
fn depth_budget_flattens_and_relocates_ids() {
    const NESTED: usize = MAX_DEPTH + 40;
    let mut xhtml = String::from("<html><body>");
    for _ in 0..NESTED {
        xhtml.push_str("<div>");
    }
    xhtml.push_str(r#"<span id="deep">bottom</span>"#);
    for _ in 0..NESTED {
        xhtml.push_str("</div>");
    }
    xhtml.push_str("</body></html>");

    let doc = parse(xhtml.as_bytes()).unwrap();
    // Flattening is silent recovery, not truncation.
    assert!(!doc.truncated);
    // Elements at MAX_DEPTH and beyond produced no arena nodes…
    assert!(doc.nodes.len() <= MAX_DEPTH + 2);
    // …but the flattened text still attaches to the retained ancestor.
    assert!(subtree_text(&doc, doc.root).contains("bottom"));
    assert!(find_all(&doc, &ElementName::Span).is_empty());

    // The flattened span's id relocated onto that ancestor (a div), so
    // the projection's anchor map still resolves it.
    let (id, node) = doc
        .anchors
        .iter()
        .find(|(id, _)| id == "deep")
        .expect("flattened id lost");
    assert_eq!(id, "deep");
    assert_eq!(doc.element(*node).unwrap().name, ElementName::Div);
    assert!(subtree_text(&doc, *node).contains("bottom"));
}

#[test]
fn flat_list_without_end_tags_is_not_truncated() {
    // Generated EPUBs ship lists that never write `</li>`. These are
    // siblings, not 5 000-deep nesting: the whole chapter must survive,
    // every item keeping its own element and its own text.
    const ITEMS: usize = 5_000;
    let mut xhtml = String::from("<html><body><ul>");
    for i in 0..ITEMS {
        xhtml.push_str(&format!("<li>item {i}"));
    }
    xhtml.push_str("</ul></body></html>");

    let doc = parse(xhtml.as_bytes()).unwrap();
    assert!(!doc.truncated, "a flat list is not a budget hazard");
    assert_eq!(find_all(&doc, &ElementName::Li).len(), ITEMS);
    // The last item is present and still its own list item, so nothing
    // was flattened into an ancestor either.
    let last = *find_all(&doc, &ElementName::Li).last().unwrap();
    assert_eq!(subtree_text(&doc, last), format!("item {}", ITEMS - 1));
    // Every item is a child of the one `<ul>`, not of its predecessor.
    let uls = find_all(&doc, &ElementName::Ul);
    assert_eq!(uls.len(), 1);
    assert_eq!(doc.node(uls[0]).children.len(), ITEMS);
}

#[test]
fn unclosed_paragraphs_close_at_the_next_paragraph() {
    let doc = parse(br#"<html><body><p>one<p>two<p>three</body></html>"#).unwrap();

    assert!(!doc.truncated);
    let paras = find_all(&doc, &ElementName::P);
    assert_eq!(paras.len(), 3);
    let texts: Vec<String> = paras.iter().map(|&p| subtree_text(&doc, p)).collect();
    assert_eq!(texts, vec!["one", "two", "three"]);
}

#[test]
fn well_formed_nesting_survives_the_implied_end_rules() {
    // The implied-end rules must never disturb a properly closed
    // nested list — the inner items belong to the inner <ul>.
    let doc = parse(
        br#"<html><body><ul><li>a<ul><li>b</li><li>c</li></ul></li><li>d</li></ul></body></html>"#,
    )
    .unwrap();

    assert!(!doc.truncated);
    let uls = find_all(&doc, &ElementName::Ul);
    assert_eq!(uls.len(), 2);
    assert_eq!(doc.node(uls[0]).children.len(), 2, "outer list has a and d");
    assert_eq!(doc.node(uls[1]).children.len(), 2, "inner list has b and c");
    assert_eq!(subtree_text(&doc, uls[1]), "bc");
}

#[test]
fn open_element_budget_truncates_deep_nesting_promptly() {
    let mut xhtml = String::from("<html><body>");
    for _ in 0..200_000 {
        xhtml.push_str("<div>");
    }
    xhtml.push_str("</body></html>");

    let started = Instant::now();
    let doc = parse(xhtml.as_bytes()).unwrap();
    // That the budget tripped at all is what `truncated` pins, deterministically
    // and independent of the machine. The clock below is only a hang detector
    // for the case where the stack does grow unbounded, so its bound is loose
    // on purpose: a shared CI runner is several times slower than a dev box,
    // and a ceiling tuned tight enough to be meaningful there is a ceiling that
    // fails for no reason.
    assert!(doc.truncated);
    assert!(
        started.elapsed() < Duration::from_secs(10),
        "open-element budget must stop deeply nested input promptly"
    );
}

#[test]
fn text_budget_truncates_not_errors() {
    let body = "a".repeat(MAX_TEXT_BYTES + 16);
    let xhtml = format!("<html><body><p>{body}</p><p>never reached</p></body></html>");

    let doc = parse(xhtml.as_bytes()).unwrap();
    assert!(doc.truncated);
    let total: usize = doc
        .nodes
        .iter()
        .filter_map(|node| match &node.kind {
            NodeKind::Text(text) => Some(text.len()),
            NodeKind::Element(_) => None,
        })
        .sum();
    assert!(total <= MAX_TEXT_BYTES);
    // The kept prefix is intact.
    assert!(subtree_text(&doc, doc.root).starts_with("aaaa"));
}

#[test]
fn stylesheet_budget_truncates_css_keeps_body() {
    let css = "x".repeat(MAX_STYLESHEET_BYTES + 64);
    let xhtml =
        format!("<html><head><style>{css}</style></head><body><p>still here</p></body></html>");

    let doc = parse(xhtml.as_bytes()).unwrap();
    let [StylesheetSource::Inline(kept)] = doc.stylesheets.as_slice() else {
        panic!("expected one inline sheet, got {:?}", doc.stylesheets.len());
    };
    assert_eq!(kept.len(), MAX_STYLESHEET_BYTES);
    // A capped stylesheet never costs the chapter its text.
    assert!(subtree_text(&doc, doc.root).contains("still here"));
}

#[test]
fn garbage_input_fails_closed() {
    let garbage: Vec<u8> = (0..4096u32).map(|i| (i % 251) as u8 | 0x80).collect();
    match parse(&garbage) {
        Err(EngineError::UnsupportedContent { .. }) => {}
        other => panic!("expected UnsupportedContent, got {other:?}"),
    }
}

#[test]
fn attr_budget_truncates_on_char_boundary() {
    let class = "漢".repeat(3000); // 9000 bytes of 3-byte chars
    let xhtml = format!(r#"<html><body><p class="{class}">x</p></body></html>"#);
    let doc = parse(xhtml.as_bytes()).unwrap();

    let p = find_all(&doc, &ElementName::P)[0];
    let kept = doc.element(p).unwrap().class.as_deref().unwrap();
    assert!(kept.len() <= super::MAX_ATTR_BYTES);
    assert!(kept.chars().all(|c| c == '漢'));
    // 4096 is not a multiple of 3: the cut backed up to a boundary.
    assert_eq!(kept.len(), 4095);
}

/// A one-paragraph chapter whose prolog declares `encoding`.
fn chapter(encoding: &str, body: &str) -> String {
    format!(
        r#"<?xml version="1.0" encoding="{encoding}"?>
<html xmlns="http://www.w3.org/1999/xhtml"><head><title>t</title></head>
<body><p>{body}</p></body></html>"#
    )
}

fn only_paragraph_text(bytes: &[u8]) -> String {
    let doc = parse(bytes).unwrap();
    let paragraphs = find_all(&doc, &ElementName::P);
    assert_eq!(paragraphs.len(), 1);
    subtree_text(&doc, paragraphs[0])
}

/// quick-xml reads UTF-8 only; a UTF-16 chapter is transcoded first.
#[test]
fn utf16le_chapter_with_bom_parses() {
    let xml = chapter("UTF-16", "第一章 月光");
    let mut bytes = vec![0xFF, 0xFE];
    bytes.extend(xml.encode_utf16().flat_map(u16::to_le_bytes));
    assert_eq!(only_paragraph_text(&bytes), "第一章 月光");
}

#[test]
fn latin1_chapter_parses() {
    let xml = chapter("ISO-8859-1", "Les Misérables, café");
    // Every char is below U+0100, so Latin-1 is one byte per char.
    let bytes: Vec<u8> = xml.chars().map(|c| u8::try_from(c).unwrap()).collect();
    assert_eq!(only_paragraph_text(&bytes), "Les Misérables, café");
}

/// The transcoded text keeps its stale `encoding="Shift_JIS"` prolog;
/// the parse must not act on it.
#[test]
fn shift_jis_chapter_parses() {
    let xml = chapter("Shift_JIS", "|");
    let (head, tail) = xml.split_once('|').unwrap();
    // "吾輩は猫である。" in Shift_JIS.
    let body = [
        0x8C, 0xE1, 0x94, 0x79, 0x82, 0xCD, 0x94, 0x4C, 0x82, 0xC5, 0x82, 0xA0, 0x82, 0xE9, 0x81,
        0x42,
    ];
    let bytes = [head.as_bytes(), &body, tail.as_bytes()].concat();
    assert_eq!(only_paragraph_text(&bytes), "吾輩は猫である。");
}
