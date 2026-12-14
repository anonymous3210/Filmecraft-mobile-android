package io.github.artcraftandroid.filmcraft.ui.editor

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.filmcraft.core.ProjInfo
import io.github.artcraftandroid.filmcraft.core.ProjItemInfo
import io.github.artcraftandroid.filmcraft.ui.Fc
import io.github.artcraftandroid.filmcraft.ui.FcSize
import io.github.artcraftandroid.filmcraft.ui.FcType
import io.github.artcraftandroid.filmcraft.ui.GlyphIcon
import io.github.artcraftandroid.filmcraft.ui.Inter
import io.github.artcraftandroid.filmcraft.ui.LucideIcons
import io.github.artcraftandroid.filmcraft.ui.ToolPanel
import io.github.artcraftandroid.filmcraft.ui.glyph

private val projPad = Modifier.padding(horizontal = FcSize.PanelPadding)

/** A 48dp chip: the package touch target. */
@Composable
private fun ProjChip(label: String, selected: Boolean = false, tag: String? = null, onClick: () -> Unit) {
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
private fun ProjChipRow(content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = FcSize.PanelPadding),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

@Composable
private fun ProjField(label: String, value: String, onChange: (String) -> Unit) {
    val focus = LocalFocusManager.current
    Column(Modifier.fillMaxWidth().padding(horizontal = FcSize.PanelPadding)) {
        Text(label, style = FcType.Label, color = Fc.Secondary, maxLines = 1)
        Spacer(Modifier.height(4.dp))
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            textStyle = TextStyle(color = Fc.Title, fontFamily = Inter, fontSize = 16.sp),
            cursorBrush = SolidColor(Fc.Accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                .background(Fc.Raised).padding(horizontal = 12.dp, vertical = 12.dp),
        )
    }
}

private fun projDuration(ticks: Long): String {
    val s = ticks / 254_016_000_000L
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s / 60) % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

/**
 * Package 10: the Project panel and Media Browser, ported from the original.
 * Bins with thumbnails/search/sort, import into a bin, insert on the
 * timeline, proxies (create/attach/detach/toggle), relink (one item or every
 * missing file), make offline, save a copy, rename and collect files.
 * Tap = click, long press = right-click (selects and shows the actions).
 */
@Composable
fun ProjectPanel(ed: EditorController, close: () -> Unit, modifier: Modifier = Modifier) {
    val focus = LocalFocusManager.current
    var tab by remember { mutableStateOf(0) }
    var bin by remember { mutableStateOf<ULong?>(null) }
    val info by produceState<ProjInfo?>(null, ed.timeline?.revision, ed.projectTick) { value = ed.loadProjectInfo() }
    ToolPanel("Project", close, modifier, tag = "project_panel") {
        Column(
            Modifier.fillMaxWidth().clickable(
                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                indication = null,
            ) { focus.clearFocus() },
        ) {
            ProjChipRow {
                ProjChip("Project", tab == 0, "project_tab_project") { tab = 0 }
                ProjChip("Media Browser", tab == 1, "project_tab_browser") { tab = 1 }
            }
            Spacer(Modifier.height(8.dp))
            val inf = info
            if (inf == null) {
                Text("Loading project…", style = FcType.Body, color = Fc.Secondary, modifier = projPad)
                Spacer(Modifier.height(16.dp))
            } else if (tab == 0) {
                ProjectTab(ed, inf, bin ?: inf.rootBin) { bin = it }
            } else {
                BrowserTab(ed, bin ?: inf.rootBin)
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun ProjectTab(ed: EditorController, info: ProjInfo, bin: ULong, setBin: (ULong) -> Unit) {
    var query by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf("Name") }
    var grid by remember { mutableStateOf(true) }
    var selected by remember { mutableStateOf<ULong?>(null) }
    var newBinName by remember { mutableStateOf("") }
    var showNewBin by remember { mutableStateOf(false) }
    var renameBin by remember { mutableStateOf("") }
    var projectName by remember(ed.project.name) { mutableStateOf(ed.project.name) }

    Text(
        "${ed.project.name} · ${info.items.size} items" + if (info.missing > 0u) " · ${info.missing} missing" else "",
        style = FcType.Body, color = if (info.missing > 0u) Fc.Negative else Fc.Secondary, modifier = projPad,
    )
    Spacer(Modifier.height(8.dp))
    ProjField("Search", query) { query = it }
    Spacer(Modifier.height(8.dp))
    // bins: tap opens, as clicking a bin in the original
    ProjChipRow {
        for (b in info.bins) {
            val label = if (b.id == info.rootBin) "All / ${ed.project.name}" else "  ".repeat(b.depth.toInt().coerceAtMost(3)) + b.name + " (${b.itemCount})"
            ProjChip(label, bin == b.id, "project_bin_${b.id}") { setBin(b.id); selected = null }
        }
        ProjChip("+ Bin", showNewBin, "project_new_bin") { showNewBin = !showNewBin }
    }
    if (showNewBin) {
        Spacer(Modifier.height(8.dp))
        ProjField("New bin name", newBinName) { newBinName = it }
        Spacer(Modifier.height(8.dp))
        ProjChipRow {
            ProjChip("Create bin", tag = "project_create_bin") {
                ed.binNew(newBinName.ifBlank { "New Bin" }, bin)
                newBinName = ""
                showNewBin = false
            }
        }
    }
    if (bin != info.rootBin) {
        Spacer(Modifier.height(8.dp))
        ProjField("Rename bin", renameBin) { renameBin = it }
        Spacer(Modifier.height(8.dp))
        ProjChipRow {
            ProjChip("Rename", tag = "project_rename_bin") { if (renameBin.isNotBlank()) { ed.binRename(bin, renameBin); renameBin = "" } }
            ProjChip("Delete bin", tag = "project_delete_bin") { ed.projectDelete(bin); setBin(info.rootBin) }
        }
    }
    Spacer(Modifier.height(8.dp))
    ProjChipRow {
        for (col in listOf("Name", "Media Type", "Duration", "Date Created")) {
            ProjChip(col, sort == col) { sort = col; ed.projectSort(col, false) }
        }
        ProjChip(if (grid) "List" else "Grid", tag = "project_view_toggle") { grid = !grid }
        ProjChip("Proxies ${if (info.proxiesEnabled) "on" else "off"}", info.proxiesEnabled, "project_proxies_toggle") {
            ed.proxiesToggle(!info.proxiesEnabled)
        }
    }
    Spacer(Modifier.height(8.dp))
    ProjChipRow {
        ProjChip("Import video/photo", tag = "project_import_visual") { ed.importToBin(bin, PickKind.FilesVisual) }
        ProjChip("Import audio", tag = "project_import_audio") { ed.importToBin(bin, PickKind.FilesAudio) }
    }
    Spacer(Modifier.height(12.dp))

    val searching = query.isNotBlank()
    var items = info.items.filter { (searching || it.bin == bin) && (query.isBlank() || it.name.contains(query, ignoreCase = true)) }
    items = when (sort) {
        "Media Type" -> items.sortedWith(compareBy({ it.kind }, { it.name.lowercase() }))
        "Duration" -> items.sortedByDescending { it.duration }
        "Date Created" -> items.sortedBy { it.created }
        else -> items.sortedBy { it.name.lowercase() }
    }
    if (items.isEmpty()) {
        Text(if (searching) "Nothing matches “$query”." else "This bin is empty. Import media into it.", style = FcType.Body, color = Fc.Secondary, modifier = projPad)
    } else if (grid) {
        for (row in items.chunked(3)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = FcSize.PanelPadding), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (item in row) {
                    Box(Modifier.weight(1f)) { ItemCard(ed, item, selected == item.id) { selected = item.id } }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
            Spacer(Modifier.height(8.dp))
        }
    } else {
        for (item in items) {
            ItemRow(ed, item, selected == item.id) { selected = item.id }
            Spacer(Modifier.height(4.dp))
        }
    }

    val sel = info.items.firstOrNull { it.id == selected }
    if (sel != null) {
        Spacer(Modifier.height(8.dp))
        HorizontalDivider(color = Fc.Divider, modifier = projPad)
        Spacer(Modifier.height(8.dp))
        ItemDetail(ed, info, sel)
    }

    Spacer(Modifier.height(16.dp))
    HorizontalDivider(color = Fc.Divider, modifier = projPad)
    Spacer(Modifier.height(8.dp))
    Text("Project", style = FcType.Label, color = Fc.Secondary, modifier = projPad)
    Spacer(Modifier.height(8.dp))
    ProjField("Project name", projectName) { projectName = it }
    Spacer(Modifier.height(8.dp))
    ProjChipRow {
        ProjChip("Rename project", tag = "project_rename") { ed.projectRename(projectName) }
        ProjChip("Save a copy…", tag = "project_save_copy") { ed.projectSaveCopy() }
        ProjChip("Collect files…", tag = "project_collect") { ed.projectCollect() }
        if (info.missing > 0u) ProjChip("Relink missing", tag = "project_auto_relink") { ed.mediaAutoRelink() }
    }
}

@Composable
private fun ItemThumb(ed: EditorController, item: ProjItemInfo, modifier: Modifier) {
    @Suppress("UNUSED_EXPRESSION") ed.media.version // redraw as thumbnails arrive
    val bmp = when {
        item.path.isNotEmpty() && item.hasVideo -> ed.media.frame(item.path, 0.0, 96, false)
        item.path.isNotEmpty() && item.kind.contains("Still") -> ed.media.frame(item.path, 0.0, 96, true)
        else -> ed.media.engineFrame(item.id.toLong(), 0, 96)
    }
    Box(modifier.clip(RoundedCornerShape(8.dp)).background(Fc.ThumbPlaceholder), contentAlignment = Alignment.Center) {
        if (bmp != null) {
            Image(bmp.asImageBitmap(), contentDescription = item.name, modifier = Modifier.matchParentSize(), contentScale = ContentScale.Crop)
        } else {
            GlyphIcon(
                when {
                    item.kind == "Audio" -> LucideIcons.Music
                    item.kind == "Sequence" -> LucideIcons.Film
                    item.kind.contains("Still") -> LucideIcons.Image
                    else -> LucideIcons.File
                }.glyph(),
                Fc.Detail, size = 28.dp,
            )
        }
        if (item.status == "missing" || item.status == "offline" || item.status == "unreadable") {
            Box(Modifier.matchParentSize().background(Fc.Scrim), contentAlignment = Alignment.Center) {
                Text(item.status.uppercase(), style = FcType.Label.copy(fontSize = 11.sp), color = Fc.Negative)
            }
        }
    }
}

@Composable
private fun ItemCard(ed: EditorController, item: ProjItemInfo, selected: Boolean, onSelect: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp))
            .then(if (selected) Modifier.border(2.dp, Fc.Accent, RoundedCornerShape(10.dp)) else Modifier.border(1.dp, Fc.Divider, RoundedCornerShape(10.dp)))
            .combinedClickable(role = Role.Button, onClick = onSelect, onLongClick = onSelect)
            .testTag("project_item_${item.id}")
            .padding(6.dp),
    ) {
        ItemThumb(ed, item, Modifier.fillMaxWidth().height(64.dp))
        Spacer(Modifier.height(4.dp))
        Text(item.name, style = FcType.Label.copy(fontSize = 12.sp), color = Fc.Body, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(
            item.kind + if (item.duration > 0) " · ${projDuration(item.duration)}" else "" + if (item.proxyPath.isNotEmpty()) " · proxy" else "",
            style = FcType.Label.copy(fontSize = 11.sp), color = Fc.Detail, maxLines = 1,
        )
    }
}

@Composable
private fun ItemRow(ed: EditorController, item: ProjItemInfo, selected: Boolean, onSelect: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = FcSize.PanelPadding).heightIn(min = 56.dp).clip(RoundedCornerShape(10.dp))
            .then(if (selected) Modifier.background(Fc.Raised) else Modifier)
            .combinedClickable(role = Role.Button, onClick = onSelect, onLongClick = onSelect)
            .testTag("project_item_${item.id}")
            .padding(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ItemThumb(ed, item, Modifier.size(width = 72.dp, height = 44.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(item.name, style = FcType.Body, color = Fc.Body, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                item.kind + if (item.duration > 0) " · ${projDuration(item.duration)}" else "" +
                    if (item.width > 0u) " · ${item.width}×${item.height}" else "" +
                    if (item.proxyPath.isNotEmpty()) " · proxy" else "" +
                    if (item.status.isNotEmpty() && item.status != "online") " · ${item.status}" else "",
                style = FcType.Label.copy(fontSize = 12.sp),
                color = if (item.status == "missing" || item.status == "offline") Fc.Negative else Fc.Detail,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun ItemDetail(ed: EditorController, info: ProjInfo, item: ProjItemInfo) {
    Text(item.name, style = FcType.Body, color = Fc.Title, modifier = projPad, maxLines = 2, overflow = TextOverflow.Ellipsis)
    val details = buildString {
        append(item.kind)
        if (item.duration > 0) append(" · ${projDuration(item.duration)}")
        if (item.width > 0u) append(" · ${item.width}×${item.height}")
        if (item.fps > 0) append(" · ${"%.2f".format(item.fps)} fps")
        if (item.status.isNotEmpty()) append(" · ${item.status}")
        if (item.proxyPath.isNotEmpty()) append(if (item.proxyOnline) " · proxy attached" else " · proxy missing")
    }
    Text(details, style = FcType.Label.copy(fontSize = 12.sp), color = Fc.Detail, modifier = projPad)
    if (item.path.isNotEmpty()) {
        Text(item.path, style = FcType.Label.copy(fontSize = 11.sp), color = Fc.Detail, modifier = projPad, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
    Spacer(Modifier.height(8.dp))
    ProjChipRow {
        ProjChip("Insert on timeline", tag = "project_insert_item") { ed.insertItem(item.id) }
        ProjChip("Delete", tag = "project_delete_item") { ed.projectDelete(item.id) }
    }
    Spacer(Modifier.height(8.dp))
    Text("Move to bin", style = FcType.Label, color = Fc.Secondary, modifier = projPad)
    Spacer(Modifier.height(4.dp))
    ProjChipRow {
        for (b in info.bins) {
            ProjChip(if (b.id == info.rootBin) "Root" else b.name, item.bin == b.id) { ed.projectMoveToBin(item.id, b.id) }
        }
    }
    if (item.path.isNotEmpty()) {
        Spacer(Modifier.height(8.dp))
        Text("Proxy", style = FcType.Label, color = Fc.Secondary, modifier = projPad)
        Spacer(Modifier.height(4.dp))
        ProjChipRow {
            ProjChip("Create H.264 ¼", tag = "project_proxy_create") { ed.proxyCreate(item.id, "h264_quarter") }
            ProjChip("Create ProRes ¼") { ed.proxyCreate(item.id, "prores_proxy_quarter") }
            ProjChip("Attach proxy…", tag = "project_proxy_attach") { ed.proxyAttach(item.id) }
            if (item.proxyPath.isNotEmpty()) ProjChip("Detach proxy", tag = "project_proxy_detach") { ed.proxyDetach(item.id) }
        }
        Spacer(Modifier.height(8.dp))
        Text("Media", style = FcType.Label, color = Fc.Secondary, modifier = projPad)
        Spacer(Modifier.height(4.dp))
        ProjChipRow {
            ProjChip("Relink…", tag = "project_relink") { ed.mediaRelink(item.id) }
            if (item.status != "offline") ProjChip("Make offline", tag = "project_make_offline") { ed.mediaMakeOffline(item.id) }
        }
    }
}

@Composable
private fun BrowserTab(ed: EditorController, bin: ULong) {
    Text(
        "Browse a folder on this phone and import media into the selected bin.",
        style = FcType.Body, color = Fc.Secondary, modifier = projPad,
    )
    Spacer(Modifier.height(8.dp))
    ProjChipRow {
        ProjChip("Choose folder…", tag = "browser_choose_folder") { ed.browserChooseFolder() }
        if (ed.browserTrail.size > 1) ProjChip("Back", tag = "browser_back") { ed.browserBack() }
    }
    if (ed.browserTree == null) {
        Spacer(Modifier.height(8.dp))
        Text("No folder chosen yet.", style = FcType.Body, color = Fc.Detail, modifier = projPad)
        return
    }
    Spacer(Modifier.height(8.dp))
    Text(ed.browserTrail.joinToString(" / ") { it.first }, style = FcType.Label, color = Fc.Secondary, modifier = projPad, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Spacer(Modifier.height(8.dp))
    if (ed.browserEntries.isEmpty()) {
        Text("This folder is empty.", style = FcType.Body, color = Fc.Detail, modifier = projPad)
    }
    for (entry in ed.browserEntries) {
        val media = entry.mime.startsWith("video/") || entry.mime.startsWith("audio/") || entry.mime.startsWith("image/")
        Row(
            Modifier.fillMaxWidth().padding(horizontal = FcSize.PanelPadding).heightIn(min = 56.dp).clip(RoundedCornerShape(10.dp))
                .clickable(role = Role.Button, enabled = entry.isDir || media) {
                    if (entry.isDir) ed.browserOpen(entry) else ed.importUrisToBin(listOf(entry.uri), bin)
                }
                .testTag("browser_entry_${entry.name}")
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlyphIcon(
                when {
                    entry.isDir -> LucideIcons.FolderOpen
                    entry.mime.startsWith("audio/") -> LucideIcons.Music
                    entry.mime.startsWith("image/") -> LucideIcons.Image
                    entry.mime.startsWith("video/") -> LucideIcons.Film
                    else -> LucideIcons.File
                }.glyph(),
                if (entry.isDir || media) Fc.Icon else Fc.Disabled, size = 26.dp,
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(entry.name, style = FcType.Body, color = if (entry.isDir || media) Fc.Body else Fc.Disabled, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    if (entry.isDir) "Folder" else if (media) "Tap to import into the bin" else entry.mime.ifBlank { "File" },
                    style = FcType.Label.copy(fontSize = 12.sp), color = Fc.Detail, maxLines = 1,
                )
            }
            if (!entry.isDir && media) {
                GlyphIcon(LucideIcons.Download.glyph(), Fc.AccentLight, size = 22.dp)
            }
        }
        Spacer(Modifier.height(4.dp))
    }
}
