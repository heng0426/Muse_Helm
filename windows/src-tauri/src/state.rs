use crate::app_update::{AppUpdateManager, AppUpdateStatus};
use crate::clipboard::{ClipboardStore, ClipboardSyncState, PC_SOURCE_DEVICE_KEY};
use crate::file_transfer::{
    FileTransferProgress, FileTransferState, FileTransferStore, PreparedFileSend,
};
use crate::config::{
    AppConfig, ConnectionTransport, DevicePlatform, PairedDevicePublic, PROTOCOL_VERSION,
};
use crate::layout::{DeviceLayoutSummary, DeviceScreenInfo};
use chrono::{DateTime, Duration, Utc};
use serde::{Deserialize, Serialize};
use std::collections::{BTreeMap, HashMap, HashSet};
use std::sync::{Arc, Mutex, RwLock};
use tokio::sync::{broadcast, mpsc, watch};
use uuid::Uuid;

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AppAudioSession {
    pub id: String,
    pub pid: u32,
    pub process_name: String,
    pub display_name: String,
    pub volume: f32,
    pub muted: bool,
    pub active: bool,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct VolumeState {
    pub master: f32,
    pub muted: bool,
    pub sessions: Vec<AppAudioSession>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MediaSource {
    pub id: String,
    pub kind: String, // "browser_tab" | "smtc" | "wasapi_only"
    pub app_name: String,
    pub badge: String,
    pub title: String,
    pub artist: String,
    pub status: String, // "playing" | "paused" | "stopped"
    pub position_sec: Option<f64>,
    pub duration_sec: Option<f64>,
    pub can_seek: bool,
    pub can_skip: bool,
    pub volume: Option<f32>,
    pub muted: Option<bool>,
    pub pid: Option<u32>,
    pub browser_name: Option<String>,
    pub site_adapter: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub raw_app_id: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub tab_id: Option<i64>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MediaState {
    pub active_source_id: Option<String>,
    pub locked: bool,
    pub extension_connected: bool,
    pub sources: Vec<MediaSource>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct HudStats {
    pub foreground_app: String,
    pub foreground_title: String,
    pub cpu_percent: f32,
    pub memory_percent: f32,
    pub elevated_warning: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct VoiceConfigSummary {
    pub engine: String,
    pub local_model_ready: bool,
    pub cloud_configured: bool,
    pub llm_polish_enabled: bool,
    pub glossary_count: usize,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct BrowserTabMedia {
    pub tab_id: i64,
    pub browser_name: String,
    pub url: String,
    pub title: String,
    pub badge: String,
    pub site_adapter: String,
    pub status: String,
    pub position_sec: Option<f64>,
    pub duration_sec: Option<f64>,
    pub can_seek: bool,
    pub can_skip: bool,
    pub muted: bool,
    pub volume: f32,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct NotifyPayload {
    pub id: String,
    pub title: String,
    pub body: String,
    pub level: String,
    pub vibrate: bool,
    pub wake_screen: bool,
    pub timestamp: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PairingSession {
    pub code: String,
    pub expires_at: DateTime<Utc>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub enum PairRequestStatus {
    Pending,
    Approved,
    Rejected,
    Cancelled,
    Expired,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PendingPairRequestPublic {
    pub id: String,
    pub client_key: String,
    pub device_name: String,
    pub platform: DevicePlatform,
    pub transport: ConnectionTransport,
    pub peer_ip: String,
    pub verify_code: String,
    pub created_at: i64,
    pub expires_at: i64,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ApprovedPairCredentials {
    pub device_id: String,
    pub device_token: String,
    pub server_id: String,
    pub server_name: String,
    pub port: u16,
    pub lan_ips: Vec<String>,
    pub tailscale_ip: Option<String>,
    pub remote_url: String,
    pub protocol_version: u32,
}

#[derive(Debug, Clone)]
pub struct PendingPairRequestRecord {
    pub id: String,
    pub poll_secret: String,
    pub client_key: String,
    pub device_name: String,
    pub platform: DevicePlatform,
    pub transport: ConnectionTransport,
    pub peer_ip: String,
    pub verify_code: String,
    pub created_at: DateTime<Utc>,
    pub expires_at: DateTime<Utc>,
    pub status: PairRequestStatus,
    pub credentials: Option<ApprovedPairCredentials>,
    pub notify_tx: watch::Sender<PairRequestStatus>,
}

impl PendingPairRequestRecord {
    pub fn to_public(&self) -> PendingPairRequestPublic {
        PendingPairRequestPublic {
            id: self.id.clone(),
            client_key: self.client_key.clone(),
            device_name: self.device_name.clone(),
            platform: self.platform.clone(),
            transport: self.transport.clone(),
            peer_ip: self.peer_ip.clone(),
            verify_code: self.verify_code.clone(),
            created_at: self.created_at.timestamp_millis(),
            expires_at: self.expires_at.timestamp_millis(),
        }
    }
}

#[derive(Debug, Clone)]
pub struct ActiveVoiceSession {
    pub session_id: u32,
    pub auto_enter: bool,
    pub draft_mode: bool,
    pub pcm_bytes: Vec<u8>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ModelInstallProgress {
    pub running: bool,
    pub stage: String,
    pub percent: u8,
    pub error: Option<String>,
}

impl Default for ModelInstallProgress {
    fn default() -> Self {
        Self {
            running: false,
            stage: String::new(),
            percent: 0,
            error: None,
        }
    }
}

#[derive(Debug, Clone)]
pub struct ConsoleClientHandle {
    pub conn_id: String,
    pub device_id: String,
    pub device_key: String,
    pub device_name: String,
    pub screen: Option<DeviceScreenInfo>,
    pub transport: ConnectionTransport,
    pub peer_ip: String,
    pub connected_at: i64,
    pub tx: mpsc::UnboundedSender<String>,
    pub close_tx: watch::Sender<bool>,
}

pub struct AppState {
    pub config: RwLock<AppConfig>,
    pub pairing: RwLock<PairingSession>,
    pub online_devices: RwLock<HashSet<String>>,
    pub console_clients: RwLock<HashMap<String, ConsoleClientHandle>>,
    pub volume: RwLock<VolumeState>,
    pub media: RwLock<MediaState>,
    pub browser_tabs: RwLock<HashMap<String, Vec<BrowserTabMedia>>>,
    pub hud: RwLock<HudStats>,
    pub last_foreground_stem: RwLock<String>,
    pub extension_tx: RwLock<HashMap<String, mpsc::UnboundedSender<String>>>,
    pub ui_event_tx: broadcast::Sender<String>,
    pub file_progress_tx: broadcast::Sender<Vec<FileTransferProgress>>,
    pub update_status_tx: broadcast::Sender<AppUpdateStatus>,
    pub app_update: AppUpdateManager,
    pub model_progress: RwLock<ModelInstallProgress>,
    pub clipboard: Mutex<ClipboardStore>,
    pub file_transfer: Mutex<FileTransferStore>,
    pub pending_send_batch: Mutex<Option<PreparedFileSend>>,
    pub pending_pair_requests: Mutex<HashMap<String, PendingPairRequestRecord>>,
    pub pair_reject_cooldowns: Mutex<HashMap<String, DateTime<Utc>>>,
}

impl AppState {
    pub fn new(config: AppConfig) -> Arc<Self> {
        Self::new_with_update_notice(config, None)
    }

    pub fn new_with_update_notice(
        mut config: AppConfig,
        post_update_notice: Option<String>,
    ) -> Arc<Self> {
        if !config.update.skipped_version.trim().is_empty()
            && !crate::app_update::is_newer_version(
                &config.update.skipped_version,
                crate::config::APP_VERSION,
            )
        {
            config.update.skipped_version.clear();
            let _ = crate::config::save_config(&config);
        }
        let last_checked_at = config.update.last_checked_at;
        let (ui_event_tx, _) = broadcast::channel(128);
        let (file_progress_tx, _) = broadcast::channel(64);
        let (update_status_tx, _) = broadcast::channel(32);
        let clip_store = ClipboardStore::load(config.clipboard.max_history);
        let ft_store = FileTransferStore::load(config.file_transfer.max_history);

        Arc::new(Self {
            config: RwLock::new(config),
            pairing: RwLock::new(Self::generate_pairing_session()),
            online_devices: RwLock::new(HashSet::new()),
            console_clients: RwLock::new(HashMap::new()),
            volume: RwLock::new(VolumeState::default()),
            media: RwLock::new(MediaState::default()),
            browser_tabs: RwLock::new(HashMap::new()),
            hud: RwLock::new(HudStats::default()),
            last_foreground_stem: RwLock::new(String::new()),
            extension_tx: RwLock::new(HashMap::new()),
            ui_event_tx,
            file_progress_tx,
            update_status_tx,
            app_update: AppUpdateManager::new(last_checked_at, post_update_notice),
            model_progress: RwLock::new(ModelInstallProgress::default()),
            clipboard: Mutex::new(clip_store),
            file_transfer: Mutex::new(ft_store),
            pending_send_batch: Mutex::new(None),
            pending_pair_requests: Mutex::new(HashMap::new()),
            pair_reject_cooldowns: Mutex::new(HashMap::new()),
        })
    }

    pub fn generate_pairing_session() -> PairingSession {
        let raw = Uuid::new_v4().simple().to_string();
        let code: String = raw
            .chars()
            .filter(|c| c.is_ascii_alphanumeric())
            .take(6)
            .collect::<String>()
            .to_uppercase();
        PairingSession {
            code,
            expires_at: Utc::now() + Duration::minutes(10),
        }
    }

    pub fn get_or_refresh_pairing(&self) -> PairingSession {
        {
            let guard = self.pairing.read().unwrap();
            if guard.expires_at > Utc::now() + Duration::seconds(15) {
                return guard.clone();
            }
        }
        let fresh = Self::generate_pairing_session();
        *self.pairing.write().unwrap() = fresh.clone();
        fresh
    }

    pub fn rotate_pairing(&self) -> PairingSession {
        let fresh = Self::generate_pairing_session();
        *self.pairing.write().unwrap() = fresh.clone();
        fresh
    }

    pub fn prune_expired_pair_requests(&self) -> bool {
        let now = Utc::now();
        let mut changed = false;
        {
            let mut map = self.pending_pair_requests.lock().unwrap();
            for rec in map.values_mut() {
                if rec.status == PairRequestStatus::Pending && rec.expires_at <= now {
                    rec.status = PairRequestStatus::Expired;
                    let _ = rec.notify_tx.send(PairRequestStatus::Expired);
                    changed = true;
                }
            }
            let retain_cutoff = now - Duration::minutes(2);
            map.retain(|_, rec| {
                rec.status == PairRequestStatus::Pending || rec.expires_at > retain_cutoff
            });
        }
        {
            let mut cooldowns = self.pair_reject_cooldowns.lock().unwrap();
            cooldowns.retain(|_, until| *until > now);
        }
        changed
    }

    pub fn public_pending_pair_requests(&self) -> Vec<PendingPairRequestPublic> {
        let expired_any = self.prune_expired_pair_requests();
        if expired_any {
            self.emit_ui_event("pair-request-updated");
        }
        let mut list: Vec<PendingPairRequestPublic> = self
            .pending_pair_requests
            .lock()
            .unwrap()
            .values()
            .filter(|r| r.status == PairRequestStatus::Pending)
            .map(PendingPairRequestRecord::to_public)
            .collect();
        list.sort_by_key(|r| r.created_at);
        list
    }

    pub fn emit_ui_event(&self, event_name: &str) {
        let _ = self.ui_event_tx.send(event_name.to_string());
    }

    pub fn emit_file_transfer_progress(&self, snapshot: Vec<FileTransferProgress>) {
        let _ = self.file_progress_tx.send(snapshot);
    }

    pub fn emit_app_update_status(&self) {
        let snapshot = self.app_update.snapshot();
        let _ = self.update_status_tx.send(snapshot);
    }

    pub fn register_console_client(&self, handle: ConsoleClientHandle) {
        let device_id = handle.device_id.clone();
        self.console_clients
            .write()
            .unwrap()
            .insert(handle.conn_id.clone(), handle);
        self.online_devices.write().unwrap().insert(device_id);
        self.emit_ui_event("devices-updated");
    }

    pub fn unregister_console_client(&self, conn_id: &str) {
        let removed = self.console_clients.write().unwrap().remove(conn_id);
        if let Some(handle) = removed {
            let still_online = self
                .console_clients
                .read()
                .unwrap()
                .values()
                .any(|c| c.device_id == handle.device_id);
            if !still_online {
                self.online_devices.write().unwrap().remove(&handle.device_id);
            }
            self.emit_ui_event("devices-updated");
        }
    }

    pub fn replace_stale_connections(&self, device_key: &str, keep_conn_id: &str) {
        let stale: Vec<ConsoleClientHandle> = {
            let mut clients = self.console_clients.write().unwrap();
            let stale_ids: Vec<String> = clients
                .iter()
                .filter(|(id, c)| c.device_key == device_key && id.as_str() != keep_conn_id)
                .map(|(id, _)| id.clone())
                .collect();
            stale_ids
                .into_iter()
                .filter_map(|id| clients.remove(&id))
                .collect()
        };
        for handle in stale {
            let _ = handle.close_tx.send(true);
        }
    }

    pub fn online_device_keys(&self) -> Vec<String> {
        let clients = self.console_clients.read().unwrap();
        let mut set = HashSet::new();
        for c in clients.values() {
            set.insert(c.device_key.clone());
        }
        set.into_iter().collect()
    }

    fn format_envelope(event_type: &str, payload: serde_json::Value) -> Option<String> {
        let envelope = serde_json::json!({
            "v": PROTOCOL_VERSION,
            "type": event_type,
            "ts": Utc::now().timestamp_millis(),
            "payload": payload,
        });
        serde_json::to_string(&envelope).ok()
    }

    pub fn broadcast_event(&self, event_type: &str, payload: serde_json::Value) {
        if let Some(text) = Self::format_envelope(event_type, payload) {
            let txs: Vec<mpsc::UnboundedSender<String>> = self
                .console_clients
                .read()
                .unwrap()
                .values()
                .map(|c| c.tx.clone())
                .collect();
            for tx in txs {
                let _ = tx.send(text.clone());
            }
        }
        if event_type == "media.updated" {
            self.emit_ui_event("media-updated");
        }
    }

    pub fn send_to_device(&self, device_key: &str, event_type: &str, payload: serde_json::Value) {
        if let Some(text) = Self::format_envelope(event_type, payload) {
            let txs: Vec<mpsc::UnboundedSender<String>> = self
                .console_clients
                .read()
                .unwrap()
                .values()
                .filter(|c| c.device_key == device_key)
                .map(|c| c.tx.clone())
                .collect();
            for tx in txs {
                let _ = tx.send(text.clone());
            }
        }
    }

    pub fn public_devices(&self) -> Vec<PairedDevicePublic> {
        let cfg = self.config.read().unwrap();
        let online = self.online_devices.read().unwrap();
        let clients = self.console_clients.read().unwrap();
        cfg.paired_devices
            .iter()
            .map(|d| {
                let active = clients
                    .values()
                    .filter(|c| c.device_id == d.id)
                    .max_by_key(|c| c.connected_at);
                let is_online = active.is_some() || online.contains(&d.id);
                PairedDevicePublic {
                    id: d.id.clone(),
                    client_key: d.effective_key(),
                    name: d.effective_display_name(),
                    model_name: d.effective_model_name().to_string(),
                    custom_name: d.custom_name.clone(),
                    platform: d.platform.clone(),
                    paired_at: d.paired_at.clone(),
                    last_seen_at: d.last_seen_at.clone(),
                    online: is_online,
                    transport: active.map(|c| c.transport.clone()),
                    peer_ip: active.map(|c| c.peer_ip.clone()),
                }
            })
            .collect()
    }

    pub fn available_device_layout_summaries(
        &self,
        exclude_device_key: Option<&str>,
    ) -> Vec<DeviceLayoutSummary> {
        let cfg = self.config.read().unwrap();
        let online_keys: HashSet<String> = self
            .console_clients
            .read()
            .unwrap()
            .values()
            .map(|c| c.device_key.clone())
            .collect();

        cfg.device_layouts
            .values()
            .filter(|p| exclude_device_key.map(|ex| ex != p.device_key).unwrap_or(true))
            .map(|p| {
                let display_name = cfg
                    .paired_devices
                    .iter()
                    .find(|d| d.effective_key() == p.device_key)
                    .map(|d| d.effective_display_name())
                    .unwrap_or_else(|| p.device_name.clone());
                DeviceLayoutSummary {
                    device_key: p.device_key.clone(),
                    device_name: display_name,
                    page_count: p.pages.len(),
                    updated_at: p.updated_at.clone(),
                    online: online_keys.contains(&p.device_key),
                    screen: p.screen.clone(),
                }
            })
            .collect()
    }

    pub fn voice_summary(&self) -> VoiceConfigSummary {
        let cfg = self.config.read().unwrap();
        let local_ready = crate::asr::is_local_sensevoice_ready(&cfg.asr.model_dir);
        let cloud_ready = !cfg.asr.cloud_api_key.trim().is_empty()
            && !cfg.asr.cloud_base_url.trim().is_empty();
        VoiceConfigSummary {
            engine: match cfg.asr.engine {
                crate::config::AsrEngineKind::SensevoiceLocal => "sensevoice_local".to_string(),
                crate::config::AsrEngineKind::CloudOpenaiCompat => "cloud_openai_compat".to_string(),
            },
            local_model_ready: local_ready,
            cloud_configured: cloud_ready,
            llm_polish_enabled: cfg.asr.llm_polish_enabled,
            glossary_count: cfg.asr.glossary.len(),
        }
    }

    pub fn layout_updated_payload_for_device(
        &self,
        device_key: &str,
        reason: &str,
        follow_preview_page_id: Option<&str>,
    ) -> serde_json::Value {
        let cfg = self.config.read().unwrap();
        let summaries = self.available_device_layout_summaries(Some(device_key));
        let (has_layout, revision, pages, active_page_id, auto_switch) =
            if let Some(prof) = cfg.device_layouts.get(device_key) {
                (
                    true,
                    prof.layout_revision,
                    prof.pages.clone(),
                    prof.active_page_id.clone(),
                    prof.auto_switch_pages,
                )
            } else {
                (
                    false,
                    0u64,
                    cfg.default_device_layout.pages.clone(),
                    cfg.default_device_layout.active_page_id.clone(),
                    cfg.default_device_layout.auto_switch_pages,
                )
            };

        let mut obj = serde_json::json!({
            "serverId": cfg.server_id,
            "deviceKey": device_key,
            "hasDeviceLayout": has_layout,
            "layoutRevision": revision,
            "pages": pages,
            "macroGroups": cfg.macro_groups,
            "activePageId": active_page_id,
            "autoSwitchPages": auto_switch,
            "availableDeviceLayouts": summaries,
            "reason": reason,
        });
        if let Some(fp) = follow_preview_page_id {
            if let Some(map) = obj.as_object_mut() {
                map.insert("followPreviewPageId".to_string(), serde_json::json!(fp));
            }
        }
        obj
    }

    pub fn clipboard_sync_state(&self) -> ClipboardSyncState {
        self.clipboard_sync_state_for_viewer(PC_SOURCE_DEVICE_KEY)
    }

    pub fn clipboard_sync_state_for_viewer(&self, viewer_key: &str) -> ClipboardSyncState {
        let online_keys: HashSet<String> = self.online_device_keys().into_iter().collect();
        let (mut cfg, peers) = {
            let app_cfg = self.config.read().unwrap();
            let peers = crate::clipboard::build_peer_infos(&app_cfg, &online_keys, viewer_key);
            (app_cfg.clipboard.clone(), peers)
        };
        if viewer_key != PC_SOURCE_DEVICE_KEY {
            cfg.routes = BTreeMap::new();
        }
        let entries = self
            .clipboard
            .lock()
            .unwrap()
            .snapshot_entries_for_viewer(viewer_key);
        ClipboardSyncState {
            config: cfg,
            entries,
            peers,
        }
    }

    pub fn file_transfer_state_for_device(&self, device_key: Option<&str>) -> FileTransferState {
        crate::file_transfer::build_state_payload(self, device_key)
    }

    pub fn snapshot_payload_for_device(&self, device_key: &str) -> serde_json::Value {
        let clipboard_state = self.clipboard_sync_state_for_viewer(device_key);
        let (lan_ips, tailscale_ip) = crate::discovery::list_local_ips();
        let cfg = self.config.read().unwrap();
        let volume = self.volume.read().unwrap().clone();
        let media = self.media.read().unwrap().clone();
        let hud = self.hud.read().unwrap().clone();
        let voice = self.voice_summary();
        let file_transfer_state = FileTransferState {
            config: cfg.file_transfer.clone(),
            items: self
                .file_transfer
                .lock()
                .unwrap()
                .snapshot_items(Some(device_key)),
            send_to_installed: crate::file_transfer::is_sendto_installed(),
            effective_download_dir: crate::file_transfer::effective_download_dir(&cfg.file_transfer)
                .to_string_lossy()
                .to_string(),
            active_transfers: Vec::new(),
        };
        let android_update = crate::android_update::resolve_android_update().map(|(m, _)| m);
        let summaries = self.available_device_layout_summaries(Some(device_key));

        let (has_layout, revision, pages, active_page_id, auto_switch) =
            if let Some(prof) = cfg.device_layouts.get(device_key) {
                (
                    true,
                    prof.layout_revision,
                    prof.pages.clone(),
                    prof.active_page_id.clone(),
                    prof.auto_switch_pages,
                )
            } else {
                (
                    false,
                    0u64,
                    cfg.default_device_layout.pages.clone(),
                    cfg.default_device_layout.active_page_id.clone(),
                    cfg.default_device_layout.auto_switch_pages,
                )
            };

        serde_json::json!({
            "serverId": cfg.server_id,
            "serverName": cfg.server_name,
            "deviceKey": device_key,
            "hasDeviceLayout": has_layout,
            "layoutRevision": revision,
            "pages": pages,
            "macroGroups": cfg.macro_groups,
            "activePageId": active_page_id,
            "autoSwitchPages": auto_switch,
            "availableDeviceLayouts": summaries,
            "lanIps": lan_ips,
            "tailscaleIp": tailscale_ip,
            "volume": volume,
            "media": media,
            "voice": voice,
            "hud": hud,
            "clipboard": clipboard_state,
            "fileTransfer": file_transfer_state,
            "androidUpdate": android_update,
        })
    }

    pub fn notify_device_layout_updated(
        &self,
        device_key: &str,
        reason: &str,
        follow_preview_page_id: Option<&str>,
    ) {
        let payload =
            self.layout_updated_payload_for_device(device_key, reason, follow_preview_page_id);
        self.send_to_device(device_key, "layout.updated", payload);
        self.emit_ui_event("layout-updated");
    }

    pub fn notify_all_devices_layout_updated(&self, reason: &str) {
        let keys = self.online_device_keys();
        for key in keys {
            let payload = self.layout_updated_payload_for_device(&key, reason, None);
            self.send_to_device(&key, "layout.updated", payload);
        }
        self.emit_ui_event("layout-updated");
    }

    pub fn notify_all_devices_snapshot(&self) {
        let keys = self.online_device_keys();
        for key in keys {
            let payload = self.snapshot_payload_for_device(&key);
            self.send_to_device(&key, "state.snapshot", payload);
        }
    }
}
