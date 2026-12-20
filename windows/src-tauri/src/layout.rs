use crate::config::{CustomButton, MacroActionType};
use chrono::Utc;
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::collections::{HashMap, HashSet};

pub const PORTRAIT_COLS: u8 = 4;
pub const PORTRAIT_ROWS: u8 = 10;
pub const LANDSCAPE_COLS: u8 = 12;
pub const LANDSCAPE_ROWS: u8 = 6;
pub const DEFAULT_TEMPLATE_KEY: &str = "__default__";

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct DeviceScreenInfo {
    pub width_dp: f32,
    pub height_dp: f32,
    pub aspect_ratio: f32,
    #[serde(default = "default_orientation_str")]
    pub orientation: String, // "portrait" | "landscape"
}

fn default_orientation_str() -> String {
    "portrait".to_string()
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MacroGroup {
    pub id: String,
    pub name: String,
    #[serde(default = "default_group_icon")]
    pub icon: String,
    #[serde(default)]
    pub buttons: Vec<CustomButton>,
}

fn default_group_icon() -> String {
    "sparkles".to_string()
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq, Hash)]
#[serde(rename_all = "snake_case")]
pub enum WidgetType {
    MacroGrid,
    SingleMacro,
    VoicePad,
    Trackpad,
    CursorBar,
    MediaPlayer,
    MasterVolume,
    AppMixer,
    WindowSwitcher,
    SystemHud,
    PageJump,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct WidgetInstance {
    pub id: String,
    #[serde(rename = "type")]
    pub widget_type: WidgetType,
    pub x: u8,
    pub y: u8,
    pub w: u8,
    pub h: u8,
    #[serde(default = "default_empty_obj")]
    pub config: Value,
}

fn default_empty_obj() -> Value {
    json!({})
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PageCanvas {
    pub cols: u8,
    pub rows: u8,
    #[serde(default)]
    pub widgets: Vec<WidgetInstance>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct WorkspacePage {
    pub id: String,
    pub name: String,
    #[serde(default = "default_page_icon")]
    pub icon: String,
    #[serde(default)]
    pub match_processes: Vec<String>,
    #[serde(default)]
    pub lock_auto_leave: bool,
    #[serde(default)]
    pub immersive: bool,
    pub portrait: PageCanvas,
    pub landscape: PageCanvas,
}

fn default_page_icon() -> String {
    "layout".to_string()
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DeviceLayoutTemplate {
    #[serde(default = "default_true")]
    pub auto_switch_pages: bool,
    pub active_page_id: String,
    pub pages: Vec<WorkspacePage>,
}

fn default_true() -> bool {
    true
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DeviceLayoutProfile {
    pub device_key: String,
    pub device_name: String,
    #[serde(default)]
    pub screen: Option<DeviceScreenInfo>,
    #[serde(default = "default_rev")]
    pub layout_revision: u64,
    #[serde(default = "default_true")]
    pub auto_switch_pages: bool,
    pub active_page_id: String,
    pub pages: Vec<WorkspacePage>,
    pub updated_at: String,
}

fn default_rev() -> u64 {
    1
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DeviceLayoutSummary {
    pub device_key: String,
    pub device_name: String,
    pub page_count: usize,
    pub updated_at: String,
    pub online: bool,
    pub screen: Option<DeviceScreenInfo>,
}

pub fn widget_min_size(widget_type: &WidgetType, is_landscape: bool) -> (u8, u8) {
    match (widget_type, is_landscape) {
        (WidgetType::MacroGrid, false) => (2, 2),
        (WidgetType::MacroGrid, true) => (3, 2),
        (WidgetType::SingleMacro, false) => (1, 1),
        (WidgetType::SingleMacro, true) => (2, 1),
        (WidgetType::VoicePad, false) => (2, 1),
        (WidgetType::VoicePad, true) => (3, 2),
        (WidgetType::Trackpad, false) => (2, 3),
        (WidgetType::Trackpad, true) => (3, 3),
        (WidgetType::CursorBar, false) => (2, 1),
        (WidgetType::CursorBar, true) => (3, 1),
        (WidgetType::MediaPlayer, false) => (2, 1),
        (WidgetType::MediaPlayer, true) => (4, 1),
        (WidgetType::MasterVolume, false) => (2, 1),
        (WidgetType::MasterVolume, true) => (1, 2),
        (WidgetType::AppMixer, false) => (2, 2),
        (WidgetType::AppMixer, true) => (3, 2),
        (WidgetType::WindowSwitcher, false) => (2, 2),
        (WidgetType::WindowSwitcher, true) => (3, 2),
        (WidgetType::SystemHud, false) => (2, 1),
        (WidgetType::SystemHud, true) => (3, 1),
        (WidgetType::PageJump, false) => (1, 1),
        (WidgetType::PageJump, true) => (2, 1),
    }
}

pub fn rects_overlap(a: &WidgetInstance, b: &WidgetInstance) -> bool {
    let a_right = a.x.saturating_add(a.w);
    let a_bottom = a.y.saturating_add(a.h);
    let b_right = b.x.saturating_add(b.w);
    let b_bottom = b.y.saturating_add(b.h);
    a.x < b_right && a_right > b.x && a.y < b_bottom && a_bottom > b.y
}

pub fn validate_canvas(canvas: &PageCanvas, is_landscape: bool) -> Result<(), String> {
    if canvas.cols == 0 || canvas.rows == 0 || canvas.cols > 24 || canvas.rows > 24 {
        return Err(format!("画布网格维度非法: {}x{}", canvas.cols, canvas.rows));
    }
    let mut seen_ids = HashSet::with_capacity(canvas.widgets.len());
    for w in &canvas.widgets {
        if w.id.trim().is_empty() {
            return Err("组件 ID 不能为空".to_string());
        }
        if !seen_ids.insert(w.id.as_str()) {
            return Err(format!("存在重复组件 ID: {}", w.id));
        }
        let (min_w, min_h) = widget_min_size(&w.widget_type, is_landscape);
        if w.w < min_w || w.h < min_h {
            return Err(format!(
                "组件 {} 尺寸 {}x{} 小于最小要求 {}x{}",
                w.id, w.w, w.h, min_w, min_h
            ));
        }
        if (w.x as u16) + (w.w as u16) > (canvas.cols as u16)
            || (w.y as u16) + (w.h as u16) > (canvas.rows as u16)
        {
            return Err(format!(
                "组件 {} 超出画布范围 ({},{} {}x{} / {}x{})",
                w.id, w.x, w.y, w.w, w.h, canvas.cols, canvas.rows
            ));
        }
    }
    for i in 0..canvas.widgets.len() {
        for j in (i + 1)..canvas.widgets.len() {
            if rects_overlap(&canvas.widgets[i], &canvas.widgets[j]) {
                return Err(format!(
                    "组件 {} 与 {} 存在位置重叠",
                    canvas.widgets[i].id, canvas.widgets[j].id
                ));
            }
        }
    }
    Ok(())
}

pub fn validate_pages(pages: &[WorkspacePage]) -> Result<(), String> {
    if pages.is_empty() {
        return Err("至少需要保留 1 个页面".to_string());
    }
    let mut ids = HashSet::with_capacity(pages.len());
    for page in pages {
        if page.id.trim().is_empty() {
            return Err("页面 ID 不能为空".to_string());
        }
        if !ids.insert(page.id.as_str()) {
            return Err(format!("存在重复页面 ID: {}", page.id));
        }
        validate_canvas(&page.portrait, false)
            .map_err(|e| format!("页面「{}」竖屏画布无效: {e}", page.name))?;
        validate_canvas(&page.landscape, true)
            .map_err(|e| format!("页面「{}」横屏画布无效: {e}", page.name))?;
    }
    Ok(())
}

pub fn ensure_valid_active_page_id(pages: &[WorkspacePage], preferred: &str) -> String {
    if pages.iter().any(|p| p.id == preferred) {
        preferred.to_string()
    } else {
        pages
            .first()
            .map(|p| p.id.clone())
            .unwrap_or_else(|| "vibe-coding".to_string())
    }
}

pub fn new_device_profile_from_template(
    device_key: &str,
    device_name: &str,
    screen: Option<DeviceScreenInfo>,
    tpl: &DeviceLayoutTemplate,
) -> DeviceLayoutProfile {
    let pages = if tpl.pages.is_empty() {
        default_pages()
    } else {
        tpl.pages.clone()
    };
    let active_page_id = ensure_valid_active_page_id(&pages, &tpl.active_page_id);
    DeviceLayoutProfile {
        device_key: device_key.to_string(),
        device_name: if device_name.trim().is_empty() {
            "未命名设备".to_string()
        } else {
            device_name.trim().to_string()
        },
        screen,
        layout_revision: 1,
        auto_switch_pages: tpl.auto_switch_pages,
        active_page_id,
        pages,
        updated_at: Utc::now().to_rfc3339(),
    }
}

/// Upsert incoming macro groups by `id` while preserving unrelated existing groups on PC.
pub fn merge_macro_groups(existing: &mut Vec<MacroGroup>, incoming: &[MacroGroup]) {
    let mut index_by_id: HashMap<String, usize> = existing
        .iter()
        .enumerate()
        .map(|(idx, g)| (g.id.clone(), idx))
        .collect();
    for group in incoming {
        if group.id.trim().is_empty() {
            continue;
        }
        if let Some(&idx) = index_by_id.get(&group.id) {
            existing[idx] = group.clone();
        } else {
            index_by_id.insert(group.id.clone(), existing.len());
            existing.push(group.clone());
        }
    }
}

/// Secure server-side resolver for `single_macro` widgets: never executes arbitrary untrusted payloads from WS.
pub fn resolve_widget_button(
    macro_groups: &[MacroGroup],
    pages: &[WorkspacePage],
    page_id: &str,
    orientation: &str,
    widget_id: &str,
) -> Option<CustomButton> {
    let page = pages.iter().find(|p| p.id == page_id)?;
    let canvas = if orientation == "landscape" {
        &page.landscape
    } else {
        &page.portrait
    };
    let widget = canvas.widgets.iter().find(|w| w.id == widget_id)?;
    if widget.widget_type != WidgetType::SingleMacro {
        return None;
    }
    let source = widget
        .config
        .get("source")
        .and_then(|v| v.as_str())
        .unwrap_or("ref");
    if source == "inline" {
        let btn_val = widget.config.get("button")?.clone();
        serde_json::from_value::<CustomButton>(btn_val).ok()
    } else {
        let group_id = widget.config.get("groupId").and_then(|v| v.as_str())?;
        let button_id = widget.config.get("buttonId").and_then(|v| v.as_str())?;
        macro_groups
            .iter()
            .find(|g| g.id == group_id)
            .and_then(|g| g.buttons.iter().find(|b| b.id == button_id))
            .cloned()
    }
}

pub fn default_macro_groups() -> Vec<MacroGroup> {
    vec![
        MacroGroup {
            id: "vibe-coding".to_string(),
            name: "Vibe Coding".to_string(),
            icon: "code".to_string(),
            buttons: vec![
                CustomButton {
                    id: "vc-continue".to_string(),
                    label: "继续执行".to_string(),
                    subtitle: "同意并继续".to_string(),
                    icon: "play".to_string(),
                    color: "primary".to_string(),
                    action_type: MacroActionType::InjectText,
                    target: "继续".to_string(),
                    args: String::new(),
                    auto_enter: true,
                    steps: vec![],
                },
                CustomButton {
                    id: "vc-ctrl-c".to_string(),
                    label: "终端打断".to_string(),
                    subtitle: "Ctrl+C".to_string(),
                    icon: "square".to_string(),
                    color: "danger".to_string(),
                    action_type: MacroActionType::Hotkey,
                    target: "Ctrl+C".to_string(),
                    args: String::new(),
                    auto_enter: false,
                    steps: vec![],
                },
                CustomButton {
                    id: "vc-vscode".to_string(),
                    label: "VS Code".to_string(),
                    subtitle: "启动/置顶".to_string(),
                    icon: "terminal".to_string(),
                    color: "secondary".to_string(),
                    action_type: MacroActionType::LaunchApp,
                    target: r"D:\Develop\Microsoft VS Code\Code.exe".to_string(),
                    args: String::new(),
                    auto_enter: false,
                    steps: vec![],
                },
                CustomButton {
                    id: "vc-wt".to_string(),
                    label: "终端".to_string(),
                    subtitle: "Windows Terminal".to_string(),
                    icon: "terminal".to_string(),
                    color: "neutral".to_string(),
                    action_type: MacroActionType::LaunchApp,
                    target: "wt.exe".to_string(),
                    args: String::new(),
                    auto_enter: false,
                    steps: vec![],
                },
                CustomButton {
                    id: "vc-explain".to_string(),
                    label: "解释报错".to_string(),
                    subtitle: "Prompt".to_string(),
                    icon: "sparkles".to_string(),
                    color: "tertiary".to_string(),
                    action_type: MacroActionType::InjectText,
                    target: "请定位这个报错的根本原因并给出最小修复方案。".to_string(),
                    args: String::new(),
                    auto_enter: true,
                    steps: vec![],
                },
                CustomButton {
                    id: "vc-git-status".to_string(),
                    label: "Git 状态".to_string(),
                    subtitle: "git status".to_string(),
                    icon: "git".to_string(),
                    color: "neutral".to_string(),
                    action_type: MacroActionType::InjectText,
                    target: "git status -sb".to_string(),
                    args: String::new(),
                    auto_enter: true,
                    steps: vec![],
                },
                CustomButton {
                    id: "vc-new-chat".to_string(),
                    label: "新建对话".to_string(),
                    subtitle: "Ctrl+L".to_string(),
                    icon: "plus".to_string(),
                    color: "neutral".to_string(),
                    action_type: MacroActionType::Hotkey,
                    target: "Ctrl+L".to_string(),
                    args: String::new(),
                    auto_enter: false,
                    steps: vec![],
                },
                CustomButton {
                    id: "vc-save-all".to_string(),
                    label: "全部保存".to_string(),
                    subtitle: "Ctrl+S".to_string(),
                    icon: "save".to_string(),
                    color: "neutral".to_string(),
                    action_type: MacroActionType::Hotkey,
                    target: "Ctrl+S".to_string(),
                    args: String::new(),
                    auto_enter: false,
                    steps: vec![],
                },
            ],
        },
        MacroGroup {
            id: "media-chill".to_string(),
            name: "影音刷视频".to_string(),
            icon: "film".to_string(),
            buttons: vec![
                CustomButton {
                    id: "md-fullscreen".to_string(),
                    label: "全屏切换".to_string(),
                    subtitle: "F 键".to_string(),
                    icon: "maximize".to_string(),
                    color: "primary".to_string(),
                    action_type: MacroActionType::Hotkey,
                    target: "F".to_string(),
                    args: String::new(),
                    auto_enter: false,
                    steps: vec![],
                },
                CustomButton {
                    id: "md-danmu".to_string(),
                    label: "弹幕开关".to_string(),
                    subtitle: "D 键".to_string(),
                    icon: "message".to_string(),
                    color: "secondary".to_string(),
                    action_type: MacroActionType::Hotkey,
                    target: "D".to_string(),
                    args: String::new(),
                    auto_enter: false,
                    steps: vec![],
                },
                CustomButton {
                    id: "md-like".to_string(),
                    label: "抖音点赞".to_string(),
                    subtitle: "Z 键".to_string(),
                    icon: "heart".to_string(),
                    color: "danger".to_string(),
                    action_type: MacroActionType::Hotkey,
                    target: "Z".to_string(),
                    args: String::new(),
                    auto_enter: false,
                    steps: vec![],
                },
                CustomButton {
                    id: "md-next-vid".to_string(),
                    label: "下一条视频".to_string(),
                    subtitle: "Down 键".to_string(),
                    icon: "chevron_down".to_string(),
                    color: "tertiary".to_string(),
                    action_type: MacroActionType::Hotkey,
                    target: "Down".to_string(),
                    args: String::new(),
                    auto_enter: false,
                    steps: vec![],
                },
                CustomButton {
                    id: "md-prev-vid".to_string(),
                    label: "上一条视频".to_string(),
                    subtitle: "Up 键".to_string(),
                    icon: "chevron_up".to_string(),
                    color: "neutral".to_string(),
                    action_type: MacroActionType::Hotkey,
                    target: "Up".to_string(),
                    args: String::new(),
                    auto_enter: false,
                    steps: vec![],
                },
                CustomButton {
                    id: "md-mute".to_string(),
                    label: "网页静音".to_string(),
                    subtitle: "M 键".to_string(),
                    icon: "volume_x".to_string(),
                    color: "neutral".to_string(),
                    action_type: MacroActionType::Hotkey,
                    target: "M".to_string(),
                    args: String::new(),
                    auto_enter: false,
                    steps: vec![],
                },
            ],
        },
        MacroGroup {
            id: "general-desk".to_string(),
            name: "常用桌面".to_string(),
            icon: "layout".to_string(),
            buttons: vec![
                CustomButton {
                    id: "gn-edge".to_string(),
                    label: "Edge 浏览器".to_string(),
                    subtitle: "启动/置顶".to_string(),
                    icon: "globe".to_string(),
                    color: "primary".to_string(),
                    action_type: MacroActionType::LaunchApp,
                    target: "msedge.exe".to_string(),
                    args: String::new(),
                    auto_enter: false,
                    steps: vec![],
                },
                CustomButton {
                    id: "gn-snip".to_string(),
                    label: "区域截图".to_string(),
                    subtitle: "Win+Shift+S".to_string(),
                    icon: "scissors".to_string(),
                    color: "secondary".to_string(),
                    action_type: MacroActionType::Hotkey,
                    target: "Win+Shift+S".to_string(),
                    args: String::new(),
                    auto_enter: false,
                    steps: vec![],
                },
                CustomButton {
                    id: "gn-alt-tab".to_string(),
                    label: "切换窗口".to_string(),
                    subtitle: "Alt+Tab".to_string(),
                    icon: "layers".to_string(),
                    color: "neutral".to_string(),
                    action_type: MacroActionType::Hotkey,
                    target: "Alt+Tab".to_string(),
                    args: String::new(),
                    auto_enter: false,
                    steps: vec![],
                },
                CustomButton {
                    id: "gn-desktop".to_string(),
                    label: "显示桌面".to_string(),
                    subtitle: "Win+D".to_string(),
                    icon: "monitor".to_string(),
                    color: "neutral".to_string(),
                    action_type: MacroActionType::Hotkey,
                    target: "Win+D".to_string(),
                    args: String::new(),
                    auto_enter: false,
                    steps: vec![],
                },
                CustomButton {
                    id: "gn-undo".to_string(),
                    label: "撤销".to_string(),
                    subtitle: "Ctrl+Z".to_string(),
                    icon: "undo".to_string(),
                    color: "neutral".to_string(),
                    action_type: MacroActionType::Hotkey,
                    target: "Ctrl+Z".to_string(),
                    args: String::new(),
                    auto_enter: false,
                    steps: vec![],
                },
                CustomButton {
                    id: "gn-lock".to_string(),
                    label: "离开锁屏".to_string(),
                    subtitle: "Win+L".to_string(),
                    icon: "lock".to_string(),
                    color: "danger".to_string(),
                    action_type: MacroActionType::RunCommand,
                    target: "rundll32.exe user32.dll,LockWorkStation".to_string(),
                    args: String::new(),
                    auto_enter: false,
                    steps: vec![],
                },
            ],
        },
    ]
}

fn w(id: &str, widget_type: WidgetType, x: u8, y: u8, w: u8, h: u8, config: Value) -> WidgetInstance {
    WidgetInstance {
        id: id.to_string(),
        widget_type,
        x,
        y,
        w,
        h,
        config,
    }
}

pub fn default_pages() -> Vec<WorkspacePage> {
    let default_cursor_keys = json!({
        "keys": ["backspace", "delete_word", "enter", "undo", "select_all"]
    });
    let extended_cursor_keys = json!({
        "keys": ["home", "end", "backspace", "delete_word", "undo", "redo", "select_all", "enter"]
    });

    vec![
        // 1. Vibe Coding 主工作台
        WorkspacePage {
            id: "vibe-coding".to_string(),
            name: "Vibe Coding".to_string(),
            icon: "code".to_string(),
            match_processes: vec![
                "Code.exe".to_string(),
                "Antigravity.exe".to_string(),
                "WindowsTerminal.exe".to_string(),
                "Cursor.exe".to_string(),
            ],
            lock_auto_leave: false,
            immersive: false,
            portrait: PageCanvas {
                cols: PORTRAIT_COLS,
                rows: PORTRAIT_ROWS,
                widgets: vec![
                    w("vc-p-media", WidgetType::MediaPlayer, 0, 0, 4, 1, json!({ "showSourcePills": false })),
                    w("vc-p-macros", WidgetType::MacroGrid, 0, 1, 4, 5, json!({ "groupId": "vibe-coding", "columns": "auto", "showHeader": false })),
                    w("vc-p-cursor", WidgetType::CursorBar, 0, 6, 4, 1, default_cursor_keys.clone()),
                    w("vc-p-voice", WidgetType::VoicePad, 0, 7, 4, 2, json!({ "showHistory": false, "showControls": true })),
                    w("vc-p-jump-pad", WidgetType::PageJump, 0, 9, 2, 1, json!({ "targetPageId": "trackpad-studio", "label": "触控大屏", "icon": "touch", "color": "secondary" })),
                    w("vc-p-jump-media", WidgetType::PageJump, 2, 9, 2, 1, json!({ "targetPageId": "media-studio", "label": "影音大屏", "icon": "film", "color": "tertiary" })),
                ],
            },
            landscape: PageCanvas {
                cols: LANDSCAPE_COLS,
                rows: LANDSCAPE_ROWS,
                widgets: vec![
                    w("vc-l-voice", WidgetType::VoicePad, 0, 0, 3, 6, json!({ "showHistory": false, "showControls": true })),
                    w("vc-l-macros", WidgetType::MacroGrid, 3, 0, 5, 6, json!({ "groupId": "vibe-coding", "columns": "auto", "showHeader": false })),
                    w("vc-l-pad", WidgetType::Trackpad, 8, 0, 4, 5, json!({ "defaultMode": "cursor", "showBottomKeys": false })),
                    w("vc-l-cursor", WidgetType::CursorBar, 8, 5, 4, 1, default_cursor_keys.clone()),
                ],
            },
        },
        // 2. 影音大屏
        WorkspacePage {
            id: "media-studio".to_string(),
            name: "影音大屏".to_string(),
            icon: "film".to_string(),
            match_processes: vec![
                "Douyin.exe".to_string(),
                "PotPlayerMini64.exe".to_string(),
                "vlc.exe".to_string(),
                "cloudmusic.exe".to_string(),
            ],
            lock_auto_leave: false,
            immersive: false,
            portrait: PageCanvas {
                cols: PORTRAIT_COLS,
                rows: PORTRAIT_ROWS,
                widgets: vec![
                    w("md-p-player", WidgetType::MediaPlayer, 0, 0, 4, 4, json!({ "showSourcePills": true })),
                    w("md-p-vol", WidgetType::MasterVolume, 0, 4, 4, 1, json!({ "orientation": "auto" })),
                    w("md-p-mixer", WidgetType::AppMixer, 0, 5, 4, 2, json!({ "maxVisible": 8 })),
                    w("md-p-macros", WidgetType::MacroGrid, 0, 7, 4, 3, json!({ "groupId": "media-chill", "columns": 3, "showHeader": false })),
                ],
            },
            landscape: PageCanvas {
                cols: LANDSCAPE_COLS,
                rows: LANDSCAPE_ROWS,
                widgets: vec![
                    w("md-l-player", WidgetType::MediaPlayer, 0, 0, 6, 4, json!({ "showSourcePills": true })),
                    w("md-l-macros", WidgetType::MacroGrid, 0, 4, 6, 2, json!({ "groupId": "media-chill", "columns": 3, "showHeader": false })),
                    w("md-l-vol", WidgetType::MasterVolume, 6, 0, 1, 6, json!({ "orientation": "auto" })),
                    w("md-l-mixer", WidgetType::AppMixer, 7, 0, 5, 6, json!({ "maxVisible": 10 })),
                ],
            },
        },
        // 3. 语音大屏
        WorkspacePage {
            id: "voice-studio".to_string(),
            name: "语音大屏".to_string(),
            icon: "mic".to_string(),
            match_processes: vec![],
            lock_auto_leave: true,
            immersive: false,
            portrait: PageCanvas {
                cols: PORTRAIT_COLS,
                rows: PORTRAIT_ROWS,
                widgets: vec![
                    w("vo-p-voice", WidgetType::VoicePad, 0, 0, 4, 7, json!({ "showHistory": true, "showControls": true })),
                    w("vo-p-cursor", WidgetType::CursorBar, 0, 7, 4, 1, default_cursor_keys.clone()),
                    w("vo-p-key1", WidgetType::SingleMacro, 0, 8, 2, 2, json!({ "source": "ref", "groupId": "vibe-coding", "buttonId": "vc-continue" })),
                    w("vo-p-key2", WidgetType::SingleMacro, 2, 8, 2, 2, json!({ "source": "ref", "groupId": "vibe-coding", "buttonId": "vc-ctrl-c" })),
                ],
            },
            landscape: PageCanvas {
                cols: LANDSCAPE_COLS,
                rows: LANDSCAPE_ROWS,
                widgets: vec![
                    w("vo-l-voice", WidgetType::VoicePad, 0, 0, 8, 5, json!({ "showHistory": true, "showControls": true })),
                    w("vo-l-cursor", WidgetType::CursorBar, 0, 5, 8, 1, default_cursor_keys.clone()),
                    w("vo-l-macros", WidgetType::MacroGrid, 8, 0, 4, 6, json!({ "groupId": "vibe-coding", "columns": 2, "showHeader": false })),
                ],
            },
        },
        // 4. 触控大屏
        WorkspacePage {
            id: "trackpad-studio".to_string(),
            name: "触控大屏".to_string(),
            icon: "touch".to_string(),
            match_processes: vec![],
            lock_auto_leave: true,
            immersive: false,
            portrait: PageCanvas {
                cols: PORTRAIT_COLS,
                rows: PORTRAIT_ROWS,
                widgets: vec![
                    w("tp-p-pad", WidgetType::Trackpad, 0, 0, 4, 7, json!({ "defaultMode": "mouse", "showBottomKeys": true })),
                    w("tp-p-cursor", WidgetType::CursorBar, 0, 7, 4, 1, default_cursor_keys.clone()),
                    w("tp-p-wins", WidgetType::WindowSwitcher, 0, 8, 4, 2, json!({ "showRefresh": true })),
                ],
            },
            landscape: PageCanvas {
                cols: LANDSCAPE_COLS,
                rows: LANDSCAPE_ROWS,
                widgets: vec![
                    w("tp-l-pad", WidgetType::Trackpad, 0, 0, 9, 6, json!({ "defaultMode": "mouse", "showBottomKeys": true })),
                    w("tp-l-wins", WidgetType::WindowSwitcher, 9, 0, 3, 4, json!({ "showRefresh": true })),
                    w("tp-l-cursor", WidgetType::CursorBar, 9, 4, 3, 2, extended_cursor_keys),
                ],
            },
        },
        // 5. 常用桌面
        WorkspacePage {
            id: "general-desk".to_string(),
            name: "常用桌面".to_string(),
            icon: "layout".to_string(),
            match_processes: vec![],
            lock_auto_leave: false,
            immersive: false,
            portrait: PageCanvas {
                cols: PORTRAIT_COLS,
                rows: PORTRAIT_ROWS,
                widgets: vec![
                    w("gn-p-hud", WidgetType::SystemHud, 0, 0, 4, 1, json!({ "showCpuRam": true, "showRtt": true, "showWindowTitle": true })),
                    w("gn-p-wins", WidgetType::WindowSwitcher, 0, 1, 4, 2, json!({ "showRefresh": true })),
                    w("gn-p-macros", WidgetType::MacroGrid, 0, 3, 4, 4, json!({ "groupId": "general-desk", "columns": 2, "showHeader": false })),
                    w("gn-p-vol", WidgetType::MasterVolume, 0, 7, 4, 1, json!({ "orientation": "auto" })),
                    w("gn-p-voice", WidgetType::VoicePad, 0, 8, 4, 2, json!({ "showHistory": false, "showControls": true })),
                ],
            },
            landscape: PageCanvas {
                cols: LANDSCAPE_COLS,
                rows: LANDSCAPE_ROWS,
                widgets: vec![
                    w("gn-l-hud", WidgetType::SystemHud, 0, 0, 4, 2, json!({ "showCpuRam": true, "showRtt": true, "showWindowTitle": true })),
                    w("gn-l-wins", WidgetType::WindowSwitcher, 0, 2, 4, 4, json!({ "showRefresh": true })),
                    w("gn-l-macros", WidgetType::MacroGrid, 4, 0, 5, 6, json!({ "groupId": "general-desk", "columns": 2, "showHeader": false })),
                    w("gn-l-voice", WidgetType::VoicePad, 9, 0, 3, 4, json!({ "showHistory": false, "showControls": true })),
                    w("gn-l-vol", WidgetType::MasterVolume, 9, 4, 3, 2, json!({ "orientation": "auto" })),
                ],
            },
        },
    ]
}

pub fn default_device_layout_template() -> DeviceLayoutTemplate {
    let pages = default_pages();
    let active_page_id = pages
        .first()
        .map(|p| p.id.clone())
        .unwrap_or_else(|| "vibe-coding".to_string());
    DeviceLayoutTemplate {
        auto_switch_pages: true,
        active_page_id,
        pages,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn default_five_pages_tile_portrait_and_landscape_with_zero_overlap() {
        let pages = default_pages();
        assert_eq!(pages.len(), 5);
        validate_pages(&pages).expect("all 5 default pages must be valid");

        for page in &pages {
            let p_area: u16 = page
                .portrait
                .widgets
                .iter()
                .map(|w| (w.w as u16) * (w.h as u16))
                .sum();
            assert_eq!(
                p_area,
                (PORTRAIT_COLS as u16) * (PORTRAIT_ROWS as u16),
                "portrait area mismatch on page {}",
                page.id
            );

            let l_area: u16 = page
                .landscape
                .widgets
                .iter()
                .map(|w| (w.w as u16) * (w.h as u16))
                .sum();
            assert_eq!(
                l_area,
                (LANDSCAPE_COLS as u16) * (LANDSCAPE_ROWS as u16),
                "landscape area mismatch on page {}",
                page.id
            );
        }
    }

    #[test]
    fn validate_canvas_rejects_overlap_oob_and_undersized() {
        let overlap = PageCanvas {
            cols: 4,
            rows: 10,
            widgets: vec![
                w("a", WidgetType::MacroGrid, 0, 0, 2, 2, json!({})),
                w("b", WidgetType::MacroGrid, 1, 1, 2, 2, json!({})),
            ],
        };
        assert!(validate_canvas(&overlap, false).is_err());

        let oob = PageCanvas {
            cols: 4,
            rows: 10,
            widgets: vec![w("a", WidgetType::VoicePad, 3, 0, 2, 1, json!({}))],
        };
        assert!(validate_canvas(&oob, false).is_err());

        let tiny_trackpad = PageCanvas {
            cols: 4,
            rows: 10,
            widgets: vec![w("a", WidgetType::Trackpad, 0, 0, 1, 2, json!({}))],
        };
        assert!(validate_canvas(&tiny_trackpad, false).is_err());

        let slim_landscape_vol = PageCanvas {
            cols: 12,
            rows: 6,
            widgets: vec![w("v1", WidgetType::MasterVolume, 0, 0, 1, 6, json!({}))],
        };
        assert!(validate_canvas(&slim_landscape_vol, true).is_ok());

        let tiny_landscape_vol = PageCanvas {
            cols: 12,
            rows: 6,
            widgets: vec![w("v1", WidgetType::MasterVolume, 0, 0, 1, 1, json!({}))],
        };
        assert!(validate_canvas(&tiny_landscape_vol, true).is_err());
    }

    #[test]
    fn merge_macro_groups_upserts_incoming_and_preserves_unrelated_pc_groups() {
        let mut pc_groups = default_macro_groups();
        pc_groups.push(MacroGroup {
            id: "pc-only".to_string(),
            name: "电脑独有组".to_string(),
            icon: "star".to_string(),
            buttons: vec![],
        });

        let incoming = vec![
            MacroGroup {
                id: "vibe-coding".to_string(),
                name: "我的编程组".to_string(),
                icon: "code".to_string(),
                buttons: vec![],
            },
            MacroGroup {
                id: "phone-custom".to_string(),
                name: "手机带过来的组".to_string(),
                icon: "bolt".to_string(),
                buttons: vec![],
            },
        ];

        merge_macro_groups(&mut pc_groups, &incoming);
        assert_eq!(pc_groups.len(), 5);
        assert_eq!(
            pc_groups.iter().find(|g| g.id == "vibe-coding").unwrap().name,
            "我的编程组"
        );
        assert!(pc_groups.iter().any(|g| g.id == "pc-only"));
        assert!(pc_groups.iter().any(|g| g.id == "phone-custom"));
    }

    #[test]
    fn resolve_widget_button_handles_ref_and_inline_safely() {
        let groups = default_macro_groups();
        let mut pages = default_pages();
        let resolved_ref =
            resolve_widget_button(&groups, &pages, "voice-studio", "portrait", "vo-p-key1");
        assert_eq!(resolved_ref.unwrap().id, "vc-continue");

        pages[0].portrait.widgets.push(w(
            "inline-1",
            WidgetType::SingleMacro,
            0,
            0,
            1,
            1,
            json!({
                "source": "inline",
                "button": {
                    "id": "in-btn",
                    "label": "自定义",
                    "subtitle": "F5",
                    "icon": "play",
                    "color": "primary",
                    "actionType": "hotkey",
                    "target": "F5"
                }
            }),
        ));
        let resolved_inline =
            resolve_widget_button(&groups, &pages, "vibe-coding", "portrait", "inline-1");
        assert_eq!(resolved_inline.unwrap().target, "F5");
    }
}
