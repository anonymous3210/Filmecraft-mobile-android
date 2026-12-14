//! Package 8 (environment / agents), ported from the original desktop
//! workspaces, keyboard-shortcut editor and automation channel
//! (`crates/ui-egui/src/dock.rs`, `crates/engine/src/shortcuts.rs`,
//! `crates/automation/` in storytold/filmcraft). The desktop dock is
//! re-expressed for touch: a workspace focuses a panel and reorders the
//! tool bar, panels are tabs/chips instead of docked windows, mouse
//! commands become touch gestures. Shortcuts and the agent channel call
//! the same engine commands the original applies (`shortcuts.*`,
//! `command.list`, and any registered command id).
//!
//! The agent channel is loopback-only, off by default, and token-gated:
//! the Kotlin side owns the socket (127.0.0.1) and the token the user
//! sees on screen; every request is checked here before it runs.

use filmcraft_engine::Session;
use serde_json::{Value, json};

/// One workspace of the original (`window.workspace.*`), adapted: the
/// panel it focuses on the phone ("" = none, plain timeline) and the
/// tool-bar order (tool tags, comma separated) it brings to the front.
#[derive(Debug, Clone, uniffi::Record)]
pub struct WorkspaceInfo {
    pub id: String,
    pub label: String,
    /// Panel key the workspace opens: color | fx | mixer | graphics |
    /// captions | project | script | "" (timeline only).
    pub panel: String,
    /// Tool tags in bar order for this workspace.
    pub tools: String,
}

const TOOLS_ALL: &str = "audio,text,graphics,captions,script,mixer,project,formats,files,blank,aspect_ratio,markers,history,workspace";

pub fn workspaces() -> Vec<WorkspaceInfo> {
    let w = |id: &str, label: &str, panel: &str, tools: &str| WorkspaceInfo {
        id: id.into(),
        label: label.into(),
        panel: panel.into(),
        tools: tools.into(),
    };
    vec![
        w("editing", "Editing", "", TOOLS_ALL),
        w("assembly", "Assembly", "project", "project,files,audio,text,markers,history,workspace"),
        w("color", "Color", "color", "graphics,captions,markers,history,workspace"),
        w("effects", "Effects", "fx", "graphics,text,captions,markers,history,workspace"),
        w("audio", "Audio", "mixer", "audio,mixer,script,captions,markers,history,workspace"),
        w("captionsandgraphics", "Captions & Graphics", "graphics", "graphics,text,captions,script,workspace"),
        w("learning", "Learning", "", "markers,history,project,workspace"),
        w("review", "Review", "script", "script,captions,markers,history,workspace"),
        w("allpanels", "All Panels", "project", TOOLS_ALL),
    ]
}

/// Handle one agent-channel request. `expected_token` is the token shown
/// on the phone; a request without it (or with a wrong one) runs
/// nothing. Request: {"token":str,"method":"list|execute|state",
/// "filter":str?,"id":str?,"params":object?}. Response is always JSON:
/// {"ok":bool,"result":...} or {"ok":false,"error":str}.
pub fn agent_request(s: &mut Session, expected_token: &str, request: &str) -> String {
    let req: Value = match serde_json::from_str(request) {
        Ok(v) => v,
        Err(e) => return err(&format!("request is not JSON: {e}")),
    };
    if expected_token.is_empty() || req.get("token").and_then(Value::as_str) != Some(expected_token) {
        return err("bad or missing token");
    }
    match req.get("method").and_then(Value::as_str) {
        Some("list") => {
            let filter = req.get("filter").and_then(Value::as_str).unwrap_or("");
            match s.execute("command.list", json!({})) {
                Ok(all) => {
                    let rows: Vec<Value> = all
                        .as_array()
                        .map(|a| {
                            a.iter()
                                .filter(|c| {
                                    filter.is_empty()
                                        || c.get("id").and_then(Value::as_str).is_some_and(|i| i.contains(filter))
                                        || c.get("label").and_then(Value::as_str).is_some_and(|l| l.to_lowercase().contains(&filter.to_lowercase()))
                                })
                                .cloned()
                                .collect()
                        })
                        .unwrap_or_default();
                    ok(json!(rows))
                }
                Err(e) => err(&e.to_string()),
            }
        }
        Some("execute") => {
            let Some(id) = req.get("id").and_then(Value::as_str) else {
                return err("execute needs `id`");
            };
            let params = req.get("params").cloned().unwrap_or_else(|| json!({}));
            match s.execute(id, params) {
                Ok(v) => ok(v),
                Err(e) => err(&e.to_string()),
            }
        }
        Some("state") => ok(json!({
            "revision": s.revision,
            "dirty": s.is_dirty(),
            "canUndo": s.history.can_undo(),
            "canRedo": s.history.can_redo(),
            "workspaces": workspaces().iter().map(|w| w.id.clone()).collect::<Vec<_>>(),
        })),
        _ => err("method must be list, execute or state"),
    }
}

fn ok(result: Value) -> String {
    json!({"ok": true, "result": result}).to_string()
}
fn err(message: &str) -> String {
    json!({"ok": false, "error": message}).to_string()
}
