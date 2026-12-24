use crate::config::{ProxyConfig, ProxyMode};
use std::time::Duration;
use windows::core::PCWSTR;
use windows::Win32::System::Registry::{
    RegCloseKey, RegOpenKeyExW, RegQueryValueExW, HKEY, HKEY_CURRENT_USER, KEY_READ, REG_DWORD,
    REG_EXPAND_SZ, REG_SZ, REG_VALUE_TYPE,
};

const INTERNET_SETTINGS_SUBKEY: &str =
    r"Software\Microsoft\Windows\CurrentVersion\Internet Settings";

/// Normalize a user-supplied or Windows-registry proxy string into a reqwest-compatible URL.
pub fn normalize_proxy_url(raw: &str, default_scheme: &str) -> Option<String> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return None;
    }
    if let Some((scheme, rest)) = trimmed.split_once("://") {
        let rest = rest.trim();
        if rest.is_empty() {
            return None;
        }
        let lower_scheme = scheme.trim().to_ascii_lowercase();
        let normalized_scheme = match lower_scheme.as_str() {
            "socks" => "socks5h",
            other => other,
        };
        return Some(format!("{normalized_scheme}://{rest}"));
    }
    Some(format!("{default_scheme}://{trimmed}"))
}

/// Parse Windows `Internet Settings\ProxyServer` value, which may be either `host:port`
/// or a semicolon-delimited per-protocol map (`http=h:p;https=h:p;socks=h:p`).
pub fn parse_windows_proxy_server(raw: &str) -> Option<String> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return None;
    }
    if !trimmed.contains('=') {
        return normalize_proxy_url(trimmed, "http");
    }

    let mut entries: Vec<(String, String)> = Vec::new();
    for part in trimmed.split(';') {
        if let Some((k, v)) = part.split_once('=') {
            let key = k.trim().to_ascii_lowercase();
            let val = v.trim().to_string();
            if !key.is_empty() && !val.is_empty() {
                entries.push((key, val));
            }
        }
    }

    // In Windows IE/WinINET proxy syntax, `https=host:port` specifies an HTTP CONNECT proxy for HTTPS.
    for key in ["https", "http"] {
        if let Some((_, val)) = entries.iter().find(|(k, _)| k == key) {
            if let Some(url) = normalize_proxy_url(val, "http") {
                return Some(url);
            }
        }
    }
    for key in ["socks", "socks5", "socks5h", "socks4"] {
        if let Some((_, val)) = entries.iter().find(|(k, _)| k == key) {
            if let Some(url) = normalize_proxy_url(val, "socks5h") {
                return Some(url);
            }
        }
    }
    entries
        .into_iter()
        .find_map(|(_, val)| normalize_proxy_url(&val, "http"))
}

fn to_wide(s: &str) -> Vec<u16> {
    s.encode_utf16().chain(std::iter::once(0)).collect()
}

fn read_reg_dword(hkey: HKEY, name: &str) -> Option<u32> {
    let wide_name = to_wide(name);
    let mut reg_type = REG_VALUE_TYPE(0);
    let mut data: u32 = 0;
    let mut data_len = std::mem::size_of::<u32>() as u32;
    let status = unsafe {
        RegQueryValueExW(
            hkey,
            PCWSTR(wide_name.as_ptr()),
            None,
            Some(&mut reg_type),
            Some((&mut data as *mut u32).cast::<u8>()),
            Some(&mut data_len),
        )
    };
    if status.is_ok() && reg_type == REG_DWORD {
        Some(data)
    } else {
        None
    }
}

fn read_reg_sz(hkey: HKEY, name: &str) -> Option<String> {
    let wide_name = to_wide(name);
    let mut reg_type = REG_VALUE_TYPE(0);
    let mut data_len: u32 = 0;
    let status = unsafe {
        RegQueryValueExW(
            hkey,
            PCWSTR(wide_name.as_ptr()),
            None,
            Some(&mut reg_type),
            None,
            Some(&mut data_len),
        )
    };
    if !status.is_ok() || data_len == 0 || (reg_type != REG_SZ && reg_type != REG_EXPAND_SZ) {
        return None;
    }

    let word_len = (data_len as usize).div_ceil(2);
    let mut buf = vec![0u16; word_len];
    let status = unsafe {
        RegQueryValueExW(
            hkey,
            PCWSTR(wide_name.as_ptr()),
            None,
            Some(&mut reg_type),
            Some(buf.as_mut_ptr().cast::<u8>()),
            Some(&mut data_len),
        )
    };
    if !status.is_ok() {
        return None;
    }
    let valid_u16s = (data_len as usize) / 2;
    let slice = &buf[..valid_u16s.min(buf.len())];
    let end = slice.iter().position(|&c| c == 0).unwrap_or(slice.len());
    let text = String::from_utf16_lossy(&slice[..end]).trim().to_string();
    if text.is_empty() {
        None
    } else {
        Some(text)
    }
}

fn detect_windows_registry_proxy() -> Option<String> {
    let subkey = to_wide(INTERNET_SETTINGS_SUBKEY);
    let mut hkey = HKEY::default();
    let status = unsafe {
        RegOpenKeyExW(
            HKEY_CURRENT_USER,
            PCWSTR(subkey.as_ptr()),
            0,
            KEY_READ,
            &mut hkey,
        )
    };
    if !status.is_ok() {
        return None;
    }

    let result = if read_reg_dword(hkey, "ProxyEnable").unwrap_or(0) != 0 {
        read_reg_sz(hkey, "ProxyServer").and_then(|raw| parse_windows_proxy_server(&raw))
    } else {
        None
    };

    unsafe {
        let _ = RegCloseKey(hkey);
    }
    result
}

fn detect_env_proxy() -> Option<String> {
    for key in [
        "HTTPS_PROXY",
        "https_proxy",
        "ALL_PROXY",
        "all_proxy",
        "HTTP_PROXY",
        "http_proxy",
    ] {
        if let Ok(val) = std::env::var(key) {
            if let Some(url) = normalize_proxy_url(&val, "http") {
                return Some(url);
            }
        }
    }
    None
}

/// Detect the active Windows system proxy (Registry Internet Settings first, then env vars).
pub fn detect_system_proxy() -> Option<String> {
    detect_windows_registry_proxy().or_else(detect_env_proxy)
}

/// Validate and normalize a proxy URL (supports http/https/socks5/socks5h).
pub fn validate_proxy_url(raw: &str) -> Result<String, String> {
    let normalized = normalize_proxy_url(raw, "http")
        .ok_or_else(|| "请输入有效的代理地址（如 http://127.0.0.1:7897）".to_string())?;
    let Some((scheme, rest)) = normalized.split_once("://") else {
        return Err("代理地址格式不正确".to_string());
    };
    if !matches!(scheme, "http" | "https" | "socks5" | "socks5h") {
        return Err(format!(
            "不支持的代理协议 `{scheme}`，仅支持 http / https / socks5 / socks5h"
        ));
    }
    if rest.trim().is_empty() || rest.contains(char::is_whitespace) {
        return Err("代理地址格式不正确，不能包含空格".to_string());
    }
    reqwest::Proxy::all(&normalized)
        .map_err(|e| format!("代理地址无效 ({normalized}): {e}"))?;
    Ok(normalized)
}

pub fn resolve_effective_proxy(cfg: &ProxyConfig) -> Result<Option<String>, String> {
    match cfg.mode {
        ProxyMode::Direct => Ok(None),
        ProxyMode::System => Ok(detect_system_proxy()),
        ProxyMode::Custom => {
            if cfg.url.trim().is_empty() {
                Ok(None)
            } else {
                validate_proxy_url(&cfg.url).map(Some)
            }
        }
    }
}

/// Build a reqwest HTTP client configured strictly according to `ProxyConfig`.
/// Returns `(client, effective_proxy_url)`.
pub fn build_http_client(
    cfg: &ProxyConfig,
    connect_timeout_secs: u64,
    total_timeout_secs: Option<u64>,
    user_agent: Option<&str>,
) -> Result<(reqwest::Client, Option<String>), String> {
    let effective = resolve_effective_proxy(cfg)?;
    let mut builder = reqwest::Client::builder()
        .no_proxy()
        .connect_timeout(Duration::from_secs(connect_timeout_secs));
    if let Some(secs) = total_timeout_secs {
        builder = builder.timeout(Duration::from_secs(secs));
    }
    if let Some(ua) = user_agent {
        builder = builder.user_agent(ua);
    }
    if let Some(ref proxy_url) = effective {
        let proxy = reqwest::Proxy::all(proxy_url)
            .map_err(|e| format!("代理地址无效 ({proxy_url}): {e}"))?;
        builder = builder.proxy(proxy);
    }
    let client = builder
        .build()
        .map_err(|e| format!("初始化 HTTP 客户端失败: {e}"))?;
    Ok((client, effective))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_plain_and_per_protocol_windows_proxy() {
        assert_eq!(
            parse_windows_proxy_server("127.0.0.1:7897").as_deref(),
            Some("http://127.0.0.1:7897")
        );
        assert_eq!(
            parse_windows_proxy_server("http=127.0.0.1:7890;https=127.0.0.1:7891;socks=127.0.0.1:7892")
                .as_deref(),
            Some("http://127.0.0.1:7891")
        );
        assert_eq!(
            parse_windows_proxy_server("socks=127.0.0.1:10808").as_deref(),
            Some("socks5h://127.0.0.1:10808")
        );
        assert_eq!(
            parse_windows_proxy_server("socks://127.0.0.1:10808").as_deref(),
            Some("socks5h://127.0.0.1:10808")
        );
        assert_eq!(parse_windows_proxy_server("   "), None);
    }

    #[test]
    fn validates_supported_and_rejects_invalid_proxy_urls() {
        assert_eq!(
            validate_proxy_url("127.0.0.1:7897").unwrap(),
            "http://127.0.0.1:7897"
        );
        assert_eq!(
            validate_proxy_url("socks5://127.0.0.1:7897").unwrap(),
            "socks5://127.0.0.1:7897"
        );
        assert_eq!(
            validate_proxy_url("socks://127.0.0.1:7897").unwrap(),
            "socks5h://127.0.0.1:7897"
        );
        assert!(validate_proxy_url("").is_err());
        assert!(validate_proxy_url("ftp://127.0.0.1:21").is_err());
        assert!(validate_proxy_url("http://127.0.0.1:7897 bad").is_err());
    }

    #[tokio::test]
    async fn custom_proxy_is_actually_used_after_no_proxy() {
        use tokio::io::{AsyncReadExt, AsyncWriteExt};
        use tokio::net::TcpListener;

        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();

        let server = tokio::spawn(async move {
            let (mut stream, _) = listener.accept().await.unwrap();
            let mut buf = [0u8; 512];
            let n = stream.read(&mut buf).await.unwrap();
            let req = String::from_utf8_lossy(&buf[..n]).to_string();
            let resp = "HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nok";
            stream.write_all(resp.as_bytes()).await.unwrap();
            req
        });

        let cfg = ProxyConfig {
            mode: ProxyMode::Custom,
            url: format!("http://{addr}"),
        };
        let (client, effective) = build_http_client(&cfg, 3, Some(5), None).unwrap();
        assert_eq!(effective.as_deref(), Some(format!("http://{addr}").as_str()));

        let body = client
            .get("http://example.invalid/ping")
            .send()
            .await
            .unwrap()
            .text()
            .await
            .unwrap();
        assert_eq!(body, "ok");

        let received = server.await.unwrap();
        assert!(received.starts_with("GET http://example.invalid/ping HTTP/1.1"));
    }
}
