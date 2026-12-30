use crate::layout::{
    default_device_layout_template, default_macro_groups, default_pages,
    ensure_valid_active_page_id, DeviceLayoutProfile, DeviceLayoutTemplate, MacroGroup,
};
use chrono::Utc;
use serde::{Deserialize, Serialize};
use std::collections::BTreeMap;
use std::fs;
use std::path::{Path, PathBuf};
use uuid::Uuid;

pub const APP_VERSION: &str = env!("CARGO_PKG_VERSION");
pub const PROTOCOL_VERSION: u32 = 2;
pub const CONFIG_SCHEMA_VERSION: u32 = 2;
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
    #[serde(default)]
    pub model_name: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub custom_name: Option<String>,
    pub platform: DevicePlatform,
    pub token: String,
    pub paired_at: String,
    pub last_seen_at: String,
}

impl PairedDevice {
    pub fn effective_key(&self) -> String {
        if self.client_key.trim().is_empty() {
            format!("dev-{}", self.id)
        } else {
            self.client_key.clone()
        }
    }

    pub fn effective_model_name(&self) -> &str {
        if !self.model_name.trim().is_empty() {
            &self.model_name
        } else {
            &self.name
        }
    }

    pub fn effective_display_name(&self) -> String {
        self.custom_name
            .as_deref()
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(str::to_string)
            .unwrap_or_else(|| {
                let m = self.effective_model_name().trim();
                if m.is_empty() {
                    "未命名设备".to_string()
                } else {
                    m.to_string()
                }
            })
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub enum ConnectionTransport {
    Usb,
    Lan,
    Tailscale,
    Remote,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PairedDevicePublic {
    pub id: String,
    pub client_key: String,
    pub name: String,
    #[serde(default)]
    pub model_name: String,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub custom_name: Option<String>,
    pub platform: DevicePlatform,
    pub paired_at: String,
    pub last_seen_at: String,
    pub online: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub transport: Option<ConnectionTransport>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub peer_ip: Option<String>,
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

#[derive(Debug, Clone, Default, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct ClipboardNodeRoute {
    #[serde(default)]
    pub push_targets: Vec<String>,
    #[serde(default)]
    pub accept_sources: Vec<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct ClipboardConfig {
    #[serde(default = "default_true")]
    pub enabled: bool,
    #[serde(default = "default_true")]
    pub auto_push_pc: bool,
    #[serde(default = "default_true")]
    pub auto_apply_remote: bool,
    #[serde(default = "default_true")]
    pub sync_images: bool,
    #[serde(default = "default_max_image_mb")]
    pub max_image_mb: u32,
    #[serde(default = "default_max_clipboard_history")]
    pub max_history: usize,
    #[serde(default)]
    pub routes: BTreeMap<String, ClipboardNodeRoute>,
}

fn default_max_image_mb() -> u32 {
    10
}

fn default_max_clipboard_history() -> usize {
    30
}

impl Default for ClipboardConfig {
    fn default() -> Self {
        Self {
            enabled: true,
            auto_push_pc: true,
            auto_apply_remote: true,
            sync_images: true,
            max_image_mb: default_max_image_mb(),
            max_history: default_max_clipboard_history(),
            routes: BTreeMap::new(),
        }
    }
}

fn split_authority_host_port(authority: &str) -> Result<(&str, Option<u16>), String> {
    if authority.starts_with('[') {
        let Some(end) = authority.find(']') else {
            return Err("远程地址 IPv6 格式无效".to_string());
        };
        let host = &authority[1..end];
        let rest = &authority[end + 1..];
        if rest.is_empty() {
            return Ok((host, None));
        }
        let Some(port_str) = rest.strip_prefix(':') else {
            return Err("远程地址端口格式无效".to_string());
        };
        let port = port_str
            .parse::<u16>()
            .map_err(|_| "远程地址端口号无效".to_string())?;
        return Ok((host, Some(port)));
    }
    if authority.matches(':').count() == 1 {
        let (host, port_str) = authority.split_once(':').unwrap();
        let port = port_str
            .parse::<u16>()
            .map_err(|_| "远程地址端口号无效".to_string())?;
        return Ok((host, Some(port)));
    }
    Ok((authority, None))
}

fn is_tailscale_or_ip_host(host: &str) -> bool {
    let lower = host.to_ascii_lowercase();
    if lower.ends_with(".ts.net") {
        return true;
    }
    host.parse::<std::net::IpAddr>().is_ok()
}

pub fn normalize_remote_url(raw: &str, default_port: u16) -> Result<String, String> {
    let trimmed = raw.trim().trim_end_matches('/');
    if trimmed.is_empty() {
        return Ok(String::new());
    }
    if trimmed.chars().any(char::is_whitespace) {
        return Err("远程地址不能包含空格".to_string());
    }
    if trimmed.contains('?') || trimmed.contains('#') {
        return Err("远程地址不要包含查询参数或 # 锚点".to_string());
    }

    let safe_port = default_port.max(1);
    let lower = trimmed.to_ascii_lowercase();
    let (explicit_scheme, rest) = if let Some(idx) = trimmed.find("://") {
        let scheme = &lower[..idx];
        if scheme != "http" && scheme != "https" {
            return Err("远程地址仅支持 http:// 或 https://（也可直接填写 Tailscale IP）".to_string());
        }
        (Some(scheme.to_string()), &trimmed[idx + 3..])
    } else {
        (None, trimmed)
    };

    let (authority, path) = match rest.find('/') {
        Some(idx) => (&rest[..idx], &rest[idx..]),
        None => (rest, ""),
    };
    if authority.is_empty() {
        return Err("远程地址缺少有效域名或 IP".to_string());
    }

    // Handle bare IPv6 without brackets (e.g. fd7a:115c:a1e0::1)
    let (host, port) = if !authority.starts_with('[')
        && authority.matches(':').count() > 1
        && authority.parse::<std::net::Ipv6Addr>().is_ok()
    {
        (authority, None)
    } else {
        split_authority_host_port(authority)?
    };
    if host.is_empty() {
        return Err("远程地址缺少有效域名或 IP".to_string());
    }

    let is_ip_or_ts = is_tailscale_or_ip_host(host);
    if !is_ip_or_ts && !host.contains('.') && !host.eq_ignore_ascii_case("localhost") {
        return Err("远程地址格式无效，请输入 Tailscale IP（如 100.116.7.63）或完整域名".to_string());
    }

    let scheme = explicit_scheme.unwrap_or_else(|| {
        if is_ip_or_ts || host.eq_ignore_ascii_case("localhost") {
            "http".to_string()
        } else {
            "https".to_string()
        }
    });

    let effective_port = match port {
        Some(p) => Some(p),
        None if scheme == "http" && (is_ip_or_ts || host.eq_ignore_ascii_case("localhost")) => {
            Some(safe_port)
        }
        None => None,
    };

    let formatted_host = if host.contains(':') && !host.starts_with('[') {
        format!("[{host}]")
    } else {
        host.to_string()
    };

    let port_part = match effective_port {
        Some(443) if scheme == "https" => String::new(),
        Some(80) if scheme == "http" => String::new(),
        Some(p) => format!(":{p}"),
        None => String::new(),
    };

    Ok(format!("{scheme}://{formatted_host}{port_part}{path}"))
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct FileTransferConfig {
    #[serde(default = "default_true")]
    pub enabled: bool,
    #[serde(default = "default_true")]
    pub auto_offer_clipboard_files: bool,
    #[serde(default = "default_auto_receive_max_mb")]
    pub auto_receive_max_mb: u32,
    #[serde(default)]
    pub download_dir: String,
    #[serde(default = "default_max_file_transfer_history")]
    pub max_history: usize,
}

fn default_auto_receive_max_mb() -> u32 {
    100
}

fn default_max_file_transfer_history() -> usize {
    20
}

impl Default for FileTransferConfig {
    fn default() -> Self {
        Self {
            enabled: true,
            auto_offer_clipboard_files: true,
            auto_receive_max_mb: default_auto_receive_max_mb(),
            download_dir: String::new(),
            max_history: default_max_file_transfer_history(),
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct UpdateConfig {
    #[serde(default = "default_true")]
    pub auto_check: bool,
    #[serde(default = "default_true")]
    pub auto_sync_android_ota: bool,
    #[serde(default)]
    pub skipped_version: String,
    #[serde(default)]
    pub last_checked_at: i64,
}

impl Default for UpdateConfig {
    fn default() -> Self {
        Self {
            auto_check: true,
            auto_sync_android_ota: true,
            skipped_version: String::new(),
            last_checked_at: 0,
        }
    }
}

fn default_server_id() -> String {
    Uuid::new_v4().to_string()
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AppConfig {
    pub version: u32,
    #[serde(default = "default_server_id")]
    pub server_id: String,
    pub server_name: String,
    pub port: u16,
    pub theme: String, // "system" | "light" | "dark"
    #[serde(default = "default_ui_style")]
    pub ui_style: String, // "heroui" | "glass"
    pub autostart: bool,
    pub minimize_to_tray: bool,
    pub allow_lan_webhook: bool,
    pub webhook_token: String,
    pub adb_path: String,
    #[serde(default = "default_true")]
    pub auto_usb_tunnel: bool,
    #[serde(default)]
    pub remote_url: String,
    #[serde(default = "default_true")]
    pub block_remote_pairing: bool,
    #[serde(default)]
    pub proxy: ProxyConfig,
    #[serde(default)]
    pub update: UpdateConfig,
    #[serde(default)]
    pub clipboard: ClipboardConfig,
    #[serde(default)]
    pub file_transfer: FileTransferConfig,
    #[serde(default)]
    pub paired_devices: Vec<PairedDevice>,
    #[serde(default = "default_macro_groups")]
    pub macro_groups: Vec<MacroGroup>,
    #[serde(default = "default_device_layout_template")]
    pub default_device_layout: DeviceLayoutTemplate,
    #[serde(default)]
    pub device_layouts: BTreeMap<String, DeviceLayoutProfile>,
    #[serde(default)]
    pub asr: AsrConfig,
}

impl Default for AppConfig {
    fn default() -> Self {
        let host = std::env::var("COMPUTERNAME").unwrap_or_else(|_| "Windows-PC".to_string());
        Self {
            version: CONFIG_SCHEMA_VERSION,
            server_id: Uuid::new_v4().to_string(),
            server_name: host,
            port: DEFAULT_HTTP_PORT,
            theme: "system".to_string(),
            ui_style: default_ui_style(),
            autostart: false,
            minimize_to_tray: true,
            allow_lan_webhook: false,
            webhook_token: Uuid::new_v4().simple().to_string(),
            adb_path: r"D:\Develop\Android\Sdk\platform-tools\adb.exe".to_string(),
            auto_usb_tunnel: true,
            remote_url: String::new(),
            block_remote_pairing: true,
            proxy: ProxyConfig::default(),
            update: UpdateConfig::default(),
            clipboard: ClipboardConfig::default(),
            file_transfer: FileTransferConfig::default(),
            paired_devices: Vec::new(),
            macro_groups: default_macro_groups(),
            default_device_layout: default_device_layout_template(),
            device_layouts: BTreeMap::new(),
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

// One-time loader for v1 config.json migration (never written back in v1 format).
#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct LegacySceneProfileV1 {
    id: String,
    name: String,
    #[serde(default)]
    icon: String,
    #[serde(default)]
    match_processes: Vec<String>,
    #[serde(default)]
    buttons: Vec<CustomButton>,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct LegacyAppConfigV1 {
    #[serde(default)]
    server_name: String,
    #[serde(default = "default_port")]
    port: u16,
    #[serde(default = "default_theme")]
    theme: String,
    #[serde(default)]
    autostart: bool,
    #[serde(default = "default_true")]
    minimize_to_tray: bool,
    #[serde(default = "default_true")]
    auto_switch_profiles: bool,
    #[serde(default)]
    allow_lan_webhook: bool,
    #[serde(default)]
    webhook_token: String,
    #[serde(default)]
    adb_path: String,
    #[serde(default)]
    proxy: ProxyConfig,
    #[serde(default)]
    paired_devices: Vec<PairedDevice>,
    #[serde(default)]
    profiles: Vec<LegacySceneProfileV1>,
    #[serde(default)]
    asr: AsrConfig,
}

fn default_port() -> u16 {
    DEFAULT_HTTP_PORT
}

fn default_theme() -> String {
    "system".to_string()
}

fn default_ui_style() -> String {
    "heroui".to_string()
}

fn default_true() -> bool {
    true
}

/// Parses v2 config directly, or performs lossless one-time v1 -> v2 migration.
/// Returns `(config, needs_save)`.
pub fn parse_or_migrate_config(raw: &str) -> Result<(AppConfig, bool), String> {
    let val: serde_json::Value =
        serde_json::from_str(raw).map_err(|e| format!("解析 JSON 失败: {e}"))?;
    let ver = val.get("version").and_then(|v| v.as_u64()).unwrap_or(1);

    if ver >= 2 && val.get("defaultDeviceLayout").is_some() {
        let mut cfg: AppConfig =
            serde_json::from_value(val).map_err(|e| format!("解析 v2 配置失败: {e}"))?;
        let mut touched = false;
        if cfg.server_id.trim().is_empty() {
            cfg.server_id = Uuid::new_v4().to_string();
            touched = true;
        }
        if cfg.default_device_layout.pages.is_empty() {
            cfg.default_device_layout = default_device_layout_template();
            touched = true;
        } else {
            let valid_active = ensure_valid_active_page_id(
                &cfg.default_device_layout.pages,
                &cfg.default_device_layout.active_page_id,
            );
            if valid_active != cfg.default_device_layout.active_page_id {
                cfg.default_device_layout.active_page_id = valid_active;
                touched = true;
            }
        }
        if cfg.macro_groups.is_empty() {
            cfg.macro_groups = default_macro_groups();
            touched = true;
        }
        for dev in &mut cfg.paired_devices {
            if dev.model_name.trim().is_empty() {
                dev.model_name = dev.name.clone();
                touched = true;
            }
            let display = dev.effective_display_name();
            if dev.name != display {
                dev.name = display;
                touched = true;
            }
        }
        if crate::clipboard::ensure_clipboard_routes(&mut cfg) {
            touched = true;
        }
        return Ok((cfg, touched));
    }

    // One-time v1 -> v2 migration
    let legacy: LegacyAppConfigV1 =
        serde_json::from_value(val).map_err(|e| format!("解析旧版 v1 配置失败: {e}"))?;
    let defaults = AppConfig::default();

    let macro_groups: Vec<MacroGroup> = if legacy.profiles.is_empty() {
        default_macro_groups()
    } else {
        legacy
            .profiles
            .iter()
            .map(|p| MacroGroup {
                id: p.id.clone(),
                name: p.name.clone(),
                icon: if p.icon.trim().is_empty() {
                    "sparkles".to_string()
                } else {
                    p.icon.clone()
                },
                buttons: p.buttons.clone(),
            })
            .collect()
    };

    let mut pages = default_pages();
    for lp in &legacy.profiles {
        let target_page_id = match lp.id.as_str() {
            "vibe-coding" => Some("vibe-coding"),
            "media-chill" => Some("media-studio"),
            "general-desk" => Some("general-desk"),
            _ => None,
        };
        if let Some(pid) = target_page_id {
            if let Some(page) = pages.iter_mut().find(|p| p.id == pid) {
                page.match_processes = lp.match_processes.clone();
            }
        }
    }

    let default_device_layout = DeviceLayoutTemplate {
        auto_switch_pages: legacy.auto_switch_profiles,
        active_page_id: pages
            .first()
            .map(|p| p.id.clone())
            .unwrap_or_else(|| "vibe-coding".to_string()),
        pages,
    };

    let migrated = AppConfig {
        version: CONFIG_SCHEMA_VERSION,
        server_id: Uuid::new_v4().to_string(),
        server_name: if legacy.server_name.trim().is_empty() {
            defaults.server_name
        } else {
            legacy.server_name
        },
        port: if legacy.port >= 1024 {
            legacy.port
        } else {
            DEFAULT_HTTP_PORT
        },
        theme: legacy.theme,
        ui_style: default_ui_style(),
        autostart: legacy.autostart,
        minimize_to_tray: legacy.minimize_to_tray,
        allow_lan_webhook: legacy.allow_lan_webhook,
        webhook_token: if legacy.webhook_token.trim().is_empty() {
            defaults.webhook_token
        } else {
            legacy.webhook_token
        },
        adb_path: if legacy.adb_path.trim().is_empty() {
            defaults.adb_path
        } else {
            legacy.adb_path
        },
        auto_usb_tunnel: true,
        remote_url: String::new(),
        block_remote_pairing: true,
        proxy: legacy.proxy,
        update: UpdateConfig::default(),
        clipboard: ClipboardConfig::default(),
        file_transfer: FileTransferConfig::default(),
        paired_devices: legacy.paired_devices,
        macro_groups,
        default_device_layout,
        device_layouts: BTreeMap::new(),
        asr: legacy.asr,
    };

    let mut migrated = migrated;
    for dev in &mut migrated.paired_devices {
        if dev.model_name.trim().is_empty() {
            dev.model_name = dev.name.clone();
        }
        dev.name = dev.effective_display_name();
    }
    crate::clipboard::ensure_clipboard_routes(&mut migrated);

    Ok((migrated, true))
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
        if let Ok((cfg, needs_save)) = parse_or_migrate_config(&raw) {
            if needs_save {
                let _ = save_config(&cfg);
            }
            return cfg;
        }
    }
    let cfg = AppConfig::default();
    let _ = save_config(&cfg);
    cfg
}

/// Atomic write (`.tmp -> rename`) with 3 rotating backups in `backups/`.
pub fn save_config(cfg: &AppConfig) -> Result<(), String> {
    if cfg!(test) {
        return Ok(());
    }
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

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn migrates_v1_config_preserving_devices_asr_proxy_and_custom_macros() {
        let v1_json = serde_json::json!({
            "version": 1,
            "serverName": "Heng-PC",
            "port": 28910,
            "theme": "dark",
            "autostart": true,
            "minimizeToTray": true,
            "autoSwitchProfiles": false,
            "activeProfileId": "media-chill",
            "allowLanWebhook": true,
            "webhookToken": "tok-abc",
            "adbPath": "D:\\adb.exe",
            "proxy": { "mode": "custom", "url": "http://127.0.0.1:7890" },
            "pairedDevices": [{
                "id": "dev-1",
                "clientKey": "and-xiaomi11",
                "name": "Xiaomi 11",
                "platform": "android",
                "token": "secret-tok",
                "pairedAt": "2026-01-01T00:00:00Z",
                "lastSeenAt": "2026-01-02T00:00:00Z"
            }],
            "profiles": [
                {
                    "id": "vibe-coding",
                    "name": "我的编程",
                    "icon": "code",
                    "matchProcesses": ["Code.exe", "Idea64.exe"],
                    "buttons": [{
                        "id": "custom-b1",
                        "label": "提交",
                        "subtitle": "git commit",
                        "icon": "git",
                        "color": "primary",
                        "actionType": "inject_text",
                        "target": "git commit"
                    }]
                },
                {
                    "id": "extra-scene",
                    "name": "自定义组",
                    "icon": "star",
                    "matchProcesses": [],
                    "buttons": []
                }
            ],
            "asr": {
                "engine": "cloud_openai_compat",
                "modelDir": "D:\\models",
                "cloudProvider": "openai",
                "cloudBaseUrl": "https://api.example.com/v1/audio/transcriptions",
                "cloudApiKey": "sk-test-secret",
                "cloudModel": "whisper-1",
                "language": "zh",
                "llmPolishEnabled": false,
                "llmBaseUrl": "",
                "llmApiKey": "",
                "llmModel": "",
                "glossary": []
            }
        })
        .to_string();

        let (cfg, migrated) = parse_or_migrate_config(&v1_json).expect("v1 migration must succeed");
        assert!(migrated);
        assert_eq!(cfg.version, CONFIG_SCHEMA_VERSION);
        assert!(!cfg.server_id.is_empty());
        assert_eq!(cfg.server_name, "Heng-PC");
        assert_eq!(cfg.paired_devices.len(), 1);
        assert_eq!(cfg.paired_devices[0].token, "secret-tok");
        assert_eq!(cfg.asr.cloud_api_key, "sk-test-secret");
        assert_eq!(cfg.proxy.url, "http://127.0.0.1:7890");
        assert!(!cfg.default_device_layout.auto_switch_pages);
        assert_eq!(cfg.macro_groups.len(), 2);
        assert_eq!(cfg.macro_groups[0].buttons[0].id, "custom-b1");
        assert_eq!(cfg.default_device_layout.pages.len(), 5);
        assert_eq!(
            cfg.default_device_layout.pages[0].match_processes,
            vec!["Code.exe", "Idea64.exe"]
        );

        // Round-trip v2 should not flag migration again
        let v2_json = serde_json::to_string(&cfg).unwrap();
        let (cfg2, migrated2) = parse_or_migrate_config(&v2_json).unwrap();
        assert!(!migrated2);
        assert_eq!(cfg2.server_id, cfg.server_id);
        assert_eq!(cfg2.macro_groups.len(), 2);
        assert!(cfg2.block_remote_pairing);
        assert!(cfg2.clipboard.enabled);
    }

    #[test]
    fn normalizes_and_validates_remote_url() {
        assert_eq!(normalize_remote_url("", 28910).unwrap(), "");
        assert_eq!(
            normalize_remote_url("100.116.7.63", 28910).unwrap(),
            "http://100.116.7.63:28910"
        );
        assert_eq!(
            normalize_remote_url("100.116.7.63:29999/", 28910).unwrap(),
            "http://100.116.7.63:29999"
        );
        assert_eq!(
            normalize_remote_url("http://100.116.7.63/", 28910).unwrap(),
            "http://100.116.7.63:28910"
        );
        assert_eq!(
            normalize_remote_url("heng-homepc.tail1234.ts.net", 28910).unwrap(),
            "http://heng-homepc.tail1234.ts.net:28910"
        );
        assert_eq!(
            normalize_remote_url("  https://helm.example.com/  ", 28910).unwrap(),
            "https://helm.example.com"
        );
        assert_eq!(
            normalize_remote_url("helm.example.com/", 28910).unwrap(),
            "https://helm.example.com"
        );
        assert!(normalize_remote_url("not-a-host", 28910).is_err());
        assert!(normalize_remote_url("https://helm.example.com?a=1", 28910).is_err());
    }
}
