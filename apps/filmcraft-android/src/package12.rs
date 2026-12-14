//! Package 12 (free professional timeline), ported from the original desktop
//! Timeline panel (`crates/ui-egui/src/panels/timeline/` in storytold/filmcraft):
//! track headers V<n>/A<n> with lock/output/mute/solo switches, free clip
//! dragging between tracks of a kind (overwrite or insert), track heights and
//! multi-selection. The original panel is egui over the craft-libs Timeline
//! framework, so the drawing/gestures are re-expressed for touch in Kotlin;
//! every edit here forwards to the same engine commands the original applies
//! (`timeline.setTrack`, `sequence.addTracks`, `sequence.deleteTrack`,
//! `timeline.move`, `timeline.select`), so undo/redo, saving and export see
//! exactly the desktop's edit. Track heights follow the original too: one
//! height per kind (video/audio), kept in the sequence's saved view, not an
//! undo step.

use filmcraft_engine::Session;
use filmcraft_project::{SequenceView, TrackKind};
use serde_json::json;

use crate::MobileError;
use crate::edits::ex;
use crate::model;

/// One clip destination of a free drag (the original's `ClipEdit::Move` list).
#[derive(Debug, Clone, uniffi::Record)]
pub struct MoveSpec {
    pub clip: u64,
    /// Destination engine track id.
    pub track: u64,
    /// New start, ticks.
    pub start: i64,
}

/// A header switch: "locked" | "enabled" (eye) | "muted" | "solo" | "syncLock".
pub(crate) fn set_track_switch(s: &mut Session, track: u64, field: &str, on: bool) -> Result<(), MobileError> {
    if !matches!(field, "locked" | "enabled" | "muted" | "solo" | "syncLock") {
        return Err(MobileError::Command(format!("unknown track switch {field}")));
    }
    ex(s, "timeline.setTrack", json!({ "track": track, field: on }))?;
    Ok(())
}

pub(crate) fn rename_track(s: &mut Session, track: u64, name: &str) -> Result<(), MobileError> {
    ex(s, "timeline.setTrack", json!({ "track": track, "name": name.trim() }))?;
    Ok(())
}

/// Add one track of a kind on top (video) / at the bottom (audio), as the
/// original's Add Tracks does; returns the new track's label ("V3"/"A3").
pub(crate) fn add_track(s: &mut Session, audio: bool) -> Result<String, MobileError> {
    let (_, seq) = model::sequence(s)?;
    let n = if audio { seq.audio_tracks.len() } else { seq.video_tracks.len() };
    let p = if audio { json!({ "video": 0, "audio": 1 }) } else { json!({ "video": 1, "audio": 0 }) };
    ex(s, "sequence.addTracks", p)?;
    Ok(format!("{}{}", if audio { "A" } else { "V" }, n + 1))
}

/// Delete a track (its clips go with it, one undo step). The last track of a
/// kind stays: a sequence with no video or no audio track is not editable.
pub(crate) fn delete_track(s: &mut Session, track: u64) -> Result<(), MobileError> {
    let (_, seq) = model::sequence(s)?;
    let kind = seq
        .video_tracks
        .iter()
        .find(|t| t.id.0 == track)
        .map(|_| TrackKind::Video)
        .or_else(|| seq.audio_tracks.iter().find(|t| t.id.0 == track).map(|_| TrackKind::Audio))
        .ok_or_else(|| MobileError::Command("no such track".into()))?;
    let count = if kind == TrackKind::Video { seq.video_tracks.len() } else { seq.audio_tracks.len() };
    if count <= 1 {
        return Err(MobileError::Command("The last track of its kind cannot be deleted.".into()));
    }
    ex(s, "sequence.deleteTrack", json!({ "track": track }))?;
    Ok(())
}

/// The free drag's drop: move every listed clip to (track, start), linked
/// partners following by the same offset (the original's Move edit).
/// `insert` shifts what is in the way instead of overwriting it. A locked
/// source or destination track refuses, as in the original.
pub(crate) fn move_free(s: &mut Session, moves: Vec<MoveSpec>, insert: bool) -> Result<(), MobileError> {
    if moves.is_empty() {
        return Err(MobileError::Command("nothing to move".into()));
    }
    let list: Vec<_> = moves.iter().map(|m| json!({ "clip": m.clip, "track": m.track, "time": m.start.max(0) })).collect();
    ex(s, "timeline.move", json!({ "moves": list, "insert": insert, "linked": true }))?;
    Ok(())
}

/// Replace the selection with `clips` (multi-select mode's taps).
pub(crate) fn select_many(s: &mut Session, clips: Vec<u64>) -> Result<(), MobileError> {
    ex(s, "timeline.select", json!({ "clips": clips }))?;
    Ok(())
}

/// Track height for a kind, in dp, kept in the sequence's saved view (the
/// original's `video_track_h`/`audio_track_h`): survives save/reopen, is not
/// an undo step.
pub(crate) fn set_track_height(s: &mut Session, audio: bool, dp: f64) -> Result<(), MobileError> {
    let (id, _) = model::sequence(s)?;
    let h = dp.clamp(36.0, 160.0) as f32;
    let view = s.state.timeline_views.entry(id).or_insert(SequenceView {
        pps: 40.0,
        scroll: 0.0,
        v_scroll: 0.0,
        a_scroll: 0.0,
        video_track_h: 60.0,
        audio_track_h: 56.0,
    });
    if audio {
        view.audio_track_h = h;
    } else {
        view.video_track_h = h;
    }
    Ok(())
}
