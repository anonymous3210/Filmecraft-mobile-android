package io.github.artcraftandroid.filmcraft.ui.export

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.filmcraft.core.FormatInfo
import io.github.artcraftandroid.filmcraft.ui.Fc
import io.github.artcraftandroid.filmcraft.ui.FcSize
import io.github.artcraftandroid.filmcraft.ui.FcType
import io.github.artcraftandroid.filmcraft.ui.editor.EditorController

private val fmtPad = Modifier.padding(horizontal = FcSize.PanelPadding)

@Composable
private fun FmtChip(label: String, tag: String? = null, onClick: () -> Unit) {
    Box(
        Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
            .border(1.dp, Fc.Divider, RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .then(if (tag != null) Modifier.testTag(tag) else Modifier)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, style = FcType.Label.copy(fontSize = 14.sp), color = Fc.Body, maxLines = 1) }
}

@Composable
private fun FmtChipRow(content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = FcSize.PanelPadding),
        horizontalArrangement = Arrangement.spacedBy(8.dp), content = content,
    )
}

@Composable
private fun FmtRow(f: FormatInfo, action: String, tag: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .testTag(tag).padding(horizontal = FcSize.PanelPadding, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(f.label, style = FcType.Label, color = Fc.Title, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(f.note, style = FcType.BodySmall, color = Fc.Detail, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Text(action, style = FcType.Label, color = Fc.Accent, maxLines = 1)
    }
}

@Composable
private fun FmtHeader(text: String) {
    Text(text, style = FcType.Label, color = Fc.Secondary, modifier = fmtPad.padding(top = 12.dp, bottom = 4.dp))
}

/**
 * Interchange, render previews and media import — moved here from the
 * old Formats panel in the editor: they belong with export, on the
 * Export screen, not in the middle of editing video. EDL stays out
 * by Ana's decision.
 *
 * NOTE (crash fix, 0.1.4): these tabs must NOT have their own
 * verticalScroll. ToolPanel already scrolls its content, so a nested
 * vertically-scrollable Column is measured with infinite height and
 * Compose throws ("vertically scrollable component was measured with
 * an infinity maximum height constraints") the moment the tab opens —
 * that is what crashed the app on Interchange/Render/Import in 0.1.3.
 * The Export tab survived only because it caps its height at 560 dp.
 * Keep these columns plain; the panel does the scrolling.
 */
@Composable
fun InterchangeTab(ed: EditorController) {
    val formats by produceState<List<FormatInfo>>(emptyList()) {
        value = runCatching { ed.engine.command { exportFormats() } }.getOrDefault(emptyList())
    }
    Column(Modifier.fillMaxWidth()) {
        FmtHeader("Export interchange")
        for (f in formats.filter { it.kind == "interchange" }) {
            FmtRow(f, "Export…", "fmt_interchange_${f.id}") { ed.interchangeExport(f) }
        }
        HorizontalDivider(color = Fc.Divider, modifier = fmtPad.padding(vertical = 8.dp))
        FmtHeader("Import interchange")
        Row(fmtPad, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FmtChip("Import XML/FCPXML/OTIO/AAF/OMF…", tag = "fmt_import_interchange") { ed.formatImport() }
        }
        Text(
            "An invalid file shows a clear error and changes nothing.",
            style = FcType.BodySmall, color = Fc.Detail, modifier = fmtPad.padding(top = 8.dp),
        )
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
fun RenderTab(ed: EditorController) {
    LaunchedEffect(Unit) { ed.refreshRenderBar() }
    Column(Modifier.fillMaxWidth()) {
        val bar = ed.renderBarInfo
        FmtHeader("Render previews")
        Text(
            when {
                bar == null -> "Reading the render bar…"
                bar.files == 0u -> "No preview files yet. Green = rendered, yellow/red = needs rendering."
                else -> "${bar.files} preview file${if (bar.files == 1u) "" else "s"} in the cache. The bar above the ruler shows green/yellow/red."
            },
            style = FcType.BodySmall, color = Fc.Detail, modifier = fmtPad,
        )
        Spacer(Modifier.height(8.dp))
        FmtChipRow {
            FmtChip("Render previews", tag = "fmt_render") { ed.renderPreviews() }
            FmtChip("Delete render files", tag = "fmt_delete_render") { ed.deleteRenderFiles() }
        }
        JobsList(ed)
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
fun ImportTab(ed: EditorController) {
    Column(Modifier.fillMaxWidth()) {
        FmtHeader("Import media")
        val exts by produceState("") {
            value = runCatching { ed.engine.command { importableExtensions() } }.getOrDefault("")
        }
        FmtChipRow {
            FmtChip("Import file…", tag = "fmt_import_file") { ed.formatImport() }
            FmtChip("Image sequence folder…", tag = "fmt_import_sequence") { ed.imageSequenceImport() }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "The engine decodes MXF, MPEG-TS, Matroska/WebM (VP8/VP9), AV1, ProRes, H.264/HEVC, APV and more. Recognised extensions: $exts",
            style = FcType.BodySmall, color = Fc.Detail, modifier = fmtPad,
        )
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
fun JobsList(ed: EditorController) {
    if (ed.formatJobs.isEmpty()) return
    HorizontalDivider(color = Fc.Divider, modifier = fmtPad.padding(vertical = 8.dp))
    FmtHeader("Background jobs")
    for (j in ed.formatJobs.asReversed()) {
        Column(Modifier.fillMaxWidth().padding(horizontal = FcSize.PanelPadding, vertical = 6.dp).testTag("fmt_job_${j.job}")) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(j.label, style = FcType.Label, color = Fc.Title, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    when {
                        j.error == "cancelled" -> "Cancelled"
                        j.error != null -> "Failed"
                        j.finished -> "Done"
                        else -> "${(j.progress * 100).toInt()}%"
                    },
                    style = FcType.BodySmall,
                    color = if (j.error != null && j.error != "cancelled") Fc.Negative else Fc.Detail,
                )
                if (!j.finished) {
                    Box(
                        Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                            .clickable(role = Role.Button) { ed.cancelFormatJob(j.job) }
                            .testTag("fmt_cancel_${j.job}").padding(horizontal = 12.dp, vertical = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text("Cancel", style = FcType.Label, color = Fc.Negative) }
                }
            }
            if (!j.finished) {
                LinearProgressIndicator(
                    progress = { j.progress.coerceIn(0f, 1f) },
                    color = Fc.Accent, trackColor = Fc.SliderOff,
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                )
            }
            if (j.error != null && j.error != "cancelled") {
                Text(j.error, style = FcType.BodySmall, color = Fc.Negative, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
