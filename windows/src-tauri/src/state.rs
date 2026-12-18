use crate::config::{AppConfig, PairedDevicePublic};
use chrono::{DateTime, Duration, Utc};
use serde::{Deserialize, Serialize};
use std::collections::{HashMap, HashSet};
use std::sync::{Arc, RwLock};
use tokio::sync::{broadcast, mpsc};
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
    pub active_profile_id: String,
    pub auto_switch_profiles: bool,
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

pub struct AppState {
    pub config: RwLock<AppConfig>,
    pub pairing: RwLock<PairingSession>,
    pub online_devices: RwLock<HashSet<String>>,
    pub volume: RwLock<VolumeState>,
    pub media: RwLock<MediaState>,
    pub browser_tabs: RwLock<HashMap<String, Vec<BrowserTabMedia>>>,
    pub hud: RwLock<HudStats>,
    pub profile_manual_lock_until: RwLock<Option<DateTime<Utc>>>,
    pub extension_tx: RwLock<HashMap<String, mpsc::UnboundedSender<String>>>,
    pub console_tx: broadcast::Sender<String>,
    pub model_progress: RwLock<ModelInstallProgress>,
}

impl AppState {
    pub fn new(config: AppConfig) -> Arc<Self> {
        let (console_tx, _) = broadcast::channel(256);
        let active_profile_id = config.active_profile_id.clone();
        let auto_switch = config.auto_switch_profiles;

        Arc::new(Self {
            config: RwLock::new(config),
            pairing: RwLock::new(Self::generate_pairing_session()),
            online_devices: RwLock::new(HashSet::new()),
            volume: RwLock::new(VolumeState::default()),
            media: RwLock::new(MediaState::default()),
            browser_tabs: RwLock::new(HashMap::new()),
            hud: RwLock::new(HudStats {
                active_profile_id,
                auto_switch_profiles: auto_switch,
                ..Default::default()
            }),
            profile_manual_lock_until: RwLock::new(None),
            extension_tx: RwLock::new(HashMap::new()),
            console_tx,
            model_progress: RwLock::new(ModelInstallProgress::default()),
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

    pub fn broadcast_event(&self, event_type: &str, payload: serde_json::Value) {
        let envelope = serde_json::json!({
            "v": crate::config::PROTOCOL_VERSION,
            "type": event_type,
            "ts": Utc::now().timestamp_millis(),
            "payload": payload,
        });
        if let Ok(text) = serde_json::to_string(&envelope) {
            let _ = self.console_tx.send(text);
        }
    }

    pub fn public_devices(&self) -> Vec<PairedDevicePublic> {
        let cfg = self.config.read().unwrap();
        let online = self.online_devices.read().unwrap();
        cfg.paired_devices
            .iter()
            .map(|d| PairedDevicePublic {
                id: d.id.clone(),
                name: d.name.clone(),
                platform: d.platform.clone(),
                paired_at: d.paired_at.clone(),
                last_seen_at: d.last_seen_at.clone(),
                online: online.contains(&d.id),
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

    pub fn snapshot_payload(&self) -> serde_json::Value {
        let cfg = self.config.read().unwrap();
        let volume = self.volume.read().unwrap().clone();
        let media = self.media.read().unwrap().clone();
        let hud = self.hud.read().unwrap().clone();
        let voice = self.voice_summary();
        let android_update = crate::android_update::resolve_android_update().map(|(m, _)| m);

        serde_json::json!({
            "serverName": cfg.server_name,
            "profiles": cfg.profiles,
            "activeProfileId": cfg.active_profile_id,
            "autoSwitchProfiles": cfg.auto_switch_profiles,
            "volume": volume,
            "media": media,
            "voice": voice,
            "hud": hud,
            "androidUpdate": android_update,
        })
    }
}
