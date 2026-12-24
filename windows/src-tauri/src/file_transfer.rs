use crate::clipboard::PC_SOURCE_DEVICE_KEY;
use crate::config::{config_root_dir, FileTransferConfig};
use crate::state::AppState;
use axum::http::StatusCode;
use chrono::Utc;
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::collections::{HashMap, VecDeque};
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::Arc;
use std::time::{Instant, UNIX_EPOCH};
use uuid::Uuid;

pub const OFFER_TTL_MS: i64 = 24 * 60 * 60 * 1000;
const MAX_THUMB_CACHE: usize = 20;

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub enum FileTransferDirection {
    PcToPhone,
    PhoneToPc,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub enum FileTransferMode {
    CopyOffer,
    DragPush,
    PhoneUpload,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub enum FileTransferItemStatus {
    Pending,
    Queued,
    Completed,
    Rejected,
    Expired,
    Failed,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct FileTransferItem {
    pub id: String,
    pub batch_id: String,
    pub direction: FileTransferDirection,
    pub mode: FileTransferMode,
    pub file_name: String,
    pub size_bytes: u64,
    pub mime_type: String,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub sha256: Option<String>,
    pub has_thumbnail: bool,
    pub target_device_keys: Vec<String>,
    pub source_device_key: String,
    pub source_device_name: String,
    pub created_at: i64,
    pub expires_at: i64,
    pub status: FileTransferItemStatus,
    pub batch_size_bytes: u64,
    pub batch_count: usize,
    pub batch_index: usize,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub error: Option<String>,
}

/// Internal persisted record. `local_path` and `source_mtime_ms` stay strictly on the PC
/// and are never serialized to mobile clients.
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct FileTransferRecord {
    pub item: FileTransferItem,
    #[serde(default)]
    pub local_path: Option<String>,
    #[serde(default)]
    pub source_mtime_ms: Option<u64>,
    #[serde(default)]
    pub completed_by: Vec<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct FileTransferProgress {
    pub transfer_id: String,
    pub item_id: String,
    pub direction: FileTransferDirection,
    pub mode: FileTransferMode,
    pub file_name: String,
    pub mime_type: String,
    pub peer_device_name: String,
    pub bytes_transferred: u64,
    pub total_bytes: u64,
    pub speed_bps: u64,
    pub started_at: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct FileTransferState {
    pub config: FileTransferConfig,
    pub items: Vec<FileTransferItem>,
    pub send_to_installed: bool,
    pub effective_download_dir: String,
    #[serde(default, skip_serializing_if = "Vec::is_empty")]
    pub active_transfers: Vec<FileTransferProgress>,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct PreparedFileSend {
    pub batch_id: String,
    pub items: Vec<FileTransferItem>,
    pub batch_size_bytes: u64,
    pub skipped_folders: usize,
    pub skipped_missing: usize,
}

pub struct FileTransferStore {
    records: VecDeque<FileTransferRecord>,
    thumb_cache: HashMap<String, Vec<u8>>,
    thumb_order: VecDeque<String>,
    active_transfers: HashMap<String, FileTransferProgress>,
}

impl FileTransferStore {
    pub fn load(max_history: usize) -> Self {
        let path = history_file_path();
        let mut records = fs::read_to_string(&path)
            .ok()
            .and_then(|raw| serde_json::from_str::<Vec<FileTransferRecord>>(&raw).ok())
            .unwrap_or_default();

        let cap = max_history.clamp(5, 100);
        if records.len() > cap {
            records.truncate(cap);
        }

        let mut store = Self {
            records: VecDeque::from(records),
            thumb_cache: HashMap::new(),
            thumb_order: VecDeque::new(),
            active_transfers: HashMap::new(),
        };
        store.prune_expired_in_place();
        store
    }

    fn persist(&self) {
        if cfg!(test) {
            return;
        }
        let root = file_transfer_root_dir();
        if fs::create_dir_all(&root).is_err() {
            return;
        }
        let list: Vec<&FileTransferRecord> = self.records.iter().collect();
        let Ok(json) = serde_json::to_string_pretty(&list) else {
            return;
        };
        let tmp = root.join("history.json.tmp");
        let dst = history_file_path();
        if fs::write(&tmp, json).is_ok() {
            let _ = fs::rename(&tmp, &dst);
        }
    }

    pub fn prune_expired_in_place(&mut self) -> bool {
        let now = Utc::now().timestamp_millis();
        let mut changed = false;
        for rec in &mut self.records {
            if matches!(
                rec.item.status,
                FileTransferItemStatus::Pending | FileTransferItemStatus::Queued
            ) && rec.item.direction == FileTransferDirection::PcToPhone
                && rec.item.expires_at > 0
                && rec.item.expires_at <= now
            {
                rec.item.status = FileTransferItemStatus::Expired;
                rec.item.error = Some("待接收记录已超过 24 小时过期".to_string());
                changed = true;
            }
        }
        if changed {
            self.persist();
        }
        changed
    }

    pub fn snapshot_items(&mut self, device_key: Option<&str>) -> Vec<FileTransferItem> {
        self.prune_expired_in_place();
        self.records
            .iter()
            .filter(|rec| match device_key {
                None => true,
                Some(dk) => {
                    rec.item.direction == FileTransferDirection::PhoneToPc
                        || rec.item.target_device_keys.is_empty()
                        || rec.item.target_device_keys.iter().any(|k| k == dk)
                }
            })
            .map(|rec| rec.item.clone())
            .collect()
    }

    pub fn snapshot_active_transfers(&self) -> Vec<FileTransferProgress> {
        let mut list: Vec<FileTransferProgress> = self.active_transfers.values().cloned().collect();
        list.sort_by(|a, b| {
            b.started_at
                .cmp(&a.started_at)
                .then_with(|| a.transfer_id.cmp(&b.transfer_id))
        });
        list
    }

    pub fn begin_active_transfer(&mut self, progress: FileTransferProgress) -> Vec<FileTransferProgress> {
        self.active_transfers
            .insert(progress.transfer_id.clone(), progress);
        self.snapshot_active_transfers()
    }

    pub fn update_active_transfer(
        &mut self,
        transfer_id: &str,
        bytes_transferred: u64,
        speed_bps: u64,
    ) -> Option<Vec<FileTransferProgress>> {
        let entry = self.active_transfers.get_mut(transfer_id)?;
        entry.bytes_transferred = bytes_transferred;
        entry.speed_bps = speed_bps;
        Some(self.snapshot_active_transfers())
    }

    pub fn finish_active_transfer(&mut self, transfer_id: &str) -> Option<Vec<FileTransferProgress>> {
        self.active_transfers.remove(transfer_id)?;
        Some(self.snapshot_active_transfers())
    }

    pub fn get_record(&mut self, id: &str) -> Option<FileTransferRecord> {
        self.prune_expired_in_place();
        self.records.iter().find(|r| r.item.id == id).cloned()
    }

    pub fn get_cached_thumb(&self, id: &str) -> Option<Vec<u8>> {
        self.thumb_cache.get(id).cloned()
    }

    pub fn put_cached_thumb(&mut self, id: String, png_bytes: Vec<u8>) {
        if self.thumb_cache.contains_key(&id) {
            return;
        }
        self.thumb_cache.insert(id.clone(), png_bytes);
        self.thumb_order.push_back(id);
        while self.thumb_order.len() > MAX_THUMB_CACHE {
            if let Some(oldest) = self.thumb_order.pop_front() {
                self.thumb_cache.remove(&oldest);
            }
        }
    }

    pub fn push_records(&mut self, mut new_records: Vec<FileTransferRecord>, max_history: usize) {
        let cap = max_history.clamp(5, 100);
        // Push in reverse so index 0 stays near the top of the list
        for rec in new_records.drain(..).rev() {
            self.records.push_front(rec);
        }
        while self.records.len() > cap {
            if let Some(dropped) = self.records.pop_back() {
                self.thumb_cache.remove(&dropped.item.id);
            }
        }
        self.persist();
    }

    pub fn trim_to(&mut self, max_history: usize) {
        let cap = max_history.clamp(5, 100);
        let mut changed = false;
        while self.records.len() > cap {
            if let Some(dropped) = self.records.pop_back() {
                self.thumb_cache.remove(&dropped.item.id);
                changed = true;
            }
        }
        if changed {
            self.persist();
        }
    }

    pub fn delete_item(&mut self, id: &str) -> bool {
        if let Some(pos) = self.records.iter().position(|r| r.item.id == id) {
            self.records.remove(pos);
            self.thumb_cache.remove(id);
            self.persist();
            true
        } else {
            false
        }
    }

    pub fn clear(&mut self) {
        self.records.clear();
        self.thumb_cache.clear();
        self.thumb_order.clear();
        self.persist();
    }

    pub fn mark_item_expired(&mut self, id: &str, reason: &str) {
        if let Some(rec) = self.records.iter_mut().find(|r| r.item.id == id) {
            rec.item.status = FileTransferItemStatus::Expired;
            rec.item.error = Some(reason.to_string());
            self.persist();
        }
    }

    pub fn set_batch_targets_and_pending(
        &mut self,
        batch_id: &str,
        target_device_keys: Vec<String>,
    ) -> Vec<FileTransferItem> {
        let mut items = Vec::new();
        for rec in &mut self.records {
            if rec.item.batch_id == batch_id {
                rec.item.target_device_keys = target_device_keys.clone();
                rec.item.status = FileTransferItemStatus::Pending;
                rec.item.error = None;
                items.push(rec.item.clone());
            }
        }
        if !items.is_empty() {
            items.sort_by_key(|i| i.batch_index);
            self.persist();
        }
        items
    }

    pub fn ack_item(
        &mut self,
        id: &str,
        device_key: &str,
        status: FileTransferItemStatus,
        error: Option<String>,
    ) -> bool {
        let Some(rec) = self.records.iter_mut().find(|r| r.item.id == id) else {
            return false;
        };
        let is_broadcast_offer =
            rec.item.mode == FileTransferMode::CopyOffer && rec.item.target_device_keys.is_empty();

        if is_broadcast_offer {
            // For broadcast copy offers, each phone owns its own accept/reject decision locally
            // so dismissing on phone A never hides the offer on phone B.
            if status == FileTransferItemStatus::Completed {
                if !rec.completed_by.iter().any(|k| k == device_key) {
                    rec.completed_by.push(device_key.to_string());
                    self.persist();
                    return true;
                }
            }
            return false;
        }

        // Targeted drag_push: if targeted to multiple phones, track completions before final state
        if rec.item.target_device_keys.len() > 1 {
            if status == FileTransferItemStatus::Completed {
                if !rec.completed_by.iter().any(|k| k == device_key) {
                    rec.completed_by.push(device_key.to_string());
                }
                let all_done = rec
                    .item
                    .target_device_keys
                    .iter()
                    .all(|k| rec.completed_by.iter().any(|c| c == k));
                if all_done {
                    rec.item.status = FileTransferItemStatus::Completed;
                    rec.item.error = None;
                }
                self.persist();
                return true;
            }
            if status == FileTransferItemStatus::Failed {
                rec.item.error = error;
                self.persist();
                return true;
            }
            return false;
        }

        rec.item.status = status;
        rec.item.error = error;
        if rec.item.status == FileTransferItemStatus::Completed
            && !rec.completed_by.iter().any(|k| k == device_key)
        {
            rec.completed_by.push(device_key.to_string());
        }
        self.persist();
        true
    }

    /// Collect unexpired queued drag-push batches eligible for a newly connected device.
    pub fn queued_batches_for_device(&mut self, device_key: &str) -> Vec<(String, u64, Vec<FileTransferItem>)> {
        self.prune_expired_in_place();
        let mut grouped: HashMap<String, Vec<FileTransferItem>> = HashMap::new();
        for rec in &self.records {
            if rec.item.mode == FileTransferMode::DragPush
                && rec.item.status == FileTransferItemStatus::Queued
                && (rec.item.target_device_keys.is_empty()
                    || rec.item.target_device_keys.iter().any(|k| k == device_key))
            {
                grouped
                    .entry(rec.item.batch_id.clone())
                    .or_default()
                    .push(rec.item.clone());
            }
        }
        let mut out = Vec::new();
        for (batch_id, mut items) in grouped {
            items.sort_by_key(|i| i.batch_index);
            let total = items.first().map(|i| i.batch_size_bytes).unwrap_or(0);
            out.push((batch_id, total, items));
        }
        out
    }

    pub fn promote_queued_batches_for_device(&mut self, device_key: &str) -> Vec<(String, u64, Vec<FileTransferItem>)> {
        let batches = self.queued_batches_for_device(device_key);
        if batches.is_empty() {
            return batches;
        }
        for (batch_id, _, _) in &batches {
            for rec in &mut self.records {
                if &rec.item.batch_id == batch_id && rec.item.status == FileTransferItemStatus::Queued {
                    rec.item.status = FileTransferItemStatus::Pending;
                    if rec.item.target_device_keys.is_empty() {
                        rec.item.target_device_keys = vec![device_key.to_string()];
                    }
                }
            }
        }
        self.persist();
        batches
    }
}

pub fn file_transfer_root_dir() -> PathBuf {
    config_root_dir().join("file_transfer")
}

fn history_file_path() -> PathBuf {
    file_transfer_root_dir().join("history.json")
}

pub fn effective_download_dir(cfg: &FileTransferConfig) -> PathBuf {
    let trimmed = cfg.download_dir.trim();
    if !trimmed.is_empty() {
        return PathBuf::from(trimmed);
    }
    dirs::download_dir()
        .or_else(dirs::home_dir)
        .unwrap_or_else(|| PathBuf::from("."))
        .join("Muse_Helm")
}

pub fn file_mtime_ms(meta: &fs::Metadata) -> Option<u64> {
    let mod_time = meta.modified().ok()?;
    let dur = mod_time.duration_since(UNIX_EPOCH).ok()?;
    Some(dur.as_millis() as u64)
}

pub fn fingerprint_paths(paths: &[PathBuf]) -> String {
    let mut parts: Vec<String> = paths
        .iter()
        .map(|p| {
            let meta = fs::metadata(p).ok();
            let size = meta.as_ref().map(|m| m.len()).unwrap_or(0);
            let mtime = meta.as_ref().and_then(file_mtime_ms).unwrap_or(0);
            let is_dir = meta.as_ref().map(|m| m.is_dir()).unwrap_or(false);
            format!("{}|{size}|{mtime}|{is_dir}", p.to_string_lossy().to_lowercase())
        })
        .collect();
    parts.sort();
    let digest = Sha256::digest(parts.join("\n").as_bytes());
    digest.iter().map(|b| format!("{b:02x}")).collect()
}

pub fn sanitize_file_name(raw: &str) -> String {
    // Strip any directory separators / traversal components first
    let tail = raw
        .rsplit(['/', '\\'])
        .next()
        .unwrap_or("")
        .trim();
    if tail.is_empty() || tail == "." || tail == ".." {
        return "received_file".to_string();
    }

    let mut cleaned: String = tail
        .chars()
        .map(|c| {
            if c.is_control()
                || matches!(c, '<' | '>' | ':' | '"' | '/' | '\\' | '|' | '?' | '*')
            {
                '_'
            } else {
                c
            }
        })
        .collect();

    // Windows strips trailing spaces and dots silently, so trim them explicitly
    cleaned = cleaned.trim_end_matches(['.', ' ']).trim_start().to_string();
    if cleaned.is_empty() {
        return "received_file".to_string();
    }

    let (stem, ext) = split_stem_and_ext(&cleaned);
    let safe_stem = if is_windows_reserved_name(stem) {
        format!("_{stem}")
    } else {
        stem.to_string()
    };

    // Cap total length while preserving extension
    let max_total_chars = 180usize;
    let ext_chars = ext.chars().count();
    let mut final_stem = safe_stem;
    if final_stem.chars().count() + ext_chars > max_total_chars {
        let keep = max_total_chars.saturating_sub(ext_chars).max(16);
        final_stem = final_stem.chars().take(keep).collect();
        final_stem = final_stem.trim_end_matches(['.', ' ']).to_string();
        if final_stem.is_empty() {
            final_stem = "received_file".to_string();
        }
    }

    format!("{final_stem}{ext}")
}

fn split_stem_and_ext(name: &str) -> (&str, &str) {
    match name.rfind('.') {
        Some(idx) if idx > 0 => (&name[..idx], &name[idx..]),
        _ => (name, ""),
    }
}

fn is_windows_reserved_name(stem: &str) -> bool {
    let base = stem.split('.').next().unwrap_or(stem).trim().to_ascii_uppercase();
    matches!(
        base.as_str(),
        "CON"
            | "PRN"
            | "AUX"
            | "NUL"
            | "COM1"
            | "COM2"
            | "COM3"
            | "COM4"
            | "COM5"
            | "COM6"
            | "COM7"
            | "COM8"
            | "COM9"
            | "LPT1"
            | "LPT2"
            | "LPT3"
            | "LPT4"
            | "LPT5"
            | "LPT6"
            | "LPT7"
            | "LPT8"
            | "LPT9"
    )
}

pub fn unique_dest_path(dir: &Path, clean_name: &str) -> PathBuf {
    let first = dir.join(clean_name);
    if !first.exists() {
        return first;
    }
    let (stem, ext) = split_stem_and_ext(clean_name);
    for n in 1..=9999 {
        let candidate = dir.join(format!("{stem} ({n}){ext}"));
        if !candidate.exists() {
            return candidate;
        }
    }
    dir.join(format!("{stem}-{}{ext}", Uuid::new_v4().simple()))
}

pub fn guess_mime_type(path: &Path) -> String {
    let ext = path
        .extension()
        .and_then(|s| s.to_str())
        .unwrap_or("")
        .to_ascii_lowercase();
    match ext.as_str() {
        "png" => "image/png",
        "jpg" | "jpeg" | "jfif" => "image/jpeg",
        "webp" => "image/webp",
        "gif" => "image/gif",
        "bmp" => "image/bmp",
        "heic" => "image/heic",
        "heif" => "image/heif",
        "avif" => "image/avif",
        "svg" => "image/svg+xml",
        "ico" => "image/x-icon",
        "mp4" | "m4v" => "video/mp4",
        "mkv" => "video/x-matroska",
        "mov" => "video/quicktime",
        "webm" => "video/webm",
        "avi" => "video/x-msvideo",
        "mp3" => "audio/mpeg",
        "flac" => "audio/flac",
        "wav" => "audio/wav",
        "m4a" | "aac" => "audio/mp4",
        "ogg" => "audio/ogg",
        "pdf" => "application/pdf",
        "zip" => "application/zip",
        "7z" => "application/x-7z-compressed",
        "rar" => "application/vnd.rar",
        "tar" => "application/x-tar",
        "gz" => "application/gzip",
        "apk" => "application/vnd.android.package-archive",
        "json" => "application/json",
        "txt" | "md" | "log" | "csv" => "text/plain",
        "doc" => "application/msword",
        "docx" => "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "xls" => "application/vnd.ms-excel",
        "xlsx" => "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "ppt" => "application/vnd.ms-powerpoint",
        "pptx" => "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        _ => "application/octet-stream",
    }
    .to_string()
}

pub fn is_image_mime(mime: &str) -> bool {
    mime.starts_with("image/") && mime != "image/svg+xml"
}

/// Parses a single HTTP `Range: bytes=...` header.
/// Returns `Ok(None)` when absent/unsupported, `Ok(Some((start, end_inclusive)))` when valid,
/// or `Err(())` when unsatisfiable / malformed (`416 Range Not Satisfiable`).
pub fn parse_http_range(header: &str, total: u64) -> Result<Option<(u64, u64)>, ()> {
    let trimmed = header.trim();
    let Some(spec) = trimmed.strip_prefix("bytes=") else {
        return Ok(None);
    };
    if total == 0 || spec.contains(',') {
        return Err(());
    }
    let Some((start_s, end_s)) = spec.trim().split_once('-') else {
        return Err(());
    };
    let start_s = start_s.trim();
    let end_s = end_s.trim();

    if start_s.is_empty() {
        // Suffix byte range: bytes=-500
        let suffix: u64 = end_s.parse().map_err(|_| ())?;
        if suffix == 0 {
            return Err(());
        }
        let start = total.saturating_sub(suffix);
        return Ok(Some((start, total - 1)));
    }

    let start: u64 = start_s.parse().map_err(|_| ())?;
    if start >= total {
        return Err(());
    }
    let end = if end_s.is_empty() {
        total - 1
    } else {
        let parsed: u64 = end_s.parse().map_err(|_| ())?;
        if parsed < start {
            return Err(());
        }
        parsed.min(total - 1)
    };
    Ok(Some((start, end)))
}

pub fn build_records_from_paths(
    paths: &[PathBuf],
    pc_name: &str,
    mode: FileTransferMode,
    target_device_keys: Vec<String>,
    initial_status: FileTransferItemStatus,
) -> (String, Vec<FileTransferRecord>, u64, usize, usize) {
    let batch_id = Uuid::new_v4().to_string();
    let mut valid_files: Vec<(PathBuf, fs::Metadata)> = Vec::new();
    let mut skipped_folders = 0usize;
    let mut skipped_missing = 0usize;

    for p in paths {
        let Ok(meta) = fs::symlink_metadata(p) else {
            skipped_missing += 1;
            continue;
        };
        let resolved_meta = if meta.file_type().is_symlink() {
            match fs::metadata(p) {
                Ok(m) => m,
                Err(_) => {
                    skipped_missing += 1;
                    continue;
                }
            }
        } else {
            meta
        };
        if resolved_meta.is_dir() {
            skipped_folders += 1;
            continue;
        }
        if !resolved_meta.is_file() {
            skipped_missing += 1;
            continue;
        }
        valid_files.push((p.clone(), resolved_meta));
    }

    let batch_count = valid_files.len();
    let batch_size_bytes: u64 = valid_files.iter().map(|(_, m)| m.len()).sum();
    let now = Utc::now().timestamp_millis();
    let expires_at = now + OFFER_TTL_MS;

    let mut records = Vec::with_capacity(batch_count);
    for (idx, (path, meta)) in valid_files.into_iter().enumerate() {
        let file_name = path
            .file_name()
            .and_then(|s| s.to_str())
            .map(sanitize_file_name)
            .unwrap_or_else(|| "file".to_string());
        let mime_type = guess_mime_type(&path);
        let has_thumbnail = is_image_mime(&mime_type);
        let mtime_ms = file_mtime_ms(&meta);

        let item = FileTransferItem {
            id: Uuid::new_v4().to_string(),
            batch_id: batch_id.clone(),
            direction: FileTransferDirection::PcToPhone,
            mode: mode.clone(),
            file_name,
            size_bytes: meta.len(),
            mime_type,
            sha256: None,
            has_thumbnail,
            target_device_keys: target_device_keys.clone(),
            source_device_key: PC_SOURCE_DEVICE_KEY.to_string(),
            source_device_name: pc_name.to_string(),
            created_at: now,
            expires_at,
            status: initial_status.clone(),
            batch_size_bytes,
            batch_count,
            batch_index: idx,
            error: None,
        };

        records.push(FileTransferRecord {
            item,
            local_path: Some(path.to_string_lossy().to_string()),
            source_mtime_ms: mtime_ms,
            completed_by: Vec::new(),
        });
    }

    (batch_id, records, batch_size_bytes, skipped_folders, skipped_missing)
}

pub fn register_copy_offer(state: &Arc<AppState>, paths: Vec<PathBuf>) -> Option<PreparedFileSend> {
    let (pc_name, ft_cfg) = {
        let cfg = state.config.read().unwrap();
        (cfg.server_name.clone(), cfg.file_transfer.clone())
    };
    if !ft_cfg.enabled || !ft_cfg.auto_offer_clipboard_files {
        return None;
    }

    let (batch_id, records, batch_size_bytes, skipped_folders, skipped_missing) =
        build_records_from_paths(
            &paths,
            &pc_name,
            FileTransferMode::CopyOffer,
            Vec::new(), // Broadcast to all online phones; each phone chooses independently
            FileTransferItemStatus::Pending,
        );
    if records.is_empty() {
        return None;
    }

    let items: Vec<FileTransferItem> = records.iter().map(|r| r.item.clone()).collect();
    state
        .file_transfer
        .lock()
        .unwrap()
        .push_records(records, ft_cfg.max_history);

    state.broadcast_event(
        "files.offer",
        serde_json::json!({
            "batchId": batch_id,
            "mode": "copy_offer",
            "items": items,
            "batchSizeBytes": batch_size_bytes,
        }),
    );
    broadcast_file_transfer_state(state);

    Some(PreparedFileSend {
        batch_id,
        items,
        batch_size_bytes,
        skipped_folders,
        skipped_missing,
    })
}

pub fn prepare_drag_send(state: &Arc<AppState>, paths: Vec<PathBuf>) -> Result<PreparedFileSend, String> {
    let (pc_name, ft_cfg) = {
        let cfg = state.config.read().unwrap();
        (cfg.server_name.clone(), cfg.file_transfer.clone())
    };
    if !ft_cfg.enabled {
        return Err("文件传输总开关已关闭，请先开启后再发送".to_string());
    }

    let (batch_id, records, batch_size_bytes, skipped_folders, skipped_missing) =
        build_records_from_paths(
            &paths,
            &pc_name,
            FileTransferMode::DragPush,
            Vec::new(),
            FileTransferItemStatus::Queued,
        );
    if records.is_empty() {
        if skipped_folders > 0 {
            return Err("首版暂不支持发送文件夹，请选择具体文件".to_string());
        }
        return Err("没有可发送的有效文件".to_string());
    }

    let items: Vec<FileTransferItem> = records.iter().map(|r| r.item.clone()).collect();
    state
        .file_transfer
        .lock()
        .unwrap()
        .push_records(records, ft_cfg.max_history);
    broadcast_file_transfer_state(state);

    Ok(PreparedFileSend {
        batch_id,
        items,
        batch_size_bytes,
        skipped_folders,
        skipped_missing,
    })
}

pub fn dispatch_batch(
    state: &Arc<AppState>,
    batch_id: &str,
    target_device_keys: Vec<String>,
) -> Result<Vec<FileTransferItem>, String> {
    let items = state
        .file_transfer
        .lock()
        .unwrap()
        .set_batch_targets_and_pending(batch_id, target_device_keys.clone());
    if items.is_empty() {
        return Err("找不到对应的待发文件批次".to_string());
    }
    let batch_size_bytes = items.first().map(|i| i.batch_size_bytes).unwrap_or(0);
    let payload = serde_json::json!({
        "batchId": batch_id,
        "mode": "drag_push",
        "items": items,
        "batchSizeBytes": batch_size_bytes,
    });
    if target_device_keys.is_empty() {
        state.broadcast_event("files.offer", payload);
    } else {
        for key in &target_device_keys {
            state.send_to_device(key, "files.offer", payload.clone());
        }
    }
    broadcast_file_transfer_state(state);
    Ok(items)
}

pub fn flush_queued_batches_for_device(state: &AppState, device_key: &str) {
    let batches = state
        .file_transfer
        .lock()
        .unwrap()
        .promote_queued_batches_for_device(device_key);
    if batches.is_empty() {
        return;
    }
    for (batch_id, batch_size_bytes, items) in batches {
        state.send_to_device(
            device_key,
            "files.offer",
            serde_json::json!({
                "batchId": batch_id,
                "mode": "drag_push",
                "items": items,
                "batchSizeBytes": batch_size_bytes,
            }),
        );
    }
    broadcast_file_transfer_state(state);
}

pub struct ActiveTransferGuard {
    state: Arc<AppState>,
    transfer_id: String,
    active: bool,
    cleanup_part_path: Option<PathBuf>,
    last_emit: Instant,
    win_start: Instant,
    win_bytes: u64,
    speed_bps: u64,
}

impl ActiveTransferGuard {
    pub fn start(
        state: Arc<AppState>,
        mut progress: FileTransferProgress,
        cleanup_part_path: Option<PathBuf>,
    ) -> Self {
        if progress.transfer_id.is_empty() {
            progress.transfer_id = Uuid::new_v4().to_string();
        }
        let transfer_id = progress.transfer_id.clone();
        let snap = state
            .file_transfer
            .lock()
            .unwrap()
            .begin_active_transfer(progress);
        state.emit_file_transfer_progress(snap);
        let now = Instant::now();
        Self {
            state,
            transfer_id,
            active: true,
            cleanup_part_path,
            last_emit: now,
            win_start: now,
            win_bytes: 0,
            speed_bps: 0,
        }
    }

    pub fn transfer_id(&self) -> &str {
        &self.transfer_id
    }

    pub fn record_bytes(&mut self, delta: u64, absolute_bytes: u64) {
        if !self.active {
            return;
        }
        self.win_bytes = self.win_bytes.saturating_add(delta);
        let now = Instant::now();
        if now.duration_since(self.last_emit).as_millis() >= 100 {
            let win_ms = now.duration_since(self.win_start).as_millis() as u64;
            if win_ms >= 350 {
                self.speed_bps = self.win_bytes.saturating_mul(1000) / win_ms;
                self.win_bytes = 0;
                self.win_start = now;
            } else if self.speed_bps == 0 && win_ms >= 100 {
                self.speed_bps = self.win_bytes.saturating_mul(1000) / win_ms;
            }
            self.last_emit = now;
            if let Some(snap) = self.state.file_transfer.lock().unwrap().update_active_transfer(
                &self.transfer_id,
                absolute_bytes,
                self.speed_bps,
            ) {
                self.state.emit_file_transfer_progress(snap);
            }
        }
    }

    pub fn disarm_cleanup(&mut self) {
        self.cleanup_part_path = None;
    }

    pub fn mark_finished_without_emit(&mut self) {
        self.active = false;
    }

    pub fn finish(&mut self) {
        if !self.active {
            return;
        }
        self.active = false;
        if let Some(snap) = self
            .state
            .file_transfer
            .lock()
            .unwrap()
            .finish_active_transfer(&self.transfer_id)
        {
            self.state.emit_file_transfer_progress(snap);
        }
    }
}

impl Drop for ActiveTransferGuard {
    fn drop(&mut self) {
        if self.active {
            self.finish();
        }
        if let Some(part) = self.cleanup_part_path.take() {
            let _ = fs::remove_file(part);
        }
    }
}

pub fn record_received_upload(
    state: &AppState,
    item_id: String,
    active_transfer_id: Option<&str>,
    batch_id: String,
    batch_count: usize,
    batch_index: usize,
    saved_path: PathBuf,
    file_name: String,
    size_bytes: u64,
    mime_type: String,
    sha256: String,
    source_device_key: String,
    source_device_name: String,
) -> FileTransferItem {
    let max_history = state.config.read().unwrap().file_transfer.max_history;
    let now = Utc::now().timestamp_millis();
    let item = FileTransferItem {
        id: if item_id.trim().is_empty() {
            Uuid::new_v4().to_string()
        } else {
            item_id
        },
        batch_id,
        direction: FileTransferDirection::PhoneToPc,
        mode: FileTransferMode::PhoneUpload,
        file_name,
        size_bytes,
        mime_type: if mime_type.trim().is_empty() {
            guess_mime_type(&saved_path)
        } else {
            mime_type
        },
        sha256: Some(sha256),
        has_thumbnail: false,
        target_device_keys: vec![PC_SOURCE_DEVICE_KEY.to_string()],
        source_device_key,
        source_device_name,
        created_at: now,
        expires_at: 0,
        status: FileTransferItemStatus::Completed,
        batch_size_bytes: size_bytes,
        batch_count: batch_count.max(1),
        batch_index,
        error: None,
    };
    let rec = FileTransferRecord {
        item: item.clone(),
        local_path: Some(saved_path.to_string_lossy().to_string()),
        source_mtime_ms: None,
        completed_by: vec![PC_SOURCE_DEVICE_KEY.to_string()],
    };
    let progress_snap = {
        let mut store = state.file_transfer.lock().unwrap();
        store.push_records(vec![rec], max_history);
        active_transfer_id.and_then(|tid| store.finish_active_transfer(tid))
    };
    if let Some(snap) = progress_snap {
        state.emit_file_transfer_progress(snap);
    }
    broadcast_file_transfer_state(state);
    state.emit_ui_event("file-received");
    item
}

pub fn validate_downloadable_item(
    state: &AppState,
    id: &str,
    device_key: &str,
) -> Result<(FileTransferRecord, PathBuf, String), (StatusCode, String)> {
    let rec = {
        let mut store = state.file_transfer.lock().unwrap();
        store.get_record(id)
    }
    .ok_or_else(|| (StatusCode::NOT_FOUND, "文件待收记录不存在或已清理".to_string()))?;

    if rec.item.direction != FileTransferDirection::PcToPhone {
        return Err((StatusCode::BAD_REQUEST, "该记录不支持下载".to_string()));
    }
    if !rec.item.target_device_keys.is_empty()
        && !rec.item.target_device_keys.iter().any(|k| k == device_key)
    {
        return Err((StatusCode::FORBIDDEN, "当前设备无权接收该文件".to_string()));
    }
    if rec.item.status == FileTransferItemStatus::Expired {
        return Err((
            StatusCode::GONE,
            rec.item
                .error
                .unwrap_or_else(|| "文件待收记录已过期".to_string()),
        ));
    }

    let Some(path_str) = rec.local_path.as_deref() else {
        state
            .file_transfer
            .lock()
            .unwrap()
            .mark_item_expired(id, "找不到原文件路径");
        return Err((StatusCode::GONE, "找不到原文件路径".to_string()));
    };
    let path = PathBuf::from(path_str);
    let Ok(meta) = fs::metadata(&path) else {
        state
            .file_transfer
            .lock()
            .unwrap()
            .mark_item_expired(id, "原文件已被移动或删除");
        broadcast_file_transfer_state(state);
        return Err((StatusCode::GONE, "原文件已被移动或删除".to_string()));
    };
    if !meta.is_file() {
        state
            .file_transfer
            .lock()
            .unwrap()
            .mark_item_expired(id, "原路径已不是有效文件");
        broadcast_file_transfer_state(state);
        return Err((StatusCode::GONE, "原路径已不是有效文件".to_string()));
    }

    let current_size = meta.len();
    let current_mtime = file_mtime_ms(&meta);
    if current_size != rec.item.size_bytes
        || (rec.source_mtime_ms.is_some() && current_mtime != rec.source_mtime_ms)
    {
        state
            .file_transfer
            .lock()
            .unwrap()
            .mark_item_expired(id, "原文件在复制/发起后已被修改，请重新发送");
        broadcast_file_transfer_state(state);
        return Err((
            StatusCode::GONE,
            "原文件在复制/发起后已被修改，请重新发送".to_string(),
        ));
    }

    let etag = format!(
        "\"{}-{}-{}\"",
        rec.item.id,
        current_size,
        current_mtime.unwrap_or(0)
    );
    Ok((rec, path, etag))
}

pub fn build_state_payload(state: &AppState, device_key: Option<&str>) -> FileTransferState {
    let cfg = state.config.read().unwrap().file_transfer.clone();
    let (items, active_transfers) = {
        let mut store = state.file_transfer.lock().unwrap();
        let items = store.snapshot_items(device_key);
        let active = if device_key.is_none() {
            store.snapshot_active_transfers()
        } else {
            Vec::new()
        };
        (items, active)
    };
    let effective = effective_download_dir(&cfg).to_string_lossy().to_string();
    FileTransferState {
        config: cfg,
        items,
        send_to_installed: is_sendto_installed(),
        effective_download_dir: effective,
        active_transfers,
    }
}

pub fn broadcast_file_transfer_state(state: &AppState) {
    let keys = state.online_device_keys();
    for key in keys {
        let payload = build_state_payload(state, Some(&key));
        state.send_to_device(
            &key,
            "files.state",
            serde_json::to_value(&payload).unwrap_or_default(),
        );
    }
    state.emit_ui_event("file-transfer-updated");
}

/// Normalize a path for Windows Shell APIs (`ILCreateFromPathW`, `ShellExecuteExW`, `explorer.exe`).
///
/// Converts forward slashes to backslashes, resolves relative / `.` / `..` segments, and strips
/// extended-length verbatim prefixes (`\\?\C:\...` -> `C:\...`, `\\?\UNC\host\share` -> `\\host\share`)
/// which Win32 Shell APIs reject or fall back to opening Documents on.
pub fn normalize_windows_shell_path(path: &Path) -> PathBuf {
    fn strip_verbatim(raw: &str) -> String {
        let slashed = raw.replace('/', "\\");
        if let Some(rest) = slashed.strip_prefix(r"\\?\UNC\") {
            format!(r"\\{rest}")
        } else if let Some(rest) = slashed.strip_prefix(r"\\?\") {
            rest.to_string()
        } else {
            slashed
        }
    }

    let stripped = strip_verbatim(&path.to_string_lossy());
    if stripped.is_empty() {
        return PathBuf::new();
    }
    let candidate = PathBuf::from(&stripped);
    match std::path::absolute(&candidate) {
        Ok(abs) => PathBuf::from(strip_verbatim(&abs.to_string_lossy())),
        Err(_) => candidate,
    }
}

#[cfg(any(target_os = "windows", test))]
fn explorer_select_raw_arg(path: &Path) -> Option<String> {
    let text = path.to_string_lossy();
    // explorer.exe parses commas as switch delimiters and rejects embedded quotes.
    if text.is_empty() || text.contains('"') || text.contains(',') {
        return None;
    }
    Some(format!("/select,\"{text}\""))
}

pub fn local_path_for_item(state: &AppState, id: &str) -> Result<PathBuf, String> {
    let rec = state
        .file_transfer
        .lock()
        .unwrap()
        .get_record(id)
        .ok_or_else(|| "找不到该文件传输记录".to_string())?;
    let p = rec
        .local_path
        .ok_or_else(|| "该记录没有本地文件路径".to_string())?;
    let path = normalize_windows_shell_path(&PathBuf::from(p));
    if !path.exists() {
        return Err("文件已被移动或删除".to_string());
    }
    Ok(path)
}

pub fn reveal_path_in_explorer(path: &Path) -> Result<(), String> {
    #[cfg(target_os = "windows")]
    {
        win_ft::reveal_path_in_explorer(path)
    }
    #[cfg(not(target_os = "windows"))]
    {
        let _ = path;
        Err("仅支持 Windows 平台".to_string())
    }
}

pub fn get_or_generate_thumbnail_png(state: &AppState, id: &str, device_key: &str) -> Result<Vec<u8>, (StatusCode, String)> {
    if let Some(cached) = state.file_transfer.lock().unwrap().get_cached_thumb(id) {
        return Ok(cached);
    }
    let (rec, path, _) = validate_downloadable_item(state, id, device_key)?;
    if !rec.item.has_thumbnail {
        return Err((StatusCode::NOT_FOUND, "该文件不支持缩略图预览".to_string()));
    }
    let bytes = generate_shell_thumbnail_png(&path, 256)
        .map_err(|e| (StatusCode::NOT_FOUND, e))?;
    state
        .file_transfer
        .lock()
        .unwrap()
        .put_cached_thumb(id.to_string(), bytes.clone());
    Ok(bytes)
}

// ============================================================================
// Windows SendTo Shortcut & Shell Thumbnail Generator (Zero Extra Crates)
// ============================================================================

#[cfg(target_os = "windows")]
mod win_ft {
    use super::*;
    use crate::clipboard::encode_rgba_to_png;
    use std::os::windows::process::CommandExt;
    use windows::core::{w, Interface, HSTRING, PCWSTR};
    use windows::Win32::Foundation::SIZE;
    use windows::Win32::Graphics::Gdi::{
        CreateCompatibleDC, DeleteDC, DeleteObject, GetDIBits, GetObjectW, BITMAP, BITMAPINFO,
        BITMAPINFOHEADER, BI_RGB, DIB_RGB_COLORS, HBITMAP, HGDIOBJ,
    };
    use windows::Win32::System::Com::{
        CoCreateInstance, CoInitializeEx, CoUninitialize, IPersistFile, CLSCTX_INPROC_SERVER,
        COINIT_APARTMENTTHREADED,
    };
    use windows::Win32::UI::Shell::Common::ITEMIDLIST;
    use windows::Win32::UI::Shell::{
        ILCreateFromPathW, ILFindLastID, ILFree, IShellItemImageFactory, IShellLinkW,
        SHCreateItemFromParsingName, SHOpenFolderAndSelectItems, ShellExecuteExW, ShellLink,
        SHELLEXECUTEINFOW, SIIGBF_RESIZETOFIT, SIIGBF_THUMBNAILONLY,
    };
    use windows::Win32::UI::WindowsAndMessaging::SW_SHOWNORMAL;

    struct ComGuard(bool);
    impl ComGuard {
        fn init() -> Self {
            unsafe {
                let hr = CoInitializeEx(None, COINIT_APARTMENTTHREADED);
                Self(hr.is_ok())
            }
        }
    }
    impl Drop for ComGuard {
        fn drop(&mut self) {
            if self.0 {
                unsafe {
                    CoUninitialize();
                }
            }
        }
    }

    pub(super) struct OwnedPidl(*mut ITEMIDLIST);

    impl OwnedPidl {
        pub(super) fn from_path(path: &Path) -> Option<Self> {
            let wide = HSTRING::from(path);
            let raw = unsafe { ILCreateFromPathW(PCWSTR(wide.as_ptr())) };
            if raw.is_null() {
                None
            } else {
                Some(Self(raw))
            }
        }

        pub(super) fn as_const_ptr(&self) -> *const ITEMIDLIST {
            self.0 as *const ITEMIDLIST
        }

        pub(super) fn last_id_ptr(&self) -> *const ITEMIDLIST {
            unsafe { ILFindLastID(self.0 as *const ITEMIDLIST) as *const ITEMIDLIST }
        }
    }

    impl Drop for OwnedPidl {
        fn drop(&mut self) {
            if !self.0.is_null() {
                unsafe {
                    ILFree(Some(self.0 as *const ITEMIDLIST));
                }
            }
        }
    }

    fn shell_open_directory(dir: &Path) -> Result<(), String> {
        let dir_wide = HSTRING::from(dir);
        let mut info = SHELLEXECUTEINFOW {
            cbSize: std::mem::size_of::<SHELLEXECUTEINFOW>() as u32,
            nShow: SW_SHOWNORMAL.0,
            lpVerb: w!("open"),
            lpFile: PCWSTR(dir_wide.as_ptr()),
            ..Default::default()
        };
        let ok = unsafe { ShellExecuteExW(&mut info) };
        if ok.is_ok() {
            return Ok(());
        }
        let text = dir.to_string_lossy();
        if !text.contains('"') {
            std::process::Command::new("explorer.exe")
                .raw_arg(format!("\"{text}\""))
                .spawn()
                .map_err(|e| format!("打开文件夹失败: {e}"))?;
            return Ok(());
        }
        Err(format!("打开文件夹失败: {}", ok.unwrap_err()))
    }

    fn shell_select_file(file: &Path) -> Result<(), String> {
        let _com = ComGuard::init();
        if let Some(file_pidl) = OwnedPidl::from_path(file) {
            let select_res = if let Some(parent_pidl) =
                file.parent().and_then(OwnedPidl::from_path)
            {
                let child = file_pidl.last_id_ptr();
                unsafe {
                    SHOpenFolderAndSelectItems(parent_pidl.as_const_ptr(), Some(&[child]), 0)
                }
            } else {
                unsafe { SHOpenFolderAndSelectItems(file_pidl.as_const_ptr(), None, 0) }
            };
            if select_res.is_ok() {
                return Ok(());
            }
        }

        // Fallback 1: properly quoted `/select,"<path>"` (never quoting `/select,` itself)
        // when the path has no commas or quotes that explorer.exe would split on.
        if let Some(raw_arg) = explorer_select_raw_arg(file) {
            if std::process::Command::new("explorer.exe")
                .raw_arg(raw_arg)
                .spawn()
                .is_ok()
            {
                return Ok(());
            }
        }

        // Fallback 2: open the containing folder directly via ShellExecuteExW.
        if let Some(parent) = file.parent() {
            if parent.exists() {
                return shell_open_directory(parent);
            }
        }
        Err("打开资源管理器失败".to_string())
    }

    pub fn reveal_path_in_explorer(path: &Path) -> Result<(), String> {
        let normalized = normalize_windows_shell_path(path);
        if !normalized.exists() {
            return Err("文件或目录已被移动或删除".to_string());
        }
        let is_file = normalized.is_file();
        // Run Shell COM API on a dedicated STA thread so it never collides with MTA/WebView threads.
        std::thread::spawn(move || {
            if is_file {
                shell_select_file(&normalized)
            } else {
                let _com = ComGuard::init();
                shell_open_directory(&normalized)
            }
        })
        .join()
        .map_err(|_| "打开资源管理器线程异常退出".to_string())?
    }

    pub fn sendto_shortcut_path() -> Option<PathBuf> {
        dirs::config_dir().map(|d| {
            d.join("Microsoft")
                .join("Windows")
                .join("SendTo")
                .join("Muse Helm.lnk")
        })
    }

    pub fn is_sendto_installed() -> bool {
        sendto_shortcut_path().map(|p| p.is_file()).unwrap_or(false)
    }

    pub fn set_sendto_installed(install: bool) -> Result<bool, String> {
        let lnk_path = sendto_shortcut_path()
            .ok_or_else(|| "无法定位 Windows SendTo 目录".to_string())?;
        if !install {
            if lnk_path.exists() {
                fs::remove_file(&lnk_path).map_err(|e| format!("移除发送到快捷方式失败: {e}"))?;
            }
            return Ok(false);
        }

        let exe_path = std::env::current_exe()
            .map_err(|e| format!("获取当前程序路径失败: {e}"))?;
        let exe_dir = exe_path
            .parent()
            .map(|p| p.to_path_buf())
            .unwrap_or_else(|| PathBuf::from("."));
        if let Some(parent) = lnk_path.parent() {
            fs::create_dir_all(parent).map_err(|e| format!("创建 SendTo 目录失败: {e}"))?;
        }

        let _com = ComGuard::init();
        unsafe {
            let link: IShellLinkW = CoCreateInstance(&ShellLink, None, CLSCTX_INPROC_SERVER)
                .map_err(|e| format!("创建快捷方式对象失败: {e}"))?;
            let exe_h = HSTRING::from(exe_path.as_os_str());
            let dir_h = HSTRING::from(exe_dir.as_os_str());
            let args_h = HSTRING::from("--send-file");
            let desc_h = HSTRING::from("发送文件到手机 (Muse Helm)");
            link.SetPath(PCWSTR(exe_h.as_ptr()))
                .map_err(|e| format!("设置目标路径失败: {e}"))?;
            let _ = link.SetArguments(PCWSTR(args_h.as_ptr()));
            let _ = link.SetWorkingDirectory(PCWSTR(dir_h.as_ptr()));
            let _ = link.SetDescription(PCWSTR(desc_h.as_ptr()));
            let persist: IPersistFile = link
                .cast()
                .map_err(|e| format!("获取 IPersistFile 失败: {e}"))?;
            let lnk_h = HSTRING::from(lnk_path.as_os_str());
            persist
                .Save(PCWSTR(lnk_h.as_ptr()), true)
                .map_err(|e| format!("保存发送到快捷方式失败: {e}"))?;
        }
        Ok(true)
    }

    pub fn generate_shell_thumbnail_png(path: &Path, max_size: i32) -> Result<Vec<u8>, String> {
        let _com = ComGuard::init();
        let path_h = HSTRING::from(path.as_os_str());
        unsafe {
            let factory: IShellItemImageFactory =
                SHCreateItemFromParsingName(PCWSTR(path_h.as_ptr()), None)
                    .map_err(|e| format!("读取缩略图接口失败: {e}"))?;
            let hbmp: HBITMAP = factory
                .GetImage(
                    SIZE {
                        cx: max_size,
                        cy: max_size,
                    },
                    SIIGBF_THUMBNAILONLY | SIIGBF_RESIZETOFIT,
                )
                .map_err(|e| format!("生成缩略图失败: {e}"))?;

            let res = hbitmap_to_png(hbmp);
            let _ = DeleteObject(HGDIOBJ(hbmp.0));
            res
        }
    }

    unsafe fn hbitmap_to_png(hbmp: HBITMAP) -> Result<Vec<u8>, String> {
        let mut bm = BITMAP::default();
        let ret = GetObjectW(
            HGDIOBJ(hbmp.0),
            std::mem::size_of::<BITMAP>() as i32,
            Some((&mut bm as *mut BITMAP).cast()),
        );
        if ret == 0 || bm.bmWidth <= 0 || bm.bmHeight <= 0 {
            return Err("无效的缩略图位图".to_string());
        }
        let width = bm.bmWidth as u32;
        let height = bm.bmHeight as u32;

        let mut bi = BITMAPINFO {
            bmiHeader: BITMAPINFOHEADER {
                biSize: std::mem::size_of::<BITMAPINFOHEADER>() as u32,
                biWidth: width as i32,
                biHeight: -(height as i32), // top-down DIB
                biPlanes: 1,
                biBitCount: 32,
                biCompression: BI_RGB.0,
                ..Default::default()
            },
            ..Default::default()
        };

        let mut bgra = vec![0u8; (width as usize) * (height as usize) * 4];
        let hdc = CreateCompatibleDC(None);
        if hdc.is_invalid() {
            return Err("创建兼容 DC 失败".to_string());
        }
        let scanlines = GetDIBits(
            hdc,
            hbmp,
            0,
            height,
            Some(bgra.as_mut_ptr().cast()),
            &mut bi,
            DIB_RGB_COLORS,
        );
        let _ = DeleteDC(hdc);
        if scanlines == 0 {
            return Err("提取缩略图像素失败".to_string());
        }

        let mut any_nonzero_alpha = false;
        let mut rgba = Vec::with_capacity(bgra.len());
        for px in bgra.chunks_exact(4) {
            if px[3] != 0 {
                any_nonzero_alpha = true;
            }
            rgba.extend_from_slice(&[px[2], px[1], px[0], px[3]]);
        }
        if !any_nonzero_alpha {
            for px in rgba.chunks_exact_mut(4) {
                px[3] = 255;
            }
        }
        encode_rgba_to_png(width, height, &rgba)
    }
}

#[cfg(target_os = "windows")]
pub fn is_sendto_installed() -> bool {
    win_ft::is_sendto_installed()
}

#[cfg(not(target_os = "windows"))]
pub fn is_sendto_installed() -> bool {
    false
}

#[cfg(target_os = "windows")]
pub fn set_sendto_installed(install: bool) -> Result<bool, String> {
    win_ft::set_sendto_installed(install)
}

#[cfg(not(target_os = "windows"))]
pub fn set_sendto_installed(_install: bool) -> Result<bool, String> {
    Err("仅支持 Windows 平台".to_string())
}

#[cfg(target_os = "windows")]
pub fn generate_shell_thumbnail_png(path: &Path, max_size: i32) -> Result<Vec<u8>, String> {
    win_ft::generate_shell_thumbnail_png(path, max_size)
}

#[cfg(not(target_os = "windows"))]
pub fn generate_shell_thumbnail_png(_path: &Path, _max_size: i32) -> Result<Vec<u8>, String> {
    Err("仅支持 Windows 平台".to_string())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn sanitizes_filenames_and_guards_windows_reserved_names() {
        assert_eq!(sanitize_file_name("../../etc/passwd"), "passwd");
        assert_eq!(sanitize_file_name(r"C:\foo\bar\bad:name*?.txt "), "bad_name__.txt");
        assert_eq!(sanitize_file_name("CON.txt"), "_CON.txt");
        assert_eq!(sanitize_file_name("nul"), "_nul");
        assert_eq!(sanitize_file_name(".."), "received_file");
        assert_eq!(sanitize_file_name("report.pdf... "), "report.pdf");
    }

    #[test]
    fn generates_unique_destination_names_with_suffix() {
        let dir = std::env::temp_dir().join(format!("muse_ft_uniq_{}", Uuid::new_v4().simple()));
        fs::create_dir_all(&dir).unwrap();

        let p0 = unique_dest_path(&dir, "demo.txt");
        assert_eq!(p0.file_name().unwrap(), "demo.txt");
        fs::write(&p0, b"a").unwrap();

        let p1 = unique_dest_path(&dir, "demo.txt");
        assert_eq!(p1.file_name().unwrap(), "demo (1).txt");
        fs::write(&p1, b"b").unwrap();

        let p2 = unique_dest_path(&dir, "demo.txt");
        assert_eq!(p2.file_name().unwrap(), "demo (2).txt");

        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn parses_http_byte_ranges_accurately() {
        assert_eq!(parse_http_range("bytes=0-9", 100), Ok(Some((0, 9))));
        assert_eq!(parse_http_range("bytes=50-", 100), Ok(Some((50, 99))));
        assert_eq!(parse_http_range("bytes=50-500", 100), Ok(Some((50, 99))));
        assert_eq!(parse_http_range("bytes=-10", 100), Ok(Some((90, 99))));
        assert_eq!(parse_http_range("bytes=100-", 100), Err(()));
        assert_eq!(parse_http_range("bytes=20-10", 100), Err(()));
        assert_eq!(parse_http_range("bytes=0-1,2-3", 100), Err(()));
        assert_eq!(parse_http_range("items=0-5", 100), Ok(None));
    }

    #[test]
    fn expires_stale_offers_and_skips_folders() {
        let dir = std::env::temp_dir().join(format!("muse_ft_batch_{}", Uuid::new_v4().simple()));
        let sub = dir.join("folder");
        fs::create_dir_all(&sub).unwrap();
        let file = dir.join("hello.txt");
        fs::write(&file, b"12345").unwrap();

        let (_, recs, total, skipped_folders, skipped_missing) = build_records_from_paths(
            &[file, sub, dir.join("missing.bin")],
            "PC",
            FileTransferMode::CopyOffer,
            Vec::new(),
            FileTransferItemStatus::Pending,
        );
        assert_eq!(recs.len(), 1);
        assert_eq!(total, 5);
        assert_eq!(skipped_folders, 1);
        assert_eq!(skipped_missing, 1);

        let mut store = FileTransferStore {
            records: VecDeque::from(recs),
            thumb_cache: HashMap::new(),
            thumb_order: VecDeque::new(),
            active_transfers: HashMap::new(),
        };
        store.records[0].item.expires_at = Utc::now().timestamp_millis() - 1;
        assert!(store.prune_expired_in_place());
        assert_eq!(store.records[0].item.status, FileTransferItemStatus::Expired);

        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn normalizes_windows_shell_paths_and_quotes_explorer_fallback_safely() {
        assert_eq!(
            normalize_windows_shell_path(Path::new(r"\\?\C:\Users\Heng\Downloads\Muse_Helm\photo (1).jpg")),
            PathBuf::from(r"C:\Users\Heng\Downloads\Muse_Helm\photo (1).jpg")
        );
        assert_eq!(
            normalize_windows_shell_path(Path::new("C:/Users/Heng/Downloads/Muse_Helm/测试 文件,a=b.pdf")),
            PathBuf::from(r"C:\Users\Heng\Downloads\Muse_Helm\测试 文件,a=b.pdf")
        );
        assert_eq!(
            normalize_windows_shell_path(Path::new(r"\\?\UNC\nas\share\my folder\doc (2).txt")),
            PathBuf::from(r"\\nas\share\my folder\doc (2).txt")
        );

        assert_eq!(
            explorer_select_raw_arg(Path::new(r"C:\Users\Heng\Downloads\Muse_Helm\photo (1).jpg")),
            Some(r#"/select,"C:\Users\Heng\Downloads\Muse_Helm\photo (1).jpg""#.to_string())
        );
        assert_eq!(
            explorer_select_raw_arg(Path::new(r"C:\Users\Heng\Downloads\Muse_Helm\a,b.jpg")),
            None
        );
    }

    #[cfg(target_os = "windows")]
    #[test]
    fn resolves_shell_pidl_for_filenames_with_spaces_commas_and_unicode() {
        let dir = std::env::temp_dir().join(format!(
            "muse ft shell {} (test)",
            Uuid::new_v4().simple()
        ));
        fs::create_dir_all(&dir).unwrap();
        let tricky_file = dir.join("手机 照片 (1),a=b&c#1.txt");
        fs::write(&tricky_file, b"hello").unwrap();

        let normalized = normalize_windows_shell_path(&tricky_file);
        assert!(normalized.is_file());
        assert!(!normalized.to_string_lossy().starts_with(r"\\?\"));

        let file_pidl = win_ft::OwnedPidl::from_path(&normalized);
        let parent_pidl = normalized.parent().and_then(win_ft::OwnedPidl::from_path);
        assert!(file_pidl.is_some(), "ILCreateFromPathW should parse spaces/commas/unicode");
        assert!(parent_pidl.is_some(), "ILCreateFromPathW should parse parent dir with spaces");
        assert!(!file_pidl.unwrap().last_id_ptr().is_null());

        let _ = fs::remove_dir_all(&dir);
    }
}
