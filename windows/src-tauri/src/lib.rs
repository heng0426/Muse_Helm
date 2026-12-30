mod android_update;
mod app_update;
mod asr;
mod audio;
mod clipboard;
mod config;
mod discovery;
mod file_transfer;
mod input;
mod layout;
mod media;
mod proxy;
mod server;
mod state;
mod watcher;

use crate::clipboard::{ClipboardEntry, ClipboardSyncState, PC_SOURCE_DEVICE_KEY};
use crate::config::{
    config_root_dir, load_config, normalize_remote_url, save_config, AppConfig, AsrConfig,
    ClipboardConfig, FileTransferConfig, PairedDevicePublic, ProxyConfig, ProxyMode, APP_VERSION,
};
use crate::file_transfer::{FileTransferState, PreparedFileSend};
use crate::discovery::{build_network_endpoints, enable_adb_reverse, AdbTunnelResult, NetworkEndpoints};
use crate::input::{RunningAppInfo, SwitchableWindowInfo};
use crate::layout::{
    default_device_layout_template, default_pages, ensure_valid_active_page_id, validate_pages,
    DeviceLayoutProfile, DeviceLayoutSummary, DeviceLayoutTemplate, MacroGroup, WorkspacePage,
    DEFAULT_TEMPLATE_KEY,
};
use crate::state::{
    AppState, HudStats, MediaState, ModelInstallProgress, NotifyPayload, PairRequestStatus,
    PendingPairRequestPublic, VolumeState,
};
use chrono::Utc;
use serde::Serialize;
use std::sync::Arc;
use tauri::menu::{Menu, MenuItem};
use tauri::tray::{MouseButton, MouseButtonState, TrayIconBuilder, TrayIconEvent};
use tauri::{AppHandle, Emitter, Manager, State, WindowEvent};
use tauri_plugin_autostart::ManagerExt;
use uuid::Uuid;

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct DashboardPayload {
    config: AppConfig,
    endpoints: NetworkEndpoints,
    devices: Vec<PairedDevicePublic>,
    pending_pair_requests: Vec<PendingPairRequestPublic>,
    device_layout_summaries: Vec<DeviceLayoutSummary>,
    volume: VolumeState,
    media: MediaState,
    hud: HudStats,
    clipboard: ClipboardSyncState,
    file_transfer: FileTransferState,
    local_model_ready: bool,
    model_progress: ModelInstallProgress,
    self_elevated: bool,
    system_proxy: Option<String>,
    config_dir: String,
    app_version: String,
    android_update: Option<crate::android_update::AndroidUpdateManifest>,
}

#[tauri::command]
fn get_dashboard_state(state: State<'_, Arc<AppState>>) -> DashboardPayload {
    let cfg = state.config.read().unwrap().clone();
    let local_model_ready = asr::is_local_sensevoice_ready(&cfg.asr.model_dir);
    DashboardPayload {
        endpoints: build_network_endpoints(&state),
        devices: state.public_devices(),
        pending_pair_requests: state.public_pending_pair_requests(),
        device_layout_summaries: state.available_device_layout_summaries(None),
        volume: state.volume.read().unwrap().clone(),
        media: state.media.read().unwrap().clone(),
        hud: state.hud.read().unwrap().clone(),
        clipboard: state.clipboard_sync_state(),
        file_transfer: state.file_transfer_state_for_device(None),
        model_progress: state.model_progress.read().unwrap().clone(),
        self_elevated: input::is_self_elevated(),
        system_proxy: proxy::detect_system_proxy(),
        config_dir: config_root_dir().to_string_lossy().to_string(),
        app_version: APP_VERSION.to_string(),
        android_update: android_update::resolve_android_update().map(|(m, _)| m),
        local_model_ready,
        config: cfg,
    }
}

#[tauri::command]
fn scan_system_proxy() -> Option<String> {
    proxy::detect_system_proxy()
}

#[tauri::command]
fn rotate_pair_code(state: State<'_, Arc<AppState>>) -> NetworkEndpoints {
    state.rotate_pairing();
    build_network_endpoints(&state)
}

#[tauri::command]
fn respond_pair_request(
    state: State<'_, Arc<AppState>>,
    request_id: String,
    approve: bool,
) -> Result<Vec<PendingPairRequestPublic>, String> {
    state.prune_expired_pair_requests();
    let target = {
        let map = state.pending_pair_requests.lock().unwrap();
        map.get(&request_id).and_then(|r| {
            if r.status == PairRequestStatus::Pending {
                Some((
                    r.client_key.clone(),
                    r.device_name.clone(),
                    r.platform.clone(),
                    r.peer_ip.clone(),
                ))
            } else {
                None
            }
        })
    };

    let Some((client_key, device_name, platform, peer_ip)) = target else {
        state.emit_ui_event("pair-request-updated");
        return Ok(state.public_pending_pair_requests());
    };

    if approve {
        let creds = server::issue_device_credentials(&state, &client_key, &device_name, platform);
        let mut map = state.pending_pair_requests.lock().unwrap();
        if let Some(rec) = map.get_mut(&request_id) {
            if rec.status == PairRequestStatus::Pending {
                rec.credentials = Some(creds);
                rec.status = PairRequestStatus::Approved;
                let _ = rec.notify_tx.send(PairRequestStatus::Approved);
            }
        }
    } else {
        let cooldown_until = Utc::now() + chrono::Duration::seconds(15);
        {
            let mut cooldowns = state.pair_reject_cooldowns.lock().unwrap();
            if !client_key.trim().is_empty() {
                cooldowns.insert(client_key, cooldown_until);
            }
            if !peer_ip.trim().is_empty() {
                cooldowns.insert(peer_ip, cooldown_until);
            }
        }
        let mut map = state.pending_pair_requests.lock().unwrap();
        if let Some(rec) = map.get_mut(&request_id) {
            if rec.status == PairRequestStatus::Pending {
                rec.status = PairRequestStatus::Rejected;
                let _ = rec.notify_tx.send(PairRequestStatus::Rejected);
            }
        }
    }

    state.emit_ui_event("pair-request-updated");
    Ok(state.public_pending_pair_requests())
}

#[tauri::command]
fn revoke_device(
    state: State<'_, Arc<AppState>>,
    device_id: String,
) -> Result<Vec<PairedDevicePublic>, String> {
    let removed_key = {
        let mut cfg = state.config.write().unwrap();
        let key = cfg
            .paired_devices
            .iter()
            .find(|d| d.id == device_id)
            .map(|d| d.effective_key());
        cfg.paired_devices.retain(|d| d.id != device_id);
        if let Some(ref k) = key {
            clipboard::remove_device_from_routes(&mut cfg, k);
        }
        save_config(&cfg)?;
        key
    };
    state.online_devices.write().unwrap().remove(&device_id);
    if let Some(k) = removed_key {
        state.replace_stale_connections(&k, "");
    }
    clipboard::broadcast_clipboard_state(&state);
    Ok(state.public_devices())
}

#[tauri::command]
fn rename_paired_device(
    state: State<'_, Arc<AppState>>,
    device_id: String,
    custom_name: Option<String>,
) -> Result<Vec<PairedDevicePublic>, String> {
    let (updated_key, display_name) = {
        let mut cfg = state.config.write().unwrap();
        let dev = cfg
            .paired_devices
            .iter_mut()
            .find(|d| d.id == device_id)
            .ok_or_else(|| "找不到该配对设备".to_string())?;
        let cleaned = custom_name
            .map(|s| s.trim().to_string())
            .filter(|s| !s.is_empty());
        dev.custom_name = cleaned;
        let display = dev.effective_display_name();
        dev.name = display.clone();
        let key = dev.effective_key();
        if let Some(prof) = cfg.device_layouts.get_mut(&key) {
            prof.device_name = display.clone();
        }
        save_config(&cfg)?;
        (key, display)
    };
    {
        let mut clients = state.console_clients.write().unwrap();
        for c in clients.values_mut() {
            if c.device_key == updated_key {
                c.device_name = display_name.clone();
            }
        }
    }
    state.emit_ui_event("devices-updated");
    state.emit_ui_event("layout-updated");
    clipboard::broadcast_clipboard_state(&state);
    Ok(state.public_devices())
}

#[tauri::command]
fn get_layout_templates() -> Vec<WorkspacePage> {
    default_pages()
}

#[tauri::command]
fn save_device_layout(
    state: State<'_, Arc<AppState>>,
    device_key: String,
    pages: Vec<WorkspacePage>,
    active_page_id: String,
    auto_switch_pages: bool,
    push_to_device: bool,
    follow_preview_page_id: Option<String>,
) -> Result<u64, String> {
    validate_pages(&pages)?;
    let valid_active = ensure_valid_active_page_id(&pages, &active_page_id);
    let rev = {
        let mut cfg = state.config.write().unwrap();
        let mut next = cfg.clone();
        let next_rev = if device_key == DEFAULT_TEMPLATE_KEY {
            next.default_device_layout = DeviceLayoutTemplate {
                auto_switch_pages,
                active_page_id: valid_active,
                pages,
            };
            0
        } else {
            let fallback_name = next
                .paired_devices
                .iter()
                .find(|d| {
                    d.client_key == device_key || format!("dev-{}", d.id) == device_key
                })
                .map(|d| d.name.clone())
                .unwrap_or_else(|| "未命名设备".to_string());
            let prev_rev = next
                .device_layouts
                .get(&device_key)
                .map(|p| p.layout_revision)
                .unwrap_or(0);
            let existing_name = next
                .device_layouts
                .get(&device_key)
                .map(|p| p.device_name.clone())
                .filter(|s| !s.trim().is_empty())
                .unwrap_or(fallback_name);
            let existing_screen = next
                .device_layouts
                .get(&device_key)
                .and_then(|p| p.screen.clone());
            let new_rev = prev_rev.saturating_add(1);
            next.device_layouts.insert(
                device_key.clone(),
                DeviceLayoutProfile {
                    device_key: device_key.clone(),
                    device_name: existing_name,
                    screen: existing_screen,
                    layout_revision: new_rev,
                    auto_switch_pages,
                    active_page_id: valid_active,
                    pages,
                    updated_at: Utc::now().to_rfc3339(),
                },
            );
            new_rev
        };
        save_config(&next)?;
        *cfg = next;
        next_rev
    };

    if push_to_device && device_key != DEFAULT_TEMPLATE_KEY {
        state.notify_device_layout_updated(
            &device_key,
            "desktop_edit",
            follow_preview_page_id.as_deref(),
        );
    } else {
        state.emit_ui_event("layout-updated");
    }
    Ok(rev)
}

#[tauri::command]
fn save_macro_groups(
    state: State<'_, Arc<AppState>>,
    macro_groups: Vec<MacroGroup>,
    push_to_devices: bool,
) -> Result<(), String> {
    {
        let mut cfg = state.config.write().unwrap();
        let mut next = cfg.clone();
        next.macro_groups = macro_groups;
        save_config(&next)?;
        *cfg = next;
    }
    if push_to_devices {
        state.notify_all_devices_layout_updated("desktop_edit");
    } else {
        state.emit_ui_event("layout-updated");
    }
    Ok(())
}

#[tauri::command]
fn clone_device_layout(
    state: State<'_, Arc<AppState>>,
    source_device_key: String,
    target_device_key: String,
    push_to_device: bool,
) -> Result<(), String> {
    {
        let mut cfg = state.config.write().unwrap();
        let target_name = cfg
            .paired_devices
            .iter()
            .find(|d| {
                d.client_key == target_device_key
                    || format!("dev-{}", d.id) == target_device_key
            })
            .map(|d| d.name.clone())
            .unwrap_or_default();
        let mut next = cfg.clone();
        server::apply_clone_device_layout(
            &mut next,
            &source_device_key,
            &target_device_key,
            &target_name,
            None,
        )?;
        save_config(&next)?;
        *cfg = next;
    }
    if push_to_device && target_device_key != DEFAULT_TEMPLATE_KEY {
        state.notify_device_layout_updated(&target_device_key, "cloned", None);
    } else {
        state.emit_ui_event("layout-updated");
    }
    Ok(())
}

#[tauri::command]
fn reset_device_layout(
    state: State<'_, Arc<AppState>>,
    target_device_key: String,
    push_to_device: bool,
) -> Result<(), String> {
    let factory = default_device_layout_template();
    {
        let mut cfg = state.config.write().unwrap();
        let mut next = cfg.clone();
        if target_device_key == DEFAULT_TEMPLATE_KEY {
            next.default_device_layout = factory;
        } else {
            let prev = next.device_layouts.get(&target_device_key).cloned();
            let fallback_name = next
                .paired_devices
                .iter()
                .find(|d| {
                    d.client_key == target_device_key
                        || format!("dev-{}", d.id) == target_device_key
                })
                .map(|d| d.name.clone())
                .unwrap_or_else(|| "未命名设备".to_string());
            next.device_layouts.insert(
                target_device_key.clone(),
                DeviceLayoutProfile {
                    device_key: target_device_key.clone(),
                    device_name: prev
                        .as_ref()
                        .map(|p| p.device_name.clone())
                        .unwrap_or(fallback_name),
                    screen: prev.as_ref().and_then(|p| p.screen.clone()),
                    layout_revision: prev
                        .as_ref()
                        .map(|p| p.layout_revision)
                        .unwrap_or(0)
                        .saturating_add(1),
                    auto_switch_pages: factory.auto_switch_pages,
                    active_page_id: factory.active_page_id,
                    pages: factory.pages,
                    updated_at: Utc::now().to_rfc3339(),
                },
            );
        }
        save_config(&next)?;
        *cfg = next;
    }
    if push_to_device && target_device_key != DEFAULT_TEMPLATE_KEY {
        state.notify_device_layout_updated(&target_device_key, "desktop_edit", None);
    } else {
        state.emit_ui_event("layout-updated");
    }
    Ok(())
}

#[tauri::command]
fn delete_device_layout(
    state: State<'_, Arc<AppState>>,
    device_key: String,
) -> Result<(), String> {
    if device_key == DEFAULT_TEMPLATE_KEY {
        return Err("不能删除新设备默认模板".to_string());
    }
    {
        let mut cfg = state.config.write().unwrap();
        cfg.device_layouts.remove(&device_key);
        save_config(&cfg)?;
    }
    state.emit_ui_event("layout-updated");
    Ok(())
}

#[tauri::command]
fn list_running_apps() -> Vec<RunningAppInfo> {
    input::list_running_apps()
}

#[tauri::command]
fn list_switchable_windows() -> Vec<SwitchableWindowInfo> {
    input::list_switchable_windows()
}

#[tauri::command]
async fn record_hotkey_once() -> Result<Option<String>, String> {
    tauri::async_runtime::spawn_blocking(input::record_hotkey_once)
        .await
        .map_err(|e| format!("录制快捷键任务失败: {e}"))?
}

#[tauri::command]
fn cancel_hotkey_recording() {
    input::cancel_hotkey_recording();
}

#[tauri::command]
fn save_asr_config(state: State<'_, Arc<AppState>>, asr_cfg: AsrConfig) -> Result<bool, String> {
    let ready = asr::is_local_sensevoice_ready(&asr_cfg.model_dir);
    {
        let mut cfg = state.config.write().unwrap();
        cfg.asr = asr_cfg;
        save_config(&cfg)?;
    }
    state.notify_all_devices_snapshot();
    Ok(ready)
}

#[tauri::command]
fn save_clipboard_config(
    state: State<'_, Arc<AppState>>,
    mut clipboard_cfg: ClipboardConfig,
) -> Result<ClipboardSyncState, String> {
    clipboard_cfg.max_image_mb = clipboard_cfg.max_image_mb.clamp(1, 25);
    clipboard_cfg.max_history = clipboard_cfg.max_history.clamp(5, 100);
    let max_history = clipboard_cfg.max_history;
    {
        let mut cfg = state.config.write().unwrap();
        // Preserve authoritative server-side routing table when UI updates toggle fields.
        let kept_routes = cfg.clipboard.routes.clone();
        clipboard_cfg.routes = kept_routes;
        cfg.clipboard = clipboard_cfg;
        clipboard::ensure_clipboard_routes(&mut cfg);
        save_config(&cfg)?;
    }
    state.clipboard.lock().unwrap().trim_to(max_history);
    clipboard::broadcast_clipboard_state(&state);
    Ok(state.clipboard_sync_state())
}

#[tauri::command]
fn clipboard_set_route(
    state: State<'_, Arc<AppState>>,
    peer_key: String,
    push_to: Option<bool>,
    accept_from: Option<bool>,
) -> Result<ClipboardSyncState, String> {
    {
        let mut cfg = state.config.write().unwrap();
        clipboard::set_node_route(&mut cfg, PC_SOURCE_DEVICE_KEY, &peer_key, push_to, accept_from)?;
        save_config(&cfg)?;
    }
    clipboard::broadcast_clipboard_state(&state);
    Ok(state.clipboard_sync_state())
}

#[tauri::command]
async fn clipboard_push_current(state: State<'_, Arc<AppState>>) -> Result<ClipboardEntry, String> {
    let st = Arc::clone(&state);
    tauri::async_runtime::spawn_blocking(move || clipboard::push_current_pc_clipboard(&st))
        .await
        .map_err(|e| format!("读取剪贴板任务失败: {e}"))?
}

#[tauri::command]
async fn clipboard_apply_entry(
    state: State<'_, Arc<AppState>>,
    id: String,
) -> Result<ClipboardEntry, String> {
    let pc_name = state.config.read().unwrap().server_name.clone();
    let st = Arc::clone(&state);
    tauri::async_runtime::spawn_blocking(move || {
        clipboard::reapply_entry(&st, &id, PC_SOURCE_DEVICE_KEY, &pc_name)
    })
    .await
    .map_err(|e| format!("写入剪贴板任务失败: {e}"))?
}

#[tauri::command]
fn clipboard_delete_entry(state: State<'_, Arc<AppState>>, id: String) -> Result<(), String> {
    if state
        .clipboard
        .lock()
        .unwrap()
        .delete_entry_for_viewer(&id, PC_SOURCE_DEVICE_KEY)
    {
        clipboard::broadcast_clipboard_state(&state);
    }
    Ok(())
}

#[tauri::command]
fn clipboard_clear_history(state: State<'_, Arc<AppState>>) -> Result<(), String> {
    if state
        .clipboard
        .lock()
        .unwrap()
        .clear_for_viewer(PC_SOURCE_DEVICE_KEY)
    {
        clipboard::broadcast_clipboard_state(&state);
    }
    Ok(())
}

#[tauri::command]
async fn clipboard_get_image_data_url(
    state: State<'_, Arc<AppState>>,
    id: String,
) -> Result<String, String> {
    let entry = {
        let store = state.clipboard.lock().unwrap();
        store
            .get(&id)
            .ok_or_else(|| "找不到该剪贴板图片条目".to_string())?
    };
    if !clipboard::entry_visible_to(&entry, PC_SOURCE_DEVICE_KEY) {
        return Err("无权查看该剪贴板图片".to_string());
    }
    tauri::async_runtime::spawn_blocking(move || clipboard::load_entry_data_url(&entry))
        .await
        .map_err(|e| format!("读取图片预览失败: {e}"))?
}

#[tauri::command]
fn save_file_transfer_config(
    state: State<'_, Arc<AppState>>,
    mut file_transfer_cfg: FileTransferConfig,
) -> Result<FileTransferState, String> {
    file_transfer_cfg.auto_receive_max_mb = file_transfer_cfg.auto_receive_max_mb.clamp(1, 4096);
    file_transfer_cfg.max_history = file_transfer_cfg.max_history.clamp(5, 100);
    file_transfer_cfg.download_dir = file_transfer_cfg.download_dir.trim().to_string();
    let max_history = file_transfer_cfg.max_history;
    {
        let mut cfg = state.config.write().unwrap();
        cfg.file_transfer = file_transfer_cfg;
        save_config(&cfg)?;
    }
    state.file_transfer.lock().unwrap().trim_to(max_history);
    file_transfer::broadcast_file_transfer_state(&state);
    Ok(state.file_transfer_state_for_device(None))
}

#[tauri::command]
fn file_transfer_prepare_send(
    state: State<'_, Arc<AppState>>,
    paths: Vec<String>,
) -> Result<PreparedFileSend, String> {
    let path_bufs: Vec<std::path::PathBuf> = paths.into_iter().map(std::path::PathBuf::from).collect();
    file_transfer::prepare_drag_send(&state, path_bufs)
}

#[tauri::command]
fn file_transfer_dispatch_batch(
    state: State<'_, Arc<AppState>>,
    batch_id: String,
    target_device_keys: Vec<String>,
) -> Result<(), String> {
    file_transfer::dispatch_batch(&state, &batch_id, target_device_keys)?;
    Ok(())
}

#[tauri::command]
fn file_transfer_take_pending_send(state: State<'_, Arc<AppState>>) -> Option<PreparedFileSend> {
    state.pending_send_batch.lock().unwrap().take()
}

#[tauri::command]
async fn file_transfer_choose_files(app: AppHandle) -> Result<Vec<String>, String> {
    use tauri_plugin_dialog::DialogExt;
    let (tx, rx) = tokio::sync::oneshot::channel();
    app.dialog().file().pick_files(move |files| {
        let list = files
            .unwrap_or_default()
            .into_iter()
            .filter_map(|fp| fp.into_path().ok())
            .map(|p| p.to_string_lossy().to_string())
            .collect::<Vec<_>>();
        let _ = tx.send(list);
    });
    rx.await.map_err(|_| "文件选择已取消".to_string())
}

#[tauri::command]
async fn file_transfer_choose_download_dir(app: AppHandle) -> Result<Option<String>, String> {
    use tauri_plugin_dialog::DialogExt;
    let (tx, rx) = tokio::sync::oneshot::channel();
    app.dialog().file().pick_folder(move |folder| {
        let selected = folder
            .and_then(|fp| fp.into_path().ok())
            .map(|p| p.to_string_lossy().to_string());
        let _ = tx.send(selected);
    });
    rx.await.map_err(|_| "目录选择已取消".to_string())
}

#[tauri::command]
fn file_transfer_open_item(
    app: AppHandle,
    state: State<'_, Arc<AppState>>,
    id: String,
) -> Result<(), String> {
    use tauri_plugin_opener::OpenerExt;
    let path = file_transfer::local_path_for_item(&state, &id)?;
    app.opener()
        .open_path(path.to_string_lossy().to_string(), None::<&str>)
        .map_err(|e| format!("打开文件失败: {e}"))
}

#[tauri::command]
async fn file_transfer_reveal_item(
    state: State<'_, Arc<AppState>>,
    id: String,
) -> Result<(), String> {
    let path = file_transfer::local_path_for_item(&state, &id)?;
    tauri::async_runtime::spawn_blocking(move || file_transfer::reveal_path_in_explorer(&path))
        .await
        .map_err(|e| format!("打开资源管理器失败: {e}"))?
}

#[tauri::command]
async fn file_transfer_open_download_dir(state: State<'_, Arc<AppState>>) -> Result<(), String> {
    let cfg = state.config.read().unwrap().file_transfer.clone();
    let dir = file_transfer::effective_download_dir(&cfg);
    let _ = std::fs::create_dir_all(&dir);
    tauri::async_runtime::spawn_blocking(move || file_transfer::reveal_path_in_explorer(&dir))
        .await
        .map_err(|e| format!("打开接收目录失败: {e}"))?
}

#[tauri::command]
fn file_transfer_delete_item(state: State<'_, Arc<AppState>>, id: String) -> Result<(), String> {
    if state.file_transfer.lock().unwrap().delete_item(&id) {
        file_transfer::broadcast_file_transfer_state(&state);
    }
    Ok(())
}

#[tauri::command]
fn file_transfer_clear_history(state: State<'_, Arc<AppState>>) -> Result<(), String> {
    state.file_transfer.lock().unwrap().clear();
    file_transfer::broadcast_file_transfer_state(&state);
    Ok(())
}

#[tauri::command]
fn file_transfer_toggle_sendto(state: State<'_, Arc<AppState>>, install: bool) -> Result<bool, String> {
    let installed = file_transfer::set_sendto_installed(install)?;
    file_transfer::broadcast_file_transfer_state(&state);
    Ok(installed)
}

fn parse_send_file_args(args: &[String]) -> Vec<std::path::PathBuf> {
    let Some(idx) = args.iter().position(|a| a == "--send-file") else {
        return Vec::new();
    };
    args[idx + 1..]
        .iter()
        .filter(|s| !s.trim().is_empty() && !s.starts_with("--"))
        .map(std::path::PathBuf::from)
        .collect()
}

fn handle_send_file_cli_paths(app: &AppHandle, paths: Vec<std::path::PathBuf>) {
    if paths.is_empty() {
        return;
    }
    let state = app.state::<Arc<AppState>>();
    match file_transfer::prepare_drag_send(&state, paths) {
        Ok(prepared) => {
            let online_keys = state.online_device_keys();
            if online_keys.len() == 1 {
                let _ = file_transfer::dispatch_batch(&state, &prepared.batch_id, online_keys);
                let _ = app.emit("send-files-dispatched", &prepared);
            } else {
                *state.pending_send_batch.lock().unwrap() = Some(prepared);
                let _ = app.emit("send-files-requested", ());
            }
        }
        Err(msg) => {
            let _ = app.emit("send-files-error", msg);
        }
    }
}

#[tauri::command]
fn save_ui_style(
    state: State<'_, Arc<AppState>>,
    ui_style: String,
) -> Result<String, String> {
    let normalized = if ui_style == "glass" {
        "glass".to_string()
    } else {
        "heroui".to_string()
    };
    {
        let mut cfg = state.config.write().unwrap();
        cfg.ui_style = normalized.clone();
        save_config(&cfg)?;
    }
    Ok(normalized)
}

#[tauri::command]
fn save_general_settings(
    app: AppHandle,
    state: State<'_, Arc<AppState>>,
    server_name: String,
    port: u16,
    theme: String,
    ui_style: Option<String>,
    autostart: bool,
    minimize_to_tray: bool,
    allow_lan_webhook: bool,
    adb_path: String,
    auto_usb_tunnel: Option<bool>,
    remote_url: String,
    block_remote_pairing: bool,
    proxy: ProxyConfig,
) -> Result<(), String> {
    let safe_port = port.max(1024);
    let normalized_remote_url = normalize_remote_url(&remote_url, safe_port)?;
    let normalized_proxy = match proxy.mode {
        ProxyMode::Custom => ProxyConfig {
            mode: ProxyMode::Custom,
            url: proxy::validate_proxy_url(&proxy.url)?,
        },
        ProxyMode::System => ProxyConfig {
            mode: ProxyMode::System,
            url: proxy.url.trim().to_string(),
        },
        ProxyMode::Direct => ProxyConfig {
            mode: ProxyMode::Direct,
            url: proxy.url.trim().to_string(),
        },
    };
    let server_name_changed = {
        let mut cfg = state.config.write().unwrap();
        let next_name = if server_name.trim().is_empty() {
            cfg.server_name.clone()
        } else {
            server_name.trim().to_string()
        };
        let name_changed = next_name != cfg.server_name;
        cfg.server_name = next_name;
        cfg.port = safe_port;
        cfg.theme = theme;
        if let Some(style) = ui_style {
            cfg.ui_style = if style == "glass" {
                "glass".to_string()
            } else {
                "heroui".to_string()
            };
        }
        cfg.autostart = autostart;
        cfg.minimize_to_tray = minimize_to_tray;
        cfg.allow_lan_webhook = allow_lan_webhook;
        cfg.adb_path = adb_path.trim().to_string();
        if let Some(auto_usb) = auto_usb_tunnel {
            cfg.auto_usb_tunnel = auto_usb;
        }
        cfg.remote_url = normalized_remote_url;
        cfg.block_remote_pairing = block_remote_pairing;
        cfg.proxy = normalized_proxy;
        save_config(&cfg)?;
        name_changed
    };
    if server_name_changed {
        clipboard::broadcast_clipboard_state(&state);
        state.notify_all_devices_snapshot();
        state.emit_ui_event("devices-updated");
        state.emit_ui_event("layout-updated");
    }

    let autolaunch = app.autolaunch();
    if autostart {
        let _ = autolaunch.enable();
    } else {
        let _ = autolaunch.disable();
    }
    Ok(())
}

#[tauri::command]
fn trigger_adb_tunnel(state: State<'_, Arc<AppState>>) -> AdbTunnelResult {
    let (adb_path, port) = {
        let cfg = state.config.read().unwrap();
        (cfg.adb_path.clone(), cfg.port)
    };
    let res = enable_adb_reverse(&adb_path, port);
    if res.ok {
        let hint = discovery::network_endpoints_hint_payload(&state, true);
        state.broadcast_event("network.hint", hint);
    }
    res
}

#[tauri::command]
async fn start_local_model_install(state: State<'_, Arc<AppState>>) -> Result<(), String> {
    asr::spawn_local_model_install(Arc::clone(&state))
}

#[tauri::command]
fn test_notify_phone(
    state: State<'_, Arc<AppState>>,
    title: String,
    body: String,
) -> Result<(), String> {
    let payload = NotifyPayload {
        id: Uuid::new_v4().to_string(),
        title: if title.trim().is_empty() {
            "Muse Helm 测试提醒".to_string()
        } else {
            title
        },
        body: if body.trim().is_empty() {
            "电脑端任务已完成，欢迎回来验收！".to_string()
        } else {
            body
        },
        level: "success".to_string(),
        vibrate: true,
        wake_screen: true,
        timestamp: Utc::now().timestamp_millis(),
    };
    state.broadcast_event(
        "notify.push",
        serde_json::to_value(&payload).unwrap_or_default(),
    );
    Ok(())
}

#[tauri::command]
fn desktop_media_control(
    state: State<'_, Arc<AppState>>,
    source_id: Option<String>,
    action: String,
    value: Option<f64>,
) -> Result<(), String> {
    media::dispatch_media_control(&state, source_id, &action, value)?;
    let st = Arc::clone(&state);
    tauri::async_runtime::spawn(async move {
        for delay_ms in [180u64, 550u64] {
            tokio::time::sleep(std::time::Duration::from_millis(delay_ms)).await;
            let st_inner = Arc::clone(&st);
            let _ = tokio::task::spawn_blocking(move || {
                media::refresh_and_broadcast_media(&st_inner);
            })
            .await;
        }
    });
    Ok(())
}

#[tauri::command]
fn desktop_media_select(
    state: State<'_, Arc<AppState>>,
    source_id: String,
) -> Result<(), String> {
    let mut med = state.media.write().unwrap();
    if med.sources.iter().any(|s| s.id == source_id) {
        med.active_source_id = Some(source_id);
        med.locked = true;
    }
    let cloned = med.clone();
    drop(med);
    state.broadcast_event("media.updated", serde_json::json!({ "media": cloned }));
    Ok(())
}

#[tauri::command]
fn desktop_set_master_volume(
    state: State<'_, Arc<AppState>>,
    volume: f32,
) -> Result<VolumeState, String> {
    let vol = audio::set_master_volume(volume)?;
    *state.volume.write().unwrap() = vol.clone();
    state.broadcast_event("volume.updated", serde_json::json!({ "volume": vol }));
    Ok(vol)
}

#[tauri::command]
fn desktop_set_app_volume(
    state: State<'_, Arc<AppState>>,
    pid: u32,
    volume: Option<f32>,
    muted: Option<bool>,
) -> Result<VolumeState, String> {
    let vol = audio::set_app_audio(pid, volume, muted)?;
    *state.volume.write().unwrap() = vol.clone();
    state.broadcast_event("volume.updated", serde_json::json!({ "volume": vol }));
    Ok(vol)
}

#[tauri::command]
fn desktop_relaunch_admin(app: AppHandle) -> Result<(), String> {
    input::relaunch_as_admin()?;
    app.exit(0);
    Ok(())
}

#[tauri::command]
fn get_app_update_state(state: State<'_, Arc<AppState>>) -> app_update::AppUpdateStatus {
    state.app_update.snapshot()
}

#[tauri::command]
fn consume_post_update_notice(state: State<'_, Arc<AppState>>) -> Option<String> {
    let notice = state.app_update.consume_post_update_notice();
    if notice.is_some() {
        state.emit_app_update_status();
    }
    notice
}

#[tauri::command]
async fn check_app_update(state: State<'_, Arc<AppState>>) -> Result<app_update::AppUpdateStatus, String> {
    Ok(app_update::check_for_updates(Arc::clone(&state), true).await)
}

#[tauri::command]
fn start_app_update_download(state: State<'_, Arc<AppState>>) -> Result<(), String> {
    app_update::spawn_windows_update_download(Arc::clone(&state))
}

#[tauri::command]
fn cancel_app_update(state: State<'_, Arc<AppState>>) -> app_update::AppUpdateStatus {
    app_update::cancel_active_update(&state)
}

#[tauri::command]
fn apply_app_update(app: AppHandle, state: State<'_, Arc<AppState>>) -> Result<(), String> {
    let minimized = app
        .get_webview_window("main")
        .and_then(|w| w.is_visible().ok())
        .map(|visible| !visible)
        .unwrap_or(false);
    app_update::apply_staged_windows_update(&state, minimized)?;
    app.exit(0);
    Ok(())
}

#[tauri::command]
fn skip_app_update_version(
    state: State<'_, Arc<AppState>>,
    version: String,
) -> Result<app_update::AppUpdateStatus, String> {
    app_update::skip_update_version(&state, version)
}

#[tauri::command]
async fn sync_android_ota_package(state: State<'_, Arc<AppState>>) -> Result<(), String> {
    app_update::trigger_manual_android_ota_sync(Arc::clone(&state)).await
}

#[tauri::command]
fn export_staged_windows_update(state: State<'_, Arc<AppState>>) -> Result<String, String> {
    app_update::export_staged_windows_update_to_downloads(&state)
}

#[tauri::command]
fn save_update_settings(
    state: State<'_, Arc<AppState>>,
    auto_check: bool,
    auto_sync_android_ota: bool,
) -> Result<(), String> {
    let mut cfg = state.config.write().unwrap();
    cfg.update.auto_check = auto_check;
    cfg.update.auto_sync_android_ota = auto_sync_android_ota;
    save_config(&cfg)?;
    Ok(())
}

fn show_main_window(app: &AppHandle) {
    if let Some(win) = app.get_webview_window("main") {
        let _ = win.unminimize();
        let _ = win.show();
        let _ = win.set_focus();
    }
}

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    let post_update_notice = app_update::handle_startup_update_args();
    let cfg = load_config();
    let app_state = AppState::new_with_update_notice(cfg, post_update_notice);

    let state_for_setup = Arc::clone(&app_state);
    let start_args: Vec<String> = std::env::args().collect();
    let start_minimized = start_args.iter().any(|a| a == "--minimized");
    let startup_send_files = parse_send_file_args(&start_args);

    tauri::Builder::default()
        .plugin(tauri_plugin_single_instance::init(|app, args, _cwd| {
            let send_paths = parse_send_file_args(&args);
            show_main_window(app);
            if !send_paths.is_empty() {
                handle_send_file_cli_paths(app, send_paths);
            }
        }))
        .plugin(tauri_plugin_notification::init())
        .plugin(tauri_plugin_autostart::init(
            tauri_plugin_autostart::MacosLauncher::LaunchAgent,
            Some(vec!["--minimized"]),
        ))
        .plugin(tauri_plugin_dialog::init())
        .plugin(tauri_plugin_opener::init())
        .manage(app_state)
        .setup(move |app| {
            let app_handle_for_events = app.handle().clone();
            let mut rx_for_ui = state_for_setup.ui_event_tx.subscribe();
            tauri::async_runtime::spawn(async move {
                while let Ok(evt_name) = rx_for_ui.recv().await {
                    let _ = app_handle_for_events.emit(&evt_name, ());
                    if evt_name == "pair-request-incoming" {
                        show_main_window(&app_handle_for_events);
                        let _ = app_handle_for_events.emit("pair-request-updated", ());
                        use tauri_plugin_notification::NotificationExt;
                        let _ = app_handle_for_events
                            .notification()
                            .builder()
                            .title("Muse Helm 新设备连接请求")
                            .body("有手机请求连接此电脑，请确认核对码并选择允许或拒绝。")
                            .show();
                    } else if evt_name == "file-received" {
                        use tauri_plugin_notification::NotificationExt;
                        let _ = app_handle_for_events
                            .notification()
                            .builder()
                            .title("Muse Helm 收到手机文件")
                            .body("文件已保存至默认接收目录，打开「剪贴板·文件」即可查看。")
                            .show();
                    }
                }
            });

            let app_handle_for_progress = app.handle().clone();
            let mut rx_for_progress = state_for_setup.file_progress_tx.subscribe();
            tauri::async_runtime::spawn(async move {
                while let Ok(snapshot) = rx_for_progress.recv().await {
                    let _ = app_handle_for_progress.emit("file-transfer-progress", &snapshot);
                }
            });

            let app_handle_for_update = app.handle().clone();
            let mut rx_for_update = state_for_setup.update_status_tx.subscribe();
            tauri::async_runtime::spawn(async move {
                while let Ok(status) = rx_for_update.recv().await {
                    let _ = app_handle_for_update.emit("app-update-state", &status);
                }
            });

            // Silent background update check after startup (respects 6h cooldown & toggle)
            tauri::async_runtime::spawn({
                let st = Arc::clone(&state_for_setup);
                async move {
                    tokio::time::sleep(std::time::Duration::from_secs(8)).await;
                    let should_check = {
                        let cfg = st.config.read().unwrap();
                        let now_ms = Utc::now().timestamp_millis();
                        cfg.update.auto_check
                            && now_ms.saturating_sub(cfg.update.last_checked_at)
                                >= app_update::AUTO_CHECK_INTERVAL_MS
                    };
                    if should_check {
                        let _ = app_update::check_for_updates(st, false).await;
                    }
                }
            });

            tauri::async_runtime::spawn({
                let st = Arc::clone(&state_for_setup);
                async move {
                    server::start_http_ws_server(Arc::clone(&st));
                    discovery::start_discovery_services(Arc::clone(&st));
                    clipboard::start_clipboard_listener(Arc::clone(&st));
                    watcher::start_background_watchers(st);
                }
            });

            let show_i = MenuItem::with_id(app, "show", "打开 Muse Helm", true, None::<&str>)?;
            let quit_i = MenuItem::with_id(app, "quit", "彻底退出", true, None::<&str>)?;
            let menu = Menu::with_items(app, &[&show_i, &quit_i])?;

            let mut tray_builder = TrayIconBuilder::new()
                .menu(&menu)
                .tooltip("Muse Helm 无线 Vibe Coding 控制台")
                .on_menu_event(|app, event| match event.id.as_ref() {
                    "show" => show_main_window(app),
                    "quit" => app.exit(0),
                    _ => {}
                })
                .on_tray_icon_event(|tray, event| {
                    if let TrayIconEvent::Click {
                        button: MouseButton::Left,
                        button_state: MouseButtonState::Up,
                        ..
                    } = event
                    {
                        show_main_window(tray.app_handle());
                    }
                });

            if let Some(icon) = app.default_window_icon() {
                tray_builder = tray_builder.icon(icon.clone());
            }
            let _ = tray_builder.build(app)?;

            if !start_minimized || !startup_send_files.is_empty() {
                show_main_window(app.handle());
            }
            if !startup_send_files.is_empty() {
                handle_send_file_cli_paths(app.handle(), startup_send_files);
            }
            Ok(())
        })
        .on_window_event(|window, event| {
            if let WindowEvent::CloseRequested { api, .. } = event {
                let minimize = window
                    .state::<Arc<AppState>>()
                    .config
                    .read()
                    .map(|c| c.minimize_to_tray)
                    .unwrap_or(true);
                if minimize {
                    api.prevent_close();
                    let _ = window.hide();
                }
            }
        })
        .invoke_handler(tauri::generate_handler![
            get_dashboard_state,
            scan_system_proxy,
            rotate_pair_code,
            respond_pair_request,
            revoke_device,
            rename_paired_device,
            get_layout_templates,
            save_device_layout,
            save_macro_groups,
            clone_device_layout,
            reset_device_layout,
            delete_device_layout,
            list_running_apps,
            list_switchable_windows,
            record_hotkey_once,
            cancel_hotkey_recording,
            save_asr_config,
            save_clipboard_config,
            clipboard_set_route,
            clipboard_push_current,
            clipboard_apply_entry,
            clipboard_delete_entry,
            clipboard_clear_history,
            clipboard_get_image_data_url,
            save_file_transfer_config,
            file_transfer_prepare_send,
            file_transfer_dispatch_batch,
            file_transfer_take_pending_send,
            file_transfer_choose_files,
            file_transfer_choose_download_dir,
            file_transfer_open_item,
            file_transfer_reveal_item,
            file_transfer_open_download_dir,
            file_transfer_delete_item,
            file_transfer_clear_history,
            file_transfer_toggle_sendto,
            save_general_settings,
            save_ui_style,
            trigger_adb_tunnel,
            start_local_model_install,
            test_notify_phone,
            desktop_media_control,
            desktop_media_select,
            desktop_set_master_volume,
            desktop_set_app_volume,
            desktop_relaunch_admin,
            get_app_update_state,
            consume_post_update_notice,
            check_app_update,
            start_app_update_download,
            cancel_app_update,
            apply_app_update,
            skip_app_update_version,
            sync_android_ota_package,
            export_staged_windows_update,
            save_update_settings,
        ])
        .run(tauri::generate_context!())
        .expect("error while running Muse_Helm");
}
