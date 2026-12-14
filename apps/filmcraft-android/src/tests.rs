use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU32, Ordering};

use filmcraft_engine::export as fx;
use filmcraft_media::generators::GeneratorSource;
use filmcraft_media::{DemoScene, Generator, MediaSource};
use filmcraft_project::{ItemId, ItemKind, Label, MediaClip, MediaRef, Project, SequenceSettings, TrackKind};
use filmcraft_time::{FrameRate, TimeRange};

use super::*;
use crate::model::{ClipKind, LaneKind};

static COUNTER: AtomicU32 = AtomicU32::new(0);

fn tmp() -> PathBuf {
    let d = std::env::temp_dir().join(format!("filmcraft-android-test-{}-{}", std::process::id(), COUNTER.fetch_add(1, Ordering::Relaxed)));
    std::fs::create_dir_all(&d).unwrap();
    d
}

/// A `frames`-frame 24 fps 320×180 H.264 + AAC movie of a demo scene (with its sound).
fn movie(dir: &Path, name: &str, scene: DemoScene, frames: i64) -> String {
    let path = dir.join(name);
    let (w, h, rate) = (320, 180, FrameRate::FPS_24);
    let dur = rate.tick_of(frames);
    let src = GeneratorSource::new(Generator::Demo(scene), w, h, rate, dur);
    let mut p = Project::new("fixture");
    let clip = MediaClip {
        media: MediaRef::Generator(Generator::Demo(scene)),
        info: src.info().clone(),
        interpret: Default::default(),
        mark_in: None,
        mark_out: None,
        markers: vec![],
        offline: false,
        proxy: None,
        identity: None,
    };
    let item = p.add_item("scene", Label::Iris, ItemKind::Media(Box::new(clip)), None);
    let seq = p.new_sequence("s", SequenceSettings { width: w, height: h, frame_rate: rate, ..Default::default() }, 1, 1, None);
    let r = TimeRange::new(Tick::ZERO, dur);
    let mut v = p.make_track_item(item, TrackKind::Video, Tick::ZERO, r, rate).unwrap();
    for e in &mut v.effects {
        filmcraft_project::resolve_auto_points(e, (w, h), (w, h));
    }
    let a = p.make_track_item(item, TrackKind::Audio, Tick::ZERO, r, rate).unwrap();
    let q = p.sequence_mut(seq).unwrap();
    q.video_tracks[0].items.push(v);
    q.audio_tracks[0].items.push(a);
    let settings = fx::ExportSettings { format: fx::Format::H264, path: path.to_string_lossy().into_owned(), bitrate_kbps: 800, ..Default::default() };
    let shared: filmcraft_media::SharedSource = std::sync::Arc::new(src);
    let provider = move |id: ItemId| (id == item).then(|| shared.clone());
    fx::export(&std::sync::Arc::new(p), seq, &settings, &provider, &Default::default()).unwrap();
    path.to_string_lossy().into_owned()
}

/// A 64×64 PNG still.
fn picture(dir: &Path) -> String {
    let path = dir.join("still.png");
    let rgba: Vec<u8> = (0..64 * 64).flat_map(|i| [(i % 64 * 4) as u8, 120, 200, 255]).collect();
    std::fs::write(&path, fx::encode_png(rgba, 64, 64).unwrap()).unwrap();
    path.to_string_lossy().into_owned()
}

/// A mono 16-bit WAV of a 440 Hz tone, `seconds` long.
fn tone(dir: &Path, seconds: f64) -> String {
    let path = dir.join("tone.wav");
    let rate = 48_000u32;
    let n = (seconds * f64::from(rate)) as u32;
    let mut b = Vec::new();
    b.extend_from_slice(b"RIFF");
    b.extend_from_slice(&(36 + n * 2).to_le_bytes());
    b.extend_from_slice(b"WAVEfmt ");
    b.extend_from_slice(&16u32.to_le_bytes());
    b.extend_from_slice(&1u16.to_le_bytes());
    b.extend_from_slice(&1u16.to_le_bytes());
    b.extend_from_slice(&rate.to_le_bytes());
    b.extend_from_slice(&(rate * 2).to_le_bytes());
    b.extend_from_slice(&2u16.to_le_bytes());
    b.extend_from_slice(&16u16.to_le_bytes());
    b.extend_from_slice(b"data");
    b.extend_from_slice(&(n * 2).to_le_bytes());
    for i in 0..n {
        let v = ((f64::from(i) * 440.0 * std::f64::consts::TAU / f64::from(rate)).sin() * 12000.0) as i16;
        b.extend_from_slice(&v.to_le_bytes());
    }
    std::fs::write(&path, b).unwrap();
    path.to_string_lossy().into_owned()
}

const SEC: i64 = TICKS_PER_SECOND;

/// A portrait 30 fps project with two clips (2 s and 3 s) on the main track.
fn two_clips() -> (Arc<MobileSession>, PathBuf, Vec<u64>) {
    let d = tmp();
    let a = movie(&d, "a.mp4", DemoScene::Aurora, 48);
    let b = movie(&d, "b.mp4", DemoScene::Dunes, 72);
    let m = MobileSession::new();
    m.new_project("Test".into(), 1080, 1920, 30).unwrap();
    let ids = m.add_media(vec![a, b]).unwrap();
    (m, d, ids)
}

#[test]
fn the_media_a_project_starts_with_cannot_be_undone_away() {
    let (m, _d, ids) = two_clips();
    m.forget_history();
    assert!(!m.poll().can_undo);
    assert_eq!(m.undo(), None);
    assert_eq!(main_clips(&m).len(), ids.len());
    m.set_playhead(SEC);
    m.split(ids[0]).unwrap();
    assert!(m.undo().is_some());
    assert_eq!(m.undo(), None, "only the split was undoable");
    assert_eq!(main_clips(&m).len(), ids.len());
}

fn lane(t: &TimelineInfo, kind: LaneKind) -> &model::LaneInfo {
    t.lanes.iter().find(|l| l.kind == kind).unwrap()
}

fn main_clips(m: &MobileSession) -> Vec<model::ClipInfo> {
    lane(&m.timeline().unwrap(), LaneKind::Main).clips.clone()
}

fn clip(m: &MobileSession, id: u64) -> model::ClipInfo {
    m.timeline().unwrap().lanes.iter().flat_map(|l| l.clips.iter()).find(|c| c.id == id).cloned().unwrap()
}

#[test]
fn a_new_project_is_an_empty_portrait_sequence() {
    let m = MobileSession::new();
    let t = m.new_project("Oct 13, 2026".into(), 1080, 1920, 30).unwrap();
    assert_eq!((t.width, t.height, t.rate_num, t.rate_den, t.duration), (1080, 1920, 30, 1, 0));
    // every track is a row (package 12): V1 and A1, both empty
    assert_eq!(t.lanes.iter().map(|l| l.label.as_str()).collect::<Vec<_>>(), vec!["V1", "A1"]);
    assert!(t.lanes.iter().all(|l| l.clips.is_empty()));
    assert!(!m.poll().can_undo, "a new project starts with nothing to undo");
}

#[test]
fn media_goes_onto_the_main_track_back_to_back_and_the_first_is_selected() {
    let (m, _d, ids) = two_clips();
    let t = m.timeline().unwrap();
    let main = lane(&t, LaneKind::Main);
    assert_eq!(main.clips.iter().map(|c| c.id).collect::<Vec<_>>(), ids);
    assert_eq!(main.clips[0].start, 0);
    assert_eq!(main.clips[1].start, main.clips[0].duration);
    assert_eq!(main.clips[0].duration, 2 * SEC);
    assert!(main.clips.iter().all(|c| c.kind == ClipKind::Video && c.has_audio && c.audio_clip.is_some()));
    // the clips' linked sound sits on A1, as in the original (package 12)
    let a1 = t.lanes.iter().find(|l| l.label == "A1").unwrap();
    assert_eq!(a1.clips.len(), 2);
    assert_eq!(t.selected, Some(ids[0]));
    assert_eq!(m.poll().undo_label.as_deref(), Some("Add Media"));
}

#[test]
fn new_media_goes_after_the_clip_under_the_playhead_and_before_one_starting_there() {
    let (m, d, ids) = two_clips();
    let c = movie(&d, "c.mp4", DemoScene::Plasma, 24);
    m.set_playhead(SEC); // inside the first clip
    let added = m.add_media(vec![c.clone()]).unwrap();
    assert_eq!(main_clips(&m).iter().map(|c| c.id).collect::<Vec<_>>(), vec![ids[0], added[0], ids[1]]);
    m.set_playhead(0); // exactly at the first clip
    let first = m.add_media(vec![c]).unwrap();
    assert_eq!(main_clips(&m)[0].id, first[0]);
}

#[test]
fn pictures_last_four_seconds_and_sounds_go_to_an_audio_lane() {
    let (m, d, _) = two_clips();
    let pic = m.add_media(vec![picture(&d)]).unwrap();
    let p = clip(&m, pic[0]);
    assert_eq!((p.kind, p.duration, p.has_audio), (ClipKind::Image, 4 * SEC, false));
    m.set_playhead(SEC);
    let snd = m.add_audio(vec![tone(&d, 1.5)]).unwrap();
    let t = m.timeline().unwrap();
    let audio = t.lanes.iter().find(|l| l.clips.iter().any(|c| c.id == snd[0])).unwrap();
    assert_eq!((audio.label.as_str(), audio.index), ("A2", -2));
    assert_eq!((audio.clips[0].kind, audio.clips[0].start), (ClipKind::Audio, SEC));
    // lanes run overlays, main, audio from top to bottom
    assert_eq!(t.lanes.last().map(|l| l.kind), Some(LaneKind::Audio));
}

#[test]
fn split_cuts_at_the_playhead_and_refuses_near_the_ends() {
    let (m, _d, ids) = two_clips();
    m.set_playhead(SEC);
    let right = m.split(ids[0]).unwrap();
    let main = main_clips(&m);
    assert_eq!(main.len(), 3);
    assert_eq!((main[0].duration, main[1].id, main[1].start), (SEC, right, SEC));
    assert_eq!(m.timeline().unwrap().selected, Some(right));
    // one frame from the start is too close
    m.set_playhead(SEC + SEC / 30);
    assert!(matches!(m.split(right), Err(MobileError::Command(_))));
}

#[test]
fn deleting_on_the_main_track_closes_the_gap() {
    let (m, _d, ids) = two_clips();
    m.delete_clip(ids[0]).unwrap();
    let main = main_clips(&m);
    assert_eq!(main.len(), 1);
    assert_eq!((main[0].id, main[0].start), (ids[1], 0));
    m.undo();
    assert_eq!(main_clips(&m).len(), 2);
}

#[test]
fn duplicate_puts_the_copy_right_after_the_original() {
    let (m, _d, ids) = two_clips();
    let copy = m.duplicate(ids[0]).unwrap();
    let main = main_clips(&m);
    assert_eq!(main.iter().map(|c| c.id).collect::<Vec<_>>(), vec![ids[0], copy, ids[1]]);
    assert_eq!((main[1].start, main[2].start), (2 * SEC, 4 * SEC));
    assert!(main[1].audio_clip.is_some(), "the copy keeps its sound");
}

#[test]
fn speed_changes_the_length_and_ripples_the_main_track() {
    let (m, _d, ids) = two_clips();
    m.set_speed(ids[0], 2.0).unwrap();
    let main = main_clips(&m);
    assert_eq!((main[0].duration, main[0].speed), (SEC, 2.0));
    assert_eq!(main[1].start, SEC);
    let keeps = m.lock().active_sequence().and_then(|q| q.find_item(filmcraft_project::ClipId(ids[0]))).is_some_and(|(_, c)| c.maintain_pitch);
    assert!(keeps, "the sound keeps its pitch");
    // out-of-range speeds are clamped, not refused
    m.set_speed(ids[0], 50.0).unwrap();
    assert_eq!(main_clips(&m)[0].speed, 10.0);
    assert!(m.set_speed(ids[0], f64::NAN).is_err());
}

#[test]
fn replace_keeps_place_and_length_and_refuses_a_shorter_video() {
    let (m, d, ids) = two_clips();
    m.forget_history();
    let longer = movie(&d, "longer.mp4", DemoScene::Dunes, 96);
    m.replace(ids[0], longer).unwrap();
    let main = main_clips(&m);
    assert_eq!((main.len(), main[0].start, main[0].duration), (2, 0, 2 * SEC));
    // a shorter one is refused, and leaves nothing to redo
    let shorter = movie(&d, "shorter.mp4", DemoScene::Aurora, 24);
    let before: Vec<(u64, i64, i64)> = main_clips(&m).iter().map(|c| (c.id, c.start, c.duration)).collect();
    assert!(matches!(m.replace(ids[1], shorter), Err(MobileError::Command(_))));
    assert_eq!(main_clips(&m).iter().map(|c| (c.id, c.start, c.duration)).collect::<Vec<_>>(), before);
    assert!(!m.poll().can_redo);
    // a picture of another shape fits the frame as the video did, centred on its own middle
    let motion = |m: &MobileSession| {
        let s = m.lock();
        let c = s.active_sequence().and_then(|q| q.find_item(filmcraft_project::ClipId(ids[0]))).map(|(_, c)| c.clone()).unwrap();
        let e = c.effects.iter().find(|e| e.effect == "motion").unwrap().clone();
        (e.vec2_at("anchor", c.source_in), e.f64_at("scale", c.source_in))
    };
    let (_, scale) = motion(&m);
    m.replace(ids[0], picture(&d)).unwrap();
    let (anchor, now) = motion(&m);
    assert_eq!((anchor.x, anchor.y), (32.0, 32.0), "the middle of the 64 px picture");
    assert!((now / scale - 5.0).abs() < 1e-9, "320 px wide fitted 1080, 64 px fits it at five times the scale: {scale} → {now}");
    assert_eq!(main_clips(&m)[0].duration, 2 * SEC);
    m.undo();
    assert_eq!(motion(&m).1, scale, "one undo step");
}

#[test]
fn freeze_inserts_a_four_second_still() {
    let (m, _d, ids) = two_clips();
    m.set_playhead(SEC);
    let held = m.freeze(ids[0]).unwrap();
    let t = m.timeline().unwrap();
    assert_eq!(t.duration, 9 * SEC);
    let h = clip(&m, held);
    assert_eq!((h.start, h.duration), (SEC, 4 * SEC));
}

#[test]
fn volume_mute_and_fades_round_trip() {
    let (m, _d, ids) = two_clips();
    m.set_volume(ids[0], 1.5, true).unwrap();
    m.set_volume(ids[0], 0.5, true).unwrap();
    let c = clip(&m, ids[0]);
    assert!((c.volume - 0.5).abs() < 1e-6, "{}", c.volume);
    // a drag is one undo step
    m.undo();
    assert!((clip(&m, ids[0]).volume - 1.0).abs() < 1e-6);
    m.set_volume(ids[0], 0.0, false).unwrap();
    assert_eq!(clip(&m, ids[0]).volume, 0.0);
    m.set_muted(ids[0], true).unwrap();
    assert!(clip(&m, ids[0]).muted);
    m.set_fades(ids[1], SEC / 2, SEC).unwrap();
    let c = clip(&m, ids[1]);
    assert_eq!((c.fade_in, c.fade_out), (SEC / 2, SEC));
    // the neighbour's sound is not crossfaded
    assert_eq!((clip(&m, ids[0]).fade_in, clip(&m, ids[0]).fade_out), (0, 0));
    m.set_fades(ids[1], 0, 0).unwrap();
    assert_eq!(clip(&m, ids[1]).fade_out, 0);
}

#[test]
fn extract_audio_makes_a_standalone_clip_under_the_video() {
    let (m, _d, ids) = two_clips();
    let a = m.extract_audio(ids[1]).unwrap();
    let t = m.timeline().unwrap();
    let audio = t.lanes.iter().find(|l| l.clips.iter().any(|c| c.id == a)).unwrap();
    let c = audio.clips.iter().find(|c| c.id == a).unwrap();
    assert_eq!((c.start, c.duration, c.kind), (2 * SEC, 3 * SEC, ClipKind::Audio));
    assert!(c.name.starts_with("Extracted"));
    // the video keeps its own sound
    assert!(clip(&m, ids[1]).audio_clip.is_some());
}

#[test]
fn every_filter_effect_and_transition_reads_back_as_itself() {
    let (m, _d, ids) = two_clips();
    for f in filter_presets() {
        m.set_filter(ids[0], f.id.clone(), 140.0, false, false).unwrap();
        let c = clip(&m, ids[0]);
        assert_eq!(c.filter, f.id);
        assert!((c.filter_amount - 140.0).abs() < 1e-6, "{} {}", f.id, c.filter_amount);
    }
    m.set_filter(ids[0], String::new(), 0.0, false, false).unwrap();
    assert_eq!(clip(&m, ids[0]).filter, "");
    for e in effect_presets() {
        m.set_effect(ids[0], e.id.clone(), 30.0, false, false).unwrap();
        let c = clip(&m, ids[0]);
        assert_eq!(c.effect, e.id);
        assert!((c.effect_amount - 30.0).abs() < 1e-6, "{} {}", e.id, c.effect_amount);
        assert_eq!(c.filter, "");
    }
    for tr in transition_presets() {
        let id = m.set_transition(Some(ids[0]), Some(ids[1]), tr.id.clone(), 0.4, false).unwrap().unwrap();
        let t = m.timeline().unwrap();
        let found = t.transitions.iter().find(|x| x.id == id).unwrap();
        assert_eq!(found.preset, tr.id);
        assert_eq!(t.transitions.len(), 1, "a new transition replaces the old one");
    }
}

#[test]
fn a_filter_drag_is_one_undo_step_and_apply_to_all_reaches_every_picture() {
    let (m, _d, ids) = two_clips();
    m.set_filter(ids[0], "warm".into(), 100.0, false, false).unwrap();
    m.set_filter(ids[0], "warm".into(), 120.0, true, false).unwrap();
    m.set_filter(ids[0], "warm".into(), 160.0, true, false).unwrap();
    m.undo();
    assert_eq!(clip(&m, ids[0]).filter_amount, 100.0);
    m.set_filter(ids[0], "cool".into(), 80.0, false, true).unwrap();
    assert!(main_clips(&m).iter().all(|c| c.filter == "cool"));
}

#[test]
fn transitions_go_between_clips_and_at_the_ends() {
    let (m, _d, ids) = two_clips();
    let cut = m.set_transition(Some(ids[0]), Some(ids[1]), "dissolve".into(), 0.4, false).unwrap().unwrap();
    let intro = m.set_transition(None, Some(ids[0]), "fade".into(), 0.5, false).unwrap().unwrap();
    let t = m.timeline().unwrap();
    let c = t.transitions.iter().find(|x| x.id == cut).unwrap();
    assert_eq!((c.from, c.to, c.duration), (Some(ids[0]), Some(ids[1]), 12 * SEC / 30));
    // centred on the cut, which moved: the clips gave up the footage they lacked
    let first = &main_clips(&m)[0];
    assert_eq!(c.start + c.duration / 2, first.start + first.duration, "centred on the cut");
    let i = t.transitions.iter().find(|x| x.id == intro).unwrap();
    assert_eq!((i.from, i.to, i.start), (None, Some(ids[0]), 0));
    assert_eq!(t.selected_transition, Some(intro));
    m.select(None).unwrap();
    assert_eq!(m.timeline().unwrap().selected_transition, None, "selecting nothing clears a transition too");
    m.set_transition_duration(cut, 0.6).unwrap();
    assert_eq!(m.timeline().unwrap().transitions.iter().find(|x| x.id == cut).unwrap().duration, 18 * SEC / 30);
    // too long: held to the shorter clip
    m.set_transition_duration(cut, 9.0).unwrap();
    assert!(m.timeline().unwrap().transitions.iter().find(|x| x.id == cut).unwrap().duration <= 2 * SEC);
    m.set_transition(Some(ids[0]), Some(ids[1]), String::new(), 0.4, false).unwrap();
    assert_eq!(m.timeline().unwrap().transitions.len(), 1);
}

#[test]
fn opacity_mirror_and_flip_round_trip() {
    let (m, _d, ids) = two_clips();
    m.set_opacity(ids[0], 0.25, false, false).unwrap();
    m.set_flip(ids[0], true, true).unwrap();
    m.set_flip(ids[0], false, true).unwrap();
    let c = clip(&m, ids[0]);
    assert_eq!((c.opacity, c.mirrored, c.flipped), (0.25, true, true));
    m.set_flip(ids[0], true, false).unwrap();
    assert!(!clip(&m, ids[0]).mirrored);
    m.set_opacity(ids[0], 0.5, false, true).unwrap();
    assert!(main_clips(&m).iter().all(|c| c.opacity == 0.5));
}

#[test]
fn text_is_added_at_the_playhead_styled_and_blank_text_removes_it() {
    let (m, _d, _) = two_clips();
    m.set_playhead(SEC);
    assert_eq!(m.add_text("   ".into()).unwrap(), None);
    let id = m.add_text("Hello".into()).unwrap().unwrap();
    let t = m.timeline().unwrap();
    let overlay = lane(&t, LaneKind::Overlay);
    let c = overlay.clips.iter().find(|c| c.id == id).unwrap();
    assert_eq!((c.kind, c.start, c.duration, c.text.as_str()), (ClipKind::Text, SEC, 4 * SEC, "Hello"));
    assert_eq!(overlay.index, 1);
    let st = m.text_style(id).unwrap();
    assert_eq!((st.align, st.color, st.background), (text::TextAlign::Center, 0xffff_ffff, None));
    assert!((st.width - 1.0).abs() < 1e-6, "{}", st.width);
    let boxed = m.text_preset_style(id, "pop".into()).unwrap();
    m.set_text_style(id, boxed.clone(), false, false).unwrap();
    let back = m.text_style(id).unwrap();
    assert_eq!((back.background, back.font_style.as_str()), (boxed.background, "Bold"));
    m.set_text_style(id, text::TextStyle { width: 0.5, align: text::TextAlign::Left, ..back }, false, false).unwrap();
    let back = m.text_style(id).unwrap();
    assert_eq!(back.align, text::TextAlign::Left);
    assert!((back.width - 0.5).abs() < 0.01);
    m.set_text(id, "World".into()).unwrap();
    assert_eq!(clip(&m, id).text, "World");
    let p = m.placement(id).unwrap();
    assert!(p.width > 0.0 && p.height > 0.0, "{p:?}");
    m.set_text(id, "".into()).unwrap();
    assert!(m.timeline().unwrap().lanes.iter().all(|l| l.clips.iter().all(|c| c.id != id)));
    assert!(!m.fonts().is_empty());
}

#[test]
fn trimming_the_main_track_ripples_and_an_overlay_stops_at_its_neighbour() {
    let (m, _d, ids) = two_clips();
    let applied = m.trim(ids[0], false, -SEC / 2).unwrap();
    assert_eq!(applied, -SEC / 2);
    assert_eq!(main_clips(&m)[1].start, SEC + SEC / 2);
    let applied = m.trim(ids[1], true, SEC / 2).unwrap();
    assert_eq!(applied, SEC / 2);
    assert_eq!(main_clips(&m)[1].duration, 2 * SEC + SEC / 2);
    // overlays
    m.set_playhead(0);
    let a = m.add_text("A".into()).unwrap().unwrap();
    m.move_clip(a, 1, 0).unwrap();
    m.set_playhead(5 * SEC);
    let b = m.add_text("B".into()).unwrap().unwrap();
    m.move_clip(b, 1, 5 * SEC).unwrap();
    assert_eq!(clip(&m, b).start, 5 * SEC);
    let applied = m.trim(a, false, 3 * SEC).unwrap();
    assert_eq!(applied, SEC, "stops at the next text");
}

#[test]
fn reordering_moves_a_main_track_clip_and_keeps_the_track_gapless() {
    let (m, d, ids) = two_clips();
    m.set_playhead(5 * SEC);
    let c = m.add_media(vec![movie(&d, "c.mp4", DemoScene::Plasma, 24)]).unwrap()[0];
    m.reorder(ids[0], 2).unwrap();
    let main = main_clips(&m);
    assert_eq!(main.iter().map(|c| c.id).collect::<Vec<_>>(), vec![ids[1], c, ids[0]]);
    assert_eq!(main[0].start, 0);
    assert_eq!(main[1].start, main[0].duration);
    assert_eq!(main[2].start, main[1].start + main[1].duration);
    m.reorder(ids[0], 0).unwrap();
    assert_eq!(main_clips(&m)[0].id, ids[0]);
    assert_eq!(m.timeline().unwrap().duration, 6 * SEC);
    m.undo();
    assert_eq!(main_clips(&m)[2].id, ids[0], "a reorder is one undo step");
}

#[test]
fn blank_clips_and_aspect_ratios() {
    let (m, _d, ids) = two_clips();
    m.set_playhead(SEC);
    let blank = m.add_blank().unwrap();
    let b = clip(&m, blank);
    assert_eq!((b.kind, b.start, b.duration), (ClipKind::Blank, 2 * SEC, 4 * SEC));
    assert_eq!(main_clips(&m)[2].id, ids[1]);
    let t = m.set_aspect(16, 9).unwrap();
    assert_eq!((t.width, t.height), (1920, 1080));
    assert_eq!(frame_size_for(4, 5), vec![1080, 1350]);
    assert_eq!(frame_size_for(21, 9), vec![2520, 1080]);
}

#[test]
fn another_aspect_ratio_and_back_gives_the_same_pictures() {
    let (m, _d, ids) = two_clips();
    m.set_placement(ids[0], 300.0, 500.0, 2.0, 15.0, false).unwrap();
    let text = m.add_text("Hi".into()).unwrap().unwrap();
    let look =
        |m: &MobileSession| [ids[0], ids[1], text].map(|c| m.placement(c).unwrap()).map(|p| [p.x, p.y, p.width * p.scale, p.height * p.scale, p.rotation]);
    let before = look(&m);
    // a 16:9 picture fills a 16:9 frame
    m.set_aspect(16, 9).unwrap();
    let b = m.placement(ids[1]).unwrap();
    assert!((b.width * b.scale - 1920.0).abs() < 0.5 && (b.x, b.y) == (960.0, 540.0), "{b:?}");
    m.set_aspect(1, 1).unwrap();
    m.set_aspect(9, 16).unwrap();
    for (a, b) in before.iter().flatten().zip(look(&m).iter().flatten()) {
        assert!((a - b).abs() < 1e-6, "{before:?} became {:?}", look(&m));
    }
    m.undo();
    assert_eq!(m.timeline().unwrap().height, 1080, "each change is one undo step: back to 1:1");
}

#[test]
fn edits_across_a_text_never_fail_and_later_items_follow_the_main_track() {
    let (m, _d, ids) = two_clips();
    // a text across the cut at 2 s, and one later
    m.set_playhead(SEC);
    let across = m.add_text("across".into()).unwrap().unwrap();
    m.set_playhead(4 * SEC);
    let later = m.add_text("later".into()).unwrap().unwrap();
    let starts = |m: &MobileSession| (clip(m, across).start, clip(m, later).start);
    // the clips have no spare footage: the cut gives up 0.4 s
    m.set_transition(Some(ids[0]), Some(ids[1]), "dissolve".into(), 0.4, false).unwrap().unwrap();
    assert_eq!(starts(&m), (SEC, 4 * SEC - 12 * SEC / 30), "a transition");
    m.undo();
    m.set_speed(ids[0], 2.0).unwrap();
    assert_eq!(starts(&m), (SEC, 3 * SEC), "twice as fast");
    m.undo();
    m.trim(ids[0], false, -SEC / 2).unwrap();
    assert_eq!(starts(&m), (SEC, 4 * SEC - SEC / 2), "a trim");
    m.undo();
    m.delete_clip(ids[0]).unwrap();
    assert_eq!(starts(&m), (SEC, 2 * SEC), "a delete");
    assert_eq!(clip(&m, across).duration, 4 * SEC, "nothing is cut");
    m.undo();
    assert_eq!(starts(&m), (SEC, 4 * SEC));
}

#[test]
fn captions_follow_the_footage_they_were_made_from() {
    let (m, _d, ids) = two_clips();
    // a caption one second into the second clip (2 s to 5 s)
    m.execute("captions.add".into(), json!({"seconds": 3.0, "durationSeconds": 1.0}).to_string()).unwrap();
    let at = |m: &MobileSession| m.timeline().unwrap().captions.iter().map(|c| c.start).collect::<Vec<_>>();
    m.delete_clip(ids[0]).unwrap();
    assert_eq!(at(&m), vec![SEC], "the clip before it went");
    m.undo();
    assert_eq!((at(&m), main_clips(&m).len()), (vec![3 * SEC], 2), "one undo step");
    m.set_speed(ids[1], 2.0).unwrap();
    assert_eq!(at(&m), vec![2 * SEC + SEC / 2], "twice as fast");
    m.undo();
    m.trim(ids[1], true, SEC / 2).unwrap();
    assert_eq!(at(&m), vec![2 * SEC + SEC / 2], "half a second trimmed off its head");
    m.undo();
    m.reorder(ids[1], 0).unwrap();
    assert_eq!(at(&m), vec![SEC], "moved first");
    m.undo();
    m.delete_clip(ids[1]).unwrap();
    assert!(at(&m).is_empty(), "its footage is gone");
    m.undo();
    assert_eq!(at(&m), vec![3 * SEC]);
}

#[test]
fn a_main_track_insert_moves_later_items_whole_and_cuts_none() {
    let (m, _d, ids) = two_clips();
    // a text and a caption across the cut at 2 s, and one of each after it
    m.set_playhead(SEC);
    let across = m.add_text("across".into()).unwrap().unwrap();
    m.set_playhead(3 * SEC);
    let later = m.add_text("later".into()).unwrap().unwrap();
    m.execute("captions.add".into(), json!({"seconds": 1.0, "durationSeconds": 2.0}).to_string()).unwrap();
    m.execute("captions.add".into(), json!({"seconds": 3.0, "durationSeconds": 1.0}).to_string()).unwrap();
    let above = |m: &MobileSession| m.timeline().unwrap().lanes.iter().filter(|l| l.kind == LaneKind::Overlay).map(|l| l.clips.len()).sum::<usize>();
    let captions = |m: &MobileSession| m.timeline().unwrap().captions.iter().map(|c| (c.start, c.duration)).collect::<Vec<_>>();
    let texts = above(&m);
    let check = |m: &MobileSession, grew: i64, what: &str| {
        assert_eq!((clip(m, across).start, clip(m, across).duration), (SEC, 4 * SEC), "{what}: an item across the insert stays whole");
        assert_eq!(clip(m, later).start, 3 * SEC + grew, "{what}: a later item moves with the main track");
        assert_eq!(above(m), texts, "{what}: nothing is cut");
        assert_eq!(captions(m), vec![(SEC, 2 * SEC), (3 * SEC + grew, SEC)], "{what}: captions move the same way");
    };
    // the blank goes after the clip under the playhead: at 2 s
    m.set_playhead(SEC);
    m.add_blank().unwrap();
    check(&m, 4 * SEC, "blank");
    m.undo();
    check(&m, 0, "undone");
    m.select(Some(ids[0])).unwrap();
    m.duplicate(ids[0]).unwrap();
    check(&m, 2 * SEC, "duplicate");
    m.undo();
    // the still goes in at the playhead, after the start of the text across it
    m.set_playhead(SEC + SEC / 2);
    m.freeze(ids[0]).unwrap();
    check(&m, 4 * SEC, "freeze");
    m.undo();
    check(&m, 0, "each insert is one undo step");
}

#[test]
fn the_renderer_draws_mixes_and_reads_waveforms_without_the_session() {
    let (m, _d, ids) = two_clips();
    let r = m.renderer().unwrap();
    let f = r.frame(SEC / 2, 480, true, None).unwrap();
    assert_eq!((f.width, f.height), (270, 480));
    assert_eq!(f.rgba.len(), 270 * 480 * 4);
    // an edit while the snapshot is held doesn't change it
    m.delete_clip(ids[0]).unwrap();
    assert!(r.revision() < m.poll().revision);
    let pcm = r.mix(0, 4800);
    assert_eq!(pcm.len(), 4800 * 8);
    assert!(pcm.chunks(4).any(|b| f32::from_le_bytes([b[0], b[1], b[2], b[3]]).abs() > 1e-4), "the demo scene has sound");
    let c = clip(&m, ids[1]);
    let peaks = r.peaks(c.item, 0, SEC, 50);
    assert_eq!(peaks.len(), 50);
    assert!(peaks.iter().all(|p| (0.0..=1.0).contains(p)));
    let thumb = r.thumbnail(c.item, 0, 64, None).unwrap();
    assert!(thumb.width <= 128 && thumb.width > 0);
    let token = render::CancelToken::new();
    token.cancel();
    assert!(r.frame(0, 480, false, Some(token)).is_err());
}

#[test]
fn a_saved_project_opens_with_everything_in_place() {
    let (m, d, ids) = two_clips();
    m.set_filter(ids[0], "vivid".into(), 60.0, false, false).unwrap();
    m.set_transition(Some(ids[0]), Some(ids[1]), "push_left".into(), 0.4, false).unwrap();
    let path = d.join("project.fcproj").to_string_lossy().into_owned();
    m.save_project(path.clone()).unwrap();
    assert!(!m.poll().dirty);
    let n = MobileSession::new();
    let t = n.open_project(path).unwrap();
    assert_eq!(lane(&t, LaneKind::Main).clips.len(), 2);
    assert_eq!(lane(&t, LaneKind::Main).clips[0].filter, "vivid");
    assert_eq!(t.transitions[0].preset, "push_left");
}

#[test]
fn bad_input_is_an_error_not_a_crash() {
    let (m, _d, ids) = two_clips();
    assert!(m.split(999_999).is_err());
    assert!(m.set_filter(ids[0], "nope".into(), 50.0, false, false).is_err());
    assert!(m.set_effect(ids[0], "nope".into(), 50.0, false, false).is_err());
    assert!(m.set_transition(Some(ids[0]), Some(ids[1]), "nope".into(), 0.4, false).is_err());
    assert!(m.set_volume(ids[0], f64::INFINITY, false).is_ok());
    assert!(m.trim(ids[0], true, i64::MIN).is_ok());
    assert!(m.add_media(vec!["/no/such/file.mp4".into()]).is_err());
    assert!(m.execute("no.such.command".into(), String::new()).is_err());
    assert!(m.execute("timeline.razor".into(), "not json".into()).is_err());
    assert!(m.renderer().unwrap().frame(i64::MAX, 0, false, None).is_ok());
    assert!(m.renderer().unwrap().peaks(999_999, 0, SEC, 10).is_empty());
}

#[test]
fn the_export_plan_keeps_the_aspect_and_an_export_finishes() {
    let (m, d, _) = two_clips();
    let settings = |short, q| export::ExportSettings { short_side: short, fps: 30, quality: q, format: "h264".into() };
    let p = m.export_plan(settings(1080, export::ExportQuality::High)).unwrap();
    assert_eq!((p.width, p.height), (1080, 1920));
    let low = m.export_plan(settings(1080, export::ExportQuality::Low)).unwrap();
    assert!(low.estimated_bytes < p.estimated_bytes);
    assert_eq!(m.export_plan(settings(2160, export::ExportQuality::High)).unwrap().height, 3840);
    let out = d.join("out.mp4").to_string_lossy().into_owned();
    let job = m.start_export(out.clone(), settings(720, export::ExportQuality::Low)).unwrap();
    let start = std::time::Instant::now();
    let status = loop {
        let st = m.export_status(job).unwrap();
        if st.finished || start.elapsed().as_secs() > 120 {
            break st;
        }
        std::thread::sleep(std::time::Duration::from_millis(100));
    };
    assert!(status.finished && status.error.is_none(), "{status:?}");
    assert!(std::fs::metadata(&out).unwrap().len() > 1000);
}

/// Opens a real clip when `FILMCRAFT_TEST_CLIP` names one, checks the frame size and timing.
#[test]
fn a_real_clip_opens_and_plays_when_one_is_given() {
    let Ok(path) = std::env::var("FILMCRAFT_TEST_CLIP") else { return };
    let m = MobileSession::new();
    let info = m.open_clip(path).unwrap();
    assert!(info.width > 0 && info.duration > 0, "{info:?}");
    let frame = TICKS_PER_SECOND * info.rate_den / info.rate_num;
    let r = m.renderer().unwrap();
    let start = std::time::Instant::now();
    for i in 0..30 {
        let f = r.frame(i * frame, 1080, false, None).unwrap();
        assert_eq!(f.time, i * frame);
    }
    eprintln!("{}x{}: {:.1} ms a frame", info.width, info.height, start.elapsed().as_secs_f64() * 1000.0 / 30.0);
}

#[test]
fn clips_are_moved_scaled_and_turned_on_the_frame_as_one_undo_step() {
    let (m, _d, ids) = two_clips();
    let p = m.placement(ids[0]).unwrap();
    // a 16:9 clip fitted across a 9:16 frame, centred
    assert_eq!((p.x, p.y), (540.0, 960.0));
    assert!((p.width * p.scale - 1080.0).abs() < 2.0, "{p:?}");
    m.set_placement(ids[0], 300.0, 700.0, p.scale * 0.5, 15.0, true).unwrap();
    m.set_placement(ids[0], 320.0, 720.0, p.scale * 0.5, 30.0, true).unwrap();
    let q = m.placement(ids[0]).unwrap();
    assert_eq!((q.x, q.y, q.rotation), (320.0, 720.0, 30.0));
    assert!((q.scale - p.scale * 0.5).abs() < 1e-9);
    m.undo();
    assert_eq!(m.placement(ids[0]).unwrap().x, 540.0);
    assert!(m.set_placement(ids[0], f64::NAN, 0.0, 1.0, 0.0, false).is_err());
    // text moves by its centre too
    let t = m.add_text("Hi".into()).unwrap().unwrap();
    let before = m.placement(t).unwrap();
    m.set_placement(t, before.x + 100.0, before.y - 50.0, before.scale, 0.0, false).unwrap();
    let after = m.placement(t).unwrap();
    assert!((after.x - before.x - 100.0).abs() < 2.0 && (after.y - before.y + 50.0).abs() < 2.0, "{before:?} {after:?}");
}

#[test]
fn look_and_transition_previews_draw_the_clip_with_the_candidate() {
    let (m, _d, ids) = two_clips();
    let r = m.renderer().unwrap();
    let plain = r.frame(SEC / 2, 120, false, None).unwrap();
    let noir = r.look_preview(ids[0], "noir".into(), 100.0, String::new(), 0.0, SEC / 2, 120).unwrap();
    // cut to the clip's own 16:9 picture, not the portrait frame around it
    assert!(noir.width > noir.height && (f64::from(noir.width) / f64::from(noir.height) - 16.0 / 9.0).abs() < 0.1, "{}x{}", noir.width, noir.height);
    // grey: red, green and blue close together
    let grey =
        noir.rgba.chunks(4).filter(|p| p[3] > 0).all(|p| (i32::from(p[0]) - i32::from(p[1])).abs() < 12 && (i32::from(p[1]) - i32::from(p[2])).abs() < 12);
    assert!(grey);
    // the project itself is untouched
    assert_eq!(clip(&m, ids[0]).filter, "");
    let fx = r.look_preview(ids[0], String::new(), 0.0, "gaussian".into(), 80.0, SEC / 2, 120).unwrap();
    assert_ne!(fx.rgba, plain.rgba);
    for tr in ["dissolve", "push_left", "fade"] {
        let f = r.transition_preview(Some(ids[0]), Some(ids[1]), tr.into(), 0.8, 120).unwrap();
        assert!(f.width > 0);
    }
    assert!(r.transition_preview(None, Some(ids[0]), "fade".into(), 0.4, 120).is_ok());
    assert!(r.transition_preview(None, None, "fade".into(), 0.4, 120).is_err());
}

#[test]
fn picker_samples_draw_every_effect_and_transition() {
    for e in effect_presets() {
        let f = samples::effect_sample(e.id.clone(), 50.0, 96).unwrap();
        assert_eq!((f.width, f.height), (96, 96), "{}", e.id);
    }
    let plain = samples::transition_sample(String::new(), 0.4, 96).unwrap();
    let mut differ = 0;
    for t in transition_presets() {
        let f = samples::transition_sample(t.id.clone(), 0.4, 96).unwrap();
        if f.rgba != plain.rgba {
            differ += 1;
        }
    }
    // nearly every transition shows something different from a plain cut
    assert!(differ >= transition_presets().len() - 3, "{differ}");
    // the tiles play: the same transition differs along the way, and odd progress is clamped
    let first = transition_presets().into_iter().next().unwrap();
    let early = samples::transition_sample(first.id.clone(), 0.1, 96).unwrap();
    let late = samples::transition_sample(first.id.clone(), 0.9, 96).unwrap();
    assert_ne!(early.rgba, late.rgba);
    assert!(samples::transition_sample(first.id.clone(), f64::NAN, 96).is_ok());
    assert!(samples::transition_sample(first.id, 7.0, 96).is_ok());
    assert!(samples::effect_sample("nope".into(), 50.0, 96).is_err());
}

#[test]
fn new_text_sits_in_the_middle_of_the_frame_and_stays_centred_when_edited() {
    let m = MobileSession::new();
    m.new_project("P".into(), 1080, 1920, 30).unwrap();
    let id = m.add_text("Hello".into()).unwrap().unwrap();
    let p = m.placement(id).unwrap();
    assert!((p.x - 540.0).abs() < 1.0 && (p.y - 960.0).abs() < 1.0, "{p:?}");
    // the outline hugs the word, not the box it wraps in
    assert!(p.width > 150.0 && p.width < 900.0 && p.height > 50.0 && p.height < 300.0, "{p:?}");
    m.set_text(id, "Hello\nsecond line".into()).unwrap();
    let q = m.placement(id).unwrap();
    assert!((q.y - 960.0).abs() < 1.0 && q.height > p.height * 1.5, "{q:?}");
    let st = m.text_style(id).unwrap();
    m.set_text_style(id, text::TextStyle { width: 0.5, ..st }, false, false).unwrap();
    let r = m.placement(id).unwrap();
    assert!((r.x - 540.0).abs() < 1.0 && (r.y - 960.0).abs() < 1.0 && r.width <= 540.0, "{r:?}");
    // left-aligned, the letters start at the box's left edge (a quarter of the way in)
    m.set_text_style(id, text::TextStyle { width: 0.5, align: text::TextAlign::Left, ..m.text_style(id).unwrap() }, false, false).unwrap();
    let l = m.placement(id).unwrap();
    assert!((l.x - l.width / 2.0 - 270.0).abs() < 2.0, "{l:?}");
    // the text is drawn inside the frame
    let f = m.renderer().unwrap().frame(0, 270, false, None).unwrap();
    let lit = f.rgba.chunks(4).filter(|p| p[0] > 200 && p[1] > 200 && p[2] > 200).count();
    assert!(lit > 50, "{lit}");
}

fn say(text: &str) -> speech::SpeechSettings {
    speech::SpeechSettings { text: text.into(), voice: "basic-female".into(), pace: 1.0, pitch: 0 }
}

#[test]
fn speech_is_heard_first_added_on_an_audio_lane_and_said_again_in_its_place() {
    let (m, d, ids) = two_clips();
    let dir = d.to_string_lossy().into_owned();
    let heard = m.preview_speech(say("Hello there")).unwrap();
    assert!(heard.sample_rate > 0 && heard.pcm.len() > 4000, "{}", heard.pcm.len());
    m.set_playhead(SEC);
    let first = m.add_speech(say("Hello there"), dir.clone()).unwrap();
    let t = m.timeline().unwrap();
    let l = t.lanes.iter().find(|l| l.clips.iter().any(|c| c.id == first)).unwrap();
    // never A1, the lane that carries the videos' sound
    assert_eq!((l.kind, l.index, l.label.as_str()), (LaneKind::Audio, -2, "A2"));
    let c = clip(&m, first);
    assert!(c.speech && !c.voiceover && c.start == SEC && c.duration > SEC / 2, "{c:?}");
    assert_eq!(c.text, "Hello there");
    assert_eq!(t.selected, Some(first));
    assert_eq!(m.speech_settings(first).unwrap(), say("Hello there"));
    assert!(m.speech_settings(ids[0]).is_none() && !clip(&m, ids[0]).speech);
    // more words: a longer clip where the first was
    let longer = m.edit_speech(first, speech::SpeechSettings { pace: 0.8, ..say("Hello there, this sentence is a good deal longer") }, dir.clone()).unwrap();
    let c2 = clip(&m, longer);
    assert!(c2.start == SEC && c2.duration > c.duration, "{c2:?}");
    assert!(m.timeline().unwrap().lanes.iter().all(|l| l.clips.iter().all(|x| x.id != first)));
    assert_eq!(m.speech_settings(longer).unwrap().pace, 0.8);
    // one undo step back
    m.undo();
    assert_eq!(clip(&m, first).duration, c.duration);
    // a second one at the same time goes on another lane
    let other = m.add_speech(say("Again"), dir).unwrap();
    let t = m.timeline().unwrap();
    let lane_of = |id: u64| t.lanes.iter().find(|l| l.clips.iter().any(|c| c.id == id)).unwrap().index;
    assert_ne!(lane_of(other), lane_of(first));
    assert!(m.preview_speech(say("   ")).is_err());
}

#[test]
fn captions_come_from_what_is_said_fit_the_frame_and_can_be_edited() {
    use filmcraft_project::{Speaker, Transcript, Word};
    let (m, _d, ids) = two_clips();
    assert!(m.timeline().unwrap().captions.is_empty() && m.caption_look().is_none());
    let item = clip(&m, ids[0]).item;
    let w = |text: &str, a: f64, b: f64| Word {
        text: text.into(),
        start: Tick::from_seconds_f64(a),
        end: Tick::from_seconds_f64(b),
        speaker: None,
        confidence: 1.0,
    };
    let heard = Transcript {
        language: "en".into(),
        source: "whisper-tiny".into(),
        speakers: vec![Speaker { name: "Speaker 1".into() }],
        words: vec![w("Hello", 0.1, 0.4), w("phone", 0.45, 0.8), w("world.", 0.85, 1.3)],
    };
    let plain = m.renderer().unwrap().frame(SEC / 2, 270, false, None).unwrap();
    let n = speech::make_captions(&mut m.lock(), vec![(ItemId(item), heard)]).unwrap();
    assert_eq!(n, 1);
    let t = m.timeline().unwrap();
    assert_eq!(t.captions.len(), 1);
    assert_eq!(t.captions[0].text, "Hello phone world.");
    let look = m.caption_look().unwrap();
    assert!((look.scale - 1.0).abs() < 0.01 && look.position == speech::CaptionPosition::Bottom && look.background, "{look:?}");
    // drawn on the picture
    let shown = m.renderer().unwrap().frame(SEC / 2, 270, false, None).unwrap();
    assert_ne!(plain.rgba, shown.rgba);
    let undo_before = m.poll().undo_label;
    for k in 1..=5 {
        let scale = 1.0 + 0.1 * f64::from(k);
        m.set_caption_look(speech::CaptionLook { scale, position: speech::CaptionPosition::Top, background: false }, true).unwrap();
    }
    m.undo();
    // a drag is one undo step
    assert_eq!(m.poll().undo_label, undo_before);
    m.set_caption_look(speech::CaptionLook { scale: 1.5, position: speech::CaptionPosition::Top, background: false }, false).unwrap();
    let look = m.caption_look().unwrap();
    assert!((look.scale - 1.5).abs() < 0.01 && look.position == speech::CaptionPosition::Top && !look.background, "{look:?}");
    let id = t.captions[0].id;
    m.set_caption_text(id, "Hi world".into()).unwrap();
    assert_eq!(m.timeline().unwrap().captions[0].text, "Hi world");
    // without the box the words get a dark edge
    assert!(m.lock().active_sequence().unwrap().caption_tracks[0].style.outline > 0.0);
    // making them again replaces them, on one track, from the kept transcript, in the same look
    assert_eq!(speech::make_captions(&mut m.lock(), vec![]).unwrap(), 1);
    assert_eq!(m.lock().active_sequence().unwrap().caption_tracks.len(), 1);
    assert_eq!(m.caption_look().unwrap(), look);
    m.set_caption_text(m.timeline().unwrap().captions[0].id, " ".into()).unwrap();
    assert!(m.timeline().unwrap().captions.is_empty());
    m.undo();
    assert_eq!(m.timeline().unwrap().captions.len(), 1);
    m.delete_captions().unwrap();
    assert!(m.timeline().unwrap().captions.is_empty());
    m.undo();
    assert_eq!(m.timeline().unwrap().captions.len(), 1);
}

#[test]
fn caption_jobs_need_sound_and_a_known_model_and_report_how_they_end() {
    let m = MobileSession::new();
    m.new_project("P".into(), 1080, 1920, 30).unwrap();
    assert!(m.start_captions("whisper-tiny".into(), "auto".into()).is_err(), "nothing to listen to");
    let (m, _d, _) = two_clips();
    assert!(m.start_captions("whisper-huge".into(), "auto".into()).is_err());
    let job = m.start_captions("whisper-tiny".into(), "en".into()).unwrap();
    let mut st = m.caption_status(job).unwrap();
    for _ in 0..1200 {
        if st.finished {
            break;
        }
        std::thread::sleep(std::time::Duration::from_millis(100));
        st = m.caption_status(job).unwrap();
    }
    // without the model downloaded it says so; with it, the demo scenes' sound has no words
    assert!(st.finished, "{st:?}");
    assert!(st.error.is_some() || st.captions == 0, "{st:?}");
    assert!(m.caption_status(job).is_err(), "a finished job is gone");
    let job = m.start_captions("whisper-tiny".into(), "en".into()).unwrap();
    m.cancel_captions(job);
    for _ in 0..1200 {
        if m.caption_status(job).map(|s| s.finished).unwrap_or(true) {
            break;
        }
        std::thread::sleep(std::time::Duration::from_millis(100));
    }
}

/// Makes captions with the real speech model when `FILMCRAFT_TEST_SPEECH` names a clip of clear
/// English speech (and `FILMCRAFT_DATA_DIR` holds `models/whisper-tiny`).
#[test]
fn captions_from_real_speech() {
    let Ok(path) = std::env::var("FILMCRAFT_TEST_SPEECH") else { return };
    let m = MobileSession::new();
    m.new_project("P".into(), 1080, 1920, 30).unwrap();
    m.add_media(vec![path]).unwrap();
    let t0 = std::time::Instant::now();
    let job = m.start_captions("whisper-tiny".into(), "auto".into()).unwrap();
    let mut st = m.caption_status(job).unwrap();
    while !st.finished {
        std::thread::sleep(std::time::Duration::from_millis(200));
        st = m.caption_status(job).unwrap();
    }
    let t = m.timeline().unwrap();
    let words: Vec<String> = t.captions.iter().map(|c| c.text.replace('\n', " / ")).collect();
    eprintln!("{st:?} in {:.1} s: {words:#?}", t0.elapsed().as_secs_f64());
    assert!(st.error.is_none() && st.captions > 0, "{st:?}");
    assert!(words.join(" ").to_lowercase().contains("fox"));
    // a picture to look at: FILMCRAFT_TEST_SPEECH_PNG names where
    if let Ok(out) = std::env::var("FILMCRAFT_TEST_SPEECH_PNG") {
        let c = &t.captions[1];
        let f = m.renderer().unwrap().frame(c.start + c.duration / 2, 960, false, None).unwrap();
        std::fs::write(out, fx::encode_png(f.rgba, f.width, f.height).unwrap()).unwrap();
    }
}

/// A natural voice says a sentence and the speech model hears it back, when `FILMCRAFT_TEST_VOICES`
/// is set (and `FILMCRAFT_DATA_DIR` holds `models/kokoro-82m` and `models/whisper-tiny`).
#[test]
fn natural_speech_is_heard_back_as_captions() {
    if std::env::var("FILMCRAFT_TEST_VOICES").is_err() {
        return;
    }
    assert!(speech::voice_package().installed);
    let v = speech::voices();
    assert!(v.iter().any(|v| v.natural && v.installed && v.id == "kokoro-heart"), "{v:?}");
    let (m, d, _) = two_clips();
    let t0 = std::time::Instant::now();
    let st = speech::SpeechSettings { text: "Captions and voices are made right on the phone.".into(), voice: "kokoro-heart".into(), pace: 1.0, pitch: 0 };
    let clip = m.add_speech(st, d.to_string_lossy().into_owned()).unwrap();
    eprintln!("speech in {:.1} s: {:?}", t0.elapsed().as_secs_f64(), self::clip(&m, clip).duration as f64 / SEC as f64);
    let job = m.start_captions("whisper-tiny".into(), "en".into()).unwrap();
    let mut s = m.caption_status(job).unwrap();
    while !s.finished {
        std::thread::sleep(std::time::Duration::from_millis(200));
        s = m.caption_status(job).unwrap();
    }
    let words: Vec<String> = m.timeline().unwrap().captions.iter().map(|c| c.text.replace('\n', " ")).collect();
    eprintln!("{s:?}: {words:?}");
    let all = words.join(" ").to_lowercase();
    assert!(all.contains("captions") && all.contains("phone"), "{all}");
}

#[test]
fn words_over_a_video_with_no_words_are_captioned_and_talking_over_is_heard_once() {
    use filmcraft_project::{Transcript, Word};
    let (m, d, ids) = two_clips();
    m.set_playhead(SEC / 2);
    let over = m.add_audio(vec![tone(&d, 1.5)]).unwrap()[0];
    let w = |text: &str, a: f64, b: f64| Word {
        text: text.into(),
        start: Tick::from_seconds_f64(a),
        end: Tick::from_seconds_f64(b),
        speaker: None,
        confidence: 1.0,
    };
    let t = |words: Vec<Word>| Transcript { language: "en".into(), source: "whisper-tiny".into(), speakers: vec![], words };
    let video = clip(&m, ids[0]).item;
    let voice = clip(&m, over).item;
    // the video's own sound has no words: the voice-over above it is captioned
    let n =
        speech::make_captions(&mut m.lock(), vec![(ItemId(video), t(vec![])), (ItemId(voice), t(vec![w("Over", 0.1, 0.4), w("here.", 0.5, 0.9)]))]).unwrap();
    assert_eq!(n, 1);
    let c = &m.timeline().unwrap().captions[0];
    assert_eq!(c.text, "Over here.");
    // the voice-over starts half a second in: its words do too
    assert!(c.start >= SEC / 2, "{c:?}");
    // when the video's sound says something at the same moment, that is what is captioned
    let n = speech::make_captions(&mut m.lock(), vec![(ItemId(video), t(vec![w("Hello", 0.6, 0.9), w("there.", 1.0, 1.3)]))]).unwrap();
    assert_eq!(n, 1);
    assert_eq!(m.timeline().unwrap().captions[0].text, "Hello there.");
}

#[test]
fn a_transition_on_a_cut_without_spare_footage_shortens_the_video_by_its_length() {
    let (m, _d, ids) = two_clips();
    let before = m.timeline().unwrap().duration;
    assert_eq!(before, 5 * SEC);
    // each 2 s / 3 s clip lends a third of itself: the cut takes at most 2 × 2/3 s
    let max = m.max_transition(Some(ids[0]), Some(ids[1]));
    assert!((max - 4.0 / 3.0).abs() < 0.01, "{max}");
    let t = m.set_transition(Some(ids[0]), Some(ids[1]), "dissolve".into(), 0.4, false).unwrap().unwrap();
    let tl = m.timeline().unwrap();
    // 0.2 s off the end of the first clip and the start of the second
    assert_eq!(tl.duration, before - 2 * SEC / 5, "{}", tl.duration);
    let main = main_clips(&m);
    assert_eq!(main[0].duration, 2 * SEC - SEC / 5);
    assert_eq!(main[1].source_in, SEC / 5);
    assert_eq!(tl.transitions.iter().find(|x| x.id == t).unwrap().duration, 2 * SEC / 5);
    // longer: the clips give up a little more; taking it away gives nothing back
    m.set_transition_duration(t, 0.8).unwrap();
    assert_eq!(m.timeline().unwrap().duration, before - 4 * SEC / 5);
    m.set_transition(Some(ids[0]), Some(ids[1]), String::new(), 0.0, false).unwrap();
    assert_eq!(m.timeline().unwrap().duration, before - 4 * SEC / 5);
    // one undo step each
    m.undo();
    m.undo();
    assert_eq!(m.timeline().unwrap().duration, before - 2 * SEC / 5);
    m.undo();
    assert_eq!(m.timeline().unwrap().duration, before);
}

// ---- packages 1-3 ----

#[test]
fn package1_fine_trim_copy_paste_ripple_delete_and_markers() {
    let (m, _d, ids) = two_clips(); // 2 s + 3 s at 30 fps
    m.forget_history();
    // slip needs source handles: shorten the second clip's tail first,
    // then slip into the handle (source moves, position does not).
    m.fine_trim(ids[1], "rippleOut".into(), -15).unwrap();
    let start = clip(&m, ids[1]).start;
    m.fine_trim(ids[1], "slip".into(), 15).unwrap();
    let c = clip(&m, ids[1]);
    assert_eq!(c.start, start);
    assert!(c.source_in > 0, "slip moved the source window: {}", c.source_in);
    // roll the cut between the clips back 15 frames (the slip left the
    // second clip a head handle to roll into); total length is kept
    let total = m.timeline().unwrap().duration;
    let before = main_clips(&m);
    m.fine_trim(ids[0], "roll".into(), -15).unwrap();
    let after = main_clips(&m);
    assert_eq!(after[0].duration, before[0].duration - SEC / 2);
    assert_eq!(after[1].start, before[1].start - SEC / 2);
    assert_eq!(m.timeline().unwrap().duration, total, "roll keeps total length");
    // slide + rate stretch run without error and are undoable
    m.fine_trim(ids[1], "slide".into(), -5).unwrap();
    m.fine_trim(ids[1], "rateStretch".into(), 30).unwrap();
    assert!(m.poll().can_undo);
    // copy + paste insert at the end grows the timeline
    let end = m.timeline().unwrap().duration;
    m.set_playhead(end);
    assert!(m.copy_clip(ids[0]).unwrap() >= 1);
    assert!(m.timeline().unwrap().has_clipboard);
    m.paste(true).unwrap();
    assert!(m.timeline().unwrap().duration > end);
    // ripple delete the pasted clip's neighbour closes the gap
    let dur = m.timeline().unwrap().duration;
    m.ripple_delete(ids[1]).unwrap();
    assert!(m.timeline().unwrap().duration < dur);
    // markers: add, edit, step, delete; in/out + lift
    m.set_playhead(SEC);
    let mk = m.add_marker("note".into()).unwrap();
    m.edit_marker(mk, "renamed".into(), "hello".into(), "Blue".into(), 30).unwrap();
    let markers = m.timeline().unwrap().markers;
    assert_eq!(markers.len(), 1);
    assert_eq!(markers[0].name, "renamed");
    assert_eq!(markers[0].duration, SEC);
    m.set_playhead(0);
    assert_eq!(m.marker_step(true).unwrap(), SEC);
    m.delete_marker(mk).unwrap();
    assert!(m.timeline().unwrap().markers.is_empty());
    m.set_playhead(0);
    m.mark_in_out(true, false).unwrap();
    m.set_playhead(SEC);
    m.mark_in_out(false, false).unwrap();
    let t = m.timeline().unwrap();
    assert_eq!((t.mark_in, t.mark_out), (Some(0), Some(SEC)));
    assert!(!t.history_undo.is_empty(), "history panel has labels");
    // linked selection toggle is reflected in the model
    m.set_linked_selection(false).unwrap();
    assert!(!m.timeline().unwrap().linked_selection);
    m.set_linked_selection(true).unwrap();
    assert!(m.timeline().unwrap().linked_selection);
}

#[test]
fn package1_three_point_insert_and_overwrite() {
    let (m, _d, ids) = two_clips();
    m.forget_history();
    m.set_playhead(5 * SEC);
    m.three_point(ids[0], true).unwrap();
    assert_eq!(m.timeline().unwrap().duration, 7 * SEC, "insert added the 2 s clip");
    m.undo();
    assert_eq!(m.timeline().unwrap().duration, 5 * SEC);
    m.set_playhead(0);
    m.three_point(ids[1], false).unwrap();
    assert_eq!(m.timeline().unwrap().duration, 5 * SEC, "overwrite keeps length");
}

#[test]
fn package2_gain_normalize_crossfade_and_track_flags() {
    let (m, _d, ids) = two_clips();
    m.forget_history();
    let peak = m.audio_peak(ids[0]).unwrap();
    assert!(peak.is_some(), "demo clip has a measurable peak");
    m.audio_gain(ids[0], "set".into(), -6.0).unwrap();
    assert!((clip(&m, ids[0]).gain_db + 6.0).abs() < 0.01);
    m.audio_gain(ids[0], "adjust".into(), 3.0).unwrap();
    assert!((clip(&m, ids[0]).gain_db + 3.0).abs() < 0.01);
    m.audio_gain(ids[0], "normalizeMax".into(), -1.0).unwrap();
    let peak = m.audio_peak(ids[0]).unwrap().unwrap();
    assert!((peak + 1.0).abs() < 0.5, "normalized peak {peak}");
    m.normalize_mix(-1.0).unwrap();
    m.crossfade(ids[0], false, 12).unwrap();
    let c = clip(&m, ids[0]);
    let track = c.audio_track.expect("audio track id exposed");
    m.set_track_flags(track, Some(true), Some(true), Some(false)).unwrap();
    let c = clip(&m, ids[0]);
    assert!(c.track_muted && c.track_solo && !c.track_sync_lock);
    // undo walks back through the package edits
    assert!(m.undo().is_some());
}

#[test]
fn package3_caption_file_import_export_round_trip_and_save_reopen() {
    let (m, d, _ids) = two_clips();
    m.forget_history();
    let srt = d.join("subs.srt");
    std::fs::write(&srt, "1\n00:00:00,500 --> 00:00:02,000\nHello world\n\n2\n00:00:02,500 --> 00:00:04,000\nSecond line\n").unwrap();
    assert_eq!(m.import_captions(srt.to_string_lossy().into_owned()).unwrap(), 2);
    let caps = m.timeline().unwrap().captions;
    assert_eq!(caps.len(), 2);
    assert!(caps[0].text.contains("Hello world"));
    // export srt + vtt and re-read the files
    let out_srt = d.join("out.srt");
    assert_eq!(m.export_captions(out_srt.to_string_lossy().into_owned()).unwrap(), 2);
    let text = std::fs::read_to_string(&out_srt).unwrap();
    assert!(text.contains("Hello world") && text.contains("-->"), "{text}");
    let out_vtt = d.join("out.vtt");
    m.export_captions(out_vtt.to_string_lossy().into_owned()).unwrap();
    let text = std::fs::read_to_string(&out_vtt).unwrap();
    assert!(text.starts_with("WEBVTT"), "{text}");
    // save + reopen keeps captions and markers
    m.set_playhead(SEC);
    m.add_marker("keep".into()).unwrap();
    let proj = d.join("p.fcproj");
    m.save_project(proj.to_string_lossy().into_owned()).unwrap();
    let m2 = MobileSession::new();
    let t = m2.open_project(proj.to_string_lossy().into_owned()).unwrap();
    assert_eq!(t.captions.len(), 2);
    assert_eq!(t.markers.len(), 1);
    assert_eq!(t.markers[0].name, "keep");
}

// ---- package 5 ----

#[test]
fn package5_effects_keyframes_blend_mask_and_save_reopen() {
    let (m, d, ids) = two_clips(); // 2 s + 3 s at 30 fps
    m.forget_history();
    // the library is the engine's whole video-effect set, categorised
    let catalog = crate::fx_catalog();
    assert!(catalog.len() > 90, "library has {} effects", catalog.len());
    assert!(catalog.iter().any(|e| e.id == "gaussian_blur" && e.category.contains("Blur")));
    assert!(catalog.iter().all(|e| !e.category.is_empty()));
    // intrinsic Motion/Opacity ride along with their params
    let fx = m.clip_effects(ids[0]).unwrap();
    let motion = fx.iter().find(|e| e.effect == "motion").expect("motion intrinsic");
    assert!(motion.intrinsic);
    for id in ["position", "scale", "rotation", "anchor", "anti_flicker"] {
        assert!(motion.params.iter().any(|p| p.id == id), "motion param {id}");
    }
    let opacity = fx.iter().find(|e| e.effect == "opacity").expect("opacity intrinsic");
    let blend = opacity.params.iter().find(|p| p.id == "blend").expect("blend param");
    assert_eq!(blend.choices.len(), 27, "Normal + 26 blend modes");
    // blend mode: Multiply (index 3) sticks, undo takes it back
    m.fx_set_param(ids[0], opacity.index, "blend".into(), "choice".into(), 3.0, 0.0, false).unwrap();
    let fx = m.clip_effects(ids[0]).unwrap();
    let blend = fx.iter().find(|e| e.effect == "opacity").unwrap().params.iter().find(|p| p.id == "blend").unwrap();
    assert_eq!(blend.value, 3.0);
    m.undo();
    // apply an effect, tune a param, toggle, reset, remove
    let idx = m.fx_apply(ids[0], "gaussian_blur".into()).unwrap();
    let fx = m.clip_effects(ids[0]).unwrap();
    let blur = fx.iter().find(|e| e.index == idx).expect("blur applied");
    assert_eq!(blur.effect, "gaussian_blur");
    let amount = blur.params.iter().find(|p| p.kind == "float").expect("blur has a float param").clone();
    m.fx_set_param(ids[0], idx, amount.id.clone(), "float".into(), amount.max / 2.0, 0.0, false).unwrap();
    let fx = m.clip_effects(ids[0]).unwrap();
    let v = fx.iter().find(|e| e.index == idx).unwrap().params.iter().find(|p| p.id == amount.id).unwrap().value;
    assert!((v - amount.max / 2.0).abs() < 0.01, "param set: {v}");
    m.fx_toggle_enabled(ids[0], idx).unwrap();
    assert!(!m.clip_effects(ids[0]).unwrap().iter().find(|e| e.index == idx).unwrap().enabled);
    m.fx_toggle_enabled(ids[0], idx).unwrap();
    // keyframes on the effect param: animate, add at playhead, move playhead,
    // set value there, interpolation, then read back two keyframes
    m.set_playhead(0);
    m.fx_toggle_animation(ids[0], idx, amount.id.clone()).unwrap();
    m.set_playhead(SEC);
    m.fx_set_param(ids[0], idx, amount.id.clone(), "float".into(), amount.max / 4.0, 0.0, false).unwrap();
    let fx = m.clip_effects(ids[0]).unwrap();
    let p = fx.iter().find(|e| e.index == idx).unwrap().params.iter().find(|p| p.id == amount.id).unwrap().clone();
    assert!(p.animated && p.keyframes.len() >= 2, "keyframes: {}", p.keyframes.len());
    let last = p.keyframes.last().unwrap().clone();
    m.fx_keyframe_interpolation(ids[0], idx, amount.id.clone(), last.media_time, "hold".into()).unwrap();
    let fx = m.clip_effects(ids[0]).unwrap();
    let p = fx.iter().find(|e| e.index == idx).unwrap().params.iter().find(|p| p.id == amount.id).unwrap();
    assert_eq!(p.keyframes.last().unwrap().interpolation, "hold");
    // motion keyframe: scale animated across the clip
    let fx = m.clip_effects(ids[0]).unwrap();
    let mi = fx.iter().find(|e| e.effect == "motion").unwrap().index;
    m.set_playhead(0);
    m.fx_toggle_animation(ids[0], mi, "scale".into()).unwrap();
    m.set_playhead(SEC);
    m.fx_set_param(ids[0], mi, "scale".into(), "float".into(), 150.0, 0.0, false).unwrap();
    let fx = m.clip_effects(ids[0]).unwrap();
    let scale = fx.iter().find(|e| e.effect == "motion").unwrap().params.iter().find(|p| p.id == "scale").unwrap();
    assert!(scale.animated && scale.keyframes.len() >= 2);
    assert!((scale.value - 150.0).abs() < 0.01, "scale at playhead {}", scale.value);
    // mask on the blur: ellipse, feather/opacity/expansion/invert/mode, move, remove
    let mask = m.fx_mask_add(ids[0], idx, "ellipse".into(), vec![]).unwrap();
    m.fx_mask_set(ids[0], idx, mask, 25.0, 80.0, 5.0, true, "subtract".into(), false).unwrap();
    m.fx_mask_translate(ids[0], idx, mask, 10.0, -5.0).unwrap();
    let fx = m.clip_effects(ids[0]).unwrap();
    let masks = &fx.iter().find(|e| e.index == idx).unwrap().masks;
    assert_eq!(masks.len(), 1);
    assert_eq!((masks[0].feather, masks[0].opacity, masks[0].expansion), (25.0, 80.0, 5.0));
    assert!(masks[0].inverted && masks[0].mode == "subtract" && masks[0].vertices >= 4);
    // free-drawn bezier mask on opacity
    let oi = fx.iter().find(|e| e.effect == "opacity").unwrap().index;
    let path = vec![vec![10.0, 10.0], vec![100.0, 10.0], vec![100.0, 80.0], vec![10.0, 80.0]];
    assert_eq!(m.fx_mask_add(ids[0], oi, "bezier".into(), path).unwrap(), 0);
    // save + reopen keeps effect, keyframes, blend and masks
    m.fx_set_param(ids[0], oi, "blend".into(), "choice".into(), 5.0, 0.0, false).unwrap();
    let proj = d.join("fx.fcproj");
    m.save_project(proj.to_string_lossy().into_owned()).unwrap();
    let m2 = MobileSession::new();
    m2.open_project(proj.to_string_lossy().into_owned()).unwrap();
    let fx = m2.clip_effects(ids[0]).unwrap();
    let blur = fx.iter().find(|e| e.effect == "gaussian_blur").expect("blur survives reopen");
    assert_eq!(blur.masks.len(), 1);
    assert!(blur.params.iter().any(|p| p.animated && p.keyframes.len() >= 2));
    let op = fx.iter().find(|e| e.effect == "opacity").unwrap();
    assert_eq!(op.masks.len(), 1);
    assert_eq!(op.params.iter().find(|p| p.id == "blend").unwrap().value, 5.0);
    // remove mask + effect on the reopened session; undo restores the effect
    m2.fx_mask_remove(ids[0], blur.index, 0).unwrap();
    m2.fx_remove(ids[0], blur.index).unwrap();
    assert!(m2.clip_effects(ids[0]).unwrap().iter().all(|e| e.effect != "gaussian_blur"));
    m2.undo();
    assert!(m2.clip_effects(ids[0]).unwrap().iter().any(|e| e.effect == "gaussian_blur"));
}


// ---- package 4 ----

#[test]
fn package4_lumetri_sections_curves_wheels_hsl_vignette_scopes_and_save_reopen() {
    let (m, d, ids) = two_clips();
    m.forget_history();
    // opening Color applies Lumetri; every section's params ride the bridge
    let idx = m.lumetri_ensure(ids[0]).unwrap();
    assert_eq!(m.lumetri_ensure(ids[0]).unwrap(), idx, "ensure is idempotent");
    let fx = m.clip_effects(ids[0]).unwrap();
    let lum = fx.iter().find(|e| e.effect == "lumetri").expect("lumetri applied");
    for group in ["Basic Correction", "Creative", "Curves", "Color Wheels & Match", "HSL Secondary", "Vignette"] {
        assert!(lum.params.iter().any(|p| p.group == group), "section {group}");
    }
    for id in ["temperature", "tint", "exposure", "contrast", "highlights", "shadows", "whites", "blacks", "saturation"] {
        assert!(lum.params.iter().any(|p| p.id == id && p.kind == "float"), "basic {id}");
    }
    assert!(lum.params.iter().any(|p| p.id == "look" && p.kind == "choice" && p.choices.len() >= 8));
    assert!(lum.params.iter().any(|p| p.id == "curve_luma" && p.kind == "curve" && !p.hue && p.points.len() == 2));
    assert!(lum.params.iter().any(|p| p.id == "hue_vs_sat" && p.kind == "curve" && p.hue));
    assert!(lum.params.iter().any(|p| p.id == "wheel_midtones" && p.kind == "wheel"));
    assert!(lum.params.iter().any(|p| p.id == "shadow_tint" && p.kind == "color" && p.color.len() == 4));
    // basic + creative edits, with a keyframe on exposure
    m.set_playhead(0);
    m.fx_set_param(ids[0], idx, "temperature".into(), "float".into(), 40.0, 0.0, false).unwrap();
    m.fx_toggle_animation(ids[0], idx, "exposure".into()).unwrap();
    m.set_playhead(SEC);
    m.fx_set_param(ids[0], idx, "exposure".into(), "float".into(), 1.5, 0.0, false).unwrap();
    m.fx_set_param(ids[0], idx, "look".into(), "choice".into(), 1.0, 0.0, false).unwrap();
    m.fx_set_param(ids[0], idx, "faded_film".into(), "float".into(), 25.0, 0.0, false).unwrap();
    // curve, wheel and color editors (the Package 5 gap)
    m.fx_set_param_points(ids[0], idx, "curve_luma".into(), "curve".into(), vec![vec![0.0, 0.1], vec![0.5, 0.65], vec![1.0, 0.95]], false).unwrap();
    m.fx_set_param_points(ids[0], idx, "hue_vs_sat".into(), "curve".into(), vec![vec![0.0, 0.5], vec![0.33, 0.8], vec![1.0, 0.5]], false).unwrap();
    m.fx_set_param_points(ids[0], idx, "wheel_midtones".into(), "wheel".into(), vec![vec![0.3, 0.4]], false).unwrap();
    m.fx_set_param_points(ids[0], idx, "shadow_tint".into(), "color".into(), vec![vec![0.2, 0.4, 0.9, 1.0]], false).unwrap();
    // HSL secondary + vignette
    m.lumetri_section(ids[0], "hsl".into(), true).unwrap();
    m.fx_set_param(ids[0], idx, "hsl_hue".into(), "float".into(), 210.0, 0.0, false).unwrap();
    m.fx_set_param(ids[0], idx, "hsl_sat".into(), "float".into(), 60.0, 0.0, false).unwrap();
    m.fx_set_param(ids[0], idx, "vignette_amount".into(), "float".into(), -2.0, 0.0, false).unwrap();
    m.fx_set_param(ids[0], idx, "vignette_feather".into(), "float".into(), 70.0, 0.0, false).unwrap();
    // section toggle off/on
    m.lumetri_section(ids[0], "curves".into(), false).unwrap();
    let fx = m.clip_effects(ids[0]).unwrap();
    let lum = fx.iter().find(|e| e.effect == "lumetri").unwrap();
    assert_eq!(lum.params.iter().find(|p| p.id == "curves_on").unwrap().value, 0.0);
    m.lumetri_section(ids[0], "curves".into(), true).unwrap();
    // read everything back
    let fx = m.clip_effects(ids[0]).unwrap();
    let lum = fx.iter().find(|e| e.effect == "lumetri").unwrap().clone();
    let param = |id: &str| lum.params.iter().find(|p| p.id == id).unwrap().clone();
    assert_eq!(param("temperature").value, 40.0);
    assert!(param("exposure").animated && param("exposure").keyframes.len() >= 2);
    assert!((param("exposure").value - 1.5).abs() < 0.01);
    assert_eq!(param("look").value, 1.0);
    assert_eq!(param("curve_luma").points.len(), 3);
    assert!((param("curve_luma").points[1][1] - 0.65).abs() < 0.001);
    assert_eq!(param("wheel_midtones").points, vec![vec![0.3, 0.4]]);
    assert!((param("shadow_tint").color[2] - 0.9).abs() < 0.001);
    assert_eq!(param("hsl_on").value, 1.0);
    assert_eq!(param("vignette_amount").value, -2.0);
    // scopes of the graded frame
    let scopes = m.scopes().unwrap();
    assert!(!scopes.waveform.is_empty() && scopes.waveform.iter().all(|t| t.columns.len() == 96));
    assert!(!scopes.parade.is_empty());
    assert_eq!(scopes.hist_y.len(), 256);
    assert!(scopes.hist_y.iter().sum::<u32>() > 0);
    assert!(!scopes.vector_points.is_empty());
    assert_eq!(scopes.vector_mean.len(), 2);
    // reset one section: basic returns to defaults, curves keep their edit
    m.lumetri_reset_section(ids[0], "Basic Correction".into()).unwrap();
    let fx = m.clip_effects(ids[0]).unwrap();
    let lum = fx.iter().find(|e| e.effect == "lumetri").unwrap();
    assert_eq!(lum.params.iter().find(|p| p.id == "temperature").unwrap().value, 0.0);
    assert_eq!(lum.params.iter().find(|p| p.id == "curve_luma").unwrap().points.len(), 3);
    m.undo(); // the whole section reset is one step
    let fx = m.clip_effects(ids[0]).unwrap();
    assert_eq!(fx.iter().find(|e| e.effect == "lumetri").unwrap().params.iter().find(|p| p.id == "temperature").unwrap().value, 40.0);
    // save + reopen keeps the grade
    let proj = d.join("color.fcproj");
    m.save_project(proj.to_string_lossy().into_owned()).unwrap();
    let m2 = MobileSession::new();
    m2.open_project(proj.to_string_lossy().into_owned()).unwrap();
    let fx = m2.clip_effects(ids[0]).unwrap();
    let lum = fx.iter().find(|e| e.effect == "lumetri").expect("lumetri survives reopen");
    assert_eq!(lum.params.iter().find(|p| p.id == "temperature").unwrap().value, 40.0);
    assert_eq!(lum.params.iter().find(|p| p.id == "curve_luma").unwrap().points.len(), 3);
    assert_eq!(lum.params.iter().find(|p| p.id == "wheel_midtones").unwrap().points, vec![vec![0.3, 0.4]]);
    assert!(lum.params.iter().find(|p| p.id == "exposure").unwrap().animated);
}

#[test]
fn package4_lut_import_apply_builtin_clear_and_save_reopen() {
    let (m, d, ids) = two_clips();
    m.forget_history();
    m.lumetri_ensure(ids[0]).unwrap();
    // builtin LUTs are listed before any import
    let luts = m.lut_list().unwrap();
    assert!(luts.iter().any(|l| l.builtin), "builtin LUTs listed");
    // a small valid .cube (2^3, identity) generated here
    let cube = d.join("ana-test.cube");
    std::fs::write(&cube, "TITLE \"ana-test\"\nLUT_3D_SIZE 2\n0 0 0\n1 0 0\n0 1 0\n1 1 0\n0 0 1\n1 0 1\n0 1 1\n1 1 1\n").unwrap();
    let name = m.lumetri_import_lut(ids[0], "input".into(), cube.to_string_lossy().into_owned()).unwrap();
    assert_eq!(name, "ana-test");
    let lut_text = |m: &MobileSession, id: &str| {
        m.clip_effects(ids[0]).unwrap().iter().find(|e| e.effect == "lumetri").unwrap()
            .params.iter().find(|p| p.id == id).unwrap().text.clone()
    };
    let reference = lut_text(&m, "input_lut");
    assert!(reference.starts_with("lib:"), "embedded library ref: {reference}");
    assert!(m.lut_list().unwrap().iter().any(|l| !l.builtin && l.name == "ana-test" && l.reference == reference));
    // apply the same LUT as Look, then a builtin, then clear
    m.lumetri_set_lut(ids[0], "look".into(), reference.clone()).unwrap();
    assert_eq!(lut_text(&m, "look_lut"), reference);
    let builtin = m.lut_list().unwrap().into_iter().find(|l| l.builtin).unwrap();
    m.lumetri_set_lut(ids[0], "look".into(), builtin.reference.clone()).unwrap();
    assert_eq!(lut_text(&m, "look_lut"), builtin.reference);
    m.lumetri_set_lut(ids[0], "look".into(), String::new()).unwrap();
    assert_eq!(lut_text(&m, "look_lut"), "");
    // invalid .cube is a clear error, slot unchanged
    let bad = d.join("bad.cube");
    std::fs::write(&bad, "not a lut\n").unwrap();
    assert!(m.lumetri_import_lut(ids[0], "input".into(), bad.to_string_lossy().into_owned()).is_err());
    assert_eq!(lut_text(&m, "input_lut"), reference);
    // save + reopen: embedded LUT survives without the source file
    std::fs::remove_file(&cube).unwrap();
    let proj = d.join("lut.fcproj");
    m.save_project(proj.to_string_lossy().into_owned()).unwrap();
    let m2 = MobileSession::new();
    m2.open_project(proj.to_string_lossy().into_owned()).unwrap();
    assert_eq!(lut_text(&m2, "input_lut"), reference);
    assert!(m2.lut_list().unwrap().iter().any(|l| l.reference == reference && l.name == "ana-test"));
}

// ---- package 9 ----

#[test]
fn package9_text_shape_pen_layers_style_keyframes_template_and_save_reopen() {
    let (m, d, _ids) = two_clips(); // 320x180-ish demo sequence
    m.forget_history();
    let canvas = m.gfx_canvas().unwrap();
    assert_eq!(canvas.len(), 2);
    // fonts carry styles (weights), templates are the engine's built-ins
    let fonts = m.gfx_fonts();
    assert!(fonts.iter().any(|f| f.family == "Inter" && f.styles.iter().any(|s| s.contains("Bold"))), "Inter with Bold style");
    let templates = m.gfx_templates().unwrap();
    assert!(!templates.is_empty(), "built-in graphics templates exist");
    // new graphic clip with a text layer, then shape + pen layers into it
    m.set_playhead(0);
    let t = m.gfx_new_text(None, "Title".into(), false).unwrap();
    let clip = t.clip;
    assert_eq!(t.layer, 0);
    let layers = m.gfx_layers(clip).unwrap();
    assert_eq!(layers.len(), 1);
    assert_eq!(layers[0].kind, "text");
    assert_eq!(layers[0].text, "Title");
    for id in ["font", "font_style", "size", "align", "fill_color", "stroke", "stroke_color", "stroke_width", "background", "background_color", "background_opacity", "background_size", "shadow", "shadow_color", "shadow_distance", "shadow_blur", "position", "scale", "rotation", "opacity"] {
        assert!(layers[0].params.iter().any(|p| p.id == id), "text param {id}");
    }
    let r = m.gfx_new_shape(Some(clip), "rectangle".into(), 0.0).unwrap();
    assert_eq!(r.layer, 1);
    let p = m.gfx_new_shape(Some(clip), "polygon".into(), 5.0).unwrap();
    assert_eq!(p.layer, 2);
    let pen = m
        .gfx_new_path(Some(clip), vec![vec![10.0, 10.0], vec![110.0, 10.0], vec![110.0, 80.0], vec![10.0, 80.0]])
        .unwrap();
    assert_eq!(pen.layer, 3);
    let layers = m.gfx_layers(clip).unwrap();
    assert_eq!(layers.iter().map(|l| l.kind.as_str()).collect::<Vec<_>>(), vec!["text", "rectangle", "polygon", "path"]);
    let poly = &layers[2];
    assert_eq!(poly.params.iter().find(|x| x.id == "sides").unwrap().value, 5.0);
    for id in ["size", "corner_radius", "fill_color", "stroke_width"] {
        assert!(layers[1].params.iter().any(|x| x.id == id), "shape param {id}");
    }
    // style the text: words, font/style, size, alignment, fill, stroke, box, shadow
    m.gfx_set_text(clip, 0, "Hello\nWorld".into()).unwrap();
    m.gfx_set_param(clip, 0, "font".into(), "text".into(), 0.0, 0.0, "Inter".into(), 0, false).unwrap();
    m.gfx_set_param(clip, 0, "font_style".into(), "text".into(), 0.0, 0.0, "Bold".into(), 0, false).unwrap();
    m.gfx_set_param(clip, 0, "size".into(), "float".into(), 64.0, 0.0, String::new(), 0, false).unwrap();
    m.gfx_set_param(clip, 0, "align".into(), "choice".into(), 1.0, 0.0, String::new(), 0, false).unwrap();
    m.gfx_set_param(clip, 0, "fill_color".into(), "color".into(), 0.0, 0.0, String::new(), 0xffff_cc00, false).unwrap();
    m.gfx_set_param(clip, 0, "stroke".into(), "bool".into(), 1.0, 0.0, String::new(), 0, false).unwrap();
    m.gfx_set_param(clip, 0, "stroke_width".into(), "float".into(), 6.0, 0.0, String::new(), 0, false).unwrap();
    m.gfx_set_param(clip, 0, "background".into(), "bool".into(), 1.0, 0.0, String::new(), 0, false).unwrap();
    m.gfx_set_param(clip, 0, "background_opacity".into(), "float".into(), 60.0, 0.0, String::new(), 0, false).unwrap();
    m.gfx_set_param(clip, 0, "background_size".into(), "float".into(), 18.0, 0.0, String::new(), 0, false).unwrap();
    m.gfx_set_param(clip, 0, "shadow".into(), "bool".into(), 1.0, 0.0, String::new(), 0, false).unwrap();
    m.gfx_set_param(clip, 0, "shadow_blur".into(), "float".into(), 12.0, 0.0, String::new(), 0, false).unwrap();
    m.gfx_set_text_type(clip, 0, true).unwrap();
    let layers = m.gfx_layers(clip).unwrap();
    let text = &layers[0];
    assert_eq!(text.text, "Hello\nWorld");
    let get = |id: &str| text.params.iter().find(|x| x.id == id).unwrap().clone();
    assert_eq!(get("font_style").text, "Bold");
    assert_eq!(get("size").value, 64.0);
    assert_eq!(get("align").value, 1.0);
    assert_eq!(get("fill_color").color, 0xffff_cc00);
    assert_eq!(get("stroke").value, 1.0);
    assert_eq!(get("background_opacity").value, 60.0);
    assert!(get("box_width").value > 0.0, "paragraph box width {}", get("box_width").value);
    // transform + keyframes on the text layer (opacity animated)
    let ei = text.effect_index;
    m.set_playhead(0);
    m.fx_toggle_animation(clip, ei, "opacity".into()).unwrap();
    m.set_playhead(SEC);
    m.gfx_set_param(clip, 0, "opacity".into(), "float".into(), 40.0, 0.0, String::new(), 0, false).unwrap();
    m.gfx_set_param(clip, 0, "rotation".into(), "angle".into(), 15.0, 0.0, String::new(), 0, false).unwrap();
    let layers = m.gfx_layers(clip).unwrap();
    let opacity = layers[0].params.iter().find(|x| x.id == "opacity").unwrap();
    assert!(opacity.animated && opacity.keyframes.len() >= 2, "opacity keyframes {}", opacity.keyframes.len());
    assert!((opacity.value - 40.0).abs() < 0.01);
    // duplicate, reorder, align, disable, delete
    let dup = m.gfx_duplicate_layer(clip, 1).unwrap();
    assert_eq!(dup, 2);
    assert_eq!(m.gfx_layers(clip).unwrap().len(), 5);
    let front = m.gfx_arrange_layer(clip, 0, "front".into()).unwrap();
    assert_eq!(front, 4);
    assert_eq!(m.gfx_layers(clip).unwrap()[4].kind, "text");
    m.gfx_align_layer(clip, 4, "hcenter".into()).unwrap();
    m.gfx_set_enabled(clip, 4, false).unwrap();
    assert!(!m.gfx_layers(clip).unwrap()[4].enabled);
    m.gfx_set_enabled(clip, 4, true).unwrap();
    m.gfx_delete_layer(clip, 1).unwrap();
    assert_eq!(m.gfx_layers(clip).unwrap().len(), 4);
    // a template places as its own graphic clip with layers
    let tpl = m.gfx_apply_template(templates[0].id.clone()).unwrap();
    assert!(!m.gfx_layers(tpl.clip).unwrap().is_empty(), "template {} has layers", templates[0].name);
    // save + reopen keeps layers, style and keyframes
    let proj = d.join("gfx.fcproj");
    m.save_project(proj.to_string_lossy().into_owned()).unwrap();
    let m2 = MobileSession::new();
    m2.open_project(proj.to_string_lossy().into_owned()).unwrap();
    let layers = m2.gfx_layers(clip).unwrap();
    assert_eq!(layers.len(), 4);
    let text = layers.iter().find(|l| l.kind == "text").expect("text layer survives reopen");
    assert_eq!(text.text, "Hello\nWorld");
    assert!(text.params.iter().any(|x| x.id == "opacity" && x.animated && x.keyframes.len() >= 2));
    assert_eq!(text.params.iter().find(|x| x.id == "fill_color").unwrap().color, 0xffff_cc00);
    // undo walks back the template apply on the first session
    assert!(m.undo().is_some());
}

#[test]
fn package11_transcript_text_editing_script_takes_marks_and_save_reopen() {
    let (m, d, _ids) = two_clips(); // 2 s + 3 s at 30 fps
    m.forget_history();
    // a known transcript on the first clip's media: four words over 2 s
    let sources = m.script_sources();
    assert_eq!(sources.len(), 2, "both media items can be take sources");
    let item = sources[0].item;
    let word = |text: &str, a: i64, b: i64| {
        serde_json::json!({"text": text, "start": a * SEC / 2, "end": b * SEC / 2, "speaker": 0})
    };
    m.lock()
        .execute(
            "transcript.set",
            serde_json::json!({"item": item, "transcript": {
                "language": "en", "source": "manual",
                "speakers": [{"name": "Ana"}],
                "words": [word("Hello", 0, 1), word("um", 1, 2), word("brave", 2, 3), word("world", 3, 4)]
            }}),
        )
        .unwrap();
    let tx = m.tx_transcript().unwrap();
    assert_eq!(tx.words.iter().map(|w| w.text.as_str()).collect::<Vec<_>>(), ["Hello", "um", "brave", "world"]);
    assert_eq!(tx.speakers, ["Ana"]);
    // correct a word and rename the speaker
    m.tx_edit_word(2, "new".into()).unwrap();
    m.tx_rename_speaker("Ana".into(), "Maria".into()).unwrap();
    let tx = m.tx_transcript().unwrap();
    assert_eq!(tx.words[2].text, "new");
    assert_eq!(tx.speakers, ["Maria"]);
    // export as text and SRT
    assert!(m.tx_export("txt".into()).unwrap().contains("Maria: Hello um new world"));
    assert!(m.tx_export("srt".into()).unwrap().contains("00:00:00,000 -->"));
    // select the filler word: the playhead and marks follow the text
    m.tx_select(1, 1).unwrap();
    assert_eq!(m.timeline().unwrap().playhead, SEC / 2);
    // extract it by text: the timeline shrinks by the word's half second
    let total = m.timeline().unwrap().duration;
    m.tx_extract(1, 1).unwrap();
    assert_eq!(m.timeline().unwrap().duration, total - SEC / 2, "extract removed the word's span");
    assert!(m.undo().is_some());
    assert_eq!(m.timeline().unwrap().duration, total, "undo restored the timeline");
    // captions from the transcript
    m.tx_create_captions().unwrap();
    assert!(!m.lock().active_sequence().unwrap().caption_tracks.is_empty(), "captions were created");
    // lined script: import text, edit lines, slate + take + mark, cue
    let script = m.script_create("Scene 1".into(), "INT. ROOM - DAY\nMARIA\nHello there.".into()).unwrap();
    assert!(script > 0);
    let scripts = m.scripts();
    assert_eq!(scripts.len(), 1);
    assert_eq!(scripts[0].lines.len(), 3);
    let line = scripts[0].lines[2].id;
    m.script_edit_line(script, line, "Hello, brave world.".into()).unwrap();
    m.script_insert_line(script, line, "MARIA (CONT'D)".into()).unwrap();
    m.script_add_slate(script, "Setup A".into()).unwrap();
    let scripts = m.scripts();
    assert_eq!(scripts[0].lines.len(), 4);
    assert_eq!(scripts[0].lines[2].text, "Hello, brave world.");
    let slate = scripts[0].slate_ids[0];
    m.script_add_take(script, slate, item, scripts[0].lines[0].id, line).unwrap();
    let scripts = m.scripts();
    assert_eq!(scripts[0].takes.len(), 1);
    let take = scripts[0].takes[0].id;
    m.script_add_mark(script, take, line, SEC).unwrap();
    let scripts = m.scripts();
    assert_eq!(scripts[0].takes[0].marks.len(), 1);
    let mark = scripts[0].takes[0].marks[0].id;
    m.script_cue_mark(script, take, mark).unwrap();
    m.script_cue_line(script, take, line).unwrap();
    // save + reopen keeps transcript, captions and the script with its take/mark
    let proj = d.join("script.fcproj");
    m.save_project(proj.to_string_lossy().into_owned()).unwrap();
    let m2 = MobileSession::new();
    m2.open_project(proj.to_string_lossy().into_owned()).unwrap();
    let tx = m2.tx_transcript().unwrap();
    assert_eq!(tx.words.iter().map(|w| w.text.as_str()).collect::<Vec<_>>(), ["Hello", "um", "new", "world"]);
    let scripts = m2.scripts();
    assert_eq!(scripts.len(), 1, "script survives reopen");
    assert_eq!(scripts[0].lines[2].text, "Hello, brave world.");
    assert_eq!(scripts[0].takes.len(), 1);
    assert_eq!(scripts[0].takes[0].marks.len(), 1);
    assert_eq!(scripts[0].takes[0].source, item, "take still linked to its source");
    // delete the mark, take and a line; undo walks back
    m.script_delete_mark(script, take, mark).unwrap();
    assert!(m.scripts()[0].takes[0].marks.is_empty());
    m.script_delete_take(script, take).unwrap();
    assert!(m.scripts()[0].takes.is_empty());
    assert!(m.undo().is_some());
    assert_eq!(m.scripts()[0].takes.len(), 1, "undo restored the take");
}

// ---- package 6 ----

#[test]
fn package6_mixer_inserts_sends_submix_automation_loudness_and_save_reopen() {
    let (m, d, ids) = two_clips(); // 2 s + 3 s at 30 fps, with sound
    m.forget_history();
    // the library is the engine's whole audio-effect set, categorised
    let catalog = audio_fx_catalog();
    assert_eq!(catalog.len(), 55, "55 audio effects in the library (53 Premiere set + speech enhance + stereo width)");
    for id in ["parametric_eq", "single_band_compressor", "hard_limiter", "delay", "studio_reverb", "denoise", "dehummer", "pitch_shifter"] {
        assert!(catalog.iter().any(|e| e.id == id), "{id} in the audio library");
    }
    assert!(catalog.iter().all(|e| e.category.starts_with("Audio Effects")), "categorised");
    // strips: at least A1 and the Mix
    let strips = m.mixer_strips().unwrap();
    let a1 = strips.iter().find(|s| s.strip_ref == "A1").expect("A1 strip");
    assert_eq!(a1.kind, "audio");
    assert!(strips.iter().any(|s| s.strip_ref == "Mix" && s.kind == "mix"), "master strip");
    // fader + pan + mute/solo + automation mode on the track
    m.mixer_set_strip("A1".into(), -6.0, 25.0, None, None, "Latch".into(), "".into()).unwrap();
    let a1 = m.mixer_strips().unwrap().into_iter().find(|s| s.strip_ref == "A1").unwrap();
    assert!((a1.volume_db + 6.0).abs() < 0.01 && (a1.pan - 25.0).abs() < 0.01, "fader/pan {} {}", a1.volume_db, a1.pan);
    assert_eq!(a1.mode, "Latch");
    // insert EQ on the track, set a band gain, toggle it
    let slot = m.mixer_add_insert("A1".into(), "parametric_eq".into()).unwrap();
    m.mixer_set_insert("A1".into(), slot, None, Some(true), "low_gain".into(), "float".into(), 4.0).unwrap();
    let a1 = m.mixer_strips().unwrap().into_iter().find(|s| s.strip_ref == "A1").unwrap();
    assert_eq!(a1.inserts.len(), 1);
    assert_eq!(a1.inserts[0].effect, "parametric_eq");
    let low = a1.inserts[0].params.iter().find(|p| p.id == "low_gain").unwrap();
    assert!((low.value - 4.0).abs() < 0.01, "EQ low gain {}", low.value);
    // submix + send from A1 to it, level/pre-fader
    let sub = m.mixer_add_submix().unwrap();
    assert!(sub.starts_with('S'), "submix ref {sub}");
    let send = m.mixer_add_send("A1".into(), sub.clone()).unwrap();
    m.mixer_set_send("A1".into(), send, -9.0, 0.0, Some(true), None).unwrap();
    let a1 = m.mixer_strips().unwrap().into_iter().find(|s| s.strip_ref == "A1").unwrap();
    assert_eq!(a1.sends.len(), 1);
    assert_eq!(a1.sends[0].target, sub);
    assert!((a1.sends[0].level_db + 9.0).abs() < 0.01 && a1.sends[0].pre_fader);
    // route A1's output into the submix, then back to the Mix
    m.mixer_set_strip("A1".into(), f64::NAN, f64::NAN, None, None, "".into(), sub.clone()).unwrap();
    let a1 = m.mixer_strips().unwrap().into_iter().find(|s| s.strip_ref == "A1").unwrap();
    assert_eq!(a1.output, sub);
    // clip audio effects: apply a compressor to the clip (lands on its linked
    // audio clip), set threshold, keyframe it
    let audio_id = clip(&m, ids[0]).audio_clip.expect("linked audio clip");
    let idx = m.fx_apply(audio_id, "single_band_compressor".into()).unwrap();
    let fx = m.clip_audio_effects(audio_id).unwrap();
    let comp = fx.iter().find(|e| e.effect == "single_band_compressor").expect("compressor on clip");
    assert_eq!(comp.index, idx);
    let thr = comp.params.iter().find(|p| p.kind == "float").expect("a float parameter").id.clone();
    m.fx_set_param(audio_id, idx, thr.clone(), "float".into(), -18.0, 0.0, false).unwrap();
    m.fx_toggle_animation(audio_id, idx, thr.clone()).unwrap();
    let fx = m.clip_audio_effects(audio_id).unwrap();
    let comp = fx.iter().find(|e| e.effect == "single_band_compressor").unwrap();
    let p = comp.params.iter().find(|p| p.id == thr).unwrap();
    assert!((p.value + 18.0).abs() < 0.01 && p.animated, "compressor param {} animated {}", p.value, p.animated);
    // clip mixer fader/pan on the clip
    m.clip_mixer_set(audio_id, false, -3.0, false).unwrap();
    m.clip_mixer_set(audio_id, true, -40.0, false).unwrap();
    let fx = m.clip_audio_effects(audio_id).unwrap();
    let vol = fx.iter().find(|e| e.effect == "volume").and_then(|e| e.params.iter().find(|p| p.id == "level")).expect("clip volume");
    assert!((vol.value + 3.0).abs() < 0.01, "clip mixer level {}", vol.value);
    // automation: keyframe the A1 fader at 1 s, record a Touch pass over 2 s
    m.set_playhead(SEC);
    m.mixer_lane_keyframe("A1".into(), "volume".into(), "add".into(), -6.0).unwrap();
    let a1 = m.mixer_strips().unwrap().into_iter().find(|s| s.strip_ref == "A1").unwrap();
    assert_eq!(a1.volume_keys, 1, "one fader keyframe");
    m.mixer_set_strip("A1".into(), f64::NAN, f64::NAN, None, None, "Touch".into(), "".into()).unwrap();
    m.mixer_automation("start".into(), "".into(), "".into(), 0.0, SEC).unwrap();
    m.mixer_automation("touch".into(), "A1".into(), "volume".into(), -12.0, SEC).unwrap();
    m.mixer_automation("touch".into(), "A1".into(), "volume".into(), -2.0, 2 * SEC).unwrap();
    m.mixer_automation("release".into(), "A1".into(), "volume".into(), 0.0, 2 * SEC).unwrap();
    m.mixer_automation("stop".into(), "".into(), "".into(), 0.0, 2 * SEC).unwrap();
    let a1 = m.mixer_strips().unwrap().into_iter().find(|s| s.strip_ref == "A1").unwrap();
    assert!(a1.volume_keys >= 2, "recorded pass wrote keyframes ({})", a1.volume_keys);
    // loudness of the mix: integrated LUFS + true peak measured, not invented
    let loud = m.loudness().unwrap();
    assert!(loud.seconds > 4.0, "measured {} s", loud.seconds);
    let integrated = loud.integrated_lufs.expect("integrated loudness measured");
    assert!(integrated < 0.0 && integrated > -60.0, "integrated {integrated} LUFS");
    let tp = loud.true_peak_dbtp.expect("true peak measured");
    assert!(tp <= 3.0, "true peak {tp} dBTP");
    assert!(loud.sample_peak_dbfs.is_some());
    // Essential Sound type + auto-match on the clip
    m.essential_sound(audio_id, "type".into(), "dialogue".into()).unwrap();
    m.essential_sound(audio_id, "autoMatch".into(), "".into()).unwrap();
    // save + reopen keeps mixer, insert, send, submix, clip effect, automation
    let proj = d.join("mixer.fcproj");
    m.save_project(proj.to_string_lossy().into_owned()).unwrap();
    let m2 = MobileSession::new();
    m2.open_project(proj.to_string_lossy().into_owned()).unwrap();
    let strips = m2.mixer_strips().unwrap();
    let a1 = strips.iter().find(|s| s.strip_ref == "A1").expect("A1 after reopen");
    assert!((a1.volume_db + 6.0).abs() < 0.01 && (a1.pan - 25.0).abs() < 0.01, "fader/pan survive reopen");
    assert_eq!(a1.inserts.len(), 1, "insert survives reopen");
    assert_eq!(a1.sends.len(), 1, "send survives reopen");
    assert!(a1.volume_keys >= 2, "automation survives reopen");
    assert!(strips.iter().any(|s| s.kind == "submix"), "submix survives reopen");
    let fx = m2.clip_audio_effects(audio_id).unwrap();
    assert!(fx.iter().any(|e| e.effect == "single_band_compressor"), "clip compressor survives reopen");
    // remove insert/send/submix; undo walks back
    m.mixer_remove_insert("A1".into(), slot).unwrap();
    m.mixer_remove_send("A1".into(), send).unwrap();
    m.mixer_delete_submix(sub).unwrap();
    let strips = m.mixer_strips().unwrap();
    assert!(!strips.iter().any(|s| s.kind == "submix"), "submix deleted");
    assert!(m.undo().is_some(), "undo restores the submix delete");
    assert!(m.mixer_strips().unwrap().iter().any(|s| s.kind == "submix"));
}

// ---- package 12: free professional timeline (ported from the original) ----

#[test]
fn package12_track_headers_free_move_lock_insert_and_save_reopen() {
    let (m, d, ids) = two_clips(); // V1: 2 s + 3 s, linked sound on A1
    m.forget_history();
    // every track is a row with a header, as in the original
    let t = m.timeline().unwrap();
    let labels: Vec<&str> = t.lanes.iter().map(|l| l.label.as_str()).collect();
    assert!(labels.contains(&"V1") && labels.contains(&"A1"), "headers {labels:?}");
    let a1 = t.lanes.iter().find(|l| l.label == "A1").unwrap();
    assert_eq!(a1.clips.len(), 2, "linked sound shown on A1");
    // add V2, rename it, move the first clip up and sideways (overwrite);
    // its linked sound follows by the same offset on A1
    assert_eq!(m.track_add(false).unwrap(), "V2");
    let v2 = m.timeline().unwrap().lanes.iter().find(|l| l.label == "V2").unwrap().track;
    m.track_rename(v2, "Overlay".into()).unwrap();
    assert_eq!(m.timeline().unwrap().lanes.iter().find(|l| l.label == "V2").unwrap().name, "Overlay");
    m.move_free(vec![crate::package12::MoveSpec { clip: ids[0], track: v2, start: 4 * SEC }], false).unwrap();
    let t = m.timeline().unwrap();
    let moved = t.lanes.iter().find(|l| l.label == "V2").unwrap().clips.iter().find(|c| c.id == ids[0]).expect("clip on V2");
    assert_eq!(moved.start, 4 * SEC);
    let sound = t.lanes.iter().find(|l| l.label == "A1").unwrap().clips.iter().find(|c| Some(c.id) == moved.audio_clip).expect("linked sound");
    assert_eq!(sound.start, 4 * SEC, "linked audio followed");
    // undo puts it back on V1 at 0
    assert!(m.undo().is_some());
    assert_eq!(clip(&m, ids[0]).start, 0);
    assert!(m.redo().is_some());
    // insert mode: dropping the second clip at 0 on V2 shifts the first right
    m.move_free(vec![crate::package12::MoveSpec { clip: ids[1], track: v2, start: 4 * SEC }], true).unwrap();
    let t = m.timeline().unwrap();
    let v2clips = &t.lanes.iter().find(|l| l.label == "V2").unwrap().clips;
    let first = v2clips.iter().find(|c| c.id == ids[0]).unwrap();
    let second = v2clips.iter().find(|c| c.id == ids[1]).unwrap();
    assert_eq!(second.start, 4 * SEC);
    assert_eq!(first.start, 4 * SEC + second.duration, "insert shifted, not overwrote");
    // lock V2: moving a clip on it refuses; eye/mute/solo switches stick
    m.track_switch(v2, "locked".into(), true).unwrap();
    assert!(m.move_free(vec![crate::package12::MoveSpec { clip: ids[0], track: v2, start: 0 }], false).is_err(), "locked track refuses the move");
    m.track_switch(v2, "enabled".into(), false).unwrap();
    let a1id = m.timeline().unwrap().lanes.iter().find(|l| l.label == "A1").unwrap().track;
    m.track_switch(a1id, "muted".into(), true).unwrap();
    m.track_switch(a1id, "solo".into(), true).unwrap();
    // track heights (per kind, saved view) + multi-select
    m.track_height(false, 84.0).unwrap();
    m.track_height(true, 44.0).unwrap();
    m.select_many(ids.clone()).unwrap();
    let t = m.timeline().unwrap();
    assert_eq!(t.selected_clips.len(), 2, "multi-select {:?}", t.selected_clips);
    assert_eq!(t.lanes.iter().find(|l| l.label == "V2").unwrap().height_dp, 84.0);
    assert_eq!(t.lanes.iter().find(|l| l.label == "A1").unwrap().height_dp, 44.0);
    // save + reopen keeps tracks, positions, lock/eye/mute/solo and heights
    let proj = d.join("timeline12.fcproj");
    m.save_project(proj.to_string_lossy().into_owned()).unwrap();
    let m2 = MobileSession::new();
    m2.open_project(proj.to_string_lossy().into_owned()).unwrap();
    let t = m2.timeline().unwrap();
    let v2l = t.lanes.iter().find(|l| l.label == "V2").expect("V2 after reopen");
    assert!(v2l.locked && !v2l.enabled && v2l.name == "Overlay", "header state survives reopen");
    assert_eq!(v2l.height_dp, 84.0, "video height survives reopen");
    assert_eq!(v2l.clips.len(), 2, "clips stay on V2");
    let a1l = t.lanes.iter().find(|l| l.label == "A1").unwrap();
    assert!(a1l.muted && a1l.solo && a1l.height_dp == 44.0, "audio header survives reopen");
    // delete V2 (clips go with it), undo restores; last track of a kind refuses
    m.track_switch(v2, "locked".into(), false).unwrap();
    m.track_delete(v2).unwrap();
    assert!(m.timeline().unwrap().lanes.iter().all(|l| l.label != "V2"));
    assert!(m.undo().is_some());
    assert!(m.timeline().unwrap().lanes.iter().any(|l| l.label == "V2"), "undo restores the track");
    let v1 = m.timeline().unwrap().lanes.iter().find(|l| l.label == "V1").unwrap().track;
    m.track_delete(v2).unwrap();
    assert!(m.track_delete(v1).is_err(), "last video track stays");
}

#[test]
fn package10_bins_search_proxy_relink_collect_and_save_reopen() {
    let (m, d, _ids) = two_clips(); // a.mp4 (2 s) + b.mp4 (3 s) on V1/A1
    m.forget_history();
    // the Project panel lists the sequence and both media items, online
    let info = m.project_info().unwrap();
    assert_eq!(info.name, "Test");
    let media: Vec<_> = info.items.iter().filter(|i| i.kind == "Movie").collect();
    assert_eq!(media.len(), 2, "items {:?}", info.items.iter().map(|i| &i.name).collect::<Vec<_>>());
    assert!(media.iter().all(|i| i.status == "online" && i.width == 320 && i.height == 180 && i.has_video && i.has_audio));
    assert_eq!(info.missing, 0);
    let a_item = media.iter().find(|i| i.name.contains("a.mp4")).unwrap().id;
    let b_item = media.iter().find(|i| i.name.contains("b.mp4")).unwrap().id;
    // create + rename a bin, move an item in, undo/redo the move
    let bin = m.bin_new("Footage".into(), info.root_bin).unwrap();
    m.bin_rename(bin, "Takes".into()).unwrap();
    m.project_move_to_bin(a_item, bin).unwrap();
    let info = m.project_info().unwrap();
    assert!(info.bins.iter().any(|b| b.id == bin && b.name == "Takes" && b.item_count == 1));
    assert_eq!(info.items.iter().find(|i| i.id == a_item).unwrap().bin, bin);
    assert!(m.undo().is_some());
    assert_eq!(m.project_info().unwrap().items.iter().find(|i| i.id == a_item).unwrap().bin, info.root_bin);
    assert!(m.redo().is_some());
    // import a still straight into the bin; search is by name over the rows
    let still = picture(&d);
    let imported = m.import_to_bin(vec![still], bin).unwrap();
    assert_eq!(imported.len(), 1);
    let info = m.project_info().unwrap();
    let still_item = info.items.iter().find(|i| i.id == imported[0]).unwrap();
    assert_eq!(still_item.bin, bin);
    assert!(still_item.kind.contains("Still"), "kind {}", still_item.kind);
    assert_eq!(info.items.iter().filter(|i| i.name.to_lowercase().contains("still")).count(), 1, "search finds the still");
    m.project_sort("Name".into(), false).unwrap();
    // insert the still from the bin onto the timeline
    let before = main_clips(&m).len();
    let placed = m.insert_item(imported[0]).unwrap();
    assert!(!placed.is_empty());
    assert_eq!(main_clips(&m).len(), before + 1, "inserted from bin");
    assert!(m.undo().is_some());
    assert_eq!(main_clips(&m).len(), before);
    // proxies: create (H.264 quarter), toggle on/off, detach, re-attach
    let proxy_dir = d.join("proxies");
    m.proxy_create(a_item, "h264_quarter".into(), proxy_dir.to_string_lossy().into_owned()).unwrap();
    let info = m.project_info().unwrap();
    let a = info.items.iter().find(|i| i.id == a_item).unwrap();
    assert!(!a.proxy_path.is_empty() && a.proxy_online, "proxy attached {:?}", a.proxy_path);
    assert!(Path::new(&a.proxy_path).is_file(), "proxy file exists");
    let proxy_path = a.proxy_path.clone();
    assert!(m.proxies_toggle(true).unwrap());
    assert!(m.project_info().unwrap().proxies_enabled);
    assert!(!m.proxies_toggle(false).unwrap());
    m.proxy_detach(a_item).unwrap();
    assert!(m.project_info().unwrap().items.iter().find(|i| i.id == a_item).unwrap().proxy_path.is_empty());
    m.proxy_attach(a_item, proxy_path).unwrap();
    assert!(!m.project_info().unwrap().items.iter().find(|i| i.id == a_item).unwrap().proxy_path.is_empty());
    // relink: the file moves away -> missing; relink to its new home
    let moved_dir = d.join("moved");
    std::fs::create_dir_all(&moved_dir).unwrap();
    let b_path = m.project_info().unwrap().items.iter().find(|i| i.id == b_item).unwrap().path.clone();
    let b_new = moved_dir.join("b.mp4");
    std::fs::rename(&b_path, &b_new).unwrap();
    let info = m.project_info().unwrap();
    assert_eq!(info.items.iter().find(|i| i.id == b_item).unwrap().status, "missing");
    assert_eq!(info.missing, 1);
    // bulk: searching the folder reconnects it
    assert_eq!(m.media_auto_relink(moved_dir.to_string_lossy().into_owned()).unwrap(), 1, "auto relink");
    let info = m.project_info().unwrap();
    let b = info.items.iter().find(|i| i.id == b_item).unwrap();
    assert_eq!(b.status, "online");
    assert_eq!(b.path, b_new.to_string_lossy());
    // single relink + make offline
    let again = d.join("again");
    std::fs::create_dir_all(&again).unwrap();
    let b_new2 = again.join("b.mp4");
    std::fs::rename(&b_new, &b_new2).unwrap();
    assert_eq!(m.project_info().unwrap().missing, 1);
    m.media_relink(b_item, b_new2.to_string_lossy().into_owned()).unwrap();
    assert_eq!(m.project_info().unwrap().items.iter().find(|i| i.id == b_item).unwrap().status, "online");
    m.media_make_offline(b_item).unwrap();
    assert_eq!(m.project_info().unwrap().items.iter().find(|i| i.id == b_item).unwrap().status, "offline");
    assert!(m.undo().is_some(), "make offline undoes");
    // rename project + save a copy + collect files
    m.project_rename("Ana Film".into()).unwrap();
    assert_eq!(m.project_info().unwrap().name, "Ana Film");
    let copy = d.join("copy.fcproj");
    m.project_save_copy(copy.to_string_lossy().into_owned()).unwrap();
    assert!(copy.is_file(), "save copy wrote the file");
    let collected = d.join("collected");
    m.project_collect(collected.to_string_lossy().into_owned()).unwrap();
    let names: Vec<String> = std::fs::read_dir(&collected).unwrap().filter_map(|e| e.ok()).map(|e| e.file_name().to_string_lossy().into_owned()).collect();
    assert!(names.iter().any(|n| n.ends_with(".fcproj")), "collected project {names:?}");
    assert!(names.iter().any(|n| n.contains("a.mp4")), "collected media {names:?}");
    // save + reopen keeps bins, items, proxy and relinked path
    let proj = d.join("Ana Film.fcproj"); // saving names the project after its file, as the original
    m.save_project(proj.to_string_lossy().into_owned()).unwrap();
    let m2 = MobileSession::new();
    m2.open_project(proj.to_string_lossy().into_owned()).unwrap();
    let info = m2.project_info().unwrap();
    assert_eq!(info.name, "Ana Film");
    assert!(info.bins.iter().any(|b| b.name == "Takes" && b.item_count == 2), "bin survives {:?}", info.bins);
    let a = info.items.iter().find(|i| i.id == a_item).unwrap();
    assert_eq!(a.bin, bin);
    assert!(!a.proxy_path.is_empty(), "proxy survives reopen");
    assert_eq!(info.items.iter().find(|i| i.id == b_item).unwrap().path, b_new2.to_string_lossy(), "relink survives reopen");
    // delete the bin (contents go with it / offline), undo restores
    m.project_delete(bin).unwrap();
    assert!(m.project_info().unwrap().bins.iter().all(|b| b.id != bin));
    assert!(m.undo().is_some());
    assert!(m.project_info().unwrap().bins.iter().any(|b| b.id == bin), "undo restores the bin");
}

#[test]
fn package8_workspaces_shortcuts_and_agent_channel() {
    let m = MobileSession::new();
    m.new_project("p8".into(), 320, 180, 30).unwrap();
    // the original's workspaces, each focusing a panel / tool order
    let ws = m.workspaces();
    let ids: Vec<&str> = ws.iter().map(|w| w.id.as_str()).collect();
    assert_eq!(ids, ["editing", "assembly", "color", "effects", "audio", "captionsandgraphics", "learning", "review", "allpanels"]);
    assert_eq!(ws.iter().find(|w| w.id == "color").unwrap().panel, "color");
    assert_eq!(ws.iter().find(|w| w.id == "audio").unwrap().panel, "mixer");
    // shortcuts: list, remap, conflict surfaces, restore by re-setting
    let list = m.execute("shortcuts.list".into(), r#"{"query":"Undo"}"#.into()).unwrap();
    assert!(list.contains("edit.undo"), "shortcut list {list}");
    m.execute("shortcuts.set".into(), r#"{"command":"edit.undo","keys":"Alt+Shift+F9"}"#.into()).unwrap();
    let after = m.execute("shortcuts.list".into(), r#"{"query":"Undo"}"#.into()).unwrap();
    assert!(after.contains("Alt+Shift+F9"), "remapped {after}");
    // agent channel: wrong token runs nothing; right token lists + executes
    let bad = m.agent_request("tok123".into(), r#"{"token":"nope","method":"state"}"#.into());
    assert!(bad.contains("\"ok\":false"), "bad token refused {bad}");
    let state = m.agent_request("tok123".into(), r#"{"token":"tok123","method":"state"}"#.into());
    assert!(state.contains("\"ok\":true") && state.contains("editing"), "state {state}");
    let cmds = m.agent_request("tok123".into(), r#"{"token":"tok123","method":"list","filter":"shortcuts."}"#.into());
    assert!(cmds.contains("shortcuts.list"), "command list {cmds}");
    let ran = m.agent_request("tok123".into(), r#"{"token":"tok123","method":"execute","id":"shortcuts.list","params":{"query":"Redo"}}"#.into());
    assert!(ran.contains("\"ok\":true") && ran.contains("edit.redo"), "executed {ran}");
    // console path: plain execute of a registry command works too
    let all = m.execute("command.list".into(), "{}".into()).unwrap();
    assert!(all.contains("window.workspace.color") || all.contains("shortcuts.set"), "registry listed");
}

#[test]
fn package7_formats_background_export_interchange_render_and_import() {
    let d = tmp();
    let a = movie(&d, "a.mp4", DemoScene::Aurora, 24); // 1 s, 320x180, with sound
    let m = MobileSession::new();
    m.new_project("p7".into(), 320, 180, 24).unwrap();
    m.add_media(vec![a]).unwrap();
    // the preset list is the engine's real encoders + interchange
    let formats = m.export_formats();
    for id in ["h264", "prores", "mxf-op1a", "png", "gif", "wav", "xml", "fcpxml", "otio", "aaf", "omf"] {
        assert!(formats.iter().any(|f| f.id == id), "{id} preset listed");
    }
    assert!(formats.iter().any(|f| f.id == "dnxhr-hq" && f.available), "DNxHR HQ listed and available within limits");
    assert!(!formats.iter().any(|f| f.id == "edl"), "EDL out by Ana's decision");
    assert!(m.importable_extensions().contains("mxf") && m.importable_extensions().contains("mts"), "wide import list");
    // background export of every media format, file re-read by header
    let wait_job = |m: &MobileSession, job: u64| {
        for _ in 0..600 {
            let jobs = m.jobs().unwrap();
            if let Some(j) = jobs.iter().find(|j| j.id == job) {
                if j.finished {
                    assert!(j.error.is_none(), "job {job} failed: {:?}", j.error);
                    return;
                }
            }
            std::thread::sleep(std::time::Duration::from_millis(50));
        }
        panic!("job {job} never finished");
    };
    let head = |p: &Path| std::fs::read(p).unwrap()[..16.min(std::fs::metadata(p).unwrap().len() as usize)].to_vec();
    for (format, name, magic) in [
        ("prores", "out.mov", &b"ftyp"[..]),
        ("mxf-op1a", "out.mxf", &[0x06, 0x0e, 0x2b, 0x34][..]),
        ("gif", "out.gif", &b"GIF8"[..]),
        ("wav", "out.wav", &b"RIFF"[..]),
        ("h264", "out.mp4", &b"ftyp"[..]),
    ] {
        let path = d.join(name);
        let job = m.start_format_export(format.into(), path.to_string_lossy().into_owned()).unwrap();
        assert!(job > 0, "{format} job started");
        wait_job(&m, job);
        let bytes = std::fs::metadata(&path).unwrap().len();
        assert!(bytes > 200, "{format} wrote {bytes} bytes");
        assert!(head(&path).windows(magic.len()).any(|w| w == magic), "{format} header {:?}", head(&path));
    }
    // PNG sequence: numbered stills on disk
    let seq_dir = d.join("pngs");
    std::fs::create_dir_all(&seq_dir).unwrap();
    let job = m.start_format_export("png".into(), seq_dir.join("frame.png").to_string_lossy().into_owned()).unwrap();
    wait_job(&m, job);
    let pngs: Vec<_> = std::fs::read_dir(&seq_dir).unwrap().filter_map(|e| e.ok()).filter(|e| e.path().extension().is_some_and(|x| x == "png")).collect();
    assert!(pngs.len() >= 20, "png sequence frames {}", pngs.len());
    assert_eq!(&head(&pngs[0].path())[..4], b"\x89PNG", "png magic");
    // cancel: a fresh export cancelled through jobs.cancel ends as cancelled
    let job = m.start_format_export("prores".into(), d.join("cancel.mov").to_string_lossy().into_owned()).unwrap();
    m.cancel_job(job).unwrap();
    for _ in 0..200 {
        if m.jobs().unwrap().iter().find(|j| j.id == job).is_some_and(|j| j.finished) {
            break;
        }
        std::thread::sleep(std::time::Duration::from_millis(25));
    }
    let j = m.jobs().unwrap().into_iter().find(|j| j.id == job).expect("cancelled job listed");
    assert!(j.finished && j.error.as_deref() == Some("cancelled"), "cancelled job {j:?}");
    // interchange export of all six, re-read
    for (format, name, needle) in [
        ("xml", "out.xml", "xmeml"),
        ("fcpxml", "out.fcpxml", "fcpxml"),
        ("otio", "out.otio", "OTIO"),
        ("aaf", "out.aaf", ""),
        ("omf", "out.omf", ""),
    ] {
        let path = d.join(name);
        m.export_interchange(format.into(), path.to_string_lossy().into_owned()).unwrap();
        let text = String::from_utf8_lossy(&std::fs::read(&path).unwrap()).into_owned();
        assert!(text.len() > 50 && (needle.is_empty() || text.contains(needle)), "{format} interchange {} bytes", text.len());
    }
    // round-trip: XML/FCPXML/OTIO re-imported into a fresh project
    for name in ["out.xml", "out.fcpxml", "out.otio"] {
        let m2 = MobileSession::new();
        m2.new_project("rt".into(), 320, 180, 24).unwrap();
        let summary = m2.import_format_file(d.join(name).to_string_lossy().into_owned(), false)
            .unwrap_or_else(|e| panic!("re-import {name}: {e}"));
        assert!(summary.contains("sequence") || summary.contains("item"), "{name} summary {summary}");
    }
    // invalid interchange: clear error, project untouched
    let bad = d.join("bad.xml");
    std::fs::write(&bad, b"this is not xml at all\njust words\n").unwrap();
    let before = main_clips(&m).len();
    assert!(m.import_format_file(bad.to_string_lossy().into_owned(), false).is_err(), "invalid xml refused");
    assert_eq!(main_clips(&m).len(), before, "project untouched by bad import");
    // render previews: bar, background render, cache, delete
    let bar = m.render_bar().unwrap();
    assert!(!bar.spans.is_empty(), "render bar spans");
    let job = m.render_previews().unwrap();
    if job > 0 {
        wait_job(&m, job);
    }
    let bar = m.render_bar().unwrap();
    assert!(bar.files > 0, "preview cache files {}", bar.files);
    assert!(bar.spans.iter().any(|s| s.state == "green"), "green span after render {:?}", bar.spans.iter().map(|s| &s.state).collect::<Vec<_>>());
    let deleted = m.delete_render_files().unwrap();
    assert!(deleted > 0 && m.render_bar().unwrap().files == 0, "cache cleared");
    // wide import: the exported MXF and WAV come back in as media
    let summary = m.import_format_file(d.join("out.mxf").to_string_lossy().into_owned(), false).unwrap();
    assert!(summary.contains("item"), "mxf re-import {summary}");
}


#[test]
fn package7_dnxhr_hq_limits_1080p30_65s() {
    let d = tmp();
    let a = movie(&d, "a.mp4", DemoScene::Aurora, 24); // 1 s, 320x180, with sound
    let wait_job = |m: &MobileSession, job: u64| {
        for _ in 0..1200 {
            let jobs = m.jobs().unwrap();
            if let Some(j) = jobs.iter().find(|j| j.id == job) {
                if j.finished {
                    assert!(j.error.is_none(), "job {job} failed: {:?}", j.error);
                    return;
                }
            }
            std::thread::sleep(std::time::Duration::from_millis(50));
        }
        panic!("job {job} never finished");
    };
    let dnx = |m: &MobileSession| m.export_formats().into_iter().find(|f| f.id == "dnxhr-hq").expect("dnxhr-hq preset listed");

    // At the limit (1920x1080, 30 fps, 1 s): available, exports for real,
    // and the MXF is re-read with codec/resolution/fps/duration.
    let m = MobileSession::new();
    m.new_project("dnx".into(), 1920, 1080, 30).unwrap();
    m.add_media(vec![a.clone()]).unwrap();
    let f = dnx(&m);
    assert!(f.available && f.unavailable_reason.is_empty(), "at-limit available: {f:?}");
    let out = d.join("dnxhr-hq.mxf");
    let job = m.start_format_export("dnxhr-hq".into(), out.to_string_lossy().into_owned()).unwrap();
    wait_job(&m, job);
    let bytes = std::fs::read(&out).unwrap();
    assert!(bytes.len() > 10_000, "dnxhr wrote {} bytes", bytes.len());
    assert_eq!(&bytes[..4], &[0x06, 0x0e, 0x2b, 0x34], "MXF header");
    let src = filmcraft_media::open_path(&out, &filmcraft_codecs::openers()).unwrap();
    let info = src.info();
    let v = info.video.as_ref().expect("video stream in exported MXF");
    assert_eq!((v.width, v.height), (1920, 1080), "exported resolution");
    assert!(v.codec.to_ascii_lowercase().contains("dnx"), "exported codec {}", v.codec);
    let fps = v.frame_rate.num as f64 / v.frame_rate.den as f64;
    assert!((fps - 30.0).abs() < 0.01, "exported fps {fps}");
    assert!((info.duration.seconds() - 1.0).abs() < 0.1, "exported duration {}", info.duration.seconds());

    // Over each limit: preset unavailable with the reason, and the
    // bridge refuses the export too (not just a grey button).
    for (name, w, h, fps, copies, needle) in [
        ("res", 3840, 2160, 24, 1, "1920x1080"),
        ("fps", 320, 180, 60, 1, "30 fps"),
        ("dur", 320, 180, 24, 66, "1m05s"),
    ] {
        let m = MobileSession::new();
        m.new_project(name.into(), w, h, fps).unwrap();
        m.add_media(vec![a.clone(); copies]).unwrap();
        let f = dnx(&m);
        assert!(!f.available, "{name}: over-limit preset unavailable");
        assert!(f.unavailable_reason.contains(needle), "{name}: reason {:?}", f.unavailable_reason);
        let err = m.start_format_export("dnxhr-hq".into(), d.join(format!("{name}.mxf")).to_string_lossy().into_owned())
            .expect_err("over-limit export refused");
        assert!(err.to_string().contains(needle), "{name}: refusal {err}");
        assert!(!d.join(format!("{name}.mxf")).exists(), "{name}: nothing written");
    }
}


/// The Export screen's whole path: what Export settings holds
/// (format + short side + fps) is exactly what "Export video"
/// exports — no other configuration, no ignored DNxHR HQ limit.
#[test]
fn export_screen_settings_drive_export_video_including_dnxhr_hq() {
    let d = tmp();
    let a = movie(&d, "a.mp4", DemoScene::Aurora, 24); // 1 s, 320x180, with sound
    let settings = |short: u32, fps: u32, format: &str| export::ExportSettings {
        short_side: short,
        fps,
        quality: export::ExportQuality::High,
        format: format.into(),
    };
    // Poll an Export-screen job (start_export) to the end.
    let wait_export = |m: &MobileSession, job: u64| {
        for _ in 0..1200 {
            let st = m.export_status(job).unwrap();
            if st.finished {
                assert!(st.error.is_none(), "export job {job} failed: {:?}", st.error);
                return st;
            }
            std::thread::sleep(std::time::Duration::from_millis(50));
        }
        panic!("export job {job} never finished");
    };
    let reread = |path: &Path| {
        let src = filmcraft_media::open_path(path, &filmcraft_codecs::openers()).unwrap();
        let info = src.info();
        let v = info.video.as_ref().expect("video stream in exported file");
        (v.codec.clone(), v.width, v.height, v.frame_rate.num as f64 / v.frame_rate.den as f64, info.duration.seconds())
    };

    // 1. DNxHR HQ at the limit, chosen in Export settings (1080p, 30 fps):
    // available, exports for real, and the MXF is re-read with codec /
    // resolution / fps / duration — the chosen settings, not the sequence's.
    let m = MobileSession::new();
    m.new_project("dnx-screen".into(), 1920, 1080, 30).unwrap();
    m.add_media(vec![a.clone()]).unwrap();
    let s = settings(1080, 30, "dnxhr-hq");
    assert!(m.export_dnxhr_block_reason(s.clone()).is_none(), "at-limit chosen settings available");
    let p = m.export_plan(s.clone()).unwrap();
    assert_eq!((p.width, p.height), (1920, 1080), "plan follows the chosen short side");
    let out = d.join("screen-dnxhr.mxf");
    let job = m.start_export(out.to_string_lossy().into_owned(), s).unwrap();
    wait_export(&m, job);
    assert!(std::fs::metadata(&out).unwrap().len() > 10_000, "dnxhr wrote bytes");
    let (codec, w, h, fps, dur) = reread(&out);
    assert!(codec.to_ascii_lowercase().contains("dnx"), "exported codec {codec}");
    assert_eq!((w, h), (1920, 1080), "exported resolution");
    assert!((fps - 30.0).abs() < 0.01, "exported fps {fps}");
    assert!((dur - 1.0).abs() < 0.1, "exported duration {dur}");

    // 2. The chosen settings rule, not the sequence: a 4K60 sequence
    // exported at 1080p30 is inside the limits, and the MXF really is
    // 1920x1080 at 30 fps.
    let m = MobileSession::new();
    m.new_project("dnx-down".into(), 3840, 2160, 60).unwrap();
    m.add_media(vec![a.clone()]).unwrap();
    let s = settings(1080, 30, "dnxhr-hq");
    assert!(m.export_dnxhr_block_reason(s.clone()).is_none(), "4K60 sequence, 1080p30 chosen: available");
    let out = d.join("screen-dnxhr-down.mxf");
    let job = m.start_export(out.to_string_lossy().into_owned(), s).unwrap();
    wait_export(&m, job);
    let (codec, w, h, fps, _) = reread(&out);
    assert!(codec.to_ascii_lowercase().contains("dnx"), "downscaled codec {codec}");
    assert_eq!((w, h), (1920, 1080), "downscaled resolution");
    assert!((fps - 30.0).abs() < 0.01, "downscaled fps {fps}");

    // 3. Over the limit in Export settings, the Export screen refuses:
    // the reason names the limit, "Export video" is refused by the
    // bridge too, and nothing is written — for resolution, fps and duration.
    for (name, w, h, fps, copies, short, chosen_fps, needle) in [
        ("res", 1920, 1080, 30, 1, 2160, 30, "1920x1080"),
        ("fps", 1920, 1080, 30, 1, 1080, 60, "30 fps"),
        ("dur", 320, 180, 24, 66, 1080, 30, "1m05s"),
    ] {
        let m = MobileSession::new();
        m.new_project(name.into(), w, h, fps).unwrap();
        m.add_media(vec![a.clone(); copies]).unwrap();
        let s = settings(short, chosen_fps, "dnxhr-hq");
        let reason = m.export_dnxhr_block_reason(s.clone()).expect("over-limit chosen settings blocked");
        assert!(reason.contains(needle), "{name}: reason {reason}");
        let out = d.join(format!("screen-{name}.mxf"));
        let err = m.start_export(out.to_string_lossy().into_owned(), s).expect_err("over-limit export refused");
        assert!(err.to_string().contains(needle), "{name}: refusal {err}");
        assert!(!out.exists(), "{name}: nothing written");
    }

    // 4. "Export video" honours the chosen format for the other
    // formats too: ProRes MXF and WAV from the same settings shape.
    let m = MobileSession::new();
    m.new_project("fmt-screen".into(), 320, 180, 24).unwrap();
    m.add_media(vec![a.clone()]).unwrap();
    let out = d.join("screen-prores.mxf");
    let job = m.start_export(out.to_string_lossy().into_owned(), settings(720, 24, "mxf-op1a")).unwrap();
    wait_export(&m, job);
    assert_eq!(&std::fs::read(&out).unwrap()[..4], &[0x06, 0x0e, 0x2b, 0x34], "ProRes MXF header");
    let (codec, w, h, fps, _) = reread(&out);
    assert!(codec.to_ascii_lowercase().contains("prores"), "ProRes codec {codec}");
    assert_eq!((w, h), (1280, 720), "ProRes at the chosen 720 short side");
    assert!((fps - 24.0).abs() < 0.01, "ProRes at the chosen 24 fps");
    let out = d.join("screen-audio.wav");
    let job = m.start_export(out.to_string_lossy().into_owned(), settings(1080, 30, "wav")).unwrap();
    wait_export(&m, job);
    assert_eq!(&std::fs::read(&out).unwrap()[..4], b"RIFF", "WAV header");
}

#[test]
fn package13_canvas_source_insert_overwrite_edit_points_and_export_frame() {
    let (m, d, _ids) = two_clips();
    m.forget_history();
    assert_eq!(m.timeline().unwrap().duration, 5 * SEC);
    // open the second clip's raw item in the Source face
    let items = m.project_info().unwrap().items;
    let item = items.iter().filter(|i| i.has_video && !i.path.is_empty()).max_by_key(|i| i.duration).unwrap().id;
    let src = m.canvas_source_open(item).unwrap();
    assert_eq!(src.item, item);
    assert!(src.has_video && src.width > 0, "source shows the raw clip");
    assert_eq!(m.canvas_source_info().unwrap().unwrap().item, item);
    // mark a half-second range: In at 0.5 s, Out at 1.0 s (inclusive)
    m.canvas_source_set_playhead(SEC / 2).unwrap();
    let src = m.canvas_source_mark(true, false).unwrap();
    assert_eq!(src.mark_in, Some(SEC / 2));
    m.canvas_source_set_playhead(SEC).unwrap();
    let src = m.canvas_source_mark(false, false).unwrap();
    assert_eq!(src.mark_out, Some(SEC));
    // Insert at the program playhead pushes everything later, nothing erased
    m.set_playhead(0);
    let placed = m.canvas_source_edit(true).unwrap();
    assert!(!placed.is_empty(), "insert placed clips");
    let after_insert = m.timeline().unwrap().duration;
    assert!(after_insert > 5 * SEC, "insert grew the timeline: {after_insert}");
    assert!(after_insert < 6 * SEC, "only the marked range went in: {after_insert}");
    m.undo();
    assert_eq!(m.timeline().unwrap().duration, 5 * SEC, "undo removes the insert");
    // Overwrite covers the span; total length does not change
    m.set_playhead(0);
    let placed = m.canvas_source_edit(false).unwrap();
    assert!(!placed.is_empty(), "overwrite placed clips");
    assert_eq!(m.timeline().unwrap().duration, 5 * SEC, "overwrite keeps length");
    m.undo();
    // Go to next/previous edit point from the start lands on the 2 s cut
    m.set_playhead(0);
    assert_eq!(m.canvas_go_edit(true).unwrap(), 2 * SEC, "next edit point is the first cut");
    assert_eq!(m.canvas_go_edit(false).unwrap(), 0, "previous edit point is the start");
    // Export Frame from both faces writes a real PNG, reread here
    for (source, name) in [(false, "program.png"), (true, "source.png")] {
        let out = d.join(name);
        let w = m.canvas_export_frame(source, out.to_string_lossy().into_owned()).unwrap();
        let bytes = std::fs::read(&out).unwrap();
        assert_eq!(&bytes[..8], b"\x89PNG\r\n\x1a\n", "{name} is a PNG");
        let ihdr_w = u32::from_be_bytes([bytes[16], bytes[17], bytes[18], bytes[19]]);
        assert_eq!(ihdr_w, w, "{name} width matches the report");
        assert!(w > 0);
    }
    // the Source face's own sound mixes (not silence-only plumbing)
    let r = m.renderer().unwrap();
    let pcm = r.source_mix(item, 0, 4800);
    assert_eq!(pcm.len(), 4800 * 8, "stereo float frames for source playback");
}
