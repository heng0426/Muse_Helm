use crate::android_update::{self, AndroidUpdateManifest, MANIFEST_FILE_NAME};
use crate::config::{save_config, ProxyConfig, APP_VERSION};
use crate::proxy;
use crate::state::AppState;
use chrono::Utc;
use futures_util::StreamExt;
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::collections::HashMap;
use std::fs::{self, File};
use std::io::{Read, Write};
use std::path::{Component, Path, PathBuf};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex, RwLock};
use std::time::{Duration, Instant};
use tokio::sync::watch;

pub const GITHUB_REPO: &str = "heng0426/Muse_Helm";
pub const RELEASE_MANIFEST_ASSET: &str = "release-manifest.json";
pub const AUTO_CHECK_INTERVAL_MS: i64 = 6 * 3600 * 1000;
const WINDOWS_EXE_NAME: &str = "Muse_Helm.exe";

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct WindowsReleaseAsset {
    pub version: String,
    pub file_name: String,
    #[serde(default)]
    pub asset_name: String,
    pub sha256: String,
    pub size_bytes: u64,
    #[serde(default)]
    pub url: String,
    #[serde(default)]
    pub mirrors: Vec<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct AndroidReleaseAsset {
    pub version_code: u64,
    pub version_name: String,
    pub file_name: String,
    #[serde(default)]
    pub asset_name: String,
    pub sha256: String,
    pub size_bytes: u64,
    #[serde(default = "default_min_sdk")]
    pub min_sdk: u32,
    #[serde(default)]
    pub min_supported_version_code: u64,
    #[serde(default)]
    pub url: String,
    #[serde(default)]
    pub mirrors: Vec<String>,
}

fn default_min_sdk() -> u32 {
    28
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct ReleaseManifest {
    #[serde(default = "default_schema_version")]
    pub schema_version: u32,
    #[serde(default)]
    pub release_version: String,
    #[serde(default)]
    pub published_at: Option<String>,
    #[serde(default)]
    pub protocol_version: Option<u32>,
    #[serde(default)]
    pub changelog: Vec<String>,
    #[serde(default)]
    pub windows: Option<WindowsReleaseAsset>,
    #[serde(default)]
    pub android: Option<AndroidReleaseAsset>,
}

fn default_schema_version() -> u32 {
    1
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct WindowsUpdateInfo {
    pub version: String,
    pub file_name: String,
    pub sha256: String,
    pub size_bytes: u64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AndroidUpdateCloudInfo {
    pub version_code: u64,
    pub version_name: String,
    pub file_name: String,
    pub sha256: String,
    pub size_bytes: u64,
    pub min_sdk: u32,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AppUpdateStatus {
    pub phase: String, // "idle" | "checking" | "up_to_date" | "available" | "downloading" | "verifying" | "ready_to_install" | "installing" | "error"
    pub current_version: String,
    pub latest_windows: Option<WindowsUpdateInfo>,
    pub latest_android: Option<AndroidUpdateCloudInfo>,
    pub android_sync_needed: bool,
    pub android_syncing: bool,
    pub android_sync_message: Option<String>,
    pub changelog: Vec<String>,
    pub published_at: Option<String>,
    pub downloaded_bytes: u64,
    pub total_bytes: u64,
    pub speed_bps: u64,
    pub percent: u8,
    pub staged_ready: bool,
    pub can_self_replace: bool,
    pub self_replace_block_reason: Option<String>,
    pub last_checked_at: i64,
    pub error: Option<String>,
    pub skipped: bool,
    pub post_update_notice: Option<String>,
}

impl AppUpdateStatus {
    pub fn initial(last_checked_at: i64, post_update_notice: Option<String>) -> Self {
        let (can_replace, reason) = evaluate_self_replace_capability();
        Self {
            phase: "idle".to_string(),
            current_version: APP_VERSION.to_string(),
            latest_windows: None,
            latest_android: None,
            android_sync_needed: false,
            android_syncing: false,
            android_sync_message: None,
            changelog: Vec::new(),
            published_at: None,
            downloaded_bytes: 0,
            total_bytes: 0,
            speed_bps: 0,
            percent: 0,
            staged_ready: false,
            can_self_replace: can_replace,
            self_replace_block_reason: reason,
            last_checked_at,
            error: None,
            skipped: false,
            post_update_notice,
        }
    }
}

#[derive(Debug, Clone)]
pub struct DownloadCandidate {
    pub url: String,
    pub accept_octet_stream: bool,
}

#[derive(Debug, Clone)]
pub struct FetchedRelease {
    pub manifest: ReleaseManifest,
    pub api_assets: HashMap<String, (String, u64)>, // asset_name -> (api_url, size)
}

#[derive(Debug, Clone)]
pub struct ReleaseSourceEndpoints {
    pub api_latest_url: String,
    pub direct_manifest_url: String,
    pub allow_loopback_http: bool,
}

impl Default for ReleaseSourceEndpoints {
    fn default() -> Self {
        Self {
            api_latest_url: format!("https://api.github.com/repos/{GITHUB_REPO}/releases/latest"),
            direct_manifest_url: format!(
                "https://github.com/{GITHUB_REPO}/releases/latest/download/{RELEASE_MANIFEST_ASSET}"
            ),
            allow_loopback_http: false,
        }
    }
}

pub struct AppUpdateManager {
    pub status: RwLock<AppUpdateStatus>,
    pub cached_release: RwLock<Option<FetchedRelease>>,
    pub cancel_tx: Mutex<Option<watch::Sender<bool>>>,
    pub busy: AtomicBool,
    pub android_sync_busy: AtomicBool,
}

impl AppUpdateManager {
    pub fn new(last_checked_at: i64, post_update_notice: Option<String>) -> Self {
        Self {
            status: RwLock::new(AppUpdateStatus::initial(last_checked_at, post_update_notice)),
            cached_release: RwLock::new(None),
            cancel_tx: Mutex::new(None),
            busy: AtomicBool::new(false),
            android_sync_busy: AtomicBool::new(false),
        }
    }

    pub fn snapshot(&self) -> AppUpdateStatus {
        self.status.read().unwrap().clone()
    }

    pub fn consume_post_update_notice(&self) -> Option<String> {
        let mut st = self.status.write().unwrap();
        st.post_update_notice.take()
    }
}

/// Parse strict `MAJOR.MINOR.PATCH` semantic version (optional leading `v`/`V`).
pub fn parse_semver(raw: &str) -> Option<(u64, u64, u64)> {
    let trimmed = raw.trim();
    let stripped = trimmed
        .strip_prefix('v')
        .or_else(|| trimmed.strip_prefix('V'))
        .unwrap_or(trimmed);
    let base = stripped.split(['-', '+']).next()?.trim();
    let mut parts = base.split('.');
    let major = parts.next()?.parse::<u64>().ok()?;
    let minor = parts.next()?.parse::<u64>().ok()?;
    let patch = parts.next()?.parse::<u64>().ok()?;
    if parts.next().is_some() {
        return None;
    }
    Some((major, minor, patch))
}

pub fn is_newer_version(candidate: &str, current: &str) -> bool {
    match (parse_semver(candidate), parse_semver(current)) {
        (Some(cand), Some(cur)) => cand > cur,
        _ => false,
    }
}

fn is_valid_sha256(s: &str) -> bool {
    s.len() == 64 && s.bytes().all(|b| b.is_ascii_hexdigit())
}

fn is_valid_bare_filename(name: &str, required_ext: &str) -> bool {
    let trimmed = name.trim();
    if trimmed.is_empty()
        || !trimmed.to_ascii_lowercase().ends_with(required_ext)
        || trimmed.contains('/')
        || trimmed.contains('\\')
        || trimmed.contains(':')
        || trimmed.contains("..")
    {
        return false;
    }
    let mut comps = Path::new(trimmed).components();
    matches!(comps.next(), Some(Component::Normal(_))) && comps.next().is_none()
}

pub fn is_allowed_download_url(url: &str, allow_loopback_http: bool) -> bool {
    let trimmed = url.trim();
    if trimmed.is_empty() || trimmed.chars().any(char::is_whitespace) {
        return false;
    }
    let lower = trimmed.to_ascii_lowercase();
    if lower.starts_with("https://") {
        return true;
    }
    if allow_loopback_http
        && (lower.starts_with("http://127.0.0.1:")
            || lower.starts_with("http://127.0.0.1/")
            || lower.starts_with("http://localhost:")
            || lower.starts_with("http://localhost/"))
    {
        return true;
    }
    false
}

pub fn parse_and_validate_manifest(
    raw: &str,
    allow_loopback_http: bool,
) -> Result<ReleaseManifest, String> {
    let mut manifest: ReleaseManifest =
        serde_json::from_str(raw).map_err(|e| format!("解析更新清单失败: {e}"))?;

    manifest.release_version = manifest.release_version.trim().to_string();
    manifest.published_at = manifest
        .published_at
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty());
    manifest.changelog = manifest
        .changelog
        .into_iter()
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty())
        .collect();

    if let Some(ref mut win) = manifest.windows {
        win.version = win.version.trim().to_string();
        win.file_name = win.file_name.trim().to_string();
        if win.asset_name.trim().is_empty() {
            win.asset_name = win.file_name.clone();
        } else {
            win.asset_name = win.asset_name.trim().to_string();
        }
        win.sha256 = win.sha256.trim().to_ascii_lowercase();
        win.url = win.url.trim().to_string();
        win.mirrors = win
            .mirrors
            .iter()
            .map(|u| u.trim().to_string())
            .filter(|u| is_allowed_download_url(u, allow_loopback_http))
            .collect();

        if parse_semver(&win.version).is_none() {
            return Err("更新清单中的 Windows 版本号无效".to_string());
        }
        if !is_valid_bare_filename(&win.file_name, ".exe") {
            return Err("更新清单中的 Windows 文件名无效".to_string());
        }
        if !is_valid_sha256(&win.sha256) || win.size_bytes == 0 {
            return Err("更新清单中的 Windows 校验信息无效".to_string());
        }
        if !win.url.is_empty() && !is_allowed_download_url(&win.url, allow_loopback_http) {
            return Err("更新清单中的 Windows 下载链接不安全".to_string());
        }
    }

    if let Some(ref mut and) = manifest.android {
        and.version_name = and.version_name.trim().to_string();
        and.file_name = and.file_name.trim().to_string();
        if and.asset_name.trim().is_empty() {
            and.asset_name = and.file_name.clone();
        } else {
            and.asset_name = and.asset_name.trim().to_string();
        }
        and.sha256 = and.sha256.trim().to_ascii_lowercase();
        and.url = and.url.trim().to_string();
        and.mirrors = and
            .mirrors
            .iter()
            .map(|u| u.trim().to_string())
            .filter(|u| is_allowed_download_url(u, allow_loopback_http))
            .collect();

        if and.version_code == 0 || and.version_name.is_empty() {
            return Err("更新清单中的 Android 版本号无效".to_string());
        }
        if !is_valid_bare_filename(&and.file_name, ".apk") {
            return Err("更新清单中的 Android 文件名无效".to_string());
        }
        if !is_valid_sha256(&and.sha256) || and.size_bytes == 0 {
            return Err("更新清单中的 Android 校验信息无效".to_string());
        }
        if !and.url.is_empty() && !is_allowed_download_url(&and.url, allow_loopback_http) {
            return Err("更新清单中的 Android 下载链接不安全".to_string());
        }
    }

    if manifest.windows.is_none() && manifest.android.is_none() {
        return Err("更新清单缺少有效的平台发布信息".to_string());
    }

    Ok(manifest)
}

pub fn build_download_candidates(
    mirrors: &[String],
    api_asset: Option<&(String, u64)>,
    expected_size: u64,
    direct_url: &str,
    allow_loopback_http: bool,
) -> Vec<DownloadCandidate> {
    let mut out = Vec::new();
    let mut seen = Vec::<String>::new();
    let mut push_unique = |url: &str, accept_octet: bool| {
        let clean = url.trim();
        if !is_allowed_download_url(clean, allow_loopback_http) {
            return;
        }
        if seen.iter().any(|s| s.eq_ignore_ascii_case(clean)) {
            return;
        }
        seen.push(clean.to_string());
        out.push(DownloadCandidate {
            url: clean.to_string(),
            accept_octet_stream: accept_octet,
        });
    };

    for m in mirrors {
        push_unique(m, false);
    }
    if let Some((api_url, size)) = api_asset {
        if *size == 0 || *size == expected_size {
            push_unique(api_url, true);
        }
    }
    push_unique(direct_url, false);
    out
}

#[derive(Debug)]
enum FetchReleaseError {
    NoReleaseYet,
    Message(String),
}

async fn fetch_release_manifest(
    proxy_cfg: &ProxyConfig,
    endpoints: &ReleaseSourceEndpoints,
) -> Result<FetchedRelease, FetchReleaseError> {
    let ua = format!("MuseHelm-Windows/{APP_VERSION}");
    let (client, _) = proxy::build_http_client(proxy_cfg, 10, Some(25), Some(&ua))
        .map_err(FetchReleaseError::Message)?;

    // Channel 1: GitHub Releases API (redirects asset downloads directly to objects.githubusercontent.com)
    let mut api_error: Option<String> = None;
    let mut saw_no_release = false;

    match client
        .get(&endpoints.api_latest_url)
        .header("Accept", "application/vnd.github+json")
        .header("Cache-Control", "no-cache")
        .send()
        .await
    {
        Ok(resp) => {
            if resp.status().as_u16() == 404 {
                saw_no_release = true;
            } else if resp.status().is_success() {
                match resp.json::<serde_json::Value>().await {
                    Ok(json) => {
                        let mut api_assets: HashMap<String, (String, u64)> = HashMap::new();
                        if let Some(arr) = json.get("assets").and_then(|v| v.as_array()) {
                            for item in arr {
                                let name = item
                                    .get("name")
                                    .and_then(|v| v.as_str())
                                    .unwrap_or("")
                                    .trim();
                                let url = item
                                    .get("url")
                                    .and_then(|v| v.as_str())
                                    .unwrap_or("")
                                    .trim();
                                let size = item
                                    .get("size")
                                    .and_then(|v| v.as_u64())
                                    .unwrap_or(0);
                                if !name.is_empty() && !url.is_empty() {
                                    api_assets.insert(name.to_string(), (url.to_string(), size));
                                }
                            }
                        }

                        if let Some((manifest_api_url, _)) = api_assets.get(RELEASE_MANIFEST_ASSET)
                        {
                            match client
                                .get(manifest_api_url)
                                .header("Accept", "application/octet-stream")
                                .header("Cache-Control", "no-cache")
                                .send()
                                .await
                            {
                                Ok(m_resp) if m_resp.status().is_success() => {
                                    match m_resp.text().await {
                                        Ok(body) => {
                                            let manifest = parse_and_validate_manifest(
                                                &body,
                                                endpoints.allow_loopback_http,
                                            )
                                            .map_err(FetchReleaseError::Message)?;
                                            return Ok(FetchedRelease {
                                                manifest,
                                                api_assets,
                                            });
                                        }
                                        Err(e) => {
                                            api_error = Some(format!("读取更新清单失败: {e}"))
                                        }
                                    }
                                }
                                Ok(m_resp) => {
                                    api_error = Some(format!(
                                        "拉取更新清单失败（HTTP {}）",
                                        m_resp.status().as_u16()
                                    ));
                                }
                                Err(e) => {
                                    api_error = Some(format!("拉取更新清单失败: {e}"));
                                }
                            }
                        } else {
                            api_error = Some(format!(
                                "最新 Release 缺少 {RELEASE_MANIFEST_ASSET}"
                            ));
                        }
                    }
                    Err(e) => api_error = Some(format!("解析 GitHub Release 响应失败: {e}")),
                }
            } else {
                api_error = Some(format!(
                    "GitHub API 返回 HTTP {}",
                    resp.status().as_u16()
                ));
            }
        }
        Err(e) => {
            api_error = Some(format!("无法访问 GitHub API: {e}"));
        }
    }

    // Channel 2 fallback: direct `releases/latest/download/release-manifest.json`
    match client
        .get(&endpoints.direct_manifest_url)
        .header("Cache-Control", "no-cache")
        .send()
        .await
    {
        Ok(resp) if resp.status().is_success() => {
            let body = resp
                .text()
                .await
                .map_err(|e| FetchReleaseError::Message(format!("读取更新清单失败: {e}")))?;
            let manifest = parse_and_validate_manifest(&body, endpoints.allow_loopback_http)
                .map_err(FetchReleaseError::Message)?;
            Ok(FetchedRelease {
                manifest,
                api_assets: HashMap::new(),
            })
        }
        Ok(resp) if resp.status().as_u16() == 404 => Err(FetchReleaseError::NoReleaseYet),
        Ok(resp) => {
            if saw_no_release {
                Err(FetchReleaseError::NoReleaseYet)
            } else {
                Err(FetchReleaseError::Message(format!(
                    "检查更新失败（HTTP {}）{}",
                    resp.status().as_u16(),
                    api_error
                        .map(|e| format!("；API 通道：{e}"))
                        .unwrap_or_default()
                )))
            }
        }
        Err(e) => {
            if saw_no_release {
                Err(FetchReleaseError::NoReleaseYet)
            } else {
                Err(FetchReleaseError::Message(
                    api_error.unwrap_or_else(|| format!("检查更新失败，请检查网络或代理设置: {e}")),
                ))
            }
        }
    }
}

pub fn sha256_file(path: &Path) -> Result<String, String> {
    let mut file = File::open(path).map_err(|e| format!("打开待校验文件失败: {e}"))?;
    let mut hasher = Sha256::new();
    let mut buf = [0u8; 64 * 1024];
    loop {
        let n = file
            .read(&mut buf)
            .map_err(|e| format!("读取待校验文件失败: {e}"))?;
        if n == 0 {
            break;
        }
        hasher.update(&buf[..n]);
    }
    let digest = hasher.finalize();
    Ok(digest.iter().map(|b| format!("{b:02x}")).collect())
}

pub fn verify_downloaded_binary(
    path: &Path,
    expected_size: u64,
    expected_sha256: &str,
    expected_magic: &[u8],
) -> Result<(), String> {
    let meta = fs::metadata(path).map_err(|_| "安装包文件不存在".to_string())?;
    if !meta.is_file() || meta.len() != expected_size {
        return Err(format!(
            "安装包体积不符（期望 {expected_size} B，实际 {} B）",
            meta.len()
        ));
    }
    if !expected_magic.is_empty() {
        let mut f = File::open(path).map_err(|e| format!("读取安装包头失败: {e}"))?;
        let mut head = vec![0u8; expected_magic.len()];
        f.read_exact(&mut head)
            .map_err(|_| "安装包文件头不完整".to_string())?;
        if head.as_slice() != expected_magic {
            return Err("安装包文件格式校验失败，已中止更新".to_string());
        }
    }
    let actual_sha = sha256_file(path)?;
    if !actual_sha.eq_ignore_ascii_case(expected_sha256) {
        return Err("安装包 SHA-256 校验失败，已中止更新".to_string());
    }
    Ok(())
}

fn current_exe_dir() -> Option<PathBuf> {
    std::env::current_exe()
        .ok()
        .and_then(|p| p.parent().map(|d| d.to_path_buf()))
}

fn is_dir_writable(dir: &Path) -> bool {
    let probe = dir.join(format!(
        ".muse_helm_write_probe_{}",
        std::process::id()
    ));
    match File::create(&probe) {
        Ok(mut f) => {
            let ok = f.write_all(b"ok").is_ok();
            drop(f);
            let _ = fs::remove_file(&probe);
            ok
        }
        Err(_) => false,
    }
}

pub fn evaluate_self_replace_capability() -> (bool, Option<String>) {
    if cfg!(debug_assertions) && !cfg!(test) {
        return (
            false,
            Some("当前为开发调试构建，仅支持校验演练，不原地替换调试程序".to_string()),
        );
    }
    let Some(dir) = current_exe_dir() else {
        return (false, Some("无法定位当前程序所在目录".to_string()));
    };
    if !is_dir_writable(&dir) {
        return (
            false,
            Some("当前程序目录无写入权限，请以管理员权限重启或导出手动替换".to_string()),
        );
    }
    (true, None)
}

fn staging_dir_for_windows_update(can_self_replace: bool) -> PathBuf {
    if can_self_replace {
        if let Some(dir) = current_exe_dir() {
            return dir;
        }
    }
    std::env::temp_dir().join("muse_helm_update")
}

fn staged_windows_new_path(can_self_replace: bool) -> PathBuf {
    staging_dir_for_windows_update(can_self_replace).join(format!("{WINDOWS_EXE_NAME}.new"))
}

fn staged_windows_part_path(can_self_replace: bool) -> PathBuf {
    staging_dir_for_windows_update(can_self_replace).join(format!("{WINDOWS_EXE_NAME}.part"))
}

fn is_android_sync_needed(cloud_android: Option<&AndroidReleaseAsset>) -> bool {
    let Some(and) = cloud_android else {
        return false;
    };
    let local_code = android_update::resolve_android_update()
        .map(|(m, _)| m.version_code)
        .unwrap_or(0);
    and.version_code > local_code
}

async fn download_to_part_with_candidates<F>(
    proxy_cfg: &ProxyConfig,
    candidates: &[DownloadCandidate],
    part_path: &Path,
    expected_size: u64,
    mut cancel_rx: watch::Receiver<bool>,
    mut on_progress: F,
) -> Result<(), String>
where
    F: FnMut(u64, u64, u64, u8),
{
    if candidates.is_empty() {
        return Err("更新清单缺少可用的下载地址".to_string());
    }
    if let Some(parent) = part_path.parent() {
        fs::create_dir_all(parent).map_err(|e| format!("创建临时目录失败: {e}"))?;
    }

    let ua = format!("MuseHelm-Windows/{APP_VERSION}");
    let (client, _) = proxy::build_http_client(proxy_cfg, 12, None, Some(&ua))?;
    let mut last_err = "下载更新失败".to_string();

    for cand in candidates {
        if *cancel_rx.borrow() {
            let _ = fs::remove_file(part_path);
            return Err("已取消更新下载".to_string());
        }

        let mut req = client.get(&cand.url).header("Cache-Control", "no-store");
        if cand.accept_octet_stream {
            req = req.header("Accept", "application/octet-stream");
        }

        let resp = match req.send().await {
            Ok(r) if r.status().is_success() => r,
            Ok(r) => {
                last_err = format!("下载失败（HTTP {}）", r.status().as_u16());
                continue;
            }
            Err(e) => {
                last_err = format!("下载请求失败: {e}");
                continue;
            }
        };

        let total = resp.content_length().filter(|&v| v > 0).unwrap_or(expected_size);
        let mut out = File::create(part_path).map_err(|e| format!("创建临时安装包失败: {e}"))?;
        let mut stream = resp.bytes_stream();
        let mut written = 0u64;
        let mut win_start = Instant::now();
        let mut win_bytes = 0u64;
        let mut speed_bps = 0u64;
        let mut last_emit = Instant::now() - Duration::from_secs(1);

        on_progress(0, total, 0, 0);

        let mut stream_ok = true;
        loop {
            let next_chunk = tokio::select! {
                biased;
                _ = cancel_rx.changed() => {
                    if *cancel_rx.borrow() {
                        drop(out);
                        let _ = fs::remove_file(part_path);
                        return Err("已取消更新下载".to_string());
                    }
                    continue;
                }
                chunk = stream.next() => chunk,
            };

            match next_chunk {
                Some(Ok(bytes)) => {
                    if let Err(e) = out.write_all(&bytes) {
                        drop(out);
                        let _ = fs::remove_file(part_path);
                        return Err(format!("写入安装包失败: {e}"));
                    }
                    let len = bytes.len() as u64;
                    written += len;
                    win_bytes += len;

                    let win_elapsed = win_start.elapsed().as_secs_f64();
                    if win_elapsed >= 0.35 {
                        speed_bps = (win_bytes as f64 / win_elapsed) as u64;
                        win_start = Instant::now();
                        win_bytes = 0;
                    }
                    if last_emit.elapsed() >= Duration::from_millis(100) || written >= total {
                        let pct = if total > 0 {
                            ((written.saturating_mul(100)) / total).min(100) as u8
                        } else {
                            0
                        };
                        on_progress(written, total, speed_bps, pct);
                        last_emit = Instant::now();
                    }
                }
                Some(Err(e)) => {
                    last_err = format!("下载中断: {e}");
                    stream_ok = false;
                    break;
                }
                None => break,
            }
        }

        if stream_ok {
            if let Err(e) = out.flush() {
                drop(out);
                let _ = fs::remove_file(part_path);
                return Err(format!("刷新安装包缓存失败: {e}"));
            }
            drop(out);
            let pct = if total > 0 {
                ((written.saturating_mul(100)) / total).min(100) as u8
            } else {
                100
            };
            on_progress(written, total, speed_bps, pct);
            return Ok(());
        } else {
            drop(out);
            let _ = fs::remove_file(part_path);
        }
    }

    Err(last_err)
}

/// Core check workflow (supports injected endpoints for tests).
pub async fn check_for_updates_with_endpoints(
    state: Arc<AppState>,
    manual: bool,
    endpoints: ReleaseSourceEndpoints,
) -> AppUpdateStatus {
    if state.app_update.busy.swap(true, Ordering::SeqCst) {
        return state.app_update.snapshot();
    }

    let _busy_guard = ResetAtomicBoolGuard(&state.app_update.busy);
    let (proxy_cfg, skipped_version) = {
        let cfg = state.config.read().unwrap();
        (cfg.proxy.clone(), cfg.update.skipped_version.clone())
    };

    {
        let mut st = state.app_update.status.write().unwrap();
        if manual || st.phase == "idle" || st.phase == "error" || st.phase == "up_to_date" {
            st.phase = "checking".to_string();
            st.error = None;
        }
    }
    state.emit_app_update_status();

    let now_ms = Utc::now().timestamp_millis();
    let result = fetch_release_manifest(&proxy_cfg, &endpoints).await;

    match result {
        Ok(fetched) => {
            {
                let mut cfg = state.config.write().unwrap();
                cfg.update.last_checked_at = now_ms;
                let _ = save_config(&cfg);
            }

            let win_newer = fetched
                .manifest
                .windows
                .as_ref()
                .filter(|w| is_newer_version(&w.version, APP_VERSION));
            let android_sync_needed = is_android_sync_needed(fetched.manifest.android.as_ref());
            let (can_replace, block_reason) = evaluate_self_replace_capability();

            let staged_ready = if let Some(w) = win_newer {
                let staged = staged_windows_new_path(can_replace);
                verify_downloaded_binary(&staged, w.size_bytes, &w.sha256, b"MZ").is_ok()
            } else {
                false
            };

            let latest_windows = win_newer.map(|w| WindowsUpdateInfo {
                version: w.version.clone(),
                file_name: w.file_name.clone(),
                sha256: w.sha256.clone(),
                size_bytes: w.size_bytes,
            });
            let latest_android = fetched.manifest.android.as_ref().map(|a| {
                AndroidUpdateCloudInfo {
                    version_code: a.version_code,
                    version_name: a.version_name.clone(),
                    file_name: a.file_name.clone(),
                    sha256: a.sha256.clone(),
                    size_bytes: a.size_bytes,
                    min_sdk: a.min_sdk,
                }
            });

            let skipped = latest_windows
                .as_ref()
                .map(|w| !skipped_version.trim().is_empty() && w.version == skipped_version.trim())
                .unwrap_or(false);

            *state.app_update.cached_release.write().unwrap() = Some(fetched.clone());

            {
                let mut st = state.app_update.status.write().unwrap();
                st.current_version = APP_VERSION.to_string();
                st.latest_windows = latest_windows.clone();
                st.latest_android = latest_android;
                st.android_sync_needed = android_sync_needed;
                st.changelog = fetched.manifest.changelog.clone();
                st.published_at = fetched.manifest.published_at.clone();
                st.last_checked_at = now_ms;
                st.can_self_replace = can_replace;
                st.self_replace_block_reason = block_reason;
                st.staged_ready = staged_ready;
                st.skipped = skipped;
                st.error = None;
                st.downloaded_bytes = if staged_ready {
                    latest_windows.as_ref().map(|w| w.size_bytes).unwrap_or(0)
                } else {
                    0
                };
                st.total_bytes = latest_windows.as_ref().map(|w| w.size_bytes).unwrap_or(0);
                st.speed_bps = 0;
                st.percent = if staged_ready { 100 } else { 0 };
                st.phase = if latest_windows.is_some() {
                    if staged_ready {
                        "ready_to_install".to_string()
                    } else {
                        "available".to_string()
                    }
                } else {
                    "up_to_date".to_string()
                };
            }
            state.emit_app_update_status();
        }
        Err(FetchReleaseError::NoReleaseYet) => {
            {
                let mut cfg = state.config.write().unwrap();
                cfg.update.last_checked_at = now_ms;
                let _ = save_config(&cfg);
            }
            {
                let mut st = state.app_update.status.write().unwrap();
                st.last_checked_at = now_ms;
                st.latest_windows = None;
                st.latest_android = None;
                st.android_sync_needed = false;
                st.staged_ready = false;
                st.skipped = false;
                st.phase = if manual {
                    "up_to_date".to_string()
                } else {
                    "idle".to_string()
                };
                st.error = if manual {
                    Some("仓库尚未发布正式 Release 版本".to_string())
                } else {
                    None
                };
            }
            state.emit_app_update_status();
        }
        Err(FetchReleaseError::Message(msg)) => {
            {
                let mut st = state.app_update.status.write().unwrap();
                if manual {
                    st.phase = "error".to_string();
                    st.error = Some(msg);
                } else {
                    // Silent background check never alarms user on transient offline state
                    if st.phase == "checking" {
                        st.phase = "idle".to_string();
                    }
                }
            }
            state.emit_app_update_status();
        }
    }

    state.app_update.snapshot()
}

pub async fn check_for_updates(state: Arc<AppState>, manual: bool) -> AppUpdateStatus {
    check_for_updates_with_endpoints(state, manual, ReleaseSourceEndpoints::default()).await
}

pub fn spawn_windows_update_download(state: Arc<AppState>) -> Result<(), String> {
    spawn_windows_update_download_with_endpoints(state, false)
}

pub fn spawn_windows_update_download_with_endpoints(
    state: Arc<AppState>,
    allow_loopback_http: bool,
) -> Result<(), String> {
    let fetched = state
        .app_update
        .cached_release
        .read()
        .unwrap()
        .clone()
        .ok_or_else(|| "请先检查更新".to_string())?;
    let win_asset = fetched
        .manifest
        .windows
        .clone()
        .filter(|w| is_newer_version(&w.version, APP_VERSION))
        .ok_or_else(|| "当前没有可下载的电脑端新版本".to_string())?;

    if state.app_update.busy.swap(true, Ordering::SeqCst) {
        return Err("正在检查或下载更新，请稍候".to_string());
    }

    let (cancel_tx, cancel_rx) = watch::channel(false);
    *state.app_update.cancel_tx.lock().unwrap() = Some(cancel_tx);

    let st_clone = Arc::clone(&state);
    tauri::async_runtime::spawn(async move {
        let _busy_guard = ResetAtomicBoolGuard(&st_clone.app_update.busy);
        let (proxy_cfg, auto_sync_android) = {
            let cfg = st_clone.config.read().unwrap();
            (cfg.proxy.clone(), cfg.update.auto_sync_android_ota)
        };
        let (can_replace, block_reason) = evaluate_self_replace_capability();
        let staged_new = staged_windows_new_path(can_replace);
        let staged_part = staged_windows_part_path(can_replace);

        // Reuse verified cached binary if already present
        let already_verified = verify_downloaded_binary(
            &staged_new,
            win_asset.size_bytes,
            &win_asset.sha256,
            b"MZ",
        )
        .is_ok();

        if !already_verified {
            {
                let mut st = st_clone.app_update.status.write().unwrap();
                st.phase = "downloading".to_string();
                st.downloaded_bytes = 0;
                st.total_bytes = win_asset.size_bytes;
                st.speed_bps = 0;
                st.percent = 0;
                st.error = None;
                st.can_self_replace = can_replace;
                st.self_replace_block_reason = block_reason.clone();
            }
            st_clone.emit_app_update_status();

            let api_asset = fetched.api_assets.get(&win_asset.asset_name);
            let candidates = build_download_candidates(
                &win_asset.mirrors,
                api_asset,
                win_asset.size_bytes,
                &win_asset.url,
                allow_loopback_http,
            );

            let progress_state = Arc::clone(&st_clone);
            let dl_res = download_to_part_with_candidates(
                &proxy_cfg,
                &candidates,
                &staged_part,
                win_asset.size_bytes,
                cancel_rx.clone(),
                move |downloaded, total, speed, pct| {
                    {
                        let mut st = progress_state.app_update.status.write().unwrap();
                        st.downloaded_bytes = downloaded;
                        st.total_bytes = total;
                        st.speed_bps = speed;
                        st.percent = pct;
                    }
                    progress_state.emit_app_update_status();
                },
            )
            .await;

            if let Err(err_msg) = dl_res {
                let cancelled = *cancel_rx.borrow();
                {
                    let mut st = st_clone.app_update.status.write().unwrap();
                    st.speed_bps = 0;
                    if cancelled {
                        st.phase = "available".to_string();
                        st.downloaded_bytes = 0;
                        st.percent = 0;
                        st.error = None;
                    } else {
                        st.phase = "error".to_string();
                        st.error = Some(err_msg);
                    }
                }
                *st_clone.app_update.cancel_tx.lock().unwrap() = None;
                st_clone.emit_app_update_status();
                return;
            }

            {
                let mut st = st_clone.app_update.status.write().unwrap();
                st.phase = "verifying".to_string();
                st.speed_bps = 0;
                st.percent = 100;
            }
            st_clone.emit_app_update_status();

            let verify_part = staged_part.clone();
            let verify_new = staged_new.clone();
            let expected_size = win_asset.size_bytes;
            let expected_sha = win_asset.sha256.clone();
            let verify_res = tokio::task::spawn_blocking(move || {
                verify_downloaded_binary(&verify_part, expected_size, &expected_sha, b"MZ")?;
                let _ = fs::remove_file(&verify_new);
                fs::rename(&verify_part, &verify_new)
                    .map_err(|e| format!("暂存更新安装包失败: {e}"))?;
                Ok::<(), String>(())
            })
            .await
            .unwrap_or_else(|e| Err(format!("校验任务异常: {e}")));

            if let Err(err_msg) = verify_res {
                let _ = fs::remove_file(&staged_part);
                {
                    let mut st = st_clone.app_update.status.write().unwrap();
                    st.phase = "error".to_string();
                    st.staged_ready = false;
                    st.error = Some(err_msg);
                }
                *st_clone.app_update.cancel_tx.lock().unwrap() = None;
                st_clone.emit_app_update_status();
                return;
            }
        }

        // Optionally sync companion Android OTA package into exe dir (non-fatal)
        if auto_sync_android && can_replace && is_android_sync_needed(fetched.manifest.android.as_ref()) {
            if let Some(ref android_asset) = fetched.manifest.android {
                let _ = sync_android_ota_inner(
                    Arc::clone(&st_clone),
                    &proxy_cfg,
                    &fetched,
                    android_asset,
                    allow_loopback_http,
                )
                .await;
            }
        }

        {
            let mut st = st_clone.app_update.status.write().unwrap();
            st.phase = "ready_to_install".to_string();
            st.staged_ready = true;
            st.downloaded_bytes = win_asset.size_bytes;
            st.total_bytes = win_asset.size_bytes;
            st.speed_bps = 0;
            st.percent = 100;
            st.can_self_replace = can_replace;
            st.self_replace_block_reason = block_reason;
            st.error = None;
        }
        *st_clone.app_update.cancel_tx.lock().unwrap() = None;
        st_clone.emit_app_update_status();
    });

    Ok(())
}

pub fn cancel_active_update(state: &Arc<AppState>) -> AppUpdateStatus {
    if let Some(tx) = state.app_update.cancel_tx.lock().unwrap().take() {
        let _ = tx.send(true);
    }
    let (can_replace, _) = evaluate_self_replace_capability();
    let _ = fs::remove_file(staged_windows_part_path(can_replace));
    {
        let mut st = state.app_update.status.write().unwrap();
        if st.phase == "downloading" || st.phase == "verifying" {
            st.phase = if st.latest_windows.is_some() {
                "available".to_string()
            } else {
                "idle".to_string()
            };
            st.downloaded_bytes = 0;
            st.speed_bps = 0;
            st.percent = 0;
            st.error = None;
        }
    }
    state.emit_app_update_status();
    state.app_update.snapshot()
}

pub fn skip_update_version(state: &Arc<AppState>, version: String) -> Result<AppUpdateStatus, String> {
    let clean = version.trim().to_string();
    {
        let mut cfg = state.config.write().unwrap();
        cfg.update.skipped_version = clean.clone();
        save_config(&cfg)?;
    }
    {
        let mut st = state.app_update.status.write().unwrap();
        st.skipped = st
            .latest_windows
            .as_ref()
            .map(|w| !clean.is_empty() && w.version == clean)
            .unwrap_or(false);
    }
    state.emit_app_update_status();
    Ok(state.app_update.snapshot())
}

async fn sync_android_ota_inner(
    state: Arc<AppState>,
    proxy_cfg: &ProxyConfig,
    fetched: &FetchedRelease,
    android_asset: &AndroidReleaseAsset,
    allow_loopback_http: bool,
) -> Result<(), String> {
    if !is_android_sync_needed(Some(android_asset)) {
        {
            let mut st = state.app_update.status.write().unwrap();
            st.android_sync_needed = false;
            st.android_sync_message = Some("本地手机安装包已是最新".to_string());
        }
        state.emit_app_update_status();
        return Ok(());
    }

    let Some(target_dir) = current_exe_dir() else {
        return Err("无法定位当前程序目录".to_string());
    };
    if cfg!(debug_assertions) && !cfg!(test) {
        let msg = "开发调试构建不自动覆盖本地手机 OTA 包".to_string();
        {
            let mut st = state.app_update.status.write().unwrap();
            st.android_sync_message = Some(msg.clone());
        }
        state.emit_app_update_status();
        return Err(msg);
    }
    if !is_dir_writable(&target_dir) {
        let msg = "程序目录不可写，无法同步手机局域网安装包".to_string();
        {
            let mut st = state.app_update.status.write().unwrap();
            st.android_sync_message = Some(msg.clone());
        }
        state.emit_app_update_status();
        return Err(msg);
    }

    sync_android_ota_into_dir(
        state,
        proxy_cfg,
        fetched,
        android_asset,
        &target_dir,
        allow_loopback_http,
    )
    .await
}

pub async fn sync_android_ota_into_dir(
    state: Arc<AppState>,
    proxy_cfg: &ProxyConfig,
    fetched: &FetchedRelease,
    android_asset: &AndroidReleaseAsset,
    target_dir: &Path,
    allow_loopback_http: bool,
) -> Result<(), String> {
    if state.app_update.android_sync_busy.swap(true, Ordering::SeqCst) {
        return Err("正在同步手机安装包，请稍候".to_string());
    }
    let _guard = ResetAtomicBoolGuard(&state.app_update.android_sync_busy);

    // Anti-downgrade guard against the exact target directory
    if let Some((local_manifest, _)) = android_update::load_android_update_from_dir(target_dir) {
        if local_manifest.version_code >= android_asset.version_code {
            {
                let mut st = state.app_update.status.write().unwrap();
                st.android_sync_needed = false;
                st.android_syncing = false;
                st.android_sync_message = Some(format!(
                    "本地手机安装包 V{} 不低于云端版本，已跳过",
                    local_manifest.version_name
                ));
            }
            state.emit_app_update_status();
            return Ok(());
        }
    }

    {
        let mut st = state.app_update.status.write().unwrap();
        st.android_syncing = true;
        st.android_sync_message = Some(format!(
            "正在同步手机局域网安装包 V{}…",
            android_asset.version_name
        ));
    }
    state.emit_app_update_status();

    let api_asset = fetched.api_assets.get(&android_asset.asset_name);
    let candidates = build_download_candidates(
        &android_asset.mirrors,
        api_asset,
        android_asset.size_bytes,
        &android_asset.url,
        allow_loopback_http,
    );

    let part_path = target_dir.join(format!("{}.part", android_asset.file_name));
    let (_tx, rx) = watch::channel(false);
    let dl_res = download_to_part_with_candidates(
        proxy_cfg,
        &candidates,
        &part_path,
        android_asset.size_bytes,
        rx,
        |_, _, _, _| {},
    )
    .await;

    if let Err(e) = dl_res {
        let _ = fs::remove_file(&part_path);
        {
            let mut st = state.app_update.status.write().unwrap();
            st.android_syncing = false;
            st.android_sync_message = Some(format!("手机包同步失败：{e}"));
        }
        state.emit_app_update_status();
        return Err(e);
    }

    let manifest_out = AndroidUpdateManifest {
        version_code: android_asset.version_code,
        version_name: android_asset.version_name.clone(),
        file_name: android_asset.file_name.clone(),
        sha256: android_asset.sha256.clone(),
        size_bytes: android_asset.size_bytes,
        min_sdk: android_asset.min_sdk,
        changelog: fetched.manifest.changelog.clone(),
        published_at: fetched.manifest.published_at.clone(),
    };

    let part_clone = part_path.clone();
    let dir_clone = target_dir.to_path_buf();
    let manifest_clone = manifest_out.clone();
    let commit_res = tokio::task::spawn_blocking(move || {
        // APK is a ZIP archive (PK\x03\x04)
        verify_downloaded_binary(
            &part_clone,
            manifest_clone.size_bytes,
            &manifest_clone.sha256,
            b"PK\x03\x04",
        )?;
        let apk_final = dir_clone.join(&manifest_clone.file_name);
        fs::rename(&part_clone, &apk_final)
            .map_err(|e| format!("写入手机 APK 失败: {e}"))?;

        let manifest_tmp = dir_clone.join(format!("{MANIFEST_FILE_NAME}.tmp"));
        let manifest_final = dir_clone.join(MANIFEST_FILE_NAME);
        let json = serde_json::to_string_pretty(&manifest_clone)
            .map_err(|e| format!("序列化手机更新清单失败: {e}"))?;
        fs::write(&manifest_tmp, json)
            .map_err(|e| format!("写入手机更新清单失败: {e}"))?;
        fs::rename(&manifest_tmp, &manifest_final)
            .map_err(|e| format!("替换手机更新清单失败: {e}"))?;
        Ok::<(), String>(())
    })
    .await
    .unwrap_or_else(|e| Err(format!("手机包校验异常: {e}")));

    match commit_res {
        Ok(()) => {
            {
                let mut st = state.app_update.status.write().unwrap();
                st.android_syncing = false;
                st.android_sync_needed = false;
                st.android_sync_message = Some(format!(
                    "已同步手机局域网安装包 V{}",
                    android_asset.version_name
                ));
            }
            state.emit_app_update_status();
            state.notify_all_devices_snapshot();
            state.emit_ui_event("devices-updated");
            Ok(())
        }
        Err(e) => {
            let _ = fs::remove_file(&part_path);
            {
                let mut st = state.app_update.status.write().unwrap();
                st.android_syncing = false;
                st.android_sync_message = Some(format!("手机包校验失败：{e}"));
            }
            state.emit_app_update_status();
            Err(e)
        }
    }
}

pub async fn trigger_manual_android_ota_sync(state: Arc<AppState>) -> Result<(), String> {
    let fetched = state
        .app_update
        .cached_release
        .read()
        .unwrap()
        .clone()
        .ok_or_else(|| "请先检查更新".to_string())?;
    let android_asset = fetched
        .manifest
        .android
        .clone()
        .ok_or_else(|| "当前云端版本不含手机安装包".to_string())?;
    let proxy_cfg = state.config.read().unwrap().proxy.clone();
    sync_android_ota_inner(state, &proxy_cfg, &fetched, &android_asset, false).await
}

/// Swap `cur_exe` with `staged_new` atomically using same-directory `.old` rename with rollback.
pub fn swap_executable_atomic(cur_exe: &Path, staged_new: &Path) -> Result<PathBuf, String> {
    let parent = cur_exe
        .parent()
        .ok_or_else(|| "无法解析当前程序目录".to_string())?;
    let file_name = cur_exe
        .file_name()
        .and_then(|s| s.to_str())
        .ok_or_else(|| "无法解析当前程序文件名".to_string())?;
    let old_exe = parent.join(format!("{file_name}.old"));

    if old_exe.exists() {
        let _ = fs::remove_file(&old_exe);
    }

    fs::rename(cur_exe, &old_exe)
        .map_err(|e| format!("无法移走旧版本程序（可能被杀软或权限阻止）: {e}"))?;

    if let Err(e) = fs::rename(staged_new, cur_exe) {
        let _ = fs::rename(&old_exe, cur_exe);
        return Err(format!("无法写入新版本程序，已回滚原程序: {e}"));
    }

    Ok(old_exe)
}

pub fn apply_staged_windows_update(
    state: &Arc<AppState>,
    start_minimized: bool,
) -> Result<(), String> {
    let (can_replace, reason) = evaluate_self_replace_capability();
    if !can_replace {
        return Err(reason.unwrap_or_else(|| "当前环境不支持原地自替换".to_string()));
    }
    let win_info = state
        .app_update
        .status
        .read()
        .unwrap()
        .latest_windows
        .clone()
        .ok_or_else(|| "没有待安装的新版本".to_string())?;

    let staged_new = staged_windows_new_path(true);
    verify_downloaded_binary(&staged_new, win_info.size_bytes, &win_info.sha256, b"MZ")?;

    let cur_exe = std::env::current_exe().map_err(|e| format!("获取当前程序路径失败: {e}"))?;

    {
        let mut st = state.app_update.status.write().unwrap();
        st.phase = "installing".to_string();
        st.error = None;
    }
    state.emit_app_update_status();

    let old_exe = swap_executable_atomic(&cur_exe, &staged_new)?;

    let mut cmd = std::process::Command::new(&cur_exe);
    cmd.arg("--wait-pid")
        .arg(std::process::id().to_string())
        .arg("--updated-from")
        .arg(APP_VERSION);
    if start_minimized {
        cmd.arg("--minimized");
    }

    if let Err(e) = cmd.spawn() {
        // Roll back immediately so the user never ends up with a broken binary
        let _ = fs::rename(&cur_exe, &staged_new);
        let _ = fs::rename(&old_exe, &cur_exe);
        {
            let mut st = state.app_update.status.write().unwrap();
            st.phase = "error".to_string();
            st.error = Some(format!("启动新版本失败，已恢复旧版: {e}"));
        }
        state.emit_app_update_status();
        return Err(format!("启动新版本失败，已恢复旧版: {e}"));
    }

    Ok(())
}

pub fn export_staged_windows_update_to_downloads(state: &Arc<AppState>) -> Result<String, String> {
    let win_info = state
        .app_update
        .status
        .read()
        .unwrap()
        .latest_windows
        .clone()
        .ok_or_else(|| "没有已下载的新版本".to_string())?;
    let (can_replace, _) = evaluate_self_replace_capability();
    let staged_new = staged_windows_new_path(can_replace);
    verify_downloaded_binary(&staged_new, win_info.size_bytes, &win_info.sha256, b"MZ")?;

    let downloads = dirs::download_dir()
        .or_else(dirs::home_dir)
        .ok_or_else(|| "无法定位系统下载目录".to_string())?;
    let dest_dir = downloads.join("Muse_Helm");
    fs::create_dir_all(&dest_dir).map_err(|e| format!("创建下载目录失败: {e}"))?;
    let dest = dest_dir.join(format!("Muse_Helm-v{}.exe", win_info.version));
    fs::copy(&staged_new, &dest).map_err(|e| format!("导出安装包失败: {e}"))?;
    Ok(dest.to_string_lossy().to_string())
}

#[cfg(windows)]
fn wait_for_pid_exit(pid: u32, timeout_ms: u32) {
    use windows::Win32::Foundation::CloseHandle;
    use windows::Win32::System::Threading::{OpenProcess, WaitForSingleObject, PROCESS_SYNCHRONIZE};

    if pid == 0 || pid == std::process::id() {
        return;
    }
    unsafe {
        if let Ok(handle) = OpenProcess(PROCESS_SYNCHRONIZE, false, pid) {
            let _ = WaitForSingleObject(handle, timeout_ms);
            let _ = CloseHandle(handle);
        }
    }
}

#[cfg(not(windows))]
fn wait_for_pid_exit(_pid: u32, _timeout_ms: u32) {}

fn cleanup_stale_update_files(retry: bool) {
    let Some(cur_exe) = std::env::current_exe().ok() else {
        return;
    };
    let Some(dir) = cur_exe.parent() else {
        return;
    };
    let exe_name = cur_exe
        .file_name()
        .and_then(|s| s.to_str())
        .unwrap_or(WINDOWS_EXE_NAME);
    let old_exe = dir.join(format!("{exe_name}.old"));
    let part_exe = dir.join(format!("{exe_name}.part"));

    let _ = fs::remove_file(&part_exe);

    let attempts = if retry { 8 } else { 1 };
    for idx in 0..attempts {
        if !old_exe.exists() {
            break;
        }
        if fs::remove_file(&old_exe).is_ok() {
            break;
        }
        if idx + 1 < attempts {
            std::thread::sleep(Duration::from_millis(150));
        }
    }
}

/// Must be called at the very beginning of `lib::run()`, BEFORE `tauri_plugin_single_instance`
/// and port binding, so the updated binary waits cleanly for the previous process to exit.
pub fn handle_startup_update_args() -> Option<String> {
    let args: Vec<String> = std::env::args().collect();
    let mut wait_pid: Option<u32> = None;
    let mut updated_from: Option<String> = None;

    let mut i = 1usize;
    while i < args.len() {
        if args[i] == "--wait-pid" && i + 1 < args.len() {
            wait_pid = args[i + 1].parse::<u32>().ok();
            i += 2;
        } else if args[i] == "--updated-from" && i + 1 < args.len() {
            updated_from = Some(args[i + 1].trim().to_string());
            i += 2;
        } else {
            i += 1;
        }
    }

    if let Some(pid) = wait_pid {
        wait_for_pid_exit(pid, 15_000);
        // Short grace pause so Windows finishes releasing single-instance mutex & TCP 28910
        std::thread::sleep(Duration::from_millis(180));
        cleanup_stale_update_files(true);
    } else {
        cleanup_stale_update_files(false);
    }

    updated_from
        .filter(|old| !old.is_empty() && old != APP_VERSION)
        .map(|old| format!("已从 V{old} 升级到 V{APP_VERSION}"))
}

struct ResetAtomicBoolGuard<'a>(&'a AtomicBool);
impl Drop for ResetAtomicBoolGuard<'_> {
    fn drop(&mut self) {
        self.0.store(false, Ordering::SeqCst);
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::config::AppConfig;
    use axum::{routing::get, Router};
    use tokio::net::TcpListener;
    use uuid::Uuid;

    const VALID_SHA_A: &str = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    fn sha256_bytes(data: &[u8]) -> String {
        let mut h = Sha256::new();
        h.update(data);
        h.finalize().iter().map(|b| format!("{b:02x}")).collect()
    }

    fn temp_dir(label: &str) -> PathBuf {
        let dir = std::env::temp_dir().join(format!(
            "muse_helm_update_test_{label}_{}",
            Uuid::new_v4().simple()
        ));
        fs::create_dir_all(&dir).unwrap();
        dir
    }

    #[test]
    fn compares_semver_strictly() {
        assert_eq!(parse_semver("2.8.0"), Some((2, 8, 0)));
        assert_eq!(parse_semver("v2.10.3"), Some((2, 10, 3)));
        assert_eq!(parse_semver("V3.0.0-rc1"), Some((3, 0, 0)));
        assert_eq!(parse_semver("2.8"), None);
        assert_eq!(parse_semver("abc"), None);

        assert!(is_newer_version("2.8.0", "2.7.0"));
        assert!(is_newer_version("2.10.0", "2.9.9"));
        assert!(is_newer_version("3.0.0", "2.99.99"));
        assert!(!is_newer_version("2.7.0", "2.7.0"));
        assert!(!is_newer_version("2.6.9", "2.7.0"));
    }

    #[test]
    fn validates_manifest_and_rejects_bad_fields() {
        let ok_json = serde_json::json!({
            "schemaVersion": 1,
            "releaseVersion": "2.9.0",
            "publishedAt": "2026-12-25",
            "changelog": ["  新增自升级  ", ""],
            "windows": {
                "version": "2.9.0",
                "fileName": "Muse_Helm.exe",
                "sha256": VALID_SHA_A.to_ascii_uppercase(),
                "sizeBytes": 123456,
                "url": "https://github.com/heng0426/Muse_Helm/releases/download/v2.9.0/Muse_Helm.exe",
                "mirrors": ["https://mirror.example.com/Muse_Helm.exe", "http://insecure.example.com/bad.exe"]
            },
            "android": {
                "versionCode": 25,
                "versionName": "2.9.0",
                "fileName": "Muse_Helm-android.apk",
                "sha256": VALID_SHA_A,
                "sizeBytes": 654321,
                "minSdk": 28,
                "url": "https://github.com/heng0426/Muse_Helm/releases/download/v2.9.0/Muse_Helm-android.apk"
            }
        })
        .to_string();

        let parsed = parse_and_validate_manifest(&ok_json, false).expect("valid manifest");
        assert_eq!(parsed.changelog, vec!["新增自升级"]);
        let win = parsed.windows.unwrap();
        assert_eq!(win.sha256, VALID_SHA_A);
        assert_eq!(win.asset_name, "Muse_Helm.exe");
        assert_eq!(win.mirrors, vec!["https://mirror.example.com/Muse_Helm.exe"]);

        // Reject path traversal
        let traversal = serde_json::json!({
            "windows": {
                "version": "2.9.0",
                "fileName": "../Muse_Helm.exe",
                "sha256": VALID_SHA_A,
                "sizeBytes": 100,
                "url": "https://example.com/Muse_Helm.exe"
            }
        })
        .to_string();
        assert!(parse_and_validate_manifest(&traversal, false).is_err());

        // Reject non-HTTPS direct url when loopback http not allowed
        let insecure = serde_json::json!({
            "windows": {
                "version": "2.9.0",
                "fileName": "Muse_Helm.exe",
                "sha256": VALID_SHA_A,
                "sizeBytes": 100,
                "url": "http://evil.example.com/Muse_Helm.exe"
            }
        })
        .to_string();
        assert!(parse_and_validate_manifest(&insecure, false).is_err());
    }

    #[test]
    fn swaps_executable_atomically_and_rolls_back_on_missing_staged_file() {
        let dir = temp_dir("swap");
        let cur = dir.join("Muse_Helm.exe");
        let staged = dir.join("Muse_Helm.exe.new");
        fs::write(&cur, b"MZ-old-binary").unwrap();
        fs::write(&staged, b"MZ-new-binary").unwrap();

        let old = swap_executable_atomic(&cur, &staged).expect("swap should succeed");
        assert_eq!(fs::read(&cur).unwrap(), b"MZ-new-binary");
        assert_eq!(fs::read(&old).unwrap(), b"MZ-old-binary");
        assert!(!staged.exists());

        // Rollback test when staged file is missing
        let missing = dir.join("missing.exe.new");
        let err = swap_executable_atomic(&cur, &missing);
        assert!(err.is_err());
        assert_eq!(fs::read(&cur).unwrap(), b"MZ-new-binary");

        let _ = fs::remove_dir_all(&dir);
    }

    #[tokio::test]
    async fn fetches_manifest_via_api_and_syncs_android_ota_with_anti_downgrade() {
        let exe_bytes = b"MZ\x90\x00fake-windows-release-binary-payload".to_vec();
        let apk_bytes = b"PK\x03\x04fake-android-apk-payload-v99".to_vec();
        let exe_sha = sha256_bytes(&exe_bytes);
        let apk_sha = sha256_bytes(&apk_bytes);

        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        let base = format!("http://{addr}");

        let manifest_json = serde_json::json!({
            "schemaVersion": 1,
            "releaseVersion": "9.9.9",
            "publishedAt": "2026-12-25",
            "changelog": ["端到端自升级测试"],
            "windows": {
                "version": "9.9.9",
                "fileName": "Muse_Helm.exe",
                "sha256": exe_sha,
                "sizeBytes": exe_bytes.len(),
                "url": format!("{base}/direct/Muse_Helm.exe")
            },
            "android": {
                "versionCode": 99,
                "versionName": "9.9.9",
                "fileName": "Muse_Helm-android.apk",
                "sha256": apk_sha,
                "sizeBytes": apk_bytes.len(),
                "minSdk": 28,
                "url": format!("{base}/direct/Muse_Helm-android.apk")
            }
        })
        .to_string();

        let api_latest_json = serde_json::json!({
            "tag_name": "v9.9.9",
            "assets": [
                {
                    "name": "release-manifest.json",
                    "url": format!("{base}/api/assets/1"),
                    "size": manifest_json.len()
                },
                {
                    "name": "Muse_Helm.exe",
                    "url": format!("{base}/api/assets/2"),
                    "size": exe_bytes.len()
                },
                {
                    "name": "Muse_Helm-android.apk",
                    "url": format!("{base}/api/assets/3"),
                    "size": apk_bytes.len()
                }
            ]
        })
        .to_string();

        let m_body = manifest_json.clone();
        let e_body = exe_bytes.clone();
        let a_body = apk_bytes.clone();
        let app = Router::new()
            .route(
                "/api/latest",
                get(move || {
                    let body = api_latest_json.clone();
                    async move { body }
                }),
            )
            .route(
                "/api/assets/1",
                get(move || {
                    let body = m_body.clone();
                    async move { body }
                }),
            )
            .route(
                "/api/assets/2",
                get(move || {
                    let body = e_body.clone();
                    async move { body }
                }),
            )
            .route(
                "/api/assets/3",
                get(move || {
                    let body = a_body.clone();
                    async move { body }
                }),
            );

        let srv = tokio::spawn(async move {
            axum::serve(listener, app).await.unwrap();
        });

        let mut cfg = AppConfig::default();
        cfg.proxy.mode = crate::config::ProxyMode::Direct;
        let state = AppState::new(cfg);

        let endpoints = ReleaseSourceEndpoints {
            api_latest_url: format!("{base}/api/latest"),
            direct_manifest_url: format!("{base}/direct/release-manifest.json"),
            allow_loopback_http: true,
        };

        let status = check_for_updates_with_endpoints(Arc::clone(&state), true, endpoints).await;
        assert_eq!(status.phase, "available");
        assert_eq!(status.latest_windows.as_ref().unwrap().version, "9.9.9");
        assert_eq!(status.latest_android.as_ref().unwrap().version_code, 99);

        // Test Android OTA sync into isolated dir + anti-downgrade guard
        let target_dir = temp_dir("android_sync");
        let fetched = state.app_update.cached_release.read().unwrap().clone().unwrap();
        let and_asset = fetched.manifest.android.clone().unwrap();
        let proxy_cfg = state.config.read().unwrap().proxy.clone();

        sync_android_ota_into_dir(
            Arc::clone(&state),
            &proxy_cfg,
            &fetched,
            &and_asset,
            &target_dir,
            true,
        )
        .await
        .expect("sync should write valid APK and manifest");

        let (loaded, loaded_apk) = android_update::load_android_update_from_dir(&target_dir)
            .expect("synced android OTA should load cleanly");
        assert_eq!(loaded.version_code, 99);
        assert_eq!(fs::read(&loaded_apk).unwrap(), apk_bytes);

        // Place a newer local versionCode (100) and verify cloud versionCode 99 does NOT downgrade it
        let newer_apk = b"PK\x03\x04local-newer-apk-v100";
        fs::write(target_dir.join("Muse_Helm-android.apk"), newer_apk).unwrap();
        let newer_manifest = AndroidUpdateManifest {
            version_code: 100,
            version_name: "10.0.0".to_string(),
            file_name: "Muse_Helm-android.apk".to_string(),
            sha256: sha256_bytes(newer_apk),
            size_bytes: newer_apk.len() as u64,
            min_sdk: 28,
            changelog: vec!["local dev build".to_string()],
            published_at: None,
        };
        fs::write(
            target_dir.join(MANIFEST_FILE_NAME),
            serde_json::to_string(&newer_manifest).unwrap(),
        )
        .unwrap();

        sync_android_ota_into_dir(
            Arc::clone(&state),
            &proxy_cfg,
            &fetched,
            &and_asset,
            &target_dir,
            true,
        )
        .await
        .expect("anti-downgrade should return Ok without overwriting");

        let (still_newer, _) = android_update::load_android_update_from_dir(&target_dir).unwrap();
        assert_eq!(still_newer.version_code, 100);
        assert_eq!(fs::read(target_dir.join("Muse_Helm-android.apk")).unwrap(), newer_apk);

        srv.abort();
        let _ = fs::remove_dir_all(&target_dir);
    }

    #[tokio::test]
    async fn falls_back_to_direct_manifest_when_api_fails_and_handles_404() {
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        let base = format!("http://{addr}");

        let fallback_manifest = serde_json::json!({
            "schemaVersion": 1,
            "releaseVersion": "8.0.0",
            "changelog": ["直连兜底通道"],
            "windows": {
                "version": "8.0.0",
                "fileName": "Muse_Helm.exe",
                "sha256": VALID_SHA_A,
                "sizeBytes": 42,
                "url": format!("{base}/dl/Muse_Helm.exe")
            }
        })
        .to_string();

        let app = Router::new()
            .route(
                "/api/rate-limited",
                get(|| async { axum::http::StatusCode::FORBIDDEN }),
            )
            .route(
                "/api/not-found",
                get(|| async { axum::http::StatusCode::NOT_FOUND }),
            )
            .route(
                "/direct/ok",
                get(move || {
                    let body = fallback_manifest.clone();
                    async move { body }
                }),
            )
            .route(
                "/direct/not-found",
                get(|| async { axum::http::StatusCode::NOT_FOUND }),
            );

        let srv = tokio::spawn(async move {
            axum::serve(listener, app).await.unwrap();
        });

        let mut cfg = AppConfig::default();
        cfg.proxy.mode = crate::config::ProxyMode::Direct;
        let state = AppState::new(cfg);

        // 1. API 403 -> falls back cleanly to direct manifest URL
        let status = check_for_updates_with_endpoints(
            Arc::clone(&state),
            true,
            ReleaseSourceEndpoints {
                api_latest_url: format!("{base}/api/rate-limited"),
                direct_manifest_url: format!("{base}/direct/ok"),
                allow_loopback_http: true,
            },
        )
        .await;
        assert_eq!(status.phase, "available");
        assert_eq!(status.latest_windows.as_ref().unwrap().version, "8.0.0");

        // 2. Both 404 -> friendly "尚未发布正式 Release 版本" instead of error phase
        let status404 = check_for_updates_with_endpoints(
            Arc::clone(&state),
            true,
            ReleaseSourceEndpoints {
                api_latest_url: format!("{base}/api/not-found"),
                direct_manifest_url: format!("{base}/direct/not-found"),
                allow_loopback_http: true,
            },
        )
        .await;
        assert_eq!(status404.phase, "up_to_date");
        assert!(status404.error.as_deref().unwrap_or("").contains("尚未发布"));

        srv.abort();
    }
}
