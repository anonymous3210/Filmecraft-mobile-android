//! Package 10 (file / project / media), ported from the original desktop
//! Project panel and Media Browser (`crates/ui-egui/src/panels/project.rs`,
//! `media_browser.rs` in storytold/filmcraft): bins with thumbnails and
//! search, import into a bin, insert an item on the timeline, proxies
//! (create/attach/detach/toggle), relink (one item, or every missing file
//! found in a folder), make offline, save a copy and Project Manager
//! collect. The panels are egui on the desktop, so drawing/gestures are
//! re-expressed for touch in Kotlin (click = tap, right-click = long press);
//! every edit forwards to the same engine commands the original applies
//! (`file.newBin`, `project.moveToBin`, `project.renameBin`,
//! `project.delete`, `project.sort`, `media.createProxies`,
//! `media.attachProxies`, `media.detachProxies`, `media.toggleProxies`,
//! `media.relink`, `media.autoRelink`, `media.makeOffline`,
//! `file.saveCopy`, `file.projectManager`), so undo/redo, saving and
//! export see exactly the desktop's edit.

use std::collections::BTreeMap;

use filmcraft_engine::Session;
use filmcraft_media::MediaKind;
use filmcraft_project::{Bin, BinEntry, ItemId, ItemKind, MediaRef, TrackKind};
use serde_json::{Value, json};

use crate::MobileError;
use crate::edits::{self, ex};

/// One bin in the flattened tree (root first, depth 0).
#[derive(Debug, Clone, uniffi::Record)]
pub struct ProjBinInfo {
    pub id: u64,
    pub name: String,
    /// Parent bin id; the root's parent is itself.
    pub parent: u64,
    pub depth: u32,
    /// Items directly in this bin.
    pub item_count: u32,
}

/// One project item as the Project panel lists it.
#[derive(Debug, Clone, uniffi::Record)]
pub struct ProjItemInfo {
    pub id: u64,
    pub name: String,
    /// The original's Media Type column: Movie, Audio, Still Image,
    /// Sequence, Subclip, Script…
    pub kind: String,
    /// The bin holding it (root id when unfiled).
    pub bin: u64,
    /// Duration, ticks.
    pub duration: i64,
    pub width: u32,
    pub height: u32,
    pub fps: f64,
    pub has_video: bool,
    pub has_audio: bool,
    /// The media file path; "" for sequences/scripts/generators.
    pub path: String,
    /// online | offline | missing | unreadable | generated | "" (not media)
    pub status: String,
    /// Attached proxy path; "" when none.
    pub proxy_path: String,
    pub proxy_online: bool,
    pub label: String,
    /// Import order counter (the panel's Date Created sort).
    pub created: u64,
}

/// The whole Project panel state.
#[derive(Debug, Clone, uniffi::Record)]
pub struct ProjInfo {
    pub name: String,
    pub root_bin: u64,
    pub bins: Vec<ProjBinInfo>,
    pub items: Vec<ProjItemInfo>,
    /// View ▸ Toggle Proxies state.
    pub proxies_enabled: bool,
    /// Media items whose file is missing/unreadable.
    pub missing: u32,
}

fn walk_bins(bin: &Bin, parent: u64, depth: u32, out: &mut Vec<ProjBinInfo>, item_bin: &mut BTreeMap<u64, u64>) {
    let count = bin.children.iter().filter(|c| matches!(c, BinEntry::Item(_))).count() as u32;
    out.push(ProjBinInfo { id: bin.id.0, name: bin.name.clone(), parent, depth, item_count: count });
    for c in &bin.children {
        match c {
            BinEntry::Item(i) => {
                item_bin.insert(i.0, bin.id.0);
            }
            BinEntry::Bin(sub) => walk_bins(sub, bin.id.0, depth + 1, out, item_bin),
        }
    }
}

/// The Project panel rows: every bin and item, with media status from the
/// engine's own `media.status` (the Link Media dialog's source).
pub(crate) fn info(s: &mut Session) -> Result<ProjInfo, MobileError> {
    let status = ex(s, "media.status", json!({}))?;
    let mut by_item: BTreeMap<u64, (String, String, bool)> = BTreeMap::new();
    if let Some(rows) = status.as_array() {
        for r in rows {
            let Some(id) = r["item"].as_u64() else { continue };
            let st = r["status"].as_str().unwrap_or_default().to_string();
            let proxy = r["proxy"]["path"].as_str().unwrap_or_default().to_string();
            let proxy_online = r["proxy"]["online"].as_bool().unwrap_or(false);
            by_item.insert(id, (st, proxy, proxy_online));
        }
    }
    let pr = &s.project;
    let mut bins = Vec::new();
    let mut item_bin = BTreeMap::new();
    walk_bins(&pr.root, pr.root.id.0, 0, &mut bins, &mut item_bin);
    let mut missing = 0u32;
    let mut items = Vec::new();
    for it in pr.items.values() {
        // the source-graphic canvas is not a Project panel row in the original
        if matches!(it.kind, ItemKind::Graphic { .. }) {
            continue;
        }
        let (width, height, path) = match &it.kind {
            ItemKind::Media(m) => {
                let (w, h) = m.info.video.as_ref().map(|v| (v.width, v.height)).unwrap_or((0, 0));
                let p = match &m.media {
                    MediaRef::File { path } => path.clone(),
                    MediaRef::Generator(_) => String::new(),
                };
                (w, h, p)
            }
            ItemKind::Sequence(seq) => (seq.settings.width, seq.settings.height, String::new()),
            ItemKind::AdjustmentLayer { width, height, .. } => (*width, *height, String::new()),
            _ => (0, 0, String::new()),
        };
        let rate = it.frame_rate();
        let (status, proxy_path, proxy_online) = by_item.get(&it.id.0).cloned().unwrap_or_default();
        if status == "missing" || status == "unreadable" {
            missing += 1;
        }
        items.push(ProjItemInfo {
            id: it.id.0,
            name: it.name.clone(),
            kind: it.type_label().to_string(),
            bin: item_bin.get(&it.id.0).copied().unwrap_or(pr.root.id.0),
            duration: it.duration().0,
            width,
            height,
            fps: rate.num as f64 / rate.den.max(1) as f64,
            has_video: it.has_video(),
            has_audio: it.has_audio(),
            path,
            status,
            proxy_path,
            proxy_online,
            label: it.label.name().to_string(),
            created: it.created,
        });
    }
    Ok(ProjInfo {
        name: pr.name.clone(),
        root_bin: pr.root.id.0,
        bins,
        items,
        proxies_enabled: s.prefs.media.enable_proxies,
        missing,
    })
}

/// File ▸ New ▸ Bin, inside `parent` (the root when `parent` is the root id).
pub(crate) fn new_bin(s: &mut Session, name: &str, parent: u64) -> Result<u64, MobileError> {
    let name = if name.trim().is_empty() { "New Bin" } else { name.trim() };
    let r = ex(s, "file.newBin", json!({ "name": name, "parent": parent }))?;
    r["bin"].as_u64().ok_or_else(|| MobileError::Command("The bin could not be made.".into()))
}

pub(crate) fn rename_bin(s: &mut Session, bin: u64, name: &str) -> Result<(), MobileError> {
    ex(s, "project.renameBin", json!({ "bin": bin, "name": name.trim() }))?;
    Ok(())
}

/// Clear (Delete) a bin — with everything in it, as the original — or an
/// item. Media a sequence still uses is made offline instead of deleted,
/// exactly as the desktop's Clear does.
pub(crate) fn delete(s: &mut Session, id: u64) -> Result<(), MobileError> {
    ex(s, "project.select", json!({ "items": [id] }))?;
    ex(s, "project.delete", json!({ "items": [id] }))?;
    Ok(())
}

/// Move an item (or a bin) into `bin`; the root id unfiles it.
pub(crate) fn move_to_bin(s: &mut Session, id: u64, bin: u64) -> Result<(), MobileError> {
    let target = if bin == s.project.root.id.0 { Value::Null } else { json!(bin) };
    ex(s, "project.moveToBin", json!({ "items": [id], "bin": target }))?;
    Ok(())
}

/// The panel's column sort ("Name", "Media Type", "Duration", "Date Created"…).
pub(crate) fn sort(s: &mut Session, column: &str, descending: bool) -> Result<(), MobileError> {
    ex(s, "project.sort", json!({ "column": column, "descending": descending }))?;
    Ok(())
}

/// Import files into the project and file them in `bin`; their item ids.
pub(crate) fn import_to_bin(s: &mut Session, paths: Vec<String>, bin: u64) -> Result<Vec<u64>, MobileError> {
    let items = edits::import(s, &paths)?;
    if bin != s.project.root.id.0 && !items.is_empty() {
        ex(s, "project.moveToBin", json!({ "items": items, "bin": bin }))?;
    }
    Ok(items)
}

/// Put a project item on the timeline, as dragging it from the Project panel
/// does: picture items insert on V1 at the insert point (linked sound on
/// A1), sound-only items land on a free audio lane at the playhead.
/// Returns the new clip ids.
pub(crate) fn insert_item(s: &mut Session, item: u64) -> Result<Vec<u64>, MobileError> {
    let it = s.project.item(ItemId(item)).ok_or_else(|| MobileError::Command("That item is no longer in the project.".into()))?;
    let audio_only = matches!(&it.kind, ItemKind::Media(m) if m.info.kind == MediaKind::AudioOnly);
    if matches!(it.kind, ItemKind::Script(_)) {
        return Err(MobileError::Command("A script goes on the timeline through its takes, not as a clip.".into()));
    }
    let clips = s.edit_group("Insert from Project", |s| {
        let r = if audio_only {
            let ph = s.playhead();
            let len = s.project.item(ItemId(item)).map(|i| i.duration()).unwrap_or_default();
            let lane = edits::free_lane_index(s, TrackKind::Audio, 1, None, ph, ph + len, None)
                .map_err(|e| filmcraft_engine::EngineError::Other(e.to_string()))?;
            s.execute("timeline.place", json!({ "item": item, "time": ph.0, "track": format!("A{}", lane + 1), "video": false }))?
        } else {
            let at = edits::insert_point(s).map_err(|e| filmcraft_engine::EngineError::Other(e.to_string()))?;
            s.execute("timeline.place", json!({ "item": item, "time": at.0, "track": "V1", "audioTrack": "A1", "insert": true }))?
        };
        Ok::<Vec<u64>, filmcraft_engine::EngineError>(
            r["clips"].as_array().map(|a| a.iter().filter_map(Value::as_u64).collect()).unwrap_or_default(),
        )
    })?;
    if clips.is_empty() {
        return Err(MobileError::Command("That item could not be placed on the timeline.".into()));
    }
    ex(s, "timeline.select", json!({ "clips": [clips[0]] }))?;
    Ok(clips)
}

/// Clip ▸ Proxy ▸ Create Proxies: transcode with a preset into
/// `destination` and attach (waits for the job, so the panel can show the
/// result; the phone has no background-job tray).
pub(crate) fn create_proxy(s: &mut Session, item: u64, preset: &str, destination: &str) -> Result<(), MobileError> {
    ex(
        s,
        "media.createProxies",
        json!({ "items": [item], "preset": preset, "destination": destination, "attach": true, "wait": true }),
    )?;
    Ok(())
}

/// Clip ▸ Proxy ▸ Attach Proxies: point the item at an existing proxy file.
pub(crate) fn attach_proxy(s: &mut Session, item: u64, path: &str) -> Result<(), MobileError> {
    ex(s, "media.attachProxies", json!({ "item": item, "path": path }))?;
    Ok(())
}

pub(crate) fn detach_proxy(s: &mut Session, item: u64) -> Result<(), MobileError> {
    ex(s, "media.detachProxies", json!({ "items": [item] }))?;
    Ok(())
}

/// View ▸ Toggle Proxies. Returns the new state.
pub(crate) fn toggle_proxies(s: &mut Session, enabled: bool) -> Result<bool, MobileError> {
    let r = ex(s, "media.toggleProxies", json!({ "enabled": enabled }))?;
    Ok(r["enabled"].as_bool().unwrap_or(enabled))
}

/// Link Media for one item: reconnect it to `path` (and, as the desktop
/// does, other missing items the same folder now satisfies).
pub(crate) fn relink(s: &mut Session, item: u64, path: &str) -> Result<u32, MobileError> {
    let r = ex(s, "media.relink", json!({ "item": item, "path": path }))?;
    Ok(r["relinked"].as_array().map(|a| a.len() as u32).unwrap_or(0))
}

/// Link Media in bulk: search a folder tree for every missing file.
/// Returns how many were reconnected.
pub(crate) fn auto_relink(s: &mut Session, folder: &str) -> Result<u32, MobileError> {
    let r = ex(s, "media.autoRelink", json!({ "folder": folder }))?;
    Ok(r["relinked"].as_array().map(|a| a.len() as u32).unwrap_or(0))
}

/// File ▸ Make Offline (the file itself is kept).
pub(crate) fn make_offline(s: &mut Session, item: u64) -> Result<(), MobileError> {
    ex(s, "project.select", json!({ "items": [item] }))?;
    ex(s, "media.makeOffline", json!({ "items": [item], "deleteFiles": false }))?;
    Ok(())
}

/// File ▸ Save a Copy: write the project to `path`, keep editing this one.
pub(crate) fn save_copy(s: &mut Session, path: &str) -> Result<(), MobileError> {
    ex(s, "file.saveCopy", json!({ "path": path }))?;
    Ok(())
}

/// Rename the project (the root bin follows, as in the original).
pub(crate) fn rename_project(s: &mut Session, name: &str) -> Result<(), MobileError> {
    let name = name.trim();
    if name.is_empty() {
        return Err(MobileError::Command("The project needs a name.".into()));
    }
    let name = name.to_string();
    s.edit("Rename Project", |pr, _| {
        pr.name = name.clone();
        pr.root.name = name;
        Ok(())
    })?;
    edits::settle(s);
    Ok(())
}

/// File ▸ Project Manager ▸ Collect Files and Copy to New Location: copy
/// the media the sequences use into `destination` with a project pointing
/// at the copies (waits for the job). Returns the destination.
pub(crate) fn collect(s: &mut Session, destination: &str) -> Result<String, MobileError> {
    ex(
        s,
        "file.projectManager",
        json!({ "destination": destination, "mode": "collect", "excludeUnused": false, "includeProxies": true, "wait": true, "overwrite": true }),
    )?;
    Ok(destination.to_string())
}
