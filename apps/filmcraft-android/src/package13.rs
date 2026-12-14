//! Package 13 (Canvas Android), ported from the original's Source/Program
//! monitors (`crates/ui-egui/src/panels/monitor*.rs` in storytold/filmcraft)
//! and re-expressed for one phone preview with two faces: Program (the
//! sequence) and Source (the raw project item, with Mark In/Out and
//! Insert/Overwrite). Every action forwards to the same engine commands
//! the desktop monitors apply (`source.open`, `source.setPlayhead`,
//! `markers.markIn`/`markOut` with target "source", `source.insert`,
//! `source.overwrite`, `playhead.nextEdit`/`prevEdit`, `file.exportFrame`),
//! so undo/redo, saving and export see exactly the desktop's edit. The
//! view-only canvas furniture (safe margins, rulers/guides, transparency
//! grid, view zoom/pan, fullscreen, loop) lives in Kotlin, as on the
//! desktop it lives in the panel, not the document.

use filmcraft_engine::Session;
use filmcraft_project::ItemId;
use serde_json::json;

use crate::MobileError;
use crate::edits::ex;

/// The Source face's clip: the raw project item the one phone preview
/// shows when Source is picked, with its own playhead and In/Out marks.
#[derive(Debug, Clone, uniffi::Record)]
pub struct CanvasSourceInfo {
    pub item: u64,
    pub name: String,
    pub width: u32,
    pub height: u32,
    pub has_video: bool,
    pub has_audio: bool,
    /// The shown span (a subclip's range, else the whole media), ticks.
    pub start: i64,
    pub end: i64,
    pub playhead: i64,
    pub mark_in: Option<i64>,
    pub mark_out: Option<i64>,
    pub rate_num: i64,
    pub rate_den: i64,
}

fn info(s: &Session) -> Result<Option<CanvasSourceInfo>, MobileError> {
    let Some(item) = s.state.source_item else { return Ok(None) };
    let view = filmcraft_engine::clip_ops::source_view(s, item)
        .ok_or_else(|| MobileError::Command("That source clip is gone.".into()))?;
    let it = s.project.item(item).ok_or_else(|| MobileError::Command("That source clip is gone.".into()))?;
    let (width, height) = s.project.source_size(item).unwrap_or((0, 0));
    Ok(Some(CanvasSourceInfo {
        item: item.0,
        name: it.name.clone(),
        width,
        height,
        has_video: it.has_video(),
        has_audio: it.has_audio(),
        start: view.start.0,
        end: view.end.0,
        playhead: s.state.source_playhead.0,
        mark_in: view.mark_in.map(|t| t.0),
        mark_out: view.mark_out.map(|t| t.0),
        rate_num: view.rate.num,
        rate_den: view.rate.den,
    }))
}

/// Open a project item in the Source face (the original's Open in Source
/// Monitor); returns what the preview should show.
pub(crate) fn source_open(s: &mut Session, item: u64) -> Result<CanvasSourceInfo, MobileError> {
    if s.project.item(ItemId(item)).is_none() {
        return Err(MobileError::Command("That item is no longer in the project.".into()));
    }
    ex(s, "source.open", json!({ "item": item }))?;
    info(s)?.ok_or_else(|| MobileError::Command("That item cannot open in Source.".into()))
}

/// The Source face as it stands, if a clip is open there.
pub(crate) fn source_info(s: &Session) -> Result<Option<CanvasSourceInfo>, MobileError> {
    info(s)
}

/// Move the Source playhead (ticks, clamped to the shown span by the
/// engine); returns where it landed.
pub(crate) fn source_set_playhead(s: &mut Session, time: i64) -> Result<i64, MobileError> {
    let r = ex(s, "source.setPlayhead", json!({ "time": time }))?;
    Ok(r["time"].as_i64().unwrap_or(time))
}

/// Mark In/Out on the Source clip at its playhead (or clear the mark).
pub(crate) fn source_mark(s: &mut Session, is_in: bool, clear: bool) -> Result<CanvasSourceInfo, MobileError> {
    let id = match (is_in, clear) {
        (true, false) => "markers.markIn",
        (false, false) => "markers.markOut",
        (true, true) => "markers.clearIn",
        (false, true) => "markers.clearOut",
    };
    ex(s, id, json!({ "target": "source" }))?;
    info(s)?.ok_or_else(|| MobileError::Command("No source clip is open.".into()))
}

/// Insert (push everything later) or Overwrite (cover the span) the
/// marked Source range at the sequence In point / playhead — the
/// original monitors' Insert/Overwrite. Returns the new clip ids.
pub(crate) fn source_edit(s: &mut Session, insert: bool) -> Result<Vec<u64>, MobileError> {
    let r = ex(s, if insert { "source.insert" } else { "source.overwrite" }, json!({}))?;
    Ok(r["clips"].as_array().map(|a| a.iter().filter_map(|v| v.as_u64()).collect()).unwrap_or_default())
}

/// Go to the previous/next edit point on the timeline; returns the new
/// program playhead.
pub(crate) fn go_edit(s: &mut Session, next: bool) -> Result<i64, MobileError> {
    ex(s, if next { "playhead.nextEdit" } else { "playhead.prevEdit" }, json!({}))?;
    Ok(s.playhead().0)
}

/// Export Frame: the current frame of the Program or Source face as a
/// PNG at `path` (the Kotlin side copies it to the SAF document the
/// user picked). Returns the frame's width.
pub(crate) fn export_frame(s: &mut Session, source: bool, path: &str) -> Result<u32, MobileError> {
    let target = if source { "source" } else { "program" };
    let r = ex(s, "file.exportFrame", json!({ "target": target, "path": path }))?;
    Ok(r["width"].as_u64().unwrap_or(0) as u32)
}
