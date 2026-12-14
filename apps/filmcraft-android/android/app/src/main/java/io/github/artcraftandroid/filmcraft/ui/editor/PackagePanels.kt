package io.github.artcraftandroid.filmcraft.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.filmcraft.core.ClipInfo
import io.github.artcraftandroid.filmcraft.core.MarkerInfo
import io.github.artcraftandroid.filmcraft.ui.Fc
import io.github.artcraftandroid.filmcraft.ui.FcSize
import io.github.artcraftandroid.filmcraft.ui.FcSlider
import io.github.artcraftandroid.filmcraft.ui.FcType
import io.github.artcraftandroid.filmcraft.ui.Inter
import io.github.artcraftandroid.filmcraft.ui.PrimaryButton
import io.github.artcraftandroid.filmcraft.ui.SelectChip
import io.github.artcraftandroid.filmcraft.ui.SliderRow
import io.github.artcraftandroid.filmcraft.ui.ToolPanel
import kotlin.math.roundToInt

private val pad = Modifier.padding(horizontal = FcSize.PanelPadding)

@Composable
private fun ChipScroll(content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = FcSize.PanelPadding),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

@Composable
private fun ActionRow(vararg actions: Pair<String, () -> Unit>) {
    ChipScroll {
        for ((label, onClick) in actions) SelectChip(label, false, onClick, tag = "pkg_" + label.lowercase().replace(' ', '_').replace("/", "_"))
    }
    Spacer(Modifier.height(12.dp))
}

private fun timeLabel(ed: EditorController, ticks: Long): String {
    val frames = TimelineMath.frames(ticks, ed.rateNum, ed.rateDen)
    val fps = (ed.rateNum.toDouble() / ed.rateDen).roundToInt().coerceAtLeast(1)
    val s = frames / fps
    return "%d:%02d:%02d".format(s / 60, s % 60, frames % fps)
}

/** Package 1: fine trim, copy/paste, ripple delete, three-point, toggles. */
@Composable
fun EditToolsPanel(ed: EditorController, c: ClipInfo, close: () -> Unit, modifier: Modifier = Modifier) {
    var mode by remember { mutableStateOf("rippleOut") }
    val modes = listOf(
        "rippleIn" to "Ripple in", "rippleOut" to "Ripple out", "roll" to "Roll",
        "slip" to "Slip", "slide" to "Slide", "rateStretch" to "Rate stretch",
    )
    ToolPanel("Edit", close, modifier, tag = "edit_tools_panel") {
        Text("Fine trim (frames)", style = FcType.Label, color = Fc.Secondary, modifier = pad)
        Spacer(Modifier.height(8.dp))
        ChipScroll { for ((id, name) in modes) SelectChip(name, mode == id, { mode = id }, tag = "trim_mode_$id") }
        Spacer(Modifier.height(8.dp))
        ActionRow(
            "-5" to { ed.fineTrim(mode, -5) }, "-1" to { ed.fineTrim(mode, -1) },
            "+1" to { ed.fineTrim(mode, 1) }, "+5" to { ed.fineTrim(mode, 5) },
        )
        HorizontalDivider(color = Fc.Divider, thickness = 1.dp)
        Spacer(Modifier.height(12.dp))
        ActionRow(
            "Copy" to { ed.copySelected() },
            "Paste" to { ed.paste(false) },
            "Paste insert" to { ed.paste(true) },
        )
        ActionRow(
            "Ripple delete" to { ed.rippleDeleteSelected() },
            "Close gaps" to { ed.closeGaps() },
        )
        HorizontalDivider(color = Fc.Divider, thickness = 1.dp)
        Spacer(Modifier.height(12.dp))
        Text("Three-point (this clip's range at In/playhead)", style = FcType.Label, color = Fc.Secondary, modifier = pad)
        Spacer(Modifier.height(8.dp))
        ActionRow("Insert" to { ed.threePoint(true) }, "Overwrite" to { ed.threePoint(false) })
        val t = ed.timeline
        ChipScroll {
            SelectChip("Linked selection", t?.linkedSelection == true, { ed.setLinkedSelection(t?.linkedSelection != true) }, tag = "linked_selection_chip")
            c.audioTrack?.let { track ->
                SelectChip("Sync lock", c.trackSyncLock, { ed.setTrackFlags(track, syncLock = !c.trackSyncLock) }, tag = "sync_lock_chip")
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

/** Package 1: markers + In/Out + lift/extract. */
@Composable
fun MarkersPanel(ed: EditorController, close: () -> Unit, modifier: Modifier = Modifier) {
    val focus = LocalFocusManager.current
    val t = ed.timeline
    var editing by remember { mutableStateOf<MarkerInfo?>(null) }
    ToolPanel("Markers", close, modifier, tag = "markers_panel") {
        // Tapping the panel background returns focus from any text field and
        // closes the keyboard (fields themselves consume their own taps).
        Column(Modifier.fillMaxWidth().clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) { focus.clearFocus() }) {
            ActionRow(
                "Add marker" to { ed.addMarker() },
                "Previous" to { ed.markerStep(false) },
                "Next" to { ed.markerStep(true) },
            )
            ActionRow(
                "Mark In" to { ed.markInOut(true) },
                "Mark Out" to { ed.markInOut(false) },
                "Clear In" to { ed.markInOut(true, clear = true) },
                "Clear Out" to { ed.markInOut(false, clear = true) },
            )
            val hasRange = t?.markIn != null && t.markOut != null
            Text(
                if (hasRange) "Range ${timeLabel(ed, t!!.markIn!!)} – ${timeLabel(ed, t.markOut!!)}" else "Mark In and Out to lift or extract a range.",
                style = FcType.BodySmall, color = Fc.Detail, modifier = pad,
            )
            Spacer(Modifier.height(8.dp))
            ChipScroll {
                SelectChip("Lift", false, { if (hasRange) ed.liftExtract(false) }, tag = "lift_chip")
                SelectChip("Extract", false, { if (hasRange) ed.liftExtract(true) }, tag = "extract_chip")
            }
            Spacer(Modifier.height(12.dp))
            HorizontalDivider(color = Fc.Divider, thickness = 1.dp)
            Spacer(Modifier.height(8.dp))
            val markers = t?.markers.orEmpty()
            if (markers.isEmpty()) {
                Text("No markers yet.", style = FcType.BodySmall, color = Fc.Detail, modifier = pad)
                Spacer(Modifier.height(16.dp))
            }
            for (m in markers) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { ed.seek(m.start, draft = false) }.padding(horizontal = FcSize.PanelPadding),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.width(10.dp).height(10.dp).clip(RoundedCornerShape(2.dp)).background(markerColor(m.color)))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(m.name.ifBlank { "Marker" }, style = FcType.Label, color = Fc.Title, maxLines = 1)
                        Text(timeLabel(ed, m.start) + if (m.comment.isNotBlank()) " · ${m.comment}" else "", style = FcType.BodySmall, color = Fc.Detail, maxLines = 1)
                    }
                    SelectChip("Edit", editing?.id == m.id, { editing = if (editing?.id == m.id) null else m }, tag = "marker_edit_${m.id}")
                }
                if (editing?.id == m.id) MarkerEditor(ed, m) { editing = null }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

private fun markerColor(name: String): Color = when (name.lowercase()) {
    "red", "rose" -> Color(0xFFFC432E)
    "orange", "mango" -> Color(0xFFFF9500)
    "yellow" -> Color(0xFFFFCC00)
    "blue", "cerulean" -> Color(0xFF0A84FF)
    "purple", "violet", "iris", "lavender" -> Color(0xFFBF5AF2)
    else -> Color(0xFF30D158)
}

@Composable
private fun MarkerEditor(ed: EditorController, m: MarkerInfo, done: () -> Unit) {
    val focus = LocalFocusManager.current
    var name by remember(m.id) { mutableStateOf(m.name) }
    var comment by remember(m.id) { mutableStateOf(m.comment) }
    var color by remember(m.id) { mutableStateOf(m.color) }
    var duration by remember(m.id) { mutableStateOf(TimelineMath.frames(m.duration, ed.rateNum, ed.rateDen).toString()) }
    Column(pad) {
        Field("Name", name, { name = it })
        Spacer(Modifier.height(8.dp))
        Field("Comment", comment, { comment = it })
        Spacer(Modifier.height(8.dp))
        Field("Duration (frames)", duration, { duration = it.filter { ch -> ch.isDigit() } })
        Spacer(Modifier.height(8.dp))
        ChipScroll {
            for (col in listOf("Green", "Red", "Yellow", "Blue", "Purple", "Orange")) {
                SelectChip(col, color.equals(col, true), { color = col }, tag = "marker_color_$col")
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SelectChip("Save marker", false, {
                focus.clearFocus()
                ed.editMarker(m.id, name, comment, color, duration.toLongOrNull() ?: 0)
                done()
            }, tag = "marker_save")
            SelectChip("Delete marker", false, { focus.clearFocus(); ed.deleteMarker(m.id); done() }, tag = "marker_delete")
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit) {
    val focus = LocalFocusManager.current
    Text(label, style = FcType.Label, color = Fc.Secondary)
    Spacer(Modifier.height(4.dp))
    BasicTextField(
        value = value,
        onValueChange = onChange,
        singleLine = true,
        textStyle = TextStyle(color = Fc.Title, fontFamily = Inter, fontSize = 16.sp),
        cursorBrush = SolidColor(Fc.Accent),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).background(Fc.Raised).padding(horizontal = 12.dp, vertical = 12.dp),
    )
}

/** Package 1: history panel (labels + undo/redo). */
@Composable
fun HistoryPanel(ed: EditorController, close: () -> Unit, modifier: Modifier = Modifier) {
    val t = ed.timeline
    ToolPanel("History", close, modifier, tag = "history_panel") {
        ActionRow("Undo" to { ed.undo() }, "Redo" to { ed.redo() })
        val undo = t?.historyUndo.orEmpty()
        val redo = t?.historyRedo.orEmpty()
        if (undo.isEmpty() && redo.isEmpty()) {
            Text("Nothing yet.", style = FcType.BodySmall, color = Fc.Detail, modifier = pad)
        }
        for ((i, label) in undo.withIndex()) {
            Text(
                (if (i == undo.lastIndex) "● " else "○ ") + label,
                style = FcType.BodySmall,
                color = if (i == undo.lastIndex) Fc.Title else Fc.Detail,
                modifier = pad.padding(vertical = 4.dp),
            )
        }
        for (label in redo.asReversed()) {
            Text("↪ $label", style = FcType.BodySmall, color = Fc.Disabled, modifier = pad.padding(vertical = 4.dp))
        }
        Spacer(Modifier.height(16.dp))
    }
}

/** Package 2: gain dialog, normalize, crossfade, track mute/solo, meter. */
@Composable
fun GainPanel(ed: EditorController, c: ClipInfo, close: () -> Unit, modifier: Modifier = Modifier) {
    var peak by remember(c.id) { mutableStateOf<Double?>(null) }
    var gain by remember(c.id, c.gainDb) { mutableStateOf(c.gainDb) }
    var gainText by remember(c.id, c.gainDb) { mutableStateOf(fmt(c.gainDb)) }
    var crossFrames by remember(c.id) { mutableStateOf(12L) }
    LaunchedEffect(c.id, ed.timeline?.revision) { peak = ed.audioPeak(c.id) }
    ToolPanel("Audio gain", close, modifier, tag = "gain_panel") {
        // Live meter while playing.
        val frac = ((ed.meterDb + 60.0) / 66.0).toFloat().coerceIn(0f, 1f)
        Text("Level ${if (ed.playing) "%.1f dB".format(ed.meterDb) else "—"}", style = FcType.Label, color = Fc.Secondary, modifier = pad)
        Spacer(Modifier.height(6.dp))
        Box(Modifier.fillMaxWidth().padding(horizontal = FcSize.PanelPadding).height(10.dp).clip(RoundedCornerShape(5.dp)).background(Fc.SliderOff)) {
            Box(Modifier.fillMaxWidth(frac).height(10.dp).background(if (ed.meterDb > -3.0) Fc.Negative else Fc.Accent))
        }
        Spacer(Modifier.height(12.dp))
        Text(
            "Clip peak ${peak?.let { "%.1f dB".format(it) } ?: "—"} · gain %.1f dB".format(c.gainDb),
            style = FcType.BodySmall, color = Fc.Detail, modifier = pad,
        )
        Spacer(Modifier.height(8.dp))
        SliderRow("Gain", "%.1f dB".format(gain)) {
            FcSlider(
                fraction = ((gain + 24.0) / 48.0).toFloat(),
                onChange = { f -> gain = (f * 48.0 - 24.0).roundToInt().toDouble() },
                onDone = { ed.audioGain("set", gain) },
                snapTo = 0.5f,
                description = "Clip gain",
                tag = "gain_slider",
            )
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = FcSize.PanelPadding),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            FxField("Gain dB", gainText, numeric = true, onChange = { gainText = it }, modifier = Modifier.weight(1f))
            FxChip("Set gain", false, tag = "gain_set_numeric") {
                gainText.toDoubleOrNull()?.let { v ->
                    gain = v
                    ed.audioGain("set", v)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        ActionRow(
            "-1 dB" to { ed.audioGain("adjust", -1.0) },
            "+1 dB" to { ed.audioGain("adjust", 1.0) },
            "Normalize clip" to { ed.audioGain("normalizeMax", -1.0) },
            "Normalize mix" to { ed.normalizeMix() },
        )
        HorizontalDivider(color = Fc.Divider, thickness = 1.dp)
        Spacer(Modifier.height(12.dp))
        Text("Constant-power crossfade ($crossFrames frames)", style = FcType.Label, color = Fc.Secondary, modifier = pad)
        SliderRow("Duration", "$crossFrames f") {
            FcSlider(
                fraction = ((crossFrames - 1) / 59.0).toFloat(),
                onChange = { f -> crossFrames = (1 + f * 59).roundToInt().toLong().coerceIn(1, 60) },
                description = "Crossfade duration in frames",
                tag = "crossfade_frames_slider",
            )
        }
        FxChipRow {
            for (frames in listOf(6L, 12L, 24L, 48L)) {
                FxChip("$frames f", crossFrames == frames, tag = "crossfade_frames_$frames") { crossFrames = frames }
            }
        }
        Spacer(Modifier.height(8.dp))
        ActionRow("At start" to { ed.crossfade(true, crossFrames) }, "At end" to { ed.crossfade(false, crossFrames) })
        c.audioTrack?.let { track ->
            ChipScroll {
                SelectChip("Track mute", c.trackMuted, { ed.setTrackFlags(track, muted = !c.trackMuted) }, tag = "track_mute_chip")
                SelectChip("Track solo", c.trackSolo, { ed.setTrackFlags(track, solo = !c.trackSolo) }, tag = "track_solo_chip")
            }
            Spacer(Modifier.height(12.dp))
        }
        PrimaryButton("Play / pause to hear the meter", { ed.togglePlay() }, modifier = pad, tag = "gain_play_button")
        Spacer(Modifier.height(16.dp))
    }
}
