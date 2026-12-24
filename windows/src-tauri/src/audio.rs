use crate::input::process_name_by_pid;
use crate::state::{AppAudioSession, VolumeState};
use std::collections::HashMap;
use windows::core::Interface;
use windows::Win32::Media::Audio::Endpoints::IAudioEndpointVolume;
use windows::Win32::Media::Audio::{
    eConsole, eRender, AudioSessionStateActive, AudioSessionStateExpired, IAudioSessionControl2,
    IAudioSessionManager2, IMMDevice, IMMDeviceEnumerator, ISimpleAudioVolume, MMDeviceEnumerator,
};
use windows::Win32::System::Com::{
    CoCreateInstance, CoInitializeEx, CLSCTX_ALL, COINIT_MULTITHREADED,
};

fn ensure_com() {
    unsafe {
        let _ = CoInitializeEx(None, COINIT_MULTITHREADED);
    }
}

fn default_render_device() -> Result<IMMDevice, String> {
    ensure_com();
    unsafe {
        let enumerator: IMMDeviceEnumerator =
            CoCreateInstance(&MMDeviceEnumerator, None, CLSCTX_ALL)
                .map_err(|e| format!("初始化音频枚举器失败: {e}"))?;
        enumerator
            .GetDefaultAudioEndpoint(eRender, eConsole)
            .map_err(|e| format!("获取默认扬声器失败: {e}"))
    }
}

pub fn friendly_process_display(process_name: &str, raw_display: &str) -> String {
    let lower = process_name.to_lowercase();
    let mapped = match lower.as_str() {
        "msedge.exe" => Some("Microsoft Edge"),
        "chrome.exe" => Some("Google Chrome"),
        "firefox.exe" => Some("Firefox"),
        "douyin.exe" => Some("抖音桌面版"),
        "cloudmusic.exe" => Some("网易云音乐"),
        "qqmusic.exe" => Some("QQ 音乐"),
        "potplayermini64.exe" | "potplayermini.exe" => Some("PotPlayer"),
        "vlc.exe" => Some("VLC 播放器"),
        "spotify.exe" => Some("Spotify"),
        "wechat.exe" | "weixin.exe" => Some("微信"),
        "bilibili.exe" => Some("哔哩哔哩桌面版"),
        _ => None,
    };
    if let Some(m) = mapped {
        return m.to_string();
    }
    let trimmed = raw_display.trim();
    if !trimmed.is_empty() && !trimmed.starts_with('@') {
        return trimmed.to_string();
    }
    process_name
        .strip_suffix(".exe")
        .or_else(|| process_name.strip_suffix(".EXE"))
        .unwrap_or(process_name)
        .to_string()
}

pub fn read_volume_state() -> Result<VolumeState, String> {
    let device = default_render_device()?;
    unsafe {
        let endpoint: IAudioEndpointVolume = device
            .Activate(CLSCTX_ALL, None)
            .map_err(|e| format!("激活主音量接口失败: {e}"))?;
        let master = endpoint.GetMasterVolumeLevelScalar().unwrap_or(0.5);
        let muted = endpoint.GetMute().map(|b| b.as_bool()).unwrap_or(false);

        let mut by_pid: HashMap<u32, AppAudioSession> = HashMap::new();
        if let Ok(mgr) = device.Activate::<IAudioSessionManager2>(CLSCTX_ALL, None) {
            if let Ok(enumerator) = mgr.GetSessionEnumerator() {
                let count = enumerator.GetCount().unwrap_or(0);
                for idx in 0..count {
                    let Ok(ctrl) = enumerator.GetSession(idx) else {
                        continue;
                    };
                    let state = ctrl.GetState().unwrap_or(AudioSessionStateExpired);
                    if state == AudioSessionStateExpired {
                        continue;
                    }
                    let Ok(ctrl2) = ctrl.cast::<IAudioSessionControl2>() else {
                        continue;
                    };
                    let pid = ctrl2.GetProcessId().unwrap_or(0);
                    if pid == 0 {
                        continue;
                    }
                    let Ok(simple) = ctrl.cast::<ISimpleAudioVolume>() else {
                        continue;
                    };
                    let vol = simple.GetMasterVolume().unwrap_or(1.0);
                    let app_muted = simple.GetMute().map(|b| b.as_bool()).unwrap_or(false);
                    let raw_name = ctrl2
                        .GetDisplayName()
                        .ok()
                        .and_then(|p| p.to_string().ok())
                        .unwrap_or_default();
                    let proc_name =
                        process_name_by_pid(pid).unwrap_or_else(|| format!("PID-{pid}"));
                    let display_name = if proc_name.to_lowercase().contains("msedgewebview2") {
                        crate::input::resolve_webview2_host(pid)
                            .map(|(_, host)| friendly_process_display(&host, ""))
                            .unwrap_or_else(|| friendly_process_display(&proc_name, &raw_name))
                    } else {
                        friendly_process_display(&proc_name, &raw_name)
                    };
                    let is_active = state == AudioSessionStateActive;

                    by_pid
                        .entry(pid)
                        .and_modify(|existing| {
                            if is_active {
                                existing.active = true;
                            }
                        })
                        .or_insert(AppAudioSession {
                            id: format!("wasapi:{pid}"),
                            pid,
                            process_name: proc_name,
                            display_name,
                            volume: vol,
                            muted: app_muted,
                            active: is_active,
                        });
                }
            }
        }

        let mut sessions: Vec<AppAudioSession> = by_pid.into_values().collect();
        sessions.sort_by(|a, b| {
            b.active
                .cmp(&a.active)
                .then_with(|| a.display_name.to_lowercase().cmp(&b.display_name.to_lowercase()))
        });

        Ok(VolumeState {
            master: master.clamp(0.0, 1.0),
            muted,
            sessions,
        })
    }
}

pub fn set_master_volume(volume: f32) -> Result<VolumeState, String> {
    let device = default_render_device()?;
    unsafe {
        let endpoint: IAudioEndpointVolume = device
            .Activate(CLSCTX_ALL, None)
            .map_err(|e| format!("激活主音量接口失败: {e}"))?;
        let clamped = volume.clamp(0.0, 1.0);
        endpoint
            .SetMasterVolumeLevelScalar(clamped, std::ptr::null())
            .map_err(|e| format!("设置主音量失败: {e}"))?;
        if clamped > 0.01 {
            let _ = endpoint.SetMute(false, std::ptr::null());
        }
    }
    read_volume_state()
}

pub fn toggle_master_mute() -> Result<VolumeState, String> {
    let device = default_render_device()?;
    unsafe {
        let endpoint: IAudioEndpointVolume = device
            .Activate(CLSCTX_ALL, None)
            .map_err(|e| format!("激活主音量接口失败: {e}"))?;
        let cur = endpoint.GetMute().map(|b| b.as_bool()).unwrap_or(false);
        endpoint
            .SetMute(!cur, std::ptr::null())
            .map_err(|e| format!("切换静音失败: {e}"))?;
    }
    read_volume_state()
}

pub fn set_app_audio(pid: u32, volume: Option<f32>, muted: Option<bool>) -> Result<VolumeState, String> {
    let device = default_render_device()?;
    unsafe {
        let mgr: IAudioSessionManager2 = device
            .Activate(CLSCTX_ALL, None)
            .map_err(|e| format!("激活应用混音接口失败: {e}"))?;
        let enumerator = mgr
            .GetSessionEnumerator()
            .map_err(|e| format!("枚举音频会话失败: {e}"))?;
        let count = enumerator.GetCount().unwrap_or(0);
        for idx in 0..count {
            let Ok(ctrl) = enumerator.GetSession(idx) else {
                continue;
            };
            let Ok(ctrl2) = ctrl.cast::<IAudioSessionControl2>() else {
                continue;
            };
            if ctrl2.GetProcessId().unwrap_or(0) != pid {
                continue;
            }
            if let Ok(simple) = ctrl.cast::<ISimpleAudioVolume>() {
                if let Some(v) = volume {
                    let _ = simple.SetMasterVolume(v.clamp(0.0, 1.0), std::ptr::null());
                }
                if let Some(m) = muted {
                    let _ = simple.SetMute(m, std::ptr::null());
                }
            }
        }
    }
    read_volume_state()
}
