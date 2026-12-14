//! Package 6 (professional audio) exposed to the phone UI.
//!
//! The bundled engine already carries the whole audio side: the track mixer
//! (strips, inserts, sends, submixes, automation modes and recording), the
//! clip mixer, the 55-effect audio set (53 Premiere + speech enhance + stereo width), Essential Sound and a
//! BS.1770-4 / EBU R128 loudness meter. This module only reads that state
//! into UniFFI records and forwards edits to the same engine commands the
//! desktop uses (`mixer.*`, `clipMixer.*`, `effects.*`, `essentialSound.*`),
//! so undo/redo, saving and export see exactly the desktop's edit. Loudness
//! is measured on the rendered sequence mix with the engine's own meter.

use filmcraft_audio_dsp::LoudnessMeter;
use filmcraft_engine::Session;
use filmcraft_project::{EffectKind, ParamKind, ParamValue, TrackId};
use serde_json::{Value, json};

use crate::MobileError;
use crate::edits::ex;
use crate::model;
use crate::package5::{FxCatalogInfo, FxInstanceInfo, FxKeyframeInfo, FxParamInfo};

/// The audio-effect library: every non-intrinsic audio effect the engine
/// defines, in definition order (the panel groups/searches).
pub(crate) fn catalog() -> Vec<FxCatalogInfo> {
    filmcraft_project::effect_defs()
        .iter()
        .filter(|d| d.kind == EffectKind::Audio && !d.intrinsic)
        .map(|d| FxCatalogInfo { id: d.id.to_string(), name: d.name.to_string(), category: d.category.join(" / ") })
        .collect()
}

/// One send from a strip to a submix.
#[derive(Debug, Clone, uniffi::Record)]
pub struct MixSendInfo {
    pub index: u32,
    /// Target submix reference ("S1"…).
    pub target: String,
    pub level_db: f64,
    pub pan: f64,
    pub pre_fader: bool,
    pub muted: bool,
}

/// One mixer strip: an audio track ("A1"…), a submix ("S1"…) or the Mix.
#[derive(Debug, Clone, uniffi::Record)]
pub struct MixStripInfo {
    /// How commands address it: "A1", "S1", "Mix".
    pub strip_ref: String,
    pub name: String,
    /// audio | submix | mix
    pub kind: String,
    pub channels: String,
    /// Automation mode: Off | Read | Latch | Touch | Write.
    pub mode: String,
    /// Static fader / pan (what plays when the lane is not automated).
    pub volume_db: f64,
    pub pan: f64,
    /// Fader / pan at the playhead (automation applied).
    pub at_volume_db: f64,
    pub at_pan: f64,
    pub muted: bool,
    pub solo: bool,
    /// Output: "Mix" or a submix reference; "" for the Mix itself.
    pub output: String,
    /// Insert effects (slots), parameters read at the playhead.
    pub inserts: Vec<FxInstanceInfo>,
    pub sends: Vec<MixSendInfo>,
    /// Automation keyframe counts on the volume / pan lanes.
    pub volume_keys: u32,
    pub pan_keys: u32,
    /// Clip-mixer automation mode of this track (audio strips only).
    pub clip_mode: String,
}

/// BS.1770-4 / EBU R128 measurements of the whole sequence mix.
#[derive(Debug, Clone, uniffi::Record)]
pub struct LoudnessInfo {
    /// Gated integrated loudness, LUFS (None = silence / too short).
    pub integrated_lufs: Option<f64>,
    /// Loudness range (EBU Tech 3342), LU.
    pub loudness_range_lu: f64,
    pub max_momentary_lufs: Option<f64>,
    pub max_short_term_lufs: Option<f64>,
    pub sample_peak_dbfs: Option<f64>,
    /// True peak (oversampled), dBTP.
    pub true_peak_dbtp: Option<f64>,
    pub seconds: f64,
}

fn fnum(v: &Value, key: &str) -> f64 {
    v.get(key).and_then(Value::as_f64).unwrap_or(0.0)
}
fn fbool(v: &Value, key: &str) -> bool {
    v.get(key).and_then(Value::as_bool).unwrap_or(false)
}
fn fstr(v: &Value, key: &str) -> String {
    v.get(key).and_then(Value::as_str).unwrap_or_default().to_string()
}

/// One insert parameter as the panel edits it (values at the playhead).
fn insert_param(def: &filmcraft_project::ParamDef, p: Option<&filmcraft_project::Param>, at: filmcraft_time::Tick) -> FxParamInfo {
    let fallback;
    let p = match p {
        Some(p) => p,
        None => {
            fallback = filmcraft_project::Param::new(def.default.clone());
            &fallback
        }
    };
    let (kind, min, max, unit, choices) = match &def.kind {
        ParamKind::Float { soft_min, soft_max, unit, .. } => ("float", *soft_min, *soft_max, unit.to_string(), Vec::new()),
        ParamKind::Angle => ("angle", -180.0, 180.0, "°".to_string(), Vec::new()),
        ParamKind::Bool => ("bool", 0.0, 1.0, String::new(), Vec::new()),
        ParamKind::Choice(opts) => ("choice", 0.0, opts.len().saturating_sub(1) as f64, String::new(), opts.iter().map(|o| o.to_string()).collect()),
        _ => ("other", 0.0, 1.0, String::new(), Vec::new()),
    };
    let (value, value2) = match p.value_at(at) {
        ParamValue::Float(x) => (x, 0.0),
        ParamValue::Bool(b) => (if b { 1.0 } else { 0.0 }, 0.0),
        ParamValue::Choice(c) => (c as f64, 0.0),
        ParamValue::Vec2(v) => (v.x, v.y),
        _ => (0.0, 0.0),
    };
    FxParamInfo {
        id: def.id.to_string(),
        label: def.label.to_string(),
        kind: kind.to_string(),
        group: def.group.unwrap_or_default().to_string(),
        color: Vec::new(),
        points: Vec::new(),
        hue: false,
        text: String::new(),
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
            .map(|k| FxKeyframeInfo {
                media_time: k.time.0,
                timeline_time: k.time.0,
                value: k.value.as_f64().unwrap_or(0.0),
                value2: 0.0,
                interpolation: "linear".to_string(),
            })
            .collect(),
    }
}

/// Every mixer strip with inserts, sends and automation state.
pub(crate) fn strips(s: &mut Session) -> Result<Vec<MixStripInfo>, MobileError> {
    let inspect = ex(s, "mixer.inspect", json!({}))?;
    let (_, seq) = model::sequence(s)?;
    let playhead = s.playhead();
    let clip_modes: Vec<(String, String)> = inspect["clipModes"]
        .as_array()
        .map(|a| a.iter().map(|m| (fstr(m, "track"), fstr(m, "mode"))).collect())
        .unwrap_or_default();
    let mut out = Vec::new();
    for st in inspect["strips"].as_array().cloned().unwrap_or_default() {
        let strip_ref = fstr(&st, "ref");
        let id = TrackId(st["id"].as_u64().unwrap_or(0));
        let inserts = seq
            .strip(id)
            .map(|tr| {
                tr.effects
                    .iter()
                    .enumerate()
                    .filter_map(|(i, e)| {
                        let def = e.def()?;
                        Some(FxInstanceInfo {
                            index: i as u32,
                            effect: e.effect.clone(),
                            name: def.name.to_string(),
                            category: def.category.join(" / "),
                            enabled: e.enabled,
                            intrinsic: false,
                            params: def.params.iter().map(|d| insert_param(d, e.params.get(d.id), playhead)).collect(),
                            masks: Vec::new(),
                        })
                    })
                    .collect()
            })
            .unwrap_or_default();
        let lanes = &st["lanes"];
        let keys = |lane: &str| lanes.get(lane).and_then(Value::as_array).map(|a| a.len() as u32).unwrap_or(0);
        out.push(MixStripInfo {
            clip_mode: clip_modes.iter().find(|(t, _)| *t == strip_ref).map(|(_, m)| m.clone()).unwrap_or_default(),
            strip_ref,
            name: fstr(&st, "name"),
            kind: fstr(&st, "kind"),
            channels: fstr(&st, "channels"),
            mode: fstr(&st, "mode"),
            volume_db: fnum(&st, "volumeDb"),
            pan: fnum(&st, "pan"),
            at_volume_db: fnum(&st["at"], "volumeDb"),
            at_pan: fnum(&st["at"], "pan"),
            muted: fbool(&st, "muted"),
            solo: fbool(&st, "solo"),
            output: fstr(&st, "output"),
            inserts,
            sends: st["sends"]
                .as_array()
                .map(|a| {
                    a.iter()
                        .map(|sd| MixSendInfo {
                            index: sd["send"].as_u64().unwrap_or(0) as u32,
                            target: fstr(sd, "target"),
                            level_db: fnum(sd, "levelDb"),
                            pan: fnum(sd, "pan"),
                            pre_fader: fbool(sd, "preFader"),
                            muted: fbool(sd, "muted"),
                        })
                        .collect()
                })
                .unwrap_or_default(),
            volume_keys: keys("volume"),
            pan_keys: keys("pan"),
        });
    }
    Ok(out)
}

/// Fader / pan / mute / solo / automation mode / output of one strip.
/// `volume_db`/`pan` NaN and `mode`/`output` "" mean "leave it".
pub(crate) fn set_strip(s: &mut Session, strip: &str, volume_db: f64, pan: f64, muted: Option<bool>, solo: Option<bool>, mode: &str, output: &str) -> Result<(), MobileError> {
    let mut p = json!({ "strip": strip });
    if volume_db.is_finite() {
        p["volumeDb"] = json!(volume_db);
    }
    if pan.is_finite() {
        p["pan"] = json!(pan);
    }
    if let Some(v) = muted {
        p["muted"] = json!(v);
    }
    if let Some(v) = solo {
        p["solo"] = json!(v);
    }
    if !mode.is_empty() {
        p["mode"] = json!(mode);
    }
    if !output.is_empty() {
        p["output"] = json!(output);
    }
    ex(s, "mixer.setStrip", p)?;
    Ok(())
}

pub(crate) fn add_submix(s: &mut Session) -> Result<String, MobileError> {
    let r = ex(s, "mixer.addSubmix", json!({}))?;
    Ok(fstr(&r, "ref"))
}

pub(crate) fn delete_submix(s: &mut Session, strip: &str) -> Result<(), MobileError> {
    ex(s, "mixer.deleteSubmix", json!({ "strip": strip }))?;
    Ok(())
}

pub(crate) fn add_insert(s: &mut Session, strip: &str, effect: &str) -> Result<u32, MobileError> {
    let r = ex(s, "mixer.addInsert", json!({ "strip": strip, "effect": effect }))?;
    Ok(r["slot"].as_u64().unwrap_or(0) as u32)
}

pub(crate) fn remove_insert(s: &mut Session, strip: &str, slot: u32) -> Result<(), MobileError> {
    ex(s, "mixer.removeInsert", json!({ "strip": strip, "slot": slot }))?;
    Ok(())
}

/// Insert enabled/post-fader and/or one parameter (`kind` from FxParamInfo).
pub(crate) fn set_insert(s: &mut Session, strip: &str, slot: u32, enabled: Option<bool>, post_fader: Option<bool>, param: &str, kind: &str, value: f64) -> Result<(), MobileError> {
    let mut p = json!({ "strip": strip, "slot": slot });
    if let Some(v) = enabled {
        p["enabled"] = json!(v);
    }
    if let Some(v) = post_fader {
        p["postFader"] = json!(v);
    }
    if !param.is_empty() {
        let v = match kind {
            "bool" => json!(value >= 0.5),
            "choice" => json!(value.round().max(0.0) as u64),
            _ => json!(value),
        };
        p["params"] = json!({ param: v });
    }
    ex(s, "mixer.setInsert", p)?;
    Ok(())
}

pub(crate) fn add_send(s: &mut Session, strip: &str, target: &str) -> Result<u32, MobileError> {
    let r = ex(s, "mixer.addSend", json!({ "strip": strip, "target": target }))?;
    Ok(r["send"].as_u64().unwrap_or(0) as u32)
}

/// Send level/pan/pre-fader/muted; NaN level/pan means "leave it".
pub(crate) fn set_send(s: &mut Session, strip: &str, send: u32, level_db: f64, pan: f64, pre_fader: Option<bool>, muted: Option<bool>) -> Result<(), MobileError> {
    let mut p = json!({ "strip": strip, "send": send });
    if level_db.is_finite() {
        p["levelDb"] = json!(level_db);
    }
    if pan.is_finite() {
        p["pan"] = json!(pan);
    }
    if let Some(v) = pre_fader {
        p["preFader"] = json!(v);
    }
    if let Some(v) = muted {
        p["muted"] = json!(v);
    }
    ex(s, "mixer.setSend", p)?;
    Ok(())
}

pub(crate) fn remove_send(s: &mut Session, strip: &str, send: u32) -> Result<(), MobileError> {
    ex(s, "mixer.removeSend", json!({ "strip": strip, "send": send }))?;
    Ok(())
}

/// Automation keyframe on a lane ("volume" | "pan" | "mute" | "send.N.level"
/// | "fx.SLOT.PARAM") at the playhead, delete the one at the playhead, or
/// clear the whole lane. `action`: add | delete | clear.
pub(crate) fn lane_keyframe(s: &mut Session, strip: &str, lane: &str, action: &str, value: f64) -> Result<(), MobileError> {
    match action {
        "add" => {
            ex(s, "mixer.setKeyframe", json!({ "strip": strip, "lane": lane, "value": value }))?;
        }
        "delete" => {
            let t = s.playhead().0;
            ex(s, "mixer.deleteKeyframe", json!({ "strip": strip, "lane": lane, "time": t }))?;
        }
        "clear" => {
            ex(s, "mixer.clearLane", json!({ "strip": strip, "lane": lane }))?;
        }
        other => return Err(MobileError::Command(format!("Unknown keyframe action {other}."))),
    }
    Ok(())
}

/// Automation recording pass: start at the playhead, touch/release a control
/// while it plays, stop to commit the gesture as keyframes (one undo step).
/// `action`: start | touch | release | stop. Lane: volume | pan.
pub(crate) fn automation(s: &mut Session, action: &str, strip: &str, lane: &str, value: f64, time: i64) -> Result<(), MobileError> {
    match action {
        "start" => {
            ex(s, "mixer.recordStart", json!({ "time": time }))?;
        }
        "touch" => {
            ex(s, "mixer.touch", json!({ "strip": strip, "lane": lane, "value": value, "time": time }))?;
        }
        "release" => {
            ex(s, "mixer.release", json!({ "strip": strip, "lane": lane, "time": time }))?;
        }
        "stop" => {
            ex(s, "mixer.recordStop", json!({ "time": time }))?;
        }
        other => return Err(MobileError::Command(format!("Unknown automation action {other}."))),
    }
    Ok(())
}

/// Clip mixer: the selected clip's Volume level (dB) / Panner balance
/// (-100..100) at the playhead; writes a keyframe when animated or asked.
pub(crate) fn clip_mixer_set(s: &mut Session, clip: u64, pan: bool, value: f64, keyframe: bool) -> Result<(), MobileError> {
    let (effect, param) = if pan { ("panner", "balance") } else { ("volume", "level") };
    ex(s, "clipMixer.set", json!({ "clip": clip, "effect": effect, "param": param, "value": value, "keyframe": keyframe }))?;
    Ok(())
}

pub(crate) fn clip_mixer_mode(s: &mut Session, strip: &str, mode: &str) -> Result<(), MobileError> {
    ex(s, "clipMixer.setMode", json!({ "track": strip, "mode": mode }))?;
    Ok(())
}

/// Essential Sound on one audio clip: type dialogue|music|sfx|ambience, or
/// "" to clear; plus auto-match loudness and ducking generation.
pub(crate) fn essential(s: &mut Session, clip: u64, action: &str, value: &str) -> Result<(), MobileError> {
    match action {
        "type" if value.is_empty() => {
            ex(s, "essentialSound.clearType", json!({ "clips": [clip] }))?;
        }
        "type" => {
            ex(s, "essentialSound.setType", json!({ "clips": [clip], "type": value }))?;
        }
        "autoMatch" => {
            ex(s, "essentialSound.autoMatch", json!({ "clips": [clip] }))?;
        }
        "ducking" => {
            ex(s, "essentialSound.generateDucking", json!({ "clips": [clip] }))?;
        }
        other => return Err(MobileError::Command(format!("Unknown Essential Sound action {other}."))),
    }
    Ok(())
}

/// Measure the whole sequence mix (stereo fold, as exported/played) with the
/// BS.1770-4 / EBU R128 meter: integrated, LRA, momentary/short-term maxima,
/// sample peak and true peak.
pub(crate) fn loudness(s: &Session) -> Result<LoudnessInfo, MobileError> {
    let seq = s.active_sequence().ok_or(MobileError::NoSequence)?;
    let sr = seq.settings.sample_rate.max(1);
    let total = seq.duration().to_units_floor(sr as i64).max(0);
    let provider = s.media.provider(s.project.clone(), s.services.clone());
    let mut meter = LoudnessMeter::new(sr as f64, 2);
    let mut pos = 0i64;
    while pos < total {
        let n = (total - pos).min(sr as i64) as usize;
        let buf = filmcraft_render::audio::mix_sequence(&s.project, seq, pos, n, &provider);
        let l = buf.channels.first().cloned().unwrap_or_else(|| vec![0.0; n]);
        let r = buf.channels.get(1).cloned().unwrap_or_else(|| l.clone());
        meter.process(&[&l, &r]);
        pos += n as i64;
    }
    let sum = meter.summary();
    let opt = |v: f64| v.is_finite().then_some(v);
    Ok(LoudnessInfo {
        integrated_lufs: opt(sum.integrated_lufs),
        loudness_range_lu: sum.loudness_range_lu,
        max_momentary_lufs: opt(sum.max_momentary_lufs),
        max_short_term_lufs: opt(sum.max_short_term_lufs),
        sample_peak_dbfs: opt(sum.sample_peak_dbfs),
        true_peak_dbtp: opt(sum.true_peak_dbtp),
        seconds: total as f64 / sr as f64,
    })
}
