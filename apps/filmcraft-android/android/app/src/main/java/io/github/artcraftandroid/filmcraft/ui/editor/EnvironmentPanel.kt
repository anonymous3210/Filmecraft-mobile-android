package io.github.artcraftandroid.filmcraft.ui.editor

import android.content.Context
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.filmcraft.core.WorkspaceInfo
import io.github.artcraftandroid.filmcraft.ui.Fc
import io.github.artcraftandroid.filmcraft.ui.FcSize
import io.github.artcraftandroid.filmcraft.ui.FcType
import io.github.artcraftandroid.filmcraft.ui.Inter
import io.github.artcraftandroid.filmcraft.ui.ToolPanel
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.security.SecureRandom
import org.json.JSONArray
import org.json.JSONObject

private val envPad = Modifier.padding(horizontal = FcSize.PanelPadding)

@Composable
private fun EnvChip(label: String, selected: Boolean = false, tag: String? = null, onClick: () -> Unit) {
    Box(
        Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
            .then(if (selected) Modifier.background(Fc.PillButton) else Modifier.border(1.dp, Fc.Divider, RoundedCornerShape(12.dp)))
            .clickable(role = Role.Button, onClick = onClick)
            .then(if (tag != null) Modifier.testTag(tag) else Modifier)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, style = FcType.Label.copy(fontSize = 14.sp), color = if (selected) Fc.Title else Fc.Body, maxLines = 1) }
}

@Composable
private fun EnvChipRow(content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = FcSize.PanelPadding),
        horizontalArrangement = Arrangement.spacedBy(8.dp), content = content)
}

@Composable
private fun EnvField(label: String, value: String, onChange: (String) -> Unit) {
    val focus = LocalFocusManager.current
    Column(Modifier.fillMaxWidth().padding(horizontal = FcSize.PanelPadding)) {
        Text(label, style = FcType.Label, color = Fc.Secondary, maxLines = 1)
        Spacer(Modifier.height(4.dp))
        BasicTextField(value = value, onValueChange = onChange, singleLine = true,
            textStyle = TextStyle(color = Fc.Title, fontFamily = Inter, fontSize = 16.sp),
            cursorBrush = SolidColor(Fc.Accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                .background(Fc.Raised).padding(horizontal = 12.dp, vertical = 12.dp))
    }
}

private fun envPrefs(ctx: Context) = ctx.getSharedPreferences("environment", Context.MODE_PRIVATE)

/**
 * Package 8: workspaces, keyboard shortcuts, the agent channel and
 * stock/templates, ported from the original. The desktop dock becomes
 * panel focus + tool-bar order; the MCP/JSON automation channel becomes
 * a loopback-only, token-gated JSON server that is off until turned on
 * here, plus a manual command console.
 */
@Composable
fun EnvironmentPanel(ed: EditorController, close: () -> Unit, modifier: Modifier = Modifier) {
    val focus = LocalFocusManager.current
    val ctx = LocalContext.current
    var tab by remember { mutableStateOf(0) }
    // restore persisted workspace/custom bar once
    LaunchedEffect(Unit) {
        val p = envPrefs(ctx)
        ed.customTools = p.getString("customTools", "").orEmpty().split(',').filter { it.isNotBlank() }
        val saved = p.getString("workspace", "editing") ?: "editing"
        if (saved == "custom" && ed.customTools.isNotEmpty()) {
            ed.workspace = "custom"; ed.workspaceTools = ed.customTools
        } else if (saved != "editing") {
            val ws = runCatching { ed.engine.command { workspaces() } }.getOrNull().orEmpty()
            ws.firstOrNull { it.id == saved }?.let { ed.workspace = it.id; ed.workspaceTools = it.tools.split(',') }
        }
    }
    ToolPanel("Workspace", close, modifier, tag = "environment_panel") {
        Column(Modifier.fillMaxWidth().heightIn(max = 560.dp).verticalScroll(rememberScrollState())
            .clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) { focus.clearFocus() }) {
            EnvChipRow {
                EnvChip("Workspaces", tab == 0, "env_tab_workspaces") { tab = 0 }
                EnvChip("Shortcuts", tab == 1, "env_tab_shortcuts") { tab = 1 }
                EnvChip("Agent", tab == 2, "env_tab_agent") { tab = 2 }
                EnvChip("Stock & Templates", tab == 3, "env_tab_stock") { tab = 3 }
            }
            Spacer(Modifier.height(8.dp))
            when (tab) {
                0 -> WorkspacesTab(ed, ctx)
                1 -> ShortcutsTab(ed)
                2 -> AgentTab(ed)
                else -> StockTab(ed)
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun WorkspacesTab(ed: EditorController, ctx: Context) {
    val ws by produceState<List<WorkspaceInfo>>(emptyList()) {
        value = runCatching { ed.engine.command { workspaces() } }.getOrDefault(emptyList())
    }
    Text("Workspace: ${ed.workspace}", style = FcType.Body, color = Fc.Title, modifier = envPad)
    Spacer(Modifier.height(4.dp))
    Text("A workspace focuses its panel and brings its tools to the front of the bar, like the original's dock layouts. Your choice is kept.", style = FcType.Label, color = Fc.Secondary, modifier = envPad)
    Spacer(Modifier.height(8.dp))
    EnvChipRow {
        for (w in ws) {
            EnvChip(w.label, ed.workspace == w.id, "env_workspace_${w.id}") {
                envPrefs(ctx).edit().putString("workspace", w.id).apply()
                ed.applyWorkspace(w.id, w.panel, w.tools.split(','))
            }
        }
    }
    Spacer(Modifier.height(12.dp))
    HorizontalDivider(color = Fc.Divider)
    Spacer(Modifier.height(12.dp))
    Text("Custom workspace", style = FcType.Body, color = Fc.Title, modifier = envPad)
    Text("Save the current tool-bar order as your own workspace, or reset to Editing.", style = FcType.Label, color = Fc.Secondary, modifier = envPad)
    Spacer(Modifier.height(8.dp))
    EnvChipRow {
        EnvChip("Save current bar as custom", false, "env_workspace_save_custom") {
            val tools = ed.workspaceTools.ifEmpty { listOf("audio", "text", "graphics", "captions", "script", "mixer", "project", "files", "workspace") }
            ed.customTools = tools
            envPrefs(ctx).edit().putString("customTools", tools.joinToString(",")).putString("workspace", "custom").apply()
            ed.workspace = "custom"; ed.workspaceTools = tools
        }
        if (ed.customTools.isNotEmpty()) {
            EnvChip("Use custom", ed.workspace == "custom", "env_workspace_custom") {
                envPrefs(ctx).edit().putString("workspace", "custom").apply()
                ed.workspace = "custom"; ed.workspaceTools = ed.customTools
            }
        }
        EnvChip("Reset to Editing", false, "env_workspace_reset") {
            envPrefs(ctx).edit().putString("workspace", "editing").apply()
            ed.applyWorkspace("editing", "", emptyList())
        }
    }
    Spacer(Modifier.height(12.dp))
    Text("Panels: tap a tool in the bar to open its panel; tap Workspace again to come back here. Long-press = right-click, pinch = mouse-wheel zoom, two fingers = scroll.", style = FcType.Label, color = Fc.Secondary, modifier = envPad)
}

private data class ShortcutRow(val command: String, val label: String, val keys: String)

@Composable
private fun ShortcutsTab(ed: EditorController) {
    var query by remember { mutableStateOf("") }
    var tick by remember { mutableStateOf(0) }
    var capturing by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf("") }
    val rows by produceState<List<ShortcutRow>>(emptyList(), tick, query) {
        val json = ed.execJson("shortcuts.list", JSONObject().put("query", query).toString())
        val arr = runCatching { JSONArray(json) }.getOrNull()
        val out = mutableListOf<ShortcutRow>()
        if (arr != null) for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val keys = o.optJSONArray("keys")?.let { k -> (0 until k.length()).joinToString(", ") { k.optString(it) } }
                ?: o.optString("keys")
            out += ShortcutRow(o.optString("command"), o.optString("label", o.optString("command")), keys)
        }
        // keep the physical-key map fresh
        val all = ed.execJson("shortcuts.list", "{}")
        val map = mutableMapOf<String, String>()
        runCatching { JSONArray(all) }.getOrNull()?.let { a ->
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                val cmd = o.optString("command")
                o.optJSONArray("keys")?.let { k -> for (j in 0 until k.length()) map[k.optString(j)] = cmd }
                o.optString("keys").takeIf { it.isNotBlank() }?.let { map[it] = cmd }
            }
        }
        if (map.isNotEmpty()) ed.shortcutMap = map
        value = out
    }
    EnvField("Search commands", query) { query = it }
    Spacer(Modifier.height(4.dp))
    Text("Tap a command, then press the new key on a physical keyboard. Conflicts are reported by the engine.", style = FcType.Label, color = Fc.Secondary, modifier = envPad)
    if (message.isNotBlank()) { Spacer(Modifier.height(4.dp)); Text(message, style = FcType.Label, color = Fc.Accent, modifier = envPad) }
    Spacer(Modifier.height(8.dp))
    for (r in rows.take(60)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) {
            capturing = r.command
            message = "Press a key for ${r.label}…"
            ed.captureKeys = { keys ->
                ed.execCommand("shortcuts.set", JSONObject().put("command", r.command).put("keys", keys).toString()) { res ->
                    message = if (res != null) "${r.label} → $keys" else "Could not set $keys (conflict?)"
                    capturing = null; tick++
                }
            }
        }.padding(horizontal = FcSize.PanelPadding, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(r.label, style = FcType.Body, color = Fc.Title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(r.command, style = FcType.Label, color = Fc.Secondary, maxLines = 1)
            }
            Text(if (capturing == r.command) "press key…" else r.keys.ifBlank { "—" }, style = FcType.Label, color = Fc.Accent, maxLines = 1)
        }
        HorizontalDivider(color = Fc.Divider)
    }
    Spacer(Modifier.height(8.dp))
    EnvChipRow {
        EnvChip("Restore defaults", false, "env_shortcuts_reset") {
            ed.execCommand("shortcuts.loadPreset", JSONObject().put("name", "FilmCraft").toString()) { tick++; message = "Defaults restored (or preset unavailable)." }
        }
    }
}

/** Loopback-only agent server: 127.0.0.1, one JSON line in, one JSON line out. */
private object AgentServer {
    private var socket: ServerSocket? = null
    private var thread: Thread? = null
    fun start(ed: EditorController): Int {
        stop()
        val s = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
        socket = s
        thread = Thread {
            while (!s.isClosed) {
                try {
                    s.accept().use { client ->
                        val line = BufferedReader(InputStreamReader(client.getInputStream())).readLine() ?: return@use
                        val reply = ed.engine.session.agentRequest(ed.agentToken, line)
                        client.getOutputStream().write((reply + "\n").toByteArray())
                        client.getOutputStream().flush()
                    }
                } catch (_: Exception) { /* closed or bad client: keep serving */ }
            }
        }.apply { isDaemon = true; start() }
        return s.localPort
    }
    fun stop() {
        runCatching { socket?.close() }
        socket = null; thread = null
    }
}

@Composable
private fun AgentTab(ed: EditorController) {
    var filter by remember { mutableStateOf("") }
    var commandId by remember { mutableStateOf("command.list") }
    var params by remember { mutableStateOf("{}") }
    var output by remember { mutableStateOf("") }
    Text("Agent channel (JSON, loopback only)", style = FcType.Body, color = Fc.Title, modifier = envPad)
    Text("Off by default. When on, an agent on this device (or via adb forward) can list and run engine commands at 127.0.0.1 with the token below. Nothing is exposed to the network.", style = FcType.Label, color = Fc.Secondary, modifier = envPad)
    Spacer(Modifier.height(8.dp))
    EnvChipRow {
        if (!ed.agentOn) {
            EnvChip("Turn agent channel ON", false, "env_agent_on") {
                val bytes = ByteArray(6); SecureRandom().nextBytes(bytes)
                ed.agentToken = bytes.joinToString("") { "%02x".format(it) }
                ed.agentPort = AgentServer.start(ed)
                ed.agentOn = true
            }
        } else {
            EnvChip("Turn OFF", true, "env_agent_off") {
                AgentServer.stop(); ed.agentOn = false; ed.agentToken = ""; ed.agentPort = 0
            }
        }
    }
    if (ed.agentOn) {
        Spacer(Modifier.height(8.dp))
        Text("127.0.0.1:${ed.agentPort}  token: ${ed.agentToken}", style = FcType.Body, color = Fc.Accent, modifier = envPad)
        Text("Send one JSON line: {\"token\":\"…\",\"method\":\"list|execute|state\",\"id\":\"edit.undo\",\"params\":{}}", style = FcType.Label, color = Fc.Secondary, modifier = envPad)
    }
    Spacer(Modifier.height(12.dp))
    HorizontalDivider(color = Fc.Divider)
    Spacer(Modifier.height(12.dp))
    Text("Command console", style = FcType.Body, color = Fc.Title, modifier = envPad)
    Spacer(Modifier.height(8.dp))
    EnvField("Filter commands", filter) { filter = it }
    Spacer(Modifier.height(8.dp))
    EnvChipRow {
        EnvChip("List commands", false, "env_console_list") {
            ed.execCommand("command.list", "{}") { res ->
                output = res?.let { r ->
                    val arr = runCatching { JSONArray(r) }.getOrNull()
                    if (arr == null) r.take(2000) else (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
                        .filter { filter.isBlank() || it.optString("id").contains(filter) || it.optString("label").contains(filter, true) }
                        .take(80).joinToString("\n") { "${it.optString("id")} — ${it.optString("label")}" }
                } ?: "failed"
            }
        }
    }
    Spacer(Modifier.height(8.dp))
    EnvField("Command id", commandId) { commandId = it }
    Spacer(Modifier.height(8.dp))
    EnvField("Params (JSON)", params) { params = it }
    Spacer(Modifier.height(8.dp))
    EnvChipRow {
        EnvChip("Run command", false, "env_console_run") {
            ed.execCommand(commandId.trim(), params.ifBlank { "{}" }) { res -> output = res?.take(3000) ?: "failed (see message)" }
        }
    }
    if (output.isNotBlank()) {
        Spacer(Modifier.height(8.dp))
        Text(output, style = FcType.Label, color = Fc.Body, modifier = envPad)
    }
}

@Composable
private fun StockTab(ed: EditorController) {
    val templates by produceState(emptyList<String>()) {
        value = ed.gfxTemplates().map { it.name }
    }
    Text("Templates", style = FcType.Body, color = Fc.Title, modifier = envPad)
    Text("Graphics templates from the engine (${templates.size}). Open Graphics to place one on the timeline.", style = FcType.Label, color = Fc.Secondary, modifier = envPad)
    Spacer(Modifier.height(8.dp))
    EnvChipRow {
        EnvChip("Open Graphics templates", false, "env_stock_graphics") { ed.panel = Panel.Graphics }
        EnvChip("Open Project / Media Browser", false, "env_stock_project") { ed.panel = Panel.Project }
    }
    if (templates.isNotEmpty()) {
        Spacer(Modifier.height(8.dp))
        Text(templates.take(30).joinToString(" · "), style = FcType.Label, color = Fc.Secondary, modifier = envPad)
    }
    Spacer(Modifier.height(12.dp))
    HorizontalDivider(color = Fc.Divider)
    Spacer(Modifier.height(12.dp))
    Text("Stock music", style = FcType.Body, color = Fc.Title, modifier = envPad)
    Text("The original's stock-music library needs its online service/account, which this app does not have — no fake catalog here. Import your own music instead:", style = FcType.Label, color = Fc.Secondary, modifier = envPad)
    Spacer(Modifier.height(8.dp))
    EnvChipRow {
        EnvChip("Import music file", false, "env_stock_import_music") { ed.submenu = Submenu.AddAudio; ed.panel = null }
        EnvChip("Text to speech / voiceover", false, "env_stock_tts") { ed.submenu = Submenu.AddAudio; ed.panel = null }
    }
}
