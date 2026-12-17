use crate::config::{CustomButton, MacroActionType};
use std::ffi::OsStr;
use std::os::windows::ffi::OsStrExt;
use std::os::windows::process::CommandExt;
use std::path::Path;
use std::process::Command;
use std::thread;
use std::time::Duration;
use windows::core::{PCWSTR, PWSTR};
use windows::Win32::Foundation::{CloseHandle, BOOL, HANDLE, HWND, LPARAM};
use windows::Win32::Security::{
    GetSidSubAuthority, GetSidSubAuthorityCount, GetTokenInformation, TokenIntegrityLevel,
    TOKEN_MANDATORY_LABEL, TOKEN_QUERY,
};
use windows::Win32::System::SystemServices::SECURITY_MANDATORY_HIGH_RID;
use windows::Win32::System::Threading::{
    AttachThreadInput, GetCurrentProcess, GetCurrentThreadId, OpenProcess, OpenProcessToken,
    QueryFullProcessImageNameW, PROCESS_NAME_WIN32, PROCESS_QUERY_LIMITED_INFORMATION,
};
use windows::Win32::UI::Input::KeyboardAndMouse::{
    SendInput, INPUT, INPUT_0, INPUT_KEYBOARD, INPUT_MOUSE, KEYBDINPUT, KEYBD_EVENT_FLAGS,
    KEYEVENTF_EXTENDEDKEY, KEYEVENTF_KEYUP, KEYEVENTF_UNICODE, MOUSEEVENTF_LEFTDOWN,
    MOUSEEVENTF_LEFTUP, MOUSEEVENTF_MIDDLEDOWN, MOUSEEVENTF_MIDDLEUP, MOUSEEVENTF_MOVE,
    MOUSEEVENTF_RIGHTDOWN, MOUSEEVENTF_RIGHTUP, MOUSEEVENTF_WHEEL, MOUSEINPUT, VIRTUAL_KEY,
    VK_A, VK_BACK, VK_C, VK_CONTROL, VK_DELETE, VK_DOWN, VK_END, VK_ESCAPE, VK_F1, VK_F10,
    VK_F11, VK_F12, VK_F2, VK_F3, VK_F4, VK_F5, VK_F6, VK_F7, VK_F8, VK_F9, VK_HOME, VK_LEFT,
    VK_LWIN, VK_MENU, VK_NEXT, VK_PRIOR, VK_RETURN, VK_RIGHT, VK_SHIFT, VK_SPACE, VK_TAB, VK_UP,
    VK_V, VK_X, VK_Y, VK_Z,
};
use windows::Win32::UI::Shell::ShellExecuteW;
use windows::Win32::UI::WindowsAndMessaging::{
    BringWindowToTop, EnumWindows, GetForegroundWindow, GetWindowTextW, GetWindowThreadProcessId,
    IsIconic, IsWindow, IsWindowVisible, SetForegroundWindow, ShowWindow, SW_RESTORE, SW_SHOW,
    SW_SHOWNORMAL,
};

const CREATE_NO_WINDOW: u32 = 0x08000000;

#[derive(Debug, Clone)]
pub struct ForegroundInfo {
    pub process_name: String,
    pub window_title: String,
    pub blocked_by_uipi: bool,
}

fn to_wide(s: &str) -> Vec<u16> {
    OsStr::new(s).encode_wide().chain(std::iter::once(0)).collect()
}

pub fn process_integrity_rid(handle: HANDLE) -> Option<u32> {
    unsafe {
        let mut token = HANDLE::default();
        if OpenProcessToken(handle, TOKEN_QUERY, &mut token).is_err() {
            return None;
        }
        let mut needed = 0u32;
        let _ = GetTokenInformation(token, TokenIntegrityLevel, None, 0, &mut needed);
        if needed == 0 {
            let _ = CloseHandle(token);
            return None;
        }
        let mut buf = vec![0u8; needed as usize];
        let ok = GetTokenInformation(
            token,
            TokenIntegrityLevel,
            Some(buf.as_mut_ptr() as *mut _),
            needed,
            &mut needed,
        );
        let _ = CloseHandle(token);
        if ok.is_err() {
            return None;
        }
        let label = &*(buf.as_ptr() as *const TOKEN_MANDATORY_LABEL);
        let sid = label.Label.Sid;
        let count_ptr = GetSidSubAuthorityCount(sid);
        if count_ptr.is_null() || *count_ptr == 0 {
            return None;
        }
        let idx = (*count_ptr - 1) as u32;
        let rid_ptr = GetSidSubAuthority(sid, idx);
        if rid_ptr.is_null() {
            return None;
        }
        Some(*rid_ptr)
    }
}

pub fn is_self_elevated() -> bool {
    unsafe {
        process_integrity_rid(GetCurrentProcess())
            .map(|rid| rid >= SECURITY_MANDATORY_HIGH_RID as u32)
            .unwrap_or(false)
    }
}

pub fn process_name_by_pid(pid: u32) -> Option<String> {
    if pid == 0 {
        return None;
    }
    unsafe {
        let handle = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, false, pid).ok()?;
        let mut buf = vec![0u16; 1024];
        let mut len = buf.len() as u32;
        let ok = QueryFullProcessImageNameW(
            handle,
            PROCESS_NAME_WIN32,
            PWSTR(buf.as_mut_ptr()),
            &mut len,
        );
        let _ = CloseHandle(handle);
        if ok.is_err() || len == 0 {
            return None;
        }
        let full = String::from_utf16_lossy(&buf[..len as usize]);
        Path::new(&full)
            .file_name()
            .and_then(|s| s.to_str())
            .map(|s| s.to_string())
    }
}

pub fn query_foreground_info() -> ForegroundInfo {
    unsafe {
        let hwnd = GetForegroundWindow();
        if hwnd.0.is_null() {
            return ForegroundInfo {
                process_name: String::new(),
                window_title: String::new(),
                blocked_by_uipi: false,
            };
        }
        let mut pid = 0u32;
        GetWindowThreadProcessId(hwnd, Some(&mut pid));

        let mut title_buf = [0u16; 512];
        let tlen = GetWindowTextW(hwnd, &mut title_buf);
        let window_title = if tlen > 0 {
            String::from_utf16_lossy(&title_buf[..tlen as usize])
        } else {
            String::new()
        };

        let self_elevated = is_self_elevated();
        let mut process_name = String::new();
        let mut blocked_by_uipi = false;

        if pid != 0 {
            match OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, false, pid) {
                Ok(handle) => {
                    let mut buf = vec![0u16; 1024];
                    let mut len = buf.len() as u32;
                    if QueryFullProcessImageNameW(
                        handle,
                        PROCESS_NAME_WIN32,
                        PWSTR(buf.as_mut_ptr()),
                        &mut len,
                    )
                    .is_ok()
                        && len > 0
                    {
                        let full = String::from_utf16_lossy(&buf[..len as usize]);
                        if let Some(base) = Path::new(&full).file_name().and_then(|s| s.to_str()) {
                            process_name = base.to_string();
                        }
                    }
                    if !self_elevated {
                        if let Some(rid) = process_integrity_rid(handle) {
                            if rid >= SECURITY_MANDATORY_HIGH_RID as u32 {
                                blocked_by_uipi = true;
                            }
                        }
                    }
                    let _ = CloseHandle(handle);
                }
                Err(_) => {
                    if !self_elevated {
                        blocked_by_uipi = true;
                    }
                }
            }
        }

        ForegroundInfo {
            process_name,
            window_title,
            blocked_by_uipi,
        }
    }
}

pub fn relaunch_as_admin() -> Result<(), String> {
    let exe = std::env::current_exe().map_err(|e| format!("获取当前程序路径失败: {e}"))?;
    let exe_w = to_wide(&exe.to_string_lossy());
    let verb_w = to_wide("runas");
    let ret = unsafe {
        ShellExecuteW(
            HWND::default(),
            PCWSTR(verb_w.as_ptr()),
            PCWSTR(exe_w.as_ptr()),
            PCWSTR::null(),
            PCWSTR::null(),
            SW_SHOWNORMAL,
        )
    };
    if (ret.0 as isize) <= 32 {
        return Err("提权重启已取消或被系统拒绝".to_string());
    }
    Ok(())
}

fn make_vk_input(vk: VIRTUAL_KEY, key_up: bool) -> INPUT {
    let mut flags = KEYBD_EVENT_FLAGS(0);
    if key_up {
        flags |= KEYEVENTF_KEYUP;
    }
    if matches!(
        vk,
        VK_LEFT
            | VK_RIGHT
            | VK_UP
            | VK_DOWN
            | VK_HOME
            | VK_END
            | VK_PRIOR
            | VK_NEXT
            | VK_DELETE
            | VK_LWIN
    ) {
        flags |= KEYEVENTF_EXTENDEDKEY;
    }
    INPUT {
        r#type: INPUT_KEYBOARD,
        Anonymous: INPUT_0 {
            ki: KEYBDINPUT {
                wVk: vk,
                wScan: 0,
                dwFlags: flags,
                time: 0,
                dwExtraInfo: 0,
            },
        },
    }
}

fn send_inputs(inputs: &[INPUT]) {
    if inputs.is_empty() {
        return;
    }
    unsafe {
        SendInput(inputs, std::mem::size_of::<INPUT>() as i32);
    }
}

/// Inject arbitrary Unicode text directly via Win32 SendInput(KEYEVENTF_UNICODE).
/// Never touches the system clipboard so SyncClipboard stays 100% clean.
pub fn inject_unicode_text(text: &str, auto_enter: bool) -> Result<(), String> {
    let fg = query_foreground_info();
    if fg.blocked_by_uipi {
        return Err(format!(
            "UIPI_BLOCKED:{}",
            if fg.process_name.is_empty() {
                "管理员窗口".to_string()
            } else {
                fg.process_name
            }
        ));
    }

    let normalized = text.replace("\r\n", "\n").replace('\r', "\n");
    let mut batch: Vec<INPUT> = Vec::with_capacity(128);

    for ch in normalized.chars() {
        if ch == '\n' {
            batch.push(make_vk_input(VK_RETURN, false));
            batch.push(make_vk_input(VK_RETURN, true));
        } else {
            let mut u16_buf = [0u16; 2];
            for unit in ch.encode_utf16(&mut u16_buf).iter().copied() {
                batch.push(INPUT {
                    r#type: INPUT_KEYBOARD,
                    Anonymous: INPUT_0 {
                        ki: KEYBDINPUT {
                            wVk: VIRTUAL_KEY(0),
                            wScan: unit,
                            dwFlags: KEYEVENTF_UNICODE,
                            time: 0,
                            dwExtraInfo: 0,
                        },
                    },
                });
                batch.push(INPUT {
                    r#type: INPUT_KEYBOARD,
                    Anonymous: INPUT_0 {
                        ki: KEYBDINPUT {
                            wVk: VIRTUAL_KEY(0),
                            wScan: unit,
                            dwFlags: KEYEVENTF_UNICODE | KEYEVENTF_KEYUP,
                            time: 0,
                            dwExtraInfo: 0,
                        },
                    },
                });
            }
        }
        if batch.len() >= 80 {
            send_inputs(&batch);
            batch.clear();
            thread::sleep(Duration::from_millis(2));
        }
    }

    if auto_enter {
        batch.push(make_vk_input(VK_RETURN, false));
        batch.push(make_vk_input(VK_RETURN, true));
    }

    if !batch.is_empty() {
        send_inputs(&batch);
    }
    Ok(())
}

pub fn cursor_step(direction: &str, count: usize, word: bool, select: bool) -> Result<(), String> {
    let fg = query_foreground_info();
    if fg.blocked_by_uipi {
        return Err(format!("UIPI_BLOCKED:{}", fg.process_name));
    }
    let vk = match direction {
        "left" => VK_LEFT,
        "right" => VK_RIGHT,
        "up" => VK_UP,
        "down" => VK_DOWN,
        _ => return Ok(()),
    };
    let steps = count.clamp(1, 30);
    let mut seq = Vec::with_capacity(steps * 2 + 4);
    if word {
        seq.push(make_vk_input(VK_CONTROL, false));
    }
    if select {
        seq.push(make_vk_input(VK_SHIFT, false));
    }
    for _ in 0..steps {
        seq.push(make_vk_input(vk, false));
        seq.push(make_vk_input(vk, true));
    }
    if select {
        seq.push(make_vk_input(VK_SHIFT, true));
    }
    if word {
        seq.push(make_vk_input(VK_CONTROL, true));
    }
    send_inputs(&seq);
    Ok(())
}

pub fn cursor_key(key: &str) -> Result<(), String> {
    let fg = query_foreground_info();
    if fg.blocked_by_uipi {
        return Err(format!("UIPI_BLOCKED:{}", fg.process_name));
    }
    match key {
        "backspace" => send_chord(&[VK_BACK]),
        "delete" => send_chord(&[VK_DELETE]),
        "delete_word" => send_chord(&[VK_CONTROL, VK_BACK]),
        "enter" => send_chord(&[VK_RETURN]),
        "home" => send_chord(&[VK_HOME]),
        "end" => send_chord(&[VK_END]),
        "undo" => send_chord(&[VK_CONTROL, VK_Z]),
        "redo" => send_chord(&[VK_CONTROL, VK_Y]),
        "select_all" => send_chord(&[VK_CONTROL, VK_A]),
        "copy" => send_chord(&[VK_CONTROL, VK_C]),
        "paste" => send_chord(&[VK_CONTROL, VK_V]),
        "cut" => send_chord(&[VK_CONTROL, VK_X]),
        "escape" => send_chord(&[VK_ESCAPE]),
        "tab" => send_chord(&[VK_TAB]),
        "space" => send_chord(&[VK_SPACE]),
        _ => {}
    }
    Ok(())
}

pub fn mouse_move(dx: i32, dy: i32) {
    let inp = INPUT {
        r#type: INPUT_MOUSE,
        Anonymous: INPUT_0 {
            mi: MOUSEINPUT {
                dx,
                dy,
                mouseData: 0,
                dwFlags: MOUSEEVENTF_MOVE,
                time: 0,
                dwExtraInfo: 0,
            },
        },
    };
    send_inputs(&[inp]);
}

pub fn mouse_click(button: &str, action: &str) {
    let (down, up) = match button {
        "right" => (MOUSEEVENTF_RIGHTDOWN, MOUSEEVENTF_RIGHTUP),
        "middle" => (MOUSEEVENTF_MIDDLEDOWN, MOUSEEVENTF_MIDDLEUP),
        _ => (MOUSEEVENTF_LEFTDOWN, MOUSEEVENTF_LEFTUP),
    };
    let make_mouse = |flags| INPUT {
        r#type: INPUT_MOUSE,
        Anonymous: INPUT_0 {
            mi: MOUSEINPUT {
                dx: 0,
                dy: 0,
                mouseData: 0,
                dwFlags: flags,
                time: 0,
                dwExtraInfo: 0,
            },
        },
    };
    match action {
        "down" => send_inputs(&[make_mouse(down)]),
        "up" => send_inputs(&[make_mouse(up)]),
        "double" => send_inputs(&[
            make_mouse(down),
            make_mouse(up),
            make_mouse(down),
            make_mouse(up),
        ]),
        _ => send_inputs(&[make_mouse(down), make_mouse(up)]),
    }
}

pub fn mouse_scroll_raw(wheel_delta: i32) {
    if wheel_delta == 0 {
        return;
    }
    let inp = INPUT {
        r#type: INPUT_MOUSE,
        Anonymous: INPUT_0 {
            mi: MOUSEINPUT {
                dx: 0,
                dy: 0,
                mouseData: wheel_delta as u32,
                dwFlags: MOUSEEVENTF_WHEEL,
                time: 0,
                dwExtraInfo: 0,
            },
        },
    };
    send_inputs(&[inp]);
}

pub fn mouse_scroll(dy: i32) {
    mouse_scroll_raw(dy * 120);
}

pub fn send_chord(keys: &[VIRTUAL_KEY]) {
    if keys.is_empty() {
        return;
    }
    let mut seq = Vec::with_capacity(keys.len() * 2);
    for &vk in keys {
        seq.push(make_vk_input(vk, false));
    }
    for &vk in keys.iter().rev() {
        seq.push(make_vk_input(vk, true));
    }
    send_inputs(&seq);
}

fn parse_single_vk(token: &str) -> Option<VIRTUAL_KEY> {
    let up = token.trim().to_uppercase();
    match up.as_str() {
        "CTRL" | "CONTROL" => Some(VK_CONTROL),
        "ALT" | "MENU" => Some(VK_MENU),
        "SHIFT" => Some(VK_SHIFT),
        "WIN" | "META" | "SUPER" | "CMD" => Some(VK_LWIN),
        "ENTER" | "RETURN" => Some(VK_RETURN),
        "ESC" | "ESCAPE" => Some(VK_ESCAPE),
        "TAB" => Some(VK_TAB),
        "SPACE" => Some(VK_SPACE),
        "BACKSPACE" | "BS" => Some(VK_BACK),
        "DEL" | "DELETE" => Some(VK_DELETE),
        "UP" => Some(VK_UP),
        "DOWN" => Some(VK_DOWN),
        "LEFT" => Some(VK_LEFT),
        "RIGHT" => Some(VK_RIGHT),
        "HOME" => Some(VK_HOME),
        "END" => Some(VK_END),
        "PGUP" | "PAGEUP" => Some(VK_PRIOR),
        "PGDN" | "PAGEDOWN" => Some(VK_NEXT),
        "F1" => Some(VK_F1),
        "F2" => Some(VK_F2),
        "F3" => Some(VK_F3),
        "F4" => Some(VK_F4),
        "F5" => Some(VK_F5),
        "F6" => Some(VK_F6),
        "F7" => Some(VK_F7),
        "F8" => Some(VK_F8),
        "F9" => Some(VK_F9),
        "F10" => Some(VK_F10),
        "F11" => Some(VK_F11),
        "F12" => Some(VK_F12),
        s if s.len() == 1 => {
            let b = s.as_bytes()[0];
            if b.is_ascii_alphanumeric() {
                Some(VIRTUAL_KEY(b as u16))
            } else {
                None
            }
        }
        _ => None,
    }
}

pub fn trigger_hotkey_chord(chord: &str) -> Result<(), String> {
    let fg = query_foreground_info();
    if fg.blocked_by_uipi {
        return Err(format!("UIPI_BLOCKED:{}", fg.process_name));
    }
    let keys: Vec<VIRTUAL_KEY> = chord
        .split('+')
        .filter_map(parse_single_vk)
        .collect();
    if keys.is_empty() {
        return Err(format!("无法解析快捷键: {chord}"));
    }
    send_chord(&keys);
    Ok(())
}

/// Find an existing visible top-level window matching the executable basename and focus it;
/// otherwise launch the target application.
pub fn launch_or_focus_app(target: &str, args: &str) -> Result<(), String> {
    let exe_name = Path::new(target)
        .file_name()
        .and_then(|s| s.to_str())
        .unwrap_or(target)
        .to_lowercase();

    if focus_window_by_process_name(&exe_name) {
        return Ok(());
    }

    if args.trim().is_empty() {
        let target_w = to_wide(target);
        let open_w = to_wide("open");
        let res = unsafe {
            ShellExecuteW(
                HWND::default(),
                PCWSTR(open_w.as_ptr()),
                PCWSTR(target_w.as_ptr()),
                PCWSTR::null(),
                PCWSTR::null(),
                SW_SHOW,
            )
        };
        if (res.0 as isize) > 32 {
            return Ok(());
        }
    }

    let mut cmd = Command::new(target);
    if !args.trim().is_empty() {
        for part in args.split_whitespace() {
            cmd.arg(part);
        }
    }
    cmd.spawn()
        .map(|_| ())
        .map_err(|e| format!("启动应用失败 ({target}): {e}"))
}

struct EnumSearch {
    target_lower: String,
    found: Option<HWND>,
}

unsafe extern "system" fn enum_windows_proc(hwnd: HWND, lparam: LPARAM) -> BOOL {
    let ctx = &mut *(lparam.0 as *mut EnumSearch);
    if !IsWindowVisible(hwnd).as_bool() {
        return BOOL(1);
    }
    let mut pid = 0u32;
    GetWindowThreadProcessId(hwnd, Some(&mut pid));
    if let Some(name) = process_name_by_pid(pid) {
        if name.to_lowercase() == ctx.target_lower {
            ctx.found = Some(hwnd);
            return BOOL(0);
        }
    }
    BOOL(1)
}

fn force_foreground(hwnd: HWND) {
    unsafe {
        if IsIconic(hwnd).as_bool() {
            let _ = ShowWindow(hwnd, SW_RESTORE);
        } else {
            let _ = ShowWindow(hwnd, SW_SHOW);
        }
        let fg = GetForegroundWindow();
        let fg_tid = if fg.0.is_null() {
            0
        } else {
            GetWindowThreadProcessId(fg, None)
        };
        let cur_tid = GetCurrentThreadId();
        let attached = fg_tid != 0 && fg_tid != cur_tid && AttachThreadInput(cur_tid, fg_tid, true).as_bool();
        let _ = BringWindowToTop(hwnd);
        let _ = SetForegroundWindow(hwnd);
        if attached {
            let _ = AttachThreadInput(cur_tid, fg_tid, false);
        }
    }
}

struct MediaWindowSearch {
    proc_hint: String,
    title_hint: String,
    found: Option<HWND>,
}

unsafe extern "system" fn enum_media_window_proc(hwnd: HWND, lparam: LPARAM) -> BOOL {
    let ctx = &mut *(lparam.0 as *mut MediaWindowSearch);
    if !IsWindowVisible(hwnd).as_bool() {
        return BOOL(1);
    }
    let mut title_buf = [0u16; 256];
    let title_len = GetWindowTextW(hwnd, &mut title_buf);
    let title = if title_len > 0 {
        String::from_utf16_lossy(&title_buf[..title_len as usize])
    } else {
        String::new()
    };
    if title.trim().is_empty() {
        return BOOL(1);
    }
    let title_low = title.to_lowercase();

    let mut pid = 0u32;
    GetWindowThreadProcessId(hwnd, Some(&mut pid));
    let proc_low = process_name_by_pid(pid).unwrap_or_default().to_lowercase();

    if !ctx.proc_hint.is_empty() && proc_low.contains(&ctx.proc_hint) {
        ctx.found = Some(hwnd);
        return BOOL(0);
    }
    if !ctx.title_hint.is_empty()
        && (title_low.contains(&ctx.title_hint) || proc_low.contains(&ctx.title_hint))
    {
        ctx.found = Some(hwnd);
        return BOOL(0);
    }
    BOOL(1)
}

/// Fallback previous/next video controller for players whose Windows SMTC reports IsNextEnabled=false
/// (such as Douyin Desktop `douyin.exe` and WebView2 short-drama players like `短剧播放器.exe`).
/// Focuses the player window briefly, sends the native next/prev hotkey, and restores previous focus.
pub fn send_media_skip_to_window(raw_app_id: &str, title_hint: &str, is_next: bool) -> bool {
    let raw_low = raw_app_id.to_lowercase();
    let proc_hint = if raw_low.contains("douyin") {
        "douyin.exe".to_string()
    } else if raw_low.contains("potplayer") {
        "potplayer".to_string()
    } else if raw_low.contains("vlc") {
        "vlc.exe".to_string()
    } else if raw_low.contains("bilibili") {
        "bilibili".to_string()
    } else if raw_low.contains("msedgewebview2") {
        // WebView2 apps report msedgewebview2.exe as SMTC AppId; match by host window title / exe stem!
        String::new()
    } else {
        raw_low
            .rsplit('\\')
            .next()
            .unwrap_or(&raw_low)
            .split('!')
            .next()
            .unwrap_or(&raw_low)
            .to_string()
    };

    let clean_title = title_hint.trim().to_lowercase();
    let title_match = if clean_title == "正在播放媒体" {
        String::new()
    } else {
        clean_title
    };

    let mut ctx = MediaWindowSearch {
        proc_hint,
        title_hint: title_match,
        found: None,
    };
    unsafe {
        let _ = EnumWindows(
            Some(enum_media_window_proc),
            LPARAM(&mut ctx as *mut MediaWindowSearch as isize),
        );
    }

    let Some(target) = ctx.found else {
        return false;
    };

    let prev_fg = unsafe { GetForegroundWindow() };
    let need_switch = prev_fg != target;
    if need_switch {
        force_foreground(target);
        thread::sleep(Duration::from_millis(55));
    }

    // PotPlayer / VLC use PageDown / PageUp; Douyin Desktop & short-drama players use ArrowDown / ArrowUp
    let vk = if raw_low.contains("potplayer") || raw_low.contains("vlc") {
        if is_next { VK_NEXT } else { VK_PRIOR }
    } else if is_next {
        VK_DOWN
    } else {
        VK_UP
    };
    send_chord(&[vk]);

    if need_switch && !prev_fg.0.is_null() && unsafe { IsWindow(prev_fg).as_bool() } {
        thread::sleep(Duration::from_millis(75));
        force_foreground(prev_fg);
    }
    true
}

fn focus_window_by_process_name(target_lower: &str) -> bool {
    let mut ctx = EnumSearch {
        target_lower: target_lower.to_string(),
        found: None,
    };
    unsafe {
        let _ = EnumWindows(
            Some(enum_windows_proc),
            LPARAM(&mut ctx as *mut EnumSearch as isize),
        );
        if let Some(hwnd) = ctx.found {
            force_foreground(hwnd);
            return true;
        }
    }
    false
}

pub fn execute_custom_button(btn: &CustomButton) -> Result<(), String> {
    match btn.action_type {
        MacroActionType::LaunchApp => launch_or_focus_app(&btn.target, &btn.args),
        MacroActionType::Hotkey => trigger_hotkey_chord(&btn.target),
        MacroActionType::InjectText => inject_unicode_text(&btn.target, btn.auto_enter),
        MacroActionType::MacroSequence => {
            for step in &btn.steps {
                match step.kind.as_str() {
                    "hotkey" => trigger_hotkey_chord(&step.value)?,
                    "text" => inject_unicode_text(&step.value, false)?,
                    "delay" => {
                        let ms = step.value.trim().parse::<u64>().unwrap_or(80).min(5000);
                        thread::sleep(Duration::from_millis(ms));
                    }
                    _ => {}
                }
            }
            Ok(())
        }
        MacroActionType::RunCommand => {
            Command::new("cmd.exe")
                .args(["/C", &btn.target])
                .creation_flags(CREATE_NO_WINDOW)
                .spawn()
                .map(|_| ())
                .map_err(|e| format!("执行命令失败: {e}"))
        }
        MacroActionType::ConsoleAction => Ok(()),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_common_hotkeys() {
        assert_eq!(parse_single_vk("Ctrl"), Some(VK_CONTROL));
        assert_eq!(parse_single_vk("shift"), Some(VK_SHIFT));
        assert_eq!(parse_single_vk("C"), Some(VIRTUAL_KEY(b'C' as u16)));
        assert_eq!(parse_single_vk("F12"), Some(VK_F12));
        assert_eq!(parse_single_vk("UnknownKey"), None);
    }
}
