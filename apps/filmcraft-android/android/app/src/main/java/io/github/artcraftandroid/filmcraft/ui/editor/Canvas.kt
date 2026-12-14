package io.github.artcraftandroid.filmcraft.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.artcraftandroid.filmcraft.ui.Fc
import io.github.artcraftandroid.filmcraft.ui.FcIconButton
import io.github.artcraftandroid.filmcraft.ui.FcType
import io.github.artcraftandroid.filmcraft.ui.LucideIcons
import io.github.artcraftandroid.filmcraft.ui.SelectChip
import io.github.artcraftandroid.filmcraft.ui.ToggleChip
import io.github.artcraftandroid.filmcraft.ui.glyph

/**
 * Package 13 — Canvas Android: the original's two monitors re-expressed
 * for one phone preview. The bar sits in the dead black space above the
 * picture (Program | Source on the left, Vista | Clipe and the settings
 * gear on the right); settings and the Source clip picker are sheets
 * that rise from the bottom and disappear, leaving the picture clean.
 */

@Composable
fun CanvasBar(ed: EditorController) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.clip(RoundedCornerShape(12.dp)).background(Color.Black.copy(alpha = 0.55f)).padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            CanvasChip("Program", ed.canvasFace == CanvasFace.Program, "canvas_program") { ed.switchCanvasFace(CanvasFace.Program) }
            CanvasChip("Source", ed.canvasFace == CanvasFace.Source, "canvas_source") { ed.switchCanvasFace(CanvasFace.Source) }
        }
        Spacer(Modifier.weight(1f))
        Row(
            Modifier.clip(RoundedCornerShape(12.dp)).background(Color.Black.copy(alpha = 0.55f)).padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CanvasChip("Vista", ed.canvasMode == CanvasGestureMode.View, "canvas_mode_view") { ed.canvasMode = CanvasGestureMode.View }
            CanvasChip("Clipe", ed.canvasMode == CanvasGestureMode.Clip, "canvas_mode_clip") { ed.canvasMode = CanvasGestureMode.Clip }
            FcIconButton(
                LucideIcons.Settings.glyph(),
                "Canvas settings",
                { ed.canvasSettingsOpen = !ed.canvasSettingsOpen },
                size = 36.dp,
                iconSize = 20.dp,
                modifier = Modifier.testTag("canvas_settings_button"),
            )
        }
    }
}

@Composable
private fun CanvasChip(label: String, selected: Boolean, tag: String, onClick: () -> Unit) {
    Box(
        Modifier
            .height(32.dp)
            .clip(RoundedCornerShape(9.dp))
            .then(if (selected) Modifier.background(Fc.PillButton) else Modifier)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 12.dp)
            .testTag(tag)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = FcType.Label, color = if (selected) Fc.Title else Fc.Secondary)
    }
}

/** Settings sheet: safe margins, rulers/guides, transparency grid, playback quality. */
@Composable
fun CanvasSettingsSheet(ed: EditorController) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
            .background(Fc.Panel)
            .border(0.5.dp, Fc.Hairline, RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag("canvas_settings_sheet"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Canvas", style = FcType.PanelTitle, color = Fc.Title)
            Spacer(Modifier.weight(1f))
            Text(
                "Close",
                style = FcType.Label,
                color = Fc.AccentLight,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(role = Role.Button) { ed.canvasSettingsOpen = false }
                    .padding(horizontal = 10.dp, vertical = 6.dp)
                    .testTag("canvas_settings_close"),
            )
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ToggleChip("Safe Margins", ed.safeMargins) { ed.safeMargins = !ed.safeMargins }
            ToggleChip("Rulers/Guides", ed.rulersGuides) { ed.rulersGuides = !ed.rulersGuides }
            ToggleChip("Transparency Grid", ed.transparencyGrid) { ed.transparencyGrid = !ed.transparencyGrid }
        }
        Text("Playback quality", style = FcType.Label, color = Fc.Secondary)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SelectChip("Full", ed.canvasQuality == 1f, { ed.canvasQualityChanged(1f) }, tag = "canvas_quality_full")
            SelectChip("1/2", ed.canvasQuality == 0.5f, { ed.canvasQualityChanged(0.5f) }, tag = "canvas_quality_half")
            SelectChip("1/4", ed.canvasQuality == 0.25f, { ed.canvasQualityChanged(0.25f) }, tag = "canvas_quality_quarter")
            if (ed.viewZoom != 1f || ed.viewPanX != 0f || ed.viewPanY != 0f) {
                SelectChip("Fit view", false, { ed.resetView() }, tag = "canvas_fit_view")
            }
        }
    }
}

/** Pick the raw clip the Source face shows (the Project/bin items). */
@Composable
fun CanvasSourcePicker(ed: EditorController) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
            .background(Fc.Panel)
            .border(0.5.dp, Fc.Hairline, RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag("canvas_source_picker"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Source clip", style = FcType.PanelTitle, color = Fc.Title)
            Spacer(Modifier.weight(1f))
            Text(
                "Close",
                style = FcType.Label,
                color = Fc.AccentLight,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(role = Role.Button) { ed.canvasSourcePickerOpen = false }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
        if (ed.canvasItems.isEmpty()) {
            Text("No clips in the project yet. Import media first.", style = FcType.Body, color = Fc.Secondary)
        }
        Column(Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState())) {
            for (item in ed.canvasItems) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(role = Role.Button) { ed.openSource(item.id) }
                        .padding(horizontal = 10.dp, vertical = 12.dp)
                        .testTag("canvas_source_item_${item.id}"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(item.name, style = FcType.Body, color = Fc.Title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            "${item.kind} · ${TimelineMath.seconds1(item.duration)}",
                            style = FcType.Label,
                            color = Fc.Secondary,
                        )
                    }
                    if (ed.sourceInfo?.item == item.id) Text("✓", style = FcType.Body, color = Fc.AccentLight)
                }
            }
        }
    }
}

/** Checkerboard behind transparent pixels (the frame keeps its alpha). */
@Composable
fun TransparencyGrid(modifier: Modifier) {
    Canvas(modifier) {
        val cell = 16.dp.toPx()
        val light = Color(0xFF3A3A3A)
        val dark = Color(0xFF242424)
        var y = 0f
        var row = 0
        while (y < size.height) {
            var x = 0f
            var col = 0
            while (x < size.width) {
                drawRect(if ((row + col) % 2 == 0) light else dark, Offset(x, y), Size(cell, cell))
                x += cell
                col++
            }
            y += cell
            row++
        }
    }
}

/** Safe margins (action 5 %, title 10 %) with centre cross, as the original draws. */
@Composable
fun SafeMarginsOverlay(modifier: Modifier) {
    Canvas(modifier) {
        val line = Color.White.copy(alpha = 0.55f)
        val w = 1.dp.toPx()
        for (f in floatArrayOf(0.05f, 0.10f)) {
            drawRect(
                line,
                Offset(size.width * f, size.height * f),
                Size(size.width * (1 - 2 * f), size.height * (1 - 2 * f)),
                style = Stroke(w),
            )
        }
        drawLine(line, Offset(size.width / 2, size.height * 0.42f), Offset(size.width / 2, size.height * 0.58f), w)
        drawLine(line, Offset(size.width * 0.42f, size.height / 2), Offset(size.width * 0.58f, size.height / 2), w)
    }
}

/** Rulers along the top/left edges plus centre and thirds guides. */
@Composable
fun RulersGuidesOverlay(modifier: Modifier) {
    Canvas(modifier) {
        val guide = Color(0xFF5681FF).copy(alpha = 0.65f)
        val tick = Color.White.copy(alpha = 0.5f)
        val w = 1.dp.toPx()
        for (f in floatArrayOf(1f / 3, 0.5f, 2f / 3)) {
            drawLine(guide, Offset(size.width * f, 0f), Offset(size.width * f, size.height), w)
            drawLine(guide, Offset(0f, size.height * f), Offset(size.width, size.height * f), w)
        }
        val steps = 20
        for (i in 0..steps) {
            val x = size.width * i / steps
            val len = if (i % 5 == 0) 12.dp.toPx() else 6.dp.toPx()
            drawLine(tick, Offset(x, 0f), Offset(x, len), w)
            val y = size.height * i / steps
            drawLine(tick, Offset(0f, y), Offset(len, y), w)
        }
    }
}

/** mm:ss:ff for the transport's left corner. */
fun canvasTimecode(ticks: Long, rateNum: Long, rateDen: Long): String {
    val frames = TimelineMath.frames(ticks.coerceAtLeast(0), rateNum, rateDen)
    val fps = (rateNum.toDouble() / rateDen.coerceAtLeast(1)).toLong().coerceAtLeast(1)
    val ff = frames % fps
    val totalSec = frames / fps
    return "%d:%02d:%02d".format(totalSec / 60, totalSec % 60, ff)
}
