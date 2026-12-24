use crate::audio;
use crate::input;
use crate::layout::DeviceLayoutProfile;
use crate::media;
use crate::state::{AppState, HudStats};
use std::sync::Arc;
use std::time::Duration;
use sysinfo::System;

pub fn normalize_process_stem(process_name: &str) -> String {
    let low = process_name.trim().to_lowercase();
    low.strip_suffix(".exe").unwrap_or(&low).to_string()
}

/// Event-driven auto-switch evaluator for a single phone:
/// - Only triggers when `foreground_changed == true` (so manual page switches on phone never bounce back while staying in the same PC app).
/// - Respects both the phone's global `auto_switch_pages` toggle AND the current page's `lock_auto_leave` flag.
pub fn resolve_auto_switch_page_for_device<'a>(
    profile: &'a DeviceLayoutProfile,
    foreground_changed: bool,
    foreground_process: &str,
) -> Option<&'a str> {
    if !profile.auto_switch_pages || !foreground_changed {
        return None;
    }
    let fg_stem = normalize_process_stem(foreground_process);
    if fg_stem.is_empty() {
        return None;
    }
    if let Some(current) = profile.pages.iter().find(|p| p.id == profile.active_page_id) {
        if current.lock_auto_leave {
            return None;
        }
    }
    let matched = profile.pages.iter().find(|page| {
        page.match_processes.iter().any(|pat| {
            let pat_stem = normalize_process_stem(pat);
            !pat_stem.is_empty() && pat_stem == fg_stem
        })
    })?;
    if matched.id != profile.active_page_id {
        Some(matched.id.as_str())
    } else {
        None
    }
}

fn apply_foreground_auto_switch(state: &Arc<AppState>, foreground_process: &str) {
    let next_stem = normalize_process_stem(foreground_process);
    if next_stem.is_empty() {
        return;
    }
    let foreground_changed = {
        let mut last = state.last_foreground_stem.write().unwrap();
        if *last != next_stem {
            *last = next_stem;
            true
        } else {
            false
        }
    };
    if !foreground_changed {
        return;
    }

    let online_keys = state.online_device_keys();
    if online_keys.is_empty() {
        return;
    }

    let mut switched_keys: Vec<String> = Vec::new();
    {
        let mut cfg = state.config.write().unwrap();
        for key in &online_keys {
            if let Some(prof) = cfg.device_layouts.get_mut(key) {
                if let Some(next_page_id) =
                    resolve_auto_switch_page_for_device(prof, true, foreground_process)
                        .map(|s| s.to_string())
                {
                    prof.active_page_id = next_page_id;
                    switched_keys.push(key.clone());
                }
            }
        }
    }

    for key in switched_keys {
        state.notify_device_layout_updated(&key, "auto_switch", None);
    }
}

pub fn sync_foreground_hud(state: &Arc<AppState>, fg: input::ForegroundInfo) {
    apply_foreground_auto_switch(state, &fg.process_name);

    let (cpu_percent, memory_percent) = {
        let cur = state.hud.read().unwrap();
        (cur.cpu_percent, cur.memory_percent)
    };

    let hud = HudStats {
        foreground_app: fg.process_name,
        foreground_title: fg.window_title,
        cpu_percent,
        memory_percent,
        elevated_warning: fg.blocked_by_uipi,
    };
    *state.hud.write().unwrap() = hud.clone();
    state.broadcast_event("hud.stats", serde_json::json!({ "hud": hud }));
}

pub fn start_background_watchers(state: Arc<AppState>) {
    // 1. Foreground window + HUD CPU/RAM + event-driven per-device page auto-switching
    let st_hud = Arc::clone(&state);
    tokio::spawn(async move {
        let mut sys = System::new_all();
        let mut tick: u64 = 0;
        let mut last_hud_json = String::new();

        loop {
            tokio::time::sleep(Duration::from_millis(650)).await;
            tick += 1;

            let fg = tokio::task::spawn_blocking(input::query_foreground_info)
                .await
                .unwrap_or(input::ForegroundInfo {
                    process_name: String::new(),
                    window_title: String::new(),
                    blocked_by_uipi: false,
                });

            if tick % 3 == 1 {
                sys.refresh_cpu_usage();
                sys.refresh_memory();
            }
            let cpu = sys.global_cpu_usage();
            let total_mem = sys.total_memory().max(1) as f64;
            let used_mem = sys.used_memory() as f64;
            let mem_pct = ((used_mem / total_mem) * 100.0) as f32;

            apply_foreground_auto_switch(&st_hud, &fg.process_name);

            let hud = HudStats {
                foreground_app: fg.process_name,
                foreground_title: fg.window_title,
                cpu_percent: (cpu * 10.0).round() / 10.0,
                memory_percent: (mem_pct * 10.0).round() / 10.0,
                elevated_warning: fg.blocked_by_uipi,
            };

            *st_hud.hud.write().unwrap() = hud.clone();
            if let Ok(serialized) = serde_json::to_string(&hud) {
                if serialized != last_hud_json {
                    last_hud_json = serialized;
                    st_hud.broadcast_event("hud.stats", serde_json::json!({ "hud": hud }));
                }
            }
        }
    });

    // 2. WASAPI Volume + SMTC/Extension Media Aggregator
    let st_med = Arc::clone(&state);
    tokio::spawn(async move {
        let mut last_vol_json = String::new();
        let mut last_med_json = String::new();

        loop {
            let vol = tokio::task::spawn_blocking(audio::read_volume_state)
                .await
                .ok()
                .and_then(|r| r.ok())
                .unwrap_or_default();

            let smtc = tokio::task::spawn_blocking(media::read_smtc_sources)
                .await
                .unwrap_or_default();

            let med = media::aggregate_media_state(&st_med, smtc, &vol);

            *st_med.volume.write().unwrap() = vol.clone();
            *st_med.media.write().unwrap() = med.clone();

            if let Ok(vj) = serde_json::to_string(&vol) {
                if vj != last_vol_json {
                    last_vol_json = vj;
                    st_med.broadcast_event("volume.updated", serde_json::json!({ "volume": vol }));
                }
            }
            if let Ok(mj) = serde_json::to_string(&med) {
                if mj != last_med_json {
                    last_med_json = mj;
                    st_med.broadcast_event("media.updated", serde_json::json!({ "media": med }));
                }
            }

            tokio::time::sleep(Duration::from_millis(1000)).await;
        }
    });

    // 3. Network IP change broadcaster + zero-subprocess TCP ADB USB auto-tunnel watcher
    let st_net = Arc::clone(&state);
    tokio::spawn(async move {
        let mut last_ips = crate::discovery::list_local_ips();
        let mut last_usb_serials: std::collections::HashSet<String> = std::collections::HashSet::new();
        let mut last_port = st_net.config.read().unwrap().port;
        let mut did_initial_boot = false;

        loop {
            let (auto_usb, adb_path, port) = {
                let cfg = st_net.config.read().unwrap();
                (cfg.auto_usb_tunnel, cfg.adb_path.clone(), cfg.port)
            };

            let mut broadcast_hint = false;
            let mut usb_ready = !last_usb_serials.is_empty();

            if auto_usb && !did_initial_boot {
                did_initial_boot = true;
                let adb_clone = adb_path.clone();
                if let Ok(res) = tokio::task::spawn_blocking(move || {
                    crate::discovery::enable_adb_reverse(&adb_clone, port)
                })
                .await
                {
                    if res.ok {
                        last_usb_serials = res.devices.into_iter().collect();
                        usb_ready = true;
                        broadcast_hint = true;
                    }
                }
            } else if auto_usb {
                let port_changed = port != last_port;
                let seen_snapshot = last_usb_serials.clone();
                let check_res = tokio::task::spawn_blocking(move || {
                    let serials = crate::discovery::list_adb_devices_tcp(Duration::from_millis(180))?;
                    let mut newly_ready = false;
                    for serial in &serials {
                        if port_changed || !seen_snapshot.contains(serial) {
                            if crate::discovery::enable_adb_reverse_for_serial_tcp(
                                serial,
                                port,
                                Duration::from_millis(600),
                            )
                            .is_ok()
                            {
                                newly_ready = true;
                            }
                        }
                    }
                    Some((serials, newly_ready))
                })
                .await
                .ok()
                .flatten();

                if let Some((serials, newly_ready)) = check_res {
                    last_usb_serials = serials.into_iter().collect();
                    usb_ready = !last_usb_serials.is_empty();
                    if newly_ready {
                        broadcast_hint = true;
                    }
                } else {
                    last_usb_serials.clear();
                    usb_ready = false;
                }
            } else {
                last_usb_serials.clear();
                usb_ready = false;
            }
            last_port = port;

            let cur_ips = crate::discovery::list_local_ips();
            if cur_ips != last_ips {
                last_ips = cur_ips;
                broadcast_hint = true;
            }

            if broadcast_hint {
                let hint = crate::discovery::network_endpoints_hint_payload(&st_net, usb_ready);
                st_net.broadcast_event("network.hint", hint);
            }

            tokio::time::sleep(Duration::from_secs(3)).await;
        }
    });
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::layout::{default_device_layout_template, new_device_profile_from_template};

    #[test]
    fn event_driven_auto_switch_respects_toggle_same_app_and_lock_auto_leave() {
        let tpl = default_device_layout_template();
        let mut prof = new_device_profile_from_template("and-1", "Xiaomi 11", None, &tpl);
        prof.active_page_id = "vibe-coding".to_string();

        // 1. Global toggle OFF -> never switches
        prof.auto_switch_pages = false;
        assert_eq!(
            resolve_auto_switch_page_for_device(&prof, true, "Douyin.exe"),
            None
        );

        // 2. Same foreground app (no transition event) -> never bounces back!
        prof.auto_switch_pages = true;
        assert_eq!(
            resolve_auto_switch_page_for_device(&prof, false, "Douyin.exe"),
            None
        );

        // 3. Genuine foreground transition to Douyin -> switches to media-studio
        assert_eq!(
            resolve_auto_switch_page_for_device(&prof, true, "Douyin.exe"),
            Some("media-studio")
        );
        assert_eq!(
            resolve_auto_switch_page_for_device(&prof, true, "douyin"),
            Some("media-studio")
        );

        // 4. Current page has lock_auto_leave == true (voice-studio) -> stays locked even on app change
        prof.active_page_id = "voice-studio".to_string();
        assert_eq!(
            resolve_auto_switch_page_for_device(&prof, true, "Code.exe"),
            None
        );
    }
}
