//! Package 11 (script and transcript) exposed to the phone UI.
//!
//! Text-based editing already lives in the engine (`transcript.*`): words of
//! the sequence transcript, addressed by index, can be selected, lifted or
//! extracted from the timeline. The lined-script document (`script.*`) was
//! ported from the original engine for this package. This module reads both
//! into UniFFI records and forwards edits to those same commands, so
//! undo/redo, saving and export see exactly the desktop's edit. The Whisper
//! transcription and the TTS voices already exist in the app (`speech`);
//! nothing here redoes recognition or synthesis.

use filmcraft_engine::Session;
use filmcraft_project::{ItemId, ItemKind};
use filmcraft_time::TICKS_PER_SECOND;
use serde_json::json;

use crate::MobileError;
use crate::edits::ex;

/// One word of the sequence transcript, in sequence time (ticks).
#[derive(Debug, Clone, uniffi::Record)]
pub struct TxWordInfo {
    pub index: u32,
    pub text: String,
    pub start: i64,
    pub end: i64,
    pub speaker: String,
    pub confidence: f32,
}

/// The sequence transcript as the panel shows it.
#[derive(Debug, Clone, uniffi::Record)]
pub struct TxInfo {
    pub words: Vec<TxWordInfo>,
    pub speakers: Vec<String>,
    /// Index of the word under the playhead (-1: none).
    pub current: i64,
}

/// One line of a lined script.
#[derive(Debug, Clone, uniffi::Record)]
pub struct ScriptLineInfo {
    pub id: u64,
    pub text: String,
    pub element: String,
    pub scene: String,
    pub page: String,
}

/// One dialogue mark inside a take.
#[derive(Debug, Clone, uniffi::Record)]
pub struct ScriptMarkInfo {
    pub id: u64,
    pub line: u64,
    pub source_time: i64,
}

/// One take linked to a source item, covering a range of lines.
#[derive(Debug, Clone, uniffi::Record)]
pub struct ScriptTakeInfo {
    pub id: u64,
    pub slate: u64,
    pub slate_name: String,
    pub source: u64,
    pub source_name: String,
    pub start_line: u64,
    pub end_line: u64,
    pub marks: Vec<ScriptMarkInfo>,
}

/// A lined script in the project.
#[derive(Debug, Clone, uniffi::Record)]
pub struct ScriptInfo {
    pub item: u64,
    pub name: String,
    pub lines: Vec<ScriptLineInfo>,
    pub takes: Vec<ScriptTakeInfo>,
    /// Slate ids and names, for adding takes.
    pub slate_ids: Vec<u64>,
    pub slate_names: Vec<String>,
}

/// A media item a take can link to.
#[derive(Debug, Clone, uniffi::Record)]
pub struct ScriptSourceInfo {
    pub item: u64,
    pub name: String,
}

pub fn transcript(s: &mut Session) -> Result<TxInfo, MobileError> {
    let v = ex(s, "transcript.inspect", json!({}))?;
    let words = v["words"]
        .as_array()
        .map(|a| {
            a.iter()
                .map(|w| TxWordInfo {
                    index: w["i"].as_u64().unwrap_or(0) as u32,
                    text: w["text"].as_str().unwrap_or_default().to_string(),
                    start: w["start"].as_i64().unwrap_or(0),
                    end: w["end"].as_i64().unwrap_or(0),
                    speaker: w["speaker"].as_str().unwrap_or_default().to_string(),
                    confidence: w["confidence"].as_f64().unwrap_or(1.0) as f32,
                })
                .collect()
        })
        .unwrap_or_default();
    let speakers = v["speakers"].as_array().map(|a| a.iter().filter_map(|x| x.as_str().map(str::to_string)).collect()).unwrap_or_default();
    Ok(TxInfo { words, speakers, current: v["current"].as_i64().unwrap_or(-1) })
}

pub fn transcript_select(s: &mut Session, from: u32, to: u32) -> Result<(), MobileError> {
    ex(s, "transcript.select", json!({"from": from, "to": to}))?;
    Ok(())
}

pub fn transcript_extract(s: &mut Session, from: u32, to: u32) -> Result<(), MobileError> {
    ex(s, "transcript.extract", json!({"from": from, "to": to}))?;
    Ok(())
}

pub fn transcript_lift(s: &mut Session, from: u32, to: u32) -> Result<(), MobileError> {
    ex(s, "transcript.lift", json!({"from": from, "to": to}))?;
    Ok(())
}

pub fn transcript_remove_fillers(s: &mut Session) -> Result<(), MobileError> {
    ex(s, "transcript.removeFillers", json!({}))?;
    Ok(())
}

pub fn transcript_remove_pauses(s: &mut Session) -> Result<(), MobileError> {
    ex(s, "transcript.removePauses", json!({}))?;
    Ok(())
}

pub fn transcript_rename_speaker(s: &mut Session, old: &str, new: &str) -> Result<(), MobileError> {
    ex(s, "transcript.renameSpeaker", json!({"speaker": old, "name": new}))?;
    Ok(())
}

pub fn transcript_create_captions(s: &mut Session) -> Result<(), MobileError> {
    ex(s, "transcript.createCaptions", json!({}))?;
    Ok(())
}

pub fn transcript_delete(s: &mut Session) -> Result<(), MobileError> {
    ex(s, "transcript.delete", json!({}))?;
    Ok(())
}

/// Correct one word of the sequence transcript (by sequence index). The word
/// is edited in its media item's transcript through `transcript.set`, so the
/// correction survives trimming and saving.
pub fn transcript_edit_word(s: &mut Session, index: u32, text: &str) -> Result<(), MobileError> {
    let words = filmcraft_engine::transcript::sequence_words(s);
    let w = words.get(index as usize).ok_or_else(|| MobileError::Command("That word is not in the transcript.".into()))?;
    let (item, at) = (w.item, w.index);
    let mut t = s.project.transcripts.get(&item).map(|t| (**t).clone()).ok_or_else(|| MobileError::Command("That clip has no transcript.".into()))?;
    let word = t.words.get_mut(at).ok_or_else(|| MobileError::Command("That word is not in the transcript.".into()))?;
    word.text = text.trim().to_string();
    word.confidence = 1.0;
    ex(s, "transcript.set", json!({"item": item.0, "transcript": serde_json::to_value(&t).map_err(|e| MobileError::Command(e.to_string()))?}))?;
    Ok(())
}

fn srt_time(ticks: i64) -> String {
    let ms = (ticks.max(0) as i128 * 1000 / TICKS_PER_SECOND as i128) as i64;
    format!("{:02}:{:02}:{:02},{:03}", ms / 3_600_000, ms / 60_000 % 60, ms / 1000 % 60, ms % 1000)
}

/// The transcript as a file: plain text with speaker paragraphs, or SRT cues
/// grouped by pauses and speaker changes.
pub fn transcript_export(s: &mut Session, format: &str) -> Result<String, MobileError> {
    let info = transcript(s)?;
    if info.words.is_empty() {
        return Err(MobileError::Command("There is no transcript to export.".into()));
    }
    // Paragraphs: a new one on a speaker change or a pause over 1.5 s.
    let mut paras: Vec<Vec<&TxWordInfo>> = Vec::new();
    for w in &info.words {
        let fresh = paras.last().is_none_or(|p: &Vec<&TxWordInfo>| {
            let last = p[p.len() - 1];
            last.speaker != w.speaker || w.start - last.end > TICKS_PER_SECOND * 3 / 2
        });
        if fresh {
            paras.push(vec![w]);
        } else if let Some(p) = paras.last_mut() {
            p.push(w);
        }
    }
    if format == "srt" {
        let mut out = String::new();
        for (i, p) in paras.iter().enumerate() {
            let text = p.iter().map(|w| w.text.as_str()).collect::<Vec<_>>().join(" ");
            out.push_str(&format!("{}\n{} --> {}\n{}\n\n", i + 1, srt_time(p[0].start), srt_time(p[p.len() - 1].end), text));
        }
        Ok(out)
    } else {
        let mut out = String::new();
        for p in &paras {
            if !p[0].speaker.is_empty() {
                out.push_str(&format!("{}: ", p[0].speaker));
            }
            out.push_str(&p.iter().map(|w| w.text.as_str()).collect::<Vec<_>>().join(" "));
            out.push_str("\n\n");
        }
        Ok(out)
    }
}

fn script_info(s: &Session, item: ItemId) -> Option<ScriptInfo> {
    let it = s.project.item(item)?;
    let doc = it.as_script()?;
    Some(ScriptInfo {
        item: item.0,
        name: it.name.clone(),
        lines: doc
            .lines
            .iter()
            .map(|l| ScriptLineInfo {
                id: l.id.0,
                text: l.text.clone(),
                element: l.element.map(|e| format!("{e:?}")).unwrap_or_default(),
                scene: l.scene.clone().unwrap_or_default(),
                page: l.page.clone().unwrap_or_default(),
            })
            .collect(),
        takes: doc
            .slates
            .iter()
            .flat_map(|slate| {
                slate.takes.iter().map(move |t| ScriptTakeInfo {
                    id: t.id.0,
                    slate: slate.id.0,
                    slate_name: slate.name.clone(),
                    source: t.source.map(|i| i.0).unwrap_or(0),
                    source_name: t.source_name.clone(),
                    start_line: t.start_line.0,
                    end_line: t.end_line.0,
                    marks: t.marks.iter().map(|m| ScriptMarkInfo { id: m.id.0, line: m.line.0, source_time: m.source_time.0 }).collect(),
                })
            })
            .collect(),
        slate_ids: doc.slates.iter().map(|x| x.id.0).collect(),
        slate_names: doc.slates.iter().map(|x| x.name.clone()).collect(),
    })
}

pub fn scripts(s: &Session) -> Vec<ScriptInfo> {
    s.project.items.keys().filter_map(|id| script_info(s, *id)).collect()
}

pub fn script_sources(s: &Session) -> Vec<ScriptSourceInfo> {
    s.project
        .items
        .values()
        .filter(|it| matches!(it.kind, ItemKind::Media(_) | ItemKind::Subclip { .. }))
        .map(|it| ScriptSourceInfo { item: it.id.0, name: it.name.clone() })
        .collect()
}

/// Create a script, importing `text` as its lines when given. Returns the item id.
pub fn script_create(s: &mut Session, name: &str, text: &str) -> Result<u64, MobileError> {
    let v = if text.trim().is_empty() {
        ex(s, "script.create", json!({"name": name}))?
    } else {
        ex(s, "script.importText", json!({"name": name, "text": text}))?
    };
    Ok(v["item"].as_u64().unwrap_or(0))
}

pub fn script_edit_line(s: &mut Session, item: u64, line: u64, text: &str) -> Result<(), MobileError> {
    ex(s, "script.editLine", json!({"item": item, "line": line, "text": text}))?;
    Ok(())
}

pub fn script_insert_line(s: &mut Session, item: u64, after: u64, text: &str) -> Result<(), MobileError> {
    let mut p = json!({"item": item, "text": text});
    if after > 0 {
        p["after"] = json!(after);
    }
    ex(s, "script.insertLine", p)?;
    Ok(())
}

pub fn script_delete_line(s: &mut Session, item: u64, line: u64) -> Result<(), MobileError> {
    ex(s, "script.deleteLine", json!({"item": item, "line": line}))?;
    Ok(())
}

pub fn script_add_slate(s: &mut Session, item: u64, name: &str) -> Result<(), MobileError> {
    ex(s, "script.addSlate", json!({"item": item, "name": name}))?;
    Ok(())
}

pub fn script_delete_slate(s: &mut Session, item: u64, slate: u64) -> Result<(), MobileError> {
    ex(s, "script.deleteSlate", json!({"item": item, "slate": slate}))?;
    Ok(())
}

pub fn script_add_take(s: &mut Session, item: u64, slate: u64, source: u64, start_line: u64, end_line: u64) -> Result<(), MobileError> {
    let mut p = json!({"item": item, "source": source, "startLine": start_line, "endLine": end_line});
    if slate > 0 {
        p["slate"] = json!(slate);
    }
    ex(s, "script.addTake", p)?;
    Ok(())
}

pub fn script_delete_take(s: &mut Session, item: u64, take: u64) -> Result<(), MobileError> {
    ex(s, "script.deleteTake", json!({"item": item, "take": take}))?;
    Ok(())
}

pub fn script_add_mark(s: &mut Session, item: u64, take: u64, line: u64, source_time: i64) -> Result<(), MobileError> {
    ex(s, "script.addMark", json!({"item": item, "take": take, "line": line, "sourceTime": source_time}))?;
    Ok(())
}

pub fn script_delete_mark(s: &mut Session, item: u64, take: u64, mark: u64) -> Result<(), MobileError> {
    ex(s, "script.deleteMark", json!({"item": item, "take": take, "mark": mark}))?;
    Ok(())
}

pub fn script_cue_line(s: &mut Session, item: u64, take: u64, line: u64) -> Result<(), MobileError> {
    ex(s, "script.cueLine", json!({"item": item, "take": take, "line": line}))?;
    Ok(())
}

pub fn script_cue_mark(s: &mut Session, item: u64, take: u64, mark: u64) -> Result<(), MobileError> {
    ex(s, "script.cueMark", json!({"item": item, "take": take, "mark": mark}))?;
    Ok(())
}
