package io.github.artcraftandroid.filmcraft.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.filmcraft.core.GfxFontInfo
import io.github.artcraftandroid.filmcraft.core.GfxLayerInfo
import io.github.artcraftandroid.filmcraft.core.GfxParamInfo
import io.github.artcraftandroid.filmcraft.core.GfxTemplateInfo
import io.github.artcraftandroid.filmcraft.ui.Fc
import io.github.artcraftandroid.filmcraft.ui.FcSize
import io.github.artcraftandroid.filmcraft.ui.FcSlider
import io.github.artcraftandroid.filmcraft.ui.FcType
import io.github.artcraftandroid.filmcraft.ui.Inter
import io.github.artcraftandroid.filmcraft.ui.SliderRow
import io.github.artcraftandroid.filmcraft.ui.ToolPanel
import kotlin.math.roundToInt

private val gfxPad = Modifier.padding(horizontal = FcSize.PanelPadding)

/** A 48dp chip: the package touch target. */
@Composable
private fun GfxChip(label: String, selected: Boolean, tag: String? = null, onClick: () -> Unit) {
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
private fun GfxChipRow(content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = FcSize.PanelPadding),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

@Composable
private fun GfxField(
    label: String,
    value: String,
    numeric: Boolean,
    singleLine: Boolean = true,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val focus = LocalFocusManager.current
    Column(modifier) {
        Text(label, style = FcType.Label, color = Fc.Secondary, maxLines = 1)
        Spacer(Modifier.height(4.dp))
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = singleLine,
            textStyle = TextStyle(color = Fc.Title, fontFamily = Inter, fontSize = 16.sp),
            cursorBrush = SolidColor(Fc.Accent),
            keyboardOptions = KeyboardOptions(
                imeAction = ImeAction.Done,
                keyboardType = if (numeric) KeyboardType.Decimal else KeyboardType.Text,
            ),
            keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                .background(Fc.Raised).padding(horizontal = 12.dp, vertical = 12.dp),
        )
    }
}

private fun gfmt(v: Double): String =
    if (v == v.roundToInt().toDouble()) v.roundToInt().toString() else "%.2f".format(v)

/**
 * Package 9: graphic clips with text/shape/pen layers. Add layers to the
 * selected graphic clip (or start a new graphic clip), edit the selected
 * layer's text, font, appearance and transform with keyframes, and place
 * the engine's built-in graphics templates. All engine commands.
 */
@Composable
fun GraphicsPanel(ed: EditorController, close: () -> Unit, modifier: Modifier = Modifier) {
    val focus = LocalFocusManager.current
    val clip = ed.selectedClip
    var layers by remember { mutableStateOf<List<GfxLayerInfo>>(emptyList()) }
    var canvas by remember { mutableStateOf(listOf(1920u, 1080u)) }
    var selected by remember { mutableStateOf<Int?>(null) }
    var showPen by remember { mutableStateOf(false) }
    var showTemplates by remember { mutableStateOf(false) }
    var templates by remember { mutableStateOf<List<GfxTemplateInfo>>(emptyList()) }
    LaunchedEffect(clip?.id, ed.timeline?.revision, ed.playhead) {
        canvas = ed.gfxCanvas()
        layers = clip?.let { ed.gfxLayers(it.id) } ?: emptyList()
        if (selected == null || selected!! >= layers.size) selected = layers.lastIndex.takeIf { it >= 0 }
    }
    LaunchedEffect(showTemplates) {
        if (showTemplates && templates.isEmpty()) templates = ed.gfxTemplates()
    }
    val graphicClip = if (layers.isNotEmpty()) clip else null
    ToolPanel("Graphics — text & shapes", close, modifier, tag = "graphics_panel") {
        // Tapping the panel background returns focus from any text field and
        // closes the keyboard; fields consume their own taps.
        Column(
            Modifier.fillMaxWidth().clickable(
                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                indication = null,
            ) { focus.clearFocus() },
        ) {
            Text(
                if (graphicClip != null) "Layers on this graphic clip" else "Add a layer (starts a graphic clip at the playhead)",
                style = FcType.Label, color = Fc.Secondary, modifier = gfxPad,
            )
            Spacer(Modifier.height(8.dp))
            GfxChipRow {
                GfxChip("+ Text", false, tag = "gfx_add_text") { focus.clearFocus(); ed.gfxNewText(graphicClip?.id) }
                GfxChip("+ Vertical text", false, tag = "gfx_add_vtext") { focus.clearFocus(); ed.gfxNewText(graphicClip?.id, vertical = true) }
                GfxChip("+ Rectangle", false, tag = "gfx_add_rect") { ed.gfxNewShape(graphicClip?.id, "rectangle") }
                GfxChip("+ Ellipse", false, tag = "gfx_add_ellipse") { ed.gfxNewShape(graphicClip?.id, "ellipse") }
                GfxChip("+ Polygon", false, tag = "gfx_add_polygon") { ed.gfxNewShape(graphicClip?.id, "polygon") }
                GfxChip("Pen", showPen, tag = "gfx_pen_toggle") { showPen = !showPen }
                GfxChip("Templates", showTemplates, tag = "gfx_templates_toggle") { showTemplates = !showTemplates }
            }
            if (showPen) {
                Spacer(Modifier.height(8.dp))
                PenPad(ed, graphicClip?.id, canvas) { showPen = false }
            }
            if (showTemplates) {
                Spacer(Modifier.height(8.dp))
                if (templates.isEmpty()) {
                    Text("Loading templates…", style = FcType.BodySmall, color = Fc.Detail, modifier = gfxPad)
                }
                for (t in templates) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .clickable(role = Role.Button) { focus.clearFocus(); ed.gfxApplyTemplate(t.id) }
                            .testTag("gfx_template_${t.id}")
                            .padding(horizontal = FcSize.PanelPadding),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(t.name, style = FcType.Label, color = Fc.Title, maxLines = 1)
                            Text("${t.category} · ${t.layers} layers", style = FcType.BodySmall, color = Fc.Detail, maxLines = 1)
                        }
                        Text("+", style = FcType.Label, color = Fc.Accent)
                    }
                }
            }
            if (graphicClip != null && layers.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                HorizontalDivider(color = Fc.Divider, thickness = 1.dp)
                Spacer(Modifier.height(8.dp))
                // front layer first, like a layers stack
                for (layer in layers.asReversed()) {
                    val isSel = selected == layer.layer.toInt()
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .then(if (isSel) Modifier.background(Fc.PillButton) else Modifier)
                            .clickable(role = Role.Button) {
                                selected = layer.layer.toInt()
                                ed.gfxSelectLayer(graphicClip.id, layer.layer)
                            }
                            .testTag("gfx_layer_${layer.layer}")
                            .padding(horizontal = FcSize.PanelPadding),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "${layer.name} · ${layer.kind}",
                            style = FcType.Label,
                            color = if (layer.enabled) Fc.Title else Fc.Disabled,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                        )
                        GfxChip(if (layer.enabled) "On" else "Off", layer.enabled, tag = "gfx_enabled_${layer.layer}") {
                            ed.gfxSetEnabled(graphicClip.id, layer.layer, !layer.enabled)
                        }
                    }
                }
                val layer = layers.getOrNull(selected ?: -1)
                if (layer != null) {
                    Spacer(Modifier.height(8.dp))
                    LayerControls(ed, graphicClip.id, layer)
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun PenPad(ed: EditorController, clip: ULong?, canvas: List<UInt>, done: () -> Unit) {
    var drawing by remember { mutableStateOf<List<Offset>>(emptyList()) }
    val w = canvas.getOrElse(0) { 1920u }.toDouble()
    val h = canvas.getOrElse(1) { 1080u }.toDouble()
    Box(
        Modifier.fillMaxWidth().padding(horizontal = FcSize.PanelPadding).height(160.dp)
            .clip(RoundedCornerShape(8.dp)).background(Fc.Raised)
            .testTag("gfx_pen_pad")
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    drawing = drawing + Offset(offset.x / size.width, offset.y / size.height)
                }
            },
    ) {
        Canvas(Modifier.fillMaxWidth().height(160.dp)) {
            val pts = drawing.map { Offset(it.x * size.width, it.y * size.height) }
            if (pts.size > 1) {
                val path = Path()
                pts.forEachIndexed { i, pt -> if (i == 0) path.moveTo(pt.x, pt.y) else path.lineTo(pt.x, pt.y) }
                path.close()
                drawPath(path, Fc.Accent, style = Stroke(width = 2f))
            }
            for (pt in pts) drawCircle(Fc.Title, radius = 5f, center = pt)
        }
        if (drawing.isEmpty()) {
            Text(
                "Tap here to draw a closed path",
                style = FcType.BodySmall, color = Fc.Detail,
                modifier = Modifier.align(Alignment.Center),
            )
        }
    }
    Spacer(Modifier.height(8.dp))
    GfxChipRow {
        GfxChip("Add path (${drawing.size} pts)", drawing.size >= 3, tag = "gfx_pen_add") {
            if (drawing.size >= 3) {
                ed.gfxNewPath(clip, drawing.map { listOf(it.x * w, it.y * h) })
                drawing = emptyList()
                done()
            }
        }
        GfxChip("Clear points", false) { drawing = emptyList() }
    }
}

@Composable
private fun LayerControls(ed: EditorController, clip: ULong, layer: GfxLayerInfo) {
    val focus = LocalFocusManager.current
    GfxChipRow {
        GfxChip("Duplicate", false, tag = "gfx_duplicate_${layer.layer}") { ed.gfxDuplicateLayer(clip, layer.layer) }
        GfxChip("Forward", false, tag = "gfx_forward_${layer.layer}") { ed.gfxArrangeLayer(clip, layer.layer, "forward") }
        GfxChip("Backward", false, tag = "gfx_backward_${layer.layer}") { ed.gfxArrangeLayer(clip, layer.layer, "backward") }
        GfxChip("To front", false) { ed.gfxArrangeLayer(clip, layer.layer, "front") }
        GfxChip("To back", false) { ed.gfxArrangeLayer(clip, layer.layer, "back") }
        GfxChip("Delete layer", false, tag = "gfx_delete_${layer.layer}") { ed.gfxDeleteLayer(clip, layer.layer) }
    }
    Spacer(Modifier.height(4.dp))
    GfxChipRow {
        for ((label, how) in listOf("◀ Frame" to "left", "Center H" to "hcenter", "Frame ▶" to "right", "▲ Frame" to "top", "Center V" to "vcenter", "Frame ▼" to "bottom")) {
            GfxChip(label, false, tag = "gfx_align_${layer.layer}_$how") { ed.gfxAlignLayer(clip, layer.layer, how) }
        }
    }
    if (layer.kind == "text") {
        Spacer(Modifier.height(8.dp))
        var text by remember(clip, layer.layer, layer.text) { mutableStateOf(layer.text) }
        Box(gfxPad) {
            GfxField("Text", text, numeric = false, singleLine = false, onChange = { text = it })
        }
        Spacer(Modifier.height(4.dp))
        val boxWidth = layer.params.firstOrNull { it.id == "box_width" }?.value ?: 0.0
        GfxChipRow {
            GfxChip("Set text", false, tag = "gfx_set_text_${layer.layer}") {
                focus.clearFocus()
                ed.gfxSetText(clip, layer.layer, text)
            }
            GfxChip("Point text", boxWidth <= 0.0, tag = "gfx_point_text_${layer.layer}") {
                ed.gfxSetTextType(clip, layer.layer, paragraph = false)
            }
            GfxChip("Paragraph box", boxWidth > 0.0, tag = "gfx_para_text_${layer.layer}") {
                ed.gfxSetTextType(clip, layer.layer, paragraph = true)
            }
        }
        FontSection(ed, clip, layer)
    }
    val skip = setOf("name", "text", "font", "font_style", "points")
    var lastGroup = ""
    for (p in layer.params) {
        if (p.id in skip) continue
        if (p.group != lastGroup) {
            lastGroup = p.group
            if (lastGroup.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(lastGroup, style = FcType.Label, color = Fc.Secondary, modifier = gfxPad)
                Spacer(Modifier.height(4.dp))
            }
        }
        GfxParamRow(ed, clip, layer, p)
    }
}

@Composable
private fun FontSection(ed: EditorController, clip: ULong, layer: GfxLayerInfo) {
    var fonts by remember { mutableStateOf<List<GfxFontInfo>>(emptyList()) }
    var query by remember { mutableStateOf("") }
    var showFonts by remember { mutableStateOf(false) }
    LaunchedEffect(showFonts) {
        if (showFonts && fonts.isEmpty()) fonts = ed.gfxFonts()
    }
    val family = layer.params.firstOrNull { it.id == "font" }?.text ?: "Inter"
    val style = layer.params.firstOrNull { it.id == "font_style" }?.text ?: "Regular"
    Spacer(Modifier.height(8.dp))
    GfxChipRow {
        GfxChip("Font: $family", showFonts, tag = "gfx_font_toggle_${layer.layer}") { showFonts = !showFonts }
    }
    val styles = fonts.firstOrNull { it.family.equals(family, ignoreCase = true) }?.styles.orEmpty()
    if (styles.isNotEmpty()) {
        Spacer(Modifier.height(4.dp))
        GfxChipRow {
            for (s in styles) {
                GfxChip(s, s.equals(style, ignoreCase = true), tag = "gfx_font_style_${layer.layer}_$s") {
                    ed.gfxSetParam(clip, layer.layer, "font_style", "text", text = s)
                }
            }
        }
    }
    if (showFonts) {
        Spacer(Modifier.height(4.dp))
        Box(gfxPad) {
            GfxField("Search fonts", query, numeric = false, onChange = { query = it })
        }
        Spacer(Modifier.height(4.dp))
        val shown = fonts.filter { query.isBlank() || it.family.contains(query.trim(), ignoreCase = true) }.take(30)
        for (f in shown) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .clickable(role = Role.Button) {
                        ed.gfxSetParam(clip, layer.layer, "font", "text", text = f.family)
                        if (f.styles.isNotEmpty() && f.styles.none { it.equals(style, ignoreCase = true) }) {
                            ed.gfxSetParam(clip, layer.layer, "font_style", "text", text = f.styles.first())
                        }
                    }
                    .testTag("gfx_font_${f.family}")
                    .padding(horizontal = FcSize.PanelPadding),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(f.family, style = FcType.Label, color = if (f.family == family) Fc.Accent else Fc.Title, maxLines = 1)
            }
        }
    }
}

private val GFX_SWATCHES = longArrayOf(
    0xFFFFFFFF, 0xFF000000, 0xFFFF3B30, 0xFFFF8A00, 0xFFFFD60A, 0xFF34C759,
    0xFF32D7F0, 0xFF0A84FF, 0xFFBF5AF2, 0xFFFF375F, 0xFF8E8E93, 0xFFFFCC00,
)

@Composable
private fun GfxParamRow(ed: EditorController, clip: ULong, layer: GfxLayerInfo, p: GfxParamInfo) {
    when (p.kind) {
        "float", "angle" -> {
            var local by remember(clip, layer.layer, p.id, p.value) { mutableStateOf(p.value) }
            var text by remember(clip, layer.layer, p.id) { mutableStateOf(gfmt(p.value)) }
            SliderRow(p.label, "${gfmt(local)}${if (p.unit.isNotEmpty()) " ${p.unit}" else ""}") {
                FcSlider(
                    fraction = ((local - p.min) / (p.max - p.min).coerceAtLeast(0.0001)).toFloat(),
                    onChange = { f -> local = p.min + f * (p.max - p.min) },
                    onDone = {
                        text = gfmt(local)
                        ed.gfxSetParam(clip, layer.layer, p.id, p.kind, value = local, merge = true)
                    },
                    description = p.label,
                    tag = "gfx_param_${layer.layer}_${p.id}",
                )
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = FcSize.PanelPadding),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                GfxField("Value", text, numeric = true, onChange = { text = it }, modifier = Modifier.weight(1f))
                GfxChip("Set", false, tag = "gfx_set_${layer.layer}_${p.id}") {
                    text.toDoubleOrNull()?.let { v ->
                        local = v
                        ed.gfxSetParam(clip, layer.layer, p.id, p.kind, value = v)
                    }
                }
            }
        }
        "point" -> {
            var x by remember(clip, layer.layer, p.id, p.value) { mutableStateOf(gfmt(p.value)) }
            var y by remember(clip, layer.layer, p.id, p.value2) { mutableStateOf(gfmt(p.value2)) }
            Text(p.label, style = FcType.Label, color = Fc.Secondary, modifier = gfxPad)
            Spacer(Modifier.height(4.dp))
            Row(
                Modifier.fillMaxWidth().padding(horizontal = FcSize.PanelPadding),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                GfxField("X (px)", x, numeric = true, onChange = { x = it }, modifier = Modifier.weight(1f))
                GfxField("Y (px)", y, numeric = true, onChange = { y = it }, modifier = Modifier.weight(1f))
                GfxChip("Set", false, tag = "gfx_set_${layer.layer}_${p.id}") {
                    val xv = x.toDoubleOrNull()
                    val yv = y.toDoubleOrNull()
                    if (xv != null && yv != null) ed.gfxSetParam(clip, layer.layer, p.id, "point", value = xv, value2 = yv)
                }
            }
        }
        "bool" -> {
            GfxChipRow {
                GfxChip(p.label, p.value >= 0.5, tag = "gfx_bool_${layer.layer}_${p.id}") {
                    ed.gfxSetParam(clip, layer.layer, p.id, "bool", value = if (p.value >= 0.5) 0.0 else 1.0)
                }
            }
        }
        "choice" -> {
            Text(p.label, style = FcType.Label, color = Fc.Secondary, modifier = gfxPad)
            Spacer(Modifier.height(4.dp))
            GfxChipRow {
                for ((i, choice) in p.choices.withIndex()) {
                    GfxChip(choice, p.value.roundToInt() == i, tag = "gfx_choice_${layer.layer}_${p.id}_$i") {
                        ed.gfxSetParam(clip, layer.layer, p.id, "choice", value = i.toDouble())
                    }
                }
            }
        }
        "color" -> {
            Text(p.label, style = FcType.Label, color = Fc.Secondary, modifier = gfxPad)
            Spacer(Modifier.height(4.dp))
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = FcSize.PanelPadding),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (sw in GFX_SWATCHES) {
                    val argb = (sw and 0xFFFFFFFFL).toUInt()
                    Box(
                        Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)).background(Color(sw))
                            .then(if (p.color == argb) Modifier.border(3.dp, Fc.Accent, RoundedCornerShape(12.dp)) else Modifier.border(1.dp, Fc.Divider, RoundedCornerShape(12.dp)))
                            .clickable(role = Role.Button) {
                                ed.gfxSetParam(clip, layer.layer, p.id, "color", color = argb)
                            }
                            .testTag("gfx_color_${layer.layer}_${p.id}_$sw"),
                    )
                }
            }
        }
        else -> {
            Text("${p.label} — edited in the desktop panel", style = FcType.BodySmall, color = Fc.Detail, modifier = gfxPad)
        }
    }
    if (p.animatable) {
        GfxKeyframeControls(ed, layer, p)
    }
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun GfxKeyframeControls(ed: EditorController, layer: GfxLayerInfo, p: GfxParamInfo) {
    val atPlayhead = p.keyframes.minByOrNull { kotlin.math.abs(it.timelineTime - ed.playhead) }
        ?.takeIf { kotlin.math.abs(it.timelineTime - ed.playhead) <= ed.frameTicks }
    GfxChipRow {
        GfxChip(if (p.animated) "◆ Animated" else "◇ Animate", p.animated, tag = "gfx_anim_${layer.layer}_${p.id}") {
            ed.fxToggleAnimation(layer.effectIndex, p.id)
        }
        if (p.animated) {
            GfxChip(if (atPlayhead != null) "◆ Remove key" else "◇ Add key", atPlayhead != null, tag = "gfx_key_${layer.layer}_${p.id}") {
                ed.fxKeyframeToggle(layer.effectIndex, p.id)
            }
            GfxChip("◀ Key", false) {
                p.keyframes.filter { it.timelineTime < ed.playhead - ed.frameTicks }.maxByOrNull { it.timelineTime }
                    ?.let { ed.seek(it.timelineTime, draft = false) }
            }
            GfxChip("Key ▶", false) {
                p.keyframes.filter { it.timelineTime > ed.playhead + ed.frameTicks }.minByOrNull { it.timelineTime }
                    ?.let { ed.seek(it.timelineTime, draft = false) }
            }
        }
    }
    if (p.animated && p.keyframes.isNotEmpty()) {
        Spacer(Modifier.height(4.dp))
        GfxKeyframeGraph(p)
        val target = atPlayhead ?: p.keyframes.last()
        GfxChipRow {
            for (interp in listOf("linear", "hold", "bezier", "easeIn", "easeOut")) {
                GfxChip(interp, target.interpolation == interp, tag = "gfx_interp_${layer.layer}_${p.id}_$interp") {
                    ed.fxKeyframeInterpolation(layer.effectIndex, p.id, target.mediaTime, interp)
                }
            }
            if (atPlayhead != null) {
                GfxChip("Delete key", false) { ed.fxKeyframeDelete(layer.effectIndex, p.id, atPlayhead.mediaTime) }
            }
        }
    }
}

/** Simple value graph: keyframe dots joined by the segment lines. */
@Composable
private fun GfxKeyframeGraph(p: GfxParamInfo) {
    val keys = p.keyframes
    if (keys.size < 2) return
    val t0 = keys.first().timelineTime.toDouble()
    val t1 = keys.last().timelineTime.toDouble().coerceAtLeast(t0 + 1)
    val values = keys.map { it.value }
    val vMin = values.min()
    val vMax = values.max().coerceAtLeast(vMin + 0.0001)
    Canvas(
        Modifier.fillMaxWidth().padding(horizontal = FcSize.PanelPadding).height(56.dp)
            .clip(RoundedCornerShape(8.dp)).background(Fc.Raised),
    ) {
        val padPx = 10f
        fun point(k: io.github.artcraftandroid.filmcraft.core.FxKeyframeInfo): Offset {
            val x = padPx + ((k.timelineTime - t0) / (t1 - t0)).toFloat() * (size.width - 2 * padPx)
            val y = size.height - padPx - ((k.value - vMin) / (vMax - vMin)).toFloat() * (size.height - 2 * padPx)
            return Offset(x, y)
        }
        val path = Path()
        keys.forEachIndexed { i, k ->
            val pt = point(k)
            if (i == 0) path.moveTo(pt.x, pt.y) else path.lineTo(pt.x, pt.y)
        }
        drawPath(path, Fc.Accent, style = Stroke(width = 2f))
        for (k in keys) drawCircle(Fc.Title, radius = 4f, center = point(k))
    }
    Spacer(Modifier.height(4.dp))
}
