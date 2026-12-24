use crate::config::{config_root_dir, AppConfig, ClipboardConfig, ClipboardNodeRoute, DevicePlatform};
use crate::state::AppState;
use base64::Engine;
use chrono::Utc;
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::collections::{BTreeMap, HashSet, VecDeque};
use std::fs;
use std::io::Cursor;
use std::path::PathBuf;
use std::sync::{Arc, Mutex, OnceLock};
use std::time::{Duration, Instant};
use uuid::Uuid;

pub const INLINE_TEXT_LIMIT_BYTES: usize = 64 * 1024;
pub const MAX_TEXT_BYTES: usize = 2 * 1024 * 1024;
pub const PC_SOURCE_DEVICE_KEY: &str = "__pc__";

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub enum ClipboardEntryKind {
    Text,
    Image,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ClipboardEntry {
    pub id: String,
    pub kind: ClipboardEntryKind,
    pub sha256: String,
    pub source_device_key: String,
    pub source_device_name: String,
    #[serde(default)]
    pub delivered_to: Vec<String>,
    pub created_at: i64,
    pub byte_size: usize,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub text: Option<String>,
    pub preview: String,
    pub mime_type: String,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub width: Option<u32>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub height: Option<u32>,
    pub has_blob: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ClipboardPeerInfo {
    pub device_key: String,
    pub name: String,
    pub platform: String,
    pub online: bool,
    pub push_to: bool,
    pub accept_from: bool,
    pub peer_accepts_me: bool,
    pub peer_pushes_to_me: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ClipboardSyncState {
    pub config: ClipboardConfig,
    pub entries: Vec<ClipboardEntry>,
    #[serde(default)]
    pub peers: Vec<ClipboardPeerInfo>,
}

fn push_unique(list: &mut Vec<String>, key: &str) -> bool {
    if list.iter().any(|k| k == key) {
        false
    } else {
        list.push(key.to_string());
        true
    }
}

/// Ensures PC and every paired device have an explicit routing entry in `cfg.clipboard.routes`.
/// Default policy:
/// - Phones default to push_targets=["__pc__"], accept_sources=["__pc__"] (never cross-overwrite each other).
/// - PC defaults to accepting all paired phones, and pushing ONLY to the first paired phone on initial setup.
pub fn ensure_clipboard_routes(cfg: &mut AppConfig) -> bool {
    let mut changed = false;
    let pc_existed = cfg.clipboard.routes.contains_key(PC_SOURCE_DEVICE_KEY);
    if !pc_existed {
        cfg.clipboard
            .routes
            .insert(PC_SOURCE_DEVICE_KEY.to_string(), ClipboardNodeRoute::default());
        changed = true;
    }

    let valid_keys: Vec<String> = cfg.paired_devices.iter().map(|d| d.effective_key()).collect();
    let valid_set: HashSet<&str> = valid_keys.iter().map(String::as_str).collect();

    for (idx, key) in valid_keys.iter().enumerate() {
        let is_new_node = !cfg.clipboard.routes.contains_key(key);
        if is_new_node {
            cfg.clipboard.routes.insert(
                key.clone(),
                ClipboardNodeRoute {
                    push_targets: vec![PC_SOURCE_DEVICE_KEY.to_string()],
                    accept_sources: vec![PC_SOURCE_DEVICE_KEY.to_string()],
                },
            );
            changed = true;
            if let Some(pc_route) = cfg.clipboard.routes.get_mut(PC_SOURCE_DEVICE_KEY) {
                if push_unique(&mut pc_route.accept_sources, key) {
                    changed = true;
                }
                // Only auto-check the very first phone on initial migration when PC route didn't exist yet.
                if !pc_existed && idx == 0 && push_unique(&mut pc_route.push_targets, key) {
                    changed = true;
                }
            }
        }
    }

    // Prune stale device keys that are no longer paired.
    let before_len = cfg.clipboard.routes.len();
    cfg.clipboard
        .routes
        .retain(|k, _| k == PC_SOURCE_DEVICE_KEY || valid_set.contains(k.as_str()));
    if cfg.clipboard.routes.len() != before_len {
        changed = true;
    }
    for route in cfg.clipboard.routes.values_mut() {
        let p_before = route.push_targets.len();
        route
            .push_targets
            .retain(|k| k == PC_SOURCE_DEVICE_KEY || valid_set.contains(k.as_str()));
        if route.push_targets.len() != p_before {
            changed = true;
        }
        let a_before = route.accept_sources.len();
        route
            .accept_sources
            .retain(|k| k == PC_SOURCE_DEVICE_KEY || valid_set.contains(k.as_str()));
        if route.accept_sources.len() != a_before {
            changed = true;
        }
    }
    changed
}

/// Initializes routing for a newly paired device while preserving existing devices' rules.
/// `is_first_device` should be true only when `paired_devices.len() == 1` after upsert.
pub fn init_route_for_new_device(cfg: &mut AppConfig, device_key: &str, is_first_device: bool) {
    cfg.clipboard
        .routes
        .entry(PC_SOURCE_DEVICE_KEY.to_string())
        .or_default();
    if !cfg.clipboard.routes.contains_key(device_key) {
        cfg.clipboard.routes.insert(
            device_key.to_string(),
            ClipboardNodeRoute {
                push_targets: vec![PC_SOURCE_DEVICE_KEY.to_string()],
                accept_sources: vec![PC_SOURCE_DEVICE_KEY.to_string()],
            },
        );
        if let Some(pc_route) = cfg.clipboard.routes.get_mut(PC_SOURCE_DEVICE_KEY) {
            push_unique(&mut pc_route.accept_sources, device_key);
            if is_first_device {
                push_unique(&mut pc_route.push_targets, device_key);
            }
        }
    }
}

pub fn remove_device_from_routes(cfg: &mut AppConfig, device_key: &str) {
    cfg.clipboard.routes.remove(device_key);
    for route in cfg.clipboard.routes.values_mut() {
        route.push_targets.retain(|k| k != device_key);
        route.accept_sources.retain(|k| k != device_key);
    }
}

pub fn set_node_route(
    cfg: &mut AppConfig,
    owner_key: &str,
    peer_key: &str,
    push_to: Option<bool>,
    accept_from: Option<bool>,
) -> Result<(), String> {
    if peer_key.trim().is_empty() || peer_key == owner_key {
        return Err("无效的对端设备".to_string());
    }
    let peer_exists = peer_key == PC_SOURCE_DEVICE_KEY
        || cfg.paired_devices.iter().any(|d| d.effective_key() == peer_key);
    if !peer_exists {
        return Err("目标设备不存在或已移除".to_string());
    }
    ensure_clipboard_routes(cfg);
    let route = cfg
        .clipboard
        .routes
        .entry(owner_key.to_string())
        .or_default();
    if let Some(want_push) = push_to {
        if want_push {
            push_unique(&mut route.push_targets, peer_key);
        } else {
            route.push_targets.retain(|k| k != peer_key);
        }
    }
    if let Some(want_accept) = accept_from {
        if want_accept {
            push_unique(&mut route.accept_sources, peer_key);
        } else {
            route.accept_sources.retain(|k| k != peer_key);
        }
    }
    Ok(())
}

pub fn is_channel_open(
    routes: &BTreeMap<String, ClipboardNodeRoute>,
    from_key: &str,
    to_key: &str,
) -> bool {
    if from_key == to_key {
        return false;
    }
    let pushes = routes
        .get(from_key)
        .map(|r| r.push_targets.iter().any(|k| k == to_key))
        .unwrap_or(false);
    let accepts = routes
        .get(to_key)
        .map(|r| r.accept_sources.iter().any(|k| k == from_key))
        .unwrap_or(false);
    pushes && accepts
}

pub fn resolve_delivered_targets(cfg: &AppConfig, from_key: &str) -> Vec<String> {
    let mut targets: Vec<String> = cfg
        .clipboard
        .routes
        .keys()
        .filter(|to_key| is_channel_open(&cfg.clipboard.routes, from_key, to_key))
        .cloned()
        .collect();
    targets.sort();
    targets
}

pub fn entry_visible_to(entry: &ClipboardEntry, viewer_key: &str) -> bool {
    entry.source_device_key == viewer_key || entry.delivered_to.iter().any(|k| k == viewer_key)
}

pub fn build_peer_infos(
    cfg: &AppConfig,
    online_keys: &HashSet<String>,
    viewer_key: &str,
) -> Vec<ClipboardPeerInfo> {
    let routes = &cfg.clipboard.routes;
    let viewer_route = routes.get(viewer_key);
    let mut peers = Vec::new();

    if viewer_key != PC_SOURCE_DEVICE_KEY {
        let pc_route = routes.get(PC_SOURCE_DEVICE_KEY);
        peers.push(ClipboardPeerInfo {
            device_key: PC_SOURCE_DEVICE_KEY.to_string(),
            name: cfg.server_name.clone(),
            platform: "pc".to_string(),
            online: true,
            push_to: viewer_route
                .map(|r| r.push_targets.iter().any(|k| k == PC_SOURCE_DEVICE_KEY))
                .unwrap_or(false),
            accept_from: viewer_route
                .map(|r| r.accept_sources.iter().any(|k| k == PC_SOURCE_DEVICE_KEY))
                .unwrap_or(false),
            peer_accepts_me: pc_route
                .map(|r| r.accept_sources.iter().any(|k| k == viewer_key))
                .unwrap_or(false),
            peer_pushes_to_me: pc_route
                .map(|r| r.push_targets.iter().any(|k| k == viewer_key))
                .unwrap_or(false),
        });
    }

    for dev in &cfg.paired_devices {
        let key = dev.effective_key();
        if key == viewer_key {
            continue;
        }
        let peer_route = routes.get(&key);
        let platform = match dev.platform {
            DevicePlatform::Android => "android",
            DevicePlatform::Web => "web",
        };
        peers.push(ClipboardPeerInfo {
            device_key: key.clone(),
            name: dev.effective_display_name(),
            platform: platform.to_string(),
            online: online_keys.contains(&key),
            push_to: viewer_route
                .map(|r| r.push_targets.iter().any(|k| k == &key))
                .unwrap_or(false),
            accept_from: viewer_route
                .map(|r| r.accept_sources.iter().any(|k| k == &key))
                .unwrap_or(false),
            peer_accepts_me: peer_route
                .map(|r| r.accept_sources.iter().any(|k| k == viewer_key))
                .unwrap_or(false),
            peer_pushes_to_me: peer_route
                .map(|r| r.push_targets.iter().any(|k| k == viewer_key))
                .unwrap_or(false),
        });
    }

    peers.sort_by(|a, b| {
        let a_pc = a.device_key == PC_SOURCE_DEVICE_KEY;
        let b_pc = b.device_key == PC_SOURCE_DEVICE_KEY;
        b_pc.cmp(&a_pc)
            .then_with(|| b.online.cmp(&a.online))
            .then_with(|| a.name.to_lowercase().cmp(&b.name.to_lowercase()))
    });
    peers
}

#[derive(Debug, Clone)]
pub enum CapturedClipboard {
    Text(String),
    ImagePng(Vec<u8>),
    Files(Vec<PathBuf>),
}

struct SuppressedWrite {
    sha256: String,
    seq_after_write: u32,
    at: Instant,
}

pub struct ClipboardStore {
    entries: VecDeque<ClipboardEntry>,
    suppressed: Option<SuppressedWrite>,
}

impl ClipboardStore {
    pub fn load(max_history: usize) -> Self {
        let path = history_file_path();
        let mut entries = fs::read_to_string(&path)
            .ok()
            .and_then(|raw| serde_json::from_str::<Vec<ClipboardEntry>>(&raw).ok())
            .unwrap_or_default();

        // Filter out entries whose backing blob file disappeared
        entries.retain(|e| !e.has_blob || blob_file_path(&e.id, &e.kind).is_file());
        let cap = max_history.clamp(5, 100);
        if entries.len() > cap {
            for dropped in entries.drain(cap..) {
                remove_blob_file(&dropped.id, &dropped.kind);
            }
        }

        Self {
            entries: VecDeque::from(entries),
            suppressed: None,
        }
    }

    pub fn snapshot_entries_for_viewer(&self, viewer_key: &str) -> Vec<ClipboardEntry> {
        self.entries
            .iter()
            .filter(|e| entry_visible_to(e, viewer_key))
            .cloned()
            .collect()
    }

    pub fn get(&self, id: &str) -> Option<ClipboardEntry> {
        self.entries.iter().find(|e| e.id == id).cloned()
    }

    pub fn is_suppressed(&self, seq: u32, sha256: Option<&str>) -> bool {
        let Some(ref sup) = self.suppressed else {
            return false;
        };
        if sup.at.elapsed() > Duration::from_secs(4) {
            return false;
        }
        if seq != 0 && sup.seq_after_write != 0 && seq == sup.seq_after_write {
            return true;
        }
        if let Some(h) = sha256 {
            if sup.sha256 == h {
                return true;
            }
        }
        false
    }

    pub fn note_suppressed(&mut self, sha256: String, seq_after_write: u32) {
        self.suppressed = Some(SuppressedWrite {
            sha256,
            seq_after_write,
            at: Instant::now(),
        });
    }

    fn persist(&self) {
        let root = clipboard_root_dir();
        if fs::create_dir_all(&root).is_err() {
            return;
        }
        let list: Vec<&ClipboardEntry> = self.entries.iter().collect();
        let Ok(json) = serde_json::to_string_pretty(&list) else {
            return;
        };
        let tmp = root.join("history.json.tmp");
        let dst = history_file_path();
        if fs::write(&tmp, json).is_ok() {
            let _ = fs::rename(&tmp, &dst);
        }
    }

    pub fn upsert_entry(
        &mut self,
        entry: ClipboardEntry,
        blob_bytes: Option<&[u8]>,
        max_history: usize,
    ) -> Result<ClipboardEntry, String> {
        let cap = max_history.clamp(5, 100);

        // Deduplicate by sha256 + kind + source_device_key so visibility never bleeds across sources
        if let Some(pos) = self.entries.iter().position(|e| {
            e.kind == entry.kind
                && e.sha256 == entry.sha256
                && e.source_device_key == entry.source_device_key
        }) {
            let mut existing = self.entries.remove(pos).unwrap();
            existing.created_at = entry.created_at;
            existing.source_device_key = entry.source_device_key;
            existing.source_device_name = entry.source_device_name;
            existing.delivered_to = entry.delivered_to;
            if existing.has_blob && !blob_file_path(&existing.id, &existing.kind).is_file() {
                if let Some(bytes) = blob_bytes {
                    write_blob_file(&existing.id, &existing.kind, bytes)?;
                }
            }
            self.entries.push_front(existing.clone());
            self.persist();
            return Ok(existing);
        }

        if entry.has_blob {
            let bytes = blob_bytes.ok_or_else(|| "缺少剪贴板二进制内容".to_string())?;
            write_blob_file(&entry.id, &entry.kind, bytes)?;
        }

        self.entries.push_front(entry.clone());
        while self.entries.len() > cap {
            if let Some(dropped) = self.entries.pop_back() {
                remove_blob_file(&dropped.id, &dropped.kind);
            }
        }
        self.persist();
        Ok(entry)
    }

    #[cfg(test)]
    pub fn delete_entry(&mut self, id: &str) -> bool {
        if let Some(pos) = self.entries.iter().position(|e| e.id == id) {
            if let Some(removed) = self.entries.remove(pos) {
                remove_blob_file(&removed.id, &removed.kind);
            }
            self.persist();
            true
        } else {
            false
        }
    }

    pub fn delete_entry_for_viewer(&mut self, id: &str, viewer_key: &str) -> bool {
        let Some(pos) = self.entries.iter().position(|e| e.id == id) else {
            return false;
        };
        if self.entries[pos].source_device_key == viewer_key {
            if let Some(removed) = self.entries.remove(pos) {
                remove_blob_file(&removed.id, &removed.kind);
            }
            self.persist();
            return true;
        }
        let before = self.entries[pos].delivered_to.len();
        self.entries[pos].delivered_to.retain(|k| k != viewer_key);
        if self.entries[pos].delivered_to.len() != before {
            self.persist();
            return true;
        }
        false
    }

    pub fn clear_for_viewer(&mut self, viewer_key: &str) -> bool {
        let mut changed = false;
        let mut kept = VecDeque::with_capacity(self.entries.len());
        while let Some(mut item) = self.entries.pop_front() {
            if item.source_device_key == viewer_key {
                remove_blob_file(&item.id, &item.kind);
                changed = true;
            } else {
                let before = item.delivered_to.len();
                item.delivered_to.retain(|k| k != viewer_key);
                if item.delivered_to.len() != before {
                    changed = true;
                }
                kept.push_back(item);
            }
        }
        self.entries = kept;
        if changed {
            self.persist();
        }
        changed
    }

    pub fn trim_to(&mut self, max_history: usize) {
        let cap = max_history.clamp(5, 100);
        let mut changed = false;
        while self.entries.len() > cap {
            if let Some(dropped) = self.entries.pop_back() {
                remove_blob_file(&dropped.id, &dropped.kind);
                changed = true;
            }
        }
        if changed {
            self.persist();
        }
    }
}

pub fn clipboard_root_dir() -> PathBuf {
    config_root_dir().join("clipboard")
}

fn blobs_dir() -> PathBuf {
    clipboard_root_dir().join("blobs")
}

fn history_file_path() -> PathBuf {
    clipboard_root_dir().join("history.json")
}

pub fn blob_file_path(id: &str, kind: &ClipboardEntryKind) -> PathBuf {
    let ext = match kind {
        ClipboardEntryKind::Image => "png",
        ClipboardEntryKind::Text => "txt",
    };
    blobs_dir().join(format!("{id}.{ext}"))
}

fn write_blob_file(id: &str, kind: &ClipboardEntryKind, bytes: &[u8]) -> Result<(), String> {
    let dir = blobs_dir();
    fs::create_dir_all(&dir).map_err(|e| format!("创建剪贴板缓存目录失败: {e}"))?;
    let path = blob_file_path(id, kind);
    let tmp = dir.join(format!("{id}.tmp"));
    fs::write(&tmp, bytes).map_err(|e| format!("写入剪贴板缓存失败: {e}"))?;
    fs::rename(&tmp, &path).map_err(|e| format!("保存剪贴板缓存失败: {e}"))?;
    Ok(())
}

fn remove_blob_file(id: &str, kind: &ClipboardEntryKind) {
    let path = blob_file_path(id, kind);
    if path.exists() {
        let _ = fs::remove_file(path);
    }
}

pub fn sha256_hex(bytes: &[u8]) -> String {
    let digest = Sha256::digest(bytes);
    digest.iter().map(|b| format!("{b:02x}")).collect()
}

pub fn build_text_preview(text: &str) -> String {
    let collapsed: String = text
        .replace("\r\n", "\n")
        .replace('\r', "\n")
        .lines()
        .map(str::trim)
        .filter(|l| !l.is_empty())
        .take(3)
        .collect::<Vec<_>>()
        .join(" ↵ ");
    let base = if collapsed.is_empty() {
        text.trim().to_string()
    } else {
        collapsed
    };
    let mut out = String::new();
    for (idx, ch) in base.chars().enumerate() {
        if idx >= 160 {
            out.push('…');
            break;
        }
        out.push(ch);
    }
    out
}

pub fn format_bytes_label(bytes: usize) -> String {
    if bytes < 1024 {
        format!("{bytes} B")
    } else if bytes < 1024 * 1024 {
        format!("{:.1} KB", bytes as f64 / 1024.0)
    } else {
        format!("{:.2} MB", bytes as f64 / (1024.0 * 1024.0))
    }
}

pub fn load_entry_bytes(entry: &ClipboardEntry) -> Result<Vec<u8>, String> {
    if entry.has_blob {
        let path = blob_file_path(&entry.id, &entry.kind);
        fs::read(&path).map_err(|e| format!("读取剪贴板缓存失败: {e}"))
    } else if let Some(ref text) = entry.text {
        Ok(text.as_bytes().to_vec())
    } else {
        Err("该剪贴板条目无可用内容".to_string())
    }
}

pub fn load_entry_data_url(entry: &ClipboardEntry) -> Result<String, String> {
    if entry.kind != ClipboardEntryKind::Image {
        return Err("仅图片条目支持 Data URL 预览".to_string());
    }
    let bytes = load_entry_bytes(entry)?;
    let b64 = base64::engine::general_purpose::STANDARD.encode(&bytes);
    Ok(format!("data:{};base64,{b64}", entry.mime_type))
}

pub fn parse_png_dimensions(bytes: &[u8]) -> Result<(u32, u32), String> {
    if bytes.len() < 24 || &bytes[0..8] != b"\x89PNG\r\n\x1a\n" {
        return Err("仅支持标准 PNG 图片格式".to_string());
    }
    let decoder = png::Decoder::new(Cursor::new(bytes));
    let reader = decoder
        .read_info()
        .map_err(|e| format!("解析 PNG 头失败: {e}"))?;
    let info = reader.info();
    if info.width == 0 || info.height == 0 || info.width > 16384 || info.height > 16384 {
        return Err("图片尺寸超出安全范围".to_string());
    }
    Ok((info.width, info.height))
}

/// Record text coming from a remote device or PC, optionally write it to Windows clipboard,
/// and broadcast to all connected devices.
pub fn ingest_text(
    state: &Arc<AppState>,
    text: String,
    source_device_key: &str,
    source_device_name: &str,
    apply_to_pc: bool,
    broadcast_apply: bool,
) -> Result<ClipboardEntry, String> {
    if text.is_empty() {
        return Err("剪贴板文本为空".to_string());
    }
    let bytes = text.as_bytes();
    if bytes.len() > MAX_TEXT_BYTES {
        return Err(format!(
            "文本超过单条上限（最大 {} MB）",
            MAX_TEXT_BYTES / (1024 * 1024)
        ));
    }

    let (max_history, delivered_to) = {
        let cfg = state.config.read().unwrap();
        (
            cfg.clipboard.max_history,
            resolve_delivered_targets(&cfg, source_device_key),
        )
    };
    let hash = sha256_hex(bytes);
    let has_blob = bytes.len() > INLINE_TEXT_LIMIT_BYTES;
    let inline_text = if has_blob { None } else { Some(text.clone()) };
    let entry = ClipboardEntry {
        id: Uuid::new_v4().to_string(),
        kind: ClipboardEntryKind::Text,
        sha256: hash.clone(),
        source_device_key: source_device_key.to_string(),
        source_device_name: source_device_name.to_string(),
        delivered_to: delivered_to.clone(),
        created_at: Utc::now().timestamp_millis(),
        byte_size: bytes.len(),
        text: inline_text,
        preview: build_text_preview(&text),
        mime_type: "text/plain; charset=utf-8".to_string(),
        width: None,
        height: None,
        has_blob,
    };

    let saved = {
        let mut store = state.clipboard.lock().unwrap();
        store.upsert_entry(
            entry,
            if has_blob { Some(bytes) } else { None },
            max_history,
        )?
    };

    let pc_allowed = source_device_key == PC_SOURCE_DEVICE_KEY
        || delivered_to.iter().any(|k| k == PC_SOURCE_DEVICE_KEY);
    if apply_to_pc && pc_allowed {
        write_text_to_windows_clipboard_suppressed(state, &text, &hash)?;
    }

    broadcast_clipboard_item(state, &saved, broadcast_apply);
    Ok(saved)
}

/// Record PNG image coming from a remote device or PC, optionally write it to Windows clipboard,
/// and broadcast to all connected devices.
pub fn ingest_image_png(
    state: &Arc<AppState>,
    png_bytes: Vec<u8>,
    source_device_key: &str,
    source_device_name: &str,
    apply_to_pc: bool,
    broadcast_apply: bool,
) -> Result<ClipboardEntry, String> {
    let (cfg, delivered_to) = {
        let app_cfg = state.config.read().unwrap();
        (
            app_cfg.clipboard.clone(),
            resolve_delivered_targets(&app_cfg, source_device_key),
        )
    };
    let max_bytes = (cfg.max_image_mb.clamp(1, 25) as usize) * 1024 * 1024;
    if png_bytes.is_empty() {
        return Err("图片数据为空".to_string());
    }
    if png_bytes.len() > max_bytes {
        return Err(format!(
            "图片超过上限（当前 {}，上限 {} MB）",
            format_bytes_label(png_bytes.len()),
            cfg.max_image_mb
        ));
    }
    let (width, height) = parse_png_dimensions(&png_bytes)?;
    let hash = sha256_hex(&png_bytes);
    let preview = format!("{width}×{height} PNG · {}", format_bytes_label(png_bytes.len()));

    let entry = ClipboardEntry {
        id: Uuid::new_v4().to_string(),
        kind: ClipboardEntryKind::Image,
        sha256: hash.clone(),
        source_device_key: source_device_key.to_string(),
        source_device_name: source_device_name.to_string(),
        delivered_to: delivered_to.clone(),
        created_at: Utc::now().timestamp_millis(),
        byte_size: png_bytes.len(),
        text: None,
        preview,
        mime_type: "image/png".to_string(),
        width: Some(width),
        height: Some(height),
        has_blob: true,
    };

    let saved = {
        let mut store = state.clipboard.lock().unwrap();
        store.upsert_entry(entry, Some(&png_bytes), cfg.max_history)?
    };

    let pc_allowed = source_device_key == PC_SOURCE_DEVICE_KEY
        || delivered_to.iter().any(|k| k == PC_SOURCE_DEVICE_KEY);
    if apply_to_pc && pc_allowed {
        write_png_to_windows_clipboard_suppressed(state, &png_bytes, &hash)?;
    }

    broadcast_clipboard_item(state, &saved, broadcast_apply);
    Ok(saved)
}

/// Re-apply an existing history entry to Windows clipboard and broadcast to phones.
pub fn reapply_entry(
    state: &Arc<AppState>,
    id: &str,
    source_device_key: &str,
    source_device_name: &str,
) -> Result<ClipboardEntry, String> {
    let existing = {
        let store = state.clipboard.lock().unwrap();
        store
            .get(id)
            .ok_or_else(|| "找不到对应的剪贴板历史条目".to_string())?
    };
    if !entry_visible_to(&existing, source_device_key) {
        return Err("无权操作该剪贴板历史条目".to_string());
    }

    match existing.kind {
        ClipboardEntryKind::Text => {
            let text = if let Some(t) = existing.text.clone() {
                t
            } else {
                let raw = load_entry_bytes(&existing)?;
                String::from_utf8(raw).map_err(|e| format!("读取文本编码失败: {e}"))?
            };
            ingest_text(
                state,
                text,
                source_device_key,
                source_device_name,
                true,
                true,
            )
        }
        ClipboardEntryKind::Image => {
            let bytes = load_entry_bytes(&existing)?;
            ingest_image_png(
                state,
                bytes,
                source_device_key,
                source_device_name,
                true,
                true,
            )
        }
    }
}

/// Manually read current Windows clipboard and push to phones (even if auto_push_pc is off).
pub fn push_current_pc_clipboard(state: &Arc<AppState>) -> Result<ClipboardEntry, String> {
    let cfg = state.config.read().unwrap();
    let pc_name = cfg.server_name.clone();
    let sync_images = cfg.clipboard.sync_images;
    let max_image_bytes = (cfg.clipboard.max_image_mb.clamp(1, 25) as usize) * 1024 * 1024;
    drop(cfg);

    let captured = read_windows_clipboard(sync_images, max_image_bytes, false)?
        .ok_or_else(|| "当前电脑剪贴板没有可同步的文本或图片".to_string())?;

    match captured {
        CapturedClipboard::Text(text) => {
            ingest_text(state, text, PC_SOURCE_DEVICE_KEY, &pc_name, false, true)
        }
        CapturedClipboard::ImagePng(bytes) => {
            ingest_image_png(state, bytes, PC_SOURCE_DEVICE_KEY, &pc_name, false, true)
        }
        CapturedClipboard::Files(_) => Err("请使用「文件」子页发送文件".to_string()),
    }
}

pub fn broadcast_clipboard_item(state: &AppState, entry: &ClipboardEntry, apply: bool) {
    let online_keys = state.online_device_keys();
    for key in online_keys {
        let is_target = entry.delivered_to.iter().any(|k| k == &key);
        let is_source = entry.source_device_key == key;
        if is_target || is_source {
            state.send_to_device(
                &key,
                "clipboard.item",
                serde_json::json!({
                    "entry": entry,
                    "apply": apply && is_target && !is_source,
                }),
            );
        }
    }
    if entry_visible_to(entry, PC_SOURCE_DEVICE_KEY) {
        state.emit_ui_event("clipboard-updated");
    }
}

pub fn broadcast_clipboard_state(state: &AppState) {
    for key in state.online_device_keys() {
        let payload = state.clipboard_sync_state_for_viewer(&key);
        state.send_to_device(
            &key,
            "clipboard.state",
            serde_json::to_value(&payload).unwrap_or_default(),
        );
    }
    state.emit_ui_event("clipboard-updated");
}

fn write_text_to_windows_clipboard_suppressed(
    state: &Arc<AppState>,
    text: &str,
    sha256: &str,
) -> Result<(), String> {
    {
        let mut store = state.clipboard.lock().unwrap();
        store.note_suppressed(sha256.to_string(), 0);
    }
    let seq = write_windows_clipboard_text(text)?;
    {
        let mut store = state.clipboard.lock().unwrap();
        store.note_suppressed(sha256.to_string(), seq);
    }
    Ok(())
}

fn write_png_to_windows_clipboard_suppressed(
    state: &Arc<AppState>,
    png_bytes: &[u8],
    sha256: &str,
) -> Result<(), String> {
    {
        let mut store = state.clipboard.lock().unwrap();
        store.note_suppressed(sha256.to_string(), 0);
    }
    let seq = write_windows_clipboard_image_png(png_bytes)?;
    {
        let mut store = state.clipboard.lock().unwrap();
        store.note_suppressed(sha256.to_string(), seq);
    }
    Ok(())
}

// ============================================================================
// Windows Native Clipboard Listener & Read/Write Implementation
// ============================================================================

#[cfg(target_os = "windows")]
mod win_impl {
    use super::*;
    use std::ffi::c_void;
    use std::ptr;
    use windows::core::w;
    use windows::Win32::Foundation::{GlobalFree, HANDLE, HGLOBAL, HWND, LPARAM, LRESULT, WPARAM};
    use windows::Win32::Graphics::Gdi::{BITMAPINFOHEADER, BI_BITFIELDS, BI_RGB};
    use windows::Win32::System::DataExchange::{
        AddClipboardFormatListener, CloseClipboard, EmptyClipboard, GetClipboardData,
        GetClipboardSequenceNumber, IsClipboardFormatAvailable, OpenClipboard,
        RegisterClipboardFormatW, RemoveClipboardFormatListener, SetClipboardData,
    };
    use windows::Win32::System::LibraryLoader::GetModuleHandleW;
    use windows::Win32::System::Memory::{
        GlobalAlloc, GlobalLock, GlobalSize, GlobalUnlock, GMEM_MOVEABLE,
    };
    use windows::Win32::UI::Shell::{DragQueryFileW, HDROP};
    use windows::Win32::UI::WindowsAndMessaging::{
        CreateWindowExW, DefWindowProcW, DestroyWindow, DispatchMessageW, GetMessageW,
        RegisterClassW, TranslateMessage, HWND_MESSAGE, MSG, WM_CLIPBOARDUPDATE, WNDCLASSW,
    };

    const CF_DIB: u32 = 8;
    const CF_UNICODETEXT: u32 = 13;
    const CF_HDROP: u32 = 15;
    const CF_DIBV5: u32 = 17;

    static LISTENER_NOTIFY_TX: OnceLock<Mutex<Option<std::sync::mpsc::Sender<u32>>>> =
        OnceLock::new();

    struct ClipboardGuard;

    impl Drop for ClipboardGuard {
        fn drop(&mut self) {
            unsafe {
                let _ = CloseClipboard();
            }
        }
    }

    fn open_clipboard_with_retry() -> Result<ClipboardGuard, String> {
        for attempt in 0..10 {
            let ok = unsafe { OpenClipboard(HWND::default()).is_ok() };
            if ok {
                return Ok(ClipboardGuard);
            }
            if attempt < 9 {
                std::thread::sleep(Duration::from_millis(16));
            }
        }
        Err("Windows 剪贴板正被其他程序占用，请稍后重试".to_string())
    }

    fn png_clipboard_format() -> u32 {
        static FMT: OnceLock<u32> = OnceLock::new();
        *FMT.get_or_init(|| unsafe { RegisterClipboardFormatW(w!("PNG")) })
    }

    unsafe fn copy_hglobal_bytes(handle: HANDLE) -> Option<Vec<u8>> {
        if handle.is_invalid() || handle.0.is_null() {
            return None;
        }
        let hglobal = HGLOBAL(handle.0);
        let size = GlobalSize(hglobal);
        if size == 0 {
            return None;
        }
        let ptr = GlobalLock(hglobal);
        if ptr.is_null() {
            return None;
        }
        let slice = std::slice::from_raw_parts(ptr as *const u8, size);
        let vec = slice.to_vec();
        let _ = GlobalUnlock(hglobal);
        Some(vec)
    }

    unsafe fn alloc_and_set_clipboard(format: u32, bytes: &[u8]) -> Result<(), String> {
        let hglobal = GlobalAlloc(GMEM_MOVEABLE, bytes.len())
            .map_err(|e| format!("分配剪贴板内存失败: {e}"))?;
        let ptr = GlobalLock(hglobal);
        if ptr.is_null() {
            let _ = GlobalFree(hglobal);
            return Err("锁定剪贴板内存失败".to_string());
        }
        ptr::copy_nonoverlapping(bytes.as_ptr(), ptr as *mut u8, bytes.len());
        let _ = GlobalUnlock(hglobal);

        if let Err(e) = SetClipboardData(format, HANDLE(hglobal.0)) {
            let _ = GlobalFree(hglobal);
            return Err(format!("写入剪贴板数据失败: {e}"));
        }
        Ok(())
    }

    pub fn current_sequence_number() -> u32 {
        unsafe { GetClipboardSequenceNumber() }
    }

    pub fn write_text(text: &str) -> Result<u32, String> {
        let _guard = open_clipboard_with_retry()?;
        unsafe {
            EmptyClipboard().map_err(|e| format!("清空剪贴板失败: {e}"))?;
            let utf16: Vec<u16> = text.encode_utf16().chain(std::iter::once(0)).collect();
            let raw = std::slice::from_raw_parts(utf16.as_ptr() as *const u8, utf16.len() * 2);
            alloc_and_set_clipboard(CF_UNICODETEXT, raw)?;
        }
        drop(_guard);
        Ok(current_sequence_number())
    }

    pub fn write_image_png(png_bytes: &[u8]) -> Result<u32, String> {
        let (width, height, rgba) = decode_png_to_rgba(png_bytes)?;
        let dib_bytes = encode_rgba_to_dib_32(width, height, &rgba)?;
        let png_fmt = png_clipboard_format();

        let _guard = open_clipboard_with_retry()?;
        unsafe {
            EmptyClipboard().map_err(|e| format!("清空剪贴板失败: {e}"))?;
            // Write CF_DIB first for maximum compatibility with Paint / Office / WeChat / QQ
            alloc_and_set_clipboard(CF_DIB, &dib_bytes)?;
            // Also write registered "PNG" format to preserve full alpha transparency
            if png_fmt != 0 {
                let _ = alloc_and_set_clipboard(png_fmt, png_bytes);
            }
        }
        drop(_guard);
        Ok(current_sequence_number())
    }

    pub fn read_clipboard(
        include_images: bool,
        max_image_bytes: usize,
        include_files: bool,
    ) -> Result<Option<CapturedClipboard>, String> {
        let _guard = open_clipboard_with_retry()?;
        unsafe {
            let png_fmt = png_clipboard_format();
            let has_text_fmt = IsClipboardFormatAvailable(CF_UNICODETEXT).is_ok();
            let has_image_fmt = (png_fmt != 0 && IsClipboardFormatAvailable(png_fmt).is_ok())
                || IsClipboardFormatAvailable(CF_DIBV5).is_ok()
                || IsClipboardFormatAvailable(CF_DIB).is_ok();

            // 1. Prefer UTF-16 text if present and non-empty
            if has_text_fmt {
                if let Ok(handle) = GetClipboardData(CF_UNICODETEXT) {
                    if let Some(raw) = copy_hglobal_bytes(handle) {
                        if raw.len() >= 2 {
                            let units: Vec<u16> = raw
                                .chunks_exact(2)
                                .map(|c| u16::from_le_bytes([c[0], c[1]]))
                                .take_while(|&u| u != 0)
                                .collect();
                            let text = String::from_utf16_lossy(&units);
                            if !text.is_empty() {
                                return Ok(Some(CapturedClipboard::Text(text)));
                            }
                        }
                    }
                }
            }

            if include_images {
                // 2. Try native registered "PNG" clipboard format first (lossless, preserves alpha)
                if png_fmt != 0 && IsClipboardFormatAvailable(png_fmt).is_ok() {
                    if let Ok(handle) = GetClipboardData(png_fmt) {
                        if let Some(raw_png) = copy_hglobal_bytes(handle) {
                            if raw_png.len() <= max_image_bytes {
                                if parse_png_dimensions(&raw_png).is_ok() {
                                    return Ok(Some(CapturedClipboard::ImagePng(raw_png)));
                                }
                            }
                        }
                    }
                }

                // 3. Fallback to CF_DIBV5 then CF_DIB and encode to PNG
                for fmt in [CF_DIBV5, CF_DIB] {
                    if IsClipboardFormatAvailable(fmt).is_ok() {
                        if let Ok(handle) = GetClipboardData(fmt) {
                            if let Some(raw_dib) = copy_hglobal_bytes(handle) {
                                if let Ok((width, height, rgba)) = decode_dib_to_rgba(&raw_dib) {
                                    if let Ok(png_bytes) = encode_rgba_to_png(width, height, &rgba) {
                                        if png_bytes.len() <= max_image_bytes {
                                            return Ok(Some(CapturedClipboard::ImagePng(png_bytes)));
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 4. Only treat pure CF_HDROP (no text/image bitmap on clipboard) as file copy offers
            // so apps like WeChat/QQ/Snipping tools that write both bitmap + temp path keep clipboard sync intact.
            if include_files
                && !has_text_fmt
                && !has_image_fmt
                && IsClipboardFormatAvailable(CF_HDROP).is_ok()
            {
                if let Ok(handle) = GetClipboardData(CF_HDROP) {
                    if !handle.is_invalid() && !handle.0.is_null() {
                        let hdrop = HDROP(handle.0);
                        let count = DragQueryFileW(hdrop, u32::MAX, None);
                        let mut paths = Vec::with_capacity(count as usize);
                        for idx in 0..count {
                            let len = DragQueryFileW(hdrop, idx, None);
                            if len == 0 {
                                continue;
                            }
                            let mut buf = vec![0u16; len as usize + 1];
                            let copied = DragQueryFileW(hdrop, idx, Some(&mut buf));
                            if copied > 0 {
                                let s = String::from_utf16_lossy(&buf[..copied as usize]);
                                if !s.is_empty() {
                                    paths.push(PathBuf::from(s));
                                }
                            }
                        }
                        if !paths.is_empty() {
                            return Ok(Some(CapturedClipboard::Files(paths)));
                        }
                    }
                }
            }
        }
        Ok(None)
    }

    unsafe extern "system" fn clipboard_wnd_proc(
        hwnd: HWND,
        msg: u32,
        wparam: WPARAM,
        lparam: LPARAM,
    ) -> LRESULT {
        if msg == WM_CLIPBOARDUPDATE {
            let seq = GetClipboardSequenceNumber();
            if let Some(cell) = LISTENER_NOTIFY_TX.get() {
                if let Ok(guard) = cell.lock() {
                    if let Some(ref tx) = *guard {
                        let _ = tx.send(seq);
                    }
                }
            }
            return LRESULT(0);
        }
        DefWindowProcW(hwnd, msg, wparam, lparam)
    }

    pub fn start_listener(state: Arc<AppState>) {
        let (tx, rx) = std::sync::mpsc::channel::<u32>();
        let cell = LISTENER_NOTIFY_TX.get_or_init(|| Mutex::new(None));
        *cell.lock().unwrap() = Some(tx);

        // Worker thread: debounces burst WM_CLIPBOARDUPDATE notifications and syncs changes
        let st_worker = Arc::clone(&state);
        std::thread::Builder::new()
            .name("muse-clipboard-worker".to_string())
            .spawn(move || {
                let mut last_hash = String::new();
                while let Ok(mut latest_seq) = rx.recv() {
                    // Debounce 60ms burst updates from snipping tools / browsers
                    loop {
                        match rx.recv_timeout(Duration::from_millis(60)) {
                            Ok(next_seq) => latest_seq = next_seq,
                            Err(_) => break,
                        }
                    }

                    let cfg_snapshot = {
                        let cfg = st_worker.config.read().unwrap();
                        (
                            cfg.server_name.clone(),
                            cfg.clipboard.clone(),
                            cfg.file_transfer.clone(),
                        )
                    };
                    let (pc_name, clip_cfg, ft_cfg) = cfg_snapshot;
                    let want_clipboard = clip_cfg.enabled && clip_cfg.auto_push_pc;
                    let want_files = ft_cfg.enabled && ft_cfg.auto_offer_clipboard_files;
                    if !want_clipboard && !want_files {
                        continue;
                    }

                    // Fast check against suppressed Win32 sequence number
                    {
                        let store = st_worker.clipboard.lock().unwrap();
                        if store.is_suppressed(latest_seq, None) {
                            continue;
                        }
                    }

                    let max_img_bytes = (clip_cfg.max_image_mb.clamp(1, 25) as usize) * 1024 * 1024;
                    let Ok(Some(captured)) = read_clipboard(
                        want_clipboard && clip_cfg.sync_images,
                        max_img_bytes,
                        want_files,
                    ) else {
                        continue;
                    };

                    if !want_clipboard && !matches!(captured, CapturedClipboard::Files(_)) {
                        continue;
                    }

                    let content_hash = match &captured {
                        CapturedClipboard::Text(t) => sha256_hex(t.as_bytes()),
                        CapturedClipboard::ImagePng(bytes) => sha256_hex(bytes),
                        CapturedClipboard::Files(paths) => {
                            crate::file_transfer::fingerprint_paths(paths)
                        }
                    };

                    if content_hash == last_hash {
                        continue;
                    }
                    if !matches!(captured, CapturedClipboard::Files(_)) {
                        let store = st_worker.clipboard.lock().unwrap();
                        if store.is_suppressed(latest_seq, Some(&content_hash)) {
                            last_hash = content_hash;
                            continue;
                        }
                    }
                    last_hash = content_hash;

                    match captured {
                        CapturedClipboard::Text(text) => {
                            let _ = ingest_text(
                                &st_worker,
                                text,
                                PC_SOURCE_DEVICE_KEY,
                                &pc_name,
                                false,
                                true,
                            );
                        }
                        CapturedClipboard::ImagePng(bytes) => {
                            let _ = ingest_image_png(
                                &st_worker,
                                bytes,
                                PC_SOURCE_DEVICE_KEY,
                                &pc_name,
                                false,
                                true,
                            );
                        }
                        CapturedClipboard::Files(paths) => {
                            let _ = crate::file_transfer::register_copy_offer(&st_worker, paths);
                        }
                    }
                }
            })
            .ok();

        // Native Win32 hidden message-only window thread for WM_CLIPBOARDUPDATE
        std::thread::Builder::new()
            .name("muse-clipboard-wnd".to_string())
            .spawn(move || unsafe {
                let Ok(hinstance) = GetModuleHandleW(None) else {
                    return;
                };
                let class_name = w!("MuseHelmClipboardListenerClass");
                let wc = WNDCLASSW {
                    lpfnWndProc: Some(clipboard_wnd_proc),
                    hInstance: hinstance.into(),
                    lpszClassName: class_name,
                    ..Default::default()
                };
                RegisterClassW(&wc);

                let Ok(hwnd) = CreateWindowExW(
                    Default::default(),
                    class_name,
                    w!("MuseHelmClipboard"),
                    Default::default(),
                    0,
                    0,
                    0,
                    0,
                    HWND_MESSAGE,
                    None,
                    hinstance,
                    Some(ptr::null::<c_void>()),
                ) else {
                    return;
                };

                if AddClipboardFormatListener(hwnd).is_err() {
                    let _ = DestroyWindow(hwnd);
                    return;
                }

                let mut msg = MSG::default();
                while GetMessageW(&mut msg, HWND::default(), 0, 0).as_bool() {
                    let _ = TranslateMessage(&msg);
                    DispatchMessageW(&msg);
                }

                let _ = RemoveClipboardFormatListener(hwnd);
                let _ = DestroyWindow(hwnd);
            })
            .ok();
    }

    pub fn encode_rgba_to_dib_32(width: u32, height: u32, rgba: &[u8]) -> Result<Vec<u8>, String> {
        let expected = (width as usize)
            .checked_mul(height as usize)
            .and_then(|n| n.checked_mul(4))
            .ok_or_else(|| "图片尺寸溢出".to_string())?;
        if rgba.len() != expected {
            return Err("RGBA 像素缓冲区长度不匹配".to_string());
        }

        let header = BITMAPINFOHEADER {
            biSize: std::mem::size_of::<BITMAPINFOHEADER>() as u32,
            biWidth: width as i32,
            biHeight: height as i32, // positive = bottom-up DIB
            biPlanes: 1,
            biBitCount: 32,
            biCompression: BI_RGB.0,
            biSizeImage: expected as u32,
            biXPelsPerMeter: 0,
            biYPelsPerMeter: 0,
            biClrUsed: 0,
            biClrImportant: 0,
        };

        let header_bytes = unsafe {
            std::slice::from_raw_parts(
                (&header as *const BITMAPINFOHEADER) as *const u8,
                std::mem::size_of::<BITMAPINFOHEADER>(),
            )
        };

        let mut out = Vec::with_capacity(header_bytes.len() + expected);
        out.extend_from_slice(header_bytes);

        let w = width as usize;
        let h = height as usize;
        for y in (0..h).rev() {
            let row = &rgba[y * w * 4..(y + 1) * w * 4];
            for px in row.chunks_exact(4) {
                let r = px[0] as u32;
                let g = px[1] as u32;
                let b = px[2] as u32;
                let a = px[3] as u32;
                // Blend transparent areas onto white for legacy CF_DIB consumers that ignore alpha
                let (br, bg, bb) = if a == 255 {
                    (r as u8, g as u8, b as u8)
                } else {
                    let inv = 255 - a;
                    (
                        ((r * a + 255 * inv) / 255) as u8,
                        ((g * a + 255 * inv) / 255) as u8,
                        ((b * a + 255 * inv) / 255) as u8,
                    )
                };
                out.push(bb);
                out.push(bg);
                out.push(br);
                out.push(a as u8);
            }
        }
        Ok(out)
    }

    pub fn decode_dib_to_rgba(dib: &[u8]) -> Result<(u32, u32, Vec<u8>), String> {
        if dib.len() < 40 {
            return Err("DIB 头长度不足".to_string());
        }
        let read_u16 = |off: usize| -> u16 { u16::from_le_bytes([dib[off], dib[off + 1]]) };
        let read_u32 = |off: usize| -> u32 {
            u32::from_le_bytes([dib[off], dib[off + 1], dib[off + 2], dib[off + 3]])
        };
        let read_i32 = |off: usize| -> i32 {
            i32::from_le_bytes([dib[off], dib[off + 1], dib[off + 2], dib[off + 3]])
        };

        let bi_size = read_u32(0) as usize;
        let width_i = read_i32(4);
        let height_i = read_i32(8);
        let bpp = read_u16(14);
        let compression = read_u32(16);
        let clr_used = read_u32(32) as usize;

        if bi_size < 40 || bi_size > dib.len() || width_i <= 0 || height_i == 0 {
            return Err("无效的 DIB 头信息".to_string());
        }
        let width = width_i as u32;
        let top_down = height_i < 0;
        let height = height_i.unsigned_abs();
        if width > 16384 || height > 16384 {
            return Err("DIB 图片尺寸超出安全范围".to_string());
        }
        if compression != BI_RGB.0 && compression != BI_BITFIELDS.0 {
            return Err(format!("暂不支持的 DIB 压缩类型: {compression}"));
        }

        let mut pixel_offset = bi_size;
        let (r_mask, g_mask, b_mask, a_mask) = if compression == BI_BITFIELDS.0 {
            if bi_size == 40 {
                if dib.len() < 52 {
                    return Err("DIB BITFIELDS 掩码缺失".to_string());
                }
                pixel_offset += 12;
                (read_u32(40), read_u32(44), read_u32(48), 0u32)
            } else if bi_size >= 56 {
                (read_u32(40), read_u32(44), read_u32(48), read_u32(52))
            } else if bi_size >= 52 {
                (read_u32(40), read_u32(44), read_u32(48), 0u32)
            } else {
                (0x00FF0000, 0x0000FF00, 0x000000FF, 0u32)
            }
        } else if bpp == 16 {
            (0x7C00, 0x03E0, 0x001F, 0u32)
        } else {
            (0x00FF0000, 0x0000FF00, 0x000000FF, 0xFF000000)
        };

        if clr_used > 0 {
            pixel_offset = pixel_offset.saturating_add(clr_used.saturating_mul(4));
        }
        if pixel_offset >= dib.len() {
            return Err("DIB 像素偏移越界".to_string());
        }

        let pixels = &dib[pixel_offset..];
        let w = width as usize;
        let h = height as usize;
        let mut rgba = vec![0u8; w * h * 4];

        match bpp {
            32 => {
                let stride = w * 4;
                if pixels.len() < stride * h {
                    return Err("32bpp DIB 像素数据不完整".to_string());
                }
                let mut any_nonzero_alpha = false;
                for y in 0..h {
                    let src_y = if top_down { y } else { h - 1 - y };
                    let src_row = &pixels[src_y * stride..(src_y + 1) * stride];
                    let dst_row = &mut rgba[y * stride..(y + 1) * stride];
                    for x in 0..w {
                        let o = x * 4;
                        let val = u32::from_le_bytes([
                            src_row[o],
                            src_row[o + 1],
                            src_row[o + 2],
                            src_row[o + 3],
                        ]);
                        let r = extract_channel(val, r_mask);
                        let g = extract_channel(val, g_mask);
                        let b = extract_channel(val, b_mask);
                        let a = if a_mask != 0 {
                            extract_channel(val, a_mask)
                        } else {
                            255
                        };
                        if a != 0 {
                            any_nonzero_alpha = true;
                        }
                        dst_row[o] = r;
                        dst_row[o + 1] = g;
                        dst_row[o + 2] = b;
                        dst_row[o + 3] = a;
                    }
                }
                // Classic GDI 32bpp DIBs often leave the alpha byte all-zero
                if !any_nonzero_alpha {
                    for px in rgba.chunks_exact_mut(4) {
                        px[3] = 255;
                    }
                }
            }
            24 => {
                let stride = (w * 3 + 3) & !3;
                if pixels.len() < stride * h {
                    return Err("24bpp DIB 像素数据不完整".to_string());
                }
                for y in 0..h {
                    let src_y = if top_down { y } else { h - 1 - y };
                    let src_row = &pixels[src_y * stride..src_y * stride + w * 3];
                    let dst_row = &mut rgba[y * w * 4..(y + 1) * w * 4];
                    for x in 0..w {
                        let so = x * 3;
                        let doff = x * 4;
                        dst_row[doff] = src_row[so + 2];
                        dst_row[doff + 1] = src_row[so + 1];
                        dst_row[doff + 2] = src_row[so];
                        dst_row[doff + 3] = 255;
                    }
                }
            }
            16 => {
                let stride = (w * 2 + 3) & !3;
                if pixels.len() < stride * h {
                    return Err("16bpp DIB 像素数据不完整".to_string());
                }
                for y in 0..h {
                    let src_y = if top_down { y } else { h - 1 - y };
                    let src_row = &pixels[src_y * stride..src_y * stride + w * 2];
                    let dst_row = &mut rgba[y * w * 4..(y + 1) * w * 4];
                    for x in 0..w {
                        let val = u16::from_le_bytes([src_row[x * 2], src_row[x * 2 + 1]]) as u32;
                        let doff = x * 4;
                        dst_row[doff] = extract_channel(val, r_mask);
                        dst_row[doff + 1] = extract_channel(val, g_mask);
                        dst_row[doff + 2] = extract_channel(val, b_mask);
                        dst_row[doff + 3] = 255;
                    }
                }
            }
            other => return Err(format!("暂不支持的 DIB 色深: {other}bpp")),
        }

        Ok((width, height, rgba))
    }

    fn extract_channel(pixel: u32, mask: u32) -> u8 {
        if mask == 0 {
            return 0;
        }
        let shift = mask.trailing_zeros();
        let max_val = mask >> shift;
        let raw = (pixel & mask) >> shift;
        if max_val == 255 {
            raw as u8
        } else if max_val == 0 {
            0
        } else {
            ((raw * 255 + max_val / 2) / max_val).min(255) as u8
        }
    }
}

pub fn encode_rgba_to_png(width: u32, height: u32, rgba: &[u8]) -> Result<Vec<u8>, String> {
    let mut out = Vec::new();
    {
        let mut encoder = png::Encoder::new(&mut out, width, height);
        encoder.set_color(png::ColorType::Rgba);
        encoder.set_depth(png::BitDepth::Eight);
        encoder.set_compression(png::Compression::Fast);
        let mut writer = encoder
            .write_header()
            .map_err(|e| format!("编码 PNG 头失败: {e}"))?;
        writer
            .write_image_data(rgba)
            .map_err(|e| format!("编码 PNG 像素失败: {e}"))?;
    }
    Ok(out)
}

pub fn decode_png_to_rgba(png_bytes: &[u8]) -> Result<(u32, u32, Vec<u8>), String> {
    let mut decoder = png::Decoder::new(Cursor::new(png_bytes));
    decoder.set_transformations(png::Transformations::EXPAND | png::Transformations::STRIP_16);
    let mut reader = decoder
        .read_info()
        .map_err(|e| format!("解码 PNG 头失败: {e}"))?;
    let buf_size = reader
        .output_buffer_size()
        .ok_or_else(|| "PNG 输出尺寸溢出".to_string())?;
    let mut buf = vec![0u8; buf_size];
    let info = reader
        .next_frame(&mut buf)
        .map_err(|e| format!("解码 PNG 像素失败: {e}"))?;
    let raw = &buf[..info.buffer_size()];
    let pixel_count = (info.width as usize)
        .checked_mul(info.height as usize)
        .ok_or_else(|| "PNG 尺寸溢出".to_string())?;

    let rgba = match info.color_type {
        png::ColorType::Rgba => raw.to_vec(),
        png::ColorType::Rgb => {
            let mut out = Vec::with_capacity(pixel_count * 4);
            for px in raw.chunks_exact(3) {
                out.extend_from_slice(&[px[0], px[1], px[2], 255]);
            }
            out
        }
        png::ColorType::Grayscale => {
            let mut out = Vec::with_capacity(pixel_count * 4);
            for &g in raw {
                out.extend_from_slice(&[g, g, g, 255]);
            }
            out
        }
        png::ColorType::GrayscaleAlpha => {
            let mut out = Vec::with_capacity(pixel_count * 4);
            for px in raw.chunks_exact(2) {
                out.extend_from_slice(&[px[0], px[0], px[0], px[1]]);
            }
            out
        }
        other => return Err(format!("不支持的 PNG 色彩类型: {other:?}")),
    };

    Ok((info.width, info.height, rgba))
}

#[cfg(target_os = "windows")]
pub fn start_clipboard_listener(state: Arc<AppState>) {
    win_impl::start_listener(state);
}

#[cfg(not(target_os = "windows"))]
pub fn start_clipboard_listener(_state: Arc<AppState>) {}

#[cfg(target_os = "windows")]
pub fn read_windows_clipboard(
    include_images: bool,
    max_image_bytes: usize,
    include_files: bool,
) -> Result<Option<CapturedClipboard>, String> {
    win_impl::read_clipboard(include_images, max_image_bytes, include_files)
}

#[cfg(not(target_os = "windows"))]
pub fn read_windows_clipboard(
    _include_images: bool,
    _max_image_bytes: usize,
    _include_files: bool,
) -> Result<Option<CapturedClipboard>, String> {
    Ok(None)
}

#[cfg(target_os = "windows")]
pub fn write_windows_clipboard_text(text: &str) -> Result<u32, String> {
    win_impl::write_text(text)
}

#[cfg(not(target_os = "windows"))]
pub fn write_windows_clipboard_text(_text: &str) -> Result<u32, String> {
    Ok(0)
}

#[cfg(target_os = "windows")]
pub fn write_windows_clipboard_image_png(png_bytes: &[u8]) -> Result<u32, String> {
    win_impl::write_image_png(png_bytes)
}

#[cfg(not(target_os = "windows"))]
pub fn write_windows_clipboard_image_png(_png_bytes: &[u8]) -> Result<u32, String> {
    Ok(0)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn png_and_dib_roundtrip_preserves_dimensions_and_pixels() {
        let rgba = vec![
            255, 0, 0, 255, // red
            0, 255, 0, 255, // green
            0, 0, 255, 255, // blue
            20, 40, 60, 128, // semi-transparent
        ];
        let encoded = encode_rgba_to_png(2, 2, &rgba).expect("encode png");
        let (w, h) = parse_png_dimensions(&encoded).expect("parse png header");
        assert_eq!((w, h), (2, 2));

        let (dw, dh, decoded) = decode_png_to_rgba(&encoded).expect("decode png");
        assert_eq!((dw, dh), (2, 2));
        assert_eq!(decoded, rgba);

        #[cfg(target_os = "windows")]
        {
            let dib = win_impl::encode_rgba_to_dib_32(2, 2, &rgba).expect("encode dib");
            let (bw, bh, back) = win_impl::decode_dib_to_rgba(&dib).expect("decode dib");
            assert_eq!((bw, bh), (2, 2));
            assert_eq!(&back[0..12], &rgba[0..12]);
            // Semi-transparent pixel alpha is preserved and RGB blended over white
            assert_eq!(back[15], 128);
        }
    }

    #[test]
    fn text_preview_collapses_lines_and_truncates() {
        let preview = build_text_preview("  hello  \r\n\n  world \n line3 \n line4 ");
        assert_eq!(preview, "hello ↵ world ↵ line3");
    }

    #[test]
    fn sha256_matches_known_vector() {
        assert_eq!(
            sha256_hex(b"abc"),
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        );
    }

    #[test]
    fn clipboard_routing_requires_push_and_accept_handshake_and_isolates_visibility() {
        let mut cfg = AppConfig::default();
        cfg.paired_devices.push(crate::config::PairedDevice {
            id: "d1".into(),
            client_key: "and-a".into(),
            name: "Phone A".into(),
            model_name: "Phone A".into(),
            custom_name: None,
            platform: DevicePlatform::Android,
            token: "t1".into(),
            paired_at: "t".into(),
            last_seen_at: "t".into(),
        });
        cfg.paired_devices.push(crate::config::PairedDevice {
            id: "d2".into(),
            client_key: "and-b".into(),
            name: "Phone B".into(),
            model_name: "Phone B".into(),
            custom_name: None,
            platform: DevicePlatform::Android,
            token: "t2".into(),
            paired_at: "t".into(),
            last_seen_at: "t".into(),
        });
        assert!(ensure_clipboard_routes(&mut cfg));
        // Initial policy: PC pushes only to first phone, accepts both; phones only talk to PC.
        assert_eq!(resolve_delivered_targets(&cfg, PC_SOURCE_DEVICE_KEY), vec!["and-a"]);
        assert_eq!(resolve_delivered_targets(&cfg, "and-a"), vec![PC_SOURCE_DEVICE_KEY]);
        assert_eq!(resolve_delivered_targets(&cfg, "and-b"), vec![PC_SOURCE_DEVICE_KEY]);

        // A pushes to B alone without B accepting -> blocked
        set_node_route(&mut cfg, "and-a", "and-b", Some(true), None).unwrap();
        assert!(!is_channel_open(&cfg.clipboard.routes, "and-a", "and-b"));
        // Now B accepts A -> open!
        set_node_route(&mut cfg, "and-b", "and-a", None, Some(true)).unwrap();
        assert!(is_channel_open(&cfg.clipboard.routes, "and-a", "and-b"));
        // Turn off A -> PC, verify A only delivers to B (PC invisible)
        set_node_route(&mut cfg, "and-a", PC_SOURCE_DEVICE_KEY, Some(false), None).unwrap();
        let targets = resolve_delivered_targets(&cfg, "and-a");
        assert_eq!(targets, vec!["and-b"]);

        let entry = ClipboardEntry {
            id: "e1".into(),
            kind: ClipboardEntryKind::Text,
            sha256: "abc".into(),
            source_device_key: "and-a".into(),
            source_device_name: "Phone A".into(),
            delivered_to: targets,
            created_at: 0,
            byte_size: 3,
            text: Some("secret".into()),
            preview: "secret".into(),
            mime_type: "text/plain; charset=utf-8".into(),
            width: None,
            height: None,
            has_blob: false,
        };
        assert!(entry_visible_to(&entry, "and-a"));
        assert!(entry_visible_to(&entry, "and-b"));
        assert!(!entry_visible_to(&entry, PC_SOURCE_DEVICE_KEY));
    }
}
