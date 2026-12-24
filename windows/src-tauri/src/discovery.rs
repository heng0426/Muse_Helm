use crate::config::{APP_VERSION, DEFAULT_DISCOVERY_PORT, PROTOCOL_VERSION};
use crate::state::AppState;
use mdns_sd::{ServiceDaemon, ServiceInfo};
use qrcode::render::svg;
use qrcode::QrCode;
use serde::Serialize;
use std::collections::HashMap;
use std::net::{IpAddr, Ipv4Addr};
use std::os::windows::process::CommandExt;
use std::process::Command;
use std::sync::Arc;
use tokio::net::UdpSocket;

const CREATE_NO_WINDOW: u32 = 0x08000000;

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct NetworkEndpoints {
    pub lan_ips: Vec<String>,
    pub tailscale_ip: Option<String>,
    pub primary_ip: String,
    pub port: u16,
    pub remote_url: String,
    pub pair_code: String,
    pub pair_uri: String,
    pub pair_qr_svg: String,
    pub web_url: String,
    pub web_qr_svg: String,
}

pub fn list_local_ips() -> (Vec<String>, Option<String>) {
    let mut lan_ips: Vec<(u8, String)> = Vec::new();
    let mut tailscale_ip: Option<String> = None;

    if let Ok(ifaces) = if_addrs::get_if_addrs() {
        for iface in ifaces {
            if iface.is_loopback() {
                continue;
            }
            if let IpAddr::V4(ipv4) = iface.ip() {
                if ipv4.is_link_local() || ipv4.is_unspecified() {
                    continue;
                }
                let octets = ipv4.octets();
                // Tailscale CGNAT range: 100.64.0.0/10
                if octets[0] == 100 && (octets[1] & 0b1100_0000) == 64 {
                    if tailscale_ip.is_none() {
                        tailscale_ip = Some(ipv4.to_string());
                    }
                    continue;
                }
                let name_lower = iface.name.to_lowercase();
                let is_virtual = name_lower.contains("vethernet")
                    || name_lower.contains("wsl")
                    || name_lower.contains("vmware")
                    || name_lower.contains("virtualbox")
                    || name_lower.contains("docker")
                    || name_lower.contains("clash")
                    || name_lower.contains("mihomo")
                    || name_lower.contains("utun")
                    || name_lower.contains("wintun");
                if is_virtual {
                    continue;
                }
                let priority = if octets[0] == 192 && octets[1] == 168 {
                    0
                } else if octets[0] == 10 {
                    1
                } else if octets[0] == 172 && (16..=31).contains(&octets[1]) {
                    2
                } else {
                    3
                };
                lan_ips.push((priority, ipv4.to_string()));
            }
        }
    }

    lan_ips.sort_by(|a, b| a.0.cmp(&b.0).then_with(|| a.1.cmp(&b.1)));
    let mut dedup: Vec<String> = Vec::new();
    for (_, ip) in lan_ips {
        if !dedup.contains(&ip) {
            dedup.push(ip);
        }
    }
    (dedup, tailscale_ip)
}

pub fn render_qr_svg(content: &str) -> String {
    match QrCode::new(content.as_bytes()) {
        Ok(code) => code
            .render::<svg::Color>()
            .min_dimensions(180, 180)
            .quiet_zone(true)
            .dark_color(svg::Color("#0f172a"))
            .light_color(svg::Color("#ffffff"))
            .build(),
        Err(_) => String::new(),
    }
}

fn percent_encode_query(input: &str) -> String {
    let mut out = String::with_capacity(input.len());
    for b in input.bytes() {
        match b {
            b'A'..=b'Z' | b'a'..=b'z' | b'0'..=b'9' | b'-' | b'_' | b'.' | b'~' => {
                out.push(b as char);
            }
            _ => out.push_str(&format!("%{b:02X}")),
        }
    }
    out
}

pub fn build_network_endpoints(state: &AppState) -> NetworkEndpoints {
    let (lan_ips, tailscale_ip) = list_local_ips();
    let cfg = state.config.read().unwrap();
    let port = cfg.port;
    let host_name = cfg.server_name.clone();
    let remote_url = cfg.remote_url.trim().to_string();
    drop(cfg);

    let pairing = state.get_or_refresh_pairing();
    let primary_ip = lan_ips
        .first()
        .cloned()
        .or_else(|| tailscale_ip.clone())
        .unwrap_or_else(|| "127.0.0.1".to_string());

    let mut all_ips = lan_ips.clone();
    if let Some(ref ts) = tailscale_ip {
        all_ips.push(ts.clone());
    }
    let ips_param = all_ips.join(",");
    let encoded_name = percent_encode_query(&host_name);
    let remote_suffix = if remote_url.is_empty() {
        String::new()
    } else {
        format!("&remote={}", percent_encode_query(&remote_url))
    };
    let pair_uri = format!(
        "musehelm://pair?ips={ips_param}&port={port}&code={}&name={encoded_name}&v={PROTOCOL_VERSION}{remote_suffix}",
        pairing.code
    );
    let web_url = format!("http://{primary_ip}:{port}/?code={}", pairing.code);

    NetworkEndpoints {
        lan_ips,
        tailscale_ip,
        primary_ip,
        port,
        remote_url,
        pair_code: pairing.code,
        pair_qr_svg: render_qr_svg(&pair_uri),
        pair_uri,
        web_qr_svg: render_qr_svg(&web_url),
        web_url,
    }
}

/// Start both mDNS advertisement (`_musehelm._tcp.local.`) and UDP broadcast responder (:28911).
pub fn start_discovery_services(state: Arc<AppState>) {
    // 1. mDNS advertisement (best-effort)
    let state_mdns = Arc::clone(&state);
    std::thread::spawn(move || {
        let (lan_ips, _) = list_local_ips();
        let cfg = state_mdns.config.read().unwrap();
        let port = cfg.port;
        let server_name = cfg.server_name.clone();
        drop(cfg);

        if let Ok(mdns) = ServiceDaemon::new() {
            let host_label = format!("{}.local.", server_name.replace(' ', "-"));
            let ip_list: Vec<IpAddr> = lan_ips
                .iter()
                .filter_map(|s| s.parse::<Ipv4Addr>().ok().map(IpAddr::V4))
                .collect();
            let mut props = HashMap::new();
            props.insert("v".to_string(), PROTOCOL_VERSION.to_string());
            props.insert("ver".to_string(), APP_VERSION.to_string());
            props.insert("port".to_string(), port.to_string());
            props.insert("name".to_string(), server_name.clone());

            if let Ok(info) = ServiceInfo::new(
                "_musehelm._tcp.local.",
                &server_name,
                &host_label,
                ip_list.as_slice(),
                port,
                props,
            ) {
                let _ = mdns.register(info);
                // Keep daemon alive for the lifetime of the process
                loop {
                    std::thread::sleep(std::time::Duration::from_secs(60));
                }
            }
        }
    });

    // 2. UDP LAN discovery responder (works even when routers filter multicast mDNS)
    tokio::spawn(async move {
        let bind_addr = format!("0.0.0.0:{DEFAULT_DISCOVERY_PORT}");
        let Ok(sock) = UdpSocket::bind(&bind_addr).await else {
            return;
        };
        let mut buf = [0u8; 512];
        loop {
            let Ok((len, peer)) = sock.recv_from(&mut buf).await else {
                continue;
            };
            let msg = std::str::from_utf8(&buf[..len]).unwrap_or("");
            if !msg.starts_with("MUSE_HELM_DISCOVER") {
                continue;
            }
            let (lan_ips, tailscale_ip) = list_local_ips();
            let resp_bytes = {
                let cfg = state.config.read().unwrap();
                let resp = serde_json::json!({
                    "service": "muse_helm",
                    "serverId": cfg.server_id,
                    "name": cfg.server_name,
                    "version": APP_VERSION,
                    "protocolVersion": PROTOCOL_VERSION,
                    "port": cfg.port,
                    "ips": lan_ips,
                    "tailscaleIp": tailscale_ip,
                    "remoteUrl": cfg.remote_url,
                });
                serde_json::to_vec(&resp).ok()
            };
            if let Some(bytes) = resp_bytes {
                let _ = sock.send_to(&bytes, peer).await;
            }
        }
    });
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct AdbTunnelResult {
    pub ok: bool,
    pub devices: Vec<String>,
    pub message: String,
}

pub fn enable_adb_reverse(adb_path: &str, port: u16) -> AdbTunnelResult {
    let exe = if !adb_path.trim().is_empty() && std::path::Path::new(adb_path).exists() {
        adb_path.to_string()
    } else {
        "adb.exe".to_string()
    };

    let dev_out = Command::new(&exe)
        .args(["devices"])
        .creation_flags(CREATE_NO_WINDOW)
        .output();

    let Ok(dev_out) = dev_out else {
        return AdbTunnelResult {
            ok: false,
            devices: vec![],
            message: format!("未找到 adb 可执行文件（当前路径：{exe}）"),
        };
    };

    let stdout = String::from_utf8_lossy(&dev_out.stdout);
    let devices: Vec<String> = stdout
        .lines()
        .skip(1)
        .filter_map(|line| {
            let parts: Vec<&str> = line.split_whitespace().collect();
            if parts.len() >= 2 && parts[1] == "device" {
                Some(parts[0].to_string())
            } else {
                None
            }
        })
        .collect();

    if devices.is_empty() {
        return AdbTunnelResult {
            ok: false,
            devices: vec![],
            message: "未检测到已授权 USB 调试的安卓设备，请用数据线连接手机并开启 USB 调试".to_string(),
        };
    }

    let spec = format!("tcp:{port}");
    let mut ok_count = 0usize;
    let mut errs = Vec::new();
    for serial in &devices {
        match Command::new(&exe)
            .args(["-s", serial, "reverse", &spec, &spec])
            .creation_flags(CREATE_NO_WINDOW)
            .output()
        {
            Ok(out) if out.status.success() => ok_count += 1,
            Ok(out) => errs.push(format!(
                "{serial}: {}",
                String::from_utf8_lossy(&out.stderr).trim()
            )),
            Err(e) => errs.push(format!("{serial}: {e}")),
        }
    }

    if ok_count > 0 {
        AdbTunnelResult {
            ok: true,
            devices,
            message: format!("已为 {ok_count} 台设备开启 USB 极速隧道 (127.0.0.1:{port})"),
        }
    } else {
        AdbTunnelResult {
            ok: false,
            devices,
            message: format!("ADB 端口映射失败：{}", errs.join("; ")),
        }
    }
}

pub fn network_endpoints_hint_payload(state: &AppState, usb_ready: bool) -> serde_json::Value {
    let (lan_ips, tailscale_ip) = list_local_ips();
    let cfg = state.config.read().unwrap();
    serde_json::json!({
        "serverId": cfg.server_id,
        "serverName": cfg.server_name,
        "port": cfg.port,
        "lanIps": lan_ips,
        "tailscaleIp": tailscale_ip,
        "remoteUrl": cfg.remote_url,
        "usbReady": usb_ready,
    })
}

fn adb_tcp_send_cmd(stream: &mut std::net::TcpStream, cmd: &str) -> Result<(), String> {
    use std::io::{Read, Write};
    let wire = format!("{:04x}{cmd}", cmd.len());
    stream
        .write_all(wire.as_bytes())
        .map_err(|e| format!("ADB write failed: {e}"))?;
    let mut status = [0u8; 4];
    stream
        .read_exact(&mut status)
        .map_err(|e| format!("ADB status read failed: {e}"))?;
    if &status == b"OKAY" {
        Ok(())
    } else {
        let mut len_buf = [0u8; 4];
        let msg = if stream.read_exact(&mut len_buf).is_ok() {
            if let Ok(len) = usize::from_str_radix(std::str::from_utf8(&len_buf).unwrap_or("0"), 16) {
                let mut err_buf = vec![0u8; len.min(512)];
                let _ = stream.read_exact(&mut err_buf);
                String::from_utf8_lossy(&err_buf).to_string()
            } else {
                String::new()
            }
        } else {
            String::new()
        };
        Err(if msg.is_empty() {
            "ADB command rejected".to_string()
        } else {
            msg
        })
    }
}

/// Polls local ADB server (`127.0.0.1:5037`) over raw TCP with zero subprocess spawn.
/// Returns `None` if ADB server is not running.
pub fn list_adb_devices_tcp(timeout: std::time::Duration) -> Option<Vec<String>> {
    use std::io::Read;
    let addr: std::net::SocketAddr = "127.0.0.1:5037".parse().ok()?;
    let mut stream = std::net::TcpStream::connect_timeout(&addr, timeout).ok()?;
    let _ = stream.set_read_timeout(Some(timeout));
    let _ = stream.set_write_timeout(Some(timeout));
    adb_tcp_send_cmd(&mut stream, "host:devices").ok()?;
    let mut len_buf = [0u8; 4];
    stream.read_exact(&mut len_buf).ok()?;
    let len = usize::from_str_radix(std::str::from_utf8(&len_buf).ok()?, 16).ok()?;
    let mut body = vec![0u8; len.min(64 * 1024)];
    stream.read_exact(&mut body).ok()?;
    let text = String::from_utf8_lossy(&body);
    let serials = text
        .lines()
        .filter_map(|line| {
            let mut parts = line.split_whitespace();
            let serial = parts.next()?;
            let status = parts.next()?;
            if status == "device" {
                Some(serial.to_string())
            } else {
                None
            }
        })
        .collect();
    Some(serials)
}

pub fn enable_adb_reverse_for_serial_tcp(
    serial: &str,
    port: u16,
    timeout: std::time::Duration,
) -> Result<(), String> {
    let addr: std::net::SocketAddr = "127.0.0.1:5037".parse().map_err(|e| format!("{e}"))?;
    let mut stream = std::net::TcpStream::connect_timeout(&addr, timeout)
        .map_err(|e| format!("ADB server unreachable: {e}"))?;
    let _ = stream.set_read_timeout(Some(timeout));
    let _ = stream.set_write_timeout(Some(timeout));
    adb_tcp_send_cmd(&mut stream, &format!("host:transport:{serial}"))?;
    adb_tcp_send_cmd(&mut stream, &format!("reverse:forward:tcp:{port};tcp:{port}"))?;
    Ok(())
}
