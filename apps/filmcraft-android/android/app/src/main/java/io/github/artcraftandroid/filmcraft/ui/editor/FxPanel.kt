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
import io.github.artcraftandroid.filmcraft.core.ClipInfo
import io.github.artcraftandroid.filmcraft.core.FxInstanceInfo
import io.github.artcraftandroid.filmcraft.core.FxMaskInfo
import io.github.artcraftandroid.filmcraft.core.FxParamInfo
import io.github.artcraftandroid.filmcraft.core.fxCatalog
import io.github.artcraftandroid.filmcraft.ui.Fc
import io.github.artcraftandroid.filmcraft.ui.FcSize
import io.github.artcraftandroid.filmcraft.ui.FcSlider
import io.github.artcraftandroid.filmcraft.ui.FcType
import io.github.artcraftandroid.filmcraft.ui.Inter
import io.github.artcraftandroid.filmcraft.ui.SliderRow
import io.github.artcraftandroid.filmcraft.ui.ToolPanel
import kotlin.math.roundToInt

internal val fxPad = Modifier.padding(horizontal = FcSize.PanelPadding)

/** A 48dp chip: the package-5 touch target. */
@Composable
internal fun FxChip(label: String, selected: Boolean, tag: String? = null, onClick: () -> Unit) {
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
internal fun FxChipRow(content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = FcSize.PanelPadding),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

@Composable
internal fun FxField(label: String, value: String, numeric: Boolean, onChange: (String) -> Unit, modifier: Modifier = Modifier) {
    val focus = LocalFocusManager.current
    Column(modifier) {
        Text(label, style = FcType.Label, color = Fc.Secondary, maxLines = 1)
        Spacer(Modifier.height(4.dp))
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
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

internal fun fmt(v: Double): String =
    if (v == v.roundToInt().toDouble()) v.roundToInt().toString() else "%.2f".format(v)

/**
 * Package 5: the full effect library with search, effect controls with
 * keyframes, blend modes, masks and motion — all engine commands.
 */
@Composable
fun FxPanel(ed: EditorController, c: ClipInfo, close: () -> Unit, modifier: Modifier = Modifier) {
    val focus = LocalFocusManager.current
    var instances by remember(c.id) { mutableStateOf<List<FxInstanceInfo>>(emptyList()) }
    var expanded by remember(c.id) { mutableStateOf<UInt?>(null) }
    var query by remember { mutableStateOf("") }
    var showLibrary by remember { mutableStateOf(false) }
    LaunchedEffect(c.id, ed.timeline?.revision, ed.playhead) {
        instances = ed.clipEffects(c.id)
    }
    ToolPanel("FX — effects & keyframes", close, modifier, tag = "fx_panel") {
        // Tapping the panel background returns focus from any text field and
        // closes the keyboard; fields consume their own taps.
        Column(
            Modifier.fillMaxWidth().clickable(
                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                indication = null,
            ) { focus.clearFocus() },
        ) {
            Text("On this clip", style = FcType.Label, color = Fc.Secondary, modifier = fxPad)
            Spacer(Modifier.height(8.dp))
            if (instances.isEmpty()) {
                Text("Loading effects…", style = FcType.BodySmall, color = Fc.Detail, modifier = fxPad)
                Spacer(Modifier.height(8.dp))
            }
            for (inst in instances) {
                InstanceSection(ed, c, inst, expanded == inst.index) {
                    expanded = if (expanded == inst.index) null else inst.index
                }
            }
            Spacer(Modifier.height(12.dp))
            HorizontalDivider(color = Fc.Divider, thickness = 1.dp)
            Spacer(Modifier.height(12.dp))
            FxChipRow {
                FxChip(if (showLibrary) "Hide library" else "Add effect…", showLibrary, tag = "fx_library_toggle") {
                    showLibrary = !showLibrary
                }
            }
            if (showLibrary) {
                Spacer(Modifier.height(12.dp))
                Box(fxPad) {
                    FxField("Search effects", query, numeric = false, onChange = { query = it })
                }
                Spacer(Modifier.height(8.dp))
                val catalog = remember { fxCatalog() }
                val q = query.trim().lowercase()
                val shown = catalog.filter { q.isEmpty() || it.name.lowercase().contains(q) || it.category.lowercase().contains(q) }
                Text("${shown.size} of ${catalog.size} effects", style = FcType.BodySmall, color = Fc.Detail, modifier = fxPad)
                Spacer(Modifier.height(4.dp))
                var lastCategory = ""
                for (e in shown) {
                    if (e.category != lastCategory) {
                        lastCategory = e.category
                        Text(e.category, style = FcType.Label, color = Fc.Secondary, modifier = fxPad.padding(top = 10.dp, bottom = 4.dp))
                    }
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .clickable(role = Role.Button) { focus.clearFocus(); ed.fxApply(e.id) }
                            .testTag("fx_add_${e.id}")
                            .padding(horizontal = FcSize.PanelPadding),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(e.name, style = FcType.Label, color = Fc.Title, modifier = Modifier.weight(1f), maxLines = 1)
                        Text("+", style = FcType.Label, color = Fc.Accent)
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun InstanceSection(ed: EditorController, c: ClipInfo, inst: FxInstanceInfo, open: Boolean, toggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = toggle)
            .testTag("fx_instance_${inst.effect}")
            .padding(horizontal = FcSize.PanelPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            (if (open) "▾ " else "▸ ") + inst.name,
            style = FcType.Label,
            color = if (inst.enabled) Fc.Title else Fc.Disabled,
            modifier = Modifier.weight(1f),
            maxLines = 1,
        )
        if (!inst.intrinsic) {
            FxChip(if (inst.enabled) "On" else "Off", inst.enabled, tag = "fx_enabled_${inst.index}") {
                ed.fxToggleEnabled(inst.index)
            }
        }
    }
    if (!open) return
    for (p in inst.params) {
        ParamRow(ed, c, inst, p)
    }
    if (inst.effect != "motion") {
        MaskSection(ed, c, inst)
    }
    if (!inst.intrinsic) {
        Spacer(Modifier.height(8.dp))
        FxChipRow {
            FxChip("Reset effect", false, tag = "fx_reset_${inst.index}") { ed.fxReset(inst.index) }
            FxChip("Remove effect", false, tag = "fx_remove_${inst.index}") { ed.fxRemove(inst.index) }
        }
    }
    Spacer(Modifier.height(12.dp))
    HorizontalDivider(color = Fc.Divider, thickness = 1.dp)
    Spacer(Modifier.height(4.dp))
}

@Composable
internal fun ParamRow(ed: EditorController, c: ClipInfo, inst: FxInstanceInfo, p: FxParamInfo) {
    when (p.kind) {
        "float", "angle" -> {
            var local by remember(c.id, inst.index, p.id, p.value) { mutableStateOf(p.value) }
            var text by remember(c.id, inst.index, p.id) { mutableStateOf(fmt(p.value)) }
            SliderRow(p.label, "${fmt(local)}${if (p.unit.isNotEmpty()) " ${p.unit}" else ""}") {
                FcSlider(
                    fraction = ((local - p.min) / (p.max - p.min).coerceAtLeast(0.0001)).toFloat(),
                    onChange = { f -> local = p.min + f * (p.max - p.min) },
                    onDone = {
                        text = fmt(local)
                        ed.fxSetParam(inst.index, p.id, p.kind, local, merge = true)
                    },
                    description = p.label,
                    tag = "fx_param_${inst.index}_${p.id}",
                )
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = FcSize.PanelPadding),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                FxField("Value", text, numeric = true, onChange = { text = it }, modifier = Modifier.weight(1f))
                FxChip("Set", false, tag = "fx_set_${inst.index}_${p.id}") {
                    text.toDoubleOrNull()?.let { v ->
                        local = v
                        ed.fxSetParam(inst.index, p.id, p.kind, v)
                    }
                }
            }
        }
        "point" -> {
            var x by remember(c.id, inst.index, p.id) { mutableStateOf(fmt(p.value)) }
            var y by remember(c.id, inst.index, p.id) { mutableStateOf(fmt(p.value2)) }
            Text(p.label, style = FcType.Label, color = Fc.Secondary, modifier = fxPad)
            Spacer(Modifier.height(4.dp))
            Row(
                Modifier.fillMaxWidth().padding(horizontal = FcSize.PanelPadding),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                FxField("X (px)", x, numeric = true, onChange = { x = it }, modifier = Modifier.weight(1f))
                FxField("Y (px)", y, numeric = true, onChange = { y = it }, modifier = Modifier.weight(1f))
                FxChip("Set", false, tag = "fx_set_${inst.index}_${p.id}") {
                    val xv = x.toDoubleOrNull()
                    val yv = y.toDoubleOrNull()
                    if (xv != null && yv != null) ed.fxSetParam(inst.index, p.id, "point", xv, yv)
                }
            }
        }
        "bool" -> {
            FxChipRow {
                FxChip(p.label, p.value >= 0.5, tag = "fx_bool_${inst.index}_${p.id}") {
                    ed.fxSetParam(inst.index, p.id, "bool", if (p.value >= 0.5) 0.0 else 1.0)
                }
            }
        }
        "choice" -> {
            Text(p.label, style = FcType.Label, color = Fc.Secondary, modifier = fxPad)
            Spacer(Modifier.height(4.dp))
            FxChipRow {
                for ((i, choice) in p.choices.withIndex()) {
                    FxChip(choice, p.value.roundToInt() == i, tag = "fx_choice_${inst.index}_${p.id}_$i") {
                        ed.fxSetParam(inst.index, p.id, "choice", i.toDouble())
                    }
                }
            }
        }
        "color" -> ColorParamEditor(ed, inst, p)
        "curve" -> CurveParamEditor(ed, inst, p)
        "wheel" -> WheelParamEditor(ed, inst, p)
        "text" -> Text(
            "${p.label}: ${p.text.ifEmpty { "None" }}",
            style = FcType.BodySmall, color = Fc.Detail, modifier = fxPad,
        )
        else -> {
            Text("${p.label} — edited in the desktop panel", style = FcType.BodySmall, color = Fc.Detail, modifier = fxPad)
        }
    }
    if (p.animatable) {
        KeyframeControls(ed, inst, p)
    }
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun KeyframeControls(ed: EditorController, inst: FxInstanceInfo, p: FxParamInfo) {
    val atPlayhead = p.keyframes.minByOrNull { kotlin.math.abs(it.timelineTime - ed.playhead) }
        ?.takeIf { kotlin.math.abs(it.timelineTime - ed.playhead) <= ed.frameTicks }
    FxChipRow {
        FxChip(if (p.animated) "◆ Animated" else "◇ Animate", p.animated, tag = "fx_anim_${inst.index}_${p.id}") {
            ed.fxToggleAnimation(inst.index, p.id)
        }
        if (p.animated) {
            FxChip(if (atPlayhead != null) "◆ Remove key" else "◇ Add key", atPlayhead != null, tag = "fx_key_${inst.index}_${p.id}") {
                ed.fxKeyframeToggle(inst.index, p.id)
            }
            FxChip("◀ Key", false) {
                p.keyframes.filter { it.timelineTime < ed.playhead - ed.frameTicks }.maxByOrNull { it.timelineTime }
                    ?.let { ed.seek(it.timelineTime, draft = false) }
            }
            FxChip("Key ▶", false) {
                p.keyframes.filter { it.timelineTime > ed.playhead + ed.frameTicks }.minByOrNull { it.timelineTime }
                    ?.let { ed.seek(it.timelineTime, draft = false) }
            }
        }
    }
    if (p.animated && p.keyframes.isNotEmpty()) {
        Spacer(Modifier.height(4.dp))
        KeyframeGraph(p)
        val target = atPlayhead ?: p.keyframes.last()
        FxChipRow {
            for (interp in listOf("linear", "hold", "bezier", "easeIn", "easeOut")) {
                FxChip(interp, target.interpolation == interp, tag = "fx_interp_${inst.index}_${p.id}_$interp") {
                    ed.fxKeyframeInterpolation(inst.index, p.id, target.mediaTime, interp)
                }
            }
            if (atPlayhead != null) {
                FxChip("Delete key", false) { ed.fxKeyframeDelete(inst.index, p.id, atPlayhead.mediaTime) }
            }
        }
    }
}

/** Simple value graph: keyframe dots joined by the segment lines. */
@Composable
private fun KeyframeGraph(p: FxParamInfo) {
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

@Composable
private fun MaskSection(ed: EditorController, c: ClipInfo, inst: FxInstanceInfo) {
    var drawing by remember(c.id, inst.index) { mutableStateOf<List<Offset>>(emptyList()) }
    Text("Masks", style = FcType.Label, color = Fc.Secondary, modifier = fxPad)
    Spacer(Modifier.height(4.dp))
    FxChipRow {
        FxChip("+ Ellipse", false, tag = "fx_mask_ellipse_${inst.index}") { ed.fxMaskAdd(inst.index, "ellipse") }
        FxChip("+ Rectangle", false, tag = "fx_mask_rect_${inst.index}") { ed.fxMaskAdd(inst.index, "rectangle") }
        FxChip("+ Polygon", false, tag = "fx_mask_poly_${inst.index}") { ed.fxMaskAdd(inst.index, "polygon") }
    }
    Spacer(Modifier.height(8.dp))
    // Free-draw pad: taps drop Bézier points, scaled to clip pixels on apply.
    val mediaW = if (c.mediaWidth > 0u) c.mediaWidth.toDouble() else 1920.0
    val mediaH = if (c.mediaHeight > 0u) c.mediaHeight.toDouble() else 1080.0
    Box(
        Modifier.fillMaxWidth().padding(horizontal = FcSize.PanelPadding).height(120.dp)
            .clip(RoundedCornerShape(8.dp)).background(Fc.Raised)
            .testTag("fx_mask_draw_${inst.index}")
            .pointerInput(c.id, inst.index) {
                detectTapGestures { offset ->
                    drawing = drawing + Offset(offset.x / size.width, offset.y / size.height)
                }
            },
    ) {
        Canvas(Modifier.fillMaxWidth().height(120.dp)) {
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
                "Tap here to draw a mask path",
                style = FcType.BodySmall, color = Fc.Detail,
                modifier = Modifier.align(Alignment.Center),
            )
        }
    }
    Spacer(Modifier.height(8.dp))
    FxChipRow {
        FxChip("Add drawn mask (${drawing.size} pts)", drawing.size >= 3, tag = "fx_mask_bezier_${inst.index}") {
            if (drawing.size >= 3) {
                ed.fxMaskAdd(inst.index, "bezier", drawing.map { listOf(it.x * mediaW, it.y * mediaH) })
                drawing = emptyList()
            }
        }
        FxChip("Clear points", false) { drawing = emptyList() }
    }
    for (mask in inst.masks) {
        MaskRow(ed, inst, mask)
    }
}

@Composable
private fun MaskRow(ed: EditorController, inst: FxInstanceInfo, mask: FxMaskInfo) {
    var feather by remember(inst.index, mask.index, mask.feather) { mutableStateOf(mask.feather) }
    var opacity by remember(inst.index, mask.index, mask.opacity) { mutableStateOf(mask.opacity) }
    var expansion by remember(inst.index, mask.index, mask.expansion) { mutableStateOf(mask.expansion) }
    Spacer(Modifier.height(8.dp))
    Text("${mask.name} · ${mask.vertices} points", style = FcType.Label, color = Fc.Title, modifier = fxPad)
    SliderRow("Feather", "${fmt(feather)} px") {
        FcSlider(
            fraction = (feather / 100.0).toFloat(),
            onChange = { feather = it * 100.0 },
            onDone = { ed.fxMaskSet(inst.index, mask.index, feather, opacity, expansion, mask.inverted, mask.mode, merge = true) },
            description = "Mask feather",
            tag = "fx_mask_feather_${inst.index}_${mask.index}",
        )
    }
    SliderRow("Opacity", "${fmt(opacity)} %") {
        FcSlider(
            fraction = (opacity / 100.0).toFloat(),
            onChange = { opacity = it * 100.0 },
            onDone = { ed.fxMaskSet(inst.index, mask.index, feather, opacity, expansion, mask.inverted, mask.mode, merge = true) },
            description = "Mask opacity",
            tag = "fx_mask_opacity_${inst.index}_${mask.index}",
        )
    }
    SliderRow("Expansion", "${fmt(expansion)} px") {
        FcSlider(
            fraction = ((expansion + 50.0) / 100.0).toFloat(),
            onChange = { expansion = it * 100.0 - 50.0 },
            onDone = { ed.fxMaskSet(inst.index, mask.index, feather, opacity, expansion, mask.inverted, mask.mode, merge = true) },
            description = "Mask expansion",
            tag = "fx_mask_expansion_${inst.index}_${mask.index}",
        )
    }
    FxChipRow {
        FxChip("Inverted", mask.inverted, tag = "fx_mask_inverted_${inst.index}_${mask.index}") {
            ed.fxMaskSet(inst.index, mask.index, feather, opacity, expansion, !mask.inverted, mask.mode)
        }
        for (mode in listOf("add", "subtract", "intersect", "lighten", "darken", "difference", "none")) {
            FxChip(mode, mask.mode == mode, tag = "fx_mask_mode_${inst.index}_${mask.index}_$mode") {
                ed.fxMaskSet(inst.index, mask.index, feather, opacity, expansion, mask.inverted, mode)
            }
        }
    }
    Spacer(Modifier.height(4.dp))
    FxChipRow {
        FxChip("◀", false) { ed.fxMaskTranslate(inst.index, mask.index, -10.0, 0.0) }
        FxChip("▶", false) { ed.fxMaskTranslate(inst.index, mask.index, 10.0, 0.0) }
        FxChip("▲", false) { ed.fxMaskTranslate(inst.index, mask.index, 0.0, -10.0) }
        FxChip("▼", false) { ed.fxMaskTranslate(inst.index, mask.index, 0.0, 10.0) }
        FxChip("Remove mask", false, tag = "fx_mask_remove_${inst.index}_${mask.index}") {
            ed.fxMaskRemove(inst.index, mask.index)
        }
    }
}
