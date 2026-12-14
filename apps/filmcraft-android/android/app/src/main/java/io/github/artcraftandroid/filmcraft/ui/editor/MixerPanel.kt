package io.github.artcraftandroid.filmcraft.ui.editor

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.artcraftandroid.filmcraft.core.ClipInfo
import io.github.artcraftandroid.filmcraft.core.FxInstanceInfo
import io.github.artcraftandroid.filmcraft.core.FxParamInfo
import io.github.artcraftandroid.filmcraft.core.LoudnessInfo
import io.github.artcraftandroid.filmcraft.core.MixStripInfo
import io.github.artcraftandroid.filmcraft.core.audioFxCatalog
import io.github.artcraftandroid.filmcraft.ui.Fc
import io.github.artcraftandroid.filmcraft.ui.FcSize
import io.github.artcraftandroid.filmcraft.ui.FcSlider
import io.github.artcraftandroid.filmcraft.ui.FcType
import io.github.artcraftandroid.filmcraft.ui.SliderRow
import io.github.artcraftandroid.filmcraft.ui.ToolPanel
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

private val MODES = listOf("Off", "Read", "Latch", "Touch", "Write")

/**
 * Package 6: professional audio — track mixer (fader, pan, mute, solo,
 * inserts, sends, submixes, automation modes + recording pass), clip mixer,
 * the full audio-effect library on clips and as track inserts, Essential
 * Sound, and BS.1770/R128 loudness + true peak of the mix.
 */
@Composable
fun MixerPanel(ed: EditorController, close: () -> Unit, modifier: Modifier = Modifier) {
    val focus = LocalFocusManager.current
    var strips by remember { mutableStateOf<List<MixStripInfo>>(emptyList()) }
    var selected by remember { mutableStateOf("A1") }
    var recording by remember { mutableStateOf(false) }
    LaunchedEffect(ed.timeline?.revision) {
        strips = ed.mixerStrips()
        if (strips.none { it.stripRef == selected }) selected = strips.firstOrNull()?.stripRef ?: "A1"
    }
    val strip = strips.firstOrNull { it.stripRef == selected }
    ToolPanel("Mixer — professional audio", close, modifier, tag = "mixer_panel") {
        Column(
            Modifier.fillMaxWidth().clickable(
                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                indication = null,
            ) { focus.clearFocus() },
        ) {
            // ---- strips ----
            Text("Track mixer", style = FcType.Label, color = Fc.Secondary, modifier = fxPad)
            Spacer(Modifier.height(8.dp))
            FxChipRow {
                for (s in strips) {
                    FxChip("${s.stripRef} ${s.name}".trim(), s.stripRef == selected, tag = "mixer_strip_${s.stripRef}") {
                        selected = s.stripRef
                    }
                }
                FxChip("+ Submix", false, tag = "mixer_add_submix") { ed.mixerAddSubmix() }
            }
            if (strip == null) {
                Spacer(Modifier.height(8.dp))
                Text("Loading mixer…", style = FcType.BodySmall, color = Fc.Detail, modifier = fxPad)
            } else {
                StripControls(ed, strip, strips, recording, onRecording = { recording = it })
                Spacer(Modifier.height(12.dp))
                HorizontalDivider(color = Fc.Divider, thickness = 1.dp)
                Spacer(Modifier.height(12.dp))
                InsertSection(ed, strip)
                if (strip.kind != "mix") {
                    Spacer(Modifier.height(12.dp))
                    HorizontalDivider(color = Fc.Divider, thickness = 1.dp)
                    Spacer(Modifier.height(12.dp))
                    SendSection(ed, strip, strips)
                }
            }
            // ---- clip audio ----
            val clip = ed.selectedClip
            if (clip != null && clip.hasAudio) {
                Spacer(Modifier.height(12.dp))
                HorizontalDivider(color = Fc.Divider, thickness = 1.dp)
                Spacer(Modifier.height(12.dp))
                ClipAudioSection(ed, clip, strip)
            }
            // ---- loudness ----
            Spacer(Modifier.height(12.dp))
            HorizontalDivider(color = Fc.Divider, thickness = 1.dp)
            Spacer(Modifier.height(12.dp))
            LoudnessSection(ed)
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun StripControls(
    ed: EditorController,
    strip: MixStripInfo,
    strips: List<MixStripInfo>,
    recording: Boolean,
    onRecording: (Boolean) -> Unit,
) {
    var fader by remember(strip.stripRef, strip.volumeDb) { mutableStateOf(strip.volumeDb) }
    var pan by remember(strip.stripRef, strip.pan) { mutableStateOf(strip.pan) }
    var faderText by remember(strip.stripRef) { mutableStateOf(fmt(strip.volumeDb)) }
    Spacer(Modifier.height(8.dp))
    Text(
        "${strip.stripRef} · ${strip.kind} · ${strip.channels}" +
            if (strip.volumeKeys > 0u || strip.panKeys > 0u) " · at playhead ${fmt(strip.atVolumeDb)} dB / pan ${fmt(strip.atPan)}" else "",
        style = FcType.BodySmall, color = Fc.Detail, modifier = fxPad,
    )
    SliderRow("Fader", "${fmt(fader)} dB") {
        FcSlider(
            fraction = ((fader + 60.0) / 75.0).toFloat(),
            onChange = { f ->
                fader = Math.round((f * 75.0 - 60.0) * 10) / 10.0
                if (recording) ed.mixerAutomationTouch(strip.stripRef, "volume", fader)
            },
            onDone = {
                if (recording) ed.mixerAutomationRelease(strip.stripRef, "volume")
                else ed.mixerSetStrip(strip.stripRef, volumeDb = fader)
                faderText = fmt(fader)
            },
            description = "Track fader",
            tag = "mixer_fader_${strip.stripRef}",
        )
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = FcSize.PanelPadding),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        FxField("Fader dB", faderText, numeric = true, onChange = { faderText = it }, modifier = Modifier.weight(1f))
        FxChip("Set", false, tag = "mixer_fader_set") {
            faderText.toDoubleOrNull()?.let { v ->
                fader = v.coerceIn(-96.0, 15.0)
                ed.mixerSetStrip(strip.stripRef, volumeDb = fader)
            }
        }
    }
    SliderRow("Pan", fmt(pan)) {
        FcSlider(
            fraction = ((pan + 100.0) / 200.0).toFloat(),
            onChange = { f ->
                pan = Math.round(f * 200.0 - 100.0).toDouble()
                if (recording) ed.mixerAutomationTouch(strip.stripRef, "pan", pan)
            },
            onDone = {
                if (recording) ed.mixerAutomationRelease(strip.stripRef, "pan")
                else ed.mixerSetStrip(strip.stripRef, pan = pan)
            },
            snapTo = 0.5f,
            description = "Track pan",
            tag = "mixer_pan_${strip.stripRef}",
        )
    }
    FxChipRow {
        FxChip("Mute", strip.muted, tag = "mixer_mute") { ed.mixerSetStrip(strip.stripRef, muted = !strip.muted) }
        if (strip.kind != "mix") {
            FxChip("Solo", strip.solo, tag = "mixer_solo") { ed.mixerSetStrip(strip.stripRef, solo = !strip.solo) }
        }
        if (strip.kind == "submix") {
            FxChip("Delete submix", false, tag = "mixer_delete_submix") { ed.mixerDeleteSubmix(strip.stripRef) }
        }
    }
    if (strip.kind != "mix") {
        Spacer(Modifier.height(8.dp))
        Text("Output", style = FcType.Label, color = Fc.Secondary, modifier = fxPad)
        Spacer(Modifier.height(4.dp))
        FxChipRow {
            FxChip("Mix", strip.output == "Mix", tag = "mixer_output_mix") {
                ed.mixerSetStrip(strip.stripRef, output = "Mix")
            }
            for (s in strips.filter { it.kind == "submix" && it.stripRef != strip.stripRef }) {
                FxChip(s.stripRef, strip.output == s.stripRef, tag = "mixer_output_${s.stripRef}") {
                    ed.mixerSetStrip(strip.stripRef, output = s.stripRef)
                }
            }
        }
    }
    Spacer(Modifier.height(8.dp))
    Text("Automation", style = FcType.Label, color = Fc.Secondary, modifier = fxPad)
    Spacer(Modifier.height(4.dp))
    FxChipRow {
        for (mode in MODES) {
            FxChip(mode, strip.mode == mode, tag = "mixer_mode_$mode") {
                ed.mixerSetStrip(strip.stripRef, mode = mode)
            }
        }
    }
    Spacer(Modifier.height(4.dp))
    FxChipRow {
        FxChip(if (recording) "■ Stop pass" else "● Record pass", recording, tag = "mixer_record") {
            if (recording) {
                ed.mixerAutomationStop()
                onRecording(false)
            } else {
                ed.mixerAutomationStart()
                onRecording(true)
                ed.play()
            }
        }
        FxChip("◆ Key fader (${strip.volumeKeys})", strip.volumeKeys > 0u, tag = "mixer_key_volume") {
            ed.mixerLaneKeyframe(strip.stripRef, "volume", "add", fader)
        }
        FxChip("◆ Key pan (${strip.panKeys})", strip.panKeys > 0u, tag = "mixer_key_pan") {
            ed.mixerLaneKeyframe(strip.stripRef, "pan", "add", pan)
        }
    }
    FxChipRow {
        FxChip("Clear fader keys", false, tag = "mixer_clear_volume") {
            ed.mixerLaneKeyframe(strip.stripRef, "volume", "clear", 0.0)
        }
        FxChip("Clear pan keys", false, tag = "mixer_clear_pan") {
            ed.mixerLaneKeyframe(strip.stripRef, "pan", "clear", 0.0)
        }
    }
    if (recording) {
        Text(
            "Recording: move the fader/pan while it plays (${strip.mode} mode), then Stop pass.",
            style = FcType.BodySmall, color = Fc.Accent, modifier = fxPad,
        )
    }
}

/** One audio-effect parameter row with a generic setter (clip or insert). */
@Composable
private fun AudioParamRow(p: FxParamInfo, tagPrefix: String, onSet: (String, Double) -> Unit) {
    when (p.kind) {
        "float", "angle" -> {
            var local by remember(tagPrefix, p.id, p.value) { mutableStateOf(p.value) }
            var text by remember(tagPrefix, p.id) { mutableStateOf(fmt(p.value)) }
            SliderRow(p.label, "${fmt(local)}${if (p.unit.isNotEmpty()) " ${p.unit}" else ""}") {
                FcSlider(
                    fraction = ((local - p.min) / (p.max - p.min).coerceAtLeast(0.0001)).toFloat(),
                    onChange = { f -> local = p.min + f * (p.max - p.min) },
                    onDone = {
                        text = fmt(local)
                        onSet(p.kind, local)
                    },
                    description = p.label,
                    tag = "${tagPrefix}_${p.id}",
                )
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = FcSize.PanelPadding),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                FxField("Value", text, numeric = true, onChange = { text = it }, modifier = Modifier.weight(1f))
                FxChip("Set", false, tag = "${tagPrefix}_set_${p.id}") {
                    text.toDoubleOrNull()?.let { v ->
                        local = v
                        onSet(p.kind, v)
                    }
                }
            }
        }
        "bool" -> FxChipRow {
            FxChip(p.label, p.value >= 0.5, tag = "${tagPrefix}_${p.id}") {
                onSet("bool", if (p.value >= 0.5) 0.0 else 1.0)
            }
        }
        "choice" -> {
            Text(p.label, style = FcType.Label, color = Fc.Secondary, modifier = fxPad)
            Spacer(Modifier.height(4.dp))
            FxChipRow {
                for ((i, choice) in p.choices.withIndex()) {
                    FxChip(choice, p.value.roundToInt() == i, tag = "${tagPrefix}_${p.id}_$i") {
                        onSet("choice", i.toDouble())
                    }
                }
            }
        }
        else -> Text("${p.label} — edited in the desktop panel", style = FcType.BodySmall, color = Fc.Detail, modifier = fxPad)
    }
    Spacer(Modifier.height(6.dp))
}

/** Searchable audio-effect library; tapping an effect calls [onPick]. */
@Composable
private fun AudioLibrary(tagPrefix: String, onPick: (String) -> Unit) {
    val focus = LocalFocusManager.current
    var query by remember { mutableStateOf("") }
    Box(fxPad) { FxField("Search audio effects", query, numeric = false, onChange = { query = it }) }
    Spacer(Modifier.height(8.dp))
    val catalog = remember { audioFxCatalog() }
    val q = query.trim().lowercase()
    val shown = catalog.filter { q.isEmpty() || it.name.lowercase().contains(q) || it.category.lowercase().contains(q) }
    Text("${shown.size} of ${catalog.size} audio effects", style = FcType.BodySmall, color = Fc.Detail, modifier = fxPad)
    Spacer(Modifier.height(4.dp))
    var lastCategory = ""
    for (e in shown) {
        if (e.category != lastCategory) {
            lastCategory = e.category
            Text(e.category, style = FcType.Label, color = Fc.Secondary, modifier = fxPad.padding(top = 10.dp, bottom = 4.dp))
        }
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .clickable(role = Role.Button) { focus.clearFocus(); onPick(e.id) }
                .testTag("${tagPrefix}_add_${e.id}")
                .padding(horizontal = FcSize.PanelPadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(e.name, style = FcType.Label, color = Fc.Title, modifier = Modifier.weight(1f), maxLines = 1)
            Text("+", style = FcType.Label, color = Fc.Accent)
        }
    }
}

@Composable
private fun InsertSection(ed: EditorController, strip: MixStripInfo) {
    var expanded by remember(strip.stripRef) { mutableStateOf<UInt?>(null) }
    var showLibrary by remember(strip.stripRef) { mutableStateOf(false) }
    Text("Inserts on ${strip.stripRef} (${strip.inserts.size} of 5 slots)", style = FcType.Label, color = Fc.Secondary, modifier = fxPad)
    Spacer(Modifier.height(8.dp))
    for (inst in strip.inserts) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .clickable(role = Role.Button) { expanded = if (expanded == inst.index) null else inst.index }
                .testTag("mixer_insert_${inst.effect}")
                .padding(horizontal = FcSize.PanelPadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                (if (expanded == inst.index) "▾ " else "▸ ") + inst.name,
                style = FcType.Label,
                color = if (inst.enabled) Fc.Title else Fc.Disabled,
                modifier = Modifier.weight(1f),
                maxLines = 1,
            )
            FxChip(if (inst.enabled) "On" else "Off", inst.enabled, tag = "mixer_insert_enabled_${inst.index}") {
                ed.mixerSetInsert(strip.stripRef, inst.index, enabled = !inst.enabled)
            }
        }
        if (expanded == inst.index) {
            for (p in inst.params) {
                AudioParamRow(p, "mixer_insert_param_${inst.index}") { kind, v ->
                    ed.mixerSetInsert(strip.stripRef, inst.index, param = p.id, kind = kind, value = v)
                }
            }
            FxChipRow {
                FxChip("Remove insert", false, tag = "mixer_insert_remove_${inst.index}") {
                    ed.mixerRemoveInsert(strip.stripRef, inst.index)
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
    FxChipRow {
        FxChip(if (showLibrary) "Hide library" else "Add insert…", showLibrary, tag = "mixer_insert_library_toggle") {
            showLibrary = !showLibrary
        }
    }
    if (showLibrary) {
        Spacer(Modifier.height(12.dp))
        AudioLibrary("mixer_insert") { effect -> ed.mixerAddInsert(strip.stripRef, effect) }
    }
}

@Composable
private fun SendSection(ed: EditorController, strip: MixStripInfo, strips: List<MixStripInfo>) {
    Text("Sends from ${strip.stripRef} (${strip.sends.size} of 5 slots)", style = FcType.Label, color = Fc.Secondary, modifier = fxPad)
    Spacer(Modifier.height(8.dp))
    for (send in strip.sends) {
        var level by remember(strip.stripRef, send.index, send.levelDb) { mutableStateOf(send.levelDb) }
        Text("→ ${send.target}", style = FcType.Label, color = Fc.Title, modifier = fxPad)
        SliderRow("Send level", "${fmt(level)} dB") {
            FcSlider(
                fraction = ((level + 60.0) / 75.0).toFloat(),
                onChange = { f -> level = Math.round((f * 75.0 - 60.0) * 10) / 10.0 },
                onDone = { ed.mixerSetSend(strip.stripRef, send.index, levelDb = level) },
                description = "Send level",
                tag = "mixer_send_level_${send.index}",
            )
        }
        FxChipRow {
            FxChip(if (send.preFader) "Pre-fader" else "Post-fader", send.preFader, tag = "mixer_send_pre_${send.index}") {
                ed.mixerSetSend(strip.stripRef, send.index, preFader = !send.preFader)
            }
            FxChip("Muted", send.muted, tag = "mixer_send_mute_${send.index}") {
                ed.mixerSetSend(strip.stripRef, send.index, muted = !send.muted)
            }
            FxChip("Remove send", false, tag = "mixer_send_remove_${send.index}") {
                ed.mixerRemoveSend(strip.stripRef, send.index)
            }
        }
        Spacer(Modifier.height(8.dp))
    }
    val targets = strips.filter { it.kind == "submix" && it.stripRef != strip.stripRef }
    if (targets.isEmpty()) {
        Text("Add a submix to send to it.", style = FcType.BodySmall, color = Fc.Detail, modifier = fxPad)
    } else {
        FxChipRow {
            for (t in targets) {
                FxChip("Send to ${t.stripRef}", false, tag = "mixer_send_add_${t.stripRef}") {
                    ed.mixerAddSend(strip.stripRef, t.stripRef)
                }
            }
        }
    }
}

@Composable
private fun ClipAudioSection(ed: EditorController, clip: ClipInfo, strip: MixStripInfo?) {
    val audioId = clip.audioClip ?: clip.id
    var instances by remember(audioId) { mutableStateOf<List<FxInstanceInfo>>(emptyList()) }
    var expanded by remember(audioId) { mutableStateOf<UInt?>(null) }
    var showLibrary by remember(audioId) { mutableStateOf(false) }
    LaunchedEffect(audioId, ed.timeline?.revision) { instances = ed.clipAudioEffects(audioId) }
    Text("Clip mixer & audio effects", style = FcType.Label, color = Fc.Secondary, modifier = fxPad)
    Spacer(Modifier.height(8.dp))
    val vol = instances.firstOrNull { it.effect == "volume" }?.params?.firstOrNull { it.id == "level" }
    val bal = instances.firstOrNull { it.effect == "panner" }?.params?.firstOrNull { it.id == "balance" }
    if (vol != null) {
        var level by remember(audioId, vol.value) { mutableStateOf(vol.value) }
        SliderRow("Clip level", "${fmt(level)} dB") {
            FcSlider(
                fraction = ((level + 60.0) / 75.0).toFloat(),
                onChange = { f -> level = Math.round((f * 75.0 - 60.0) * 10) / 10.0 },
                onDone = { ed.clipMixerSet(audioId, pan = false, value = level) },
                description = "Clip level",
                tag = "mixer_clip_level",
            )
        }
    }
    if (bal != null) {
        var balance by remember(audioId, bal.value) { mutableStateOf(bal.value) }
        SliderRow("Clip pan", fmt(balance)) {
            FcSlider(
                fraction = ((balance + 100.0) / 200.0).toFloat(),
                onChange = { f -> balance = Math.round(f * 200.0 - 100.0).toDouble() },
                onDone = { ed.clipMixerSet(audioId, pan = true, value = balance) },
                snapTo = 0.5f,
                description = "Clip pan",
                tag = "mixer_clip_pan",
            )
        }
    }
    if (strip != null && strip.kind == "audio" && strip.clipMode.isNotEmpty()) {
        Text("Clip automation mode (${strip.stripRef})", style = FcType.Label, color = Fc.Secondary, modifier = fxPad)
        Spacer(Modifier.height(4.dp))
        FxChipRow {
            for (mode in MODES) {
                FxChip(mode, strip.clipMode == mode, tag = "mixer_clip_mode_$mode") {
                    ed.clipMixerMode(strip.stripRef, mode)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
    for (inst in instances.filter { !it.intrinsic }) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .clickable(role = Role.Button) { expanded = if (expanded == inst.index) null else inst.index }
                .testTag("mixer_clip_fx_${inst.effect}")
                .padding(horizontal = FcSize.PanelPadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                (if (expanded == inst.index) "▾ " else "▸ ") + inst.name,
                style = FcType.Label,
                color = if (inst.enabled) Fc.Title else Fc.Disabled,
                modifier = Modifier.weight(1f),
                maxLines = 1,
            )
            FxChip(if (inst.enabled) "On" else "Off", inst.enabled, tag = "mixer_clip_fx_enabled_${inst.index}") {
                ed.audioFxToggleEnabled(audioId, inst.index)
            }
        }
        if (expanded == inst.index) {
            for (p in inst.params) {
                AudioParamRow(p, "mixer_clip_param_${inst.index}") { kind, v ->
                    ed.audioFxSetParam(audioId, inst.index, p.id, kind, v, merge = true)
                }
                if (p.animatable) {
                    FxChipRow {
                        FxChip(if (p.animated) "◆ Animated" else "◇ Animate", p.animated, tag = "mixer_clip_anim_${inst.index}_${p.id}") {
                            ed.audioFxToggleAnimation(audioId, inst.index, p.id)
                        }
                        if (p.animated) {
                            FxChip("◇ Add/remove key", false, tag = "mixer_clip_key_${inst.index}_${p.id}") {
                                ed.audioFxKeyframeToggle(audioId, inst.index, p.id)
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                }
            }
            FxChipRow {
                FxChip("Remove effect", false, tag = "mixer_clip_fx_remove_${inst.index}") {
                    ed.audioFxRemove(audioId, inst.index)
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
    FxChipRow {
        FxChip(if (showLibrary) "Hide library" else "Add audio effect…", showLibrary, tag = "mixer_clip_library_toggle") {
            showLibrary = !showLibrary
        }
    }
    if (showLibrary) {
        Spacer(Modifier.height(12.dp))
        AudioLibrary("mixer_clip") { effect -> ed.audioFxApply(audioId, effect) }
    }
    Spacer(Modifier.height(12.dp))
    Text("Essential Sound", style = FcType.Label, color = Fc.Secondary, modifier = fxPad)
    Spacer(Modifier.height(4.dp))
    FxChipRow {
        for ((label, type) in listOf("Dialogue" to "dialogue", "Music" to "music", "SFX" to "sfx", "Ambience" to "ambience")) {
            FxChip(label, false, tag = "mixer_essential_$type") { ed.essentialSound(audioId, "type", type) }
        }
        FxChip("Clear type", false, tag = "mixer_essential_clear") { ed.essentialSound(audioId, "type", "") }
    }
    FxChipRow {
        FxChip("Auto-match loudness", false, tag = "mixer_essential_automatch") {
            ed.essentialSound(audioId, "autoMatch")
        }
        FxChip("Generate ducking", false, tag = "mixer_essential_ducking") {
            ed.essentialSound(audioId, "ducking")
        }
    }
}

@Composable
private fun LoudnessSection(ed: EditorController) {
    val scope = rememberCoroutineScope()
    var result by remember { mutableStateOf<LoudnessInfo?>(null) }
    var measuring by remember { mutableStateOf(false) }
    Text("Loudness (BS.1770 / EBU R128)", style = FcType.Label, color = Fc.Secondary, modifier = fxPad)
    Spacer(Modifier.height(4.dp))
    Text(
        "Live level ${if (ed.playing) "%.1f dB".format(ed.meterDb) else "—"} · measures the whole sequence mix.",
        style = FcType.BodySmall, color = Fc.Detail, modifier = fxPad,
    )
    Spacer(Modifier.height(8.dp))
    FxChipRow {
        FxChip(if (measuring) "Measuring…" else "Measure loudness & true peak", measuring, tag = "mixer_loudness_measure") {
            if (!measuring) {
                measuring = true
                scope.launch {
                    result = ed.loudness()
                    measuring = false
                }
            }
        }
    }
    result?.let { r ->
        Spacer(Modifier.height(8.dp))
        fun v(x: Double?, unit: String) = x?.let { "%.1f $unit".format(it) } ?: "—"
        Text("Integrated: ${v(r.integratedLufs, "LUFS")}", style = FcType.BodySmall, color = Fc.Title, modifier = fxPad)
        Text("True peak: ${v(r.truePeakDbtp, "dBTP")} · sample peak: ${v(r.samplePeakDbfs, "dBFS")}", style = FcType.BodySmall, color = Fc.Title, modifier = fxPad)
        Text(
            "Max momentary: ${v(r.maxMomentaryLufs, "LUFS")} · max short-term: ${v(r.maxShortTermLufs, "LUFS")}",
            style = FcType.BodySmall, color = Fc.Title, modifier = fxPad,
        )
        Text("Loudness range: ${fmt(r.loudnessRangeLu)} LU · ${fmt(r.seconds)} s measured", style = FcType.BodySmall, color = Fc.Detail, modifier = fxPad)
    }
}
