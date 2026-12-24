use crate::android_update::{self, AndroidUpdateManifest};
use crate::asr;
use crate::audio;
use crate::clipboard;
use crate::file_transfer;
use crate::config::{
    save_config, ConnectionTransport, CustomButton, DevicePlatform, PairedDevice, APP_VERSION,
    PROTOCOL_VERSION,
};
use crate::discovery::list_local_ips;
use crate::input;
use crate::layout::{
    ensure_valid_active_page_id, merge_macro_groups, new_device_profile_from_template,
    resolve_widget_button, validate_canvas, validate_pages, DeviceLayoutTemplate,
    DeviceScreenInfo, MacroGroup, PageCanvas, WidgetInstance, WorkspacePage, DEFAULT_TEMPLATE_KEY,
};
use crate::media;
use crate::state::{
    ActiveVoiceSession, AppState, ApprovedPairCredentials, BrowserTabMedia, ConsoleClientHandle,
    NotifyPayload, PairRequestStatus, PendingPairRequestRecord,
};
use axum::body::{Body, Bytes};
use axum::extract::ws::{Message, WebSocket, WebSocketUpgrade};
use axum::extract::{ConnectInfo, DefaultBodyLimit, Path as AxumPath, Query, State};
use axum::http::header::{
    AUTHORIZATION, CACHE_CONTROL, CONTENT_DISPOSITION, CONTENT_LENGTH, CONTENT_TYPE, COOKIE,
    SET_COOKIE,
};
use axum::http::{HeaderMap, HeaderValue, StatusCode};
use axum::response::{Html, IntoResponse, Json, Response};
use axum::routing::{get, post};
use axum::Router;
use chrono::Utc;
use futures_util::stream;
use futures_util::{SinkExt, StreamExt};
use serde::Deserialize;
use std::collections::{HashMap, HashSet};
use std::net::SocketAddr;
use std::path::Path;
use std::sync::Arc;
use std::time::Instant;
use tokio::io::{AsyncReadExt, AsyncSeekExt, AsyncWriteExt};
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
        .route("/api/pair/request", post(api_pair_request))
        .route(
            "/api/pair/request/{id}",
            get(api_pair_request_status).delete(api_pair_request_cancel),
        )
        .route("/api/notify", post(api_notify))
        .route("/api/android/update", get(api_android_update))
        .route("/api/android/apk", get(api_android_apk))
        .route("/api/clipboard/history", get(api_clipboard_history))
        .route("/api/clipboard/text", post(api_clipboard_post_text))
        .route(
            "/api/clipboard/blob",
            post(api_clipboard_post_blob).layer(DefaultBodyLimit::max(28 * 1024 * 1024)),
        )
        .route("/api/clipboard/blob/{id}", get(api_clipboard_get_blob))
        .route("/api/files/state", get(api_files_state))
        .route("/api/files/item/{id}", get(api_files_get_item))
        .route("/api/files/item/{id}/thumb", get(api_files_get_thumb))
        .route("/api/files/item/{id}/ack", post(api_files_ack_item))
        .route(
            "/api/files/upload",
            post(api_files_upload).layer(DefaultBodyLimit::disable()),
        )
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
        "serverId": cfg.server_id,
        "name": cfg.server_name,
        "version": APP_VERSION,
        "protocolVersion": PROTOCOL_VERSION,
        "port": cfg.port,
        "ips": lan_ips,
        "tailscaleIp": tailscale_ip,
        "remoteUrl": cfg.remote_url,
        "pairingRequired": true,
        "capabilities": [
            "layout.v2",
            "layout.per_device_v2",
            "layout.bundle_sync_v2",
            "voice.pcm_v1",
            "voice.glossary_v1",
            "cursor.v1",
            "macros.v2",
            "volume.wasapi_v1",
            "media.smtc_v1",
            "media.browser_ext_v1",
            "notify.webhook_v1",
            "clipboard.v1",
            "clipboard.routing_v1",
            "network.hint_v1",
            "files.v1",
            "remote.wss_v1",
            "pairing.confirm_v1"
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

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct PairRequestCreateReq {
    device_name: String,
    platform: DevicePlatform,
    #[serde(default)]
    client_key: String,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct PairRequestPollQuery {
    secret: Option<String>,
    wait_ms: Option<u64>,
}

fn unauthorized_with_server_id(state: &AppState, msg: &'static str) -> Response {
    let server_id = state.config.read().unwrap().server_id.clone();
    let mut headers = HeaderMap::new();
    if let Ok(hv) = HeaderValue::from_str(&server_id) {
        headers.insert("x-muse-server-id", hv);
    }
    (StatusCode::UNAUTHORIZED, headers, msg).into_response()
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

/// Detects requests forwarded through Cloudflare Tunnel or another reverse proxy.
/// Crucial because local `cloudflared` connects from 127.0.0.1, so loopback checks must reject proxied requests.
fn is_proxied_request(headers: &HeaderMap) -> bool {
    headers.contains_key("cf-connecting-ip")
        || headers.contains_key("x-forwarded-for")
        || headers.contains_key("forwarded")
        || headers.contains_key("x-real-ip")
}

fn is_direct_loopback(addr: SocketAddr, headers: &HeaderMap) -> bool {
    addr.ip().is_loopback() && !is_proxied_request(headers)
}

fn canonical_ip(ip: std::net::IpAddr) -> std::net::IpAddr {
    match ip {
        std::net::IpAddr::V6(v6) => v6
            .to_ipv4_mapped()
            .map(std::net::IpAddr::V4)
            .unwrap_or(std::net::IpAddr::V6(v6)),
        other => other,
    }
}

fn is_tailscale_ip(ip: std::net::IpAddr) -> bool {
    match canonical_ip(ip) {
        std::net::IpAddr::V4(v4) => {
            let [a, b, _, _] = v4.octets();
            a == 100 && (64..=127).contains(&b)
        }
        std::net::IpAddr::V6(v6) => {
            let segs = v6.segments();
            segs[0] == 0xfd7a && segs[1] == 0x115c && segs[2] == 0xa1e0
        }
    }
}

fn is_private_lan_ip(ip: std::net::IpAddr) -> bool {
    match canonical_ip(ip) {
        std::net::IpAddr::V4(v4) => v4.is_private() || v4.is_link_local(),
        std::net::IpAddr::V6(v6) => {
            let segs = v6.segments();
            (segs[0] & 0xffc0) == 0xfe80 || (segs[0] & 0xfe00) == 0xfc00
        }
    }
}

fn extract_forwarded_client_ip(headers: &HeaderMap) -> Option<String> {
    if let Some(v) = headers.get("cf-connecting-ip").and_then(|v| v.to_str().ok()) {
        let trimmed = v.trim();
        if !trimmed.is_empty() {
            return Some(trimmed.to_string());
        }
    }
    if let Some(v) = headers.get("x-forwarded-for").and_then(|v| v.to_str().ok()) {
        if let Some(first) = v.split(',').next().map(str::trim).filter(|s| !s.is_empty()) {
            return Some(first.to_string());
        }
    }
    if let Some(v) = headers.get("x-real-ip").and_then(|v| v.to_str().ok()) {
        let trimmed = v.trim();
        if !trimmed.is_empty() {
            return Some(trimmed.to_string());
        }
    }
    None
}

fn classify_connection_transport(
    addr: SocketAddr,
    headers: &HeaderMap,
) -> (ConnectionTransport, String) {
    let ip = canonical_ip(addr.ip());
    if is_proxied_request(headers) {
        let peer = extract_forwarded_client_ip(headers).unwrap_or_else(|| ip.to_string());
        return (ConnectionTransport::Remote, peer);
    }
    if ip.is_loopback() {
        return (ConnectionTransport::Usb, ip.to_string());
    }
    if is_tailscale_ip(ip) {
        return (ConnectionTransport::Tailscale, ip.to_string());
    }
    if is_private_lan_ip(ip) {
        return (ConnectionTransport::Lan, ip.to_string());
    }
    (ConnectionTransport::Remote, ip.to_string())
}

fn resolve_authorized_device(
    headers: &HeaderMap,
    query_token: Option<&str>,
    state: &AppState,
) -> Option<(String, String, String)> {
    let candidate = extract_bearer_token(headers)
        .or_else(|| {
            query_token
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .map(str::to_string)
        })
        .or_else(|| extract_cookie_token(headers))?;

    let cfg = state.config.read().unwrap();
    cfg.paired_devices
        .iter()
        .find(|d| d.token == candidate)
        .map(|d| {
            (d.id.clone(), d.effective_key(), d.effective_display_name())
        })
}

fn is_authorized_device_token(
    headers: &HeaderMap,
    query_token: Option<&str>,
    state: &AppState,
) -> bool {
    resolve_authorized_device(headers, query_token, state).is_some()
}

async fn api_clipboard_history(
    headers: HeaderMap,
    Query(q): Query<WsTokenQuery>,
    State(state): State<Arc<AppState>>,
) -> impl IntoResponse {
    let Some((_dev_id, device_key, _device_name)) =
        resolve_authorized_device(&headers, q.token.as_deref(), &state)
    else {
        return unauthorized_with_server_id(&state, "设备未授权或令牌已撤销");
    };
    Json(state.clipboard_sync_state_for_viewer(&device_key)).into_response()
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct ClipboardTextPushReq {
    text: String,
    #[serde(default = "default_true")]
    apply: bool,
}

async fn api_clipboard_post_text(
    headers: HeaderMap,
    Query(q): Query<WsTokenQuery>,
    State(state): State<Arc<AppState>>,
    Json(req): Json<ClipboardTextPushReq>,
) -> impl IntoResponse {
    let Some((_dev_id, device_key, device_name)) =
        resolve_authorized_device(&headers, q.token.as_deref(), &state)
    else {
        return unauthorized_with_server_id(&state, "设备未授权或令牌已撤销");
    };
    let clip_cfg = state.config.read().unwrap().clipboard.clone();
    if !clip_cfg.enabled {
        return (StatusCode::FORBIDDEN, "电脑端已关闭剪贴板同步").into_response();
    }
    let apply_to_pc = req.apply && clip_cfg.auto_apply_remote;
    let st = Arc::clone(&state);
    let text = req.text;
    let d_key = device_key.clone();
    let d_name = device_name.clone();
    let res = tokio::task::spawn_blocking(move || {
        clipboard::ingest_text(&st, text, &d_key, &d_name, apply_to_pc, req.apply)
    })
    .await
    .unwrap_or_else(|e| Err(format!("剪贴板任务失败: {e}")));

    match res {
        Ok(entry) => (StatusCode::OK, Json(entry)).into_response(),
        Err(msg) => (StatusCode::BAD_REQUEST, msg).into_response(),
    }
}

async fn api_clipboard_post_blob(
    headers: HeaderMap,
    Query(q): Query<WsTokenQuery>,
    State(state): State<Arc<AppState>>,
    body: Bytes,
) -> impl IntoResponse {
    let Some((_dev_id, device_key, device_name)) =
        resolve_authorized_device(&headers, q.token.as_deref(), &state)
    else {
        return unauthorized_with_server_id(&state, "设备未授权或令牌已撤销");
    };
    let clip_cfg = state.config.read().unwrap().clipboard.clone();
    if !clip_cfg.enabled {
        return (StatusCode::FORBIDDEN, "电脑端已关闭剪贴板同步").into_response();
    }

    let content_type = headers
        .get(CONTENT_TYPE)
        .and_then(|v| v.to_str().ok())
        .unwrap_or("")
        .to_lowercase();
    let apply_flag = headers
        .get("x-muse-apply")
        .and_then(|v| v.to_str().ok())
        .map(|s| !s.eq_ignore_ascii_case("false"))
        .unwrap_or(true);
    let apply_to_pc = apply_flag && clip_cfg.auto_apply_remote;

    let st = Arc::clone(&state);
    let raw = body.to_vec();
    let d_key = device_key.clone();
    let d_name = device_name.clone();

    if content_type.starts_with("text/plain") {
        let Ok(text) = String::from_utf8(raw) else {
            return (StatusCode::BAD_REQUEST, "文本内容必须是有效的 UTF-8 编码").into_response();
        };
        let res = tokio::task::spawn_blocking(move || {
            clipboard::ingest_text(&st, text, &d_key, &d_name, apply_to_pc, apply_flag)
        })
        .await
        .unwrap_or_else(|e| Err(format!("剪贴板任务失败: {e}")));
        return match res {
            Ok(entry) => (StatusCode::OK, Json(entry)).into_response(),
            Err(msg) => (StatusCode::BAD_REQUEST, msg).into_response(),
        };
    }

    if !clip_cfg.sync_images {
        return (StatusCode::FORBIDDEN, "电脑端已关闭图片同步").into_response();
    }

    let res = tokio::task::spawn_blocking(move || {
        clipboard::ingest_image_png(&st, raw, &d_key, &d_name, apply_to_pc, apply_flag)
    })
    .await
    .unwrap_or_else(|e| Err(format!("图片剪贴板任务失败: {e}")));

    match res {
        Ok(entry) => (StatusCode::OK, Json(entry)).into_response(),
        Err(msg) => (StatusCode::BAD_REQUEST, msg).into_response(),
    }
}

async fn api_clipboard_get_blob(
    headers: HeaderMap,
    AxumPath(id): AxumPath<String>,
    Query(q): Query<WsTokenQuery>,
    State(state): State<Arc<AppState>>,
) -> impl IntoResponse {
    let Some((_dev_id, device_key, _device_name)) =
        resolve_authorized_device(&headers, q.token.as_deref(), &state)
    else {
        return unauthorized_with_server_id(&state, "设备未授权或令牌已撤销");
    };
    let entry = {
        let store = state.clipboard.lock().unwrap();
        store.get(&id)
    };
    let Some(entry) = entry else {
        return (StatusCode::NOT_FOUND, "剪贴板条目不存在或已清理").into_response();
    };
    if !clipboard::entry_visible_to(&entry, &device_key) {
        return (StatusCode::FORBIDDEN, "无权访问该剪贴板内容").into_response();
    }
    let mime = entry.mime_type.clone();
    let bytes = match tokio::task::spawn_blocking(move || clipboard::load_entry_bytes(&entry))
        .await
        .unwrap_or_else(|e| Err(format!("读取失败: {e}")))
    {
        Ok(b) => b,
        Err(msg) => return (StatusCode::NOT_FOUND, msg).into_response(),
    };

    let mut resp_headers = HeaderMap::new();
    if let Ok(ct) = HeaderValue::from_str(&mime) {
        resp_headers.insert(CONTENT_TYPE, ct);
    }
    resp_headers.insert(
        CACHE_CONTROL,
        HeaderValue::from_static("private, max-age=3600"),
    );
    (StatusCode::OK, resp_headers, Body::from(bytes)).into_response()
}

fn percent_decode_utf8(input: &str) -> String {
    let bytes = input.as_bytes();
    let mut out = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        if bytes[i] == b'%' && i + 2 < bytes.len() {
            if let (Some(hi), Some(lo)) = (hex_val(bytes[i + 1]), hex_val(bytes[i + 2])) {
                out.push((hi << 4) | lo);
                i += 3;
                continue;
            }
        }
        out.push(bytes[i]);
        i += 1;
    }
    String::from_utf8_lossy(&out).to_string()
}

fn hex_val(b: u8) -> Option<u8> {
    match b {
        b'0'..=b'9' => Some(b - b'0'),
        b'a'..=b'f' => Some(b - b'a' + 10),
        b'A'..=b'F' => Some(b - b'A' + 10),
        _ => None,
    }
}

async fn api_files_state(
    headers: HeaderMap,
    Query(q): Query<WsTokenQuery>,
    State(state): State<Arc<AppState>>,
) -> impl IntoResponse {
    let Some((_dev_id, device_key, _device_name)) =
        resolve_authorized_device(&headers, q.token.as_deref(), &state)
    else {
        return unauthorized_with_server_id(&state, "设备未授权或令牌已撤销");
    };
    Json(file_transfer::build_state_payload(&state, Some(&device_key))).into_response()
}

async fn api_files_get_item(
    headers: HeaderMap,
    AxumPath(id): AxumPath<String>,
    Query(q): Query<WsTokenQuery>,
    State(state): State<Arc<AppState>>,
) -> impl IntoResponse {
    let Some((_dev_id, device_key, device_name)) =
        resolve_authorized_device(&headers, q.token.as_deref(), &state)
    else {
        return unauthorized_with_server_id(&state, "设备未授权或令牌已撤销");
    };
    if !state.config.read().unwrap().file_transfer.enabled {
        return (StatusCode::FORBIDDEN, "电脑端已关闭文件传输").into_response();
    }

    let (rec, path, etag) = match file_transfer::validate_downloadable_item(&state, &id, &device_key)
    {
        Ok(v) => v,
        Err((status, msg)) => return (status, msg).into_response(),
    };

    let total = rec.item.size_bytes;
    let range_hdr = headers
        .get("range")
        .and_then(|v| v.to_str().ok())
        .unwrap_or("");
    let range_opt = if range_hdr.is_empty() {
        None
    } else {
        match file_transfer::parse_http_range(range_hdr, total) {
            Ok(opt) => opt,
            Err(()) => {
                let mut rh = HeaderMap::new();
                if let Ok(hv) = HeaderValue::from_str(&format!("bytes */{total}")) {
                    rh.insert("content-range", hv);
                }
                return (StatusCode::RANGE_NOT_SATISFIABLE, rh, "请求的字节范围无效").into_response();
            }
        }
    };

    let mut file = match tokio::fs::File::open(&path).await {
        Ok(f) => f,
        Err(_) => {
            state
                .file_transfer
                .lock()
                .unwrap()
                .mark_item_expired(&id, "原文件无法读取，可能已被移动或占用");
            file_transfer::broadcast_file_transfer_state(&state);
            return (StatusCode::GONE, "原文件无法读取，可能已被移动或占用").into_response();
        }
    };

    let (status, start, len) = match range_opt {
        Some((s, e)) => (StatusCode::PARTIAL_CONTENT, s, e.saturating_sub(s) + 1),
        None => (StatusCode::OK, 0, total),
    };

    if start > 0 && file.seek(std::io::SeekFrom::Start(start)).await.is_err() {
        return (StatusCode::INTERNAL_SERVER_ERROR, "定位文件读取偏移失败").into_response();
    }

    let progress_guard = file_transfer::ActiveTransferGuard::start(
        Arc::clone(&state),
        file_transfer::FileTransferProgress {
            transfer_id: Uuid::new_v4().to_string(),
            item_id: rec.item.id.clone(),
            direction: file_transfer::FileTransferDirection::PcToPhone,
            mode: rec.item.mode.clone(),
            file_name: rec.item.file_name.clone(),
            mime_type: rec.item.mime_type.clone(),
            peer_device_name: device_name,
            bytes_transferred: start,
            total_bytes: total,
            speed_bps: 0,
            started_at: Utc::now().timestamp_millis(),
        },
        None,
    );

    let chunk_stream = stream::try_unfold(
        (file, len, start, progress_guard),
        |(mut f, mut rem, mut pos, mut guard)| async move {
            if rem == 0 {
                guard.finish();
                return Ok::<_, std::io::Error>(None);
            }
            let to_read = (rem.min(64 * 1024)) as usize;
            let mut buf = vec![0u8; to_read];
            let n = f.read(&mut buf).await?;
            if n == 0 {
                guard.finish();
                return Ok(None);
            }
            buf.truncate(n);
            rem = rem.saturating_sub(n as u64);
            pos = pos.saturating_add(n as u64);
            guard.record_bytes(n as u64, pos);
            Ok(Some((Bytes::from(buf), (f, rem, pos, guard))))
        },
    );

    let mut resp_headers = HeaderMap::new();
    let mime = if rec.item.mime_type.trim().is_empty() {
        "application/octet-stream"
    } else {
        rec.item.mime_type.as_str()
    };
    if let Ok(ct) = HeaderValue::from_str(mime) {
        resp_headers.insert(CONTENT_TYPE, ct);
    }
    resp_headers.insert("accept-ranges", HeaderValue::from_static("bytes"));
    resp_headers.insert(CACHE_CONTROL, HeaderValue::from_static("no-store"));
    if let Ok(hv) = HeaderValue::from_str(&etag) {
        resp_headers.insert("etag", hv);
    }
    if let Ok(hv) = HeaderValue::from_str(&total.to_string()) {
        resp_headers.insert("x-muse-size", hv);
    }
    if let Ok(hv) = HeaderValue::from_str(&len.to_string()) {
        resp_headers.insert(CONTENT_LENGTH, hv);
    }
    if let Some((s, e)) = range_opt {
        if let Ok(hv) = HeaderValue::from_str(&format!("bytes {s}-{e}/{total}")) {
            resp_headers.insert("content-range", hv);
        }
    }
    let ascii_fallback: String = rec
        .item
        .file_name
        .chars()
        .map(|c| if c.is_ascii() && c != '"' && c != '\\' { c } else { '_' })
        .collect();
    if let Ok(disp) = HeaderValue::from_str(&format!("attachment; filename=\"{ascii_fallback}\"")) {
        resp_headers.insert(CONTENT_DISPOSITION, disp);
    }

    (status, resp_headers, Body::from_stream(chunk_stream)).into_response()
}

async fn api_files_get_thumb(
    headers: HeaderMap,
    AxumPath(id): AxumPath<String>,
    Query(q): Query<WsTokenQuery>,
    State(state): State<Arc<AppState>>,
) -> impl IntoResponse {
    let Some((_dev_id, device_key, _device_name)) =
        resolve_authorized_device(&headers, q.token.as_deref(), &state)
    else {
        return unauthorized_with_server_id(&state, "设备未授权或令牌已撤销");
    };
    let st = Arc::clone(&state);
    let res = tokio::task::spawn_blocking(move || {
        file_transfer::get_or_generate_thumbnail_png(&st, &id, &device_key)
    })
    .await
    .unwrap_or_else(|e| Err((StatusCode::INTERNAL_SERVER_ERROR, format!("缩略图任务失败: {e}"))));

    match res {
        Ok(bytes) => {
            let mut rh = HeaderMap::new();
            rh.insert(CONTENT_TYPE, HeaderValue::from_static("image/png"));
            rh.insert(
                CACHE_CONTROL,
                HeaderValue::from_static("private, max-age=1800"),
            );
            (StatusCode::OK, rh, Body::from(bytes)).into_response()
        }
        Err((status, msg)) => (status, msg).into_response(),
    }
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct FileAckReq {
    status: file_transfer::FileTransferItemStatus,
    #[serde(default)]
    error: Option<String>,
}

async fn api_files_ack_item(
    headers: HeaderMap,
    AxumPath(id): AxumPath<String>,
    Query(q): Query<WsTokenQuery>,
    State(state): State<Arc<AppState>>,
    Json(req): Json<FileAckReq>,
) -> impl IntoResponse {
    let Some((_dev_id, device_key, _device_name)) =
        resolve_authorized_device(&headers, q.token.as_deref(), &state)
    else {
        return unauthorized_with_server_id(&state, "设备未授权或令牌已撤销");
    };
    let changed = state
        .file_transfer
        .lock()
        .unwrap()
        .ack_item(&id, &device_key, req.status, req.error);
    if changed {
        file_transfer::broadcast_file_transfer_state(&state);
    }
    Json(serde_json::json!({ "ok": true })).into_response()
}

async fn api_files_upload(
    headers: HeaderMap,
    Query(q): Query<WsTokenQuery>,
    State(state): State<Arc<AppState>>,
    body: Body,
) -> impl IntoResponse {
    use sha2::{Digest, Sha256};

    let Some((_dev_id, device_key, device_name)) =
        resolve_authorized_device(&headers, q.token.as_deref(), &state)
    else {
        return unauthorized_with_server_id(&state, "设备未授权或令牌已撤销");
    };
    let ft_cfg = state.config.read().unwrap().file_transfer.clone();
    if !ft_cfg.enabled {
        return (StatusCode::FORBIDDEN, "电脑端已关闭文件传输").into_response();
    }

    let raw_name = headers
        .get("x-muse-file-name")
        .and_then(|v| v.to_str().ok())
        .map(percent_decode_utf8)
        .unwrap_or_else(|| "received_file".to_string());
    let clean_name = file_transfer::sanitize_file_name(&raw_name);
    let expected_size = headers
        .get("x-muse-file-size")
        .and_then(|v| v.to_str().ok())
        .and_then(|s| s.trim().parse::<u64>().ok());
    let expected_sha = headers
        .get("x-muse-sha256")
        .and_then(|v| v.to_str().ok())
        .map(|s| s.trim().to_ascii_lowercase())
        .filter(|s| s.len() == 64);
    let batch_id = headers
        .get("x-muse-batch-id")
        .and_then(|v| v.to_str().ok())
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty())
        .unwrap_or_else(|| Uuid::new_v4().to_string());
    let batch_count = headers
        .get("x-muse-batch-count")
        .and_then(|v| v.to_str().ok())
        .and_then(|s| s.trim().parse::<usize>().ok())
        .unwrap_or(1)
        .max(1);
    let batch_index = headers
        .get("x-muse-batch-index")
        .and_then(|v| v.to_str().ok())
        .and_then(|s| s.trim().parse::<usize>().ok())
        .unwrap_or(0);
    let mime_type = headers
        .get("x-muse-mime")
        .and_then(|v| v.to_str().ok())
        .or_else(|| headers.get(CONTENT_TYPE).and_then(|v| v.to_str().ok()))
        .unwrap_or("application/octet-stream")
        .split(';')
        .next()
        .unwrap_or("application/octet-stream")
        .trim()
        .to_string();

    let dest_dir = file_transfer::effective_download_dir(&ft_cfg);
    if let Err(e) = tokio::fs::create_dir_all(&dest_dir).await {
        return (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("创建接收目录失败: {e}"),
        )
            .into_response();
    }

    let item_id = Uuid::new_v4().to_string();
    let part_path = dest_dir.join(format!(".muse_upload_{}.part", Uuid::new_v4().simple()));

    // Declare progress_guard BEFORE part_file so Rust drops part_file (closing the Windows
    // handle) before progress_guard removes the temporary .part file on error or cancellation.
    let mut progress_guard = file_transfer::ActiveTransferGuard::start(
        Arc::clone(&state),
        file_transfer::FileTransferProgress {
            transfer_id: Uuid::new_v4().to_string(),
            item_id: item_id.clone(),
            direction: file_transfer::FileTransferDirection::PhoneToPc,
            mode: file_transfer::FileTransferMode::PhoneUpload,
            file_name: clean_name.clone(),
            mime_type: mime_type.clone(),
            peer_device_name: device_name.clone(),
            bytes_transferred: 0,
            total_bytes: expected_size.unwrap_or(0),
            speed_bps: 0,
            started_at: Utc::now().timestamp_millis(),
        },
        Some(part_path.clone()),
    );

    let mut part_file = match tokio::fs::File::create(&part_path).await {
        Ok(f) => f,
        Err(e) => {
            return (
                StatusCode::INTERNAL_SERVER_ERROR,
                format!("创建临时文件失败: {e}"),
            )
                .into_response();
        }
    };

    let mut data_stream = body.into_data_stream();
    let mut hasher = Sha256::new();
    let mut received: u64 = 0;

    while let Some(chunk_res) = data_stream.next().await {
        let Ok(chunk) = chunk_res else {
            return (StatusCode::BAD_REQUEST, "文件上传流中断").into_response();
        };
        if let Err(e) = part_file.write_all(&chunk).await {
            return (
                StatusCode::INTERNAL_SERVER_ERROR,
                format!("写入文件失败: {e}"),
            )
                .into_response();
        }
        hasher.update(&chunk);
        received = received.saturating_add(chunk.len() as u64);
        progress_guard.record_bytes(chunk.len() as u64, received);
    }

    if let Err(e) = part_file.flush().await {
        return (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("刷新文件缓冲失败: {e}"),
        )
            .into_response();
    }
    drop(part_file);

    if let Some(exp) = expected_size {
        if received != exp {
            return (
                StatusCode::BAD_REQUEST,
                format!("文件大小校验失败（预期 {exp}，实际 {received}）"),
            )
                .into_response();
        }
    }

    let actual_sha: String = hasher
        .finalize()
        .iter()
        .map(|b| format!("{b:02x}"))
        .collect();
    if let Some(ref exp_sha) = expected_sha {
        if &actual_sha != exp_sha {
            return (StatusCode::BAD_REQUEST, "文件 SHA-256 校验失败").into_response();
        }
    }

    let final_path = file_transfer::unique_dest_path(&dest_dir, &clean_name);
    let final_name = final_path
        .file_name()
        .and_then(|s| s.to_str())
        .unwrap_or(&clean_name)
        .to_string();
    if let Err(e) = tokio::fs::rename(&part_path, &final_path).await {
        return (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("保存文件失败: {e}"),
        )
            .into_response();
    }
    progress_guard.disarm_cleanup();

    let transfer_id = progress_guard.transfer_id().to_string();
    let item = file_transfer::record_received_upload(
        &state,
        item_id,
        Some(&transfer_id),
        batch_id,
        batch_count,
        batch_index,
        final_path,
        final_name,
        received,
        mime_type,
        actual_sha,
        device_key,
        device_name,
    );
    progress_guard.mark_finished_without_emit();
    (StatusCode::OK, Json(item)).into_response()
}

async fn api_android_update(
    headers: HeaderMap,
    Query(q): Query<WsTokenQuery>,
    State(state): State<Arc<AppState>>,
) -> impl IntoResponse {
    if !is_authorized_device_token(&headers, q.token.as_deref(), &state) {
        return unauthorized_with_server_id(&state, "设备未授权或令牌已撤销");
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
        return unauthorized_with_server_id(&state, "设备未授权或令牌已撤销");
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

    let matched_idx = if !clean_key.is_empty() {
        devices
            .iter()
            .position(|d| d.client_key == clean_key)
            .or_else(|| {
                devices.iter().position(|d| {
                    d.platform == platform
                        && (d.effective_model_name() == clean_name || d.name == clean_name)
                })
            })
    } else {
        devices.iter().position(|d| {
            d.platform == platform
                && (d.effective_model_name() == clean_name || d.name == clean_name)
        })
    };

    let kept_id = if let Some(idx) = matched_idx {
        let entry = &mut devices[idx];
        if !clean_key.is_empty() {
            entry.client_key = clean_key.clone();
        }
        entry.model_name = clean_name.clone();
        entry.name = entry.effective_display_name();
        entry.token = new_token.clone();
        entry.last_seen_at = now.to_string();
        entry.id.clone()
    } else {
        let id = Uuid::new_v4().to_string();
        devices.push(PairedDevice {
            id: id.clone(),
            client_key: clean_key.clone(),
            name: clean_name.clone(),
            model_name: clean_name.clone(),
            custom_name: None,
            platform: platform.clone(),
            token: new_token.clone(),
            paired_at: now.to_string(),
            last_seen_at: now.to_string(),
        });
        id
    };

    devices.retain(|d| {
        d.id == kept_id
            || !((!clean_key.is_empty() && d.client_key == clean_key)
                || (d.platform == platform
                    && (d.effective_model_name() == clean_name || d.name == clean_name)))
    });

    (kept_id, new_token)
}

async fn api_auth_verify(
    headers: HeaderMap,
    Query(q): Query<WsTokenQuery>,
    State(state): State<Arc<AppState>>,
) -> impl IntoResponse {
    let candidate = extract_bearer_token(&headers)
        .or_else(|| q.token.filter(|s| !s.trim().is_empty()))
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
            "serverId": cfg.server_id,
            "serverName": cfg.server_name,
        }))
    } else {
        Json(serde_json::json!({ "valid": false }))
    }
}

pub fn issue_device_credentials(
    state: &AppState,
    client_key: &str,
    device_name: &str,
    platform: DevicePlatform,
) -> ApprovedPairCredentials {
    let now = Utc::now().to_rfc3339();
    let (lan_ips, tailscale_ip) = list_local_ips();
    let (device_id, device_token, server_id, server_name, port, remote_url) = {
        let mut cfg = state.config.write().unwrap();
        let (id, token) = upsert_paired_device(
            &mut cfg.paired_devices,
            client_key,
            device_name,
            platform,
            &now,
        );
        let is_first = cfg.paired_devices.len() == 1;
        let effective_key = cfg
            .paired_devices
            .iter()
            .find(|d| d.id == id)
            .map(|d| d.effective_key())
            .unwrap_or_else(|| format!("dev-{id}"));
        clipboard::init_route_for_new_device(&mut cfg, &effective_key, is_first);
        let _ = save_config(&cfg);
        (
            id,
            token,
            cfg.server_id.clone(),
            cfg.server_name.clone(),
            cfg.port,
            cfg.remote_url.clone(),
        )
    };

    state.emit_ui_event("devices-updated");
    clipboard::broadcast_clipboard_state(state);

    ApprovedPairCredentials {
        device_id,
        device_token,
        server_id,
        server_name,
        port,
        lan_ips,
        tailscale_ip,
        remote_url,
        protocol_version: PROTOCOL_VERSION,
    }
}

async fn api_pair_exchange(
    headers: HeaderMap,
    State(state): State<Arc<AppState>>,
    Json(req): Json<PairExchangeReq>,
) -> impl IntoResponse {
    {
        let cfg = state.config.read().unwrap();
        if cfg.block_remote_pairing && is_proxied_request(&headers) {
            return (
                StatusCode::FORBIDDEN,
                "已开启公网安全保护：禁止通过公网/反代进行首次配对，请先在局域网或 USB 完成配对",
            )
                .into_response();
        }
    }
    let pairing = state.pairing.read().unwrap().clone();
    if pairing.expires_at < Utc::now() {
        return (StatusCode::GONE, "配对码已过期，请在 PC 端刷新").into_response();
    }
    if req.code.trim().to_uppercase() != pairing.code {
        return (StatusCode::UNAUTHORIZED, "配对码错误").into_response();
    }

    let creds = issue_device_credentials(&state, &req.client_key, &req.device_name, req.platform);
    state.rotate_pairing();

    let mut resp_headers = HeaderMap::new();
    let cookie = format!(
        "muse_helm_token={}; Path=/; Max-Age=31536000; SameSite=Lax",
        creds.device_token
    );
    if let Ok(hv) = HeaderValue::from_str(&cookie) {
        resp_headers.insert(SET_COOKIE, hv);
    }

    (StatusCode::OK, resp_headers, Json(creds)).into_response()
}

fn extract_poll_secret(headers: &HeaderMap, query_secret: Option<&str>) -> Option<String> {
    headers
        .get("x-muse-poll-secret")
        .and_then(|v| v.to_str().ok())
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_string)
        .or_else(|| {
            query_secret
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .map(str::to_string)
        })
}

async fn api_pair_request(
    ConnectInfo(addr): ConnectInfo<SocketAddr>,
    headers: HeaderMap,
    State(state): State<Arc<AppState>>,
    Json(req): Json<PairRequestCreateReq>,
) -> impl IntoResponse {
    let (transport, peer_ip) = classify_connection_transport(addr, &headers);
    if !matches!(transport, ConnectionTransport::Usb | ConnectionTransport::Lan) {
        return (
            StatusCode::FORBIDDEN,
            "仅支持局域网或 USB 直连发起弹窗确认，跨网请使用扫码或配对码",
        )
            .into_response();
    }

    state.prune_expired_pair_requests();
    let now = Utc::now();
    let clean_key = req.client_key.trim().to_string();
    let clean_name = if req.device_name.trim().is_empty() {
        "Android 手机".to_string()
    } else {
        req.device_name.trim().chars().take(64).collect()
    };

    {
        let cooldowns = state.pair_reject_cooldowns.lock().unwrap();
        let blocked = (!clean_key.is_empty()
            && cooldowns.get(&clean_key).map(|t| *t > now).unwrap_or(false))
            || cooldowns
                .get(&peer_ip)
                .map(|t| *t > now)
                .unwrap_or(false);
        if blocked {
            return (StatusCode::TOO_MANY_REQUESTS, "电脑端刚才已拒绝连接，请稍后再试")
                .into_response();
        }
    }

    let (server_id, server_name) = {
        let cfg = state.config.read().unwrap();
        (cfg.server_id.clone(), cfg.server_name.clone())
    };
    let expires_at = now + chrono::Duration::seconds(60);

    let (request_id, poll_secret, verify_code) = {
        let mut map = state.pending_pair_requests.lock().unwrap();
        let existing_id = map
            .values()
            .find(|r| {
                r.status == PairRequestStatus::Pending
                    && r.expires_at > now
                    && ((!clean_key.is_empty() && r.client_key == clean_key)
                        || (clean_key.is_empty()
                            && r.peer_ip == peer_ip
                            && r.device_name == clean_name))
            })
            .map(|r| r.id.clone());

        if let Some(eid) = existing_id {
            let rec = map.get_mut(&eid).unwrap();
            rec.device_name = clean_name.clone();
            rec.transport = transport;
            rec.peer_ip = peer_ip;
            rec.expires_at = expires_at;
            rec.poll_secret = Uuid::new_v4().simple().to_string();
            (rec.id.clone(), rec.poll_secret.clone(), rec.verify_code.clone())
        } else {
            let active_pending = map
                .values()
                .filter(|r| r.status == PairRequestStatus::Pending && r.expires_at > now)
                .count();
            if active_pending >= 3 {
                return (
                    StatusCode::TOO_MANY_REQUESTS,
                    "电脑端待确认的配对请求过多，请先处理当前弹窗",
                )
                    .into_response();
            }
            let id = Uuid::new_v4().to_string();
            let secret = Uuid::new_v4().simple().to_string();
            let code_num = (Uuid::new_v4().as_u128() % 10_000) as u32;
            let verify_code = format!("{code_num:04}");
            let (notify_tx, _) = tokio::sync::watch::channel(PairRequestStatus::Pending);
            map.insert(
                id.clone(),
                PendingPairRequestRecord {
                    id: id.clone(),
                    poll_secret: secret.clone(),
                    client_key: clean_key,
                    device_name: clean_name,
                    platform: req.platform,
                    transport,
                    peer_ip,
                    verify_code: verify_code.clone(),
                    created_at: now,
                    expires_at,
                    status: PairRequestStatus::Pending,
                    credentials: None,
                    notify_tx,
                },
            );
            (id, secret, verify_code)
        }
    };

    state.emit_ui_event("pair-request-incoming");

    Json(serde_json::json!({
        "requestId": request_id,
        "pollSecret": poll_secret,
        "verifyCode": verify_code,
        "serverId": server_id,
        "serverName": server_name,
        "expiresInSec": 60,
    }))
    .into_response()
}

async fn api_pair_request_status(
    headers: HeaderMap,
    AxumPath(id): AxumPath<String>,
    Query(q): Query<PairRequestPollQuery>,
    State(state): State<Arc<AppState>>,
) -> impl IntoResponse {
    let Some(secret) = extract_poll_secret(&headers, q.secret.as_deref()) else {
        return (StatusCode::FORBIDDEN, "缺少配对请求凭据").into_response();
    };
    state.prune_expired_pair_requests();

    let wait_rx = {
        let map = state.pending_pair_requests.lock().unwrap();
        let Some(rec) = map.get(&id) else {
            return (StatusCode::NOT_FOUND, "配对请求不存在或已失效").into_response();
        };
        if rec.poll_secret != secret {
            return (StatusCode::FORBIDDEN, "配对请求凭据不匹配").into_response();
        }
        if rec.status == PairRequestStatus::Pending {
            let rem_ms = (rec.expires_at - Utc::now()).num_milliseconds().max(0) as u64;
            let req_wait = q.wait_ms.unwrap_or(15_000).min(15_000).min(rem_ms);
            if req_wait > 0 {
                Some((rec.notify_tx.subscribe(), std::time::Duration::from_millis(req_wait)))
            } else {
                None
            }
        } else {
            None
        }
    };

    if let Some((mut rx, dur)) = wait_rx {
        let _ = tokio::time::timeout(dur, rx.changed()).await;
        state.prune_expired_pair_requests();
    }

    let mut map = state.pending_pair_requests.lock().unwrap();
    let Some(rec) = map.get_mut(&id) else {
        return (StatusCode::NOT_FOUND, "配对请求不存在或已失效").into_response();
    };
    if rec.poll_secret != secret {
        return (StatusCode::FORBIDDEN, "配对请求凭据不匹配").into_response();
    }

    match rec.status {
        PairRequestStatus::Pending => {
            let remaining = (rec.expires_at - Utc::now()).num_seconds().max(0);
            Json(serde_json::json!({
                "status": "pending",
                "remainingSec": remaining,
            }))
            .into_response()
        }
        PairRequestStatus::Approved => {
            let creds = rec.credentials.take();
            map.remove(&id);
            let Some(creds) = creds else {
                return (StatusCode::GONE, "配对凭据已被领取").into_response();
            };
            let mut resp_headers = HeaderMap::new();
            let cookie = format!(
                "muse_helm_token={}; Path=/; Max-Age=31536000; SameSite=Lax",
                creds.device_token
            );
            if let Ok(hv) = HeaderValue::from_str(&cookie) {
                resp_headers.insert(SET_COOKIE, hv);
            }
            (
                StatusCode::OK,
                resp_headers,
                Json(serde_json::json!({
                    "status": "approved",
                    "deviceId": creds.device_id,
                    "deviceToken": creds.device_token,
                    "serverId": creds.server_id,
                    "serverName": creds.server_name,
                    "port": creds.port,
                    "lanIps": creds.lan_ips,
                    "tailscaleIp": creds.tailscale_ip,
                    "remoteUrl": creds.remote_url,
                    "protocolVersion": creds.protocol_version,
                })),
            )
                .into_response()
        }
        PairRequestStatus::Rejected => {
            map.remove(&id);
            Json(serde_json::json!({ "status": "rejected" })).into_response()
        }
        PairRequestStatus::Cancelled => {
            map.remove(&id);
            Json(serde_json::json!({ "status": "cancelled" })).into_response()
        }
        PairRequestStatus::Expired => {
            map.remove(&id);
            Json(serde_json::json!({ "status": "expired" })).into_response()
        }
    }
}

async fn api_pair_request_cancel(
    headers: HeaderMap,
    AxumPath(id): AxumPath<String>,
    Query(q): Query<PairRequestPollQuery>,
    State(state): State<Arc<AppState>>,
) -> impl IntoResponse {
    let Some(secret) = extract_poll_secret(&headers, q.secret.as_deref()) else {
        return (StatusCode::FORBIDDEN, "缺少配对请求凭据").into_response();
    };
    let changed = {
        let mut map = state.pending_pair_requests.lock().unwrap();
        let Some(rec) = map.get_mut(&id) else {
            return Json(serde_json::json!({ "ok": true })).into_response();
        };
        if rec.poll_secret != secret {
            return (StatusCode::FORBIDDEN, "配对请求凭据不匹配").into_response();
        }
        if rec.status == PairRequestStatus::Pending {
            rec.status = PairRequestStatus::Cancelled;
            let _ = rec.notify_tx.send(PairRequestStatus::Cancelled);
            true
        } else {
            false
        }
    };
    if changed {
        state.emit_ui_event("pair-request-updated");
    }
    Json(serde_json::json!({ "ok": true })).into_response()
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
    let is_loopback = is_direct_loopback(addr, &headers);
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
    state.broadcast_event(
        "notify.push",
        serde_json::to_value(&payload).unwrap_or_default(),
    );
    (
        StatusCode::OK,
        Json(serde_json::json!({ "ok": true, "id": payload.id })),
    )
        .into_response()
}

#[derive(Deserialize)]
struct WsTokenQuery {
    token: Option<String>,
}

struct ConnectedClientMeta {
    conn_id: String,
    device_id: String,
    device_key: String,
    device_name: String,
    screen: Option<DeviceScreenInfo>,
}

async fn ws_console_upgrade(
    ConnectInfo(addr): ConnectInfo<SocketAddr>,
    headers: HeaderMap,
    ws: WebSocketUpgrade,
    Query(q): Query<WsTokenQuery>,
    State(state): State<Arc<AppState>>,
) -> impl IntoResponse {
    let (transport, peer_ip) = classify_connection_transport(addr, &headers);
    let token = extract_bearer_token(&headers)
        .or_else(|| q.token.filter(|s| !s.trim().is_empty()))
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
                (d.id.clone(), d.effective_key(), d.effective_display_name())
            });
        if found.is_some() {
            let _ = save_config(&cfg);
        }
        found
    };

    let Some((device_id, device_key, device_name)) = matched_device else {
        return unauthorized_with_server_id(&state, "设备未授权或令牌已撤销");
    };

    ws.on_upgrade(move |socket| {
        handle_console_ws(
            socket,
            state,
            device_id,
            device_key,
            device_name,
            transport,
            peer_ip,
        )
    })
    .into_response()
}

async fn handle_console_ws(
    socket: WebSocket,
    state: Arc<AppState>,
    device_id: String,
    device_key: String,
    device_name: String,
    transport: ConnectionTransport,
    peer_ip: String,
) {
    let conn_id = Uuid::new_v4().to_string();
    let (mut ws_tx, mut ws_rx) = socket.split();
    let (direct_tx, mut direct_rx) = mpsc::unbounded_channel::<String>();
    let (close_tx, mut close_rx) = tokio::sync::watch::channel(false);

    state.register_console_client(ConsoleClientHandle {
        conn_id: conn_id.clone(),
        device_id: device_id.clone(),
        device_key: device_key.clone(),
        device_name: device_name.clone(),
        screen: None,
        transport,
        peer_ip,
        connected_at: Utc::now().timestamp_millis(),
        tx: direct_tx.clone(),
        close_tx,
    });

    // Immediately push personalized state snapshot for this device
    send_direct(
        &direct_tx,
        "state.snapshot",
        state.snapshot_payload_for_device(&device_key),
    );

    let send_task = tokio::spawn(async move {
        while let Some(msg) = direct_rx.recv().await {
            if ws_tx.send(Message::Text(msg.into())).await.is_err() {
                break;
            }
        }
    });

    let mut client_meta = ConnectedClientMeta {
        conn_id: conn_id.clone(),
        device_id,
        device_key,
        device_name,
        screen: None,
    };
    let mut voice_sessions: HashMap<u32, ActiveVoiceSession> = HashMap::new();
    let mut held_mouse_buttons: HashSet<String> = HashSet::new();

    loop {
        let frame_opt = tokio::select! {
            res = close_rx.changed() => {
                if res.is_ok() && *close_rx.borrow() {
                    break;
                }
                continue;
            }
            next = ws_rx.next() => next,
        };
        let Some(Ok(frame)) = frame_opt else {
            break;
        };
        match frame {
            Message::Text(txt) => {
                handle_console_json(
                    &state,
                    &mut client_meta,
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
    state.unregister_console_client(&conn_id);
    clipboard::broadcast_clipboard_state(&state);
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
    if err.contains("UIPI") {
        let fg = input::query_foreground_info();
        send_direct(
            tx,
            "input.blocked_uipi",
            serde_json::json!({
                "foregroundApp": fg.process_name,
                "message": err,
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

fn ensure_device_layout_mut<'a>(
    cfg: &'a mut crate::config::AppConfig,
    device_key: &str,
    device_name: &str,
    screen: Option<DeviceScreenInfo>,
) -> &'a mut crate::layout::DeviceLayoutProfile {
    if !cfg.device_layouts.contains_key(device_key) {
        let prof = new_device_profile_from_template(
            device_key,
            device_name,
            screen,
            &cfg.default_device_layout,
        );
        cfg.device_layouts.insert(device_key.to_string(), prof);
    }
    cfg.device_layouts.get_mut(device_key).unwrap()
}

/// Applies mobile single-canvas edit with optimistic revision checking and validation.
fn apply_mobile_canvas_update(
    cfg: &mut crate::config::AppConfig,
    device_key: &str,
    device_name: &str,
    screen: Option<DeviceScreenInfo>,
    base_revision: u64,
    page_id: &str,
    orientation: &str,
    widgets: Vec<WidgetInstance>,
) -> Result<(), String> {
    let current_rev = cfg
        .device_layouts
        .get(device_key)
        .map(|p| p.layout_revision)
        .unwrap_or(0);
    if current_rev != 0 && base_revision != current_rev {
        return Err("REVISION_CONFLICT".to_string());
    }
    let is_landscape = orientation == "landscape";
    let mut next = cfg.clone();
    let prof = ensure_device_layout_mut(&mut next, device_key, device_name, screen);
    let page = prof
        .pages
        .iter_mut()
        .find(|p| p.id == page_id)
        .ok_or_else(|| format!("未找到目标页面: {page_id}"))?;
    let target_canvas = if is_landscape {
        &mut page.landscape
    } else {
        &mut page.portrait
    };
    let candidate = PageCanvas {
        cols: target_canvas.cols,
        rows: target_canvas.rows,
        widgets,
    };
    validate_canvas(&candidate, is_landscape)?;
    *target_canvas = candidate;
    prof.layout_revision = prof.layout_revision.saturating_add(1);
    prof.updated_at = Utc::now().to_rfc3339();
    *cfg = next;
    Ok(())
}

/// Applies mobile pages list update (reorder / add from template / remove / update flags).
fn apply_mobile_pages_update(
    cfg: &mut crate::config::AppConfig,
    device_key: &str,
    device_name: &str,
    screen: Option<DeviceScreenInfo>,
    base_revision: u64,
    pages: Vec<WorkspacePage>,
) -> Result<(), String> {
    let current_rev = cfg
        .device_layouts
        .get(device_key)
        .map(|p| p.layout_revision)
        .unwrap_or(0);
    if current_rev != 0 && base_revision != current_rev {
        return Err("REVISION_CONFLICT".to_string());
    }
    validate_pages(&pages)?;
    let mut next = cfg.clone();
    let prof = ensure_device_layout_mut(&mut next, device_key, device_name, screen);
    prof.active_page_id = ensure_valid_active_page_id(&pages, &prof.active_page_id);
    prof.pages = pages;
    prof.layout_revision = prof.layout_revision.saturating_add(1);
    prof.updated_at = Utc::now().to_rfc3339();
    *cfg = next;
    Ok(())
}

/// Applies one-click phone-to-new-PC full bundle push (pages + associated macro groups + settings).
fn apply_phone_bundle_push(
    cfg: &mut crate::config::AppConfig,
    device_key: &str,
    device_name: &str,
    screen: Option<DeviceScreenInfo>,
    pages: Vec<WorkspacePage>,
    incoming_macro_groups: Vec<MacroGroup>,
    active_page_id: Option<String>,
    auto_switch_pages: Option<bool>,
    set_as_default_template: bool,
) -> Result<bool, String> {
    validate_pages(&pages)?;
    let mut next = cfg.clone();
    let macros_changed = !incoming_macro_groups.is_empty();
    if macros_changed {
        merge_macro_groups(&mut next.macro_groups, &incoming_macro_groups);
    }

    let prev_rev = next
        .device_layouts
        .get(device_key)
        .map(|p| p.layout_revision)
        .unwrap_or(0);
    let resolved_active = ensure_valid_active_page_id(
        &pages,
        active_page_id
            .as_deref()
            .unwrap_or(pages.first().map(|p| p.id.as_str()).unwrap_or("vibe-coding")),
    );
    let resolved_auto = auto_switch_pages.unwrap_or(true);

    let profile = crate::layout::DeviceLayoutProfile {
        device_key: device_key.to_string(),
        device_name: if device_name.trim().is_empty() {
            "未命名设备".to_string()
        } else {
            device_name.trim().to_string()
        },
        screen,
        layout_revision: prev_rev.saturating_add(1),
        auto_switch_pages: resolved_auto,
        active_page_id: resolved_active.clone(),
        pages: pages.clone(),
        updated_at: Utc::now().to_rfc3339(),
    };
    next.device_layouts.insert(device_key.to_string(), profile);

    if set_as_default_template {
        next.default_device_layout = DeviceLayoutTemplate {
            auto_switch_pages: resolved_auto,
            active_page_id: resolved_active,
            pages,
        };
    }

    *cfg = next;
    Ok(macros_changed)
}

/// Deep-copies another phone's layout (or `__default__`) into `target_device_key`.
pub fn apply_clone_device_layout(
    cfg: &mut crate::config::AppConfig,
    source_device_key: &str,
    target_device_key: &str,
    target_device_name: &str,
    target_screen: Option<DeviceScreenInfo>,
) -> Result<(), String> {
    let (src_pages, src_active, src_auto) = if source_device_key == DEFAULT_TEMPLATE_KEY {
        (
            cfg.default_device_layout.pages.clone(),
            cfg.default_device_layout.active_page_id.clone(),
            cfg.default_device_layout.auto_switch_pages,
        )
    } else {
        let src = cfg
            .device_layouts
            .get(source_device_key)
            .ok_or_else(|| format!("未找到源设备布局: {source_device_key}"))?;
        (
            src.pages.clone(),
            src.active_page_id.clone(),
            src.auto_switch_pages,
        )
    };
    validate_pages(&src_pages)?;

    if target_device_key == DEFAULT_TEMPLATE_KEY {
        cfg.default_device_layout = DeviceLayoutTemplate {
            auto_switch_pages: src_auto,
            active_page_id: ensure_valid_active_page_id(&src_pages, &src_active),
            pages: src_pages,
        };
        return Ok(());
    }

    let prev_rev = cfg
        .device_layouts
        .get(target_device_key)
        .map(|p| p.layout_revision)
        .unwrap_or(0);
    let kept_name = cfg
        .device_layouts
        .get(target_device_key)
        .map(|p| p.device_name.clone())
        .filter(|s| !s.trim().is_empty())
        .unwrap_or_else(|| {
            if target_device_name.trim().is_empty() {
                "未命名设备".to_string()
            } else {
                target_device_name.trim().to_string()
            }
        });
    let kept_screen = target_screen.or_else(|| {
        cfg.device_layouts
            .get(target_device_key)
            .and_then(|p| p.screen.clone())
    });

    cfg.device_layouts.insert(
        target_device_key.to_string(),
        crate::layout::DeviceLayoutProfile {
            device_key: target_device_key.to_string(),
            device_name: kept_name,
            screen: kept_screen,
            layout_revision: prev_rev.saturating_add(1),
            auto_switch_pages: src_auto,
            active_page_id: ensure_valid_active_page_id(&src_pages, &src_active),
            pages: src_pages,
            updated_at: Utc::now().to_rfc3339(),
        },
    );
    Ok(())
}

async fn handle_console_json(
    state: &Arc<AppState>,
    meta: &mut ConnectedClientMeta,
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
        "hello" => {
            let incoming_key = payload
                .get("clientKey")
                .and_then(|v| v.as_str())
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .map(str::to_string);
            let incoming_name = payload
                .get("deviceName")
                .and_then(|v| v.as_str())
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .map(str::to_string);
            let incoming_screen = payload
                .get("screen")
                .and_then(|v| serde_json::from_value::<DeviceScreenInfo>(v.clone()).ok())
                .filter(|s| s.width_dp > 100.0 && s.height_dp > 100.0 && s.aspect_ratio > 0.4);
            let incoming_transport = payload
                .get("transport")
                .and_then(|v| v.as_str())
                .and_then(|s| match s.trim().to_ascii_lowercase().as_str() {
                    "tailscale" => Some(ConnectionTransport::Tailscale),
                    "remote" | "remote_wss" => Some(ConnectionTransport::Remote),
                    _ => None,
                });

            if let Some(k) = incoming_key {
                meta.device_key = k;
            }
            if let Some(scr) = incoming_screen.clone() {
                meta.screen = Some(scr);
            }

            // Persist clientKey / modelName / screen metadata while preserving any Windows custom_name
            {
                let mut cfg = state.config.write().unwrap();
                let mut dirty = false;
                if let Some(dev) = cfg.paired_devices.iter_mut().find(|d| d.id == meta.device_id) {
                    if dev.client_key != meta.device_key && !meta.device_key.starts_with("dev-") {
                        dev.client_key = meta.device_key.clone();
                        dirty = true;
                    }
                    if let Some(ref model) = incoming_name {
                        if dev.model_name != *model {
                            dev.model_name = model.clone();
                            dirty = true;
                        }
                    }
                    let effective_name = dev.effective_display_name();
                    if dev.name != effective_name {
                        dev.name = effective_name.clone();
                        dirty = true;
                    }
                    meta.device_name = effective_name;
                } else if let Some(n) = incoming_name.clone() {
                    meta.device_name = n;
                }
                if let Some(prof) = cfg.device_layouts.get_mut(&meta.device_key) {
                    if prof.device_name != meta.device_name {
                        prof.device_name = meta.device_name.clone();
                        dirty = true;
                    }
                    if let Some(ref scr) = meta.screen {
                        if prof.screen.as_ref() != Some(scr) {
                            prof.screen = Some(scr.clone());
                            dirty = true;
                        }
                    }
                }
                if clipboard::ensure_clipboard_routes(&mut cfg) {
                    dirty = true;
                }
                if dirty {
                    let _ = save_config(&cfg);
                }
            }

            {
                let mut clients = state.console_clients.write().unwrap();
                if let Some(c) = clients.get_mut(&meta.conn_id) {
                    c.device_key = meta.device_key.clone();
                    c.device_name = meta.device_name.clone();
                    c.screen = meta.screen.clone();
                    // Allow client hint to disambiguate local port-forwarders (e.g., tsnet inbound -> 127.0.0.1)
                    if c.transport == ConnectionTransport::Usb {
                        if let Some(hint) = incoming_transport {
                            c.transport = hint;
                        }
                    }
                }
            }

            // Tear down any superseded zombie socket for the same deviceKey (e.g. after Wi-Fi/USB upgrade)
            state.replace_stale_connections(&meta.device_key, &meta.conn_id);
            state.emit_ui_event("devices-updated");
            clipboard::broadcast_clipboard_state(state);
            send_direct(
                tx,
                "state.snapshot",
                state.snapshot_payload_for_device(&meta.device_key),
            );
            file_transfer::flush_queued_batches_for_device(state, &meta.device_key);
        }
        "state.request" => {
            send_direct(
                tx,
                "state.snapshot",
                state.snapshot_payload_for_device(&meta.device_key),
            );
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
        "page.select" => {
            let page_id = payload
                .get("pageId")
                .and_then(|v| v.as_str())
                .unwrap_or("")
                .to_string();
            if page_id.is_empty() {
                return;
            }
            let updated = {
                let mut cfg = state.config.write().unwrap();
                let mut next = cfg.clone();
                let prof = ensure_device_layout_mut(
                    &mut next,
                    &meta.device_key,
                    &meta.device_name,
                    meta.screen.clone(),
                );
                if prof.pages.iter().any(|p| p.id == page_id) {
                    prof.active_page_id = page_id;
                    prof.updated_at = Utc::now().to_rfc3339();
                    let ok = save_config(&next).is_ok();
                    if ok {
                        *cfg = next;
                    }
                    ok
                } else {
                    false
                }
            };
            if updated {
                state.notify_device_layout_updated(&meta.device_key, "page_select", None);
            }
        }
        "page.set_auto_switch" => {
            let enabled = payload
                .get("enabled")
                .and_then(|v| v.as_bool())
                .unwrap_or(true);
            let updated = {
                let mut cfg = state.config.write().unwrap();
                let mut next = cfg.clone();
                let prof = ensure_device_layout_mut(
                    &mut next,
                    &meta.device_key,
                    &meta.device_name,
                    meta.screen.clone(),
                );
                prof.auto_switch_pages = enabled;
                prof.updated_at = Utc::now().to_rfc3339();
                let ok = save_config(&next).is_ok();
                if ok {
                    *cfg = next;
                }
                ok
            };
            if updated {
                state.notify_device_layout_updated(&meta.device_key, "auto_switch_toggle", None);
            }
        }
        "layout.update_canvas" => {
            let base_rev = payload
                .get("baseRevision")
                .and_then(|v| v.as_u64())
                .unwrap_or(0);
            let page_id = payload
                .get("pageId")
                .and_then(|v| v.as_str())
                .unwrap_or("")
                .to_string();
            let orientation = payload
                .get("orientation")
                .and_then(|v| v.as_str())
                .unwrap_or("portrait")
                .to_string();
            let widgets: Vec<WidgetInstance> = payload
                .get("widgets")
                .cloned()
                .and_then(|v| serde_json::from_value(v).ok())
                .unwrap_or_default();

            let res = {
                let mut cfg = state.config.write().unwrap();
                let r = apply_mobile_canvas_update(
                    &mut cfg,
                    &meta.device_key,
                    &meta.device_name,
                    meta.screen.clone(),
                    base_rev,
                    &page_id,
                    &orientation,
                    widgets,
                );
                if r.is_ok() {
                    let _ = save_config(&cfg);
                }
                r
            };
            match res {
                Ok(()) => {
                    state.notify_device_layout_updated(&meta.device_key, "mobile_edit", None);
                }
                Err(e) if e == "REVISION_CONFLICT" => {
                    send_direct(
                        tx,
                        "layout.updated",
                        state.layout_updated_payload_for_device(
                            &meta.device_key,
                            "revision_conflict",
                            None,
                        ),
                    );
                }
                Err(e) => {
                    send_direct(
                        tx,
                        "error",
                        serde_json::json!({ "code": "LAYOUT_INVALID", "message": e }),
                    );
                }
            }
        }
        "layout.update_pages" => {
            let base_rev = payload
                .get("baseRevision")
                .and_then(|v| v.as_u64())
                .unwrap_or(0);
            let pages: Vec<WorkspacePage> = payload
                .get("pages")
                .cloned()
                .and_then(|v| serde_json::from_value(v).ok())
                .unwrap_or_default();

            let res = {
                let mut cfg = state.config.write().unwrap();
                let r = apply_mobile_pages_update(
                    &mut cfg,
                    &meta.device_key,
                    &meta.device_name,
                    meta.screen.clone(),
                    base_rev,
                    pages,
                );
                if r.is_ok() {
                    let _ = save_config(&cfg);
                }
                r
            };
            match res {
                Ok(()) => {
                    state.notify_device_layout_updated(&meta.device_key, "mobile_edit", None);
                }
                Err(e) if e == "REVISION_CONFLICT" => {
                    send_direct(
                        tx,
                        "layout.updated",
                        state.layout_updated_payload_for_device(
                            &meta.device_key,
                            "revision_conflict",
                            None,
                        ),
                    );
                }
                Err(e) => {
                    send_direct(
                        tx,
                        "error",
                        serde_json::json!({ "code": "LAYOUT_INVALID", "message": e }),
                    );
                }
            }
        }
        "layout.push_bundle" => {
            let pages: Vec<WorkspacePage> = payload
                .get("pages")
                .cloned()
                .and_then(|v| serde_json::from_value(v).ok())
                .unwrap_or_default();
            let macro_groups: Vec<MacroGroup> = payload
                .get("macroGroups")
                .cloned()
                .and_then(|v| serde_json::from_value(v).ok())
                .unwrap_or_default();
            let active_page_id = payload
                .get("activePageId")
                .and_then(|v| v.as_str())
                .map(str::to_string);
            let auto_switch_pages = payload.get("autoSwitchPages").and_then(|v| v.as_bool());
            let set_as_default = payload
                .get("setAsDefaultTemplate")
                .and_then(|v| v.as_bool())
                .unwrap_or(false);

            let res = {
                let mut cfg = state.config.write().unwrap();
                let r = apply_phone_bundle_push(
                    &mut cfg,
                    &meta.device_key,
                    &meta.device_name,
                    meta.screen.clone(),
                    pages,
                    macro_groups,
                    active_page_id,
                    auto_switch_pages,
                    set_as_default,
                );
                if r.is_ok() {
                    let _ = save_config(&cfg);
                }
                r
            };
            match res {
                Ok(macros_changed) => {
                    if macros_changed {
                        state.notify_all_devices_layout_updated("bundle_push");
                    } else {
                        state.notify_device_layout_updated(&meta.device_key, "bundle_push", None);
                    }
                }
                Err(e) => {
                    send_direct(
                        tx,
                        "error",
                        serde_json::json!({ "code": "BUNDLE_SYNC_ERROR", "message": e }),
                    );
                }
            }
        }
        "layout.accept_server_default" => {
            let ok = {
                let mut cfg = state.config.write().unwrap();
                let mut next = cfg.clone();
                let _ = ensure_device_layout_mut(
                    &mut next,
                    &meta.device_key,
                    &meta.device_name,
                    meta.screen.clone(),
                );
                let saved = save_config(&next).is_ok();
                if saved {
                    *cfg = next;
                }
                saved
            };
            if ok {
                state.notify_device_layout_updated(&meta.device_key, "accept_default", None);
            }
        }
        "layout.clone_from_device" => {
            let source_key = payload
                .get("sourceDeviceKey")
                .and_then(|v| v.as_str())
                .unwrap_or(DEFAULT_TEMPLATE_KEY)
                .to_string();
            let res = {
                let mut cfg = state.config.write().unwrap();
                let mut next = cfg.clone();
                let r = apply_clone_device_layout(
                    &mut next,
                    &source_key,
                    &meta.device_key,
                    &meta.device_name,
                    meta.screen.clone(),
                );
                if r.is_ok() {
                    let _ = save_config(&next);
                    *cfg = next;
                }
                r
            };
            match res {
                Ok(()) => {
                    state.notify_device_layout_updated(&meta.device_key, "cloned", None);
                }
                Err(e) => {
                    send_direct(
                        tx,
                        "error",
                        serde_json::json!({ "code": "CLONE_ERROR", "message": e }),
                    );
                }
            }
        }
        "cursor.step" => {
            let dir = payload
                .get("direction")
                .and_then(|v| v.as_str())
                .unwrap_or("right")
                .to_string();
            let count = payload.get("count").and_then(|v| v.as_u64()).unwrap_or(1) as usize;
            let word = payload
                .get("word")
                .and_then(|v| v.as_bool())
                .unwrap_or(false);
            let select = payload
                .get("select")
                .and_then(|v| v.as_bool())
                .unwrap_or(false);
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
            let btn = payload
                .get("button")
                .and_then(|v| v.as_str())
                .unwrap_or("left");
            let act = payload
                .get("action")
                .and_then(|v| v.as_str())
                .unwrap_or("click");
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
            let button = {
                let cfg = state.config.read().unwrap();
                let widget_id = payload.get("widgetId").and_then(|v| v.as_str());
                if let Some(wid) = widget_id {
                    let page_id = payload.get("pageId").and_then(|v| v.as_str()).unwrap_or("");
                    let orientation = payload
                        .get("orientation")
                        .and_then(|v| v.as_str())
                        .unwrap_or("portrait");
                    let pages = cfg
                        .device_layouts
                        .get(&meta.device_key)
                        .map(|p| p.pages.as_slice())
                        .unwrap_or(&cfg.default_device_layout.pages);
                    resolve_widget_button(&cfg.macro_groups, pages, page_id, orientation, wid)
                } else {
                    let group_id = payload
                        .get("groupId")
                        .or_else(|| payload.get("profileId"))
                        .and_then(|v| v.as_str())
                        .unwrap_or("");
                    let button_id = payload
                        .get("buttonId")
                        .and_then(|v| v.as_str())
                        .unwrap_or("");
                    cfg.macro_groups
                        .iter()
                        .find(|g| g.id == group_id)
                        .and_then(|g| g.buttons.iter().find(|b| b.id == button_id))
                        .cloned()
                }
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
        "macro.reorder" => {
            let group_id = payload
                .get("groupId")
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
            if !group_id.is_empty() && !ordered_ids.is_empty() {
                let changed = {
                    let mut cfg = state.config.write().unwrap();
                    let mut next = cfg.clone();
                    if let Some(group) = next.macro_groups.iter_mut().find(|g| g.id == group_id) {
                        if reorder_group_buttons(&mut group.buttons, &ordered_ids)
                            && save_config(&next).is_ok()
                        {
                            *cfg = next;
                            true
                        } else {
                            false
                        }
                    } else {
                        false
                    }
                };
                if changed {
                    state.notify_all_devices_layout_updated("macro_reorder");
                }
            }
        }
        "volume.set_master" => {
            let v = payload
                .get("volume")
                .and_then(|x| x.as_f64())
                .unwrap_or(0.5) as f32;
            if let Ok(Ok(vol)) =
                tokio::task::spawn_blocking(move || audio::set_master_volume(v)).await
            {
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
            let vol_opt = payload
                .get("volume")
                .and_then(|x| x.as_f64())
                .map(|v| v as f32);
            let muted_opt = payload.get("muted").and_then(|x| x.as_bool());
            if pid > 0 {
                if let Ok(Ok(vol)) = tokio::task::spawn_blocking(move || {
                    audio::set_app_audio(pid, vol_opt, muted_opt)
                })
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
                send_direct(
                    tx,
                    "error",
                    serde_json::json!({ "code": "MEDIA_ERROR", "message": e }),
                );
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
            let auto_enter = payload
                .get("autoEnter")
                .and_then(|v| v.as_bool())
                .unwrap_or(false);
            let draft_mode = payload
                .get("draftMode")
                .and_then(|v| v.as_bool())
                .unwrap_or(false);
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
        "clipboard.push_text" => {
            let text = payload
                .get("text")
                .and_then(|v| v.as_str())
                .unwrap_or("")
                .to_string();
            let apply_flag = payload
                .get("apply")
                .and_then(|v| v.as_bool())
                .unwrap_or(true);
            let clip_cfg = state.config.read().unwrap().clipboard.clone();
            if !clip_cfg.enabled {
                send_direct(
                    tx,
                    "error",
                    serde_json::json!({ "code": "CLIPBOARD_DISABLED", "message": "电脑端已关闭剪贴板同步" }),
                );
                return;
            }
            let apply_to_pc = apply_flag && clip_cfg.auto_apply_remote;
            let st = Arc::clone(state);
            let d_key = meta.device_key.clone();
            let d_name = meta.device_name.clone();
            let tx_clone = tx.clone();
            tokio::spawn(async move {
                let res = tokio::task::spawn_blocking(move || {
                    clipboard::ingest_text(&st, text, &d_key, &d_name, apply_to_pc, apply_flag)
                })
                .await
                .unwrap_or_else(|e| Err(format!("剪贴板写入任务失败: {e}")));
                if let Err(msg) = res {
                    send_direct(
                        &tx_clone,
                        "error",
                        serde_json::json!({ "code": "CLIPBOARD_ERROR", "message": msg }),
                    );
                }
            });
        }
        "clipboard.apply" => {
            let id = payload
                .get("id")
                .and_then(|v| v.as_str())
                .unwrap_or("")
                .to_string();
            if id.is_empty() {
                return;
            }
            let st = Arc::clone(state);
            let d_key = meta.device_key.clone();
            let d_name = meta.device_name.clone();
            let tx_clone = tx.clone();
            tokio::spawn(async move {
                let res = tokio::task::spawn_blocking(move || {
                    clipboard::reapply_entry(&st, &id, &d_key, &d_name)
                })
                .await
                .unwrap_or_else(|e| Err(format!("剪贴板任务失败: {e}")));
                if let Err(msg) = res {
                    send_direct(
                        &tx_clone,
                        "error",
                        serde_json::json!({ "code": "CLIPBOARD_ERROR", "message": msg }),
                    );
                }
            });
        }
        "clipboard.delete" => {
            let id = payload.get("id").and_then(|v| v.as_str()).unwrap_or("");
            if !id.is_empty() {
                let changed = state
                    .clipboard
                    .lock()
                    .unwrap()
                    .delete_entry_for_viewer(id, &meta.device_key);
                if changed {
                    clipboard::broadcast_clipboard_state(state);
                }
            }
        }
        "clipboard.clear" => {
            if state
                .clipboard
                .lock()
                .unwrap()
                .clear_for_viewer(&meta.device_key)
            {
                clipboard::broadcast_clipboard_state(state);
            }
        }
        "clipboard.set_route" => {
            let peer_key = payload
                .get("peerKey")
                .and_then(|v| v.as_str())
                .unwrap_or("")
                .trim()
                .to_string();
            let push_to = payload.get("pushTo").and_then(|v| v.as_bool());
            let accept_from = payload.get("acceptFrom").and_then(|v| v.as_bool());
            let res = {
                let mut cfg = state.config.write().unwrap();
                let r = clipboard::set_node_route(
                    &mut cfg,
                    &meta.device_key,
                    &peer_key,
                    push_to,
                    accept_from,
                );
                if r.is_ok() {
                    let _ = save_config(&cfg);
                }
                r
            };
            match res {
                Ok(()) => clipboard::broadcast_clipboard_state(state),
                Err(msg) => send_direct(
                    tx,
                    "error",
                    serde_json::json!({ "code": "CLIPBOARD_ROUTE_ERROR", "message": msg }),
                ),
            }
        }
        "clipboard.set_config" => {
            let max_history = {
                let mut cfg = state.config.write().unwrap();
                if let Some(v) = payload.get("enabled").and_then(|v| v.as_bool()) {
                    cfg.clipboard.enabled = v;
                }
                if let Some(v) = payload.get("autoPushPc").and_then(|v| v.as_bool()) {
                    cfg.clipboard.auto_push_pc = v;
                }
                if let Some(v) = payload.get("autoApplyRemote").and_then(|v| v.as_bool()) {
                    cfg.clipboard.auto_apply_remote = v;
                }
                if let Some(v) = payload.get("syncImages").and_then(|v| v.as_bool()) {
                    cfg.clipboard.sync_images = v;
                }
                if let Some(v) = payload.get("maxImageMb").and_then(|v| v.as_u64()) {
                    cfg.clipboard.max_image_mb = (v as u32).clamp(1, 25);
                }
                if let Some(v) = payload.get("maxHistory").and_then(|v| v.as_u64()) {
                    cfg.clipboard.max_history = (v as usize).clamp(5, 100);
                }
                let _ = save_config(&cfg);
                cfg.clipboard.max_history
            };
            state.clipboard.lock().unwrap().trim_to(max_history);
            clipboard::broadcast_clipboard_state(state);
        }
        "files.set_config" => {
            let max_history = {
                let mut cfg = state.config.write().unwrap();
                if let Some(v) = payload.get("enabled").and_then(|v| v.as_bool()) {
                    cfg.file_transfer.enabled = v;
                }
                if let Some(v) = payload
                    .get("autoOfferClipboardFiles")
                    .and_then(|v| v.as_bool())
                {
                    cfg.file_transfer.auto_offer_clipboard_files = v;
                }
                if let Some(v) = payload.get("autoReceiveMaxMb").and_then(|v| v.as_u64()) {
                    cfg.file_transfer.auto_receive_max_mb = (v as u32).clamp(1, 4096);
                }
                let _ = save_config(&cfg);
                cfg.file_transfer.max_history
            };
            state.file_transfer.lock().unwrap().trim_to(max_history);
            file_transfer::broadcast_file_transfer_state(state);
        }
        "files.delete" => {
            let id = payload.get("id").and_then(|v| v.as_str()).unwrap_or("");
            if !id.is_empty() {
                let changed = state.file_transfer.lock().unwrap().delete_item(id);
                if changed {
                    file_transfer::broadcast_file_transfer_state(state);
                }
            }
        }
        "files.clear" => {
            state.file_transfer.lock().unwrap().clear();
            file_transfer::broadcast_file_transfer_state(state);
        }
        _ => {}
    }
}

async fn ws_extension_upgrade(
    ConnectInfo(addr): ConnectInfo<SocketAddr>,
    headers: HeaderMap,
    ws: WebSocketUpgrade,
    State(state): State<Arc<AppState>>,
) -> impl IntoResponse {
    // Hard security boundary: browser extension channel is direct loopback-only (never via proxy/tunnel).
    if !is_direct_loopback(addr, &headers) {
        return (
            StatusCode::FORBIDDEN,
            "Browser extension WebSocket is loopback-only",
        )
            .into_response();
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
                    if let Ok(tabs) =
                        serde_json::from_value::<Vec<BrowserTabMedia>>(tabs_val.clone())
                    {
                        state
                            .browser_tabs
                            .write()
                            .unwrap()
                            .insert(browser_key.clone(), tabs);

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

fn reorder_group_buttons(buttons: &mut Vec<CustomButton>, ordered_ids: &[String]) -> bool {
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
    use crate::layout::{default_pages, WidgetType};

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
    fn reorders_group_buttons_safely_and_preserves_missing_ids() {
        let mut btns = vec![
            sample_btn("a"),
            sample_btn("b"),
            sample_btn("c"),
            sample_btn("d"),
        ];
        assert!(!reorder_group_buttons(
            &mut btns,
            &["a".into(), "b".into(), "c".into(), "d".into()]
        ));
        assert!(reorder_group_buttons(
            &mut btns,
            &["c".into(), "unknown".into(), "a".into(), "c".into(), "b".into()]
        ));
        let ids: Vec<&str> = btns.iter().map(|b| b.id.as_str()).collect();
        assert_eq!(ids, vec!["c", "a", "b", "d"]);
    }

    #[test]
    fn multi_device_isolation_clone_and_bundle_push_work_cleanly() {
        let mut cfg = crate::config::AppConfig::default();

        // Phone A pushes a custom bundle to a brand-new PC
        let mut custom_pages = default_pages();
        custom_pages[0].name = "小米11专属编程".to_string();
        let phone_a_groups = vec![MacroGroup {
            id: "phone-a-only".to_string(),
            name: "手机A热键".to_string(),
            icon: "bolt".to_string(),
            buttons: vec![sample_btn("pa-1")],
        }];

        let changed = apply_phone_bundle_push(
            &mut cfg,
            "and-mi11",
            "Xiaomi 11",
            None,
            custom_pages,
            phone_a_groups,
            Some("vibe-coding".to_string()),
            Some(false),
            false,
        )
        .expect("bundle push must succeed");
        assert!(changed);
        assert!(cfg.device_layouts.contains_key("and-mi11"));
        assert_eq!(
            cfg.device_layouts["and-mi11"].pages[0].name,
            "小米11专属编程"
        );
        assert!(!cfg.device_layouts["and-mi11"].auto_switch_pages);
        assert!(cfg.macro_groups.iter().any(|g| g.id == "phone-a-only"));
        // Factory macro groups were NOT deleted
        assert!(cfg.macro_groups.iter().any(|g| g.id == "vibe-coding"));

        // Clone Phone A -> Phone B, then edit Phone B independently
        apply_clone_device_layout(&mut cfg, "and-mi11", "and-spare", "备用机", None)
            .expect("clone must succeed");
        assert_eq!(
            cfg.device_layouts["and-spare"].pages[0].name,
            "小米11专属编程"
        );

        let rev_b = cfg.device_layouts["and-spare"].layout_revision;
        let mut pages_b = cfg.device_layouts["and-spare"].pages.clone();
        pages_b[0].name = "备用机桌面".to_string();
        apply_mobile_pages_update(&mut cfg, "and-spare", "备用机", None, rev_b, pages_b)
            .expect("phone B edit must succeed");
        // Phone A stays completely untouched!
        assert_eq!(
            cfg.device_layouts["and-mi11"].pages[0].name,
            "小米11专属编程"
        );
        assert_eq!(
            cfg.device_layouts["and-spare"].pages[0].name,
            "备用机桌面"
        );

        // Stale revision on Phone B must return REVISION_CONFLICT
        let err = apply_mobile_canvas_update(
            &mut cfg,
            "and-spare",
            "备用机",
            None,
            rev_b, // stale!
            "vibe-coding",
            "portrait",
            vec![WidgetInstance {
                id: "w1".to_string(),
                widget_type: WidgetType::VoicePad,
                x: 0,
                y: 0,
                w: 4,
                h: 2,
                config: serde_json::json!({}),
            }],
        )
        .unwrap_err();
        assert_eq!(err, "REVISION_CONFLICT");
    }

    #[test]
    fn dedups_same_client_key_and_legacy_name_on_repair() {
        let mut list = vec![
            PairedDevice {
                id: "old-1".to_string(),
                client_key: String::new(),
                name: "Web 浏览器 (Linux)".to_string(),
                model_name: "Web 浏览器 (Linux)".to_string(),
                custom_name: None,
                platform: DevicePlatform::Web,
                token: "tok-1".to_string(),
                paired_at: "t0".to_string(),
                last_seen_at: "t0".to_string(),
            },
            PairedDevice {
                id: "old-2".to_string(),
                client_key: String::new(),
                name: "Web 浏览器 (Linux)".to_string(),
                model_name: "Web 浏览器 (Linux)".to_string(),
                custom_name: None,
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
            model_name: "Xiaomi 11".to_string(),
            custom_name: None,
            platform: DevicePlatform::Android,
            token: "secret-token-123".to_string(),
            paired_at: "2026-12-18T00:00:00Z".to_string(),
            last_seen_at: "2026-12-18T00:00:00Z".to_string(),
        });
        let state = AppState::new(cfg);

        let tmp_dir =
            std::env::temp_dir().join(format!("muse_helm_srv_{}", Uuid::new_v4().simple()));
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

        let unauth = client
            .get(format!("http://{addr}/api/android/update"))
            .send()
            .await
            .unwrap();
        assert_eq!(unauth.status(), StatusCode::UNAUTHORIZED);

        let auth_ok = client
            .get(format!("http://{addr}/api/android/update"))
            .header("Authorization", "Bearer secret-token-123")
            .send()
            .await
            .unwrap();
        assert_eq!(auth_ok.status(), StatusCode::OK);
        let body: serde_json::Value = auth_ok.json().await.unwrap();
        assert!(body.get("available").and_then(|v| v.as_bool()).is_some());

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

    #[tokio::test]
    async fn clipboard_endpoints_and_cf_proxy_security_boundaries() {
        let mut cfg = crate::config::AppConfig::default();
        cfg.block_remote_pairing = true;
        cfg.allow_lan_webhook = false;
        cfg.paired_devices.push(PairedDevice {
            id: "dev-clip-1".to_string(),
            client_key: "and-clip-test".to_string(),
            name: "Xiaomi 11".to_string(),
            model_name: "Xiaomi 11".to_string(),
            custom_name: None,
            platform: DevicePlatform::Android,
            token: "clip-secret-token".to_string(),
            paired_at: "2026-12-20T00:00:00Z".to_string(),
            last_seen_at: "2026-12-20T00:00:00Z".to_string(),
        });
        cfg.paired_devices.push(PairedDevice {
            id: "dev-clip-2".to_string(),
            client_key: "and-clip-other".to_string(),
            name: "Other Phone".to_string(),
            model_name: "Other Phone".to_string(),
            custom_name: None,
            platform: DevicePlatform::Android,
            token: "clip-other-token".to_string(),
            paired_at: "2026-12-20T00:00:00Z".to_string(),
            last_seen_at: "2026-12-20T00:00:00Z".to_string(),
        });
        clipboard::ensure_clipboard_routes(&mut cfg);
        let state = AppState::new(cfg);
        let pair_code = state.pairing.read().unwrap().code.clone();

        let app = build_http_router(Arc::clone(&state));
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

        // 1. Clipboard endpoints require Bearer auth
        let unauth = client
            .get(format!("http://{addr}/api/clipboard/history"))
            .send()
            .await
            .unwrap();
        assert_eq!(unauth.status(), StatusCode::UNAUTHORIZED);

        // 2. Push text over HTTP (apply=false so host clipboard stays untouched)
        let text_resp = client
            .post(format!("http://{addr}/api/clipboard/text"))
            .header("Authorization", "Bearer clip-secret-token")
            .json(&serde_json::json!({ "text": "hello-cf-sync", "apply": false }))
            .send()
            .await
            .unwrap();
        assert_eq!(text_resp.status(), StatusCode::OK);
        let text_entry: serde_json::Value = text_resp.json().await.unwrap();
        let text_id = text_entry["id"].as_str().unwrap().to_string();
        assert_eq!(text_entry["text"].as_str(), Some("hello-cf-sync"));

        // 3. Push PNG blob over HTTP and fetch it back identically
        let png_bytes =
            clipboard::encode_rgba_to_png(2, 2, &[255, 0, 0, 255, 0, 255, 0, 255, 0, 0, 255, 255, 255, 255, 255, 255])
                .unwrap();
        let img_resp = client
            .post(format!("http://{addr}/api/clipboard/blob"))
            .header("Authorization", "Bearer clip-secret-token")
            .header(CONTENT_TYPE, "image/png")
            .header("X-Muse-Apply", "false")
            .body(png_bytes.clone())
            .send()
            .await
            .unwrap();
        assert_eq!(img_resp.status(), StatusCode::OK);
        let img_entry: serde_json::Value = img_resp.json().await.unwrap();
        let img_id = img_entry["id"].as_str().unwrap().to_string();
        assert_eq!(img_entry["width"].as_u64(), Some(2));
        assert_eq!(img_entry["height"].as_u64(), Some(2));

        let fetched_blob = client
            .get(format!("http://{addr}/api/clipboard/blob/{img_id}"))
            .header("Authorization", "Bearer clip-secret-token")
            .send()
            .await
            .unwrap();
        assert_eq!(fetched_blob.status(), StatusCode::OK);
        assert_eq!(fetched_blob.bytes().await.unwrap().as_ref(), png_bytes.as_slice());

        // Second phone without push->accept channel must NOT see history item or download blob
        let other_hist: serde_json::Value = client
            .get(format!("http://{addr}/api/clipboard/history"))
            .header("Authorization", "Bearer clip-other-token")
            .send()
            .await
            .unwrap()
            .json()
            .await
            .unwrap();
        assert!(other_hist["entries"]
            .as_array()
            .unwrap()
            .iter()
            .all(|e| e["id"].as_str() != Some(img_id.as_str())));

        let other_blob = client
            .get(format!("http://{addr}/api/clipboard/blob/{img_id}"))
            .header("Authorization", "Bearer clip-other-token")
            .send()
            .await
            .unwrap();
        assert_eq!(other_blob.status(), StatusCode::FORBIDDEN);

        // 4. Cloudflare Tunnel proxy headers must block pairing and loopback-only webhook
        let proxied_pair = client
            .post(format!("http://{addr}/api/pair/exchange"))
            .header("CF-Connecting-IP", "203.0.113.10")
            .json(&serde_json::json!({
                "code": pair_code,
                "deviceName": "Evil",
                "platform": "android"
            }))
            .send()
            .await
            .unwrap();
        assert_eq!(proxied_pair.status(), StatusCode::FORBIDDEN);

        let proxied_notify = client
            .post(format!("http://{addr}/api/notify"))
            .header("CF-Connecting-IP", "203.0.113.10")
            .json(&serde_json::json!({ "title": "Spoofed" }))
            .send()
            .await
            .unwrap();
        assert_eq!(proxied_notify.status(), StatusCode::FORBIDDEN);

        // Direct loopback notify still succeeds
        let direct_notify = client
            .post(format!("http://{addr}/api/notify"))
            .json(&serde_json::json!({ "title": "Local OK" }))
            .send()
            .await
            .unwrap();
        assert_eq!(direct_notify.status(), StatusCode::OK);

        // Clean up test clipboard entries so real user history stays spotless
        {
            let mut store = state.clipboard.lock().unwrap();
            store.delete_entry(&text_id);
            store.delete_entry(&img_id);
        }
        server_task.abort();
    }

    #[test]
    fn classifies_connection_transports_accurately() {
        let empty = HeaderMap::new();

        let (t_usb, ip_usb) =
            classify_connection_transport("127.0.0.1:51234".parse().unwrap(), &empty);
        assert_eq!(t_usb, ConnectionTransport::Usb);
        assert_eq!(ip_usb, "127.0.0.1");

        let (t_lan, ip_lan) =
            classify_connection_transport("192.168.5.20:43008".parse().unwrap(), &empty);
        assert_eq!(t_lan, ConnectionTransport::Lan);
        assert_eq!(ip_lan, "192.168.5.20");

        let (t_ts4, ip_ts4) =
            classify_connection_transport("100.79.240.109:49100".parse().unwrap(), &empty);
        assert_eq!(t_ts4, ConnectionTransport::Tailscale);
        assert_eq!(ip_ts4, "100.79.240.109");

        let (t_ts4_mapped, ip_ts4_mapped) =
            classify_connection_transport("[::ffff:100.108.6.16]:49100".parse().unwrap(), &empty);
        assert_eq!(t_ts4_mapped, ConnectionTransport::Tailscale);
        assert_eq!(ip_ts4_mapped, "100.108.6.16");

        let (t_ts6, _) = classify_connection_transport(
            "[fd7a:115c:a1e0::a346:740]:49100".parse().unwrap(),
            &empty,
        );
        assert_eq!(t_ts6, ConnectionTransport::Tailscale);

        let mut cf_headers = HeaderMap::new();
        cf_headers.insert("cf-connecting-ip", HeaderValue::from_static("203.0.113.88"));
        let (t_cf, ip_cf) =
            classify_connection_transport("127.0.0.1:56638".parse().unwrap(), &cf_headers);
        assert_eq!(t_cf, ConnectionTransport::Remote);
        assert_eq!(ip_cf, "203.0.113.88");
    }

    #[tokio::test]
    async fn file_transfer_endpoints_support_auth_range_stale_check_and_streaming_upload() {
        use sha2::{Digest, Sha256};

        let tmp_dir =
            std::env::temp_dir().join(format!("muse_helm_ft_srv_{}", Uuid::new_v4().simple()));
        let dl_dir = tmp_dir.join("downloads");
        std::fs::create_dir_all(&dl_dir).unwrap();
        let src_path = tmp_dir.join("sample.bin");
        let content: Vec<u8> = (0..120_000u32).map(|i| (i % 251) as u8).collect();
        std::fs::write(&src_path, &content).unwrap();
        let expected_sha: String = Sha256::digest(&content)
            .iter()
            .map(|b| format!("{b:02x}"))
            .collect();

        let mut cfg = crate::config::AppConfig::default();
        cfg.file_transfer.enabled = true;
        cfg.file_transfer.download_dir = dl_dir.to_string_lossy().to_string();
        cfg.paired_devices.push(PairedDevice {
            id: "dev-ft".to_string(),
            client_key: "and-ft-test".to_string(),
            name: "Xiaomi 11".to_string(),
            model_name: "Xiaomi 11".to_string(),
            custom_name: None,
            platform: DevicePlatform::Android,
            token: "ft-token-xyz".to_string(),
            paired_at: "2026-12-21T00:00:00Z".to_string(),
            last_seen_at: "2026-12-21T00:00:00Z".to_string(),
        });
        let state = AppState::new(cfg);

        // Register a PC -> Phone offer referencing sample.bin
        let prepared = file_transfer::prepare_drag_send(&state, vec![src_path.clone()])
            .expect("prepare drag send");
        let offer_id = prepared.items[0].id.clone();

        let app = build_http_router(Arc::clone(&state));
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

        // 1. Unauthorized download must fail with 401
        let unauth = client
            .get(format!("http://{addr}/api/files/item/{offer_id}"))
            .send()
            .await
            .unwrap();
        assert_eq!(unauth.status(), StatusCode::UNAUTHORIZED);

        // 2. Full download returns 200 and matching bytes
        let full = client
            .get(format!("http://{addr}/api/files/item/{offer_id}"))
            .header("Authorization", "Bearer ft-token-xyz")
            .send()
            .await
            .unwrap();
        assert_eq!(full.status(), StatusCode::OK);
        assert_eq!(
            full.headers()
                .get("accept-ranges")
                .and_then(|v| v.to_str().ok()),
            Some("bytes")
        );
        let full_bytes = full.bytes().await.unwrap();
        assert_eq!(full_bytes.as_ref(), content.as_slice());

        // 3. Range request returns 206 Partial Content with exact slice
        let partial = client
            .get(format!("http://{addr}/api/files/item/{offer_id}"))
            .header("Authorization", "Bearer ft-token-xyz")
            .header("Range", "bytes=1000-2999")
            .send()
            .await
            .unwrap();
        assert_eq!(partial.status(), StatusCode::PARTIAL_CONTENT);
        assert_eq!(
            partial
                .headers()
                .get("content-range")
                .and_then(|v| v.to_str().ok()),
            Some("bytes 1000-2999/120000")
        );
        assert_eq!(partial.bytes().await.unwrap().as_ref(), &content[1000..3000]);

        // 4. Unsatisfiable range returns 416
        let bad_range = client
            .get(format!("http://{addr}/api/files/item/{offer_id}"))
            .header("Authorization", "Bearer ft-token-xyz")
            .header("Range", "bytes=999999-")
            .send()
            .await
            .unwrap();
        assert_eq!(bad_range.status(), StatusCode::RANGE_NOT_SATISFIABLE);

        // 5. Phone -> PC streaming upload twice deduplicates filename to "note (1).txt"
        let up1 = client
            .post(format!("http://{addr}/api/files/upload"))
            .header("Authorization", "Bearer ft-token-xyz")
            .header("X-Muse-File-Name", "..%2Fnote.txt")
            .header("X-Muse-File-Size", content.len().to_string())
            .header("X-Muse-Sha256", &expected_sha)
            .header("X-Muse-Mime", "application/octet-stream")
            .body(content.clone())
            .send()
            .await
            .unwrap();
        assert_eq!(up1.status(), StatusCode::OK);
        let item1: file_transfer::FileTransferItem = up1.json().await.unwrap();
        assert_eq!(item1.file_name, "note.txt");
        assert!(dl_dir.join("note.txt").is_file());

        let up2 = client
            .post(format!("http://{addr}/api/files/upload"))
            .header("Authorization", "Bearer ft-token-xyz")
            .header("X-Muse-File-Name", "note.txt")
            .header("X-Muse-File-Size", content.len().to_string())
            .body(content.clone())
            .send()
            .await
            .unwrap();
        assert_eq!(up2.status(), StatusCode::OK);
        let item2: file_transfer::FileTransferItem = up2.json().await.unwrap();
        assert_eq!(item2.file_name, "note (1).txt");
        assert!(dl_dir.join("note (1).txt").is_file());

        // 6. Modifying source file invalidates offer with 410 Gone
        std::fs::write(&src_path, b"changed").unwrap();
        let stale = client
            .get(format!("http://{addr}/api/files/item/{offer_id}"))
            .header("Authorization", "Bearer ft-token-xyz")
            .send()
            .await
            .unwrap();
        assert_eq!(stale.status(), StatusCode::GONE);

        // Clean up test records from persisted history and temp files
        {
            let mut store = state.file_transfer.lock().unwrap();
            store.delete_item(&offer_id);
            store.delete_item(&item1.id);
            store.delete_item(&item2.id);
        }
        server_task.abort();
        let _ = std::fs::remove_dir_all(&tmp_dir);
    }

    #[tokio::test]
    async fn lan_confirm_pairing_flow_and_unauthorized_server_id_header() {
        let cfg = crate::config::AppConfig::default();
        let expected_server_id = cfg.server_id.clone();
        let state = AppState::new(cfg);

        let app = build_http_router(Arc::clone(&state));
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

        // 1. Unauthorized WS upgrade returns 401 + X-Muse-Server-Id header so Android avoids cross-PC false expiry
        let unauth_ws = client
            .get(format!("http://{addr}/ws/console"))
            .header("Connection", "Upgrade")
            .header("Upgrade", "websocket")
            .header("Sec-WebSocket-Version", "13")
            .header("Sec-WebSocket-Key", "dGhlIHNhbXBsZSBub25jZQ==")
            .header("Authorization", "Bearer wrong-pc-token")
            .send()
            .await
            .unwrap();
        assert_eq!(unauth_ws.status(), StatusCode::UNAUTHORIZED);
        assert_eq!(
            unauth_ws
                .headers()
                .get("x-muse-server-id")
                .and_then(|v| v.to_str().ok()),
            Some(expected_server_id.as_str())
        );

        // Unauthorized HTTP API also carries X-Muse-Server-Id
        let unauth_http = client
            .get(format!("http://{addr}/api/clipboard/history"))
            .header("Authorization", "Bearer wrong-pc-token")
            .send()
            .await
            .unwrap();
        assert_eq!(unauth_http.status(), StatusCode::UNAUTHORIZED);
        assert_eq!(
            unauth_http
                .headers()
                .get("x-muse-server-id")
                .and_then(|v| v.to_str().ok()),
            Some(expected_server_id.as_str())
        );

        // 2. Proxied remote request must be rejected with 403
        let proxied_req = client
            .post(format!("http://{addr}/api/pair/request"))
            .header("CF-Connecting-IP", "203.0.113.55")
            .json(&serde_json::json!({
                "clientKey": "and-evil",
                "deviceName": "Remote Phone",
                "platform": "android"
            }))
            .send()
            .await
            .unwrap();
        assert_eq!(proxied_req.status(), StatusCode::FORBIDDEN);

        // 3. Direct LAN/USB pair request -> approve -> long-poll receives token once, second poll is 404
        let created: serde_json::Value = client
            .post(format!("http://{addr}/api/pair/request"))
            .json(&serde_json::json!({
                "clientKey": "and-tap-1",
                "deviceName": "Xiaomi 11",
                "platform": "android"
            }))
            .send()
            .await
            .unwrap()
            .json()
            .await
            .unwrap();
        let req_id = created["requestId"].as_str().unwrap().to_string();
        let secret = created["pollSecret"].as_str().unwrap().to_string();
        assert_eq!(created["verifyCode"].as_str().unwrap().len(), 4);
        assert_eq!(created["serverId"].as_str(), Some(expected_server_id.as_str()));

        // Wrong poll secret rejected
        let bad_secret = client
            .get(format!("http://{addr}/api/pair/request/{req_id}?waitMs=0"))
            .header("X-Muse-Poll-Secret", "wrong")
            .send()
            .await
            .unwrap();
        assert_eq!(bad_secret.status(), StatusCode::FORBIDDEN);

        // Approve on server side while client long-polls
        let st_approve = Arc::clone(&state);
        let id_approve = req_id.clone();
        tokio::spawn(async move {
            tokio::time::sleep(std::time::Duration::from_millis(80)).await;
            let creds = issue_device_credentials(
                &st_approve,
                "and-tap-1",
                "Xiaomi 11",
                DevicePlatform::Android,
            );
            let mut map = st_approve.pending_pair_requests.lock().unwrap();
            if let Some(rec) = map.get_mut(&id_approve) {
                rec.credentials = Some(creds);
                rec.status = PairRequestStatus::Approved;
                let _ = rec.notify_tx.send(PairRequestStatus::Approved);
            }
        });

        let approved: serde_json::Value = client
            .get(format!("http://{addr}/api/pair/request/{req_id}?waitMs=3000"))
            .header("X-Muse-Poll-Secret", &secret)
            .send()
            .await
            .unwrap()
            .json()
            .await
            .unwrap();
        assert_eq!(approved["status"].as_str(), Some("approved"));
        assert!(!approved["deviceToken"].as_str().unwrap().is_empty());
        assert_eq!(approved["serverId"].as_str(), Some(expected_server_id.as_str()));

        // Credentials are single-use
        let second_poll = client
            .get(format!("http://{addr}/api/pair/request/{req_id}?waitMs=0"))
            .header("X-Muse-Poll-Secret", &secret)
            .send()
            .await
            .unwrap();
        assert_eq!(second_poll.status(), StatusCode::NOT_FOUND);

        // 4. Client cancel removes pending request
        let created2: serde_json::Value = client
            .post(format!("http://{addr}/api/pair/request"))
            .json(&serde_json::json!({
                "clientKey": "and-tap-2",
                "deviceName": "Xiaomi 14",
                "platform": "android"
            }))
            .send()
            .await
            .unwrap()
            .json()
            .await
            .unwrap();
        let req_id2 = created2["requestId"].as_str().unwrap().to_string();
        let secret2 = created2["pollSecret"].as_str().unwrap().to_string();
        let cancel_resp = client
            .delete(format!("http://{addr}/api/pair/request/{req_id2}"))
            .header("X-Muse-Poll-Secret", &secret2)
            .send()
            .await
            .unwrap();
        assert_eq!(cancel_resp.status(), StatusCode::OK);
        assert!(state.public_pending_pair_requests().is_empty());

        server_task.abort();
    }

    #[tokio::test]
    async fn file_transfer_emits_progress_for_push_and_upload_and_cleans_up_on_error() {
        let tmp_dir = std::env::temp_dir().join(format!("muse_ft_prog_{}", Uuid::new_v4().simple()));
        let dl_dir = tmp_dir.join("downloads");
        std::fs::create_dir_all(&dl_dir).unwrap();
        let src_path = tmp_dir.join("video.bin");
        let content: Vec<u8> = (0..180_000usize).map(|i| (i % 251) as u8).collect();
        std::fs::write(&src_path, &content).unwrap();

        let mut cfg = crate::config::AppConfig::default();
        cfg.file_transfer.enabled = true;
        cfg.file_transfer.download_dir = dl_dir.to_string_lossy().to_string();
        cfg.paired_devices.push(PairedDevice {
            id: "dev-prog".to_string(),
            client_key: "and-prog-test".to_string(),
            name: "Xiaomi 14".to_string(),
            model_name: "Xiaomi 14".to_string(),
            custom_name: None,
            platform: DevicePlatform::Android,
            token: "prog-token-xyz".to_string(),
            paired_at: "2026-12-24T00:00:00Z".to_string(),
            last_seen_at: "2026-12-24T00:00:00Z".to_string(),
        });
        let state = AppState::new(cfg);
        let mut progress_rx = state.file_progress_tx.subscribe();

        let prepared = file_transfer::prepare_drag_send(&state, vec![src_path.clone()])
            .expect("prepare drag send");
        let offer_id = prepared.items[0].id.clone();

        let app = build_http_router(Arc::clone(&state));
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

        // 1. PC -> Phone push with Range resume emits PcToPhone progress starting at offset and clears at EOF
        let resp = client
            .get(format!("http://{addr}/api/files/item/{offer_id}"))
            .header("Authorization", "Bearer prog-token-xyz")
            .header("Range", "bytes=65536-")
            .send()
            .await
            .unwrap();
        assert_eq!(resp.status(), StatusCode::PARTIAL_CONTENT);
        let body = resp.bytes().await.unwrap();
        assert_eq!(body.len(), content.len() - 65536);

        let mut push_events = Vec::new();
        while let Ok(ev) = progress_rx.try_recv() {
            push_events.push(ev);
        }
        assert!(
            push_events.iter().any(|snap| snap.iter().any(|p| {
                p.item_id == offer_id
                    && p.direction == file_transfer::FileTransferDirection::PcToPhone
                    && p.bytes_transferred >= 65536
                    && p.total_bytes == content.len() as u64
                    && p.peer_device_name == "Xiaomi 14"
            })),
            "expected PcToPhone progress snapshot with Range offset"
        );
        assert!(
            state
                .file_transfer
                .lock()
                .unwrap()
                .snapshot_active_transfers()
                .is_empty(),
            "active transfers should be empty after download completes"
        );

        // 2. Phone -> PC upload emits PhoneToPc progress matching returned item.id and clears on completion
        let up = client
            .post(format!("http://{addr}/api/files/upload"))
            .header("Authorization", "Bearer prog-token-xyz")
            .header("X-Muse-File-Name", "clip.bin")
            .header("X-Muse-File-Size", content.len().to_string())
            .body(content.clone())
            .send()
            .await
            .unwrap();
        assert_eq!(up.status(), StatusCode::OK);
        let uploaded: file_transfer::FileTransferItem = up.json().await.unwrap();

        let mut up_events = Vec::new();
        while let Ok(ev) = progress_rx.try_recv() {
            up_events.push(ev);
        }
        assert!(
            up_events.iter().any(|snap| snap.iter().any(|p| {
                p.item_id == uploaded.id
                    && p.direction == file_transfer::FileTransferDirection::PhoneToPc
                    && p.total_bytes == content.len() as u64
                    && p.file_name == "clip.bin"
            })),
            "expected PhoneToPc progress snapshot matching canonical item id"
        );
        assert!(
            state
                .file_transfer
                .lock()
                .unwrap()
                .snapshot_active_transfers()
                .is_empty()
        );

        // 3. Failed upload (size mismatch) cleans up both active transfer state and temporary .part file
        let bad_up = client
            .post(format!("http://{addr}/api/files/upload"))
            .header("Authorization", "Bearer prog-token-xyz")
            .header("X-Muse-File-Name", "broken.bin")
            .header("X-Muse-File-Size", "9999999")
            .body(vec![1u8; 4096])
            .send()
            .await
            .unwrap();
        assert_eq!(bad_up.status(), StatusCode::BAD_REQUEST);
        assert!(
            state
                .file_transfer
                .lock()
                .unwrap()
                .snapshot_active_transfers()
                .is_empty()
        );
        let lingering_parts: Vec<_> = std::fs::read_dir(&dl_dir)
            .unwrap()
            .filter_map(|e| e.ok())
            .filter(|e| e.file_name().to_string_lossy().ends_with(".part"))
            .collect();
        assert!(lingering_parts.is_empty(), "expected no lingering .part files");

        server_task.abort();
        let _ = std::fs::remove_dir_all(&tmp_dir);
    }
}
