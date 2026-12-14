//! Packages 1-3 (editing, simple audio, caption files) exposed to the phone UI.
//! Every function is one engine command (or a short fixed sequence of them), so
//! undo/redo, saving and export all see the same edit the desktop would make.

use filmcraft_engine::Session;
use filmcraft_project::{ClipId, TrackKind};
use serde_json::json;

use crate::MobileError;
use crate::edits::ex;
use crate::model;

fn select(s: &mut Session, clip: u64) -> Result<(), MobileError> {
    ex(s, "timeline.select", json!({ "clips": [clip] }))?;
    Ok(())
}

/// Fine trim modes for the phone panel. `frames` is signed.
pub(crate) fn fine_trim(s: &mut Session, clip: u64, kind: &str, frames: i64) -> Result<(), MobileError> {
    let rate = s.sequence_rate();
    let delta = rate.tick_of(frames).0;
    match kind {
        // Ripple in/out reuse the main-track trim (already ripple on V1).
        "rippleIn" => {
            crate::edits::trim(s, clip, true, delta)?;
        }
        "rippleOut" => {
            crate::edits::trim(s, clip, false, delta)?;
        }
        "roll" => {
            let (_, seq) = model::sequence(s)?;
            let f = model::find(seq, ClipId(clip)).ok_or_else(|| MobileError::Command("That clip is no longer on the timeline.".into()))?;
            let tracks = if f.kind == TrackKind::Video { &seq.video_tracks } else { &seq.audio_tracks };
            let items = &tracks[f.track].items;
            let pos = items.iter().position(|i| i.id == ClipId(clip)).unwrap_or(0);
            // Roll the cut after this clip, or the cut before it at the end.
            let (left, right) = if pos + 1 < items.len() {
                (items[pos].id.0, items[pos + 1].id.0)
            } else if pos > 0 {
                (items[pos - 1].id.0, items[pos].id.0)
            } else {
                return Err(MobileError::Command("Roll needs a neighbouring clip.".into()));
            };
            ex(s, "timeline.roll", json!({ "left": left, "right": right, "deltaFrames": frames }))?;
        }
        "slip" => {
            ex(s, "timeline.slip", json!({ "clip": clip, "deltaFrames": frames }))?;
        }
        "slide" => {
            ex(s, "timeline.slide", json!({ "clip": clip, "deltaFrames": frames }))?;
        }
        "rateStretch" => {
            ex(s, "timeline.rateStretch", json!({ "clip": clip, "edge": "out", "delta": delta }))?;
        }
        other => return Err(MobileError::Command(format!("Unknown trim mode {other}."))),
    }
    Ok(())
}

pub(crate) fn copy_clip(s: &mut Session, clip: u64) -> Result<u32, MobileError> {
    select(s, clip)?;
    let r = ex(s, "edit.copy", json!({}))?;
    Ok(r["copied"].as_u64().unwrap_or(0) as u32)
}

pub(crate) fn paste(s: &mut Session, insert: bool) -> Result<(), MobileError> {
    ex(s, if insert { "edit.pasteInsert" } else { "edit.paste" }, json!({}))?;
    Ok(())
}

pub(crate) fn ripple_delete(s: &mut Session, clip: u64) -> Result<(), MobileError> {
    ex(s, "edit.rippleDelete", json!({ "clips": [clip] }))?;
    Ok(())
}

/// Close every gap between In and Out (the whole sequence when unset).
pub(crate) fn close_gaps(s: &mut Session) -> Result<(), MobileError> {
    let (_, seq) = model::sequence(s)?;
    if seq.mark_in.is_none() || seq.mark_out.is_none() {
        let end = seq.duration().0;
        ex(s, "markers.markIn", json!({ "time": 0 }))?;
        ex(s, "markers.markOut", json!({ "time": end }))?;
    }
    ex(s, "sequence.closeGap", json!({}))?;
    Ok(())
}

pub(crate) fn add_marker(s: &mut Session, name: String) -> Result<u64, MobileError> {
    let r = ex(s, "markers.add", json!({ "name": name }))?;
    Ok(r["marker"].as_u64().unwrap_or(0))
}

pub(crate) fn edit_marker(s: &mut Session, marker: u64, name: String, comment: String, color: String, duration_frames: i64) -> Result<(), MobileError> {
    ex(
        s,
        "markers.edit",
        json!({ "marker": marker, "name": name, "comment": comment, "color": color, "durationFrames": duration_frames.max(0) }),
    )?;
    Ok(())
}

pub(crate) fn delete_marker(s: &mut Session, marker: u64) -> Result<(), MobileError> {
    // The bundled engine has no markers.delete by id; clear-at-time is its
    // delete. Seek to the marker, clear it, seek back: still one undo step
    // for the deletion itself.
    let (_, seq) = model::sequence(s)?;
    let at = seq.markers.iter().find(|m| m.id.0 == marker).map(|m| m.start.0).ok_or_else(|| MobileError::Command("That marker is gone.".into()))?;
    let back = s.playhead().0;
    ex(s, "playhead.set", json!({ "time": at }))?;
    let r = ex(s, "markers.clearCurrent", json!({}));
    let _ = ex(s, "playhead.set", json!({ "time": back }));
    r?;
    Ok(())
}

pub(crate) fn marker_step(s: &mut Session, next: bool) -> Result<i64, MobileError> {
    ex(s, if next { "markers.goNext" } else { "markers.goPrev" }, json!({}))?;
    Ok(s.playhead().0)
}

pub(crate) fn mark_in_out(s: &mut Session, is_in: bool, clear: bool) -> Result<(), MobileError> {
    let id = match (is_in, clear) {
        (true, false) => "markers.markIn",
        (false, false) => "markers.markOut",
        (true, true) => "markers.clearIn",
        (false, true) => "markers.clearOut",
    };
    ex(s, id, json!({}))?;
    Ok(())
}

pub(crate) fn lift_extract(s: &mut Session, extract: bool) -> Result<(), MobileError> {
    ex(s, if extract { "sequence.extract" } else { "sequence.lift" }, json!({}))?;
    Ok(())
}

/// Three-point edit: the selected clip's own source range (its in point and
/// length) inserted or overwritten at the sequence In point / playhead.
pub(crate) fn three_point(s: &mut Session, clip: u64, insert: bool) -> Result<(), MobileError> {
    let (source_in, duration) = {
        let (_, seq) = model::sequence(s)?;
        let f = model::find(seq, ClipId(clip)).ok_or_else(|| MobileError::Command("That clip is no longer on the timeline.".into()))?;
        (f.clip.source_in.0, f.clip.duration.0)
    };
    ex(s, "source.open", json!({ "clip": clip }))?;
    ex(s, "source.setPlayhead", json!({ "time": source_in }))?;
    ex(s, "markers.markIn", json!({ "target": "source" }))?;
    ex(s, "source.setPlayhead", json!({ "time": source_in + duration }))?;
    ex(s, "markers.markOut", json!({ "target": "source" }))?;
    ex(s, if insert { "source.insert" } else { "source.overwrite" }, json!({}))?;
    Ok(())
}

pub(crate) fn set_linked_selection(s: &mut Session, on: bool) -> Result<(), MobileError> {
    ex(s, "sequence.linkedSelection", json!({ "on": on }))?;
    Ok(())
}

pub(crate) fn set_track_flags(s: &mut Session, track: u64, muted: Option<bool>, solo: Option<bool>, sync_lock: Option<bool>) -> Result<(), MobileError> {
    let mut p = json!({ "track": track });
    if let Some(v) = muted {
        p["muted"] = json!(v);
    }
    if let Some(v) = solo {
        p["solo"] = json!(v);
    }
    if let Some(v) = sync_lock {
        p["syncLock"] = json!(v);
    }
    ex(s, "timeline.setTrack", p)?;
    Ok(())
}

/// Audio gain dialog: mode set|adjust|normalizeMax|normalizeAll, target dB.
pub(crate) fn audio_gain(s: &mut Session, clip: u64, mode: &str, db: f64) -> Result<f64, MobileError> {
    let r = ex(s, "clip.audioGain", json!({ "clips": [clip], "mode": mode, "db": db }))?;
    Ok(r["gainDb"].as_array().and_then(|a| a.first()).and_then(|g| g["gainDb"].as_f64()).unwrap_or(0.0))
}

/// Peak of the clip's sound with its current gain, dBFS (None: no peak data).
pub(crate) fn audio_peak(s: &mut Session, clip: u64) -> Result<Option<f64>, MobileError> {
    let r = ex(s, "clip.audioPeak", json!({ "clips": [clip] }))?;
    Ok(r["peakDb"].as_f64())
}

pub(crate) fn normalize_mix(s: &mut Session, db: f64) -> Result<(), MobileError> {
    ex(s, "sequence.normalizeMixTrack", json!({ "db": db }))?;
    Ok(())
}

/// Constant-power crossfade at the selected clip's head or tail cut.
pub(crate) fn crossfade(s: &mut Session, clip: u64, head: bool, frames: i64) -> Result<(), MobileError> {
    // The phone selects the video clip; the transition lives on its linked
    // audio clip, which is the id the engine looks for on audio tracks.
    let audio_clip = {
        let (_, seq) = model::sequence(s)?;
        let f = model::find(seq, ClipId(clip)).ok_or_else(|| MobileError::Command("That clip is no longer on the timeline.".into()))?;
        model::sound_of(seq, &f).map(|a| a.clip.id.0).ok_or_else(|| MobileError::Command("That clip has no sound to crossfade.".into()))?
    };
    select(s, clip)?;
    ex(
        s,
        "sequence.applyAudioTransition",
        json!({ "clip": audio_clip, "effect": "constant_power", "frames": frames.max(1), "edge": if head { "in" } else { "out" } }),
    )?;
    Ok(())
}

/// Import a caption file (.srt/.vtt/.scc/...) as a new caption track.
pub(crate) fn import_captions(s: &mut Session, path: &str) -> Result<u32, MobileError> {
    let r = ex(s, "captions.import", json!({ "path": path }))?;
    Ok(r["captions"].as_u64().unwrap_or(0) as u32)
}

/// Export the caption track to `path`; format from the extension (srt/vtt/scc).
pub(crate) fn export_captions(s: &mut Session, path: &str) -> Result<u32, MobileError> {
    let r = ex(s, "captions.export", json!({ "path": path }))?;
    Ok(r["captions"].as_u64().unwrap_or(0) as u32)
}
