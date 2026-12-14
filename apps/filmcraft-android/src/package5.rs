//! Package 5 (effects and keyframes) exposed to the phone UI.
//!
//! The bundled engine already carries the whole effect library, keyframe
//! commands, blend modes and per-effect masks; this module only reads their
//! definitions/instances into UniFFI records and forwards edits to the same
//! engine commands the desktop uses (`effects.*`, `masks.*`), so undo/redo,
//! saving and export see exactly the desktop's edit.

use filmcraft_engine::Session;
use filmcraft_project::{ClipId, EffectKind, Param, ParamKind, ParamValue};
use filmcraft_time::Tick;
use serde_json::json;

use crate::MobileError;
use crate::edits::ex;
use crate::model;

/// One effect the library offers.
#[derive(Debug, Clone, uniffi::Record)]
pub struct FxCatalogInfo {
    pub id: String,
    pub name: String,
    /// Folder path joined with " / ", e.g. "Video Effects / Blur & Sharpen".
    pub category: String,
}

/// One keyframe of a parameter, for the mini graph and navigation.
#[derive(Debug, Clone, uniffi::Record)]
pub struct FxKeyframeInfo {
    /// Media time in ticks (what the engine commands address).
    pub media_time: i64,
    /// Timeline time in ticks (where the playhead goes to visit it).
    pub timeline_time: i64,
    /// Scalar value (x for points).
    pub value: f64,
    /// Second component (y for points, else 0).
    pub value2: f64,
    /// linear | hold | bezier | autoBezier | continuousBezier | easeIn | easeOut
    pub interpolation: String,
}

/// One parameter of an effect instance, as the panel edits it.
#[derive(Debug, Clone, uniffi::Record)]
pub struct FxParamInfo {
    pub id: String,
    pub label: String,
    /// float | angle | point | bool | choice | color | curve | wheel | text | other
    pub kind: String,
    /// Group (twirl) label within the effect, e.g. "Basic Correction"; "" when none.
    pub group: String,
    /// RGBA 0..1 for color params; empty otherwise.
    pub color: Vec<f64>,
    /// Curve control points [x, y] 0..1, or one [x, y] wheel offset -1..1.
    pub points: Vec<Vec<f64>>,
    /// Hue curves read y = 0.5 as neutral on a rainbow baseline.
    pub hue: bool,
    /// Current text for text params; "" otherwise.
    pub text: String,
    /// Current value at the playhead (x for points, 0/1 for bool, index for choice).
    pub value: f64,
    /// Y for points; 0 otherwise.
    pub value2: f64,
    /// Slider range (soft range for floats; degrees for angles; frame px for points).
    pub min: f64,
    pub max: f64,
    pub unit: String,
    pub choices: Vec<String>,
    pub animatable: bool,
    pub animated: bool,
    pub keyframes: Vec<FxKeyframeInfo>,
}

/// One mask on an effect instance.
#[derive(Debug, Clone, uniffi::Record)]
pub struct FxMaskInfo {
    pub index: u32,
    pub name: String,
    pub feather: f64,
    pub opacity: f64,
    pub expansion: f64,
    pub inverted: bool,
    /// none | add | subtract | intersect | lighten | darken | difference
    pub mode: String,
    pub vertices: u32,
}

/// One effect instance on a clip (intrinsic Motion/Opacity included).
#[derive(Debug, Clone, uniffi::Record)]
pub struct FxInstanceInfo {
    /// Index into the clip's effect list (what the commands address).
    pub index: u32,
    pub effect: String,
    pub name: String,
    pub category: String,
    pub enabled: bool,
    pub intrinsic: bool,
    pub params: Vec<FxParamInfo>,
    pub masks: Vec<FxMaskInfo>,
}

/// The video-effect library: every non-intrinsic video effect the engine
/// defines, in definition order (the panel groups/searches).
pub(crate) fn catalog() -> Vec<FxCatalogInfo> {
    filmcraft_project::effect_defs()
        .iter()
        .filter(|d| d.kind == EffectKind::Video && !d.intrinsic)
        .filter(|d| !filmcraft_project::graphic::is_layer_id(d.id))
        .map(|d| FxCatalogInfo { id: d.id.to_string(), name: d.name.to_string(), category: d.category.join(" / ") })
        .collect()
}

fn interp_name(i: filmcraft_project::Interpolation) -> &'static str {
    use filmcraft_project::Interpolation::*;
    match i {
        Linear => "linear",
        Hold => "hold",
        Bezier => "bezier",
        AutoBezier => "autoBezier",
        ContinuousBezier => "continuousBezier",
        EaseIn => "easeIn",
        EaseOut => "easeOut",
    }
}

fn scalar(v: &ParamValue) -> (f64, f64) {
    match v {
        ParamValue::Float(x) => (*x, 0.0),
        ParamValue::Vec2(p) => (p.x, p.y),
        ParamValue::Bool(b) => (if *b { 1.0 } else { 0.0 }, 0.0),
        ParamValue::Choice(c) => (*c as f64, 0.0),
        ParamValue::Color(c) => (c[0] as f64, c[1] as f64),
        _ => (0.0, 0.0),
    }
}

/// Timeline time of a media time on this clip (speed-aware, clamped inside).
fn timeline_of(clip: &filmcraft_project::TrackItem, media: Tick) -> i64 {
    let speed = if clip.speed.abs() < 0.01 { 1.0 } else { clip.speed };
    let t = clip.start.0 as f64 + (media.0 - clip.source_in.0) as f64 / speed;
    (t.round() as i64).clamp(clip.start.0, (clip.start + clip.duration).0)
}

fn param_info(clip: &filmcraft_project::TrackItem, def: &filmcraft_project::ParamDef, p: Option<&Param>, at: Tick, frame: (u32, u32)) -> FxParamInfo {
    let fallback;
    let p = match p {
        Some(p) => p,
        None => {
            fallback = Param::new(def.default.clone());
            &fallback
        }
    };
    let (kind, min, max, unit, choices) = match &def.kind {
        ParamKind::Float { soft_min, soft_max, unit, .. } => ("float", *soft_min, *soft_max, unit.to_string(), Vec::new()),
        ParamKind::Angle => ("angle", -180.0, 180.0, "°".to_string(), Vec::new()),
        ParamKind::Point => ("point", 0.0, frame.0.max(frame.1) as f64, "px".to_string(), Vec::new()),
        ParamKind::Bool => ("bool", 0.0, 1.0, String::new(), Vec::new()),
        ParamKind::Choice(opts) => ("choice", 0.0, opts.len().saturating_sub(1) as f64, String::new(), opts.iter().map(|o| o.to_string()).collect()),
        ParamKind::Color => ("color", 0.0, 1.0, String::new(), Vec::new()),
        ParamKind::Curve { .. } => ("curve", 0.0, 1.0, String::new(), Vec::new()),
        ParamKind::Wheel => ("wheel", -1.0, 1.0, String::new(), Vec::new()),
        ParamKind::Text => ("text", 0.0, 1.0, String::new(), Vec::new()),
        _ => ("other", 0.0, 1.0, String::new(), Vec::new()),
    };
    let current = p.value_at(at);
    let (color, points, text) = match &current {
        ParamValue::Color(c) => (c.iter().map(|v| *v as f64).collect(), Vec::new(), String::new()),
        ParamValue::Curve(pts) => (Vec::new(), pts.iter().map(|p| vec![p[0] as f64, p[1] as f64]).collect(), String::new()),
        ParamValue::Vec2(v) if kind == "wheel" => (Vec::new(), vec![vec![v.x, v.y]], String::new()),
        ParamValue::Text(t) => (Vec::new(), Vec::new(), t.clone()),
        _ => (Vec::new(), Vec::new(), String::new()),
    };
    let hue = matches!(def.kind, ParamKind::Curve { hue: true });
    let (mut value, mut value2) = scalar(&p.value_at(at));
    // Auto points (NaN until resolved) read as the frame centre.
    if kind == "point" {
        if !value.is_finite() {
            value = frame.0 as f64 / 2.0;
        }
        if !value2.is_finite() {
            value2 = frame.1 as f64 / 2.0;
        }
    }
    FxParamInfo {
        id: def.id.to_string(),
        label: def.label.to_string(),
        kind: kind.to_string(),
        group: def.group.unwrap_or_default().to_string(),
        color,
        points,
        hue,
        text,
        value,
        value2,
        min,
        max,
        unit,
        choices,
        animatable: def.animatable,
        animated: p.is_animated(),
        keyframes: p
            .keyframes
            .iter()
            .map(|k| {
                let (v, v2) = scalar(&k.value);
                FxKeyframeInfo {
                    media_time: k.time.0,
                    timeline_time: timeline_of(clip, k.time),
                    value: v,
                    value2: v2,
                    interpolation: interp_name(k.interp).to_string(),
                }
            })
            .collect(),
    }
}

/// Every video effect instance on the clip, intrinsic first-class included,
/// values read at the playhead (pinned inside the clip).
pub(crate) fn clip_effects(s: &Session, clip: u64) -> Result<Vec<FxInstanceInfo>, MobileError> {
    clip_effects_kind(s, clip, EffectKind::Video)
}

/// Every effect instance of one kind on the clip (Package 6 reads the audio
/// ones: intrinsic Volume/Panner plus the applied audio effects).
pub(crate) fn clip_effects_kind(s: &Session, clip: u64, kind: EffectKind) -> Result<Vec<FxInstanceInfo>, MobileError> {
    let (_, seq) = model::sequence(s)?;
    let f = model::find(seq, ClipId(clip)).ok_or_else(|| MobileError::Command("That clip is no longer on the timeline.".into()))?;
    let c = f.clip;
    let frame = (seq.settings.width, seq.settings.height);
    let ph = s.playhead().clamp(c.start, (c.end() - Tick(1)).max(c.start));
    let at = c.source_time_at(ph);
    let mut out = Vec::new();
    for (i, e) in c.effects.iter().enumerate() {
        let Some(def) = e.def() else { continue };
        if def.kind != kind {
            continue;
        }
        out.push(FxInstanceInfo {
            index: i as u32,
            effect: e.effect.clone(),
            name: def.name.to_string(),
            category: def.category.join(" / "),
            enabled: e.enabled,
            intrinsic: def.intrinsic,
            params: def.params.iter().map(|d| param_info(c, d, e.params.get(d.id), at, frame)).collect(),
            masks: e
                .masks
                .iter()
                .enumerate()
                .map(|(mi, m)| FxMaskInfo {
                    index: mi as u32,
                    name: m.name.clone(),
                    feather: m.feather.f64_at(at),
                    opacity: m.opacity.f64_at(at),
                    expansion: m.expansion.f64_at(at),
                    inverted: m.inverted,
                    mode: m.mode.label().to_ascii_lowercase(),
                    vertices: m.path.value_at(at).as_path().map(|p| p.vertices.len() as u32).unwrap_or(0),
                })
                .collect(),
        });
    }
    Ok(out)
}

pub(crate) fn apply(s: &mut Session, clip: u64, effect: &str) -> Result<u32, MobileError> {
    let r = ex(s, "effects.apply", json!({ "clips": [clip], "effect": effect }))?;
    Ok(r["applied"].as_array().and_then(|a| a.first()).and_then(|a| a["index"].as_u64()).unwrap_or(0) as u32)
}

pub(crate) fn remove(s: &mut Session, clip: u64, index: u32) -> Result<(), MobileError> {
    ex(s, "effects.remove", json!({ "clip": clip, "index": index }))?;
    Ok(())
}

pub(crate) fn toggle_enabled(s: &mut Session, clip: u64, index: u32) -> Result<(), MobileError> {
    ex(s, "effects.toggleEnabled", json!({ "clip": clip, "index": index }))?;
    Ok(())
}

pub(crate) fn reset(s: &mut Session, clip: u64, index: u32) -> Result<(), MobileError> {
    ex(s, "effects.reset", json!({ "clip": clip, "index": index }))?;
    Ok(())
}

/// Set one parameter. `kind` says how to encode value/value2 (the panel reads
/// it from [`FxParamInfo`]); the engine still validates type and range.
pub(crate) fn set_param(s: &mut Session, clip: u64, index: u32, param: &str, kind: &str, value: f64, value2: f64, merge: bool) -> Result<(), MobileError> {
    let v = match kind {
        "point" => json!([value, value2]),
        "bool" => json!(value >= 0.5),
        "choice" => json!(value.round().max(0.0) as u64),
        _ => json!(value),
    };
    ex(s, "effects.setParam", json!({ "clip": clip, "effect": index, "param": param, "value": v, "merge": merge }))?;
    Ok(())
}

/// Set a color / curve / wheel parameter (Package 4 editors, also used by
/// any effect with those kinds): color takes one [r, g, b, a] row 0..1,
/// curve its control points [x, y] 0..1, wheel one [x, y] offset -1..1.
pub(crate) fn set_param_points(s: &mut Session, clip: u64, index: u32, param: &str, kind: &str, points: Vec<Vec<f64>>, merge: bool) -> Result<(), MobileError> {
    let v = match kind {
        "color" => {
            let c = points.first().cloned().unwrap_or_default();
            json!([c.first().copied().unwrap_or(0.0), c.get(1).copied().unwrap_or(0.0), c.get(2).copied().unwrap_or(0.0), c.get(3).copied().unwrap_or(1.0)])
        }
        "wheel" => {
            let p = points.first().cloned().unwrap_or_default();
            json!([p.first().copied().unwrap_or(0.0).clamp(-1.0, 1.0), p.get(1).copied().unwrap_or(0.0).clamp(-1.0, 1.0)])
        }
        _ => json!(points),
    };
    ex(s, "effects.setParam", json!({ "clip": clip, "effect": index, "param": param, "value": v, "merge": merge }))?;
    Ok(())
}

/// Toggle animation (the stopwatch) on a parameter.
pub(crate) fn toggle_animation(s: &mut Session, clip: u64, index: u32, param: &str) -> Result<(), MobileError> {
    ex(s, "effects.toggleAnimation", json!({ "clip": clip, "effect": index, "param": param }))?;
    Ok(())
}

/// Add a keyframe at the playhead, or remove the one sitting there (toggle,
/// as the desktop diamond does).
pub(crate) fn keyframe_toggle(s: &mut Session, clip: u64, index: u32, param: &str) -> Result<(), MobileError> {
    ex(s, "effects.addKeyframe", json!({ "clip": clip, "effect": index, "param": param }))?;
    Ok(())
}

pub(crate) fn keyframe_delete(s: &mut Session, clip: u64, index: u32, param: &str, media_time: i64) -> Result<(), MobileError> {
    ex(s, "effects.deleteKeyframe", json!({ "clip": clip, "effect": index, "param": param, "mediaTime": media_time }))?;
    Ok(())
}

pub(crate) fn keyframe_interpolation(s: &mut Session, clip: u64, index: u32, param: &str, media_time: i64, interpolation: &str) -> Result<(), MobileError> {
    ex(
        s,
        "effects.setInterpolation",
        json!({ "clip": clip, "effect": index, "param": param, "mediaTime": media_time, "interpolation": interpolation }),
    )?;
    Ok(())
}

/// Create a mask on an effect instance: shape ellipse|polygon|rectangle, or
/// bezier with a free-drawn path of [x, y] points in clip pixels.
pub(crate) fn mask_add(s: &mut Session, clip: u64, index: u32, shape: &str, path: Vec<Vec<f64>>) -> Result<u32, MobileError> {
    let mut p = json!({ "clip": clip, "effect": index, "shape": shape });
    if shape == "bezier" {
        p["path"] = json!(path);
    }
    let r = ex(s, "masks.add", p)?;
    Ok(r["mask"].as_u64().unwrap_or(0) as u32)
}

pub(crate) fn mask_remove(s: &mut Session, clip: u64, index: u32, mask: u32) -> Result<(), MobileError> {
    ex(s, "masks.remove", json!({ "clip": clip, "effect": index, "mask": mask }))?;
    Ok(())
}

/// Feather/opacity/expansion/inverted/mode in one undo step. Negative
/// feather/opacity means "leave it" (expansion may legitimately be negative,
/// so it is always sent; the panel passes the current value back).
pub(crate) fn mask_set(s: &mut Session, clip: u64, index: u32, mask: u32, feather: f64, opacity: f64, expansion: f64, inverted: bool, mode: &str, merge: bool) -> Result<(), MobileError> {
    let mut p = json!({ "clip": clip, "effect": index, "mask": mask, "expansion": expansion, "inverted": inverted, "mode": mode });
    if feather >= 0.0 {
        p["feather"] = json!(feather);
    }
    if opacity >= 0.0 {
        p["opacity"] = json!(opacity);
    }
    if merge {
        p["merge"] = json!(format!("fxmask:{clip}:{index}:{mask}"));
    }
    ex(s, "masks.set", p)?;
    Ok(())
}

/// Move a whole mask by [dx, dy] clip pixels (the panel's nudge pad).
pub(crate) fn mask_translate(s: &mut Session, clip: u64, index: u32, mask: u32, dx: f64, dy: f64) -> Result<(), MobileError> {
    ex(s, "masks.translate", json!({ "clip": clip, "effect": index, "mask": mask, "delta": [dx, dy] }))?;
    Ok(())
}
