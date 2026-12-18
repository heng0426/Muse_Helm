use chrono::Utc;
use serde::{Deserialize, Serialize};
use std::fs;
use std::path::{Path, PathBuf};
use uuid::Uuid;

pub const APP_VERSION: &str = "1.1.0";
pub const PROTOCOL_VERSION: u32 = 1;
pub const DEFAULT_HTTP_PORT: u16 = 28910;
pub const DEFAULT_DISCOVERY_PORT: u16 = 28911;
pub const DEFAULT_MODEL_DIR: &str = r"D:\Develop\AI-Cache\muse-helm";

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub enum DevicePlatform {
    Android,
    Web,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PairedDevice {
    pub id: String,
    #[serde(default)]
    pub client_key: String,
    pub name: String,
    pub platform: DevicePlatform,
    pub token: String,
    pub paired_at: String,
    pub last_seen_at: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PairedDevicePublic {
    pub id: String,
    pub name: String,
    pub platform: DevicePlatform,
    pub paired_at: String,
    pub last_seen_at: String,
    pub online: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub enum MacroActionType {
    LaunchApp,
    Hotkey,
    MacroSequence,
    InjectText,
    RunCommand,
    ConsoleAction,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MacroStep {
    pub kind: String, // "hotkey" | "text" | "delay"
    pub value: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CustomButton {
    pub id: String,
    pub label: String,
    #[serde(default)]
    pub subtitle: String,
    #[serde(default = "default_btn_icon")]
    pub icon: String,
    #[serde(default = "default_btn_color")]
    pub color: String, // primary | secondary | tertiary | danger | neutral
    pub action_type: MacroActionType,
    pub target: String,
    #[serde(default)]
    pub args: String,
    #[serde(default)]
    pub auto_enter: bool,
    #[serde(default)]
    pub steps: Vec<MacroStep>,
}

fn default_btn_icon() -> String {
    "zap".to_string()
}

fn default_btn_color() -> String {
    "neutral".to_string()
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SceneProfile {
    pub id: String,
    pub name: String,
    #[serde(default = "default_scene_icon")]
    pub icon: String,
    #[serde(default)]
    pub match_processes: Vec<String>,
    #[serde(default)]
    pub buttons: Vec<CustomButton>,
}

fn default_scene_icon() -> String {
    "sparkles".to_string()
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub enum AsrEngineKind {
    SensevoiceLocal,
    CloudOpenaiCompat,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct GlossaryEntry {
    pub from: String,
    pub to: String,
    #[serde(default)]
    pub case_sensitive: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AsrConfig {
    pub engine: AsrEngineKind,
    pub model_dir: String,
    pub cloud_provider: String, // "siliconflow" | "openai" | "groq" | "gemini" | "custom"
    pub cloud_base_url: String,
    pub cloud_api_key: String,
    pub cloud_model: String,
    pub language: String, // "auto" | "zh" | "en"
    pub llm_polish_enabled: bool,
    pub llm_base_url: String,
    pub llm_api_key: String,
    pub llm_model: String,
    pub glossary: Vec<GlossaryEntry>,
}

impl Default for AsrConfig {
    fn default() -> Self {
        Self {
            engine: AsrEngineKind::SensevoiceLocal,
            model_dir: DEFAULT_MODEL_DIR.to_string(),
            cloud_provider: "siliconflow".to_string(),
            cloud_base_url: "https://api.siliconflow.cn/v1/audio/transcriptions".to_string(),
            cloud_api_key: String::new(),
            cloud_model: "FunAudioLLM/SenseVoiceSmall".to_string(),
            language: "auto".to_string(),
            llm_polish_enabled: false,
            llm_base_url: String::new(),
            llm_api_key: String::new(),
            llm_model: String::new(),
            glossary: default_glossary(),
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub enum ProxyMode {
    System,
    Custom,
    Direct,
}

impl Default for ProxyMode {
    fn default() -> Self {
        Self::System
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct ProxyConfig {
    #[serde(default)]
    pub mode: ProxyMode,
    #[serde(default)]
    pub url: String,
}

impl Default for ProxyConfig {
    fn default() -> Self {
        Self {
            mode: ProxyMode::System,
            url: String::new(),
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AppConfig {
    pub version: u32,
    pub server_name: String,
    pub port: u16,
    pub theme: String, // "system" | "light" | "dark"
    pub autostart: bool,
    pub minimize_to_tray: bool,
    pub auto_switch_profiles: bool,
    pub active_profile_id: String,
    pub allow_lan_webhook: bool,
    pub webhook_token: String,
    pub adb_path: String,
    #[serde(default)]
    pub proxy: ProxyConfig,
    pub paired_devices: Vec<PairedDevice>,
    pub profiles: Vec<SceneProfile>,
    pub asr: AsrConfig,
}

impl Default for AppConfig {
    fn default() -> Self {
        let host = std::env::var("COMPUTERNAME").unwrap_or_else(|_| "Windows-PC".to_string());
        let profiles = default_profiles();
        let active_profile_id = profiles
            .first()
            .map(|p| p.id.clone())
            .unwrap_or_else(|| "vibe-coding".to_string());

        Self {
            version: 1,
            server_name: host,
            port: DEFAULT_HTTP_PORT,
            theme: "system".to_string(),
            autostart: false,
            minimize_to_tray: true,
            auto_switch_profiles: true,
            active_profile_id,
            allow_lan_webhook: false,
            webhook_token: Uuid::new_v4().simple().to_string(),
            adb_path: r"D:\Develop\Android\Sdk\platform-tools\adb.exe".to_string(),
            proxy: ProxyConfig::default(),
            paired_devices: Vec::new(),
            profiles,
            asr: AsrConfig::default(),
        }
    }
}

pub fn default_glossary() -> Vec<GlossaryEntry> {
    vec![
        ("泰瑞", "Tauri"),
        ("他瑞", "Tauri"),
        ("安提格拉维提", "Antigravity"),
        ("拉斯特", "Rust"),
        ("瑞爱克特", "React"),
        ("科特林", "Kotlin"),
        ("康波斯", "Compose"),
        ("维艾斯抠德", "VS Code"),
        ("给特", "git"),
        ("克密特", "commit"),
        ("布兰奇", "branch"),
        ("杰森", "JSON"),
        ("派森", "Python"),
        ("维特", "Vite"),
        ("太尔温德", "Tailwind"),
        ("安卓", "Android"),
    ]
    .into_iter()
    .map(|(from, to)| GlossaryEntry {
        from: from.to_string(),
        to: to.to_string(),
        case_sensitive: false,
    })
    .collect()
}

pub fn default_profiles() -> Vec<SceneProfile> {
    vec![
        SceneProfile {
            id: "vibe-coding".to_string(),
            name: "Vibe Coding".to_string(),
            icon: "code".to_string(),
            match_processes: vec![
                "Code.exe".to_string(),
                "Antigravity.exe".to_string(),
                "WindowsTerminal.exe".to_string(),
                "Cursor.exe".to_string(),
            ],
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
                    subtitle: "Ctrl+K S".to_string(),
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
        SceneProfile {
            id: "media-chill".to_string(),
            name: "影音刷视频".to_string(),
            icon: "film".to_string(),
            match_processes: vec![
                "Douyin.exe".to_string(),
                "PotPlayerMini64.exe".to_string(),
                "vlc.exe".to_string(),
                "cloudmusic.exe".to_string(),
            ],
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
        SceneProfile {
            id: "general-desk".to_string(),
            name: "常用桌面".to_string(),
            icon: "layout".to_string(),
            match_processes: vec![],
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

/// Single authoritative config directory resolver per Section 5.5 of local dev spec:
/// Dynamically resolves `<Documents>\HengSwDoc\Muse_Helm\` with zero hardcoded usernames.
pub fn config_root_dir() -> PathBuf {
    let base = dirs::document_dir()
        .or_else(dirs::home_dir)
        .unwrap_or_else(|| PathBuf::from("."));
    base.join("HengSwDoc").join("Muse_Helm")
}

pub fn config_file_path() -> PathBuf {
    config_root_dir().join("config.json")
}

pub fn load_config() -> AppConfig {
    let path = config_file_path();
    if let Ok(raw) = fs::read_to_string(&path) {
        if let Ok(cfg) = serde_json::from_str::<AppConfig>(&raw) {
            return cfg;
        }
    }
    let cfg = AppConfig::default();
    let _ = save_config(&cfg);
    cfg
}

/// Atomic write (`.tmp -> rename`) with 3 rotating backups in `backups/`.
pub fn save_config(cfg: &AppConfig) -> Result<(), String> {
    let root = config_root_dir();
    fs::create_dir_all(&root).map_err(|e| format!("创建配置目录失败: {e}"))?;

    let path = config_file_path();
    if path.exists() {
        let _ = rotate_backup(&root, &path);
    }

    let json = serde_json::to_string_pretty(cfg).map_err(|e| format!("序列化配置失败: {e}"))?;
    let tmp = root.join("config.json.tmp");
    fs::write(&tmp, json).map_err(|e| format!("写入临时配置失败: {e}"))?;
    fs::rename(&tmp, &path).map_err(|e| format!("原子替换配置失败: {e}"))?;
    Ok(())
}

fn rotate_backup(root: &Path, src: &Path) -> Result<(), String> {
    let backup_dir = root.join("backups");
    fs::create_dir_all(&backup_dir).map_err(|e| e.to_string())?;
    let ts = Utc::now().format("%Y%m%d-%H%M%S").to_string();
    let dest = backup_dir.join(format!("config-{ts}.json"));
    let _ = fs::copy(src, dest);

    let mut entries: Vec<PathBuf> = fs::read_dir(&backup_dir)
        .ok()
        .into_iter()
        .flatten()
        .filter_map(|e| e.ok().map(|x| x.path()))
        .filter(|p| p.extension().and_then(|s| s.to_str()) == Some("json"))
        .collect();
    entries.sort();
    while entries.len() > 3 {
        if let Some(oldest) = entries.first().cloned() {
            let _ = fs::remove_file(oldest);
            entries.remove(0);
        }
    }
    Ok(())
}
