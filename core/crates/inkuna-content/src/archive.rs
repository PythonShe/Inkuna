//! Archive helpers: every read out of the zip goes through here so the
//! per-entry decompression budgets are impossible to bypass.

use std::borrow::Cow;
use std::fs::File;
use std::io::Read;
use std::path::Path;

use crate::{decode_xml, ContentError};

/// Per-entry decompression budget for the XML parts import cannot do
/// without: `container.xml`, the OPF, the nav doc, the NCX. A zip entry's
/// declared uncompressed size is attacker-controlled and the deflate
/// stream itself is unbounded, so the cap is enforced on the read:
/// without it a few-hundred-KB crafted entry inflates to gigabytes and
/// gets the app jetsam-killed on device. The budget bounds only the
/// bytes, NOT the transient: what the parsers *build* from those bytes —
/// manifest items, spine idrefs, TOC entries — runs to roughly 10x the
/// decompressed size, so each parser enforces its own item caps at the
/// push sites (`MAX_MANIFEST_ITEMS`, `MAX_SPINE_ITEMS`,
/// `MAX_TOC_ENTRIES`). A big book's OPF or NCX can legitimately run to
/// megabytes, which is why this byte budget stays generous.
pub(crate) const MAX_XML_ENTRY_BYTES: u64 = 64 * 1024 * 1024;
/// Per-chapter budget on the *write* side: the EPUB writer in
/// `inkuna-format` rejects any converted chapter body over this size, so
/// the EPUBs import produces stay bounded. It is no longer the live
/// bound on production chapter *reads* — since the corpus moved to the
/// engine's projection, those go through [`read_resource`] under the
/// 16 MiB `MAX_RESOURCE_BYTES` — and on the read side it survives only
/// in the test-only `read_spine_entry`, which the archive tests use to
/// pin the capped readers' CJK-safe cap-vs-UTF-8 behavior. A whole
/// large novel's text is a few MB, so 8 MiB for one chapter keeps
/// orders of magnitude of headroom over any honest content.
pub const MAX_SPINE_ENTRY_BYTES: u64 = 8 * 1024 * 1024;
/// Aggregate budget for the text retained for one publication. The
/// per-entry decompression cap bounds a single resource, never the corpus:
/// a spine may reference resources without limit, and the sum is what the
/// device actually pays — every retained byte becomes a persistent
/// `resource_text` row. A very large real novel's full text is a few MB,
/// and even omnibus "complete works" editions stay under ~20 MB, so
/// 32 MiB keeps real headroom over any honest book. The previous 128 MiB
/// was ~25x a huge novel, and measured, it let an 18 KB crafted archive
/// import into a 364 MB data directory; a crafted spine now stops at a
/// quarter of that. Consumed by the import pipeline's corpus extraction
/// and by the TXT converter's decoded-text caps.
pub const MAX_TOTAL_TEXT_BYTES: usize = 32 * 1024 * 1024;
/// Same idea for binary resources — cover art and the engine's images —
/// which never legitimately approach it.
const MAX_RESOURCE_BYTES: u64 = 16 * 1024 * 1024;

/// Reads a mandatory XML part under [`MAX_XML_ENTRY_BYTES`].
pub(crate) fn read_entry(
    archive: &mut zip::ZipArchive<File>,
    name: &str,
) -> Result<String, ContentError> {
    read_entry_capped(archive, name, MAX_XML_ENTRY_BYTES)
}

/// Reads a spine content document under the much tighter
/// [`MAX_SPINE_ENTRY_BYTES`]. Production spine reads go through
/// [`read_resource`] since the corpus moved to the engine's projection;
/// kept for the archive tests that pin the cap's CJK-safe behavior.
#[cfg(test)]
pub(crate) fn read_spine_entry(
    archive: &mut zip::ZipArchive<File>,
    name: &str,
) -> Result<String, ContentError> {
    read_entry_capped(archive, name, MAX_SPINE_ENTRY_BYTES)
}

fn read_entry_capped(
    archive: &mut zip::ZipArchive<File>,
    name: &str,
    cap: u64,
) -> Result<String, ContentError> {
    let entry = open_entry(archive, name)?;
    let mut buf = Vec::new();
    entry.take(cap + 1).read_to_end(&mut buf)?;
    // Cap first, decode second. The capped prefix routinely ends inside a
    // multi-byte character — for CJK content that is the normal case, not
    // an exotic one — and that must surface as the cap rejection it is,
    // not as a decode problem, because the shells route on the variant.
    check_cap(buf.len(), cap, name)?;
    match decode_xml(&buf) {
        Cow::Owned(text) => Ok(text),
        // Already UTF-8: the borrowed text is `buf` minus any leading BOM,
        // so reuse the buffer rather than copy a possibly multi-MB part.
        Cow::Borrowed(text) => {
            let bom_len = buf.len() - text.len();
            buf.drain(..bom_len);
            String::from_utf8(buf).map_err(|e| {
                ContentError::Io(std::io::Error::new(std::io::ErrorKind::InvalidData, e))
            })
        }
    }
}

/// Reads one package-root-relative binary entry — cover art at import,
/// any resource (an image, a stylesheet) for the reader engine — under
/// [`MAX_RESOURCE_BYTES`]. The single enforcement point for bounded
/// binary reads: it does not decode, and an entry inflating past the
/// budget is a cap breach (`ContentError::InvalidPublication`, like
/// every other capped reader here), never materialized in full. Callers
/// degrade on the error where the resource is optional (import keeps
/// going without a cover).
///
/// Cost contract: each call opens the file and re-parses the zip central
/// directory. That is fine for the occasional read (a cover at import,
/// a one-off resource fetch from the shells); a hot path reading many
/// resources — the engine's chapter + stylesheet + per-page asset loads
/// — must not loop over this and uses [`ResourceReader`] instead, which
/// pays the central-directory parse once and then reads through the very
/// same capped path.
pub fn read_resource(epub_path: &Path, href: &str) -> Result<Vec<u8>, ContentError> {
    let mut archive = zip::ZipArchive::new(File::open(epub_path)?)?;
    read_resource_from(&mut archive, href)
}

/// A session-scoped resource reader: one `ZipArchive` handle held open
/// across many reads, for callers that pull a stream of resources out of
/// the same publication (the engine's layout worker, corpus extraction).
///
/// It is a cost optimization ONLY: every read goes through the same
/// [`open_entry`] + [`MAX_RESOURCE_BYTES`] + `check_cap` path as
/// [`read_resource`], so the single-enforcement-point property of this
/// module survives — there is no second place where a budget could drift.
/// Not `Sync`-friendly by design: `read` takes `&mut self`, so callers
/// that need it from a `Fn` closure wrap it in a `RefCell` (the engine
/// worker is single-threaded and non-reentrant).
pub struct ResourceReader {
    archive: zip::ZipArchive<File>,
}

impl ResourceReader {
    /// Opens the archive once. A failure here is the whole publication
    /// being unreadable, not one resource.
    pub fn open(epub_path: &Path) -> Result<Self, ContentError> {
        Ok(Self {
            archive: zip::ZipArchive::new(File::open(epub_path)?)?,
        })
    }

    /// One package-root-relative entry, byte-identical to what
    /// [`read_resource`] would return for the same href.
    pub fn read(&mut self, href: &str) -> Result<Vec<u8>, ContentError> {
        read_resource_from(&mut self.archive, href)
    }
}

/// THE bounded binary read. Both [`read_resource`] and
/// [`ResourceReader::read`] funnel here; nothing else may read a binary
/// entry.
fn read_resource_from(
    archive: &mut zip::ZipArchive<File>,
    href: &str,
) -> Result<Vec<u8>, ContentError> {
    let entry = open_entry(archive, href)?;
    let mut buf = Vec::new();
    entry.take(MAX_RESOURCE_BYTES + 1).read_to_end(&mut buf)?;
    check_cap(buf.len(), MAX_RESOURCE_BYTES, href)?;
    Ok(buf)
}

/// Opens one archive entry, preserving *why* it could not be opened.
/// Only a genuinely absent entry is an invalid publication; an unreadable
/// file (a truncated download, a device error mid-import) is an I/O
/// failure the shells must be able to tell apart from a broken book, and
/// an unsupported compression method or a corrupt central directory is an
/// archive-level fault. Collapsing all three into "missing {name}" made
/// every one of them read as a malformed EPUB.
fn open_entry<'a>(
    archive: &'a mut zip::ZipArchive<File>,
    name: &str,
) -> Result<zip::read::ZipFile<'a, File>, ContentError> {
    archive.by_name(name).map_err(|e| match e {
        zip::result::ZipError::FileNotFound => {
            ContentError::InvalidPublication(format!("missing {name}"))
        }
        zip::result::ZipError::Io(e) => ContentError::Io(e),
        other => ContentError::Archive(format!("cannot read {name}: {other}")),
    })
}

/// Every reader above takes `cap + 1` bytes: a read that stops exactly at
/// the cap is indistinguishable from a silently truncated entry, so the
/// extra byte is what makes the overflow detectable here.
fn check_cap(read: usize, cap: u64, name: &str) -> Result<(), ContentError> {
    if read as u64 > cap {
        return Err(ContentError::InvalidPublication(format!(
            "{name} exceeds the {cap}-byte decompression limit"
        )));
    }
    Ok(())
}

#[cfg(test)]
#[path = "archive_tests.rs"]
mod tests;
