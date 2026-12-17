use crate::state::{AppState, MediaSource, MediaState, VolumeState};
use std::collections::HashSet;
use windows::Foundation::TimeSpan;
use windows::Media::Control::{
    GlobalSystemMediaTransportControlsSessionManager,
    GlobalSystemMediaTransportControlsSessionPlaybackStatus,
};

const TICKS_PER_SEC: f64 = 10_000_000.0;

fn map_smtc_app(raw_id: &str, title: &str) -> (String, String, Option<&'static str>) {
    let low = raw_id.to_lowercase();
    if low.contains("douyin") {
        ("抖音桌面版".to_string(), "抖音".to_string(), Some("douyin"))
    } else if low.contains("msedgewebview2") {
        // Desktop apps embedded with Edge WebView2 (e.g. 短剧播放器) must NOT be mislabeled as Edge browser!
        let clean_title = title.trim();
        let label = if clean_title.is_empty() {
            "桌面播放器".to_string()
        } else {
            clean_title.to_string()
        };
        (label.clone(), label, Some("webview2_video"))
    } else if low.contains("msedge") {
        ("Microsoft Edge".to_string(), "Edge".to_string(), None)
    } else if low.contains("chrome") {
        ("Google Chrome".to_string(), "Chrome".to_string(), None)
    } else if low.contains("firefox") {
        ("Firefox".to_string(), "Firefox".to_string(), None)
    } else if low.contains("cloudmusic") {
        ("网易云音乐".to_string(), "网易云".to_string(), None)
    } else if low.contains("qqmusic") {
        ("QQ 音乐".to_string(), "QQ音乐".to_string(), None)
    } else if low.contains("potplayer") {
        ("PotPlayer".to_string(), "PotPlayer".to_string(), None)
    } else if low.contains("vlc") {
        ("VLC 播放器".to_string(), "VLC".to_string(), None)
    } else if low.contains("spotify") {
        ("Spotify".to_string(), "Spotify".to_string(), None)
    } else if low.contains("bilibili") {
        ("哔哩哔哩桌面版".to_string(), "B站".to_string(), Some("bilibili"))
    } else {
        let clean = raw_id
            .rsplit('\\')
            .next()
            .unwrap_or(raw_id)
            .split('!')
            .next()
            .unwrap_or(raw_id)
            .strip_suffix(".exe")
            .unwrap_or(raw_id)
            .to_string();
        (clean.clone(), clean, None)
    }
}

fn is_browser_app_id(raw_id: &str, browser_name: &str) -> bool {
    let low = raw_id.to_lowercase();
    if low.contains("msedgewebview2") {
        return false;
    }
    match browser_name.to_lowercase().as_str() {
        "edge" => low.contains("msedge") || low.contains("edge"),
        "chrome" => low.contains("chrome"),
        _ => false,
    }
}

/// Enumerate active Windows SMTC media sessions (run on blocking thread pool).
pub fn read_smtc_sources() -> Vec<MediaSource> {
    let Ok(op) = GlobalSystemMediaTransportControlsSessionManager::RequestAsync() else {
        return Vec::new();
    };
    let Ok(manager) = op.get() else {
        return Vec::new();
    };
    let Ok(sessions) = manager.GetSessions() else {
        return Vec::new();
    };

    let mut out = Vec::new();
    let count = sessions.Size().unwrap_or(0);
    for idx in 0..count {
        let Ok(session) = sessions.GetAt(idx) else {
            continue;
        };
        let raw_id = session
            .SourceAppUserModelId()
            .map(|h| h.to_string())
            .unwrap_or_else(|_| format!("smtc-{idx}"));

        let props = session
            .TryGetMediaPropertiesAsync()
            .ok()
            .and_then(|o| o.get().ok());
        let title = props
            .as_ref()
            .and_then(|p| p.Title().ok())
            .map(|h| h.to_string())
            .unwrap_or_default();
        let artist = props
            .as_ref()
            .and_then(|p| p.Artist().ok())
            .map(|h| h.to_string())
            .unwrap_or_default();

        let (app_name, badge, adapter) = map_smtc_app(&raw_id, &title);

        let playback_info = session.GetPlaybackInfo().ok();
        let status = match playback_info.as_ref().and_then(|i| i.PlaybackStatus().ok()) {
            Some(GlobalSystemMediaTransportControlsSessionPlaybackStatus::Playing) => "playing",
            Some(GlobalSystemMediaTransportControlsSessionPlaybackStatus::Paused) => "paused",
            _ => "stopped",
        };
        let controls = playback_info.and_then(|i| i.Controls().ok());
        let can_seek = controls
            .as_ref()
            .and_then(|c| c.IsPlaybackPositionEnabled().ok())
            .unwrap_or(false);
        // Always allow prev/next on desktop SMTC sources because players like Douyin Desktop &
        // WebView2 short-drama players report IsNextEnabled=false and are handled via smart window key fallback!
        let can_skip = true;

        let (position_sec, duration_sec) = match session.GetTimelineProperties() {
            Ok(tl) => {
                let pos = tl.Position().map(|t| t.Duration as f64 / TICKS_PER_SEC).ok();
                let end = tl.EndTime().map(|t| t.Duration as f64 / TICKS_PER_SEC).ok();
                let valid_end = end.filter(|&d| d > 0.5);
                let valid_pos = pos.filter(|&p| p >= 0.0);
                (valid_pos, valid_end)
            }
            Err(_) => (None, None),
        };

        out.push(MediaSource {
            id: format!("smtc:{raw_id}"),
            kind: "smtc".to_string(),
            app_name,
            badge,
            title: if title.is_empty() {
                "正在播放媒体".to_string()
            } else {
                title
            },
            artist,
            status: status.to_string(),
            position_sec,
            duration_sec,
            can_seek: can_seek && duration_sec.is_some(),
            can_skip,
            volume: None,
            muted: None,
            pid: None,
            browser_name: None,
            site_adapter: adapter.map(|s| s.to_string()),
            raw_app_id: Some(raw_id),
            tab_id: None,
        });
    }
    out
}

/// Fuse Browser Extension tabs + Windows SMTC + WASAPI audio sessions into one deduplicated list.
pub fn aggregate_media_state(state: &AppState, smtc: Vec<MediaSource>, vol: &VolumeState) -> MediaState {
    let ext_connected = !state.extension_tx.read().unwrap().is_empty();
    let tabs_map = state.browser_tabs.read().unwrap().clone();

    let mut covered_browsers: HashSet<String> = HashSet::new();
    let mut sources: Vec<MediaSource> = Vec::new();

    // 1. Browser extension tabs (highest fidelity: splits Douyin Web + Bilibili + YouTube inside the same browser)
    for (browser_name, tabs) in &tabs_map {
        if !tabs.is_empty() {
            covered_browsers.insert(browser_name.to_lowercase());
        }
        // Match browser WASAPI session for linked process volume
        let browser_session = vol.sessions.iter().find(|s| {
            let p = s.process_name.to_lowercase();
            (browser_name.eq_ignore_ascii_case("edge") && p.contains("msedge"))
                || (browser_name.eq_ignore_ascii_case("chrome") && p.contains("chrome"))
        });

        for tab in tabs {
            sources.push(MediaSource {
                id: format!("ext:{}:{}", browser_name.to_lowercase(), tab.tab_id),
                kind: "browser_tab".to_string(),
                app_name: format!("{} ({})", tab.badge, browser_name),
                badge: tab.badge.clone(),
                title: tab.title.clone(),
                artist: browser_name.clone(),
                status: tab.status.clone(),
                position_sec: tab.position_sec,
                duration_sec: tab.duration_sec,
                can_seek: tab.can_seek,
                can_skip: tab.can_skip,
                volume: Some(tab.volume),
                muted: Some(tab.muted),
                pid: browser_session.map(|s| s.pid),
                browser_name: Some(browser_name.clone()),
                site_adapter: Some(tab.site_adapter.clone()),
                raw_app_id: None,
                tab_id: Some(tab.tab_id),
            });
        }
    }

    // 2. Windows SMTC sessions (desktop apps like Douyin Desktop, CloudMusic, PotPlayer, VLC, or browsers without extension)
    let mut covered_proc_hints: HashSet<String> = HashSet::new();
    for mut src in smtc {
        if let Some(ref raw_id) = src.raw_app_id {
            let suppressed = covered_browsers
                .iter()
                .any(|b| is_browser_app_id(raw_id, b));
            if suppressed {
                continue;
            }
            // Attach WASAPI per-app volume when process matches
            let raw_low = raw_id.to_lowercase();
            if let Some(sess) = vol.sessions.iter().find(|s| {
                let p = s.process_name.to_lowercase();
                let stem = p.strip_suffix(".exe").unwrap_or(&p);
                raw_low.contains(stem)
            }) {
                src.volume = Some(sess.volume);
                src.muted = Some(sess.muted);
                src.pid = Some(sess.pid);
                covered_proc_hints.insert(sess.process_name.to_lowercase());
            }
        }
        sources.push(src);
    }

    // 3. Active WASAPI-only sessions that neither extension nor SMTC reported (e.g. players without SMTC)
    for sess in &vol.sessions {
        if !sess.active {
            continue;
        }
        let p_low = sess.process_name.to_lowercase();
        let is_covered_browser = covered_browsers.iter().any(|b| {
            (b == "edge" && p_low.contains("msedge")) || (b == "chrome" && p_low.contains("chrome"))
        });
        if is_covered_browser || covered_proc_hints.contains(&p_low) {
            continue;
        }
        // Skip system/shell/self processes
        if p_low.contains("muse_helm") || p_low.contains("shellexperience") || p_low.contains("explorer") {
            continue;
        }
        sources.push(MediaSource {
            id: format!("wasapi:{}", sess.pid),
            kind: "wasapi_only".to_string(),
            app_name: sess.display_name.clone(),
            badge: sess.display_name.clone(),
            title: "音频会话（支持独立调音/静音）".to_string(),
            artist: sess.process_name.clone(),
            status: "playing".to_string(),
            position_sec: None,
            duration_sec: None,
            can_seek: false,
            can_skip: false,
            volume: Some(sess.volume),
            muted: Some(sess.muted),
            pid: Some(sess.pid),
            browser_name: None,
            site_adapter: None,
            raw_app_id: None,
            tab_id: None,
        });
    }

    // Sort: playing first, then browser_tab > smtc > wasapi_only
    sources.sort_by(|a, b| {
        let pa = if a.status == "playing" { 0 } else { 1 };
        let pb = if b.status == "playing" { 0 } else { 1 };
        let ka = match a.kind.as_str() {
            "browser_tab" => 0,
            "smtc" => 1,
            _ => 2,
        };
        let kb = match b.kind.as_str() {
            "browser_tab" => 0,
            "smtc" => 1,
            _ => 2,
        };
        pa.cmp(&pb).then_with(|| ka.cmp(&kb)).then_with(|| a.id.cmp(&b.id))
    });

    let prev = state.media.read().unwrap().clone();
    let mut active_source_id = prev.active_source_id;
    let mut locked = prev.locked;

    // Keep locked source as long as it still exists; otherwise pick first playing or first available
    if let Some(ref cur) = active_source_id {
        if !sources.iter().any(|s| &s.id == cur) {
            active_source_id = None;
            locked = false;
        }
    }
    if active_source_id.is_none() || !locked {
        if let Some(first_playing) = sources.iter().find(|s| s.status == "playing") {
            active_source_id = Some(first_playing.id.clone());
        } else if active_source_id.is_none() {
            active_source_id = sources.first().map(|s| s.id.clone());
        }
    }

    MediaState {
        active_source_id,
        locked,
        extension_connected: ext_connected,
        sources,
    }
}

pub fn control_smtc_session(
    raw_app_id: &str,
    title_hint: &str,
    action: &str,
    value: Option<f64>,
) -> Result<(), String> {
    let manager = GlobalSystemMediaTransportControlsSessionManager::RequestAsync()
        .map_err(|e| format!("SMTC 不可用: {e}"))?
        .get()
        .map_err(|e| format!("获取 SMTC 会话管理器失败: {e}"))?;
    let sessions = manager
        .GetSessions()
        .map_err(|e| format!("枚举 SMTC 会话失败: {e}"))?;
    let count = sessions.Size().unwrap_or(0);

    for idx in 0..count {
        let Ok(session) = sessions.GetAt(idx) else {
            continue;
        };
        let id = session
            .SourceAppUserModelId()
            .map(|h| h.to_string())
            .unwrap_or_default();
        if id != raw_app_id {
            continue;
        }
        let controls = session.GetPlaybackInfo().ok().and_then(|i| i.Controls().ok());
        match action {
            "play_pause" => {
                let _ = session.TryTogglePlayPauseAsync().and_then(|o| o.get());
            }
            "play" => {
                let _ = session.TryPlayAsync().and_then(|o| o.get());
            }
            "pause" => {
                let _ = session.TryPauseAsync().and_then(|o| o.get());
            }
            "next" => {
                let smtc_ok = controls
                    .as_ref()
                    .and_then(|c| c.IsNextEnabled().ok())
                    .unwrap_or(false)
                    && session
                        .TrySkipNextAsync()
                        .and_then(|o| o.get())
                        .unwrap_or(false);
                if !smtc_ok {
                    let _ = crate::input::send_media_skip_to_window(raw_app_id, title_hint, true);
                }
            }
            "prev" => {
                let smtc_ok = controls
                    .as_ref()
                    .and_then(|c| c.IsPreviousEnabled().ok())
                    .unwrap_or(false)
                    && session
                        .TrySkipPreviousAsync()
                        .and_then(|o| o.get())
                        .unwrap_or(false);
                if !smtc_ok {
                    let _ = crate::input::send_media_skip_to_window(raw_app_id, title_hint, false);
                }
            }
            "seek_to" => {
                if let Some(sec) = value {
                    let ticks = (sec.max(0.0) * TICKS_PER_SEC) as i64;
                    let _ = session
                        .TryChangePlaybackPositionAsync(ticks)
                        .and_then(|o| o.get());
                }
            }
            "seek_by" => {
                if let Some(delta) = value {
                    if let Ok(tl) = session.GetTimelineProperties() {
                        let cur = tl.Position().map(|t: TimeSpan| t.Duration).unwrap_or(0);
                        let end = tl.EndTime().map(|t: TimeSpan| t.Duration).unwrap_or(i64::MAX);
                        let target = (cur + (delta * TICKS_PER_SEC) as i64).clamp(0, end);
                        let _ = session
                            .TryChangePlaybackPositionAsync(target)
                            .and_then(|o| o.get());
                    }
                }
            }
            _ => {}
        }
        return Ok(());
    }
    Err("未找到目标 SMTC 媒体会话".to_string())
}

pub fn dispatch_media_control(
    state: &AppState,
    explicit_source_id: Option<String>,
    action: &str,
    value: Option<f64>,
) -> Result<(), String> {
    let media = state.media.read().unwrap().clone();
    let target_id = explicit_source_id.or(media.active_source_id);
    let Some(target_id) = target_id else {
        return Err("当前没有可控制的媒体源".to_string());
    };
    let Some(src) = media.sources.iter().find(|s| s.id == target_id) else {
        return Err("目标媒体源已关闭".to_string());
    };

    match src.kind.as_str() {
        "browser_tab" => {
            let browser = src.browser_name.clone().unwrap_or_default();
            let tab_id = src.tab_id.ok_or_else(|| "缺少浏览器标签页 ID".to_string())?;
            let tx_map = state.extension_tx.read().unwrap();
            let tx = tx_map
                .get(&browser)
                .or_else(|| tx_map.values().next())
                .ok_or_else(|| "浏览器伴生扩展未连接".to_string())?;
            let msg = serde_json::json!({
                "v": crate::config::PROTOCOL_VERSION,
                "type": "ext.media_control",
                "payload": {
                    "tabId": tab_id,
                    "action": action,
                    "value": value,
                }
            });
            tx.send(msg.to_string())
                .map_err(|_| "向浏览器扩展发送指令失败".to_string())?;
            Ok(())
        }
        "smtc" => {
            let raw_id = src
                .raw_app_id
                .clone()
                .ok_or_else(|| "缺少 SMTC 会话标识".to_string())?;
            control_smtc_session(&raw_id, &src.title, action, value)
        }
        "wasapi_only" => {
            if action == "play_pause" {
                if let Some(pid) = src.pid {
                    let cur_muted = src.muted.unwrap_or(false);
                    let _ = crate::audio::set_app_audio(pid, None, Some(!cur_muted));
                }
            }
            Ok(())
        }
        _ => Ok(()),
    }
}
