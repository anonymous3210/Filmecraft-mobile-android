package io.github.artcraftandroid.filmcraft.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.filmcraft.core.ScriptInfo
import io.github.artcraftandroid.filmcraft.core.ScriptSourceInfo
import io.github.artcraftandroid.filmcraft.core.TxInfo
import io.github.artcraftandroid.filmcraft.ui.Fc
import io.github.artcraftandroid.filmcraft.ui.FcSize
import io.github.artcraftandroid.filmcraft.ui.FcType
import io.github.artcraftandroid.filmcraft.ui.Inter
import io.github.artcraftandroid.filmcraft.ui.ToolPanel

private val txPad = Modifier.padding(horizontal = FcSize.PanelPadding)

/** A 48dp chip: the package touch target. */
@Composable
private fun TxChip(label: String, selected: Boolean = false, tag: String? = null, onClick: () -> Unit) {
    Box(
        Modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .then(if (selected) Modifier.background(Fc.PillButton) else Modifier.border(1.dp, Fc.Divider, RoundedCornerShape(12.dp)))
            .clickable(role = Role.Button, onClick = onClick)
            .then(if (tag != null) Modifier.testTag(tag) else Modifier)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = FcType.Label.copy(fontSize = 14.sp), color = if (selected) Fc.Title else Fc.Body, maxLines = 1)
    }
}

@Composable
private fun TxChipRow(content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = FcSize.PanelPadding),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

@Composable
private fun TxField(label: String, value: String, singleLine: Boolean = true, onChange: (String) -> Unit) {
    val focus = LocalFocusManager.current
    Column(Modifier.fillMaxWidth().padding(horizontal = FcSize.PanelPadding)) {
        Text(label, style = FcType.Label, color = Fc.Secondary, maxLines = 1)
        Spacer(Modifier.height(4.dp))
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = singleLine,
            textStyle = TextStyle(color = Fc.Title, fontFamily = Inter, fontSize = 16.sp),
            cursorBrush = SolidColor(Fc.Accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                .background(Fc.Raised).padding(horizontal = 12.dp, vertical = 12.dp),
        )
    }
}

private fun txTime(ticks: Long): String {
    val s = ticks / 254_016_000_000L
    return "%d:%02d".format(s / 60, s % 60)
}

/**
 * Package 11: script and transcript. The Transcript tab is text-based
 * editing (tap words to select a range, extract/lift it from the timeline,
 * remove fillers/pauses, correct a word, rename a speaker, captions and
 * .txt/.srt export from the transcript the Whisper captions already made).
 * The Script tab is the lined script ported from the original: lines,
 * slates, takes linked to media and dialogue marks that cue the source.
 */
@Composable
fun ScriptPanel(ed: EditorController, close: () -> Unit, modifier: Modifier = Modifier) {
    val focus = LocalFocusManager.current
    var tab by remember { mutableStateOf(0) }
    ToolPanel("Script & transcript", close, modifier, tag = "script_panel") {
        Column(
            Modifier.fillMaxWidth().clickable(
                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                indication = null,
            ) { focus.clearFocus() },
        ) {
            TxChipRow {
                TxChip("Transcript", tab == 0, tag = "tx_tab_transcript") { tab = 0 }
                TxChip("Script", tab == 1, tag = "tx_tab_script") { tab = 1 }
            }
            Spacer(Modifier.height(8.dp))
            if (tab == 0) TranscriptTab(ed) else ScriptTab(ed)
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun TranscriptTab(ed: EditorController) {
    val focus = LocalFocusManager.current
    var tx by remember { mutableStateOf<TxInfo?>(null) }
    var from by remember { mutableStateOf<Int?>(null) }
    var to by remember { mutableStateOf<Int?>(null) }
    var query by remember { mutableStateOf("") }
    var editText by remember { mutableStateOf("") }
    var speakerName by remember { mutableStateOf("") }
    LaunchedEffect(ed.timeline?.revision, ed.playhead) { tx = ed.txTranscript() }
    val info = tx
    if (info == null || info.words.isEmpty()) {
        Text(
            "No transcript yet. Make captions first (Captions) and the words appear here for text-based editing.",
            style = FcType.BodySmall, color = Fc.Detail, modifier = txPad,
        )
        return
    }
    val selFrom = from
    val selTo = to ?: from
    TxField("Search words", query) { query = it }
    Spacer(Modifier.height(8.dp))
    // Words as tappable chips in reading order; first tap anchors, second extends.
    var lastSpeaker = ""
    for (w in info.words) {
        if (query.isNotBlank() && !w.text.contains(query, ignoreCase = true)) continue
        if (w.speaker != lastSpeaker && w.speaker.isNotEmpty()) {
            lastSpeaker = w.speaker
            Text(w.speaker, style = FcType.Label, color = Fc.Accent, modifier = txPad.padding(top = 6.dp))
        }
        val idx = w.index.toInt()
        val selected = selFrom != null && selTo != null && idx in minOf(selFrom, selTo)..maxOf(selFrom, selTo)
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .then(if (selected) Modifier.background(Fc.PillButton) else Modifier)
                .clickable(role = Role.Button) {
                    focus.clearFocus()
                    if (from == null || (to != null)) {
                        from = idx; to = null; editText = w.text
                    } else {
                        to = idx
                    }
                    ed.txSelect((from ?: idx).toUInt(), (to ?: from ?: idx).toUInt())
                }
                .testTag("tx_word_$idx")
                .padding(horizontal = FcSize.PanelPadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(txTime(w.start), style = FcType.BodySmall, color = Fc.Detail)
            Spacer(Modifier.width(6.dp))
            Text(w.text, style = FcType.Label, color = if (info.current == idx.toLong()) Fc.Accent else Fc.Title)
        }
    }
    Spacer(Modifier.height(8.dp))
    HorizontalDivider(color = Fc.Divider, thickness = 1.dp)
    Spacer(Modifier.height(8.dp))
    if (selFrom != null && selTo != null) {
        TxChipRow {
            TxChip("Extract", tag = "tx_extract") { ed.txExtract(minOf(selFrom, selTo).toUInt(), maxOf(selFrom, selTo).toUInt()); from = null; to = null }
            TxChip("Lift", tag = "tx_lift") { ed.txLift(minOf(selFrom, selTo).toUInt(), maxOf(selFrom, selTo).toUInt()); from = null; to = null }
            TxChip("Clear selection", tag = "tx_clear") { from = null; to = null }
        }
        Spacer(Modifier.height(8.dp))
        TxField("Correct selected word", editText) { editText = it }
        Spacer(Modifier.height(8.dp))
        TxChipRow {
            TxChip("Apply correction", tag = "tx_edit_word") { focus.clearFocus(); ed.txEditWord(selFrom.toUInt(), editText) }
        }
        Spacer(Modifier.height(8.dp))
    }
    TxChipRow {
        TxChip("Remove fillers", tag = "tx_fillers") { ed.txRemoveFillers() }
        TxChip("Remove pauses", tag = "tx_pauses") { ed.txRemovePauses() }
        TxChip("Make captions", tag = "tx_captions") { ed.txCreateCaptions() }
    }
    Spacer(Modifier.height(8.dp))
    TxChipRow {
        TxChip("Export .txt", tag = "tx_export_txt") { ed.txExport("txt") }
        TxChip("Export .srt", tag = "tx_export_srt") { ed.txExport("srt") }
        TxChip("Delete transcript", tag = "tx_delete") { ed.txDelete() }
    }
    if (info.speakers.isNotEmpty()) {
        Spacer(Modifier.height(8.dp))
        TxField("Rename first speaker (${info.speakers.first()}) to", speakerName) { speakerName = it }
        Spacer(Modifier.height(8.dp))
        TxChipRow {
            TxChip("Rename speaker", tag = "tx_rename_speaker") {
                focus.clearFocus()
                if (speakerName.isNotBlank()) ed.txRenameSpeaker(info.speakers.first(), speakerName)
            }
        }
    }
}

@Composable
private fun ScriptTab(ed: EditorController) {
    val focus = LocalFocusManager.current
    var scripts by remember { mutableStateOf<List<ScriptInfo>>(emptyList()) }
    var sources by remember { mutableStateOf<List<ScriptSourceInfo>>(emptyList()) }
    var current by remember { mutableStateOf<ULong?>(null) }
    var name by remember { mutableStateOf("Script") }
    var importText by remember { mutableStateOf("") }
    var lineText by remember { mutableStateOf("") }
    var selLine by remember { mutableStateOf<ULong?>(null) }
    var selSource by remember { mutableStateOf<ULong?>(null) }
    LaunchedEffect(ed.timeline?.revision) {
        scripts = ed.scripts()
        sources = ed.scriptSources()
        if (current == null) current = scripts.firstOrNull()?.item
    }
    val script = scripts.firstOrNull { it.item == current } ?: scripts.firstOrNull()
    TxField("New script name", name) { name = it }
    Spacer(Modifier.height(8.dp))
    TxField("Import text (optional, one line per row)", importText, singleLine = false) { importText = it }
    Spacer(Modifier.height(8.dp))
    TxChipRow {
        TxChip("Create script", tag = "script_create") { focus.clearFocus(); ed.scriptCreate(name, importText) }
    }
    if (scripts.size > 1) {
        Spacer(Modifier.height(8.dp))
        TxChipRow {
            for (sc in scripts) {
                TxChip(sc.name, script?.item == sc.item, tag = "script_pick_${sc.item}") { current = sc.item; selLine = null }
            }
        }
    }
    if (script == null) {
        Spacer(Modifier.height(8.dp))
        Text("No script in this project yet.", style = FcType.BodySmall, color = Fc.Detail, modifier = txPad)
        return
    }
    Spacer(Modifier.height(8.dp))
    HorizontalDivider(color = Fc.Divider, thickness = 1.dp)
    Spacer(Modifier.height(8.dp))
    Text(script.name, style = FcType.Label, color = Fc.Title, modifier = txPad)
    for (line in script.lines) {
        val selected = selLine == line.id
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .then(if (selected) Modifier.background(Fc.PillButton) else Modifier)
                .clickable(role = Role.Button) { selLine = line.id; lineText = line.text }
                .testTag("script_line_${line.id}")
                .padding(horizontal = FcSize.PanelPadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                listOf(line.scene, line.page, line.element).filter { it.isNotEmpty() }.joinToString(" · "),
                style = FcType.BodySmall, color = Fc.Detail,
            )
            Spacer(Modifier.width(6.dp))
            Text(line.text.ifEmpty { "—" }, style = FcType.Label, color = Fc.Title)
        }
    }
    Spacer(Modifier.height(8.dp))
    TxField("Line text", lineText) { lineText = it }
    Spacer(Modifier.height(8.dp))
    TxChipRow {
        TxChip("Save line", tag = "script_edit_line") {
            focus.clearFocus()
            selLine?.let { ed.scriptEditLine(script.item, it, lineText) }
        }
        TxChip("Add line after", tag = "script_insert_line") {
            focus.clearFocus()
            ed.scriptInsertLine(script.item, selLine ?: 0uL, lineText)
        }
        TxChip("Delete line", tag = "script_delete_line") {
            selLine?.let { ed.scriptDeleteLine(script.item, it) }
            selLine = null
        }
    }
    Spacer(Modifier.height(8.dp))
    Text("Takes", style = FcType.Label, color = Fc.Secondary, modifier = txPad)
    Spacer(Modifier.height(4.dp))
    if (sources.isNotEmpty()) {
        TxChipRow {
            for (src in sources) {
                TxChip(src.name, selSource == src.item, tag = "script_source_${src.item}") { selSource = src.item }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
    TxChipRow {
        TxChip("Add slate", tag = "script_add_slate") { ed.scriptAddSlate(script.item, "Setup ${script.slateIds.size + 1}") }
        TxChip("Add take on selected line", tag = "script_add_take") {
            val line = selLine
            val src = selSource ?: sources.firstOrNull()?.item
            if (line != null && src != null) {
                ed.scriptAddTake(script.item, script.slateIds.firstOrNull() ?: 0uL, src, line, line)
            }
        }
    }
    for (take in script.takes) {
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = FcSize.PanelPadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "${take.slateName} · ${take.sourceName} · ${take.marks.size} marks",
                style = FcType.Label, color = Fc.Title, modifier = Modifier.weight(1f),
            )
        }
        TxChipRow {
            TxChip("Cue", tag = "script_cue_${take.id}") { ed.scriptCueLine(script.item, take.id, take.startLine) }
            TxChip("Mark at playhead line", tag = "script_mark_${take.id}") {
                selLine?.let { ed.scriptAddMark(script.item, take.id, it, ed.playhead) }
            }
            TxChip("Delete take", tag = "script_delete_take_${take.id}") { ed.scriptDeleteTake(script.item, take.id) }
        }
        for (mark in take.marks) {
            TxChipRow {
                TxChip("Cue mark ${txTime(mark.sourceTime)}", tag = "script_cue_mark_${mark.id}") {
                    ed.scriptCueMark(script.item, take.id, mark.id)
                }
                TxChip("Delete mark", tag = "script_delete_mark_${mark.id}") {
                    ed.scriptDeleteMark(script.item, take.id, mark.id)
                }
            }
        }
    }
    if (script.slateIds.isNotEmpty()) {
        Spacer(Modifier.height(8.dp))
        TxChipRow {
            TxChip("Delete last slate", tag = "script_delete_slate") {
                script.slateIds.lastOrNull()?.let { ed.scriptDeleteSlate(script.item, it) }
            }
        }
    }
}
