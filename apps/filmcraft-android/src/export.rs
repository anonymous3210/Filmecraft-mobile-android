//! Export from the Export screen: one format, the screen's resolution
//! and frame rate, and quality — the same choices for every format,
//! DNxHR HQ included. Quality is a bit budget per pixel, the engine's
//! adaptive presets: high 0.2, medium 0.1, low 0.05 bits per pixel per
//! frame. ProRes and DNxHR HQ are fixed-profile codecs, so their size
//! is estimated from their ~220 Mb/s at 1080p30 instead.

use filmcraft_engine::Session;
use serde_json::{Value, json};

use crate::edits::ex;
use crate::package7::{DNXHR_MAX_FPS, DNXHR_MAX_HEIGHT, DNXHR_MAX_SECONDS, DNXHR_MAX_WIDTH, media_format_params};
use crate::{MobileError, model};

/// Export quality.
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum ExportQuality {
    Low,
    Medium,
    High,
}

/// What to export: the format (one of the engine's media presets:
/// `h264`, `prores`, `mxf-op1a`, `dnxhr-hq`, `png`, `gif`, `wav`),
/// the short side (720, 1080 or 2160 pixels; the long side follows the
/// frame's aspect), frames per second and quality (H.264 only; the
/// fixed-profile codecs ignore it).
#[derive(Debug, Clone, uniffi::Record)]
pub struct ExportSettings {
    pub short_side: u32,
    pub fps: u32,
    pub quality: ExportQuality,
    pub format: String,
}

/// An export's size and expected file size.
#[derive(Debug, Clone, uniffi::Record)]
pub struct ExportPlan {
    pub width: u32,
    pub height: u32,
    pub bitrate_kbps: u32,
    pub estimated_bytes: u64,
}

/// A running export.
#[derive(Debug, Clone, uniffi::Record)]
pub struct ExportStatus {
    /// 0.0 to 1.0.
    pub progress: f64,
    pub finished: bool,
    /// Set when it failed or was cancelled.
    pub error: Option<String>,
    pub path: String,
}

fn bits_per_pixel(q: ExportQuality) -> f64 {
    match q {
        ExportQuality::High => 0.2,
        ExportQuality::Medium => 0.1,
        ExportQuality::Low => 0.05,
    }
}

fn even(x: f64) -> u32 {
    ((x / 2.0).round() * 2.0).clamp(2.0, 7680.0) as u32
}

/// The frame `settings` exports at, from the sequence's aspect.
fn frame_size(s: &Session, settings: &ExportSettings) -> Result<(u32, u32), MobileError> {
    let (_, seq) = model::sequence(s)?;
    let (w, h) = (f64::from(seq.settings.width.max(1)), f64::from(seq.settings.height.max(1)));
    let short = f64::from(settings.short_side.clamp(144, 4320));
    Ok(if w <= h { (even(short), even(short * h / w)) } else { (even(short * w / h), even(short)) })
}

/// The plan for `settings` on the open sequence.
pub(crate) fn plan(s: &Session, settings: &ExportSettings) -> Result<ExportPlan, MobileError> {
    let (_, seq) = model::sequence(s)?;
    let (width, height) = frame_size(s, settings)?;
    let fps = f64::from(settings.fps.clamp(1, 120));
    let seconds = seq.duration().seconds();
    let (kbps, audio_kbps) = match settings.format.as_str() {
        // ProRes 422 HQ and DNxHR HQ run about 220 Mb/s at 1080p30,
        // scaled by pixels and frames; the quality choice does not apply.
        "prores" | "mxf-op1a" | "dnxhr-hq" => {
            (220_000.0 * f64::from(width) * f64::from(height) * fps / (1920.0 * 1080.0 * 30.0), 1536.0)
        }
        // WAV is sound only: 48 kHz stereo 16-bit PCM.
        "wav" => (0.0, 1536.0),
        _ => (
            (f64::from(width) * f64::from(height) * fps * bits_per_pixel(settings.quality) / 1000.0).max(500.0),
            320.0,
        ),
    };
    let kbps = kbps.max(1.0);
    // video plus sound, and a little for the container
    let estimated = (((kbps + audio_kbps) * 1000.0 / 8.0 * seconds) * 1.02) as u64;
    Ok(ExportPlan { width, height, bitrate_kbps: kbps.round() as u32, estimated_bytes: estimated })
}

/// Why DNxHR HQ cannot export at the resolution and frame rate the
/// Export screen has chosen (plus the sequence's duration), or `None`
/// when it can. Ana's hard limits: at most Full HD, at most 30 fps,
/// at most 1 minute 5 seconds — no silent downscale, no trimmed export.
pub(crate) fn dnxhr_block_reason(s: &Session, settings: &ExportSettings) -> Option<String> {
    let (width, height) = frame_size(s, settings).ok()?;
    let mut over: Vec<String> = Vec::new();
    if width > DNXHR_MAX_WIDTH || height > DNXHR_MAX_HEIGHT {
        over.push(format!("{width}x{height} is over Full HD 1920x1080"));
    }
    if i64::from(settings.fps) > DNXHR_MAX_FPS {
        over.push(format!("{} fps is over 30 fps", settings.fps));
    }
    let dur = model::sequence(s).ok()?.1.duration();
    if dur.0 > DNXHR_MAX_SECONDS * filmcraft_time::TICKS_PER_SECOND {
        over.push(format!("{:.1}s is over 1m05s", dur.seconds()));
    }
    if over.is_empty() {
        None
    } else {
        Some(format!("DNxHR HQ unavailable: {}. Limit: 1080p, 30 fps, 1m05s.", over.join("; ")))
    }
}

/// Start exporting to `path` in the chosen format, at the screen's
/// resolution and frame rate; returns the job to watch.
pub(crate) fn start(s: &mut Session, path: &str, settings: &ExportSettings) -> Result<u64, MobileError> {
    let p = plan(s, settings)?;
    let (_, seq) = model::sequence(s)?;
    if seq.duration() <= filmcraft_time::Tick::ZERO {
        return Err(MobileError::Command("Add something to the timeline before exporting.".into()));
    }
    if settings.format == "dnxhr-hq" {
        if let Some(reason) = dnxhr_block_reason(s, settings) {
            return Err(MobileError::Command(reason));
        }
    }
    let (engine_format, extra) = media_format_params(&settings.format);
    let mut params = json!({
        "path": path, "format": engine_format, "range": "entire", "wait": false,
        "audio": true,
        // captions are part of the picture, as in the preview — except
        // sound-only WAV and the PNG stills, which carry no picture to burn into
        "burnCaptions": !matches!(settings.format.as_str(), "wav" | "png"),
    });
    for (k, v) in extra {
        params[k] = json!(v);
    }
    if settings.format != "wav" {
        params["width"] = json!(p.width);
        params["height"] = json!(p.height);
        params["fps"] = json!(settings.fps);
    }
    if settings.format == "h264" {
        params["bitrateKbps"] = json!(p.bitrate_kbps);
        params["maxBitrateKbps"] = json!(p.bitrate_kbps * 3 / 2);
        params["bitrateMode"] = json!("vbr1Pass");
    }
    let r = ex(s, "file.exportMedia", params)?;
    r["job"].as_u64().ok_or_else(|| MobileError::Command("The export did not start.".into()))
}

/// How export `job` is doing.
pub(crate) fn status(s: &mut Session, job: u64) -> Result<ExportStatus, MobileError> {
    let v = ex(s, "jobs.list", json!({}))?;
    let j = v.as_array().and_then(|a| a.iter().find(|j| j["id"].as_u64() == Some(job))).ok_or_else(|| MobileError::Command("That export is gone.".into()))?;
    let result = &j["result"];
    let error = result.get("error").and_then(Value::as_str).map(str::to_string);
    let path = result.get("path").and_then(Value::as_str).unwrap_or_default().to_string();
    Ok(ExportStatus { progress: j["progress"].as_f64().unwrap_or(0.0).clamp(0.0, 1.0), finished: j["finished"].as_bool().unwrap_or(false), error, path })
}

/// Stop export `job`.
pub(crate) fn cancel(s: &mut Session, job: u64) -> Result<(), MobileError> {
    ex(s, "jobs.cancel", json!({"job": job}))?;
    Ok(())
}
