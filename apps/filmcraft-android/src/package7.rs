//! Package 7 (formats / interchange), ported from the original desktop
//! export and interchange (`crates/export`, `crates/interchange`,
//! `crates/engine/src/previews.rs` in storytold/filmcraft). The phone
//! panel is the original's Media / Interchange export re-expressed for
//! touch: presets are chips, files go through SAF, mouse commands become
//! touch gestures. Every action calls the same engine command the
//! original applies (`file.exportMedia`, `file.exportInterchange`,
//! `file.exportAaf/Omf`, `file.import`, `jobs.*`,
//! `sequence.renderInToOut/renderBar/deleteRenderFiles`).
//!
//! Exports run as engine jobs in the background: the panel polls
//! `jobs.list`, shows progress and can cancel, and editing continues
//! while a job runs (the job renders a snapshot of the project).

use filmcraft_engine::Session;
use serde_json::{Value, json};

use crate::edits::ex;
use crate::{MobileError, model};

/// One export preset of the original, as a chip on the phone.
#[derive(Debug, Clone, uniffi::Record)]
pub struct FormatInfo {
    /// Engine format id (`file.exportMedia` `format`), or the
    /// interchange id for `kind == "interchange"`.
    pub id: String,
    pub label: String,
    /// File extension without the dot.
    pub ext: String,
    pub mime: String,
    /// video | audio | sequence | interchange
    pub kind: String,
    pub note: String,
    /// False when this preset cannot run on the active sequence
    /// (DNxHR HQ over Ana's limits); the row shows why and does not tap.
    pub available: bool,
    pub unavailable_reason: String,
}

fn fmt(id: &str, label: &str, ext: &str, mime: &str, kind: &str, note: &str) -> FormatInfo {
    FormatInfo { id: id.into(), label: label.into(), ext: ext.into(), mime: mime.into(), kind: kind.into(), note: note.into(), available: true, unavailable_reason: String::new() }
}

/// The formats the engine really encodes, as presets. HEVC/AV1 are not
/// listed: the engine has no built-in encoder for them (a platform
/// hardware encoder would have to register one), so offering them
/// would be a decorative button.
pub fn formats() -> Vec<FormatInfo> {
    vec![
        fmt("h264", "H.264 MP4", "mp4", "video/mp4", "video", "H.264 + AAC, for sharing"),
        fmt("prores", "ProRes 422 HQ", "mov", "video/quicktime", "video", "Apple ProRes 422 HQ + PCM"),
        fmt("mxf-op1a", "ProRes MXF", "mxf", "application/mxf", "video", "MXF OP1a, ProRes + PCM"),
        fmt("dnxhr-hq", "DNxHR HQ", "mxf", "application/mxf", "video", "MXF OP1a, DNxHR HQ + PCM · max 1080p30, 1m05s"),
        fmt("png", "PNG sequence", "zip", "application/zip", "sequence", "One PNG per frame, zipped"),
        fmt("gif", "Animated GIF", "gif", "image/gif", "video", "Animated GIF"),
        fmt("wav", "WAV audio", "wav", "audio/wav", "audio", "The mix as WAV"),
        fmt("xml", "FCP7 XML", "xml", "application/xml", "interchange", "Final Cut Pro 7 XML"),
        fmt("fcpxml", "FCPXML", "fcpxml", "application/xml", "interchange", "Final Cut Pro X XML"),
        fmt("otio", "OTIO", "otio", "application/json", "interchange", "OpenTimelineIO"),
        fmt("aaf", "AAF", "aaf", "application/octet-stream", "interchange", "Advanced Authoring Format"),
        fmt("omf", "OMF", "omf", "application/octet-stream", "interchange", "Open Media Framework"),
    ]
}

/// The `file.exportMedia` format and extra params for a preset id
/// (ProRes / MXF / DNxHR profiles); the caller adds path, range,
/// frame size and frame rate. Unknown ids pass through so the engine
/// refuses them with a clear error.
pub(crate) fn media_format_params(format: &str) -> (String, &'static [(&'static str, &'static str)]) {
    match format {
        "prores" => ("prores".to_string(), &[("proresProfile", "hq")]),
        "mxf-op1a" => ("mxf-op1a".to_string(), &[("mxfVideoCodec", "proRes"), ("proresProfile", "hq")]),
        "dnxhr-hq" => ("mxf-op1a".to_string(), &[("mxfVideoCodec", "dnxhr"), ("dnxProfile", "hq")]),
        _ => (format.to_string(), &[]),
    }
}

/// Ana's hard limits for DNxHR HQ: at most Full HD, at most 30 fps,
/// at most 1 minute 5 seconds. Over any of them the preset is simply
/// not available — no silent downscale, no trimmed export.
pub const DNXHR_MAX_WIDTH: u32 = 1920;
pub const DNXHR_MAX_HEIGHT: u32 = 1080;
pub const DNXHR_MAX_FPS: i64 = 30;
pub const DNXHR_MAX_SECONDS: i64 = 65;

/// Why DNxHR HQ cannot export the active sequence, or `None` when it can.
pub fn dnxhr_block_reason(s: &Session) -> Option<String> {
    let (_, seq) = match model::sequence(s) {
        Ok(v) => v,
        Err(_) => return Some("DNxHR HQ unavailable: no sequence.".into()),
    };
    let st = &seq.settings;
    let mut over: Vec<String> = Vec::new();
    if st.width > DNXHR_MAX_WIDTH || st.height > DNXHR_MAX_HEIGHT {
        over.push(format!("{}x{} is over Full HD 1920x1080", st.width, st.height));
    }
    let rate = st.frame_rate;
    if rate.den > 0 && rate.num > DNXHR_MAX_FPS * rate.den {
        over.push(format!("{:.2} fps is over 30 fps", rate.num as f64 / rate.den as f64));
    }
    let dur = seq.duration();
    if dur.0 > DNXHR_MAX_SECONDS * filmcraft_time::TICKS_PER_SECOND {
        over.push(format!("{:.1}s is over 1m05s", dur.seconds()));
    }
    if over.is_empty() {
        None
    } else {
        Some(format!("DNxHR HQ unavailable: {}. Limit: 1080p, 30 fps, 1m05s.", over.join("; ")))
    }
}

/// The preset list for the active sequence: DNxHR HQ carries its
/// availability (and the reason) so the panel can disable the row.
pub fn formats_for(s: &Session) -> Vec<FormatInfo> {
    let reason = dnxhr_block_reason(s);
    formats()
        .into_iter()
        .map(|mut f| {
            if f.id == "dnxhr-hq" {
                if let Some(r) = &reason {
                    f.available = false;
                    f.unavailable_reason = r.clone();
                }
            }
            f
        })
        .collect()
}

/// One background job (export or render preview), as `jobs.list` reports it.
#[derive(Debug, Clone, uniffi::Record)]
pub struct JobInfo {
    pub id: u64,
    pub label: String,
    /// 0.0 to 1.0.
    pub progress: f64,
    pub finished: bool,
    pub error: Option<String>,
    pub path: String,
}

/// One span of the timeline render bar.
#[derive(Debug, Clone, uniffi::Record)]
pub struct RenderSpan {
    pub start: i64,
    pub end: i64,
    /// none | yellow | red | green, as the original draws it.
    pub state: String,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct RenderBarInfo {
    /// Preview files in the cache.
    pub files: u32,
    pub spans: Vec<RenderSpan>,
}

fn need_timeline(s: &Session) -> Result<(), MobileError> {
    let (_, seq) = model::sequence(s)?;
    if seq.duration() <= filmcraft_time::Tick::ZERO {
        return Err(MobileError::Command("Add something to the timeline before exporting.".into()));
    }
    Ok(())
}

/// Start a background export of `format` to `path`; returns the job.
/// For the PNG sequence `path` is the first frame's name
/// (`frame000.png` style numbering is the engine's).
pub fn start_export(s: &mut Session, format: &str, path: &str) -> Result<u64, MobileError> {
    let info = formats().into_iter().find(|f| f.id == format && f.kind != "interchange")
        .ok_or_else(|| MobileError::Command(format!("Unknown export format {format}.")))?;
    need_timeline(s)?;
    if info.id == "dnxhr-hq" {
        if let Some(reason) = dnxhr_block_reason(s) {
            return Err(MobileError::Command(reason));
        }
    }
    let (engine_format, extra) = media_format_params(&info.id);
    let mut p = json!({
        "path": path, "format": engine_format, "range": "entire", "wait": false,
        "burnCaptions": info.kind == "video",
    });
    for (k, v) in extra {
        p[k] = json!(v);
    }
    let r = ex(s, "file.exportMedia", p)?;
    r["job"].as_u64().ok_or_else(|| MobileError::Command("The export did not start.".into()))
}

/// Every background job, newest state as the engine reports it.
pub fn jobs(s: &mut Session) -> Result<Vec<JobInfo>, MobileError> {
    let v = ex(s, "jobs.list", json!({}))?;
    let mut out = Vec::new();
    for j in v.as_array().cloned().unwrap_or_default() {
        let result = &j["result"];
        out.push(JobInfo {
            id: j["id"].as_u64().unwrap_or(0),
            label: j["label"].as_str().or_else(|| j["name"].as_str()).unwrap_or("Job").to_string(),
            progress: j["progress"].as_f64().unwrap_or(0.0).clamp(0.0, 1.0),
            finished: j["finished"].as_bool().unwrap_or(false),
            error: result.get("error").and_then(Value::as_str).map(str::to_string),
            path: result.get("path").and_then(Value::as_str).unwrap_or_default().to_string(),
        });
    }
    Ok(out)
}

pub fn cancel_job(s: &mut Session, job: u64) -> Result<(), MobileError> {
    ex(s, "jobs.cancel", json!({ "job": job }))?;
    Ok(())
}

/// Export the sequence as interchange (`xml|fcpxml|otio|aaf|omf`; EDL is out by Ana's decision)
/// to `path`, synchronously like the original's File ▸ Export.
pub fn export_interchange(s: &mut Session, format: &str, path: &str) -> Result<(), MobileError> {
    need_timeline(s)?;
    match format {
        "xml" | "fcpxml" | "otio" => {
            ex(s, "file.exportInterchange", json!({ "format": format, "path": path }))?;
        }
        "aaf" => {
            ex(s, "file.exportAaf", json!({ "path": path }))?;
        }
        "omf" => {
            ex(s, "file.exportOmf", json!({ "path": path }))?;
        }
        _ => return Err(MobileError::Command(format!("Unknown interchange format {format}."))),
    }
    Ok(())
}

/// Import an interchange document (XML/FCPXML/OTIO/AAF/OMF) or any
/// media file the engine decodes (MXF, MPEG-TS, WebM/VP9, AV1 in
/// MP4/MKV, image sequences with `image_sequence`). Returns a plain
/// summary. An invalid file is a clear error and changes nothing:
/// the engine only merges a document it could parse.
pub fn import_file(s: &mut Session, path: &str, image_sequence: bool) -> Result<String, MobileError> {
    if path.to_ascii_lowercase().ends_with(".edl") {
        return Err(MobileError::Import("EDL is out of this package by decision.".into()));
    }
    let r = ex(s, "file.import", json!({ "paths": [path], "imageSequence": image_sequence }))?;
    let items = r["items"].as_array().map(Vec::len).unwrap_or(0);
    let sequences = r["sequences"].as_array().map(Vec::len).unwrap_or(0);
    let errors: Vec<String> = r["errors"].as_array().map(|a| a.iter().filter_map(|e| e.as_str().map(str::to_string)).collect()).unwrap_or_default();
    if items == 0 && sequences == 0 {
        let why = if errors.is_empty() { "nothing in that file could be imported".to_string() } else { errors.join("; ") };
        return Err(MobileError::Import(format!("Could not import: {why}")));
    }
    let mut parts = Vec::new();
    if sequences > 0 {
        parts.push(format!("{sequences} sequence{}", if sequences == 1 { "" } else { "s" }));
    }
    if items > 0 {
        parts.push(format!("{items} item{}", if items == 1 { "" } else { "s" }));
    }
    Ok(format!("Imported {}.", parts.join(" and ")))
}

/// The render bar of the active sequence (green/yellow/red spans).
pub fn render_bar(s: &mut Session) -> Result<RenderBarInfo, MobileError> {
    let v = ex(s, "sequence.renderBar", json!({}))?;
    let spans = v["segments"].as_array().cloned().unwrap_or_default().iter().map(|g| RenderSpan {
        start: g["start"].as_i64().unwrap_or(0),
        end: g["end"].as_i64().unwrap_or(0),
        state: g["state"].as_str().unwrap_or("none").to_string(),
    }).collect();
    Ok(RenderBarInfo { files: v["files"].as_u64().unwrap_or(0) as u32, spans })
}

/// Render previews for the whole sequence in the background
/// (Sequence ▸ Render In to Out over the full range when no In/Out is
/// set, as the original); returns the job, or 0 when there was
/// nothing to render.
pub fn render_previews(s: &mut Session) -> Result<u64, MobileError> {
    need_timeline(s)?;
    let r = ex(s, "sequence.renderInToOut", json!({ "wait": false }))?;
    Ok(r["job"].as_u64().unwrap_or(0))
}

/// Delete every render preview file; how many went.
pub fn delete_render_files(s: &mut Session) -> Result<u32, MobileError> {
    let r = ex(s, "sequence.deleteRenderFiles", json!({}))?;
    Ok(r["deleted"].as_u64().unwrap_or(0) as u32)
}

/// The media extensions the engine recognises at import, for the
/// panel's "what can I import" list. Decoders behind them are the
/// engine's own (MXF, MPEG-TS, Matroska/WebM VP8/VP9, AV1, ProRes,
/// DNxHR, H.264/HEVC, APV, MPEG-2…).
pub fn importable_extensions() -> String {
    let mut all: Vec<&str> = Vec::new();
    all.extend(filmcraft_media::VIDEO_EXTENSIONS);
    all.extend(filmcraft_media::AUDIO_EXTENSIONS);
    all.extend(filmcraft_media::STILL_EXTENSIONS);
    all.join(", ")
}
