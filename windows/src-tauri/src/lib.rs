mod android_update;
mod asr;
mod audio;
mod config;
mod discovery;
mod input;
mod media;
mod proxy;
mod server;
mod state;
mod watcher;

use crate::config::{
    config_root_dir, load_config, save_config, AppConfig, AsrConfig, PairedDevicePublic,
    ProxyConfig, ProxyMode, SceneProfile, APP_VERSION,
};
use crate::discovery::{build_network_endpoints, enable_adb_reverse, AdbTunnelResult, NetworkEndpoints};
use crate::input::RunningAppInfo;
use crate::state::{AppState, HudStats, MediaState, ModelInstallProgress, NotifyPayload, VolumeState};
use chrono::{Duration, Utc};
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
    volume: VolumeState,
    media: MediaState,
    hud: HudStats,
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
        volume: state.volume.read().unwrap().clone(),
        media: state.media.read().unwrap().clone(),
        hud: state.hud.read().unwrap().clone(),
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
fn revoke_device(state: State<'_, Arc<AppState>>, device_id: String) -> Result<Vec<PairedDevicePublic>, String> {
    {
        let mut cfg = state.config.write().unwrap();
        cfg.paired_devices.retain(|d| d.id != device_id);
        save_config(&cfg)?;
    }
    state.online_devices.write().unwrap().remove(&device_id);
    Ok(state.public_devices())
}

#[tauri::command]
fn save_profiles(
    state: State<'_, Arc<AppState>>,
    profiles: Vec<SceneProfile>,
    active_profile_id: String,
    auto_switch_profiles: Option<bool>,
) -> Result<(), String> {
    let (final_active, final_auto, active_changed) = {
        let mut cfg = state.config.write().unwrap();
        let mut next = cfg.clone();
        let changed = next.active_profile_id != active_profile_id;
        next.profiles = profiles.clone();
        next.active_profile_id = active_profile_id;
        if let Some(enabled) = auto_switch_profiles {
            next.auto_switch_profiles = enabled;
        }
        save_config(&next)?;
        let res = (
            next.active_profile_id.clone(),
            next.auto_switch_profiles,
            changed,
        );
        *cfg = next;
        res
    };
    if active_changed {
        *state.profile_manual_lock_until.write().unwrap() =
            Some(Utc::now() + Duration::seconds(20));
    }
    {
        let mut hud = state.hud.write().unwrap();
        hud.active_profile_id = final_active.clone();
        hud.auto_switch_profiles = final_auto;
    }
    state.broadcast_event(
        "profiles.updated",
        serde_json::json!({
            "profiles": profiles,
            "activeProfileId": final_active,
            "autoSwitchProfiles": final_auto,
            "reason": "desktop_update",
        }),
    );
    Ok(())
}

#[tauri::command]
fn set_auto_switch_profiles(
    state: State<'_, Arc<AppState>>,
    enabled: bool,
    active_profile_id: Option<String>,
) -> Result<bool, String> {
    let (profiles, active_id) = {
        let mut cfg = state.config.write().unwrap();
        let mut next = cfg.clone();
        next.auto_switch_profiles = enabled;
        if enabled {
            if let Some(pid) = active_profile_id {
                if next.profiles.iter().any(|p| p.id == pid) {
                    next.active_profile_id = pid;
                }
            }
        }
        save_config(&next)?;
        let snap = (next.profiles.clone(), next.active_profile_id.clone());
        *cfg = next;
        snap
    };
    if enabled {
        *state.profile_manual_lock_until.write().unwrap() = None;
    }
    {
        let mut hud = state.hud.write().unwrap();
        hud.auto_switch_profiles = enabled;
        hud.active_profile_id = active_id.clone();
    }
    let hud_snap = state.hud.read().unwrap().clone();
    state.broadcast_event(
        "profiles.updated",
        serde_json::json!({
            "profiles": profiles,
            "activeProfileId": active_id,
            "autoSwitchProfiles": enabled,
            "reason": "auto_switch_toggle",
        }),
    );
    state.broadcast_event("hud.stats", serde_json::json!({ "hud": hud_snap }));
    Ok(enabled)
}

#[tauri::command]
fn list_running_apps() -> Vec<RunningAppInfo> {
    input::list_running_apps()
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
    state.broadcast_event("state.snapshot", state.snapshot_payload());
    Ok(ready)
}

#[tauri::command]
fn save_general_settings(
    app: AppHandle,
    state: State<'_, Arc<AppState>>,
    server_name: String,
    port: u16,
    theme: String,
    autostart: bool,
    minimize_to_tray: bool,
    allow_lan_webhook: bool,
    adb_path: String,
    proxy: ProxyConfig,
) -> Result<(), String> {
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
    {
        let mut cfg = state.config.write().unwrap();
        cfg.server_name = if server_name.trim().is_empty() {
            cfg.server_name.clone()
        } else {
            server_name.trim().to_string()
        };
        cfg.port = port.max(1024);
        cfg.theme = theme;
        cfg.autostart = autostart;
        cfg.minimize_to_tray = minimize_to_tray;
        cfg.allow_lan_webhook = allow_lan_webhook;
        cfg.adb_path = adb_path.trim().to_string();
        cfg.proxy = normalized_proxy;
        save_config(&cfg)?;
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
    enable_adb_reverse(&adb_path, port)
}

#[tauri::command]
async fn start_local_model_install(state: State<'_, Arc<AppState>>) -> Result<(), String> {
    asr::spawn_local_model_install(Arc::clone(&state))
}

#[tauri::command]
fn test_notify_phone(state: State<'_, Arc<AppState>>, title: String, body: String) -> Result<(), String> {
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
fn desktop_media_select(state: State<'_, Arc<AppState>>, source_id: String) -> Result<(), String> {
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
fn desktop_set_master_volume(state: State<'_, Arc<AppState>>, volume: f32) -> Result<VolumeState, String> {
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

fn show_main_window(app: &AppHandle) {
    if let Some(win) = app.get_webview_window("main") {
        let _ = win.unminimize();
        let _ = win.show();
        let _ = win.set_focus();
    }
}

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    let cfg = load_config();
    let app_state = AppState::new(cfg);

    let state_for_setup = Arc::clone(&app_state);
    let start_minimized = std::env::args().any(|a| a == "--minimized");

    tauri::Builder::default()
        .plugin(tauri_plugin_single_instance::init(|app, _args, _cwd| {
            show_main_window(app);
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
            // Start wireless server, LAN discovery, and system watchers inside Tauri runtime
            let app_handle_for_events = app.handle().clone();
            let mut rx_for_ui = state_for_setup.console_tx.subscribe();
            tauri::async_runtime::spawn(async move {
                while let Ok(msg) = rx_for_ui.recv().await {
                    if msg.contains("\"type\":\"profiles.updated\"") {
                        let _ = app_handle_for_events.emit("profiles-updated", ());
                    } else if msg.contains("\"type\":\"media.updated\"") {
                        let _ = app_handle_for_events.emit("media-updated", ());
                    }
                }
            });

            tauri::async_runtime::spawn({
                let st = Arc::clone(&state_for_setup);
                async move {
                    server::start_http_ws_server(Arc::clone(&st));
                    discovery::start_discovery_services(Arc::clone(&st));
                    watcher::start_background_watchers(st);
                }
            });

            // System tray setup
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

            if !start_minimized {
                show_main_window(app.handle());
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
            revoke_device,
            save_profiles,
            set_auto_switch_profiles,
            list_running_apps,
            record_hotkey_once,
            cancel_hotkey_recording,
            save_asr_config,
            save_general_settings,
            trigger_adb_tunnel,
            start_local_model_install,
            test_notify_phone,
            desktop_media_control,
            desktop_media_select,
            desktop_set_master_volume,
            desktop_set_app_volume,
            desktop_relaunch_admin,
        ])
        .run(tauri::generate_context!())
        .expect("error while running Muse_Helm");
}
