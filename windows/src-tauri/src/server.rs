use crate::android_update::{self, AndroidUpdateManifest};
use crate::asr;
use crate::audio;
use crate::config::{
    save_config, CustomButton, DevicePlatform, PairedDevice, APP_VERSION, PROTOCOL_VERSION,
};
use crate::discovery::list_local_ips;
use crate::input;
use crate::media;
use crate::state::{ActiveVoiceSession, AppState, BrowserTabMedia, NotifyPayload};
use axum::body::{Body, Bytes};
use axum::extract::ws::{Message, WebSocket, WebSocketUpgrade};
use axum::extract::{ConnectInfo, Query, State};
use axum::http::header::{
    AUTHORIZATION, CACHE_CONTROL, CONTENT_DISPOSITION, CONTENT_LENGTH, CONTENT_TYPE, COOKIE,
    SET_COOKIE,
};
use axum::http::{HeaderMap, HeaderValue, StatusCode};
use axum::response::{Html, IntoResponse, Json, Response};
use axum::routing::{get, post};
use axum::Router;
use chrono::{Duration, Utc};
use futures_util::stream;
use futures_util::{SinkExt, StreamExt};
use serde::{Deserialize, Serialize};
use std::collections::{HashMap, HashSet};
use std::net::SocketAddr;
use std::path::Path;
use std::sync::Arc;
use std::time::Instant;
use tokio::io::AsyncReadExt;
use tokio::sync::mpsc;
use uuid::Uuid;

const WEB_LITE_HTML: &str = include_str!("../../../web-lite/index.html");
const BINARY_FRAME_PCM_16K: u8 = 0x01;
const BINARY_FRAME_MOUSE_MOVE: u8 = 0x02;
const BINARY_FRAME_MOUSE_SCROLL: u8 = 0x03;
const MAX_PCM_BYTES: usize = 16000 * 2 * 120; // 120 seconds safety cap

fn build_http_router(state: Arc<AppState>) -> Router {
    Router::new()
        .route("/", get(serve_web_lite))
        .route("/api/info", get(api_info))
        .route("/api/auth/verify", get(api_auth_verify))
        .route("/api/pair/exchange", post(api_pair_exchange))
        .route("/api/notify", post(api_notify))
        .route("/api/android/update", get(api_android_update))
        .route("/api/android/apk", get(api_android_apk))
        .route("/ws/console", get(ws_console_upgrade))
        .route("/ws/extension", get(ws_extension_upgrade))
        .with_state(state)
}

pub fn start_http_ws_server(state: Arc<AppState>) {
    let port = state.config.read().unwrap().port;
    tokio::spawn(async move {
        let app = build_http_router(state);

        let addr = SocketAddr::from(([0, 0, 0, 0], port));
        if let Ok(listener) = tokio::net::TcpListener::bind(addr).await {
            let _ = axum::serve(
                listener,
                app.into_make_service_with_connect_info::<SocketAddr>(),
            )
            .await;
        }
    });
}

async fn serve_web_lite() -> Html<&'static str> {
    Html(WEB_LITE_HTML)
}

async fn api_info(State(state): State<Arc<AppState>>) -> Json<serde_json::Value> {
    let (lan_ips, tailscale_ip) = list_local_ips();
    let cfg = state.config.read().unwrap();
    Json(serde_json::json!({
        "name": cfg.server_name,
        "version": APP_VERSION,
        "protocolVersion": PROTOCOL_VERSION,
        "port": cfg.port,
        "ips": lan_ips,
        "tailscaleIp": tailscale_ip,
        "pairingRequired": true,
        "capabilities": [
            "voice.pcm_v1",
            "voice.glossary_v1",
            "cursor.v1",
            "macros.v1",
            "volume.wasapi_v1",
            "media.smtc_v1",
            "media.browser_ext_v1",
            "notify.webhook_v1"
        ]
    }))
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct PairExchangeReq {
    code: String,
    device_name: String,
    platform: DevicePlatform,
    #[serde(default)]
    client_key: String,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct PairExchangeResp {
    device_id: String,
    device_token: String,
    server_name: String,
    protocol_version: u32,
}

fn extract_cookie_token(headers: &HeaderMap) -> Option<String> {
    let raw = headers.get(COOKIE)?.to_str().ok()?;
    for part in raw.split(';') {
        let trimmed = part.trim();
        if let Some(val) = trimmed.strip_prefix("muse_helm_token=") {
            let v = val.trim();
            if !v.is_empty() {
                return Some(v.to_string());
            }
        }
    }
    None
}

fn extract_bearer_token(headers: &HeaderMap) -> Option<String> {
    let raw = headers.get(AUTHORIZATION)?.to_str().ok()?.trim();
    let token = raw.strip_prefix("Bearer ")?.trim();
    if token.is_empty() {
        None
    } else {
        Some(token.to_string())
    }
}

fn is_authorized_device_token(
    headers: &HeaderMap,
    query_token: Option<&str>,
    state: &AppState,
) -> bool {
    let candidate = query_token
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_string)
        .or_else(|| extract_bearer_token(headers))
        .or_else(|| extract_cookie_token(headers));

    let Some(token) = candidate else {
        return false;
    };
    let cfg = state.config.read().unwrap();
    cfg.paired_devices.iter().any(|d| d.token == token)
}

async fn api_android_update(
    headers: HeaderMap,
    Query(q): Query<WsTokenQuery>,
    State(state): State<Arc<AppState>>,
) -> impl IntoResponse {
    if !is_authorized_device_token(&headers, q.token.as_deref(), &state) {
        return (StatusCode::UNAUTHORIZED, "设备未授权或令牌已撤销").into_response();
    }
    let manifest = android_update::resolve_android_update().map(|(m, _)| m);
    Json(serde_json::json!({
        "available": manifest.is_some(),
        "manifest": manifest,
    }))
    .into_response()
}

async fn stream_apk_file_response(manifest: &AndroidUpdateManifest, apk_path: &Path) -> Response {
    let file = match tokio::fs::File::open(apk_path).await {
        Ok(f) => f,
        Err(_) => return (StatusCode::NOT_FOUND, "本地 Android 安装包不可读取").into_response(),
    };
    let chunk_stream = stream::try_unfold(file, |mut f| async move {
        let mut buf = vec![0u8; 64 * 1024];
        let n = f.read(&mut buf).await?;
        if n == 0 {
            Ok::<_, std::io::Error>(None)
        } else {
            buf.truncate(n);
            Ok(Some((Bytes::from(buf), f)))
        }
    });

    let mut resp_headers = HeaderMap::new();
    resp_headers.insert(
        CONTENT_TYPE,
        HeaderValue::from_static("application/vnd.android.package-archive"),
    );
    resp_headers.insert(CACHE_CONTROL, HeaderValue::from_static("no-store"));
    if let Ok(len_hv) = HeaderValue::from_str(&manifest.size_bytes.to_string()) {
        resp_headers.insert(CONTENT_LENGTH, len_hv);
    }
    if let Ok(disp_hv) = HeaderValue::from_str(&format!(
        "attachment; filename=\"{}\"",
        manifest.file_name
    )) {
        resp_headers.insert(CONTENT_DISPOSITION, disp_hv);
    }

    (StatusCode::OK, resp_headers, Body::from_stream(chunk_stream)).into_response()
}

async fn api_android_apk(
    headers: HeaderMap,
    Query(q): Query<WsTokenQuery>,
    State(state): State<Arc<AppState>>,
) -> impl IntoResponse {
    if !is_authorized_device_token(&headers, q.token.as_deref(), &state) {
        return (StatusCode::UNAUTHORIZED, "设备未授权或令牌已撤销").into_response();
    }
    let Some((manifest, apk_path)) = android_update::resolve_android_update() else {
        return (StatusCode::NOT_FOUND, "PC 端未放置可用的 Android 安装包").into_response();
    };
    stream_apk_file_response(&manifest, &apk_path).await
}

fn upsert_paired_device(
    devices: &mut Vec<PairedDevice>,
    client_key: &str,
    device_name: &str,
    platform: DevicePlatform,
    now: &str,
) -> (String, String) {
    let clean_name = if device_name.trim().is_empty() {
        "未命名设备".to_string()
    } else {
        device_name.trim().to_string()
    };
    let clean_key = client_key.trim().to_string();
    let new_token = format!("{}{}", Uuid::new_v4().simple(), Uuid::new_v4().simple());

    // Match existing device by stable client_key first, or fallback to (platform, name)
    let matched_idx = if !clean_key.is_empty() {
        devices
            .iter()
            .position(|d| d.client_key == clean_key)
            .or_else(|| {
                devices
                    .iter()
                    .position(|d| d.platform == platform && d.name == clean_name)
            })
    } else {
        devices
            .iter()
            .position(|d| d.platform == platform && d.name == clean_name)
    };

    let kept_id = if let Some(idx) = matched_idx {
        let entry = &mut devices[idx];
        if !clean_key.is_empty() {
            entry.client_key = clean_key.clone();
        }
        entry.name = clean_name.clone();
        entry.token = new_token.clone();
        entry.last_seen_at = now.to_string();
        entry.id.clone()
    } else {
        let id = Uuid::new_v4().to_string();
        devices.push(PairedDevice {
            id: id.clone(),
            client_key: clean_key.clone(),
            name: clean_name.clone(),
            platform: platform.clone(),
            token: new_token.clone(),
            paired_at: now.to_string(),
            last_seen_at: now.to_string(),
        });
        id
    };

    // Deduplicate any historical duplicates matching the same client_key or (platform, name)
    devices.retain(|d| {
        d.id == kept_id
            || !((!clean_key.is_empty() && d.client_key == clean_key)
                || (d.platform == platform && d.name == clean_name))
    });

    (kept_id, new_token)
}

async fn api_auth_verify(
    headers: HeaderMap,
    Query(q): Query<WsTokenQuery>,
    State(state): State<Arc<AppState>>,
) -> impl IntoResponse {
    let candidate = q
        .token
        .filter(|s| !s.trim().is_empty())
        .or_else(|| extract_cookie_token(&headers));

    let Some(token) = candidate else {
        return Json(serde_json::json!({ "valid": false }));
    };

    let cfg = state.config.read().unwrap();
    if let Some(dev) = cfg.paired_devices.iter().find(|d| d.token == token) {
        Json(serde_json::json!({
            "valid": true,
            "token": token,
            "deviceId": dev.id,
            "serverName": cfg.server_name,
        }))
    } else {
        Json(serde_json::json!({ "valid": false }))
    }
}

async fn api_pair_exchange(
    State(state): State<Arc<AppState>>,
    Json(req): Json<PairExchangeReq>,
) -> impl IntoResponse {
    let pairing = state.pairing.read().unwrap().clone();
    if pairing.expires_at < Utc::now() {
        return (StatusCode::GONE, "配对码已过期，请在 PC 端刷新").into_response();
    }
    if req.code.trim().to_uppercase() != pairing.code {
        return (StatusCode::UNAUTHORIZED, "配对码错误").into_response();
    }

    let now = Utc::now().to_rfc3339();
    let (device_id, device_token, server_name) = {
        let mut cfg = state.config.write().unwrap();
        let (id, token) = upsert_paired_device(
            &mut cfg.paired_devices,
            &req.client_key,
            &req.device_name,
            req.platform,
            &now,
        );
        let _ = save_config(&cfg);
        (id, token, cfg.server_name.clone())
    };

    // Rotate code after pairing to prevent replay
    state.rotate_pairing();

    let mut resp_headers = HeaderMap::new();
    let cookie = format!(
        "muse_helm_token={device_token}; Path=/; Max-Age=31536000; SameSite=Lax"
    );
    if let Ok(hv) = HeaderValue::from_str(&cookie) {
        resp_headers.insert(SET_COOKIE, hv);
    }

    (
        StatusCode::OK,
        resp_headers,
        Json(PairExchangeResp {
            device_id,
            device_token,
            server_name,
            protocol_version: PROTOCOL_VERSION,
        }),
    )
        .into_response()
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct NotifyReq {
    title: String,
    #[serde(default)]
    body: String,
    #[serde(default = "default_notify_level")]
    level: String,
    #[serde(default = "default_true")]
    vibrate: bool,
    #[serde(default = "default_true")]
    wake_screen: bool,
}

fn default_notify_level() -> String {
    "info".to_string()
}

fn default_true() -> bool {
    true
}

async fn api_notify(
    ConnectInfo(addr): ConnectInfo<SocketAddr>,
    headers: HeaderMap,
    State(state): State<Arc<AppState>>,
    Json(req): Json<NotifyReq>,
) -> impl IntoResponse {
    let is_loopback = addr.ip().is_loopback();
    if !is_loopback {
        let cfg = state.config.read().unwrap();
        if !cfg.allow_lan_webhook {
            return (StatusCode::FORBIDDEN, "Webhook 仅允许本机 127.0.0.1 调用").into_response();
        }
        let expected = format!("Bearer {}", cfg.webhook_token);
        let got = headers
            .get("authorization")
            .and_then(|v| v.to_str().ok())
            .unwrap_or("");
        if got != expected {
            return (StatusCode::UNAUTHORIZED, "无效的 Webhook Token").into_response();
        }
    }

    let payload = NotifyPayload {
        id: Uuid::new_v4().to_string(),
        title: req.title,
        body: req.body,
        level: req.level,
        vibrate: req.vibrate,
        wake_screen: req.wake_screen,
        timestamp: Utc::now().timestamp_millis(),
    };
    state.broadcast_event("notify.push", serde_json::to_value(&payload).unwrap_or_default());
    (StatusCode::OK, Json(serde_json::json!({ "ok": true, "id": payload.id }))).into_response()
}

#[derive(Deserialize)]
struct WsTokenQuery {
    token: Option<String>,
}

async fn ws_console_upgrade(
    headers: HeaderMap,
    ws: WebSocketUpgrade,
    Query(q): Query<WsTokenQuery>,
    State(state): State<Arc<AppState>>,
) -> impl IntoResponse {
    let token = q
        .token
        .filter(|s| !s.trim().is_empty())
        .or_else(|| extract_cookie_token(&headers))
        .unwrap_or_default();
    let matched_device = {
        let mut cfg = state.config.write().unwrap();
        let found = cfg
            .paired_devices
            .iter_mut()
            .find(|d| d.token == token)
            .map(|d| {
                d.last_seen_at = Utc::now().to_rfc3339();
                d.id.clone()
            });
        if found.is_some() {
            let _ = save_config(&cfg);
        }
        found
    };

    let Some(device_id) = matched_device else {
        return (StatusCode::UNAUTHORIZED, "设备未授权或令牌已撤销").into_response();
    };

    ws.on_upgrade(move |socket| handle_console_ws(socket, state, device_id))
        .into_response()
}

async fn handle_console_ws(socket: WebSocket, state: Arc<AppState>, device_id: String) {
    state.online_devices.write().unwrap().insert(device_id.clone());
    let (mut ws_tx, mut ws_rx) = socket.split();
    let (direct_tx, mut direct_rx) = mpsc::unbounded_channel::<String>();
    let mut bcast_rx = state.console_tx.subscribe();

    // Immediately push full state snapshot
    let init_snap = serde_json::json!({
        "v": PROTOCOL_VERSION,
        "type": "state.snapshot",
        "ts": Utc::now().timestamp_millis(),
        "payload": state.snapshot_payload(),
    });
    let _ = direct_tx.send(init_snap.to_string());

    let send_task = tokio::spawn(async move {
        loop {
            tokio::select! {
                Some(msg) = direct_rx.recv() => {
                    if ws_tx.send(Message::Text(msg.into())).await.is_err() {
                        break;
                    }
                }
                res = bcast_rx.recv() => {
                    match res {
                        Ok(msg) => {
                            if ws_tx.send(Message::Text(msg.into())).await.is_err() {
                                break;
                            }
                        }
                        Err(tokio::sync::broadcast::error::RecvError::Lagged(_)) => continue,
                        Err(_) => break,
                    }
                }
            }
        }
    });

    let mut voice_sessions: HashMap<u32, ActiveVoiceSession> = HashMap::new();
    let mut held_mouse_buttons: HashSet<String> = HashSet::new();

    while let Some(Ok(frame)) = ws_rx.next().await {
        match frame {
            Message::Text(txt) => {
                handle_console_json(
                    &state,
                    &direct_tx,
                    &mut voice_sessions,
                    &mut held_mouse_buttons,
                    txt.as_str(),
                )
                .await;
            }
            Message::Binary(bin) => {
                if bin.is_empty() {
                    continue;
                }
                match bin[0] {
                    BINARY_FRAME_PCM_16K if bin.len() >= 5 => {
                        let sid = u32::from_le_bytes([bin[1], bin[2], bin[3], bin[4]]);
                        if let Some(sess) = voice_sessions.get_mut(&sid) {
                            if sess.pcm_bytes.len() + (bin.len() - 5) <= MAX_PCM_BYTES {
                                sess.pcm_bytes.extend_from_slice(&bin[5..]);
                            }
                        }
                    }
                    BINARY_FRAME_MOUSE_MOVE if bin.len() >= 5 => {
                        let dx = i16::from_le_bytes([bin[1], bin[2]]) as i32;
                        let dy = i16::from_le_bytes([bin[3], bin[4]]) as i32;
                        if dx != 0 || dy != 0 {
                            input::mouse_move(dx, dy);
                        }
                    }
                    BINARY_FRAME_MOUSE_SCROLL if bin.len() >= 3 => {
                        let delta = i16::from_le_bytes([bin[1], bin[2]]) as i32;
                        if delta != 0 {
                            input::mouse_scroll_raw(delta);
                        }
                    }
                    _ => {}
                }
            }
            Message::Close(_) => break,
            _ => {}
        }
    }

    for btn in held_mouse_buttons.drain() {
        input::mouse_click(&btn, "up");
    }
    send_task.abort();
    state.online_devices.write().unwrap().remove(&device_id);
}

fn send_direct(tx: &mpsc::UnboundedSender<String>, event_type: &str, payload: serde_json::Value) {
    let env = serde_json::json!({
        "v": PROTOCOL_VERSION,
        "type": event_type,
        "ts": Utc::now().timestamp_millis(),
        "payload": payload,
    });
    let _ = tx.send(env.to_string());
}

fn handle_input_error(tx: &mpsc::UnboundedSender<String>, err: String) {
    if let Some(app) = err.strip_prefix("UIPI_BLOCKED:") {
        send_direct(
            tx,
            "input.blocked_uipi",
            serde_json::json!({
                "foregroundApp": app,
                "message": format!("前台窗口（{app}）以管理员权限运行，普通权限无法注入输入；请在 PC 端点击「以管理员权限重启」。")
            }),
        );
    } else {
        send_direct(
            tx,
            "error",
            serde_json::json!({ "code": "INPUT_ERROR", "message": err }),
        );
    }
}

async fn handle_console_json(
    state: &Arc<AppState>,
    tx: &mpsc::UnboundedSender<String>,
    voice_sessions: &mut HashMap<u32, ActiveVoiceSession>,
    held_mouse_buttons: &mut HashSet<String>,
    raw: &str,
) {
    let Ok(val) = serde_json::from_str::<serde_json::Value>(raw) else {
        return;
    };
    let msg_type = val.get("type").and_then(|v| v.as_str()).unwrap_or("");
    let payload = val
        .get("payload")
        .cloned()
        .unwrap_or_else(|| serde_json::json!({}));

    match msg_type {
        "ping" => {
            let client_ts = payload.get("clientTs").and_then(|v| v.as_i64()).unwrap_or(0);
            send_direct(
                tx,
                "pong",
                serde_json::json!({
                    "clientTs": client_ts,
                    "serverTs": Utc::now().timestamp_millis(),
                }),
            );
        }
        "hello" | "state.request" => {
            send_direct(tx, "state.snapshot", state.snapshot_payload());
        }
        "windows.list" => {
            let windows = tokio::task::spawn_blocking(input::list_switchable_windows)
                .await
                .unwrap_or_default();
            send_direct(tx, "windows.list", serde_json::json!({ "windows": windows }));
        }
        "window.focus" => {
            let hwnd = payload.get("hwnd").and_then(|v| v.as_i64()).unwrap_or(0);
            let process_name = payload
                .get("processName")
                .and_then(|v| v.as_str())
                .unwrap_or("")
                .to_string();
            let res = tokio::task::spawn_blocking(move || {
                input::focus_window_by_hwnd(hwnd, &process_name)
            })
            .await
            .unwrap_or_else(|_| Err("切换窗口任务异常".to_string()));
            match res {
                Ok(fg) => {
                    crate::watcher::sync_foreground_hud(state, fg);
                }
                Err(e) => handle_input_error(tx, e),
            }
        }
        "cursor.step" => {
            let dir = payload
                .get("direction")
                .and_then(|v| v.as_str())
                .unwrap_or("right")
                .to_string();
            let count = payload.get("count").and_then(|v| v.as_u64()).unwrap_or(1) as usize;
            let word = payload.get("word").and_then(|v| v.as_bool()).unwrap_or(false);
            let select = payload.get("select").and_then(|v| v.as_bool()).unwrap_or(false);
            if let Err(e) = input::cursor_step(&dir, count, word, select) {
                handle_input_error(tx, e);
            }
        }
        "cursor.key" => {
            let key = payload.get("key").and_then(|v| v.as_str()).unwrap_or("");
            if let Err(e) = input::cursor_key(key) {
                handle_input_error(tx, e);
            }
        }
        "mouse.move" => {
            let dx = payload.get("dx").and_then(|v| v.as_i64()).unwrap_or(0) as i32;
            let dy = payload.get("dy").and_then(|v| v.as_i64()).unwrap_or(0) as i32;
            input::mouse_move(dx, dy);
        }
        "mouse.click" => {
            let btn = payload.get("button").and_then(|v| v.as_str()).unwrap_or("left");
            let act = payload.get("action").and_then(|v| v.as_str()).unwrap_or("click");
            let norm_btn = match btn {
                "right" | "middle" => btn,
                _ => "left",
            };
            match act {
                "down" => {
                    held_mouse_buttons.insert(norm_btn.to_string());
                }
                _ => {
                    held_mouse_buttons.remove(norm_btn);
                }
            }
            input::mouse_click(norm_btn, act);
        }
        "mouse.scroll" => {
            let dy = payload.get("dy").and_then(|v| v.as_i64()).unwrap_or(0) as i32;
            input::mouse_scroll(dy);
        }
        "text.inject" => {
            let text = payload
                .get("text")
                .and_then(|v| v.as_str())
                .unwrap_or("")
                .to_string();
            let auto_enter = payload
                .get("autoEnter")
                .and_then(|v| v.as_bool())
                .unwrap_or(false);
            if !text.is_empty() {
                let res = tokio::task::spawn_blocking(move || {
                    input::inject_unicode_text(&text, auto_enter)
                })
                .await
                .unwrap_or(Ok(()));
                if let Err(e) = res {
                    handle_input_error(tx, e);
                }
            }
        }
        "macro.run" => {
            let profile_id = payload.get("profileId").and_then(|v| v.as_str()).unwrap_or("");
            let button_id = payload.get("buttonId").and_then(|v| v.as_str()).unwrap_or("");
            let button = {
                let cfg = state.config.read().unwrap();
                cfg.profiles
                    .iter()
                    .find(|p| p.id == profile_id)
                    .and_then(|p| p.buttons.iter().find(|b| b.id == button_id))
                    .cloned()
            };
            if let Some(btn) = button {
                let res = tokio::task::spawn_blocking(move || input::execute_custom_button(&btn))
                    .await
                    .unwrap_or(Ok(()));
                if let Err(e) = res {
                    handle_input_error(tx, e);
                }
            }
        }
        "profile.select" => {
            let profile_id = payload
                .get("profileId")
                .and_then(|v| v.as_str())
                .unwrap_or("")
                .to_string();
            let lock_auto = payload
                .get("lockAutoSwitch")
                .and_then(|v| v.as_bool())
                .unwrap_or(true);
            let mut updated = None;
            let mut synced_id = None;
            {
                let mut cfg = state.config.write().unwrap();
                // Only sync mobile -> PC profile switches when profile sync/auto-switch is enabled
                if apply_mobile_profile_select(&mut cfg, &profile_id) {
                    let _ = save_config(&cfg);
                    synced_id = Some(cfg.active_profile_id.clone());
                    updated = Some(serde_json::json!({
                        "profiles": cfg.profiles,
                        "activeProfileId": cfg.active_profile_id,
                        "autoSwitchProfiles": cfg.auto_switch_profiles,
                        "reason": "mobile_select",
                    }));
                }
            }
            if let Some(pid) = synced_id {
                state.hud.write().unwrap().active_profile_id = pid;
                if lock_auto {
                    *state.profile_manual_lock_until.write().unwrap() =
                        Some(Utc::now() + Duration::seconds(20));
                }
            }
            if let Some(p) = updated {
                state.broadcast_event("profiles.updated", p);
            }
        }
        "profile.reorder_buttons" => {
            let profile_id = payload
                .get("profileId")
                .and_then(|v| v.as_str())
                .unwrap_or("")
                .to_string();
            let ordered_ids: Vec<String> = payload
                .get("buttonIds")
                .and_then(|v| v.as_array())
                .map(|arr| {
                    arr.iter()
                        .filter_map(|v| v.as_str().map(|s| s.to_string()))
                        .collect()
                })
                .unwrap_or_default();
            if !profile_id.is_empty() && !ordered_ids.is_empty() {
                let mut updated = None;
                {
                    let mut cfg = state.config.write().unwrap();
                    let mut next = cfg.clone();
                    if let Some(prof) = next.profiles.iter_mut().find(|p| p.id == profile_id) {
                        if reorder_profile_buttons(&mut prof.buttons, &ordered_ids)
                            && save_config(&next).is_ok()
                        {
                            updated = Some(serde_json::json!({
                                "profiles": next.profiles,
                                "activeProfileId": next.active_profile_id,
                                "autoSwitchProfiles": next.auto_switch_profiles,
                                "reason": "mobile_reorder",
                            }));
                            *cfg = next;
                        }
                    }
                }
                if let Some(p) = updated {
                    state.broadcast_event("profiles.updated", p);
                }
            }
        }
        "volume.set_master" => {
            let v = payload.get("volume").and_then(|x| x.as_f64()).unwrap_or(0.5) as f32;
            if let Ok(Ok(vol)) = tokio::task::spawn_blocking(move || audio::set_master_volume(v)).await {
                *state.volume.write().unwrap() = vol.clone();
                state.broadcast_event("volume.updated", serde_json::json!({ "volume": vol }));
            }
        }
        "volume.toggle_mute" => {
            if let Ok(Ok(vol)) = tokio::task::spawn_blocking(audio::toggle_master_mute).await {
                *state.volume.write().unwrap() = vol.clone();
                state.broadcast_event("volume.updated", serde_json::json!({ "volume": vol }));
            }
        }
        "volume.set_app" => {
            let pid = payload.get("pid").and_then(|x| x.as_u64()).unwrap_or(0) as u32;
            let vol_opt = payload.get("volume").and_then(|x| x.as_f64()).map(|v| v as f32);
            let muted_opt = payload.get("muted").and_then(|x| x.as_bool());
            if pid > 0 {
                if let Ok(Ok(vol)) =
                    tokio::task::spawn_blocking(move || audio::set_app_audio(pid, vol_opt, muted_opt))
                        .await
                {
                    *state.volume.write().unwrap() = vol.clone();
                    state.broadcast_event("volume.updated", serde_json::json!({ "volume": vol }));
                }
            }
        }
        "media.select" => {
            let source_id = payload
                .get("sourceId")
                .and_then(|v| v.as_str())
                .map(|s| s.to_string());
            let mut med = state.media.write().unwrap();
            if let Some(ref sid) = source_id {
                if med.sources.iter().any(|s| &s.id == sid) {
                    med.active_source_id = Some(sid.clone());
                    med.locked = true;
                }
            }
            let cloned = med.clone();
            drop(med);
            state.broadcast_event("media.updated", serde_json::json!({ "media": cloned }));
        }
        "media.control" => {
            let source_id = payload
                .get("sourceId")
                .and_then(|v| v.as_str())
                .map(|s| s.to_string());
            let action = payload
                .get("action")
                .and_then(|v| v.as_str())
                .unwrap_or("play_pause")
                .to_string();
            let value = payload.get("value").and_then(|v| v.as_f64());
            let st_clone = Arc::clone(state);
            let res = tokio::task::spawn_blocking(move || {
                media::dispatch_media_control(&st_clone, source_id, &action, value)
            })
            .await
            .unwrap_or(Ok(()));
            if let Err(e) = res {
                send_direct(tx, "error", serde_json::json!({ "code": "MEDIA_ERROR", "message": e }));
            } else {
                let st_refresh = Arc::clone(state);
                tokio::spawn(async move {
                    for delay_ms in [180u64, 550u64] {
                        tokio::time::sleep(std::time::Duration::from_millis(delay_ms)).await;
                        let st_inner = Arc::clone(&st_refresh);
                        let _ = tokio::task::spawn_blocking(move || {
                            media::refresh_and_broadcast_media(&st_inner);
                        })
                        .await;
                    }
                });
            }
        }
        "voice.start" => {
            let sid = payload.get("sessionId").and_then(|v| v.as_u64()).unwrap_or(1) as u32;
            let auto_enter = payload.get("autoEnter").and_then(|v| v.as_bool()).unwrap_or(false);
            let draft_mode = payload.get("draftMode").and_then(|v| v.as_bool()).unwrap_or(false);
            voice_sessions.insert(
                sid,
                ActiveVoiceSession {
                    session_id: sid,
                    auto_enter,
                    draft_mode,
                    pcm_bytes: Vec::with_capacity(16000 * 2 * 6),
                },
            );
            send_direct(
                tx,
                "voice.status",
                serde_json::json!({ "sessionId": sid, "state": "listening" }),
            );
        }
        "voice.cancel" => {
            let sid = payload.get("sessionId").and_then(|v| v.as_u64()).unwrap_or(1) as u32;
            voice_sessions.remove(&sid);
            send_direct(
                tx,
                "voice.status",
                serde_json::json!({ "sessionId": sid, "state": "cancelled" }),
            );
        }
        "voice.stop" => {
            let sid = payload.get("sessionId").and_then(|v| v.as_u64()).unwrap_or(1) as u32;
            let Some(sess) = voice_sessions.remove(&sid) else {
                return;
            };
            send_direct(
                tx,
                "voice.status",
                serde_json::json!({ "sessionId": sid, "state": "recognizing" }),
            );
            let (asr_cfg, proxy_cfg) = {
                let cfg = state.config.read().unwrap();
                (cfg.asr.clone(), cfg.proxy.clone())
            };
            let tx_clone = tx.clone();
            tokio::spawn(async move {
                let t0 = Instant::now();
                match asr::transcribe_pcm(&asr_cfg, &proxy_cfg, &sess.pcm_bytes).await {
                    Ok((raw_text, final_text)) => {
                        let elapsed = t0.elapsed().as_millis() as u64;
                        let mut injected = false;
                        if !sess.draft_mode {
                            let inject_text = final_text.clone();
                            let auto_enter = sess.auto_enter;
                            let res = tokio::task::spawn_blocking(move || {
                                input::inject_unicode_text(&inject_text, auto_enter)
                            })
                            .await
                            .unwrap_or(Ok(()));
                            match res {
                                Ok(()) => injected = true,
                                Err(e) => handle_input_error(&tx_clone, e),
                            }
                        }
                        send_direct(
                            &tx_clone,
                            "voice.result",
                            serde_json::json!({
                                "sessionId": sess.session_id,
                                "rawText": raw_text,
                                "finalText": final_text,
                                "injected": injected,
                                "draftMode": sess.draft_mode,
                                "elapsedMs": elapsed,
                            }),
                        );
                    }
                    Err(e) => {
                        send_direct(
                            &tx_clone,
                            "voice.status",
                            serde_json::json!({
                                "sessionId": sess.session_id,
                                "state": "error",
                                "message": e,
                            }),
                        );
                    }
                }
            });
        }
        _ => {}
    }
}

async fn ws_extension_upgrade(
    ConnectInfo(addr): ConnectInfo<SocketAddr>,
    ws: WebSocketUpgrade,
    State(state): State<Arc<AppState>>,
) -> impl IntoResponse {
    // Hard security boundary: browser extension channel is loopback-only.
    if !addr.ip().is_loopback() {
        return (StatusCode::FORBIDDEN, "Browser extension WebSocket is loopback-only").into_response();
    }
    ws.on_upgrade(move |socket| handle_extension_ws(socket, state))
        .into_response()
}

async fn handle_extension_ws(socket: WebSocket, state: Arc<AppState>) {
    let (mut ws_tx, mut ws_rx) = socket.split();
    let (tx, mut rx) = mpsc::unbounded_channel::<String>();
    let mut browser_key = format!("Browser-{}", Uuid::new_v4().simple());

    let send_task = tokio::spawn(async move {
        while let Some(msg) = rx.recv().await {
            if ws_tx.send(Message::Text(msg.into())).await.is_err() {
                break;
            }
        }
    });

    while let Some(Ok(Message::Text(txt))) = ws_rx.next().await {
        let Ok(val) = serde_json::from_str::<serde_json::Value>(txt.as_str()) else {
            continue;
        };
        let msg_type = val.get("type").and_then(|v| v.as_str()).unwrap_or("");
        let payload = val.get("payload").cloned().unwrap_or_default();

        match msg_type {
            "ext.hello" => {
                if let Some(name) = payload.get("browserName").and_then(|v| v.as_str()) {
                    if !name.trim().is_empty() {
                        state.extension_tx.write().unwrap().remove(&browser_key);
                        browser_key = name.trim().to_string();
                    }
                }
                state
                    .extension_tx
                    .write()
                    .unwrap()
                    .insert(browser_key.clone(), tx.clone());
            }
            "ext.tabs_update" => {
                if let Some(name) = payload.get("browserName").and_then(|v| v.as_str()) {
                    if !name.trim().is_empty() && name != browser_key {
                        state.extension_tx.write().unwrap().remove(&browser_key);
                        browser_key = name.trim().to_string();
                    }
                }
                state
                    .extension_tx
                    .write()
                    .unwrap()
                    .insert(browser_key.clone(), tx.clone());

                if let Some(tabs_val) = payload.get("tabs") {
                    if let Ok(tabs) = serde_json::from_value::<Vec<BrowserTabMedia>>(tabs_val.clone()) {
                        state
                            .browser_tabs
                            .write()
                            .unwrap()
                            .insert(browser_key.clone(), tabs);

                        // Trigger immediate media broadcast for snappy tab-switch feedback
                        let vol = state.volume.read().unwrap().clone();
                        let st_clone = Arc::clone(&state);
                        tokio::spawn(async move {
                            let smtc = tokio::task::spawn_blocking(media::read_smtc_sources)
                                .await
                                .unwrap_or_default();
                            let med = media::aggregate_media_state(&st_clone, smtc, &vol);
                            *st_clone.media.write().unwrap() = med.clone();
                            st_clone.broadcast_event(
                                "media.updated",
                                serde_json::json!({ "media": med }),
                            );
                        });
                    }
                }
            }
            _ => {}
        }
    }

    send_task.abort();
    state.extension_tx.write().unwrap().remove(&browser_key);
    state.browser_tabs.write().unwrap().remove(&browser_key);
}

fn apply_mobile_profile_select(cfg: &mut crate::config::AppConfig, profile_id: &str) -> bool {
    if !cfg.auto_switch_profiles {
        return false;
    }
    if cfg.profiles.iter().any(|p| p.id == profile_id) {
        cfg.active_profile_id = profile_id.to_string();
        true
    } else {
        false
    }
}

fn reorder_profile_buttons(buttons: &mut Vec<CustomButton>, ordered_ids: &[String]) -> bool {
    if buttons.len() <= 1 || ordered_ids.is_empty() {
        return false;
    }
    let old_ids: Vec<String> = buttons.iter().map(|b| b.id.clone()).collect();
    let mut by_id: HashMap<String, CustomButton> =
        buttons.drain(..).map(|b| (b.id.clone(), b)).collect();
    let mut reordered = Vec::with_capacity(by_id.len());
    for id in ordered_ids {
        if let Some(btn) = by_id.remove(id) {
            reordered.push(btn);
        }
    }
    // Preserve any buttons absent from ordered_ids (e.g. concurrently added on desktop)
    for id in &old_ids {
        if let Some(btn) = by_id.remove(id) {
            reordered.push(btn);
        }
    }
    let changed = reordered.iter().map(|b| &b.id).ne(old_ids.iter());
    *buttons = reordered;
    changed
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::config::MacroActionType;

    fn sample_btn(id: &str) -> CustomButton {
        CustomButton {
            id: id.to_string(),
            label: id.to_string(),
            subtitle: String::new(),
            icon: "zap".to_string(),
            color: "neutral".to_string(),
            action_type: MacroActionType::Hotkey,
            target: "Ctrl+S".to_string(),
            args: String::new(),
            auto_enter: false,
            steps: Vec::new(),
        }
    }

    #[test]
    fn reorders_profile_buttons_safely_and_preserves_missing_ids() {
        let mut btns = vec![sample_btn("a"), sample_btn("b"), sample_btn("c"), sample_btn("d")];
        // Same order -> unchanged
        assert!(!reorder_profile_buttons(
            &mut btns,
            &["a".into(), "b".into(), "c".into(), "d".into()]
        ));
        // Partial + duplicate + unknown IDs -> reorders requested first, keeps missing ("d") in place at end
        assert!(reorder_profile_buttons(
            &mut btns,
            &["c".into(), "unknown".into(), "a".into(), "c".into(), "b".into()]
        ));
        let ids: Vec<&str> = btns.iter().map(|b| b.id.as_str()).collect();
        assert_eq!(ids, vec!["c", "a", "b", "d"]);
    }

    #[test]
    fn mobile_profile_select_respects_sync_toggle() {
        let mut cfg = crate::config::AppConfig::default();
        cfg.active_profile_id = "vibe-coding".to_string();
        cfg.auto_switch_profiles = false;
        assert!(!apply_mobile_profile_select(&mut cfg, "media-chill"));
        assert_eq!(cfg.active_profile_id, "vibe-coding");

        cfg.auto_switch_profiles = true;
        assert!(apply_mobile_profile_select(&mut cfg, "media-chill"));
        assert_eq!(cfg.active_profile_id, "media-chill");

        assert!(!apply_mobile_profile_select(&mut cfg, "non-existent"));
        assert_eq!(cfg.active_profile_id, "media-chill");
    }

    #[test]
    fn dedups_same_client_key_and_legacy_name_on_repair() {
        let mut list = vec![
            PairedDevice {
                id: "old-1".to_string(),
                client_key: String::new(),
                name: "Web 浏览器 (Linux)".to_string(),
                platform: DevicePlatform::Web,
                token: "tok-1".to_string(),
                paired_at: "t0".to_string(),
                last_seen_at: "t0".to_string(),
            },
            PairedDevice {
                id: "old-2".to_string(),
                client_key: String::new(),
                name: "Web 浏览器 (Linux)".to_string(),
                platform: DevicePlatform::Web,
                token: "tok-2".to_string(),
                paired_at: "t1".to_string(),
                last_seen_at: "t1".to_string(),
            },
        ];

        let (id1, tok1) = upsert_paired_device(
            &mut list,
            "client-abc",
            "Web 浏览器 (Linux)",
            DevicePlatform::Web,
            "t2",
        );
        assert_eq!(list.len(), 1);
        assert_eq!(list[0].id, id1);
        assert_eq!(list[0].token, tok1);
        assert_eq!(list[0].client_key, "client-abc");

        let (id2, tok2) = upsert_paired_device(
            &mut list,
            "client-abc",
            "Xiaomi 11 Browser",
            DevicePlatform::Web,
            "t3",
        );
        assert_eq!(list.len(), 1);
        assert_eq!(id2, id1);
        assert_ne!(tok2, tok1);
        assert_eq!(list[0].name, "Xiaomi 11 Browser");
    }

    #[tokio::test]
    async fn android_update_endpoints_enforce_auth_and_stream_apk() {
        let mut cfg = crate::config::AppConfig::default();
        cfg.paired_devices.push(PairedDevice {
            id: "dev-1".to_string(),
            client_key: "and-test".to_string(),
            name: "Xiaomi 11".to_string(),
            platform: DevicePlatform::Android,
            token: "secret-token-123".to_string(),
            paired_at: "2026-12-18T00:00:00Z".to_string(),
            last_seen_at: "2026-12-18T00:00:00Z".to_string(),
        });
        let state = AppState::new(cfg);

        // Prepare a temporary APK to test stream_apk_file_response directly
        let tmp_dir = std::env::temp_dir().join(format!("muse_helm_srv_{}", Uuid::new_v4().simple()));
        std::fs::create_dir_all(&tmp_dir).unwrap();
        let payload = vec![0x5Au8; 150_000];
        let apk_path = tmp_dir.join("Muse_Helm-android.apk");
        std::fs::write(&apk_path, &payload).unwrap();
        let manifest = AndroidUpdateManifest {
            version_code: 3,
            version_name: "1.2.0".to_string(),
            file_name: "Muse_Helm-android.apk".to_string(),
            sha256: "a".repeat(64),
            size_bytes: payload.len() as u64,
            min_sdk: 28,
            changelog: vec!["test".to_string()],
            published_at: Some("2026-12-18".to_string()),
        };

        let apk_for_route = apk_path.clone();
        let manifest_for_route = manifest.clone();
        let app = build_http_router(Arc::clone(&state)).route(
            "/test/apk",
            get(move || {
                let m = manifest_for_route.clone();
                let p = apk_for_route.clone();
                async move { stream_apk_file_response(&m, &p).await }
            }),
        );

        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        let server_task = tokio::spawn(async move {
            let _ = axum::serve(
                listener,
                app.into_make_service_with_connect_info::<SocketAddr>(),
            )
            .await;
        });

        let client = reqwest::Client::builder().no_proxy().build().unwrap();

        // Unauthorized request -> 401
        let unauth = client
            .get(format!("http://{addr}/api/android/update"))
            .send()
            .await
            .unwrap();
        assert_eq!(unauth.status(), StatusCode::UNAUTHORIZED);

        // Authorized request via Bearer header -> 200 JSON with `available`
        let auth_ok = client
            .get(format!("http://{addr}/api/android/update"))
            .header("Authorization", "Bearer secret-token-123")
            .send()
            .await
            .unwrap();
        assert_eq!(auth_ok.status(), StatusCode::OK);
        let body: serde_json::Value = auth_ok.json().await.unwrap();
        assert!(body.get("available").and_then(|v| v.as_bool()).is_some());

        // Streamed APK response preserves exact headers and multi-chunk payload
        let streamed = client
            .get(format!("http://{addr}/test/apk"))
            .send()
            .await
            .unwrap();
        assert_eq!(streamed.status(), StatusCode::OK);
        assert_eq!(
            streamed
                .headers()
                .get(CONTENT_TYPE)
                .and_then(|v| v.to_str().ok()),
            Some("application/vnd.android.package-archive")
        );
        assert_eq!(
            streamed
                .headers()
                .get(CONTENT_LENGTH)
                .and_then(|v| v.to_str().ok()),
            Some(payload.len().to_string().as_str())
        );
        let downloaded = streamed.bytes().await.unwrap();
        assert_eq!(downloaded.as_ref(), payload.as_slice());

        server_task.abort();
        let _ = std::fs::remove_dir_all(&tmp_dir);
    }
}
