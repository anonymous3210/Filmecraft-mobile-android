package io.github.artcraftandroid.filmcraft.ui.export

import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.artcraftandroid.filmcraft.core.ExportQuality
import io.github.artcraftandroid.filmcraft.engine.toBitmap
import io.github.artcraftandroid.filmcraft.ui.AppViewModel
import io.github.artcraftandroid.filmcraft.ui.ExportPhase
import io.github.artcraftandroid.filmcraft.ui.Fc
import io.github.artcraftandroid.filmcraft.ui.FcIconButton
import io.github.artcraftandroid.filmcraft.ui.FcType
import io.github.artcraftandroid.filmcraft.ui.GlyphIcon
import io.github.artcraftandroid.filmcraft.ui.LucideIcons
import io.github.artcraftandroid.filmcraft.ui.PrimaryButton
import io.github.artcraftandroid.filmcraft.ui.SelectChip
import io.github.artcraftandroid.filmcraft.ui.ToolPanel
import io.github.artcraftandroid.filmcraft.ui.glyph
import kotlinx.coroutines.withContext

/** The formats the Export screen offers, in the order they are shown. */
private val EXPORT_FORMATS = listOf(
    Triple("h264", "H.264", "H.264 + AAC, for sharing"),
    Triple("prores", "ProRes", "Apple ProRes 422 HQ + PCM"),
    Triple("mxf-op1a", "ProRes MXF", "MXF OP1a, ProRes + PCM"),
    Triple("dnxhr-hq", "DNxHR HQ", "MXF OP1a, DNxHR HQ + PCM · max 1080p30, 1m05s"),
    Triple("png", "PNG", "One PNG per frame, zipped"),
    Triple("gif", "GIF", "Animated GIF"),
    Triple("wav", "WAV", "The mix as WAV"),
)

/** Export: the poster, settings and the button; then progress, then the finished video. */
@Composable
fun ExportScreen(vm: AppViewModel) {
    val ed = vm.editor ?: return
    val phase = vm.exportPhase
    BackHandler {
        when {
            vm.exportSheet -> vm.exportSheet = false
            phase is ExportPhase.Running -> vm.cancelExport()
            phase is ExportPhase.Done -> vm.finishExport()
            else -> vm.back()
        }
    }
    // the screen stays on while the video is made
    val view = LocalView.current
    DisposableEffect(phase is ExportPhase.Running) {
        view.keepScreenOn = phase is ExportPhase.Running
        onDispose { view.keepScreenOn = false }
    }
    val t = ed.timeline
    val aspect = if (t != null && t.height.toInt() > 0) t.width.toFloat() / t.height.toFloat() else 9f / 16f
    val poster by produceState<ImageBitmap?>(null, t?.revision) {
        value = withContext(ed.engine.thumbnails) { runCatching { ed.engine.session.renderer().frame(0, 720u, false, null).toBitmap()?.asImageBitmap() }.getOrNull() }
    }
    Box(Modifier.fillMaxSize().background(Fc.Layer1).testTag("screen_export")) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                FcIconButton(LucideIcons.X.glyph(), if (phase is ExportPhase.Running) "Cancel export" else "Close", {
                    when (phase) {
                        is ExportPhase.Running -> vm.cancelExport()
                        is ExportPhase.Done -> vm.finishExport()
                        else -> vm.back()
                    }
                }, modifier = Modifier.testTag("export_close_button"))
                Text(
                    when (phase) {
                        is ExportPhase.Running -> "Exporting…"
                        is ExportPhase.Done -> "Ready to share"
                        else -> "Export"
                    },
                    style = FcType.PanelTitle,
                    color = Fc.Title,
                    modifier = Modifier.testTag("export_title"),
                )
            }
            Box(Modifier.weight(1f).fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 4.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.aspectRatio(aspect, matchHeightConstraintsFirst = aspect < 1f).clip(RoundedCornerShape(12.dp)).background(Fc.Black)) {
                    if (phase is ExportPhase.Done && phase.playable) {
                        AndroidView(
                            factory = { ctx ->
                                VideoView(ctx).apply {
                                    setVideoPath(phase.path)
                                    setOnPreparedListener { it.isLooping = true; start() }
                                    setOnClickListener { if (isPlaying) pause() else start() }
                                }
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        poster?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
                    }
                }
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = 36.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when (phase) {
                    ExportPhase.Settings -> {
                        Row(
                            Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(12.dp)).background(Fc.Raised).clickable(role = Role.Button) { vm.exportSheet = true }.padding(horizontal = 16.dp).testTag("export_settings_row"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Export settings", style = FcType.Label, color = Fc.Body, modifier = Modifier.weight(1f))
                            GlyphIcon(LucideIcons.ChevronRight.glyph(), Fc.Body, size = 20.dp)
                        }
                        val s = vm.exportSettings
                        val dnxhrBlocked = s.format == "dnxhr-hq" && vm.dnxhrBlockReason != null
                        PrimaryButton(
                            when (s.format) {
                                "wav" -> "Export audio"
                                "png" -> "Export frames"
                                else -> "Export video"
                            },
                            { vm.startExport() },
                            enabled = !dnxhrBlocked,
                            tag = "export_button",
                        )
                        if (dnxhrBlocked) {
                            Text(vm.dnxhrBlockReason ?: "", style = FcType.BodySmall, color = Fc.Negative, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                        }
                    }
                    is ExportPhase.Running -> {
                        Text("${Math.round(phase.progress * 100)}%", style = FcType.Header, color = Fc.Title, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                        LinearProgressIndicator(progress = { phase.progress }, color = Fc.Accent, trackColor = Fc.SliderOff, modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape))
                        Text("Keep FilmCraft open until your video is ready.", style = FcType.BodySmall, color = Fc.Detail, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                    }
                    is ExportPhase.Done -> {
                        Text(phase.note, style = FcType.BodySmall, color = Fc.Detail, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                        PrimaryButton("Share", { vm.share(phase.uri, phase.mime) }, tag = "export_share_button")
                    }
                    is ExportPhase.Failed -> {
                        Text(phase.message, style = FcType.Body, color = Fc.Negative, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                        PrimaryButton("Try again", { vm.startExport() })
                    }
                }
            }
        }
        if (vm.exportSheet && phase == ExportPhase.Settings) {
            Box(Modifier.fillMaxSize().background(Fc.SheetScrim).clickable { vm.exportSheet = false }, contentAlignment = Alignment.BottomCenter) {
                Box(Modifier.clickable(enabled = false) {}) { SettingsSheet(vm) }
            }
        }
    }
}

@Composable
private fun SettingsSheet(vm: AppViewModel) {
    val s = vm.exportSettings
    val plan = vm.exportPlan()
    val ed = vm.editor
    var tab by remember(vm.exportSheet) { mutableStateOf(0) }
    // DNxHR HQ's availability follows the chosen resolution and frame
    // rate on this very screen: re-check whenever they change.
    LaunchedEffect(s, vm.exportSheet) { vm.refreshDnxhrAvailability() }
    val titles = listOf("Export settings", "Interchange", "Render previews", "Import media")
    ToolPanel(titles[tab], { vm.exportSheet = false }, tag = "export_settings_sheet") {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for ((i, label) in listOf("Export", "Interchange", "Render", "Import").withIndex()) {
                SelectChip(label, tab == i, { tab = i }, tag = "export_sheet_tab_$label")
            }
        }
        Spacer(Modifier.height(16.dp))
        when (tab) {
            0 -> ExportTab(vm, s, plan)
            1 -> if (ed != null) InterchangeTab(ed)
            2 -> if (ed != null) RenderTab(ed)
            else -> if (ed != null) ImportTab(ed)
        }
    }
}

@Composable
private fun ExportTab(vm: AppViewModel, s: io.github.artcraftandroid.filmcraft.core.ExportSettings, plan: io.github.artcraftandroid.filmcraft.core.ExportPlan?) {
    Column(Modifier.fillMaxWidth().heightIn(max = 560.dp).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) {
        Text("Format", style = FcType.Label, color = Fc.Body)
        Spacer(Modifier.height(13.dp))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((id, label, _) in EXPORT_FORMATS) {
                val dnxhrBlocked = id == "dnxhr-hq" && vm.dnxhrBlockReason != null
                SelectChip(
                    label, s.format == id,
                    { if (!dnxhrBlocked) vm.exportSettings = s.copy(format = id) },
                    tag = "export_format_$id", enabled = !dnxhrBlocked,
                )
            }
        }
        if (s.format == "dnxhr-hq") {
            Spacer(Modifier.height(13.dp))
            val blocked = vm.dnxhrBlockReason
            Text(
                blocked ?: EXPORT_FORMATS.first { it.first == "dnxhr-hq" }.third,
                style = FcType.BodySmall, color = if (blocked != null) Fc.Negative else Fc.Detail,
            )
        }
        if (s.format != "wav") {
            Spacer(Modifier.height(39.dp))
            Text("Resolution", style = FcType.Label, color = Fc.Body)
            Spacer(Modifier.height(13.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((label, v) in listOf("720" to 720u, "1080" to 1080u, "4K" to 2160u)) {
                    SelectChip(label, s.shortSide == v, { vm.exportSettings = s.copy(shortSide = v) }, tag = "export_resolution_$label")
                }
            }
            Spacer(Modifier.height(39.dp))
            Text("Frame rate", style = FcType.Label, color = Fc.Body)
            Spacer(Modifier.height(13.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (f in listOf(24u, 25u, 30u, 50u, 60u)) SelectChip("$f", s.fps == f, { vm.exportSettings = s.copy(fps = f) }, tag = "export_fps_$f")
            }
        }
        if (s.format == "h264") {
            Spacer(Modifier.height(39.dp))
            Text("Quality", style = FcType.Label, color = Fc.Body)
            Spacer(Modifier.height(13.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((label, q) in listOf("Low" to ExportQuality.LOW, "Medium" to ExportQuality.MEDIUM, "High" to ExportQuality.HIGH)) {
                    SelectChip(label, s.quality == q, { vm.exportSettings = s.copy(quality = q) }, tag = "export_quality_$label")
                }
            }
        }
        Spacer(Modifier.height(27.dp))
        Text(
            "Estimated file size: " + (plan?.let { "%.2f MB".format(it.estimatedBytes.toDouble() / 1_000_000) } ?: "–"),
            style = FcType.Label,
            color = Fc.Body,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
        )
    }
}

@Suppress("unused")
private val w = Modifier.width(1.dp)
