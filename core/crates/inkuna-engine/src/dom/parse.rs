//! Lenient streaming XHTML → arena parse. Recovery, never rejection, for
//! anything milder than "no root element at all": unclosed inline elements
//! close at their parent's end, stray ampersands and unknown entities stay
//! literal text, mismatched end tags pop to the nearest matching open
//! element or are dropped. Budgets truncate, they never error.

use quick_xml::events::{BytesStart, Event};
use quick_xml::Reader;

use super::arena::{Document, ElementData, ElementName, Node, NodeId, NodeKind, StylesheetSource};
use crate::EngineError;

/// Total arena nodes (elements + text) retained per resource.
pub const MAX_DOM_NODES: usize = 262_144;
/// Sum of text-node bytes retained per resource.
pub const MAX_TEXT_BYTES: usize = 4_194_304;
/// Cap per attribute value; longer values truncate on a char boundary.
pub const MAX_ATTR_BYTES: usize = 4_096;
/// Sum of inline `<style>` bytes retained per resource (linked sheets are
/// budgeted where they are loaded).
pub const MAX_STYLESHEET_BYTES: usize = 1_048_576;
/// Elements deeper than this flatten into their ancestor at this depth.
pub const MAX_DEPTH: usize = 256;
/// Open elements retained for recovery while parsing one resource. This
/// bounds the recovery stack — its memory, and the per-end-tag scan over
/// it — against markup that never closes anything. It is NOT a content
/// budget: past it start tags simply stop pushing frames (see
/// [`Builder::start`]), so the rest of the resource still parses.
///
/// Ordinary markup never approaches it because the optional-end-tag
/// rules below keep a flat `<li>a<li>b…` list one level deep instead of
/// one level per item; what does approach it is nesting, which the
/// [`MAX_DEPTH`] budget has already flattened long before.
pub const MAX_OPEN_ELEMENTS: usize = 4_096;

/// Dropping a frame at [`MAX_OPEN_ELEMENTS`] is only safe because every
/// frame there is already past [`MAX_DEPTH`], hence node-less.
const _: () = assert!(MAX_OPEN_ELEMENTS > MAX_DEPTH);

/// Upper bound on recoverable parse errors before the tree so far is kept
/// as-is; guards against a pathological byte stream that errors forever.
const MAX_PARSE_ERRORS: u32 = 128;

/// One open element: its lowercased local name for end-tag matching, and
/// its arena node — `None` when the element was flattened at [`MAX_DEPTH`].
struct Open {
    local: String,
    node: Option<NodeId>,
}

/// Parses one XHTML resource into an arena [`Document`].
///
/// The bytes are transcoded to UTF-8 first (BOM, then the XML
/// declaration's `encoding`, else UTF-8): quick-xml only accepts UTF-8,
/// and a UTF-16, Latin-1 or Shift_JIS chapter must still lay out.
///
/// Fails closed — [`EngineError::UnsupportedContent`] — only when no root
/// element is decodable at all; anything milder recovers or truncates.
pub fn parse(xhtml: &[u8]) -> Result<Document, EngineError> {
    let xhtml = inkuna_content::decode_xml(xhtml);
    // `from_str` pins the reader to UTF-8, so the now-stale
    // `encoding="..."` the transcoded document still declares is inert.
    let mut reader = Reader::from_str(&xhtml);
    let config = reader.config_mut();
    config.check_end_names = false;
    config.allow_dangling_amp = true;
    let mut buf = Vec::new();

    let mut b = Builder::default();
    let mut errors = 0u32;
    let mut last_error_pos = u64::MAX;

    loop {
        match reader.read_event_into(&mut buf) {
            Ok(Event::Start(e)) => {
                if b.start(&e, false) {
                    break;
                }
            }
            Ok(Event::Empty(e)) => {
                if b.start(&e, true) {
                    break;
                }
            }
            Ok(Event::Text(t)) => {
                if b.text(&t) {
                    break;
                }
            }
            Ok(Event::CData(t)) => {
                if b.text(&t) {
                    break;
                }
            }
            Ok(Event::GeneralRef(r)) => {
                if b.text(&resolve_ref(&r)) {
                    break;
                }
            }
            Ok(Event::End(e)) => b.end(e.local_name().as_ref()),
            Ok(Event::Eof) => break,
            Ok(_) => {}
            Err(_) if b.root.is_none() => {
                return Err(EngineError::UnsupportedContent {
                    detail: "resource is not decodable XML before any element".to_string(),
                });
            }
            Err(_) => {
                // Mid-document error: keep going while the reader still
                // advances, so a localized flaw costs its neighborhood,
                // not the chapter.
                errors += 1;
                let pos = reader.buffer_position();
                if errors > MAX_PARSE_ERRORS || pos == last_error_pos {
                    break;
                }
                last_error_pos = pos;
            }
        }
        buf.clear();
    }

    // An unclosed <style> at EOF: keep the CSS captured so far.
    b.flush_style();
    let Some(root) = b.root else {
        return Err(EngineError::UnsupportedContent {
            detail: "no root element in resource".to_string(),
        });
    };
    Ok(Document {
        nodes: b.nodes,
        root,
        anchors: b.anchors,
        stylesheets: b.stylesheets,
        truncated: b.truncated,
    })
}

#[derive(Default)]
struct Builder {
    nodes: Vec<Node>,
    root: Option<NodeId>,
    anchors: Vec<(String, NodeId)>,
    stylesheets: Vec<StylesheetSource>,
    truncated: bool,
    stack: Vec<Open>,
    text_bytes: usize,
    style_bytes: usize,
    /// Open `script`/`template` elements (their subtrees are dropped).
    skip_depth: u32,
    /// Open elements inside `<head>` (no arena nodes; `<style>`/`<link>`
    /// are scanned for stylesheet sources). `0` = not in head.
    head_depth: u32,
    /// Body of the `<style>` element currently being captured.
    style_text: Option<String>,
}

impl Builder {
    /// Handles a start (or self-closing) tag. Returns `true` when a
    /// budget stopped the parse.
    fn start(&mut self, e: &BytesStart, empty: bool) -> bool {
        let local = e.local_name().as_ref().to_ascii_lowercase();
        // HTML void elements never get an end tag even when written
        // without `/>` (`<meta charset="utf-8">`), so treating their
        // start tags as non-empty would unbalance the head counter and
        // swallow the body.
        let empty = empty || is_void(&local);

        if self.style_text.is_some() {
            if local != "body" {
                return false; // markup inside <style> is not CSS; drop it
            }
            // Recovery: an unclosed <style> reached <body>. Keep the CSS
            // captured so far and parse the body normally.
            self.flush_style();
            self.head_depth = 0;
        }
        if self.skip_depth > 0 {
            if !empty && matches!(local.as_str(), "script" | "template") {
                self.skip_depth += 1;
            }
            return false;
        }
        if matches!(local.as_str(), "script" | "template") {
            if !empty {
                self.skip_depth = 1;
            }
            return false;
        }
        if local == "style" {
            if empty {
                return false;
            }
            self.style_text = Some(String::new());
            if self.head_depth > 0 {
                self.head_depth += 1;
            }
            return false;
        }
        if self.head_depth > 0 {
            if local == "body" {
                // Recovery: <body> always exits head state, even when an
                // unbalanced tag left the counter above zero.
                self.head_depth = 0;
            } else {
                if local == "link" {
                    self.link(e);
                }
                if !empty {
                    self.head_depth += 1;
                }
                return false;
            }
        }
        if local == "head" {
            if !empty {
                self.head_depth = 1;
            }
            return false;
        }

        // HTML's optional end tags. This parser sees plenty of markup
        // that never writes `</li>` or `</p>`; treating each sibling as
        // a child would nest a 5 000-item generated list 5 000 deep,
        // blowing the depth budget and the open-element stack on
        // perfectly ordinary content. Closing implicitly keeps such a
        // list one level deep, which is both what HTML means and what
        // leaves the stack ceiling for genuine runaway nesting.
        let implied = implied_close_set(&local);
        if !implied.is_empty() {
            while self
                .stack
                .last()
                .is_some_and(|open| implied.contains(&open.local.as_str()))
            {
                self.stack.pop();
            }
        }

        // A normal element. Budget first, placement second.
        if self.nodes.len() >= MAX_DOM_NODES {
            self.truncated = true;
            return true;
        }
        // At the open-element ceiling the FRAME is dropped, not the
        // parse: the stack is already far past MAX_DEPTH here, so the
        // frame would carry no arena node and dropping it cannot move
        // `current_parent` — the rest of the resource still lands in the
        // tree instead of vanishing. The cost is pop precision: a later
        // end tag may pop one frame too few, but only among these
        // node-less frames, so the retained tree is unaffected.
        let at_ceiling = self.stack.len() >= MAX_OPEN_ELEMENTS;
        if at_ceiling {
            self.truncated = true;
        }
        if self.stack.len() >= MAX_DEPTH {
            // Flattened: children attach to the ancestor at MAX_DEPTH;
            // an id here still anchors, at that ancestor. The ancestor
            // is looked up only when there IS an id, so the common
            // deep-junk element costs nothing but its name.
            if let Some(id) = attr(e, "id") {
                if let Some(parent) = self.current_parent() {
                    self.anchors.push((id, parent));
                }
            }
            if !empty && !at_ceiling {
                self.stack.push(Open { local, node: None });
            }
            return false;
        }
        let parent = self.current_parent();

        let name = element_name(&local);
        let data = self.element_data(e, name);
        let node = NodeId(self.nodes.len() as u32);
        if let Some(id) = &data.id {
            self.anchors.push((id.to_string(), node));
        }
        self.nodes.push(Node {
            kind: NodeKind::Element(data),
            parent,
            children: Vec::new(),
        });
        if let Some(parent) = parent {
            self.nodes[parent.0 as usize].children.push(node);
        }
        if self.root.is_none() {
            self.root = Some(node);
        }
        if !empty {
            self.stack.push(Open {
                local,
                node: Some(node),
            });
        }
        false
    }

    /// Handles an end tag.
    fn end(&mut self, local: &str) {
        let local = local.to_ascii_lowercase();
        if self.style_text.is_some() {
            if local == "style" {
                self.flush_style();
                self.head_depth = self.head_depth.saturating_sub(1);
            } else if local == "head" {
                // Recovery: an unclosed <style> reached </head>. Keep the
                // CSS captured so far and exit head state entirely.
                self.flush_style();
                self.head_depth = 0;
            }
            return;
        }
        if self.skip_depth > 0 {
            if matches!(local.as_str(), "script" | "template") {
                self.skip_depth -= 1;
            }
            return;
        }
        if self.head_depth > 0 {
            if local == "head" {
                // </head> exits head state even when an unbalanced tag
                // left the counter above one.
                self.head_depth = 0;
            } else {
                self.head_depth -= 1;
            }
            return;
        }
        // Pop to the nearest matching open element; drop if none matches.
        if let Some(at) = self.stack.iter().rposition(|open| open.local == local) {
            self.stack.truncate(at);
        }
    }

    /// Handles character data. Returns `true` when the text budget
    /// stopped the parse.
    fn text(&mut self, text: &str) -> bool {
        if let Some(style) = &mut self.style_text {
            let room = MAX_STYLESHEET_BYTES.saturating_sub(self.style_bytes);
            let kept = truncate_boundary(text, room);
            style.push_str(kept);
            self.style_bytes += kept.len();
            return false;
        }
        if self.skip_depth > 0 || self.head_depth > 0 {
            return false;
        }
        let Some(parent) = self.current_parent() else {
            return false; // prolog whitespace before the root element
        };
        let room = MAX_TEXT_BYTES.saturating_sub(self.text_bytes);
        let kept = truncate_boundary(text, room);
        let over_budget = kept.len() < text.len();
        if !kept.is_empty() {
            self.text_bytes += kept.len();
            // Merge with a preceding text sibling so entity references
            // and markup seams never split one run of characters.
            let last = self.nodes[parent.0 as usize].children.last().copied();
            match last.map(|id| &mut self.nodes[id.0 as usize].kind) {
                Some(NodeKind::Text(existing)) => existing.push_str(kept),
                _ => {
                    if self.nodes.len() >= MAX_DOM_NODES {
                        self.truncated = true;
                        return true;
                    }
                    let node = NodeId(self.nodes.len() as u32);
                    self.nodes.push(Node {
                        kind: NodeKind::Text(kept.to_string()),
                        parent: Some(parent),
                        children: Vec::new(),
                    });
                    self.nodes[parent.0 as usize].children.push(node);
                }
            }
        }
        if over_budget {
            self.truncated = true;
            return true;
        }
        false
    }

    /// Emits the `<style>` body captured so far, if any, as an inline
    /// stylesheet source.
    fn flush_style(&mut self) {
        if let Some(text) = self.style_text.take() {
            self.stylesheets.push(StylesheetSource::Inline(text));
        }
    }

    /// The node new content attaches to: the nearest open element that
    /// has one, else the root (stray content after `</html>`).
    ///
    /// A frame only carries a node when it was pushed below
    /// [`MAX_DEPTH`], so the search never has to look above that index —
    /// which keeps this O(MAX_DEPTH) rather than O(stack depth) on the
    /// deeply nested inputs the ceiling exists for.
    fn current_parent(&self) -> Option<NodeId> {
        let searchable = self.stack.len().min(MAX_DEPTH);
        self.stack[..searchable]
            .iter()
            .rev()
            .find_map(|open| open.node)
            .or(self.root)
    }

    /// Captures a `<link rel="stylesheet" href>` (any case; `type` is
    /// ignored) as a linked stylesheet source.
    fn link(&mut self, e: &BytesStart) {
        let is_stylesheet = attr(e, "rel").is_some_and(|rel| {
            rel.split_ascii_whitespace()
                .any(|word| word.eq_ignore_ascii_case("stylesheet"))
        });
        if !is_stylesheet {
            return;
        }
        if let Some(href) = attr(e, "href") {
            self.stylesheets.push(StylesheetSource::Linked(href));
        }
    }

    /// Extracts the honored attributes of one element.
    fn element_data(&self, e: &BytesStart, name: ElementName) -> ElementData {
        let href = match name {
            ElementName::A => attr(e, "href"),
            ElementName::Img => attr(e, "src"),
            ElementName::Image => attr(e, "href").or_else(|| attr(e, "src")),
            _ => None,
        };
        let dir_rtl = attr(e, "dir").and_then(|dir| {
            if dir.eq_ignore_ascii_case("rtl") {
                Some(true)
            } else if dir.eq_ignore_ascii_case("ltr") {
                Some(false)
            } else {
                None
            }
        });
        ElementData {
            name,
            class: attr(e, "class").map(Into::into),
            id: attr(e, "id").map(Into::into),
            lang: attr(e, "lang").map(Into::into),
            style_attr: attr(e, "style").map(Into::into),
            href: href.map(Into::into),
            dir_rtl,
        }
    }
}

/// An attribute value by lowercase local name (so `xml:lang` matches
/// `lang`), entity-normalized, budgeted to [`MAX_ATTR_BYTES`] on a char
/// boundary.
fn attr(e: &BytesStart, name: &str) -> Option<String> {
    e.attributes().flatten().find_map(|a| {
        if !a.key.local_name().as_ref().eq_ignore_ascii_case(name) {
            return None;
        }
        let value = a.normalized_value(quick_xml::XmlVersion::default()).ok()?;
        Some(truncate_boundary(&value, MAX_ATTR_BYTES).to_string())
    })
}

/// The longest prefix of `text` at most `max` bytes long that ends on a
/// char boundary.
fn truncate_boundary(text: &str, max: usize) -> &str {
    if text.len() <= max {
        return text;
    }
    let mut end = max;
    while end > 0 && !text.is_char_boundary(end) {
        end -= 1;
    }
    &text[..end]
}

/// The HTML void elements: no end tag exists even when the start tag is
/// written without `/>` (EPUB XHTML is HTML-flavored in practice).
fn is_void(local: &str) -> bool {
    matches!(
        local,
        "area"
            | "base"
            | "br"
            | "col"
            | "embed"
            | "hr"
            | "img"
            | "input"
            | "link"
            | "meta"
            | "param"
            | "source"
            | "track"
            | "wbr"
    )
}

/// The open elements a start tag closes implicitly, per HTML's optional
/// end-tag rules — the innermost run of them, popped from the top; the
/// first open element outside the set stops the scan, so a list nested
/// inside a still-open `<ul>` or `<div>` is never disturbed.
///
/// `p` appears in the sets that can enclose it (`<li><p>a<li>b` must
/// close both). Well-formed XHTML writes every end tag, so every one of
/// these elements is already popped by its own end tag and this rule is
/// a no-op there.
fn implied_close_set(local: &str) -> &'static [&'static str] {
    match local {
        "p" => &["p"],
        "li" => &["li", "p"],
        "dd" | "dt" => &["dd", "dt", "p"],
        "option" => &["option"],
        "optgroup" => &["optgroup", "option"],
        "rt" | "rp" => &["rt", "rp"],
        "td" | "th" => &["td", "th", "p"],
        "tr" => &["tr", "td", "th", "p"],
        "thead" | "tbody" | "tfoot" => &["thead", "tbody", "tfoot", "tr", "td", "th", "p"],
        _ => &[],
    }
}

/// Interns an element's lowercased local name via the shared mapping.
fn element_name(local: &str) -> ElementName {
    ElementName::from_tag(local)
}

/// Resolves an entity-reference event: character references, the XML
/// predefined five, and (EPUB XHTML being HTML-flavored in practice) the
/// HTML5 named set. Unresolvable references are kept verbatim so no
/// content silently disappears — mirrors inkuna-content's `xml.rs`.
fn resolve_ref(r: &quick_xml::events::BytesRef) -> String {
    if let Ok(Some(ch)) = r.resolve_char_ref() {
        return ch.to_string();
    }
    let name: &str = r;
    if let Some(resolved) = quick_xml::escape::resolve_predefined_entity(name)
        .or_else(|| quick_xml::escape::resolve_html5_entity(name))
    {
        return resolved.to_string();
    }
    format!("&{name};")
}
