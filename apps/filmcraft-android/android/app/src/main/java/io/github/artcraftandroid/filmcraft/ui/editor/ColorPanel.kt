package io.github.artcraftandroid.filmcraft.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.filmcraft.core.ClipInfo
import io.github.artcraftandroid.filmcraft.core.FxInstanceInfo
import io.github.artcraftandroid.filmcraft.core.FxParamInfo
import io.github.artcraftandroid.filmcraft.core.LutInfo
import io.github.artcraftandroid.filmcraft.core.ScopeInfo
import io.github.artcraftandroid.filmcraft.core.ScopeTraceInfo
import io.github.artcraftandroid.filmcraft.ui.Fc
import io.github.artcraftandroid.filmcraft.ui.FcSize
import io.github.artcraftandroid.filmcraft.ui.FcSlider
import io.github.artcraftandroid.filmcraft.ui.FcType
import io.github.artcraftandroid.filmcraft.ui.SliderRow
import io.github.artcraftandroid.filmcraft.ui.ToolPanel
import kotlin.math.hypot
import kotlin.math.roundToInt

private data class Section(val group: String, val id: String, val switchParam: String)

private val SECTIONS = listOf(
    Section("Basic Correction", "basic", "basic_on"),
    Section("Creative", "creative", "creative_on"),
    Section("Curves", "curves", "curves_on"),
    Section("Color Wheels & Match", "wheels", "wheels_on"),
    Section("HSL Secondary", "hsl", "hsl_on"),
    Section("Vignette", "vignette", "vignette_on"),
)

/**
 * Package 4: Lumetri Color on the selected clip — basic, creative, curves,
 * wheels, HSL secondary and vignette, plus scopes of the graded frame.
 * Opening the panel applies Lumetri when the clip has none, as desktop does.
 */
@Composable
fun ColorPanel(ed: EditorController, c: ClipInfo, close: () -> Unit, modifier: Modifier = Modifier) {
    val focus = LocalFocusManager.current
    var lumetri by remember(c.id) { mutableStateOf<FxInstanceInfo?>(null) }
    var scopes by remember(c.id) { mutableStateOf<ScopeInfo?>(null) }
    var scopeKind by remember { mutableStateOf("waveform") }
    var scopeZoom by remember { mutableStateOf(1f) }
    var scopePan by remember { mutableStateOf(Offset.Zero) }
    var luts by remember(c.id) { mutableStateOf<List<LutInfo>>(emptyList()) }
    var openSection by remember(c.id) { mutableStateOf("Basic Correction") }
    LaunchedEffect(c.id) { ed.lumetriEnsure() }
    LaunchedEffect(c.id, ed.timeline?.revision, ed.playhead) {
        lumetri = ed.clipEffects(c.id).firstOrNull { it.effect == "lumetri" }
        scopes = ed.scopes()
        luts = ed.lutList()
    }
    ToolPanel("Color — Lumetri", close, modifier, tag = "color_panel") {
        Column(
            Modifier.fillMaxWidth().clickable(
                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                indication = null,
            ) { focus.clearFocus() },
        ) {
            // Scopes of the graded frame at the playhead.
            FxChipRow {
                for (kind in listOf("waveform", "parade", "histogram", "vectorscope")) {
                    FxChip(kind.replaceFirstChar { it.uppercase() }, scopeKind == kind, tag = "scope_$kind") {
                        scopeKind = kind
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            ScopeCanvas(scopeKind, scopes, scopeZoom, scopePan) { zoomChange, panChange ->
                scopeZoom = (scopeZoom * zoomChange).coerceIn(1f, 8f)
                scopePan = if (scopeZoom <= 1f) Offset.Zero else scopePan + panChange
            }
            Spacer(Modifier.height(4.dp))
            FxChipRow {
                FxChip("Zoom −", false, tag = "scope_zoom_out") {
                    scopeZoom = (scopeZoom / 1.5f).coerceIn(1f, 8f)
                    if (scopeZoom <= 1f) scopePan = Offset.Zero
                }
                FxChip("${(scopeZoom * 100).roundToInt()}%", scopeZoom > 1f, tag = "scope_zoom_label") {}
                FxChip("Zoom +", false, tag = "scope_zoom_in") {
                    scopeZoom = (scopeZoom * 1.5f).coerceIn(1f, 8f)
                }
                FxChip("Reset zoom", scopeZoom == 1f && scopePan == Offset.Zero, tag = "scope_zoom_reset") {
                    scopeZoom = 1f; scopePan = Offset.Zero
                }
            }
            Text("Pinch the scope to zoom, drag to pan.", style = FcType.BodySmall, color = Fc.Detail, modifier = fxPad)
            Spacer(Modifier.height(12.dp))
            HorizontalDivider(color = Fc.Divider, thickness = 1.dp)
            Spacer(Modifier.height(8.dp))
            val inst = lumetri
            if (inst == null) {
                Text("Applying Lumetri Color…", style = FcType.BodySmall, color = Fc.Detail, modifier = fxPad)
            } else {
                for (section in SECTIONS) {
                    val params = inst.params.filter { it.group == section.group && it.id != section.switchParam }
                    val on = inst.params.firstOrNull { it.id == section.switchParam }?.value?.let { it >= 0.5 } ?: true
                    val open = openSection == section.group
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .clickable(role = Role.Button) { openSection = if (open) "" else section.group }
                            .testTag("color_section_${section.id}")
                            .padding(horizontal = FcSize.PanelPadding),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            (if (open) "▾ " else "▸ ") + section.group,
                            style = FcType.Label,
                            color = if (on) Fc.Title else Fc.Disabled,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                        )
                        FxChip(if (on) "On" else "Off", on, tag = "color_section_on_${section.id}") {
                            ed.lumetriSection(section.id, !on)
                        }
                    }
                    if (open) {
                        for (p in params) {
                            if (p.id == "input_lut" || p.id == "look_lut") {
                                LutSlotEditor(ed, p, luts)
                            } else {
                                ParamRow(ed, c, inst, p)
                            }
                        }
                        FxChipRow {
                            FxChip("Reset ${section.group}", false, tag = "color_reset_${section.id}") {
                                ed.lumetriResetSection(section.group)
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                }
                Spacer(Modifier.height(8.dp))
                FxChipRow {
                    FxChip("Remove Lumetri", false, tag = "color_remove") { ed.fxRemove(inst.index) }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

// ---- scopes ----

private fun traceColor(name: String): Color = when (name.uppercase()) {
    "R" -> Color(0xFFFF5555)
    "G" -> Color(0xFF55FF88)
    "B" -> Color(0xFF5588FF)
    "Y" -> Color(0xFFCCCCCC)
    else -> Color(0xFFAAAAAA)
}

@Composable
private fun ScopeCanvas(
    kind: String,
    scopes: ScopeInfo?,
    zoom: Float,
    pan: Offset,
    onTransform: (Float, Offset) -> Unit,
) {
    Box(
        Modifier.fillMaxWidth().padding(horizontal = FcSize.PanelPadding).height(180.dp)
            .clip(RoundedCornerShape(8.dp)).background(Color(0xFF111111))
            .testTag("scope_canvas_$kind")
            .pointerInput(kind) {
                detectTransformGestures { _, panChange, zoomChange, _ -> onTransform(zoomChange, panChange) }
            },
    ) {
        if (scopes == null) {
            Text("Reading scopes…", style = FcType.BodySmall, color = Fc.Detail, modifier = Modifier.align(Alignment.Center))
            return@Box
        }
        Canvas(Modifier.fillMaxWidth().height(180.dp)) {
          clipRect {
            // Zoom/pan transform the rendering of the engine's aggregated
            // scope data; they do not invent finer samples than it sent.
            fun zx(x: Float) = size.width / 2 + (x - size.width / 2) * zoom + pan.x
            fun zyPct(pct: Float) = size.height / 2 - (pct - 50f) / 100f * size.height * zoom + pan.y
            // Grid: 0 / 50 / 100 percent lines (or the vectorscope circle).
            if (kind == "vectorscope") {
                val center = Offset(size.width / 2 + pan.x, size.height / 2 + pan.y)
                val radius = (minOf(size.width, size.height) / 2 - 8f) * zoom
                drawCircle(Color(0xFF333333), radius = radius, center = center, style = Stroke(1f))
                drawCircle(Color(0xFF2A2A2A), radius = radius / 2, center = center, style = Stroke(1f))
                drawLine(Color(0xFF333333), Offset(center.x - radius, center.y), Offset(center.x + radius, center.y), 1f)
                drawLine(Color(0xFF333333), Offset(center.x, center.y - radius), Offset(center.x, center.y + radius), 1f)
                for (pt in scopes.vectorPoints) {
                    if (pt.size < 3) continue
                    // cb/cr percent: 50 = nominal full scale; cr up.
                    val x = center.x + (pt[0] / 50.0).toFloat() * radius
                    val y = center.y - (pt[1] / 50.0).toFloat() * radius
                    val alpha = (0.25 + pt[2] * 8).coerceIn(0.25, 1.0).toFloat()
                    drawCircle(Color(0xFF7DFF9A).copy(alpha = alpha), radius = 2.5f, center = Offset(x, y))
                }
                if (scopes.vectorMean.size >= 2) {
                    val x = center.x + (scopes.vectorMean[0] / 50.0).toFloat() * radius
                    val y = center.y - (scopes.vectorMean[1] / 50.0).toFloat() * radius
                    drawCircle(Color.White, radius = 4f, center = Offset(x, y))
                }
                return@clipRect
            }
            for (pct in listOf(0f, 25f, 50f, 75f, 100f)) {
                val y = zyPct(pct)
                drawLine(Color(0xFF333333), Offset(0f, y), Offset(size.width, y), 1f)
            }
            when (kind) {
                "histogram" -> {
                    val series = listOf(
                        scopes.histR to Color(0xFFFF5555),
                        scopes.histG to Color(0xFF55FF88),
                        scopes.histB to Color(0xFF5588FF),
                        scopes.histY to Color(0xFFCCCCCC),
                    )
                    val peak = (series.map { (bins, _) -> bins.maxOrNull() ?: 0u }.maxOrNull() ?: 1u).coerceAtLeast(1u)
                    for ((bins, color) in series) {
                        if (bins.isEmpty()) continue
                        val path = Path()
                        bins.forEachIndexed { i, v ->
                            val x = zx(i.toFloat() / (bins.size - 1).coerceAtLeast(1) * size.width)
                            val y = size.height + pan.y - (v.toFloat() / peak.toFloat()) * (size.height - 6f) * zoom
                            if (i == 0) path.moveTo(x, size.height + pan.y) else path.lineTo(x, y)
                            if (i == 0) path.lineTo(x, y)
                        }
                        path.lineTo(zx(size.width), size.height + pan.y)
                        path.close()
                        drawPath(path, color.copy(alpha = 0.35f))
                        drawPath(path, color.copy(alpha = 0.8f), style = Stroke(1.5f))
                    }
                }
                else -> {
                    val traces: List<ScopeTraceInfo> = if (kind == "parade") scopes.parade else scopes.waveform
                    val lanes = if (kind == "parade") traces.size.coerceAtLeast(1) else 1
                    traces.forEachIndexed { lane, trace ->
                        val laneW = size.width / lanes
                        val x0 = if (kind == "parade") lane * laneW else 0f
                        val color = traceColor(trace.name)
                        val n = trace.columns.size.coerceAtLeast(1)
                        trace.columns.forEachIndexed { i, col ->
                            if (col.size < 3) return@forEachIndexed
                            val x = zx(x0 + (i + 0.5f) / n * laneW)
                            val yMax = zyPct((col[1]).toFloat().coerceIn(0f, 110f))
                            val yMin = zyPct((col[0]).toFloat().coerceIn(-10f, 100f))
                            drawLine(color.copy(alpha = 0.45f), Offset(x, yMin), Offset(x, yMax), (laneW / n * zoom).coerceAtLeast(1f))
                            val yMean = zyPct((col[2]).toFloat().coerceIn(0f, 100f))
                            drawCircle(color, radius = 1.6f, center = Offset(x, yMean))
                        }
                    }
                }
            }
          }
        }
    }
}

/** Input/Look LUT slot: import .cube via SAF, pick library/builtin, clear. */
@Composable
private fun LutSlotEditor(ed: EditorController, p: FxParamInfo, luts: List<LutInfo>) {
    val slot = if (p.id == "input_lut") "input" else "look"
    val current = p.text
    val currentName = luts.firstOrNull { it.reference == current }?.name
        ?: if (current.isEmpty()) "None" else current
    Text("${p.label}: $currentName", style = FcType.Label, color = Fc.Secondary, modifier = fxPad)
    Spacer(Modifier.height(4.dp))
    FxChipRow {
        FxChip("Import .cube…", false, tag = "lut_import_$slot") { ed.importLut(slot) }
        FxChip("None", current.isEmpty(), tag = "lut_none_$slot") { ed.lumetriSetLut(slot, "") }
    }
    val offered = luts.filter { !it.builtin || slot == "look" || it.input }
    if (offered.isNotEmpty()) {
        FxChipRow {
            for (lut in offered) {
                FxChip(
                    (if (lut.builtin) "" else "★ ") + lut.name,
                    current == lut.reference,
                    tag = "lut_pick_${slot}_${lut.reference}",
                ) { ed.lumetriSetLut(slot, lut.reference) }
            }
        }
    }
}

// ---- color / curve / wheel parameter editors (also serve Package 5 FX) ----

private val PALETTE = listOf(
    0xFF000000, 0xFF404040, 0xFF808080, 0xFFC0C0C0, 0xFFFFFFFF,
    0xFFFF0000, 0xFFFF8000, 0xFFFFFF00, 0xFF00C000, 0xFF00C0C0,
    0xFF0040FF, 0xFF8000FF, 0xFFFF00FF, 0xFFFF8080, 0xFF804000,
)

@Composable
internal fun ColorParamEditor(ed: EditorController, inst: FxInstanceInfo, p: FxParamInfo) {
    val rgba = if (p.color.size >= 4) p.color else listOf(0.0, 0.0, 0.0, 1.0)
    var r by remember(inst.index, p.id, rgba) { mutableStateOf(rgba[0]) }
    var g by remember(inst.index, p.id, rgba) { mutableStateOf(rgba[1]) }
    var b by remember(inst.index, p.id, rgba) { mutableStateOf(rgba[2]) }
    fun send(merge: Boolean) =
        ed.fxSetParamPoints(inst.index, p.id, "color", listOf(listOf(r, g, b, rgba[3])), merge)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = FcSize.PanelPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier.size(48.dp).clip(RoundedCornerShape(10.dp))
                .background(Color(r.toFloat(), g.toFloat(), b.toFloat()))
                .border(1.dp, Fc.Divider, RoundedCornerShape(10.dp))
                .testTag("color_swatch_${inst.index}_${p.id}"),
        )
        Text(p.label, style = FcType.Label, color = Fc.Secondary)
    }
    Spacer(Modifier.height(4.dp))
    FxChipRow {
        for (hex in PALETTE) {
            val col = Color(hex)
            Box(
                Modifier.size(48.dp).clip(CircleShape).background(col)
                    .border(1.dp, Fc.Divider, CircleShape)
                    .clickable(role = Role.Button) {
                        r = col.red.toDouble(); g = col.green.toDouble(); b = col.blue.toDouble()
                        send(false)
                    }
                    .testTag("color_palette_${inst.index}_${p.id}_$hex"),
            )
        }
    }
    for ((label, get, set) in listOf<Triple<String, () -> Double, (Double) -> Unit>>(
        Triple("Red", { r }, { r = it }),
        Triple("Green", { g }, { g = it }),
        Triple("Blue", { b }, { b = it }),
    )) {
        SliderRow("${p.label} $label", "${(get() * 255).roundToInt()}") {
            FcSlider(
                fraction = get().toFloat(),
                onChange = { set(it.toDouble()) },
                onDone = { send(true) },
                description = "${p.label} $label",
                tag = "color_rgb_${inst.index}_${p.id}_$label",
            )
        }
    }
}

@Composable
internal fun CurveParamEditor(ed: EditorController, inst: FxInstanceInfo, p: FxParamInfo) {
    val neutral = if (p.hue) listOf(listOf(0.0, 0.5), listOf(1.0, 0.5)) else listOf(listOf(0.0, 0.0), listOf(1.0, 1.0))
    var points by remember(inst.index, p.id, p.points) {
        mutableStateOf(if (p.points.isEmpty()) neutral else p.points.map { listOf(it[0], it[1]) }.sortedBy { it[0] })
    }
    fun send(merge: Boolean) =
        ed.fxSetParamPoints(inst.index, p.id, "curve", points.sortedBy { it[0] }, merge)
    Text(p.label, style = FcType.Label, color = Fc.Secondary, modifier = fxPad)
    Spacer(Modifier.height(4.dp))
    Box(
        Modifier.fillMaxWidth().padding(horizontal = FcSize.PanelPadding).height(180.dp)
            .clip(RoundedCornerShape(8.dp)).background(Color(0xFF1A1A1A))
            .testTag("curve_${inst.index}_${p.id}")
            .pointerInput(inst.index, p.id) {
                detectTapGestures { offset ->
                    val x = (offset.x / size.width).toDouble().coerceIn(0.0, 1.0)
                    val y = (1.0 - offset.y / size.height).toDouble().coerceIn(0.0, 1.0)
                    val near = points.indices.minByOrNull { hypot(points[it][0] - x, points[it][1] - y) }
                    points = if (near != null && hypot(points[near][0] - x, points[near][1] - y) < 0.08) {
                        points.mapIndexed { i, pt -> if (i == near) listOf(x, y) else pt }
                    } else {
                        (points + listOf(listOf(x, y))).sortedBy { it[0] }
                    }
                    send(false)
                }
            }
            .pointerInput(inst.index, p.id, "drag") {
                detectDragGestures(
                    onDragEnd = { send(true) },
                ) { change, _ ->
                    change.consume()
                    val x = (change.position.x / size.width).toDouble().coerceIn(0.0, 1.0)
                    val y = (1.0 - change.position.y / size.height).toDouble().coerceIn(0.0, 1.0)
                    val near = points.indices.minByOrNull { hypot(points[it][0] - x, points[it][1] - y) } ?: return@detectDragGestures
                    points = points.mapIndexed { i, pt -> if (i == near) listOf(x, y) else pt }
                }
            },
    ) {
        Canvas(Modifier.fillMaxWidth().height(180.dp)) {
            for (i in 1..3) {
                val fx = size.width * i / 4
                val fy = size.height * i / 4
                drawLine(Color(0xFF333333), Offset(fx, 0f), Offset(fx, size.height), 1f)
                drawLine(Color(0xFF333333), Offset(0f, fy), Offset(size.width, fy), 1f)
            }
            if (p.hue) {
                // Rainbow baseline: hue across x, neutral at y = 0.5.
                val hues = listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red)
                drawRect(
                    Brush.horizontalGradient(hues),
                    topLeft = Offset(0f, size.height - 10f),
                    size = androidx.compose.ui.geometry.Size(size.width, 10f),
                )
                drawLine(Color(0xFF555555), Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 1f)
            } else {
                drawLine(Color(0xFF444444), Offset(0f, size.height), Offset(size.width, 0f), 1f)
            }
            val sorted = points.sortedBy { it[0] }
            val path = Path()
            sorted.forEachIndexed { i, pt ->
                val o = Offset(pt[0].toFloat() * size.width, (1f - pt[1].toFloat()) * size.height)
                if (i == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y)
            }
            drawPath(path, Fc.AccentLight, style = Stroke(2.5f))
            for (pt in sorted) {
                drawCircle(
                    Color.White, radius = 7f,
                    center = Offset(pt[0].toFloat() * size.width, (1f - pt[1].toFloat()) * size.height),
                )
            }
        }
    }
    Spacer(Modifier.height(4.dp))
    FxChipRow {
        FxChip("Reset curve", false, tag = "curve_reset_${inst.index}_${p.id}") {
            points = neutral
            send(false)
        }
        FxChip("Remove point", points.size > 2, tag = "curve_remove_${inst.index}_${p.id}") {
            if (points.size > 2) {
                // Drop the interior point farthest from the neutral line.
                val sorted = points.sortedBy { it[0] }
                val drop = (1 until sorted.size - 1).maxByOrNull { i ->
                    val base = if (p.hue) 0.5 else sorted[i][0]
                    kotlin.math.abs(sorted[i][1] - base)
                }
                if (drop != null) {
                    points = sorted.filterIndexed { i, _ -> i != drop }
                    send(false)
                }
            }
        }
    }
}

@Composable
internal fun WheelParamEditor(ed: EditorController, inst: FxInstanceInfo, p: FxParamInfo) {
    val start = p.points.firstOrNull() ?: listOf(0.0, 0.0)
    var x by remember(inst.index, p.id, p.points) { mutableStateOf(start.getOrElse(0) { 0.0 }) }
    var y by remember(inst.index, p.id, p.points) { mutableStateOf(start.getOrElse(1) { 0.0 }) }
    fun send(merge: Boolean) =
        ed.fxSetParamPoints(inst.index, p.id, "wheel", listOf(listOf(x, y)), merge)
    fun setFrom(offset: Offset, w: Int, h: Int) {
        val radius = minOf(w, h) / 2.0
        var dx = (offset.x - w / 2.0) / radius
        var dy = -(offset.y - h / 2.0) / radius // engine y up: green at top
        val len = hypot(dx, dy)
        if (len > 1.0) {
            dx /= len; dy /= len
        }
        x = dx; y = dy
    }
    Text("${p.label} wheel", style = FcType.Label, color = Fc.Secondary, modifier = fxPad)
    Spacer(Modifier.height(4.dp))
    Box(
        Modifier.fillMaxWidth().padding(horizontal = FcSize.PanelPadding).height(200.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(200.dp).clip(CircleShape)
                .background(
                    Brush.sweepGradient(
                        listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red),
                    ),
                )
                .border(1.dp, Fc.Divider, CircleShape)
                .testTag("wheel_${inst.index}_${p.id}")
                .pointerInput(inst.index, p.id) {
                    detectTapGestures { offset ->
                        setFrom(offset, size.width, size.height)
                        send(false)
                    }
                }
                .pointerInput(inst.index, p.id, "drag") {
                    detectDragGestures(onDragEnd = { send(true) }) { change, _ ->
                        change.consume()
                        setFrom(change.position, size.width, size.height)
                    }
                },
        ) {
            Canvas(Modifier.size(200.dp)) {
                val center = Offset(size.width / 2, size.height / 2)
                val radius = size.width / 2
                drawCircle(Color.White.copy(alpha = 0.85f), radius = radius * 0.55f, center = center)
                drawLine(Color(0xFF888888), Offset(center.x - radius, center.y), Offset(center.x + radius, center.y), 1f)
                drawLine(Color(0xFF888888), Offset(center.x, center.y - radius), Offset(center.x, center.y + radius), 1f)
                val dot = Offset(center.x + x.toFloat() * radius, center.y - y.toFloat() * radius)
                drawCircle(Color.White, radius = 10f, center = dot)
                drawCircle(Color.Black, radius = 10f, center = dot, style = Stroke(2f))
            }
        }
    }
    Spacer(Modifier.height(4.dp))
    FxChipRow {
        FxChip("Center wheel", x == 0.0 && y == 0.0, tag = "wheel_reset_${inst.index}_${p.id}") {
            x = 0.0; y = 0.0
            send(false)
        }
    }
}
