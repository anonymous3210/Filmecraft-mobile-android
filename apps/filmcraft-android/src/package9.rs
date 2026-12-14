//! Package 9 (text and graphics) exposed to the phone UI.
//!
//! The bundled engine already carries graphic clips whose layers are
//! `graphic_text` / `graphic_shape` effect instances with keyframable
//! parameters, plus the `graphics.*` commands and built-in graphics
//! templates. This module reads layers into UniFFI records and forwards
//! edits to those same commands, so undo/redo, saving and export see
//! exactly the desktop's edit. Keyframe operations reuse the Package 5
//! `effects.*` bridge (a layer is an effect instance on the clip).

use filmcraft_engine::Session;
use filmcraft_project::graphic::{SHAPE_OPTS, ensure_layer_uids, layer_display_name, layer_indices};
use filmcraft_project::{ClipId, ItemKind, Param, ParamKind, ParamValue};
use filmcraft_time::Tick;
use serde_json::json;

use crate::MobileError;
use crate::edits::ex;
use crate::model;
use crate::package5::FxKeyframeInfo;

/// Where a graphic layer lives: its clip and its index among the layers.
#[derive(Debug, Clone, uniffi::Record)]
pub struct GfxTarget {
    pub clip: u64,
    pub layer: u32,
}

/// One parameter of a graphic layer, as the panel edits it.
#[derive(Debug, Clone, uniffi::Record)]
pub struct GfxParamInfo {
    pub id: String,
    pub label: String,
    /// Text | Shape | Appearance | Transform ("" when ungrouped).
    pub group: String,
    /// float | angle | point | bool | choice | color | text | other
    pub kind: String,
    /// Current value at the playhead (x for points, 0/1 bool, index choice).
    pub value: f64,
    pub value2: f64,
    pub min: f64,
    pub max: f64,
    pub unit: String,
    pub choices: Vec<String>,
    /// Text value (font, font style, source text, layer name).
    pub text: String,
    /// Colour value as ARGB.
    pub color: u32,
    pub animatable: bool,
    pub animated: bool,
    pub keyframes: Vec<FxKeyframeInfo>,
}

/// One graphic layer (text or shape) on a graphic clip.
#[derive(Debug, Clone, uniffi::Record)]
pub struct GfxLayerInfo {
    /// Index among the clip's graphic layers, 0 = back.
    pub layer: u32,
    /// Index into the clip's effect list (keyframe commands address this).
    pub effect_index: u32,
    /// text | rectangle | ellipse | polygon | path
    pub kind: String,
    pub name: String,
    pub enabled: bool,
    /// The words, for a text layer.
    pub text: String,
    pub params: Vec<GfxParamInfo>,
}

/// A font family on the phone with its styles (weights).
#[derive(Debug, Clone, uniffi::Record)]
pub struct GfxFontInfo {
    pub family: String,
    pub styles: Vec<String>,
}

/// A built-in (or user) graphics template / text style pack.
#[derive(Debug, Clone, uniffi::Record)]
pub struct GfxTemplateInfo {
    pub id: String,
    pub name: String,
    pub category: String,
    pub description: String,
    pub layers: u32,
}

fn argb(c: [f32; 4]) -> u32 {
    let b = |x: f32| (x.clamp(0.0, 1.0) * 255.0).round() as u32;
    (b(c[3]) << 24) | (b(c[0]) << 16) | (b(c[1]) << 8) | b(c[2])
}

fn timeline_of(clip: &filmcraft_project::TrackItem, media: Tick) -> i64 {
    let speed = if clip.speed.abs() < 0.01 { 1.0 } else { clip.speed };
    let t = clip.start.0 as f64 + (media.0 - clip.source_in.0) as f64 / speed;
    (t.round() as i64).clamp(clip.start.0, (clip.start + clip.duration).0)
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
        _ => (0.0, 0.0),
    }
}

fn param_info(clip: &filmcraft_project::TrackItem, def: &filmcraft_project::ParamDef, p: Option<&Param>, at: Tick, frame: (u32, u32)) -> GfxParamInfo {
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
        ParamKind::Text => ("text", 0.0, 1.0, String::new(), Vec::new()),
        _ => ("other", 0.0, 1.0, String::new(), Vec::new()),
    };
    let cur = p.value_at(at);
    let (mut value, mut value2) = scalar(&cur);
    if kind == "point" {
        if !value.is_finite() {
            value = frame.0 as f64 / 2.0;
        }
        if !value2.is_finite() {
            value2 = frame.1 as f64 / 2.0;
        }
    }
    GfxParamInfo {
        id: def.id.to_string(),
        label: def.label.to_string(),
        group: def.group.unwrap_or("").to_string(),
        kind: kind.to_string(),
        value,
        value2,
        min,
        max,
        unit,
        choices,
        text: match &cur {
            ParamValue::Text(t) => t.clone(),
            _ => String::new(),
        },
        color: match &cur {
            ParamValue::Color(c) => argb(*c),
            _ => 0xffff_ffff,
        },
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

/// The sequence frame size, for scaling the pen pad to frame pixels.
pub(crate) fn canvas(s: &Session) -> Result<Vec<u32>, MobileError> {
    let (_, seq) = model::sequence(s)?;
    Ok(vec![seq.settings.width, seq.settings.height])
}

fn is_graphic(s: &Session, clip: u64) -> bool {
    let Ok((_, seq)) = model::sequence(s) else { return false };
    seq.find_item(ClipId(clip)).and_then(|(_, it)| s.project.item(it.item)).is_some_and(|p| matches!(p.kind, ItemKind::Graphic { .. }))
}

/// Every layer of a graphic clip, back to front, values at the playhead.
/// Empty when the clip is not a graphic clip.
pub(crate) fn layers(s: &Session, clip: u64) -> Result<Vec<GfxLayerInfo>, MobileError> {
    if !is_graphic(s, clip) {
        return Ok(Vec::new());
    }
    let (_, seq) = model::sequence(s)?;
    let f = model::find(seq, ClipId(clip)).ok_or_else(|| MobileError::Command("That clip is no longer on the timeline.".into()))?;
    let c = f.clip;
    let frame = (seq.settings.width, seq.settings.height);
    let ph = s.playhead().clamp(c.start, (c.end() - Tick(1)).max(c.start));
    let at = c.source_time_at(ph);
    let mut out = Vec::new();
    for (layer, &ei) in layer_indices(&c.effects).iter().enumerate() {
        let e = &c.effects[ei];
        let Some(def) = e.def() else { continue };
        let text = match e.param("text").map(|p| p.value_at(at)) {
            Some(ParamValue::Text(t)) => t,
            _ => String::new(),
        };
        let kind = if e.effect == filmcraft_project::graphic::TEXT_LAYER {
            "text".to_string()
        } else {
            let k = match e.param("shape").map(|p| p.value_at(at)) {
                Some(ParamValue::Choice(k)) => k as usize,
                _ => 0,
            };
            SHAPE_OPTS.get(k).copied().unwrap_or("Rectangle").to_ascii_lowercase()
        };
        out.push(GfxLayerInfo {
            layer: layer as u32,
            effect_index: ei as u32,
            kind,
            name: layer_display_name(e, layer),
            enabled: e.enabled,
            text,
            params: def.params.iter().map(|d| param_info(c, d, e.params.get(d.id), at, frame)).collect(),
        });
    }
    Ok(out)
}

fn target(r: &serde_json::Value) -> GfxTarget {
    GfxTarget { clip: r["clip"].as_u64().unwrap_or(0), layer: r["layer"].as_u64().unwrap_or(0) as u32 }
}

/// New text layer: into the graphic clip when one is given, else a new
/// graphic clip at the playhead.
pub(crate) fn new_text(s: &mut Session, clip: Option<u64>, text: &str, vertical: bool) -> Result<GfxTarget, MobileError> {
    let (_, seq) = model::sequence(s)?;
    let size = f64::from(seq.settings.width.min(seq.settings.height)) * 0.1;
    let mut p = json!({ "text": if text.trim().is_empty() { "New Text" } else { text }, "size": size, "vertical": vertical });
    if let Some(c) = clip.filter(|c| is_graphic(s, *c)) {
        p["clip"] = json!(c);
    } else {
        p["newClip"] = json!(true);
    }
    Ok(target(&ex(s, "graphics.newText", p)?))
}

/// New shape layer (rectangle | ellipse | polygon) into the graphic clip,
/// or a new graphic clip when none is given.
pub(crate) fn new_shape(s: &mut Session, clip: Option<u64>, shape: &str, sides: f64) -> Result<GfxTarget, MobileError> {
    let mut p = json!({ "shape": shape });
    if let Some(c) = clip.filter(|c| is_graphic(s, *c)) {
        p["clip"] = json!(c);
    }
    let t = target(&ex(s, "graphics.newShape", p)?);
    if shape == "polygon" && sides >= 3.0 {
        ex(s, "graphics.set", json!({ "clip": t.clip, "layer": t.layer, "props": { "sides": sides } }))?;
    }
    Ok(t)
}

/// New pen path layer from points in frame pixels (the pad, scaled).
/// Points become local coordinates around their centroid, which is the
/// layer position, so the drawing lands where it was drawn.
pub(crate) fn new_path(s: &mut Session, clip: Option<u64>, points: Vec<Vec<f64>>) -> Result<GfxTarget, MobileError> {
    let pts: Vec<(f64, f64)> = points.iter().filter_map(|p| Some((*p.first()?, *p.get(1)?))).collect();
    if pts.len() < 3 {
        return Err(MobileError::Command("Draw at least 3 points for a path.".into()));
    }
    let (cx, cy) = (pts.iter().map(|p| p.0).sum::<f64>() / pts.len() as f64, pts.iter().map(|p| p.1).sum::<f64>() / pts.len() as f64);
    let local: Vec<Vec<f64>> = pts.iter().map(|p| vec![p.0 - cx, p.1 - cy]).collect();
    let (w, h) = (
        pts.iter().map(|p| p.0).fold(f64::MIN, f64::max) - pts.iter().map(|p| p.0).fold(f64::MAX, f64::min),
        pts.iter().map(|p| p.1).fold(f64::MIN, f64::max) - pts.iter().map(|p| p.1).fold(f64::MAX, f64::min),
    );
    let mut p = json!({ "shape": "path", "position": [cx, cy], "size": [w.max(1.0), h.max(1.0)], "points": local });
    if let Some(c) = clip.filter(|c| is_graphic(s, *c)) {
        p["clip"] = json!(c);
    }
    Ok(target(&ex(s, "graphics.newShape", p)?))
}

pub(crate) fn delete_layer(s: &mut Session, clip: u64, layer: u32) -> Result<(), MobileError> {
    ex(s, "graphics.deleteLayer", json!({ "clip": clip, "layer": layer }))?;
    Ok(())
}

/// Duplicate a layer in place (offset a little, fresh uid). The engine has
/// no duplicate-layer command, so this clones the layer instance inside
/// one undo step, like the desktop's layer copy.
pub(crate) fn duplicate_layer(s: &mut Session, clip: u64, layer: u32) -> Result<u32, MobileError> {
    let n = s.edit_sequence("Duplicate Graphic Layer", |q, _, st| {
        let (_, it) = q.find_item_mut(ClipId(clip)).ok_or(filmcraft_edit::EditError::NoItem(ClipId(clip)))?;
        let idx = layer_indices(&it.effects);
        let ei = *idx.get(layer as usize).ok_or_else(|| filmcraft_engine::EngineError::Other(format!("no layer {layer}")))?;
        let mut copy = it.effects[ei].clone();
        if let Some(p) = copy.params.get_mut("position") {
            p.map_values(|v| match v {
                ParamValue::Vec2(pos) if pos.x.is_finite() && pos.y.is_finite() => {
                    ParamValue::Vec2(filmcraft_geom::Vec2::new(pos.x + 24.0, pos.y + 24.0))
                }
                other => other,
            });
        }
        it.effects.insert(ei + 1, copy);
        ensure_layer_uids(&mut it.effects);
        let n = layer_indices(&it.effects).len() - 1;
        st.selection = vec![ClipId(clip)];
        st.graphic_layers = vec![(layer as usize + 1).min(n)];
        Ok((layer + 1).min(n as u32))
    })?;
    Ok(n)
}

/// Reorder: to = front | back | forward | backward.
pub(crate) fn arrange_layer(s: &mut Session, clip: u64, layer: u32, to: &str) -> Result<u32, MobileError> {
    let r = ex(s, "graphics.arrangeLayer", json!({ "clip": clip, "layer": layer, "to": to }))?;
    Ok(r["layer"].as_u64().unwrap_or(0) as u32)
}

pub(crate) fn select_layer(s: &mut Session, clip: u64, layer: u32) -> Result<(), MobileError> {
    ex(s, "graphics.selectLayer", json!({ "clip": clip, "layers": [layer] }))?;
    Ok(())
}

pub(crate) fn set_enabled(s: &mut Session, clip: u64, layer: u32, enabled: bool) -> Result<(), MobileError> {
    ex(s, "graphics.set", json!({ "clip": clip, "layer": layer, "props": { "enabled": enabled } }))?;
    Ok(())
}

pub(crate) fn set_text(s: &mut Session, clip: u64, layer: u32, text: &str) -> Result<(), MobileError> {
    ex(s, "graphics.setText", json!({ "clip": clip, "layer": layer, "text": text }))?;
    Ok(())
}

/// Point text <-> paragraph text (box).
pub(crate) fn set_text_type(s: &mut Session, clip: u64, layer: u32, paragraph: bool) -> Result<(), MobileError> {
    ex(s, "graphics.setTextType", json!({ "clip": clip, "layer": layer, "type": if paragraph { "paragraph" } else { "point" } }))?;
    Ok(())
}

/// Set one layer parameter. `kind` says how to encode the value (the panel
/// reads it from [`GfxParamInfo`]); colour rides in `color` as ARGB, text
/// in `text`. Keyframe-aware at the playhead, like the desktop.
#[allow(clippy::too_many_arguments)]
pub(crate) fn set_param(
    s: &mut Session,
    clip: u64,
    layer: u32,
    param: &str,
    kind: &str,
    value: f64,
    value2: f64,
    text: &str,
    color: u32,
    merge: bool,
) -> Result<(), MobileError> {
    let v = match kind {
        "point" => json!([value, value2]),
        "bool" => json!(value >= 0.5),
        "choice" => json!(value.round().max(0.0) as u64),
        "text" => json!(text),
        "color" => {
            let c = |shift: u32| f64::from((color >> shift) & 0xff) / 255.0;
            json!([c(16), c(8), c(0), c(24)])
        }
        _ => json!(value),
    };
    let mut props = serde_json::Map::new();
    props.insert(param.to_string(), v);
    ex(s, "graphics.set", json!({ "clip": clip, "layer": layer, "props": props, "merge": merge }))?;
    Ok(())
}

/// Align the layer to the video frame: left|hcenter|right|top|vcenter|bottom.
pub(crate) fn align_layer(s: &mut Session, clip: u64, layer: u32, how: &str) -> Result<(), MobileError> {
    ex(s, "graphics.align", json!({ "clip": clip, "layers": [layer], "align": how, "to": "frame" }))?;
    Ok(())
}

/// Font families on the phone (bundled + /system/fonts) with their styles.
pub(crate) fn fonts(s: &mut Session) -> Vec<GfxFontInfo> {
    let Ok(v) = s.execute("fonts.list", json!({ "system": true })) else {
        return vec![GfxFontInfo { family: "Inter".into(), styles: vec!["Regular".into()] }];
    };
    let mut out: Vec<GfxFontInfo> = v
        .as_array()
        .map(|a| {
            a.iter()
                .filter_map(|f| {
                    let family = f["family"].as_str()?.to_string();
                    // the phone's per-script Noto families (hundreds) are not title fonts
                    let script = (family.starts_with("Noto Sans ") || family.starts_with("Noto Serif ")) && !family.ends_with(" Display");
                    if script || family.is_empty() {
                        return None;
                    }
                    let styles = f["styles"].as_array().map(|s| s.iter().filter_map(|x| x.as_str().map(str::to_string)).collect()).unwrap_or_default();
                    Some(GfxFontInfo { family, styles })
                })
                .collect()
        })
        .unwrap_or_default();
    out.sort_by_key(|f| f.family.to_lowercase());
    out.dedup_by(|a, b| a.family == b.family);
    out
}

/// Built-in graphics templates (text style packs) the engine ships.
pub(crate) fn templates(s: &mut Session) -> Result<Vec<GfxTemplateInfo>, MobileError> {
    let v = ex(s, "graphics.template.list", json!({}))?;
    Ok(v.as_array()
        .map(|a| {
            a.iter()
                .map(|t| GfxTemplateInfo {
                    id: t["id"].as_str().unwrap_or_default().to_string(),
                    name: t["name"].as_str().unwrap_or_default().to_string(),
                    category: t["category"].as_str().unwrap_or_default().to_string(),
                    description: t["description"].as_str().unwrap_or_default().to_string(),
                    layers: t["layers"].as_u64().unwrap_or(0) as u32,
                })
                .collect()
        })
        .unwrap_or_default())
}

/// Place a template as a new graphic clip at the playhead.
pub(crate) fn apply_template(s: &mut Session, template: &str) -> Result<GfxTarget, MobileError> {
    let r = ex(s, "graphics.template.apply", json!({ "template": template }))?;
    Ok(GfxTarget { clip: r["clip"].as_u64().unwrap_or(0), layer: 0 })
}

