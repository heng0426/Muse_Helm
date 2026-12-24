use crate::state::{AppState, MediaSource, MediaState, VolumeState};
use std::collections::HashSet;
use windows::Foundation::TimeSpan;
use windows::Media::Control::{
    GlobalSystemMediaTransportControlsSessionManager,
    GlobalSystemMediaTransportControlsSessionPlaybackStatus,
};

const TICKS_PER_SEC: f64 = 10_000_000.0;
const WINRT_UNIX_EPOCH_DIFF_TICKS: i64 = 116_444_736_000_000_000;

fn now_winrt_ticks() -> i64 {
    chrono::Utc::now()
        .timestamp_micros()
        .saturating_mul(10)
        .saturating_add(WINRT_UNIX_EPOCH_DIFF_TICKS)
}

/// Extrapolates real-time SMTC playback position using `LastUpdatedTime` + `PlaybackRate`.
/// Per Windows SMTC specification, Chromium/WebView2/Electron only update `TimelineProperties`
/// on discrete state changes (play/pause/seek/track switch), leaving `Position` frozen during playback.
fn compute_live_smtc_position_sec(
    base_pos: f64,
    end_sec: Option<f64>,
    is_playing: bool,
    last_updated_ticks: i64,
    now_ticks: i64,
    playback_rate: Option<f64>,
) -> f64 {
    let mut pos = base_pos.max(0.0);
    if is_playing && last_updated_ticks > WINRT_UNIX_EPOCH_DIFF_TICKS {
        let elapsed_sec = ((now_ticks - last_updated_ticks) as f64 / TICKS_PER_SEC).max(0.0);
        let rate = playback_rate
            .filter(|&r| r.is_finite() && r > 0.05 && r <= 8.0)
            .unwrap_or(1.0);
        pos += elapsed_sec * rate;
    }
    if let Some(end) = end_sec.filter(|&d| d > 0.5) {
        pos = pos.clamp(0.0, end);
    }
    (pos * 10.0).round() / 10.0
}

/// Stable canonical ID for known desktop media players so transient SMTC dropouts (e.g. Douyin
/// Desktop switching videos or playing a livestream) never cause source ID churn ("目标媒体源已关闭")
/// or drop the user's selected player lock.
fn canonical_desktop_id(raw_id_or_proc: &str, label_hint: &str) -> Option<String> {
    let low = raw_id_or_proc.to_lowercase();
    if low.contains("douyin") {
        Some("desktop:douyin".to_string())
    } else if low.contains("potplayer") {
        Some("desktop:potplayer".to_string())
    } else if low.contains("vlc") {
        Some("desktop:vlc".to_string())
    } else if low.contains("bilibili") {
        Some("desktop:bilibili".to_string())
    } else if low.contains("cloudmusic") {
        Some("desktop:cloudmusic".to_string())
    } else if low.contains("qqmusic") {
        Some("desktop:qqmusic".to_string())
    } else if low.contains("spotify") {
        Some("desktop:spotify".to_string())
    } else if low.contains("msedgewebview2") {
        let clean = label_hint.trim().to_lowercase();
        if !clean.is_empty() && clean != "正在播放媒体" && clean != "msedgewebview2" {
            Some(format!("desktop:wv2:{clean}"))
        } else {
            None
        }
    } else {
        None
    }
}

/// Maps a known WASAPI-only desktop player process into `(synthetic_raw_app_id, site_adapter, supports_bg_skip)`.
fn known_wasapi_player_meta(
    proc_name: &str,
    display_name: &str,
) -> Option<(String, Option<&'static str>, bool)> {
    let low = proc_name.to_lowercase();
    if low.contains("douyin") {
        Some(("electron.app.douyin".to_string(), Some("douyin"), true))
    } else if low.contains("potplayer") {
        Some(("potplayer".to_string(), None, true))
    } else if low.contains("vlc") {
        Some(("vlc.exe".to_string(), None, true))
    } else if low.contains("bilibili") {
        Some(("bilibili".to_string(), Some("bilibili"), true))
    } else if low.contains("msedgewebview2") && !display_name.eq_ignore_ascii_case("msedgewebview2")
    {
        Some(("msedgewebview2.exe".to_string(), Some("webview2_video"), true))
    } else {
        None
    }
}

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
        let playback_rate = playback_info
            .as_ref()
            .and_then(|i| i.PlaybackRate().ok())
            .and_then(|r| r.Value().ok());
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
                let last_updated = tl.LastUpdatedTime().map(|dt| dt.UniversalTime).unwrap_or(0);
                let valid_pos = pos.filter(|&p| p >= 0.0).map(|base| {
                    compute_live_smtc_position_sec(
                        base,
                        valid_end,
                        status == "playing",
                        last_updated,
                        now_winrt_ticks(),
                        playback_rate,
                    )
                });
                (valid_pos, valid_end)
            }
            Err(_) => (None, None),
        };

        let canonical_id =
            canonical_desktop_id(&raw_id, &app_name).unwrap_or_else(|| format!("smtc:{raw_id}"));
        out.push(MediaSource {
            id: canonical_id,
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
    let mut covered_pids: HashSet<u32> = HashSet::new();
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
            if raw_low.contains("msedgewebview2") {
                let title_low = src.title.trim().to_lowercase();
                let mut best_sess = None;
                let mut best_score = 0;
                for sess in &vol.sessions {
                    if !sess.process_name.to_lowercase().contains("msedgewebview2") {
                        continue;
                    }
                    let mut score = if sess.active { 20 } else { 5 };
                    if let Some((_, host_name)) = crate::input::resolve_webview2_host(sess.pid) {
                        let host_low = host_name.to_lowercase();
                        let host_stem = host_low.strip_suffix(".exe").unwrap_or(&host_low);
                        if !title_low.is_empty()
                            && (host_stem == title_low
                                || host_low.contains(&title_low)
                                || title_low.contains(host_stem))
                        {
                            score += 100;
                        }
                    }
                    if score > best_score {
                        best_score = score;
                        best_sess = Some(sess);
                    }
                }
                if let Some(sess) = best_sess {
                    src.volume = Some(sess.volume);
                    src.muted = Some(sess.muted);
                    src.pid = Some(sess.pid);
                    covered_pids.insert(sess.pid);
                }
            } else if let Some(sess) = vol.sessions.iter().find(|s| {
                let p = s.process_name.to_lowercase();
                let stem = p.strip_suffix(".exe").unwrap_or(&p);
                raw_low.contains(stem)
            }) {
                src.volume = Some(sess.volume);
                src.muted = Some(sess.muted);
                src.pid = Some(sess.pid);
                covered_proc_hints.insert(sess.process_name.to_lowercase());
                covered_pids.insert(sess.pid);
            }
        }
        sources.push(src);
    }

    let prev = state.media.read().unwrap().clone();
    let prev_ids: HashSet<String> = prev.sources.iter().map(|s| s.id.clone()).collect();

    // 3. WASAPI-only sessions that neither extension nor SMTC reported (e.g. Douyin Desktop during
    // livestreams/video switches when Electron drops SMTC, or players without SMTC).
    let mut covered_desktop_ids: HashSet<String> = sources.iter().map(|s| s.id.clone()).collect();
    for sess in &vol.sessions {
        let p_low = sess.process_name.to_lowercase();
        let is_covered_browser = covered_browsers.iter().any(|b| {
            (b == "edge" && p_low.contains("msedge")) || (b == "chrome" && p_low.contains("chrome"))
        });
        if is_covered_browser
            || covered_pids.contains(&sess.pid)
            || covered_proc_hints.contains(&p_low)
        {
            continue;
        }
        // Skip system/shell/self processes
        if p_low.contains("muse_helm") || p_low.contains("shellexperience") || p_low.contains("explorer") {
            continue;
        }

        let player_meta = known_wasapi_player_meta(&sess.process_name, &sess.display_name);
        let canonical_id = canonical_desktop_id(&sess.process_name, &sess.display_name)
            .unwrap_or_else(|| format!("wasapi:{}", sess.pid));
        if covered_desktop_ids.contains(&canonical_id) {
            continue;
        }
        // Keep inactive sessions only if it is a known desktop player that was just present
        // (avoids flickering out when Douyin drops SMTC while paused or transitioning).
        if !sess.active && !(player_meta.is_some() && prev_ids.contains(&canonical_id)) {
            continue;
        }
        covered_desktop_ids.insert(canonical_id.clone());

        let (title, can_skip, site_adapter, raw_app_id) = match player_meta {
            Some((raw_id, adapter, skip)) => (
                "系统播控暂未就绪（支持后台上下切集）".to_string(),
                skip,
                adapter.map(|s| s.to_string()),
                Some(raw_id),
            ),
            None => (
                "音频会话（支持独立调音/静音）".to_string(),
                false,
                None,
                None,
            ),
        };

        sources.push(MediaSource {
            id: canonical_id,
            kind: "wasapi_only".to_string(),
            app_name: sess.display_name.clone(),
            badge: sess.display_name.clone(),
            title,
            artist: sess.process_name.clone(),
            status: if sess.active { "playing" } else { "paused" }.to_string(),
            position_sec: None,
            duration_sec: None,
            can_seek: false,
            can_skip,
            volume: Some(sess.volume),
            muted: Some(sess.muted),
            pid: Some(sess.pid),
            browser_name: None,
            site_adapter,
            raw_app_id,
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
    audio_pid: Option<u32>,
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

    let target_canonical = canonical_desktop_id(raw_app_id, title_hint);
    for idx in 0..count {
        let Ok(session) = sessions.GetAt(idx) else {
            continue;
        };
        let id = session
            .SourceAppUserModelId()
            .map(|h| h.to_string())
            .unwrap_or_default();
        let matched = id == raw_app_id
            || (target_canonical.is_some()
                && canonical_desktop_id(&id, title_hint) == target_canonical);
        if !matched {
            continue;
        }
        let playback_info = session.GetPlaybackInfo().ok();
        let is_playing = matches!(
            playback_info.as_ref().and_then(|i| i.PlaybackStatus().ok()),
            Some(GlobalSystemMediaTransportControlsSessionPlaybackStatus::Playing)
        );
        let playback_rate = playback_info
            .as_ref()
            .and_then(|i| i.PlaybackRate().ok())
            .and_then(|r| r.Value().ok());
        let controls = playback_info.and_then(|i| i.Controls().ok());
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
                    crate::input::send_media_skip_to_window(raw_app_id, title_hint, audio_pid, true)?;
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
                    crate::input::send_media_skip_to_window(raw_app_id, title_hint, audio_pid, false)?;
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
                        let base_pos = tl
                            .Position()
                            .map(|t: TimeSpan| t.Duration as f64 / TICKS_PER_SEC)
                            .unwrap_or(0.0);
                        let end_sec = tl
                            .EndTime()
                            .map(|t: TimeSpan| t.Duration as f64 / TICKS_PER_SEC)
                            .ok()
                            .filter(|&d| d > 0.5);
                        let last_updated =
                            tl.LastUpdatedTime().map(|dt| dt.UniversalTime).unwrap_or(0);
                        let live_sec = compute_live_smtc_position_sec(
                            base_pos,
                            end_sec,
                            is_playing,
                            last_updated,
                            now_winrt_ticks(),
                            playback_rate,
                        );
                        let target_sec = match end_sec {
                            Some(d) => (live_sec + delta).clamp(0.0, d),
                            None => (live_sec + delta).max(0.0),
                        };
                        let target_ticks = (target_sec * TICKS_PER_SEC) as i64;
                        let _ = session
                            .TryChangePlaybackPositionAsync(target_ticks)
                            .and_then(|o| o.get());
                    }
                }
            }
            _ => {}
        }
        return Ok(());
    }
    match action {
        "next" => crate::input::send_media_skip_to_window(raw_app_id, title_hint, audio_pid, true),
        "prev" => crate::input::send_media_skip_to_window(raw_app_id, title_hint, audio_pid, false),
        "play_pause" | "play" | "pause" => {
            let raw_low = raw_app_id.to_lowercase();
            if raw_low.contains("potplayer") || raw_low.contains("vlc") {
                crate::input::send_media_play_pause_to_window(raw_app_id, title_hint, audio_pid)
            } else {
                Err(
                    "目标播放器当前未注册系统播控会话（如直播间/切集间隙），暂无法免切窗暂停，可直接切上/下一条"
                        .to_string(),
                )
            }
        }
        _ => Err("未找到目标 SMTC 媒体会话".to_string()),
    }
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
            control_smtc_session(&raw_id, &src.title, src.pid, action, value)
        }
        "wasapi_only" => {
            if let Some(ref raw_id) = src.raw_app_id {
                // Known desktop player whose SMTC session momentarily dropped:
                // 1) Try live SMTC first (covers 1.2s poll lag when SMTC just recovered).
                if control_smtc_session(raw_id, &src.app_name, src.pid, action, value).is_ok() {
                    return Ok(());
                }
                // 2) If SMTC is still absent, execute zero-focus window control without silently muting.
                match action {
                    "next" => crate::input::send_media_skip_to_window(
                        raw_id,
                        &src.app_name,
                        src.pid,
                        true,
                    ),
                    "prev" => crate::input::send_media_skip_to_window(
                        raw_id,
                        &src.app_name,
                        src.pid,
                        false,
                    ),
                    "play_pause" | "play" | "pause" => {
                        let raw_low = raw_id.to_lowercase();
                        if raw_low.contains("potplayer") || raw_low.contains("vlc") {
                            crate::input::send_media_play_pause_to_window(
                                raw_id,
                                &src.app_name,
                                src.pid,
                            )
                        } else {
                            Err(format!(
                                "{} 当前未注册系统播控会话（如直播间/切集间隙），暂无法免切窗暂停，可直接切上/下一条",
                                src.app_name
                            ))
                        }
                    }
                    "seek_to" | "seek_by" => {
                        Err(format!("{} 当前未提供进度条控制", src.app_name))
                    }
                    _ => Ok(()),
                }
            } else {
                if action == "play_pause" {
                    if let Some(pid) = src.pid {
                        let cur_muted = src.muted.unwrap_or(false);
                        let _ = crate::audio::set_app_audio(pid, None, Some(!cur_muted));
                    }
                }
                Ok(())
            }
        }
        _ => Ok(()),
    }
}

/// Re-reads SMTC immediately against cached volume state and broadcasts `media.updated`.
pub fn refresh_and_broadcast_media(state: &AppState) {
    let vol = state.volume.read().unwrap().clone();
    let smtc = read_smtc_sources();
    let med = aggregate_media_state(state, smtc, &vol);
    *state.media.write().unwrap() = med.clone();
    state.broadcast_event("media.updated", serde_json::json!({ "media": med }));
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn extrapolates_live_smtc_position_only_when_playing_with_valid_timestamp() {
        let base_ts = WINRT_UNIX_EPOCH_DIFF_TICKS + 1_700_000_000_i64 * 10_000_000;
        let ten_sec_later = base_ts + 10 * 10_000_000;

        // Playing at 1x advances position from 2.2s -> 12.2s
        assert_eq!(
            compute_live_smtc_position_sec(2.2, Some(82.0), true, base_ts, ten_sec_later, Some(1.0)),
            12.2
        );
        // Playing at 1.5x advances 15.0s -> 17.2s
        assert_eq!(
            compute_live_smtc_position_sec(2.2, Some(82.0), true, base_ts, ten_sec_later, Some(1.5)),
            17.2
        );
        // Playing past end clamps to duration
        assert_eq!(
            compute_live_smtc_position_sec(78.0, Some(82.0), true, base_ts, ten_sec_later, Some(1.0)),
            82.0
        );
        // Paused stays frozen at base_pos regardless of elapsed time
        assert_eq!(
            compute_live_smtc_position_sec(2.2, Some(82.0), false, base_ts, ten_sec_later, Some(0.0)),
            2.2
        );
        // Missing LastUpdatedTime (0) does NOT jump to end
        assert_eq!(
            compute_live_smtc_position_sec(2.2, Some(82.0), true, 0, ten_sec_later, Some(1.0)),
            2.2
        );
    }

    #[test]
    fn canonical_ids_stay_stable_across_smtc_and_wasapi() {
        assert_eq!(
            canonical_desktop_id("electron.app.douyin", "抖音桌面版"),
            Some("desktop:douyin".to_string())
        );
        assert_eq!(
            canonical_desktop_id("douyin.exe", "抖音桌面版"),
            Some("desktop:douyin".to_string())
        );
        assert_eq!(
            canonical_desktop_id("msedgewebview2.exe", "短剧播放器"),
            Some("desktop:wv2:短剧播放器".to_string())
        );
        assert_eq!(
            canonical_desktop_id("msedgewebview2.exe", "msedgewebview2"),
            None
        );
    }

    #[test]
    fn known_wasapi_players_preserve_skip_capability() {
        let (raw, adapter, skip) =
            known_wasapi_player_meta("douyin.exe", "抖音桌面版").expect("douyin");
        assert_eq!(raw, "electron.app.douyin");
        assert_eq!(adapter, Some("douyin"));
        assert!(skip);

        let (raw_wv, adapter_wv, skip_wv) =
            known_wasapi_player_meta("msedgewebview2.exe", "短剧播放器").expect("wv2");
        assert_eq!(raw_wv, "msedgewebview2.exe");
        assert_eq!(adapter_wv, Some("webview2_video"));
        assert!(skip_wv);

        assert!(known_wasapi_player_meta("game.exe", "某游戏").is_none());
    }
}
