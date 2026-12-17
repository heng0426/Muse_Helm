use crate::audio;
use crate::input;
use crate::media;
use crate::state::{AppState, HudStats};
use chrono::Utc;
use std::sync::Arc;
use std::time::Duration;
use sysinfo::System;

pub fn start_background_watchers(state: Arc<AppState>) {
    // 1. Foreground window + HUD CPU/RAM + optional auto profile switching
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

            // Optional auto-switch profile based on foreground process name
            let mut profile_changed = false;
            {
                let manual_locked = st_hud
                    .profile_manual_lock_until
                    .read()
                    .unwrap()
                    .map(|t| t > Utc::now())
                    .unwrap_or(false);

                if !manual_locked && !fg.process_name.is_empty() {
                    let fg_low = fg.process_name.to_lowercase();
                    let mut cfg = st_hud.config.write().unwrap();
                    if cfg.auto_switch_profiles {
                        if let Some(matched) = cfg.profiles.iter().find(|p| {
                            p.match_processes
                                .iter()
                                .any(|proc_pat| proc_pat.to_lowercase() == fg_low)
                        }) {
                            if cfg.active_profile_id != matched.id {
                                cfg.active_profile_id = matched.id.clone();
                                profile_changed = true;
                            }
                        }
                    }
                }
            }

            if profile_changed {
                let cfg = st_hud.config.read().unwrap();
                st_hud.broadcast_event(
                    "profiles.updated",
                    serde_json::json!({
                        "profiles": cfg.profiles,
                        "activeProfileId": cfg.active_profile_id,
                        "autoSwitchProfiles": cfg.auto_switch_profiles,
                    }),
                );
            }

            let (active_profile_id, auto_switch) = {
                let cfg = st_hud.config.read().unwrap();
                (cfg.active_profile_id.clone(), cfg.auto_switch_profiles)
            };

            let hud = HudStats {
                foreground_app: fg.process_name,
                foreground_title: fg.window_title,
                cpu_percent: (cpu * 10.0).round() / 10.0,
                memory_percent: (mem_pct * 10.0).round() / 10.0,
                elevated_warning: fg.blocked_by_uipi,
                active_profile_id,
                auto_switch_profiles: auto_switch,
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

            tokio::time::sleep(Duration::from_millis(1200)).await;
        }
    });
}
