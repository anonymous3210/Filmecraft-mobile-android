package io.github.artcraftandroid.filmcraft.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.filmcraft.core.CaptionInfo
import io.github.artcraftandroid.filmcraft.core.ClipInfo
import io.github.artcraftandroid.filmcraft.core.ClipKind
import io.github.artcraftandroid.filmcraft.core.LaneInfo
import io.github.artcraftandroid.filmcraft.core.LaneKind
import io.github.artcraftandroid.filmcraft.core.MoveSpec
import io.github.artcraftandroid.filmcraft.core.TimelineInfo
import io.github.artcraftandroid.filmcraft.ui.Fc
import io.github.artcraftandroid.filmcraft.ui.FcSize
import io.github.artcraftandroid.filmcraft.ui.FcSlider
import io.github.artcraftandroid.filmcraft.ui.FcType
import io.github.artcraftandroid.filmcraft.ui.GlyphIcon
import io.github.artcraftandroid.filmcraft.ui.Glyphs
import io.github.artcraftandroid.filmcraft.ui.Inter
import io.github.artcraftandroid.filmcraft.ui.LucideIcons
import io.github.artcraftandroid.filmcraft.ui.glyph
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Package 12: the original desktop Timeline panel, ported to touch.
 *
 * Ported from storytold/filmcraft `crates/ui-egui/src/panels/timeline/`
 * (model.rs rows/headers, clips.rs painting, edits.rs applying edits): every
 * track is a row (V<n> highest first, then A1, A2…, Mix last) with a header
 * (label, lock, eye/mute, solo), clips carry a name band, filmstrip or
 * waveform and the "fx" badge, the ruler shows timecode and coloured markers,
 * dragging a clip moves it freely between tracks of its kind with magnetic
 * snap (playhead, clip edges, markers), linked sound follows, and the drop
 * overwrites or inserts. Edits go through the same engine commands the
 * original applies. Adapted for the phone: narrower headers, a mode/zoom
 * strip, direct finger drag (no long-press, no modifiers), pinch zoom and
 * free horizontal/vertical scrolling instead of wheel/modifier gestures.
 */

/** A trim in progress: which clip, which edge, how far (ticks). */
private data class TrimDrag(val clip: ULong, val head: Boolean, val delta: Long)

/** Clips being moved: finger travel plus the magnetic snap adjustment (ticks). */
private data class MoveDrag(val clips: Set<ULong>, val primary: ULong, val dx: Float, val dy: Float, val snapTicks: Long)

@Composable
fun Timeline(ed: EditorController, modifier: Modifier = Modifier, compact: Boolean = false) {
    val t = ed.timeline ?: return
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val haptic = LocalHapticFeedback.current
    var trim by remember { mutableStateOf<TrimDrag?>(null) }
    var move by remember { mutableStateOf<MoveDrag?>(null) }
    var scrollY by remember { mutableFloatStateOf(0f) }
    var scrollTime by remember { mutableLongStateOf(0L) }
    var insertMode by remember { mutableStateOf(false) }
    var multiMode by remember { mutableStateOf(false) }
    var menuLane by remember { mutableStateOf<LaneInfo?>(null) }
    var videoHOverride by remember { mutableFloatStateOf(Float.NaN) }
    var audioHOverride by remember { mutableFloatStateOf(Float.NaN) }
    val edState by rememberUpdatedState(ed)
    BoxWithConstraints(modifier.background(Fc.Black).testTag("editor_timeline")) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        with(density) {
            val stripH = if (compact || h < 170.dp.toPx()) 0f else 36.dp.toPx()
            val rulerH = 28.dp.toPx()
            val headerW = 136.dp.toPx()
            val lanesW = (w - headerW).coerceAtLeast(40f)
            if (ed.pxPerSecond <= 0f) ed.pxPerSecond = TimelineMath.defaultPxPerSecond(lanesW)
            fun geo(tt: TimelineInfo, pps: Float, st: Long, sy: Float) = Geometry(
                tt, w, h, stripH, rulerH, headerW, pps, st, sy, density.density,
                videoHOverride, audioHOverride,
            )
            val g0 = geo(t, ed.pxPerSecond, scrollTime, scrollY)
            // follow playback by paging, as the original's FollowMode::Page
            LaunchedEffect(ed.playhead, ed.playing, w, ed.pxPerSecond) {
                if (ed.playing) {
                    val visible = TimelineMath.ticksFor(lanesW, ed.pxPerSecond)
                    if (ed.playhead > scrollTime + visible - visible / 8 || ed.playhead < scrollTime) {
                        scrollTime = (ed.playhead - visible / 8).coerceAtLeast(0)
                    }
                }
            }
            Canvas(
                Modifier
                    .fillMaxSize()
                    .semantics { contentDescription = "Timeline" }
                    .pointerInput(t.revision, w, h, insertMode, multiMode) {
                        val touchSlop = viewConfiguration.touchSlop
                        awaitEachGesture {
                            val e = edState
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val start = down.position
                            if (start.y < stripH || start.x < headerW) return@awaitEachGesture
                            val g = geo(e.timeline ?: return@awaitEachGesture, e.pxPerSecond, scrollTime, scrollY)
                            if (e.gesture) return@awaitEachGesture
                            // the ruler: touch/drag moves the playhead
                            if (start.y < stripH + rulerH) {
                                e.gesture = true
                                e.seek(TimelineMath.snap(g.time(start.x).coerceAtLeast(0), e.rateNum, e.rateDen))
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!c.pressed) break
                                    c.consume()
                                    e.seek(TimelineMath.snap(g.time(c.position.x).coerceAtLeast(0), e.rateNum, e.rateDen))
                                }
                                e.gesture = false
                                e.settle()
                                return@awaitEachGesture
                            }
                            // a selected clip's trim handle
                            val handle = g.handleAt(start, e.timeline?.selected)
                            if (handle != null && !g.laneOf(handle.first.id).locked) {
                                e.gesture = true
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                var dx = 0f
                                trim = TrimDrag(handle.first.id, handle.second, 0)
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!c.pressed) break
                                    dx += c.positionChange().x
                                    c.consume()
                                    trim = TrimDrag(handle.first.id, handle.second, TimelineMath.ticksFor(dx, e.pxPerSecond))
                                }
                                val done = trim
                                trim = null
                                e.gesture = false
                                if (done != null && done.delta != 0L) e.trim(done.clip, done.head, TimelineMath.snap(abs(done.delta), e.rateNum, e.rateDen) * if (done.delta < 0) -1 else 1)
                                return@awaitEachGesture
                            }
                            val hitClip = g.clipAt(start)
                            // the selected clip's volume/opacity line
                            val sel = e.selectedClip
                            if (hitClip != null && sel != null && hitClip.id == sel.id) {
                                val r = g.rectOfClip(sel)
                                val lineY = if (r != null) g.levelLineY(sel, r) else null
                                if (r != null && lineY != null && abs(start.y - lineY) < 14.dp.toPx()) {
                                    var decided = false
                                    var dy = 0f
                                    while (!decided) {
                                        val ev = awaitPointerEvent()
                                        val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                                        if (!c.pressed) break
                                        dy += c.positionChange().y
                                        if (abs(dy) > touchSlop) {
                                            decided = true
                                            e.gesture = true
                                            val audio = sel.kind == ClipKind.AUDIO
                                            val span = if (audio) 2.0 else 1.0
                                            val base = if (audio) sel.volume else sel.opacity
                                            var total = dy
                                            e.applyLevel(sel, (base - total / r.height * span).coerceIn(0.0, span))
                                            while (true) {
                                                val m = awaitPointerEvent()
                                                val mc = m.changes.firstOrNull { it.id == down.id } ?: break
                                                if (!mc.pressed) break
                                                total += mc.positionChange().y
                                                mc.consume()
                                                e.applyLevel(sel, (base - total / r.height * span).coerceIn(0.0, span))
                                            }
                                            e.gesture = false
                                        }
                                    }
                                    if (decided) return@awaitEachGesture
                                    g.tap(e, start, multiMode)
                                    return@awaitEachGesture
                                }
                            }
                            var decided = false
                            while (!decided) {
                                val remaining = viewConfiguration.longPressTimeoutMillis - (android.os.SystemClock.uptimeMillis() - down.uptimeMillis).coerceAtLeast(0)
                                val ev = withTimeoutOrNull(maxOf(remaining, 1L)) { awaitPointerEvent() }
                                if (ev == null) {
                                    // long press = right-click: clip menu, or track menu on empty lane
                                    decided = true
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    if (hitClip != null) {
                                        e.select(hitClip.id)
                                        e.panel = Panel.EditTools
                                    } else {
                                        val li = g.t.lanes.indices.firstOrNull { start.y in g.tops[it]..(g.tops[it] + g.heights[it]) }
                                        if (li != null) menuLane = g.t.lanes[li]
                                    }
                                    while (true) {
                                        val m = awaitPointerEvent()
                                        val mc = m.changes.firstOrNull { it.id == down.id } ?: break
                                        if (!mc.pressed) break
                                        mc.consume()
                                    }
                                    break
                                }
                                if (ev.changes.count { it.pressed } >= 2) {
                                    decided = true
                                    // pinch: zoom around the fingers' midpoint time
                                    var prev = span(ev)
                                    var prevMid: Offset? = null
                                    while (true) {
                                        val p = awaitPointerEvent()
                                        if (p.changes.count { it.pressed } < 2) break
                                        val s = span(p)
                                        val pressed = p.changes.filter { it.pressed }
                                        val mid = Offset(pressed.map { it.position.x }.average().toFloat(), pressed.map { it.position.y }.average().toFloat())
                                        if (prev > 0f && s > 0f) {
                                            // pinch = Ctrl+wheel zoom around the midpoint time;
                                            // moving both fingers = wheel/Shift+wheel scroll
                                            val midTime = geo(e.timeline ?: break, e.pxPerSecond, scrollTime, scrollY).time(mid.x)
                                            e.pxPerSecond = TimelineMath.clampZoom(e.pxPerSecond * s / prev, lanesW, e.duration, e.rateNum, e.rateDen)
                                            scrollTime = (midTime - TimelineMath.ticksFor(mid.x - headerW, e.pxPerSecond)).coerceAtLeast(0)
                                            val pm = prevMid
                                            if (pm != null) scrollY = (scrollY - (mid.y - pm.y)).coerceIn(0f, g.maxScrollY)
                                        }
                                        prev = s
                                        prevMid = mid
                                        p.changes.forEach { it.consume() }
                                    }
                                    break
                                }
                                val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                                if (!c.pressed) {
                                    decided = true
                                    g.tap(e, start, multiMode)
                                    break
                                }
                                if ((c.position - start).getDistance() > touchSlop) {
                                    decided = true
                                    val lane = hitClip?.let { g.laneOf(it.id) }
                                    if (hitClip != null && lane != null && !lane.locked) {
                                        // free drag, straight from the finger
                                        e.gesture = true
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        val group: Set<ULong> = if (multiMode && e.timeline?.selectedClips?.contains(hitClip.id) == true) {
                                            e.timeline!!.selectedClips.toSet()
                                        } else {
                                            setOf(hitClip.id)
                                        }
                                        var dx = c.position.x - start.x
                                        var dy = c.position.y - start.y
                                        move = MoveDrag(group, hitClip.id, dx, dy, g.snapFor(hitClip, dx, e))
                                        while (true) {
                                            val m = awaitPointerEvent()
                                            val mc = m.changes.firstOrNull { it.id == down.id } ?: break
                                            if (!mc.pressed) break
                                            dx += mc.positionChange().x
                                            dy += mc.positionChange().y
                                            mc.consume()
                                            move = MoveDrag(group, hitClip.id, dx, dy, g.snapFor(hitClip, dx, e))
                                        }
                                        val done = move
                                        move = null
                                        e.gesture = false
                                        if (done != null) g.drop(e, hitClip, done, insertMode)
                                    } else {
                                        // free scroll, both ways; the content follows the finger
                                        var last = c.position
                                        scrollTime = (scrollTime - TimelineMath.ticksFor(c.position.x - start.x, e.pxPerSecond)).coerceAtLeast(0)
                                        scrollY = (scrollY - (c.position.y - start.y)).coerceIn(0f, g.maxScrollY)
                                        while (true) {
                                            val m = awaitPointerEvent()
                                            if (m.changes.count { it.pressed } >= 2) break
                                            val mc = m.changes.firstOrNull { it.id == down.id } ?: break
                                            if (!mc.pressed) break
                                            val d = mc.position - last
                                            last = mc.position
                                            mc.consume()
                                            scrollTime = (scrollTime - TimelineMath.ticksFor(d.x, e.pxPerSecond)).coerceAtLeast(0)
                                            scrollY = (scrollY - d.y).coerceIn(0f, g.maxScrollY)
                                        }
                                    }
                                }
                            }
                        }
                    },
            ) {
                drawTimeline(g0, ed, measurer, trim, move)
            }
            // mode / zoom strip
            if (stripH > 0f) {
                Row(
                    Modifier.fillMaxWidth().height(stripH.toDp()).background(Fc.Panel)
                        .border(width = 0.5.dp, color = Fc.Hairline)
                        .padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    // add-media lives in the strip now, not floating over the clip
                    Box(
                        Modifier.size(28.dp).clip(RoundedCornerShape(9.dp)).background(Fc.Accent)
                            .clickable { ed.addMedia(PickKind.PhotosAndVideos) }
                            .testTag("add_to_timeline_button")
                            .semantics { contentDescription = "Add media" },
                        contentAlignment = Alignment.Center,
                    ) { GlyphIcon(LucideIcons.Plus.glyph(), Color.White, size = 18.dp) }
                    StripChip(if (insertMode) "Insert" else "Overwrite", insertMode, "timeline_insert_toggle") { insertMode = !insertMode }
                    StripChip("Multi", multiMode, "timeline_multi_toggle") { multiMode = !multiMode }
                    StripChip("Fit", false, "timeline_fit") {
                        val secs = max(1.0, ed.duration.toDouble() / TPS)
                        ed.pxPerSecond = TimelineMath.clampZoom((lanesW / secs).toFloat(), lanesW, ed.duration, ed.rateNum, ed.rateDen)
                        scrollTime = 0
                    }
                    ZoomButton("−", "timeline_zoom_out") {
                        ed.pxPerSecond = TimelineMath.clampZoom(ed.pxPerSecond / 1.5f, lanesW, ed.duration, ed.rateNum, ed.rateDen)
                    }
                    val lo = TimelineMath.minPxPerSecond(lanesW, ed.duration)
                    val hi = max(lo * 1.01f, TimelineMath.maxPxPerSecond(lanesW, ed.rateNum, ed.rateDen))
                    val frac = (ln((ed.pxPerSecond / lo).coerceAtLeast(1f)) / ln(hi / lo)).coerceIn(0f, 1f)
                    FcSlider(
                        fraction = frac,
                        onChange = { f -> ed.pxPerSecond = lo * exp(f * ln(hi / lo)) },
                        modifier = Modifier.weight(1f),
                        description = "Timeline zoom",
                        tag = "timeline_zoom_slider",
                    )
                    ZoomButton("+", "timeline_zoom_in") {
                        ed.pxPerSecond = TimelineMath.clampZoom(ed.pxPerSecond * 1.5f, lanesW, ed.duration, ed.rateNum, ed.rateDen)
                    }
                }
            }
            // track headers + height dividers (over the canvas, left column)
            for ((i, lane) in t.lanes.withIndex()) {
                val top = g0.tops[i]
                val laneH = g0.heights[i]
                if (top + laneH < stripH + rulerH || top > h) continue
                TrackHeader(ed, lane, headerW.toDp(), laneH.toDp(), top) { menuLane = lane }
                Box(
                    Modifier
                        .offset { IntOffset(0, (top + laneH - 10.dp.toPx()).roundToInt()) }
                        .size(width = headerW.toDp(), height = 10.dp)
                        .pointerInput(lane.track) {
                            var total = 0f
                            detectVerticalDragGestures(
                                onDragStart = { total = 0f },
                                onDragEnd = {
                                    val base = lane.heightDp.toFloat()
                                    val next = (base + with(density) { total.toDp().value }).coerceIn(36f, 160f)
                                    ed.trackHeight(lane.isAudio, next.toDouble())
                                    if (lane.isAudio) audioHOverride = Float.NaN else videoHOverride = Float.NaN
                                },
                                onDragCancel = {
                                    if (lane.isAudio) audioHOverride = Float.NaN else videoHOverride = Float.NaN
                                },
                            ) { change, dy ->
                                change.consume()
                                total += dy
                                val next = (lane.heightDp.toFloat() + with(density) { total.toDp().value }).coerceIn(36f, 160f)
                                if (lane.isAudio) audioHOverride = next else videoHOverride = next
                            }
                        }
                        .testTag("track_height_${lane.label}")
                        .semantics { contentDescription = "Resize ${lane.label} track height" },
                )
            }
            // the Mix row header
            val mixTop = g0.mixTop
            if (mixTop + g0.mixH >= stripH + rulerH && mixTop <= h) {
                Row(
                    Modifier
                        .offset { IntOffset(0, mixTop.roundToInt()) }
                        .size(width = headerW.toDp(), height = g0.mixH.toDp())
                        .background(Fc.Panel)
                        .border(0.5.dp, Fc.Hairline)
                        .clickable(role = Role.Button) { ed.panel = Panel.Mixer }
                        .testTag("track_header_mix")
                        .semantics { contentDescription = "Mix track, open mixer" }
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Mix", style = FcType.Label.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold), color = Fc.Title)
                    Spacer(Modifier.width(8.dp))
                    Text("Master", style = FcType.Label.copy(fontSize = 11.sp), color = Fc.Secondary)
                }
            }
        }
    }
    menuLane?.let { lane -> TrackMenu(ed, lane) { menuLane = null } }
}

private fun EditorController.applyLevel(clip: ClipInfo, value: Double) {
    if (clip.kind == ClipKind.AUDIO) setClipVolume(clip.id, value) else setClipOpacity(clip.id, value)
}

@Composable
private fun StripChip(label: String, selected: Boolean, tag: String, onClick: () -> Unit) {
    Box(
        Modifier
            .height(26.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) Fc.Accent else Fc.Raised)
            .clickable(role = Role.Button, onClick = onClick)
            .testTag(tag)
            .padding(horizontal = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = FcType.Label.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium), color = if (selected) Color.White else Fc.Body)
    }
}

@Composable
private fun ZoomButton(label: String, tag: String, onClick: () -> Unit) {
    Box(
        Modifier.size(28.dp).clip(RoundedCornerShape(8.dp)).background(Fc.Raised)
            .clickable(role = Role.Button, onClick = onClick).testTag(tag),
        contentAlignment = Alignment.Center,
    ) { Text(label, style = FcType.Label.copy(fontSize = 15.sp), color = Fc.Body) }
}

/** One track header: label (tap = track menu), lock, eye/mute, solo. */
@Composable
private fun TrackHeader(ed: EditorController, lane: LaneInfo, width: androidx.compose.ui.unit.Dp, height: androidx.compose.ui.unit.Dp, top: Float, onMenu: () -> Unit) {
    // Two aligned rows, as the original's header: label + name on top, the
    // switches in one even grid under it. The name gets the full remaining
    // width (never squeezed into a switch cell, never spilling below).
    Column(
        Modifier
            .offset { IntOffset(0, top.roundToInt()) }
            .size(width = width, height = height)
            .background(Fc.Panel)
            .border(0.5.dp, Fc.Hairline)
            .testTag("track_header_${lane.label}"),
    ) {
        Row(Modifier.fillMaxWidth().weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.width(40.dp).fillMaxSize().background(Fc.Accent)
                    .clickable(role = Role.Button, onClick = onMenu)
                    .semantics { contentDescription = "${lane.label} track menu" },
                contentAlignment = Alignment.Center,
            ) {
                Text(lane.label, style = FcType.Label.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold), color = Color.White)
            }
            Text(
                lane.name,
                style = FcType.Label.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium),
                color = Fc.Body,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(horizontal = 7.dp),
            )
        }
        Row(Modifier.fillMaxWidth().weight(1f).background(Fc.PanelBand), verticalAlignment = Alignment.CenterVertically) {
            HeaderSwitch("Lock ${lane.label}", lane.locked, "track_lock_${lane.label}") {
                ed.trackSwitch(lane.track, "locked", !lane.locked)
            }
            if (lane.isAudio) {
                HeaderSwitch("Mute ${lane.label}", lane.muted, "track_mute_${lane.label}", text = "M") {
                    ed.trackSwitch(lane.track, "muted", !lane.muted)
                }
                HeaderSwitch("Solo ${lane.label}", lane.solo, "track_solo_${lane.label}", text = "S") {
                    ed.trackSwitch(lane.track, "solo", !lane.solo)
                }
            } else {
                HeaderSwitch("Show ${lane.label}", lane.enabled, "track_eye_${lane.label}", eye = true) {
                    ed.trackSwitch(lane.track, "enabled", !lane.enabled)
                }
                // the menu cell keeps the grid even with the audio rows
                Box(
                    Modifier.weight(1f).fillMaxSize()
                        .clickable(role = Role.Button, onClick = onMenu)
                        .semantics { contentDescription = "${lane.label} track menu" },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("···", style = FcType.Label.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold), color = Fc.Secondary)
                }
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.HeaderSwitch(
    description: String,
    on: Boolean,
    tag: String,
    text: String? = null,
    eye: Boolean = false,
    onClick: () -> Unit,
) {
    Box(
        Modifier.weight(1f).fillMaxSize()
            .then(if (on) Modifier.background(Fc.Chip) else Modifier)
            .clickable(role = Role.Button, onClick = onClick)
            .testTag(tag)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        when {
            text != null -> Text(
                text,
                style = FcType.Label.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold),
                color = if (on) Color(0xFFFFCC00) else Fc.Secondary,
            )
            eye -> Canvas(Modifier.size(20.dp)) {
                val c = if (on) Fc.Title else Fc.Disabled
                drawOval(c, topLeft = Offset(1f, size.height * 0.28f), size = Size(size.width - 2f, size.height * 0.44f), style = Stroke(1.6f))
                drawCircle(c, size.minDimension * 0.16f, center)
                if (!on) drawLine(c, Offset(2f, size.height - 2f), Offset(size.width - 2f, 2f), strokeWidth = 1.6f)
            }
            else -> Canvas(Modifier.size(18.dp)) {
                // padlock
                val c = if (on) Color(0xFFFFCC00) else Fc.Secondary
                drawArc(c, 180f, 180f, false, topLeft = Offset(size.width * 0.24f, size.height * 0.08f), size = Size(size.width * 0.52f, size.height * 0.52f), style = Stroke(1.8f))
                drawRoundRect(c, topLeft = Offset(size.width * 0.16f, size.height * 0.42f), size = Size(size.width * 0.68f, size.height * 0.5f), cornerRadius = CornerRadius(2f, 2f))
            }
        }
    }
}

/** The track menu: rename, add/delete track, row height. */
@Composable
private fun TrackMenu(ed: EditorController, lane: LaneInfo, done: () -> Unit) {
    val focus = LocalFocusManager.current
    var name by remember(lane.track) { mutableStateOf(lane.name) }
    var heightDp by remember(lane.track) { mutableFloatStateOf(lane.heightDp.toFloat()) }
    AlertDialog(
        onDismissRequest = { focus.clearFocus(); done() },
        title = { Text("${lane.label} track", style = FcType.DialogTitle, color = Fc.Title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                    modifier = Modifier.fillMaxWidth().testTag("track_rename_field"),
                )
                Text("Row height ${heightDp.roundToInt()} dp", style = FcType.BodySmall, color = Fc.Secondary)
                FcSlider(
                    fraction = ((heightDp - 36f) / 124f).coerceIn(0f, 1f),
                    onChange = { heightDp = 36f + it * 124f },
                    onDone = { ed.trackHeight(lane.isAudio, heightDp.toDouble()) },
                    description = "Track height",
                    tag = "track_height_slider",
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StripChip("+ Video track", false, "track_add_video") { ed.trackAdd(false); done() }
                    StripChip("+ Audio track", false, "track_add_audio") { ed.trackAdd(true); done() }
                }
                StripChip("Delete track", false, "track_delete") { ed.trackDelete(lane.track); done() }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                focus.clearFocus()
                if (name.isNotBlank() && name != lane.name) ed.trackRename(lane.track, name)
                done()
            }) { Text("OK") }
        },
        dismissButton = { TextButton(onClick = { focus.clearFocus(); done() }) { Text("Cancel") } },
        containerColor = Fc.Panel,
    )
}

private fun span(ev: androidx.compose.ui.input.pointer.PointerEvent): Float {
    val p = ev.changes.filter { it.pressed }
    if (p.size < 2) return 0f
    return abs(p[0].position.x - p[1].position.x)
}

/** Where everything on the timeline sits, for drawing and for touches. */
private class Geometry(
    val t: TimelineInfo,
    val width: Float,
    val height: Float,
    val stripH: Float,
    val rulerH: Float,
    val headerW: Float,
    val pxPerSecond: Float,
    val scrollTime: Long,
    scrollY: Float,
    val dp: Float,
    videoHOverride: Float,
    audioHOverride: Float,
) {
    val lanesTop = stripH + rulerH
    val area = (height - lanesTop).coerceAtLeast(1f)
    val heights = t.lanes.map {
        val o = if (it.isAudio) audioHOverride else videoHOverride
        (if (o.isNaN()) it.heightDp.toFloat() else o) * dp
    }
    val mainIndex = t.lanes.indexOfFirst { it.kind == LaneKind.MAIN }.coerceAtLeast(0)
    val gap = 2f * dp
    val captionH = 28f * dp
    val mixH = 36f * dp
    private val captioned = t.captions.isNotEmpty()
    private val allHeights = (if (captioned) listOf(captionH) else emptyList()) + heights + listOf(mixH)
    private val allTops = TimelineMath.laneTopsFree(allHeights, gap, scrollY).map { it + lanesTop }
    val captionTop: Float? = if (captioned) allTops.firstOrNull() else null
    val tops = (if (captioned) allTops.drop(1) else allTops).dropLast(1)
    val mixTop: Float = allTops.last()
    val total = allHeights.sum() + gap * (allHeights.size - 1).coerceAtLeast(0)
    val maxScrollY = max(0f, total - area)
    val mainTop: Float? = tops.getOrNull(mainIndex)

    fun x(time: Long) = TimelineMath.xOfScroll(time, scrollTime, headerW, pxPerSecond)
    fun time(x: Float) = TimelineMath.timeAtScroll(x, scrollTime, headerW, pxPerSecond)

    fun rectOf(laneIndex: Int, c: ClipInfo): Rect {
        val top = tops.getOrElse(laneIndex) { 0f }
        val h = heights.getOrElse(laneIndex) { 56f * dp }
        return Rect(x(c.start), top, x(c.start + c.duration), top + h)
    }

    fun rectOfClip(c: ClipInfo): Rect? {
        val i = t.lanes.indexOfFirst { l -> l.clips.any { it.id == c.id } }
        return if (i < 0) null else rectOf(i, c)
    }

    fun laneOf(clip: ULong): LaneInfo = t.lanes.first { l -> l.clips.any { it.id == clip } }

    fun captionRect(c: CaptionInfo): Rect? {
        val top = captionTop ?: return null
        return Rect(x(c.start), top, x(c.start + c.duration), top + captionH)
    }

    fun captionAt(p: Offset): CaptionInfo? = t.captions.firstOrNull { captionRect(it)?.contains(p) == true }

    fun clipAt(p: Offset): ClipInfo? {
        if (p.x < headerW) return null
        for ((i, lane) in t.lanes.withIndex()) {
            if (p.y < tops[i] || p.y > tops[i] + heights[i]) continue
            for (c in lane.clips) if (rectOf(i, c).contains(p)) return c
        }
        return null
    }

    /** The volume (audio) / opacity (video) line's y inside [r], as the original draws it. */
    fun levelLineY(c: ClipInfo, r: Rect): Float? {
        val (value, span) = when (c.kind) {
            ClipKind.AUDIO -> c.volume to 2.0
            ClipKind.VIDEO, ClipKind.IMAGE, ClipKind.TEXT -> c.opacity to 1.0
            else -> return null
        }
        val band = 16f * dp
        val top = r.top + band + 4f * dp
        val bottom = r.bottom - 4f * dp
        if (bottom <= top) return null
        return bottom - ((value / span).coerceIn(0.0, 1.0) * (bottom - top)).toFloat()
    }

    /** The trim handle of the selected clip under [p]: the clip and whether it is the head. */
    fun handleAt(p: Offset, selected: ULong?): Pair<ClipInfo, Boolean>? {
        val sel = selected ?: return null
        for ((i, lane) in t.lanes.withIndex()) {
            val c = lane.clips.firstOrNull { it.id == sel } ?: continue
            val r = rectOf(i, c)
            if (p.y < r.top || p.y > r.bottom) return null
            val target = 20f * dp
            if (p.x in (r.left - target)..(r.left + 4f * dp)) return c to true
            if (p.x in (r.right - 4f * dp)..(r.right + target)) return c to false
            return null
        }
        return null
    }

    /** Main-track boundaries: (from, to, time); the first has no `from`, the last no `to`. */
    fun boundaries(): List<Triple<ClipInfo?, ClipInfo?, Long>> {
        val main = t.lanes.getOrNull(mainIndex)?.clips.orEmpty()
        if (main.isEmpty()) return emptyList()
        val out = ArrayList<Triple<ClipInfo?, ClipInfo?, Long>>()
        out += Triple(null, main.first(), main.first().start)
        for (i in 0 until main.size - 1) out += Triple(main[i], main[i + 1], main[i + 1].start)
        out += Triple(main.last(), null, main.last().start + main.last().duration)
        return out
    }

    fun markerRect(from: ClipInfo?, to: ClipInfo?, at: Long): Rect? {
        val top = mainTop ?: return null
        val tr = t.transitions.firstOrNull { it.from == from?.id && it.to == to?.id }
        val cy = top + heights[mainIndex] / 2f
        val half = 12f * dp
        val (l, r) = if (tr != null) {
            val a = x(tr.start)
            val b = x(tr.start + tr.duration)
            min(a, x(at) - half) to max(b, x(at) + half)
        } else {
            x(at) - half to x(at) + half
        }
        return Rect(l, cy - 12f * dp, r, cy + 12f * dp)
    }

    fun tap(e: EditorController, p: Offset, multiMode: Boolean) {
        for ((from, to, at) in boundaries()) {
            val r = markerRect(from, to, at) ?: continue
            if (r.inflate(4f * dp).contains(p)) {
                val existing = t.transitions.firstOrNull { it.from == from?.id && it.to == to?.id }
                if (existing != null) e.selectTransition(existing) else e.select(null)
                e.submenu = Submenu.None
                e.panel = Panel.Transitions(from?.id, to?.id)
                return
            }
        }
        val cap = captionAt(p)
        if (cap != null) {
            e.selectCaption(cap.id)
            val at = time(p.x).coerceIn(cap.start, cap.start + cap.duration - e.frameTicks)
            e.seek(TimelineMath.snap(at, e.rateNum, e.rateDen), draft = false)
            return
        }
        val c = clipAt(p)
        if (c == null) {
            e.panel = null
            e.select(null)
            return
        }
        if (multiMode) {
            val cur = t.selectedClips.toMutableList()
            if (cur.contains(c.id)) cur.remove(c.id) else cur.add(c.id)
            e.selectMany(cur)
        } else {
            e.select(c.id)
        }
        val at = time(p.x).coerceIn(c.start, c.start + c.duration - e.frameTicks)
        e.seek(TimelineMath.snap(at, e.rateNum, e.rateDen), draft = false)
    }

    /** Magnetic snap adjustment (ticks) for [c] dragged by [dx] px, as the original's Snap. */
    fun snapFor(c: ClipInfo, dx: Float, e: EditorController): Long {
        val start = c.start + TimelineMath.ticksFor(dx, pxPerSecond)
        val candidates = ArrayList<Long>()
        candidates += e.playhead
        candidates += 0L
        for (lane in t.lanes) for (o in lane.clips) {
            if (o.id == c.id) continue
            candidates += o.start
            candidates += o.start + o.duration
        }
        for (m in t.markers) {
            candidates += m.start
            candidates += m.start + m.duration
        }
        val threshold = TimelineMath.ticksFor(12f * dp, pxPerSecond)
        return TimelineMath.snapAdjust(start, c.duration, candidates, threshold)
    }

    /** A dragged clip let go: free move to the lane under the finger, snapped. */
    fun drop(e: EditorController, primary: ClipInfo, drag: MoveDrag, insert: Boolean) {
        val deltaTicks = TimelineMath.ticksFor(drag.dx, pxPerSecond) + drag.snapTicks
        val primaryLaneIdx = t.lanes.indexOfFirst { l -> l.clips.any { it.id == primary.id } }
        if (primaryLaneIdx < 0) return
        val primaryLane = t.lanes[primaryLaneIdx]
        // lane shift among tracks of the primary's kind, from the finger's travel
        val kindLanes = t.lanes.withIndex().filter { it.value.isAudio == primaryLane.isAudio }
        val fingerY = tops[primaryLaneIdx] + heights[primaryLaneIdx] / 2f + drag.dy
        val targetKindPos = kindLanes.minByOrNull { abs(tops[it.index] + heights[it.index] / 2f - fingerY) } ?: return
        val shift = kindLanes.indexOf(targetKindPos) - kindLanes.indexOfFirst { it.index == primaryLaneIdx }
        val moves = ArrayList<MoveSpec>()
        for (id in drag.clips) {
            val laneIdx = t.lanes.indexOfFirst { l -> l.clips.any { it.id == id } }
            if (laneIdx < 0) continue
            val lane = t.lanes[laneIdx]
            if (lane.locked) continue
            val clip = lane.clips.first { it.id == id }
            var destLane = lane
            if (lane.isAudio == primaryLane.isAudio && shift != 0) {
                val same = t.lanes.withIndex().filter { it.value.isAudio == lane.isAudio }
                val pos = same.indexOfFirst { it.index == laneIdx }
                val destPos = (pos + shift).coerceIn(0, same.size - 1)
                destLane = same[destPos].value
            }
            if (destLane.locked) continue
            val newStart = TimelineMath.snap((clip.start + deltaTicks).coerceAtLeast(0), e.rateNum, e.rateDen)
            if (destLane.track == lane.track && newStart == clip.start) continue
            moves += MoveSpec(id, destLane.track, newStart)
        }
        if (moves.isNotEmpty()) e.moveFree(moves, insert)
    }
}

private fun DrawScope.drawTimeline(g: Geometry, ed: EditorController, measurer: androidx.compose.ui.text.TextMeasurer, trim: TrimDrag?, move: MoveDrag?) {
    val dp = g.dp
    @Suppress("UNUSED_VARIABLE") val version = ed.media.version
    val selected = ed.timeline?.selectedClips.orEmpty().toSet()
    val sel = ed.timeline?.selected
    // the timeline surface fills its whole area: lane-coloured ground, and
    // ghost rows continuing under Mix so spare height reads as empty tracks,
    // not a black hole
    drawRect(Fc.Lane, Offset(0f, g.stripH), Size(size.width, size.height - g.stripH))
    run {
        var y = g.mixTop + g.mixH + g.gap
        var row = 0
        val ghostH = 56f * dp
        while (y < size.height) {
            val hh = min(ghostH, size.height - y)
            drawRect(if (row % 2 == 0) Color(0xFF161616) else Color(0xFF101010), Offset(g.headerW, y), Size(size.width - g.headerW, hh))
            drawRect(Color(0xFF1C1C1C), Offset(0f, y), Size(g.headerW, hh))
            drawLine(Fc.Hairline, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f * dp)
            y += ghostH + g.gap
            row++
        }
    }
    // lanes + headers' lane side
    for ((i, lane) in g.t.lanes.withIndex()) {
        val top = g.tops[i]
        if (top > size.height || top + g.heights[i] < g.lanesTop) continue
        drawRect(if (lane.locked) Color(0xFF1A1A1A) else Fc.Lane, Offset(g.headerW, top), Size(size.width - g.headerW, g.heights[i]))
        if (!lane.enabled && !lane.isAudio) {
            drawRect(Color.Black.copy(alpha = 0.45f), Offset(g.headerW, top), Size(size.width - g.headerW, g.heights[i]))
        }
    }
    g.captionTop?.let { drawRect(Fc.Lane, Offset(g.headerW, it), Size(size.width - g.headerW, g.captionH)) }
    drawRect(Fc.Lane, Offset(g.headerW, g.mixTop), Size(size.width - g.headerW, g.mixH))
    for ((i, _) in g.t.lanes.withIndex()) {
        drawLine(Fc.Hairline, Offset(g.headerW, g.tops[i] + g.heights[i]), Offset(size.width, g.tops[i] + g.heights[i]), strokeWidth = 1f * dp)
    }
    drawLine(Fc.Hairline, Offset(g.headerW, g.mixTop + g.mixH), Offset(size.width, g.mixTop + g.mixH), strokeWidth = 1f * dp)
    // faint time grid through the lanes, on the ruler's step
    run {
        val sample = measurer.measure("00:00", TextStyle(fontFamily = Inter, fontSize = 11.sp)).size.width.toFloat()
        val stepTicks = TimelineMath.rulerStep(g.pxPerSecond, sample * 1.35f, ed.rateNum, ed.rateDen).ticks.coerceAtLeast(1)
        var t = (g.time(g.headerW).coerceAtLeast(0) / stepTicks) * stepTicks
        val tEnd = g.time(size.width)
        while (t <= tEnd) {
            val x = g.x(t)
            if (x >= g.headerW) drawLine(Color(0x14FFFFFF), Offset(x, g.lanesTop), Offset(x, size.height), strokeWidth = 1f * dp)
            t += stepTicks
        }
    }
    clipRect(left = g.headerW, top = g.lanesTop) {
        for (c in g.t.captions) {
            val r = g.captionRect(c) ?: continue
            if (r.right < g.headerW || r.left > size.width) continue
            drawCaption(c, r, c.id == ed.selectedCaption, dp, measurer)
        }
        for ((i, lane) in g.t.lanes.withIndex()) {
            for (c in lane.clips) {
                var r = g.rectOf(i, c)
                if (trim?.clip == c.id) {
                    val d = (trim.delta.toDouble() / TPS * g.pxPerSecond).toFloat()
                    r = if (trim.head) r.copy(left = min(r.left + d, r.right - 2 * dp)) else r.copy(right = max(r.right + d, r.left + 2 * dp))
                }
                if (move != null && c.id in move.clips) {
                    drawRoundRect(Color.White.copy(alpha = 0.08f), r.topLeft, r.size, CornerRadius(4 * dp))
                    continue
                }
                if (r.right < g.headerW || r.left > size.width) continue
                drawClip(ed, lane, c, r, c.id in selected, c.id == sel, dp, measurer)
                if (c.id == sel) drawLevelLine(g, c, r, dp)
            }
        }
        // transitions between main-track clips, and the ends
        for ((from, to, at) in g.boundaries()) {
            val r = g.markerRect(from, to, at) ?: continue
            if (r.right < g.headerW || r.left > size.width) continue
            if (sel != null && (from?.id == sel || to?.id == sel)) continue
            val tr = g.t.transitions.firstOrNull { it.from == from?.id && it.to == to?.id }
            val isSel = tr != null && tr.id == ed.timeline?.selectedTransition
            drawRoundRect(Fc.TransitionMark, r.topLeft, r.size, CornerRadius(4 * dp))
            drawRoundRect(if (isSel) Color.White else Fc.TransitionMark, r.topLeft, r.size, CornerRadius(4 * dp), style = Stroke(1 * dp))
            val icon = if (tr != null) Glyphs.Transition else Glyphs.NoTransition
            val s = 16 * dp
            withTransform({ translate(r.center.x - s / 2, r.center.y - s / 2) }) {
                (icon as io.github.artcraftandroid.filmcraft.ui.Glyph.Drawn).draw(this.drawContextScope(s), Color.White)
            }
        }
        // the moving clips' ghosts, snapped, over everything they pass
        if (move != null) {
            val snapPx = (move.snapTicks.toDouble() / TPS * g.pxPerSecond).toFloat()
            for ((i, lane) in g.t.lanes.withIndex()) {
                for (c in lane.clips) {
                    if (c.id !in move.clips) continue
                    val r = g.rectOf(i, c).translate(move.dx + snapPx, move.dy)
                    drawClip(ed, lane, c, r, true, c.id == move.primary, dp, measurer, alpha = 0.85f)
                }
            }
            if (move.snapTicks != 0L) {
                val primary = g.t.lanes.flatMap { it.clips }.firstOrNull { it.id == move.primary }
                if (primary != null) {
                    val at = primary.start + TimelineMath.ticksFor(move.dx, g.pxPerSecond) + move.snapTicks
                    val x = g.x(at)
                    drawLine(Color(0xFFFFCC00), Offset(x, g.lanesTop), Offset(x, size.height), strokeWidth = 1.5f * dp)
                }
            }
        }
    }
    drawRuler(g, ed, measurer)
    // the playhead, free over the lanes
    if (ed.duration > 0) {
        val px = g.x(ed.playhead)
        if (px in g.headerW..size.width) {
            val top = g.stripH
            drawRect(Color.Black.copy(alpha = 0.55f), Offset(px - 2 * dp, top), Size(4 * dp, size.height - top))
            drawRect(Color.White, Offset(px - 1 * dp, top), Size(2 * dp, size.height - top))
            val flag = Path().apply {
                moveTo(px - 7 * dp, g.stripH)
                lineTo(px + 7 * dp, g.stripH)
                lineTo(px + 7 * dp, g.stripH + 7 * dp)
                lineTo(px, g.stripH + 13 * dp)
                lineTo(px - 7 * dp, g.stripH + 7 * dp)
                close()
            }
            drawPath(flag, Color.White)
        }
    }
    // header column edge
    drawRect(Fc.Hairline, Offset(g.headerW - 0.5f * dp, g.stripH), Size(1 * dp, size.height - g.stripH))
}

private fun DrawScope.drawLevelLine(g: Geometry, c: ClipInfo, r: Rect, dp: Float) {
    val y = g.levelLineY(c, r) ?: return
    val color = if (c.kind == ClipKind.AUDIO) Color(0xFF19D979) else Color(0xFF6BC7FF)
    drawLine(color, Offset(max(r.left, g.headerW), y), Offset(min(r.right, size.width), y), strokeWidth = 1.5f * dp)
    drawCircle(color, 5f * dp, Offset(r.center.x.coerceIn(g.headerW + 6 * dp, size.width - 6 * dp), y))
    drawCircle(Color.Black, 2f * dp, Offset(r.center.x.coerceIn(g.headerW + 6 * dp, size.width - 6 * dp), y))
}

private fun DrawScope.drawCaption(c: CaptionInfo, r: Rect, selected: Boolean, dp: Float, measurer: androidx.compose.ui.text.TextMeasurer) {
    val colors = if (selected) Fc.CaptionClipSelected else Fc.CaptionClip
    val corner = CornerRadius(4 * dp)
    drawRoundRect(colors.fill, r.topLeft, r.size, corner)
    clipRect(left = max(r.left, 0f), top = r.top, right = min(r.right, size.width), bottom = r.bottom) {
        val lay = measurer.measure(c.text.replace('\n', ' '), TextStyle(fontFamily = Inter, fontSize = 11.sp, color = colors.content), maxLines = 1)
        drawText(lay, topLeft = Offset(max(r.left, 0f) + 6 * dp, r.top + (r.height - lay.size.height) / 2f))
    }
    if (selected) {
        drawRoundRect(Color.White, r.topLeft + Offset(dp, dp), Size(r.width - 2 * dp, r.height - 2 * dp), corner, style = Stroke(2 * dp))
    } else {
        drawRoundRect(colors.ring, r.topLeft + Offset(0.5f * dp, 0.5f * dp), Size(r.width - dp, r.height - dp), corner, style = Stroke(1 * dp))
    }
}

/** A [DrawScope] sized [s] for a glyph (glyphs draw on their own size). */
private fun DrawScope.drawContextScope(s: Float): DrawScope = object : DrawScope by this {
    override val size: Size get() = Size(s, s)
}

/**
 * A clip as the original paints it: name band on top (with the "fx" badge at
 * its end), filmstrip under it for picture, waveform for sound.
 */
private fun DrawScope.drawClip(
    ed: EditorController,
    lane: LaneInfo,
    c: ClipInfo,
    r: Rect,
    selected: Boolean,
    primary: Boolean,
    dp: Float,
    measurer: androidx.compose.ui.text.TextMeasurer,
    alpha: Float = 1f,
) {
    val colors = when {
        c.kind == ClipKind.MISSING -> Fc.MissingClip
        c.kind == ClipKind.TEXT -> if (selected) Fc.TextClipSelected else Fc.TextClip
        c.kind == ClipKind.AUDIO -> if (c.muted) Fc.MutedClip else Fc.AudioClip
        c.kind == ClipKind.BLANK -> Fc.BlankClip
        c.hasAudio && !c.muted -> Fc.VideoClip
        else -> Fc.SilentVideoClip
    }
    val corner = CornerRadius(4 * dp)
    val path = Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(r, corner)) }
    val bandH = min(18f * dp, r.height * 0.42f)
    clipPath(path) {
        drawRect(colors.fill.copy(alpha = alpha), r.topLeft, r.size)
        val inset = 1 * dp
        // filmstrip under the name band
        if (c.kind == ClipKind.VIDEO || c.kind == ClipKind.IMAGE) {
            val stripTop = r.top + bandH
            val stripH = (r.height - bandH - inset).coerceAtLeast(4f)
            val aspect = if (c.mediaHeight.toInt() > 0) c.mediaWidth.toFloat() / c.mediaHeight.toFloat() else 16f / 9f
            val tileW = (stripH * aspect).coerceAtLeast(8 * dp)
            val first = floor((max(0f, -r.left) / tileW).toDouble()).toInt()
            var i = first
            while (true) {
                val x = r.left + i * tileW
                if (x > size.width || x > r.right) break
                val secondsIn = (i * tileW / ed.pxPerSecond).toDouble() * c.speed
                val mediaSecond = c.sourceIn.toDouble() / TPS + secondsIn
                val bmp = ed.media.frame(c.path, mediaSecond, stripH.roundToInt().coerceAtLeast(16), c.kind == ClipKind.IMAGE)
                if (bmp != null) {
                    val src = centerCrop(bmp.width, bmp.height, tileW, stripH)
                    drawImage(
                        bmp.asImageBitmapCached(),
                        srcOffset = androidx.compose.ui.unit.IntOffset(src.left.roundToInt(), src.top.roundToInt()),
                        srcSize = androidx.compose.ui.unit.IntSize(src.width.roundToInt().coerceAtLeast(1), src.height.roundToInt().coerceAtLeast(1)),
                        dstOffset = androidx.compose.ui.unit.IntOffset(x.roundToInt(), stripTop.roundToInt()),
                        dstSize = androidx.compose.ui.unit.IntSize(tileW.roundToInt().coerceAtLeast(1), stripH.roundToInt().coerceAtLeast(1)),
                        alpha = alpha,
                    )
                } else {
                    drawRect(Fc.ThumbPlaceholder, Offset(x, stripTop), Size(tileW - 1 * dp, stripH))
                }
                i++
            }
        }
        // waveform under the name band (audio clips; picture's sound is on its own track)
        if (c.kind == ClipKind.AUDIO) {
            val top = r.top + bandH
            val bottom = r.bottom - inset
            val wave = if (c.muted) Fc.MutedWave else Fc.AudioWave
            drawWave(ed, c, r.left, r.right, top, bottom, wave, selected, dp)
        }
        // name band
        drawRect(colors.fill.copy(alpha = alpha), r.topLeft, Size(r.width, bandH))
        val label = when (c.kind) {
            ClipKind.TEXT -> c.text.replace('\n', ' ')
            ClipKind.AUDIO -> when {
                c.voiceover -> "● " + c.name
                c.speech && c.text.isNotBlank() -> "“" + c.text.trim().replace('\n', ' ') + "”"
                else -> c.name
            }
            ClipKind.MISSING -> "Missing media"
            else -> c.name
        }
        if (label.isNotBlank() && r.width > 24 * dp) {
            val lay = measurer.measure(label, TextStyle(fontFamily = Inter, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = colors.content), maxLines = 1)
            clipRect(left = max(r.left, 0f), top = r.top, right = min(r.right - if (c.hasFx) 22 * dp else 2 * dp, size.width), bottom = r.top + bandH) {
                drawText(lay, topLeft = Offset(max(r.left, 0f) + 6 * dp, r.top + (bandH - lay.size.height) / 2f))
            }
        }
        // the fx badge at the end of the name band, as the original
        if (c.hasFx && r.width > 30 * dp) {
            val lay = measurer.measure("fx", TextStyle(fontFamily = Inter, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color(0xFFFFCC00)), maxLines = 1)
            drawText(lay, topLeft = Offset(min(r.right, size.width) - lay.size.width - 5 * dp, r.top + (bandH - lay.size.height) / 2f))
        }
    }
    if (selected) {
        drawRoundRect(Color.White, r.topLeft + Offset(0.5f * dp, 0.5f * dp), Size(r.width - dp, r.height - dp), corner, style = Stroke(if (primary) 2f * dp else 1.2f * dp))
        if (primary) {
            val hw = 12 * dp
            drawHandle(Rect(r.left - hw, r.top, r.left, r.bottom), left = true, dp)
            drawHandle(Rect(r.right, r.top, r.right + hw, r.bottom), left = false, dp)
            val label = TimelineMath.badge(c.duration)
            val lay = measurer.measure(label, TextStyle(fontFamily = Inter, fontSize = 13.sp, color = Color(0xFF6BC7FF)))
            val bw = lay.size.width + 8 * dp
            val bx = min(r.right, size.width) - bw - 4 * dp
            if (bx > r.left + 4 * dp) {
                drawRoundRect(Color(0xCC0E1A22), Offset(bx, r.top + bandH + 3 * dp), Size(bw, lay.size.height + 2 * dp), CornerRadius(4 * dp))
                drawText(lay, topLeft = Offset(bx + 4 * dp, r.top + bandH + 4 * dp))
            }
        }
    } else {
        drawRoundRect(colors.ring, r.topLeft + Offset(0.5f * dp, 0.5f * dp), Size(r.width - dp, r.height - dp), CornerRadius(4 * dp), style = Stroke(1 * dp))
    }
    @Suppress("UNUSED_EXPRESSION") lane
}

private fun DrawScope.drawHandle(r: Rect, left: Boolean, dp: Float) {
    val radius = 4 * dp
    val path = Path().apply {
        addRoundRect(
            androidx.compose.ui.geometry.RoundRect(
                r,
                topLeft = CornerRadius(if (left) radius else 0f),
                bottomLeft = CornerRadius(if (left) radius else 0f),
                topRight = CornerRadius(if (left) 0f else radius),
                bottomRight = CornerRadius(if (left) 0f else radius),
            ),
        )
    }
    drawPath(path, Color.White)
    val gh = min(20 * dp, r.height * 0.5f)
    drawRoundRect(Fc.Grip, Offset(r.center.x - 1.5f * dp, r.center.y - gh / 2), Size(3 * dp, gh), CornerRadius(1.5f * dp))
}

private fun DrawScope.drawWave(ed: EditorController, c: ClipInfo, left: Float, right: Float, top: Float, bottom: Float, colors: Fc.WaveColors, selected: Boolean, dp: Float) {
    val peaks = if (c.path.isNotEmpty()) ed.media.wave(c.item.toLong(), c.path, c.mediaDuration) else null
    val fill = if (selected) colors.fillSelected else colors.fill
    val line = if (selected) colors.lineSelected else colors.line
    val mid = (top + bottom) / 2f
    if (peaks == null || peaks.isEmpty()) {
        drawLine(fill.copy(alpha = 0.5f), Offset(left, mid), Offset(right, mid), strokeWidth = 1.5f * dp)
        return
    }
    val h = bottom - top
    val x0 = max(left, 0f)
    val x1 = min(right, size.width)
    if (x1 <= x0) return
    val step = 2f
    val gain = c.volume.coerceIn(0.0, 2.0)
    // sample first, then normalise to this clip's loudest sampled peak
    // (display only) so quiet speech still fills the clip like the original
    val values = ArrayList<Float>()
    var x = x0
    var peak = 0.0
    while (x <= x1) {
        val secs = ((x - left) / ed.pxPerSecond).toDouble() * c.speed + c.sourceIn.toDouble() / TPS
        val i = (secs * MediaCache.WAVE_RATE).toInt().coerceIn(0, peaks.size - 1)
        val v = (peaks[i] * gain).coerceIn(0.0, 1.0)
        if (v > peak) peak = v
        values += v.toFloat()
        x += step
    }
    val norm = if (peak > 0.02) 1.0 / peak else 1.0
    val path = Path()
    val outline = Path()
    values.forEachIndexed { idx, raw ->
        val px = x0 + idx * step
        val v = sqrt((raw * norm).coerceIn(0.0, 1.0)).toFloat()
        val y = mid - v * h * 0.46f
        if (idx == 0) { path.moveTo(px, y); outline.moveTo(px, y) } else { path.lineTo(px, y); outline.lineTo(px, y) }
    }
    for (idx in values.indices.reversed()) {
        val px = x0 + idx * step
        val v = sqrt((values[idx] * norm).coerceIn(0.0, 1.0)).toFloat()
        path.lineTo(px, mid + v * h * 0.46f)
    }
    path.close()
    drawLine(fill.copy(alpha = 0.45f), Offset(x0, mid), Offset(x1, mid), strokeWidth = 1f * dp)
    drawPath(path, fill)
    drawPath(outline, line, style = Stroke(0.8f * dp))
}


private fun markerFlagColor(name: String): Color = when (name.lowercase()) {
    "red", "rose" -> Color(0xFFFC432E)
    "orange", "mango" -> Color(0xFFFF9500)
    "yellow" -> Color(0xFFFFCC00)
    "blue", "cerulean" -> Color(0xFF0A84FF)
    "purple", "violet", "iris", "lavender" -> Color(0xFFBF5AF2)
    else -> Color(0xFF30D158)
}

/** The ruler: timecode labels, ticks, in/out range and coloured markers, as the original. */
private fun DrawScope.drawRuler(g: Geometry, ed: EditorController, measurer: androidx.compose.ui.text.TextMeasurer) {
    val dp = g.dp
    val top = g.stripH
    drawRect(Fc.PanelBand, Offset(0f, top), Size(size.width, g.rulerH))
    drawRect(Fc.Panel, Offset(0f, top), Size(g.headerW, g.rulerH))
    drawLine(Fc.Hairline, Offset(0f, top + g.rulerH - 0.5f * dp), Offset(size.width, top + g.rulerH - 0.5f * dp), strokeWidth = 1f * dp)
    val labelStyle = TextStyle(fontFamily = Inter, fontSize = 11.sp, color = Fc.RulerLabel, fontFeatureSettings = "tnum")
    val sample = measurer.measure("00:00", labelStyle).size.width.toFloat()
    val step = TimelineMath.rulerStep(g.pxPerSecond, sample * 1.35f, ed.rateNum, ed.rateDen)
    val stepTicks = step.ticks.coerceAtLeast(1)
    val tStart = g.time(g.headerW).coerceAtLeast(0)
    val tEnd = g.time(size.width)
    // in/out range
    val markIn = g.t.markIn
    val markOut = g.t.markOut
    if (markIn != null && markOut != null && markOut > markIn) {
        val l = max(g.x(markIn), g.headerW)
        val r = min(g.x(markOut), size.width)
        if (r > l) drawRect(Fc.Accent.copy(alpha = 0.35f), Offset(l, top + g.rulerH - 5 * dp), Size(r - l, 5 * dp))
    }
    var t = (tStart / stepTicks) * stepTicks
    while (t <= tEnd) {
        val x = g.x(t)
        if (x >= g.headerW) {
            val lay = measurer.measure(TimelineMath.rulerLabel(t, step, ed.rateNum, ed.rateDen), labelStyle)
            drawText(lay, topLeft = Offset(x + 3 * dp, top + 3 * dp))
            drawLine(Fc.RulerTick, Offset(x, top + g.rulerH - 7 * dp), Offset(x, top + g.rulerH), strokeWidth = 1f * dp)
            val half = g.x(t + stepTicks / 2)
            if (half in g.headerW..size.width) {
                drawLine(Fc.RulerTick, Offset(half, top + g.rulerH - 4 * dp), Offset(half, top + g.rulerH), strokeWidth = 1f * dp)
            }
        }
        t += stepTicks
    }
    // render bar (Package 7): green rendered, yellow/red needs rendering,
    // a thin strip at the top of the ruler like the original
    for (span in ed.renderBarInfo?.spans.orEmpty()) {
        val color = when (span.state) {
            "green" -> Color(0xFF3FA34D)
            "yellow" -> Color(0xFFE3B505)
            "red" -> Color(0xFFD64545)
            else -> null
        } ?: continue
        val l = max(g.x(span.start), g.headerW)
        val r = min(g.x(span.end), size.width)
        if (r > l) drawRect(color, Offset(l, top), Size(r - l, 4 * dp))
    }
    // coloured markers: flag + range
    for (m in g.t.markers) {
        val x = g.x(m.start)
        if (x < g.headerW - 12 * dp || x > size.width) continue
        val color = markerFlagColor(m.color)
        if (m.duration > 0) {
            val r = min(g.x(m.start + m.duration), size.width)
            if (r > max(x, g.headerW)) drawRect(color.copy(alpha = 0.4f), Offset(max(x, g.headerW), top + g.rulerH - 5 * dp), Size(r - max(x, g.headerW), 5 * dp))
        }
        val flag = Path().apply {
            moveTo(x, top + 3 * dp)
            lineTo(x + 10 * dp, top + 3 * dp)
            lineTo(x + 7 * dp, top + 8 * dp)
            lineTo(x + 10 * dp, top + 13 * dp)
            lineTo(x, top + 13 * dp)
            close()
        }
        drawPath(flag, color)
        drawLine(color, Offset(x, top + 3 * dp), Offset(x, top + g.rulerH), strokeWidth = 1.2f * dp)
    }
    // the playhead's timecode in the header corner
    val now = timecode(ed.playhead, ed.rateNum, ed.rateDen, Color.White, true)
    val nowLay = measurer.measure(now, TextStyle(fontFamily = Inter, fontSize = 13.sp, fontFeatureSettings = "tnum"))
    drawText(nowLay, topLeft = Offset(10 * dp, top + (g.rulerH - nowLay.size.height) / 2f))
}

/** "0:04" with the frames after it in smaller type ("0:04 12"). */
fun timecode(ticks: Long, num: Long, den: Long, color: Color, bold: Boolean) = buildAnnotatedString {
    withStyle(SpanStyle(color = color, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal)) {
        append(TimelineMath.clock(ticks))
    }
    withStyle(SpanStyle(color = color, fontSize = 10.5.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal)) {
        append(" ")
        append(TimelineMath.frameOfSecond(ticks, num, den))
    }
}

private fun centerCrop(w: Int, h: Int, dw: Float, dh: Float): Rect {
    val s = max(dw / w, dh / h)
    val cw = dw / s
    val ch = dh / s
    return Rect((w - cw) / 2f, (h - ch) / 2f, (w + cw) / 2f, (h + ch) / 2f)
}

private val imageBitmaps = java.util.WeakHashMap<android.graphics.Bitmap, androidx.compose.ui.graphics.ImageBitmap>()

private fun android.graphics.Bitmap.asImageBitmapCached(): androidx.compose.ui.graphics.ImageBitmap =
    synchronized(imageBitmaps) { imageBitmaps.getOrPut(this) { this.asImageBitmap() } }
