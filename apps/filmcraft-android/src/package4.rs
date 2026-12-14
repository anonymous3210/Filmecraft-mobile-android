//! Package 4 (color): the Lumetri panel and scopes on the phone.
//!
//! The bundled engine already carries the whole Lumetri effect (basic,
//! creative, curves, wheels, HSL secondary, vignette) and `scopes.read`;
//! this module only ensures the effect exists on the clip, toggles/resets
//! its sections through the same engine commands the desktop uses
//! (`lumetri.setSection`, `effects.setParam`) and reads the scopes of the
//! frame at the playhead into records the panel can draw. Parameter values
//! themselves ride the Package 5 bridge (`clip_effects` / `fx_set_param` /
//! `fx_set_param_points`), so keyframes, undo and saving behave alike.

use filmcraft_engine::Session;
use serde_json::{Value, json};

use crate::MobileError;
use crate::edits::ex;
use crate::package5;

/// One scope trace (a channel) split into column ranges: each column is
/// [min, max, mean] in percent, or empty when it holds no samples.
#[derive(Debug, Clone, uniffi::Record)]
pub struct ScopeTraceInfo {
    pub name: String,
    pub columns: Vec<Vec<f64>>,
}

/// Lumetri scopes of the frame at the playhead, ready to draw.
#[derive(Debug, Clone, uniffi::Record)]
pub struct ScopeInfo {
    pub waveform: Vec<ScopeTraceInfo>,
    pub parade: Vec<ScopeTraceInfo>,
    pub hist_r: Vec<u32>,
    pub hist_g: Vec<u32>,
    pub hist_b: Vec<u32>,
    pub hist_y: Vec<u32>,
    /// Densest vectorscope spots as [cb, cr, share], cb/cr in percent
    /// (-50..50 nominal), share 0..1 of the plotted samples.
    pub vector_points: Vec<Vec<f64>>,
    /// Mean chroma [cb, cr] in percent.
    pub vector_mean: Vec<f64>,
}

/// The clip's Lumetri instance index, applying Lumetri Color when missing
/// (one undo step, as the desktop panel does on first open).
pub(crate) fn lumetri_ensure(s: &mut Session, clip: u64) -> Result<u32, MobileError> {
    if let Some(i) = package5::clip_effects(s, clip)?.iter().find(|e| e.effect == "lumetri") {
        return Ok(i.index);
    }
    package5::apply(s, clip, "lumetri")
}

/// One LUT the panel can apply: imported into the project library
/// (`lib:<id>`, source text embedded in the project file) or builtin.
#[derive(Debug, Clone, uniffi::Record)]
pub struct LutInfo {
    /// `lib:<id>` or `builtin:<id>`.
    pub reference: String,
    pub name: String,
    pub builtin: bool,
    /// A builtin meant for the Input LUT slot.
    pub input: bool,
}

/// Imported + builtin LUTs (`lut.list`).
pub(crate) fn lut_list(s: &mut Session) -> Result<Vec<LutInfo>, MobileError> {
    let r = ex(s, "lut.list", json!({}))?;
    let mut out = Vec::new();
    for (key, builtin) in [("library", false), ("builtin", true)] {
        for l in r.get(key).and_then(Value::as_array).into_iter().flatten() {
            out.push(LutInfo {
                reference: l.get("ref").and_then(Value::as_str).unwrap_or_default().to_string(),
                name: l.get("name").and_then(Value::as_str).unwrap_or_default().to_string(),
                builtin,
                input: l.get("input").and_then(Value::as_bool).unwrap_or(false),
            });
        }
    }
    Ok(out)
}

fn lut_command(slot: &str) -> Result<&'static str, MobileError> {
    match slot {
        "input" => Ok("lumetri.setInputLut"),
        "look" => Ok("lumetri.setLook"),
        _ => Err(MobileError::Command(format!("unknown LUT slot `{slot}`"))),
    }
}

/// Apply a library/builtin LUT to a slot ("input" | "look"); "" clears it.
pub(crate) fn lumetri_set_lut(s: &mut Session, clip: u64, slot: &str, reference: &str) -> Result<String, MobileError> {
    let r = ex(s, lut_command(slot)?, json!({ "clip": clip, "lut": reference }))?;
    Ok(r.get("name").and_then(Value::as_str).unwrap_or_default().to_string())
}

/// Import a .cube (or .3dl) file picked through SAF and apply it to a
/// slot. The engine embeds the LUT source in the project (`lut.import`),
/// so saving/reopening keeps it without the original file or URI.
pub(crate) fn lumetri_import_lut(s: &mut Session, clip: u64, slot: &str, path: &str) -> Result<String, MobileError> {
    let cmd = lut_command(slot)?;
    let lower = path.to_ascii_lowercase();
    if !(lower.ends_with(".cube") || lower.ends_with(".3dl")) {
        return Err(MobileError::Command("Choose a .cube LUT file.".into()));
    }
    let r = ex(s, cmd, json!({ "clip": clip, "path": path }))
        .map_err(|_| MobileError::Command("That file is not a valid .cube LUT.".into()))?;
    Ok(r.get("name").and_then(Value::as_str).unwrap_or_default().to_string())
}

/// Toggle one Lumetri section (basic | creative | curves | wheels | hsl |
/// vignette) through the engine command, which adds Lumetri when missing.
pub(crate) fn lumetri_section(s: &mut Session, clip: u64, section: &str, on: bool) -> Result<(), MobileError> {
    ex(s, "lumetri.setSection", json!({ "clip": clip, "section": section, "on": on }))?;
    Ok(())
}

/// Reset every parameter of one Lumetri group to its default, folded into
/// one undo step by a shared merge key. The section switch itself is left
/// as the user set it.
pub(crate) fn lumetri_reset_section(s: &mut Session, clip: u64, group: &str) -> Result<(), MobileError> {
    let index = lumetri_ensure(s, clip)?;
    let def = filmcraft_project::find_effect("lumetri").ok_or_else(|| MobileError::Command("Lumetri is missing from the engine.".into()))?;
    let merge = format!("lumetri-reset:{clip}:{group}");
    for p in def.params.iter().filter(|p| p.group == Some(group) && !p.id.ends_with("_on")) {
        let v = match &p.default {
            filmcraft_project::ParamValue::Float(x) => json!(x),
            filmcraft_project::ParamValue::Vec2(v) => json!([v.x, v.y]),
            filmcraft_project::ParamValue::Color(c) => json!(c),
            filmcraft_project::ParamValue::Bool(b) => json!(b),
            filmcraft_project::ParamValue::Choice(c) => json!(c),
            filmcraft_project::ParamValue::Text(t) => json!(t),
            filmcraft_project::ParamValue::Curve(pts) => json!(pts),
            filmcraft_project::ParamValue::Path(_) => continue,
        };
        ex(s, "effects.setParam", json!({ "clip": clip, "effect": index, "param": p.id, "value": v, "merge": merge }))?;
    }
    Ok(())
}

fn traces(scope: &Value) -> Vec<ScopeTraceInfo> {
    let Some(traces) = scope.get("traces").and_then(Value::as_object) else { return Vec::new() };
    // Stable channel order for drawing: R, G, B, then the rest by name.
    let mut names: Vec<&String> = traces.keys().collect();
    names.sort_by_key(|n| match n.to_ascii_uppercase().as_str() {
        "R" => 0,
        "G" => 1,
        "B" => 2,
        _ => 3,
    });
    names
        .into_iter()
        .map(|name| {
            let columns = traces[name]
                .as_array()
                .map(|cols| {
                    cols.iter()
                        .map(|c| match (c.get("min").and_then(Value::as_f64), c.get("max").and_then(Value::as_f64), c.get("mean").and_then(Value::as_f64)) {
                            (Some(min), Some(max), Some(mean)) => vec![min, max, mean],
                            _ => Vec::new(),
                        })
                        .collect()
                })
                .unwrap_or_default();
            ScopeTraceInfo { name: name.clone(), columns }
        })
        .collect()
}

fn bins(hist: &Value, key: &str) -> Vec<u32> {
    hist.get(key)
        .and_then(Value::as_array)
        .map(|a| a.iter().map(|v| v.as_u64().unwrap_or(0).min(u32::MAX as u64) as u32).collect())
        .unwrap_or_default()
}

/// Waveform, parade, histogram and vectorscope of the frame at the
/// playhead, computed by the engine (`scopes.read`) from the graded
/// preview picture, so adjustments show up as soon as they are made.
pub(crate) fn scopes(s: &mut Session) -> Result<ScopeInfo, MobileError> {
    let r = ex(
        s,
        "scopes.read",
        json!({ "scopes": ["waveform", "parade", "histogram", "vectorscopeYuv"], "columns": 96, "peaks": 240, "scale": 0.5 }),
    )?;
    let hist = r.get("histogram").cloned().unwrap_or(Value::Null);
    let vector = r.get("vectorscopeYuv").cloned().unwrap_or(Value::Null);
    let vector_points = vector
        .get("peaks")
        .and_then(Value::as_array)
        .map(|peaks| {
            peaks
                .iter()
                .filter_map(|p| Some(vec![p.get("cb")?.as_f64()?, p.get("cr")?.as_f64()?, p.get("share").and_then(Value::as_f64).unwrap_or(0.0)]))
                .collect()
        })
        .unwrap_or_default();
    let vector_mean = vector
        .get("mean")
        .and_then(Value::as_array)
        .map(|m| m.iter().filter_map(Value::as_f64).collect())
        .unwrap_or_default();
    Ok(ScopeInfo {
        waveform: traces(r.get("waveform").unwrap_or(&Value::Null)),
        parade: traces(r.get("parade").unwrap_or(&Value::Null)),
        hist_r: bins(&hist, "r"),
        hist_g: bins(&hist, "g"),
        hist_b: bins(&hist, "b"),
        hist_y: bins(&hist, "y"),
        vector_points,
        vector_mean,
    })
}
