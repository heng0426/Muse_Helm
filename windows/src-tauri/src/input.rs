use crate::config::{CustomButton, MacroActionType};
use std::collections::HashSet;
use std::ffi::OsStr;
use std::os::windows::ffi::OsStrExt;
use std::os::windows::process::CommandExt;
use std::path::Path;
use std::process::Command;
use std::sync::atomic::{AtomicBool, AtomicU32, Ordering};
use std::sync::{Mutex, OnceLock};
use std::thread;
use std::time::Duration;
use sysinfo::{Pid, ProcessRefreshKind, RefreshKind, System};
use windows::core::{PCWSTR, PWSTR};
use windows::Win32::Foundation::{
    CloseHandle, BOOL, HANDLE, HINSTANCE, HWND, LPARAM, LRESULT, POINT, RECT, WPARAM,
};
use windows::Win32::Graphics::Dwm::{DwmGetWindowAttribute, DWMWA_CLOAKED};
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
    GetAsyncKeyState, MapVirtualKeyW, SendInput, INPUT, INPUT_0, INPUT_KEYBOARD, INPUT_MOUSE,
    KEYBDINPUT, KEYBD_EVENT_FLAGS, KEYEVENTF_EXTENDEDKEY, KEYEVENTF_KEYUP, KEYEVENTF_UNICODE,
    MAPVK_VK_TO_VSC, MOUSEEVENTF_LEFTDOWN, MOUSEEVENTF_LEFTUP, MOUSEEVENTF_MIDDLEDOWN,
    MOUSEEVENTF_MIDDLEUP, MOUSEEVENTF_MOVE, MOUSEEVENTF_RIGHTDOWN, MOUSEEVENTF_RIGHTUP,
    MOUSEEVENTF_WHEEL, MOUSEINPUT, VIRTUAL_KEY, VK_A, VK_BACK, VK_C, VK_CONTROL, VK_DELETE,
    VK_DOWN, VK_END, VK_ESCAPE, VK_F1, VK_F10, VK_F11, VK_F12, VK_F13, VK_F14, VK_F15, VK_F16,
    VK_F17, VK_F18, VK_F19, VK_F2, VK_F20, VK_F21, VK_F22, VK_F23, VK_F24, VK_F3, VK_F4, VK_F5,
    VK_F6, VK_F7, VK_F8, VK_F9, VK_HOME, VK_INSERT, VK_LCONTROL, VK_LEFT, VK_LMENU, VK_LSHIFT,
    VK_LWIN, VK_MENU, VK_NEXT, VK_NUMPAD0, VK_NUMPAD1, VK_NUMPAD2, VK_NUMPAD3, VK_NUMPAD4,
    VK_NUMPAD5, VK_NUMPAD6, VK_NUMPAD7, VK_NUMPAD8, VK_NUMPAD9, VK_OEM_1, VK_OEM_2, VK_OEM_3,
    VK_OEM_4, VK_OEM_5, VK_OEM_6, VK_OEM_7, VK_OEM_COMMA, VK_OEM_MINUS, VK_OEM_PERIOD, VK_OEM_PLUS,
    VK_PAUSE, VK_PRIOR, VK_RCONTROL, VK_RETURN, VK_RIGHT, VK_RMENU, VK_RSHIFT, VK_RWIN, VK_SHIFT,
    VK_SNAPSHOT, VK_SPACE, VK_TAB, VK_UP, VK_V, VK_X, VK_Y, VK_Z,
};
use windows::Win32::UI::Shell::ShellExecuteW;
use windows::Win32::UI::WindowsAndMessaging::{
    AllowSetForegroundWindow, BringWindowToTop, CallNextHookEx, EnumChildWindows, EnumWindows,
    GetAncestor, GetClassNameW, GetForegroundWindow, GetMessageW, GetWindow, GetWindowLongW,
    GetWindowRect, GetWindowTextW, GetWindowThreadProcessId, IsIconic, IsWindow, IsWindowVisible,
    KillTimer, PostMessageW, PostThreadMessageW, SetForegroundWindow, SetTimer,
    SetWindowsHookExW, ShowWindow, UnhookWindowsHookEx, WindowFromPoint, ASFW_ANY, GA_ROOT,
    GWL_EXSTYLE, GW_OWNER, HHOOK, KBDLLHOOKSTRUCT, MSG, SW_RESTORE, SW_SHOW, SW_SHOWNORMAL,
    WH_KEYBOARD_LL, WM_APPCOMMAND, WM_KEYDOWN, WM_KEYUP, WM_MOUSEWHEEL, WM_QUIT, WM_SYSKEYDOWN,
    WM_SYSKEYUP, WM_TIMER, WS_EX_APPWINDOW, WS_EX_TOOLWINDOW,
};

const CREATE_NO_WINDOW: u32 = 0x08000000;
const APPCOMMAND_MEDIA_NEXTTRACK: u32 = 11;
const APPCOMMAND_MEDIA_PREVIOUSTRACK: u32 = 12;
const APPCOMMAND_MEDIA_PLAY_PAUSE: u32 = 14;

#[derive(Debug, Clone)]
pub struct ForegroundInfo {
    pub process_name: String,
    pub window_title: String,
    pub blocked_by_uipi: bool,
}

#[derive(Debug, Clone, serde::Serialize)]
#[serde(rename_all = "camelCase")]
pub struct RunningAppInfo {
    pub process_name: String,
    pub window_title: String,
    pub exe_path: String,
}

#[derive(Debug, Clone, serde::Serialize)]
#[serde(rename_all = "camelCase")]
pub struct SwitchableWindowInfo {
    pub hwnd: i64,
    pub pid: u32,
    pub process_name: String,
    pub window_title: String,
    pub is_foreground: bool,
    pub is_minimized: bool,
}

fn process_image_path_by_pid(pid: u32) -> Option<String> {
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
        Some(String::from_utf16_lossy(&buf[..len as usize]))
    }
}

struct RunningAppsCollector {
    seen: HashSet<String>,
    apps: Vec<RunningAppInfo>,
}

unsafe extern "system" fn enum_running_apps_proc(hwnd: HWND, lparam: LPARAM) -> BOOL {
    let ctx = &mut *(lparam.0 as *mut RunningAppsCollector);
    if !IsWindowVisible(hwnd).as_bool() {
        return BOOL(1);
    }
    let mut title_buf = [0u16; 256];
    let title_len = GetWindowTextW(hwnd, &mut title_buf);
    if title_len <= 0 {
        return BOOL(1);
    }
    let title = String::from_utf16_lossy(&title_buf[..title_len as usize])
        .trim()
        .to_string();
    if title.is_empty() {
        return BOOL(1);
    }

    let mut pid = 0u32;
    GetWindowThreadProcessId(hwnd, Some(&mut pid));
    let Some(exe_path) = process_image_path_by_pid(pid) else {
        return BOOL(1);
    };
    let Some(process_name) = Path::new(&exe_path)
        .file_name()
        .and_then(|s| s.to_str())
        .map(|s| s.to_string())
    else {
        return BOOL(1);
    };

    let low = process_name.to_lowercase();
    if matches!(
        low.as_str(),
        "muse_helm.exe"
            | "textinputhost.exe"
            | "shellexperiencehost.exe"
            | "searchhost.exe"
            | "startmenuexperiencehost.exe"
            | "lockapp.exe"
            | "applicationframehost.exe"
            | "nvidia overlay.exe"
    ) {
        return BOOL(1);
    }
    if low == "explorer.exe" && (title == "Program Manager" || title.eq_ignore_ascii_case("Windows Input Experience")) {
        return BOOL(1);
    }

    if ctx.seen.insert(low) {
        ctx.apps.push(RunningAppInfo {
            process_name,
            window_title: title,
            exe_path,
        });
    }
    BOOL(1)
}

/// Lists visible desktop windows (in Z-order, deduplicated by process name) so users can pick
/// running programs directly when configuring profile auto-switch matchers.
pub fn list_running_apps() -> Vec<RunningAppInfo> {
    let mut ctx = RunningAppsCollector {
        seen: HashSet::new(),
        apps: Vec::new(),
    };
    unsafe {
        let _ = EnumWindows(
            Some(enum_running_apps_proc),
            LPARAM(&mut ctx as *mut RunningAppsCollector as isize),
        );
    }
    ctx.apps
}

fn is_shell_noise_window(process_name: &str, window_title: &str) -> bool {
    let low = process_name.to_lowercase();
    if matches!(
        low.as_str(),
        "textinputhost.exe"
            | "shellexperiencehost.exe"
            | "searchhost.exe"
            | "startmenuexperiencehost.exe"
            | "lockapp.exe"
            | "nvidia overlay.exe"
    ) {
        return true;
    }
    if low == "explorer.exe"
        && (window_title == "Program Manager"
            || window_title.eq_ignore_ascii_case("Windows Input Experience"))
    {
        return true;
    }
    if window_title.eq_ignore_ascii_case("Microsoft Text Input Application") {
        return true;
    }
    false
}

struct SwitchableWindowsCollector {
    fg_root: HWND,
    windows: Vec<SwitchableWindowInfo>,
}

unsafe extern "system" fn enum_switchable_windows_proc(hwnd: HWND, lparam: LPARAM) -> BOOL {
    let ctx = &mut *(lparam.0 as *mut SwitchableWindowsCollector);
    if !IsWindowVisible(hwnd).as_bool() {
        return BOOL(1);
    }

    let ex_style = GetWindowLongW(hwnd, GWL_EXSTYLE) as u32;
    if (ex_style & WS_EX_TOOLWINDOW.0) != 0 {
        return BOOL(1);
    }
    let owner = GetWindow(hwnd, GW_OWNER).unwrap_or_default();
    if !owner.0.is_null() && (ex_style & WS_EX_APPWINDOW.0) == 0 {
        return BOOL(1);
    }

    let mut cloaked: u32 = 0;
    if DwmGetWindowAttribute(
        hwnd,
        DWMWA_CLOAKED,
        &mut cloaked as *mut u32 as *mut _,
        std::mem::size_of::<u32>() as u32,
    )
    .is_ok()
        && cloaked != 0
    {
        return BOOL(1);
    }

    let mut title_buf = [0u16; 512];
    let title_len = GetWindowTextW(hwnd, &mut title_buf);
    if title_len <= 0 {
        return BOOL(1);
    }
    let title = String::from_utf16_lossy(&title_buf[..title_len as usize])
        .trim()
        .to_string();
    if title.is_empty() {
        return BOOL(1);
    }

    let mut pid = 0u32;
    GetWindowThreadProcessId(hwnd, Some(&mut pid));
    let Some(process_name) = process_name_by_pid(pid) else {
        return BOOL(1);
    };

    if is_shell_noise_window(&process_name, &title) {
        return BOOL(1);
    }

    let is_foreground = !ctx.fg_root.0.is_null() && hwnd == ctx.fg_root;
    let is_minimized = IsIconic(hwnd).as_bool();
    ctx.windows.push(SwitchableWindowInfo {
        hwnd: hwnd.0 as isize as i64,
        pid,
        process_name,
        window_title: title,
        is_foreground,
        is_minimized,
    });
    BOOL(1)
}

/// Lists all Alt+Tab-style switchable desktop windows in Z-order (per window, not deduplicated
/// by process, and keeping Muse_Helm itself when its window is visible).
pub fn list_switchable_windows() -> Vec<SwitchableWindowInfo> {
    let fg_root = unsafe {
        let fg = GetForegroundWindow();
        if fg.0.is_null() {
            HWND::default()
        } else {
            let root = GetAncestor(fg, GA_ROOT);
            if root.0.is_null() { fg } else { root }
        }
    };
    let mut ctx = SwitchableWindowsCollector {
        fg_root,
        windows: Vec::new(),
    };
    unsafe {
        let _ = EnumWindows(
            Some(enum_switchable_windows_proc),
            LPARAM(&mut ctx as *mut SwitchableWindowsCollector as isize),
        );
    }
    // Keep the active foreground window pinned at index 0 while preserving Z-order for the rest
    if let Some(pos) = ctx.windows.iter().position(|w| w.is_foreground) {
        if pos > 0 {
            let item = ctx.windows.remove(pos);
            ctx.windows.insert(0, item);
        }
    }
    ctx.windows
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
        "SPACE" | " " => Some(VK_SPACE),
        "BACKSPACE" | "BS" => Some(VK_BACK),
        "DEL" | "DELETE" => Some(VK_DELETE),
        "INS" | "INSERT" => Some(VK_INSERT),
        "UP" | "ARROWUP" => Some(VK_UP),
        "DOWN" | "ARROWDOWN" => Some(VK_DOWN),
        "LEFT" | "ARROWLEFT" => Some(VK_LEFT),
        "RIGHT" | "ARROWRIGHT" => Some(VK_RIGHT),
        "HOME" => Some(VK_HOME),
        "END" => Some(VK_END),
        "PGUP" | "PAGEUP" => Some(VK_PRIOR),
        "PGDN" | "PAGEDOWN" => Some(VK_NEXT),
        "PRINTSCREEN" | "PRTSC" | "SNAPSHOT" => Some(VK_SNAPSHOT),
        "PAUSE" => Some(VK_PAUSE),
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
        "F13" => Some(VK_F13),
        "F14" => Some(VK_F14),
        "F15" => Some(VK_F15),
        "F16" => Some(VK_F16),
        "F17" => Some(VK_F17),
        "F18" => Some(VK_F18),
        "F19" => Some(VK_F19),
        "F20" => Some(VK_F20),
        "F21" => Some(VK_F21),
        "F22" => Some(VK_F22),
        "F23" => Some(VK_F23),
        "F24" => Some(VK_F24),
        "NUM0" => Some(VK_NUMPAD0),
        "NUM1" => Some(VK_NUMPAD1),
        "NUM2" => Some(VK_NUMPAD2),
        "NUM3" => Some(VK_NUMPAD3),
        "NUM4" => Some(VK_NUMPAD4),
        "NUM5" => Some(VK_NUMPAD5),
        "NUM6" => Some(VK_NUMPAD6),
        "NUM7" => Some(VK_NUMPAD7),
        "NUM8" => Some(VK_NUMPAD8),
        "NUM9" => Some(VK_NUMPAD9),
        "-" | "MINUS" => Some(VK_OEM_MINUS),
        "=" | "EQUAL" => Some(VK_OEM_PLUS),
        "[" => Some(VK_OEM_4),
        "]" => Some(VK_OEM_6),
        "\\" => Some(VK_OEM_5),
        ";" => Some(VK_OEM_1),
        "'" => Some(VK_OEM_7),
        "," => Some(VK_OEM_COMMA),
        "." => Some(VK_OEM_PERIOD),
        "/" => Some(VK_OEM_2),
        "`" => Some(VK_OEM_3),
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

pub fn vk_to_hotkey_token(vk: u32) -> Option<String> {
    let v = VIRTUAL_KEY(vk as u16);
    let tok = match v {
        VK_RETURN => "Enter",
        VK_ESCAPE => "Esc",
        VK_TAB => "Tab",
        VK_SPACE => "Space",
        VK_BACK => "Backspace",
        VK_DELETE => "Delete",
        VK_INSERT => "Insert",
        VK_UP => "Up",
        VK_DOWN => "Down",
        VK_LEFT => "Left",
        VK_RIGHT => "Right",
        VK_HOME => "Home",
        VK_END => "End",
        VK_PRIOR => "PageUp",
        VK_NEXT => "PageDown",
        VK_SNAPSHOT => "PrintScreen",
        VK_PAUSE => "Pause",
        VK_F1 => "F1",
        VK_F2 => "F2",
        VK_F3 => "F3",
        VK_F4 => "F4",
        VK_F5 => "F5",
        VK_F6 => "F6",
        VK_F7 => "F7",
        VK_F8 => "F8",
        VK_F9 => "F9",
        VK_F10 => "F10",
        VK_F11 => "F11",
        VK_F12 => "F12",
        VK_F13 => "F13",
        VK_F14 => "F14",
        VK_F15 => "F15",
        VK_F16 => "F16",
        VK_F17 => "F17",
        VK_F18 => "F18",
        VK_F19 => "F19",
        VK_F20 => "F20",
        VK_F21 => "F21",
        VK_F22 => "F22",
        VK_F23 => "F23",
        VK_F24 => "F24",
        VK_NUMPAD0 => "Num0",
        VK_NUMPAD1 => "Num1",
        VK_NUMPAD2 => "Num2",
        VK_NUMPAD3 => "Num3",
        VK_NUMPAD4 => "Num4",
        VK_NUMPAD5 => "Num5",
        VK_NUMPAD6 => "Num6",
        VK_NUMPAD7 => "Num7",
        VK_NUMPAD8 => "Num8",
        VK_NUMPAD9 => "Num9",
        VK_OEM_MINUS => "-",
        VK_OEM_PLUS => "=",
        VK_OEM_4 => "[",
        VK_OEM_6 => "]",
        VK_OEM_5 => "\\",
        VK_OEM_1 => ";",
        VK_OEM_7 => "'",
        VK_OEM_COMMA => ",",
        VK_OEM_PERIOD => ".",
        VK_OEM_2 => "/",
        VK_OEM_3 => "`",
        _ => {
            if (b'A' as u32..=b'Z' as u32).contains(&vk)
                || (b'0' as u32..=b'9' as u32).contains(&vk)
            {
                return Some((vk as u8 as char).to_string());
            }
            return None;
        }
    };
    Some(tok.to_string())
}

#[derive(Default)]
struct HotkeyHookState {
    ctrl: bool,
    alt: bool,
    shift: bool,
    win: bool,
    captured: Option<String>,
    cancelled: bool,
    thread_id: u32,
}

static RECORD_ACTIVE: AtomicBool = AtomicBool::new(false);
static RECORD_THREAD_ID: AtomicU32 = AtomicU32::new(0);
static HOOK_STATE: OnceLock<Mutex<HotkeyHookState>> = OnceLock::new();

fn hook_state() -> &'static Mutex<HotkeyHookState> {
    HOOK_STATE.get_or_init(|| Mutex::new(HotkeyHookState::default()))
}

fn is_modifier_vk(vk: u32) -> bool {
    matches!(
        VIRTUAL_KEY(vk as u16),
        VK_CONTROL
            | VK_LCONTROL
            | VK_RCONTROL
            | VK_MENU
            | VK_LMENU
            | VK_RMENU
            | VK_SHIFT
            | VK_LSHIFT
            | VK_RSHIFT
            | VK_LWIN
            | VK_RWIN
    )
}

fn format_recorded_chord(ctrl: bool, alt: bool, shift: bool, win: bool, key: &str) -> String {
    let mut parts: Vec<&str> = Vec::with_capacity(5);
    if ctrl {
        parts.push("Ctrl");
    }
    if alt {
        parts.push("Alt");
    }
    if shift {
        parts.push("Shift");
    }
    if win {
        parts.push("Win");
    }
    parts.push(key);
    parts.join("+")
}

unsafe extern "system" fn hotkey_record_ll_proc(
    n_code: i32,
    w_param: WPARAM,
    l_param: LPARAM,
) -> LRESULT {
    if n_code >= 0 && RECORD_ACTIVE.load(Ordering::SeqCst) {
        // Only intercept while Muse_Helm itself is the foreground window so other apps are never blocked.
        let fg = GetForegroundWindow();
        let mut fg_pid = 0u32;
        if !fg.0.is_null() {
            GetWindowThreadProcessId(fg, Some(&mut fg_pid));
        }
        if fg_pid != std::process::id() {
            return CallNextHookEx(HHOOK::default(), n_code, w_param, l_param);
        }

        let kb = &*(l_param.0 as *const KBDLLHOOKSTRUCT);
        let msg = w_param.0 as u32;
        let is_down = msg == WM_KEYDOWN || msg == WM_SYSKEYDOWN;
        let is_up = msg == WM_KEYUP || msg == WM_SYSKEYUP;

        if is_down || is_up {
            let vk = kb.vkCode;
            if let Ok(mut st) = hook_state().lock() {
                if st.captured.is_some() || st.cancelled {
                    return LRESULT(1);
                }
                match VIRTUAL_KEY(vk as u16) {
                    VK_CONTROL | VK_LCONTROL | VK_RCONTROL => {
                        st.ctrl = is_down;
                        return LRESULT(1);
                    }
                    VK_MENU | VK_LMENU | VK_RMENU => {
                        st.alt = is_down;
                        return LRESULT(1);
                    }
                    VK_SHIFT | VK_LSHIFT | VK_RSHIFT => {
                        st.shift = is_down;
                        return LRESULT(1);
                    }
                    VK_LWIN | VK_RWIN => {
                        st.win = is_down;
                        return LRESULT(1);
                    }
                    _ => {}
                }

                if is_down && !is_modifier_vk(vk) {
                    // Bare Escape cancels recording cleanly without triggering dialog close.
                    if VIRTUAL_KEY(vk as u16) == VK_ESCAPE
                        && !st.ctrl
                        && !st.alt
                        && !st.shift
                        && !st.win
                    {
                        st.cancelled = true;
                        let tid = st.thread_id;
                        drop(st);
                        if tid != 0 {
                            let _ = PostThreadMessageW(tid, WM_QUIT, WPARAM(0), LPARAM(0));
                        }
                        return LRESULT(1);
                    }
                    if let Some(tok) = vk_to_hotkey_token(vk) {
                        st.captured = Some(format_recorded_chord(
                            st.ctrl, st.alt, st.shift, st.win, &tok,
                        ));
                        let tid = st.thread_id;
                        drop(st);
                        if tid != 0 {
                            let _ = PostThreadMessageW(tid, WM_QUIT, WPARAM(0), LPARAM(0));
                        }
                        return LRESULT(1);
                    }
                }
                // Swallow all keyup events during active recording so OS/apps never see orphan keyups.
                return LRESULT(1);
            }
        }
    }
    CallNextHookEx(HHOOK::default(), n_code, w_param, l_param)
}

pub fn cancel_hotkey_recording() {
    RECORD_ACTIVE.store(false, Ordering::SeqCst);
    if let Ok(mut st) = hook_state().lock() {
        st.cancelled = true;
    }
    let tid = RECORD_THREAD_ID.load(Ordering::SeqCst);
    if tid != 0 {
        unsafe {
            let _ = PostThreadMessageW(tid, WM_QUIT, WPARAM(0), LPARAM(0));
        }
    }
}

/// Installs a temporary Win32 WH_KEYBOARD_LL hook to capture a single hotkey chord (including
/// global/system hotkeys like F1, Win+Shift+S, Alt+Tab, Ctrl+S) while swallowing it so neither
/// Windows nor third-party apps (e.g. Snipaste) trigger during recording.
pub fn record_hotkey_once() -> Result<Option<String>, String> {
    cancel_hotkey_recording();
    // Wait briefly if a previous hook thread is still exiting
    for _ in 0..20 {
        if RECORD_THREAD_ID.load(Ordering::SeqCst) == 0 {
            break;
        }
        thread::sleep(Duration::from_millis(10));
    }

    let handle = thread::spawn(|| -> Result<Option<String>, String> {
        unsafe {
            let tid = GetCurrentThreadId();
            {
                let mut st = hook_state().lock().unwrap();
                *st = HotkeyHookState {
                    ctrl: (GetAsyncKeyState(VK_CONTROL.0 as i32) as u16 & 0x8000) != 0,
                    alt: (GetAsyncKeyState(VK_MENU.0 as i32) as u16 & 0x8000) != 0,
                    shift: (GetAsyncKeyState(VK_SHIFT.0 as i32) as u16 & 0x8000) != 0,
                    win: ((GetAsyncKeyState(VK_LWIN.0 as i32) as u16 & 0x8000) != 0)
                        || ((GetAsyncKeyState(VK_RWIN.0 as i32) as u16 & 0x8000) != 0),
                    captured: None,
                    cancelled: false,
                    thread_id: tid,
                };
            }
            RECORD_THREAD_ID.store(tid, Ordering::SeqCst);
            RECORD_ACTIVE.store(true, Ordering::SeqCst);

            let hook = SetWindowsHookExW(
                WH_KEYBOARD_LL,
                Some(hotkey_record_ll_proc),
                HINSTANCE::default(),
                0,
            )
            .map_err(|e| format!("安装快捷键录制钩子失败: {e}"))?;

            // Safety auto-timeout after 15 seconds so the hook can never stay active indefinitely.
            let timer_id = SetTimer(HWND::default(), 0, 15_000, None);

            let mut msg = MSG::default();
            while GetMessageW(&mut msg, HWND::default(), 0, 0).as_bool() {
                if msg.message == WM_TIMER {
                    break;
                }
            }

            RECORD_ACTIVE.store(false, Ordering::SeqCst);
            if timer_id != 0 {
                let _ = KillTimer(HWND::default(), timer_id);
            }
            let _ = UnhookWindowsHookEx(hook);
            RECORD_THREAD_ID.store(0, Ordering::SeqCst);

            let result = hook_state().lock().unwrap().captured.take();
            Ok(result)
        }
    });

    handle
        .join()
        .map_err(|_| "快捷键录制线程异常退出".to_string())?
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

fn force_foreground(hwnd: HWND) -> bool {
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
        let target_tid = GetWindowThreadProcessId(hwnd, None);
        let attached_fg =
            fg_tid != 0 && fg_tid != cur_tid && AttachThreadInput(cur_tid, fg_tid, true).as_bool();
        let attached_target = target_tid != 0
            && target_tid != cur_tid
            && target_tid != fg_tid
            && AttachThreadInput(cur_tid, target_tid, true).as_bool();

        let _ = BringWindowToTop(hwnd);
        let _ = SetForegroundWindow(hwnd);

        // Fallback when host runs in tray/background and Windows enforces foreground lock:
        // AllowSetForegroundWindow + non-activating extended ALT keyup unlocks foreground handoff.
        if GetForegroundWindow() != hwnd {
            let _ = AllowSetForegroundWindow(ASFW_ANY);
            send_inputs(&[INPUT {
                r#type: INPUT_KEYBOARD,
                Anonymous: INPUT_0 {
                    ki: KEYBDINPUT {
                        wVk: VK_MENU,
                        wScan: 0,
                        dwFlags: KEYEVENTF_EXTENDEDKEY | KEYEVENTF_KEYUP,
                        time: 0,
                        dwExtraInfo: 0,
                    },
                },
            }]);
            let _ = BringWindowToTop(hwnd);
            let _ = SetForegroundWindow(hwnd);
        }

        if attached_target {
            let _ = AttachThreadInput(cur_tid, target_tid, false);
        }
        if attached_fg {
            let _ = AttachThreadInput(cur_tid, fg_tid, false);
        }

        let new_fg = GetForegroundWindow();
        let new_root = if new_fg.0.is_null() {
            HWND::default()
        } else {
            GetAncestor(new_fg, GA_ROOT)
        };
        new_fg == hwnd || new_root == hwnd
    }
}

fn is_pid_blocked_by_uipi(pid: u32) -> bool {
    if pid == 0 || is_self_elevated() {
        return false;
    }
    unsafe {
        match OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, false, pid) {
            Ok(handle) => {
                let blocked = process_integrity_rid(handle)
                    .map(|rid| rid >= SECURITY_MANDATORY_HIGH_RID as u32)
                    .unwrap_or(false);
                let _ = CloseHandle(handle);
                blocked
            }
            Err(_) => true,
        }
    }
}

/// Brings a specific top-level window handle to the foreground (falling back to process name
/// if the exact handle just closed), returning the refreshed ForegroundInfo on success.
pub fn focus_window_by_hwnd(
    hwnd_val: i64,
    fallback_process_name: &str,
) -> Result<ForegroundInfo, String> {
    let mut target_hwnd: Option<HWND> = if hwnd_val != 0 {
        let candidate = HWND(hwnd_val as isize as *mut core::ffi::c_void);
        if unsafe { IsWindow(candidate).as_bool() } {
            Some(candidate)
        } else {
            None
        }
    } else {
        None
    };

    if target_hwnd.is_none() && !fallback_process_name.trim().is_empty() {
        let want = fallback_process_name.trim().to_lowercase();
        let mut ctx = EnumSearch {
            target_lower: want,
            found: None,
        };
        unsafe {
            let _ = EnumWindows(
                Some(enum_windows_proc),
                LPARAM(&mut ctx as *mut EnumSearch as isize),
            );
        }
        target_hwnd = ctx.found;
    }

    let Some(hwnd) = target_hwnd else {
        return Err("目标窗口已关闭或不可用".to_string());
    };

    let mut target_pid = 0u32;
    unsafe {
        GetWindowThreadProcessId(hwnd, Some(&mut target_pid));
    }
    let target_proc = process_name_by_pid(target_pid)
        .unwrap_or_else(|| fallback_process_name.trim().to_string());

    let fg_before = query_foreground_info();
    let focused = force_foreground(hwnd);
    if !focused {
        if is_pid_blocked_by_uipi(target_pid) {
            let label = if target_proc.is_empty() {
                "管理员窗口".to_string()
            } else {
                target_proc
            };
            return Err(format!("UIPI_BLOCKED:{label}"));
        }
        if fg_before.blocked_by_uipi {
            let label = if fg_before.process_name.is_empty() {
                "管理员窗口".to_string()
            } else {
                fg_before.process_name
            };
            return Err(format!("UIPI_BLOCKED:{label}"));
        }
    }

    Ok(query_foreground_info())
}

/// Walks up the process parent chain from an `msedgewebview2.exe` child PID to its host app `(pid, exe_name)`.
pub fn resolve_webview2_host(pid: u32) -> Option<(u32, String)> {
    if pid == 0 {
        return None;
    }
    let sys = System::new_with_specifics(
        RefreshKind::nothing().with_processes(ProcessRefreshKind::nothing()),
    );
    let mut cur = Pid::from_u32(pid);
    for _ in 0..8 {
        let proc = sys.process(cur)?;
        let name = proc.name().to_string_lossy().to_string();
        if !name.to_lowercase().contains("msedgewebview2") {
            return Some((cur.as_u32(), name));
        }
        cur = proc.parent()?;
    }
    None
}

fn window_class_name(hwnd: HWND) -> String {
    let mut buf = [0u16; 256];
    let len = unsafe { GetClassNameW(hwnd, &mut buf) };
    if len > 0 {
        String::from_utf16_lossy(&buf[..len as usize])
    } else {
        String::new()
    }
}

struct ChildRenderSearch {
    render_host: Option<HWND>,
    widget_win_1: Option<HWND>,
}

unsafe extern "system" fn enum_render_child_proc(hwnd: HWND, lparam: LPARAM) -> BOOL {
    let ctx = &mut *(lparam.0 as *mut ChildRenderSearch);
    let cls = window_class_name(hwnd);
    if cls == "Chrome_RenderWidgetHostHWND" {
        ctx.render_host = Some(hwnd);
        return BOOL(0);
    }
    if cls == "Chrome_WidgetWin_1" && ctx.widget_win_1.is_none() {
        ctx.widget_win_1 = Some(hwnd);
    }
    BOOL(1)
}

/// Finds the inner Chromium/WebView2 render child HWND (`Chrome_RenderWidgetHostHWND` preferred,
/// falling back to `Chrome_WidgetWin_1`) so background messages reach the embedded web content.
fn find_chromium_render_child(parent: HWND) -> Option<HWND> {
    let mut ctx = ChildRenderSearch {
        render_host: None,
        widget_win_1: None,
    };
    unsafe {
        let _ = EnumChildWindows(
            parent,
            Some(enum_render_child_proc),
            LPARAM(&mut ctx as *mut ChildRenderSearch as isize),
        );
    }
    ctx.render_host.or(ctx.widget_win_1)
}

fn make_mousewheel_wparam(delta: i16) -> WPARAM {
    WPARAM((delta as u16 as usize) << 16)
}

fn make_mousewheel_lparam(screen_x: i32, screen_y: i32) -> LPARAM {
    let x_bits = (screen_x.clamp(i16::MIN as i32, i16::MAX as i32) as i16) as u16 as u32;
    let y_bits = (screen_y.clamp(i16::MIN as i32, i16::MAX as i32) as i16) as u16 as u32;
    LPARAM(((y_bits << 16) | x_bits) as usize as isize)
}

fn make_key_lparam(scan_code: u32, extended: bool, key_up: bool) -> LPARAM {
    let mut lp: u32 = 1 | ((scan_code & 0xFF) << 16);
    if extended {
        lp |= 1 << 24;
    }
    if key_up {
        lp |= (1 << 30) | (1 << 31);
    }
    LPARAM(lp as usize as isize)
}

struct MediaWindowSearch {
    is_webview2: bool,
    proc_hint: String,
    title_hint: String,
    preferred_pid: Option<u32>,
    best_score: i32,
    found: Option<(HWND, String)>,
}

unsafe extern "system" fn enum_media_window_proc(hwnd: HWND, lparam: LPARAM) -> BOOL {
    let ctx = &mut *(lparam.0 as *mut MediaWindowSearch);
    if !IsWindowVisible(hwnd).as_bool() {
        return BOOL(1);
    }

    let mut pid = 0u32;
    GetWindowThreadProcessId(hwnd, Some(&mut pid));
    let proc_name = process_name_by_pid(pid).unwrap_or_default();
    let proc_low = proc_name.to_lowercase();
    if matches!(
        proc_low.as_str(),
        "muse_helm.exe"
            | "explorer.exe"
            | "searchhost.exe"
            | "textinputhost.exe"
            | "shellexperiencehost.exe"
            | "startmenuexperiencehost.exe"
            | "applicationframehost.exe"
    ) {
        return BOOL(1);
    }
    if ctx.is_webview2
        && matches!(proc_low.as_str(), "msedge.exe" | "chrome.exe" | "firefox.exe")
    {
        return BOOL(1);
    }

    let mut title_buf = [0u16; 256];
    let title_len = GetWindowTextW(hwnd, &mut title_buf);
    let title = if title_len > 0 {
        String::from_utf16_lossy(&title_buf[..title_len as usize])
            .trim()
            .to_string()
    } else {
        String::new()
    };
    let title_low = title.to_lowercase();
    let proc_stem = proc_low.strip_suffix(".exe").unwrap_or(&proc_low);

    let mut score = 0i32;
    if ctx.is_webview2 {
        let has_webview_child = find_chromium_render_child(hwnd).is_some();
        if !has_webview_child {
            return BOOL(1);
        }
        let mut matched = false;
        if ctx.preferred_pid == Some(pid) {
            score += 1000;
            matched = true;
        }
        if !ctx.title_hint.is_empty() {
            if title_low == ctx.title_hint || proc_stem == ctx.title_hint {
                score += 400;
                matched = true;
            } else if title_low.contains(&ctx.title_hint) || proc_low.contains(&ctx.title_hint) {
                score += 150;
                matched = true;
            }
        }
        if !matched {
            return BOOL(1);
        }
        score += 500;
    } else {
        let mut matched = false;
        if ctx.preferred_pid == Some(pid) {
            score += 800;
            matched = true;
        }
        if !ctx.proc_hint.is_empty() && proc_low.contains(&ctx.proc_hint) {
            score += 600;
            matched = true;
        }
        if !ctx.title_hint.is_empty()
            && !title_low.is_empty()
            && (title_low.contains(&ctx.title_hint) || proc_low.contains(&ctx.title_hint))
        {
            score += 200;
            matched = true;
        }
        if !matched {
            return BOOL(1);
        }
    }

    if !title.is_empty() {
        score += 80;
    }
    if !IsIconic(hwnd).as_bool() {
        score += 50;
    }
    let mut rect = RECT::default();
    if GetWindowRect(hwnd, &mut rect).is_ok()
        && (rect.right - rect.left) > 200
        && (rect.bottom - rect.top) > 150
    {
        score += 20;
    }

    if score > ctx.best_score {
        ctx.best_score = score;
        let label = if !title.is_empty() {
            title
        } else {
            proc_name
                .strip_suffix(".exe")
                .or_else(|| proc_name.strip_suffix(".EXE"))
                .unwrap_or(&proc_name)
                .to_string()
        };
        ctx.found = Some((hwnd, label));
    }
    BOOL(1)
}

fn find_media_target_window(
    raw_app_id: &str,
    title_hint: &str,
    audio_pid: Option<u32>,
) -> Option<(HWND, String)> {
    let raw_low = raw_app_id.to_lowercase();
    let is_webview2 = raw_low.contains("msedgewebview2");
    let proc_hint = if raw_low.contains("douyin") {
        "douyin.exe".to_string()
    } else if raw_low.contains("potplayer") {
        "potplayer".to_string()
    } else if raw_low.contains("vlc") {
        "vlc.exe".to_string()
    } else if raw_low.contains("bilibili") {
        "bilibili".to_string()
    } else if is_webview2 {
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

    let preferred_pid = if is_webview2 {
        audio_pid.and_then(resolve_webview2_host).map(|(p, _)| p)
    } else {
        audio_pid
    };

    let mut ctx = MediaWindowSearch {
        is_webview2,
        proc_hint,
        title_hint: title_match,
        preferred_pid,
        best_score: 0,
        found: None,
    };
    unsafe {
        let _ = EnumWindows(
            Some(enum_media_window_proc),
            LPARAM(&mut ctx as *mut MediaWindowSearch as isize),
        );
    }
    ctx.found
}

fn post_background_wheel(
    hwnd: HWND,
    screen_x: i32,
    screen_y: i32,
    delta: i16,
) -> Result<(), String> {
    let wparam = make_mousewheel_wparam(delta);
    let lparam = make_mousewheel_lparam(screen_x, screen_y);
    unsafe {
        PostMessageW(hwnd, WM_MOUSEWHEEL, wparam, lparam)
            .map_err(|e| format!("后台发送滚轮切集消息失败: {e}"))
    }
}

fn post_background_key(hwnd: HWND, vk: VIRTUAL_KEY, extended: bool) -> Result<(), String> {
    unsafe {
        let scan = MapVirtualKeyW(vk.0 as u32, MAPVK_VK_TO_VSC);
        let lp_down = make_key_lparam(scan, extended, false);
        let lp_up = make_key_lparam(scan, extended, true);
        PostMessageW(hwnd, WM_KEYDOWN, WPARAM(vk.0 as usize), lp_down)
            .map_err(|e| format!("后台发送按键按下消息失败: {e}"))?;
        PostMessageW(hwnd, WM_KEYUP, WPARAM(vk.0 as usize), lp_up)
            .map_err(|e| format!("后台发送按键抬起消息失败: {e}"))?;
    }
    Ok(())
}

fn post_background_appcommand(hwnd: HWND, app_cmd: u32) -> Result<(), String> {
    let lparam = LPARAM(((app_cmd as usize) << 16) as isize);
    unsafe {
        PostMessageW(hwnd, WM_APPCOMMAND, WPARAM(hwnd.0 as usize), lparam)
            .map_err(|e| format!("后台发送媒体控制消息失败: {e}"))
    }
}

/// Samples interior points (starting from center) to find a screen coordinate belonging to
/// `top_hwnd` that is not occluded by another window. Chromium's `ui::RerouteMouseWheel` checks
/// `WindowFromPoint(lParam)` and forwards wheel events to any covering window if occluded.
fn find_unoccluded_point(top_hwnd: HWND, rect: &RECT) -> Option<(i32, i32)> {
    let w = rect.right - rect.left;
    let h = rect.bottom - rect.top;
    if w <= 20 || h <= 20 {
        return None;
    }
    const X_RATIOS: [f64; 7] = [0.50, 0.35, 0.65, 0.22, 0.78, 0.12, 0.88];
    const Y_RATIOS: [f64; 7] = [0.50, 0.38, 0.62, 0.25, 0.75, 0.16, 0.86];
    for &yr in &Y_RATIOS {
        let py = rect.top + (h as f64 * yr) as i32;
        for &xr in &X_RATIOS {
            let px = rect.left + (w as f64 * xr) as i32;
            let hit = unsafe { WindowFromPoint(POINT { x: px, y: py }) };
            if !hit.0.is_null() {
                let root = unsafe { GetAncestor(hit, GA_ROOT) };
                if root == top_hwnd || hit == top_hwnd {
                    return Some((px, py));
                }
            }
        }
    }
    None
}

/// Zero-focus background previous/next controller for desktop players whose Windows SMTC reports
/// `IsNextEnabled=false` (e.g. WebView2 short-drama players like `短剧播放器.exe`, `douyin.exe`,
/// `PotPlayer`, `VLC`). Never calls `SetForegroundWindow`, never steals focus, and never moves the mouse.
pub fn send_media_skip_to_window(
    raw_app_id: &str,
    title_hint: &str,
    audio_pid: Option<u32>,
    is_next: bool,
) -> Result<(), String> {
    let Some((top_hwnd, app_label)) = find_media_target_window(raw_app_id, title_hint, audio_pid)
    else {
        return Err("未找到目标播放器窗口，无法后台切集".to_string());
    };

    if unsafe { IsIconic(top_hwnd).as_bool() } {
        return Err(format!("{app_label} 窗口已最小化，无法后台切集"));
    }

    let raw_low = raw_app_id.to_lowercase();
    if raw_low.contains("msedgewebview2") || raw_low.contains("douyin") {
        let target_hwnd = find_chromium_render_child(top_hwnd).unwrap_or(top_hwnd);
        let mut rect = RECT::default();
        let got_rect = unsafe { GetWindowRect(target_hwnd, &mut rect).is_ok() }
            && rect.right > rect.left
            && rect.bottom > rect.top;
        if !got_rect {
            let fallback_ok = unsafe { GetWindowRect(top_hwnd, &mut rect).is_ok() }
                && rect.right > rect.left
                && rect.bottom > rect.top;
            if !fallback_ok {
                return Err(format!("{app_label} 窗口区域无效，无法后台切集"));
            }
        }
        let Some((cx, cy)) = find_unoccluded_point(top_hwnd, &rect) else {
            return Err(format!(
                "{app_label} 窗口被完全遮挡，请露出一部分窗口或放到副屏以支持免切窗切集"
            ));
        };
        let delta = if is_next { -120 } else { 120 };
        post_background_wheel(target_hwnd, cx, cy, delta)
    } else if raw_low.contains("potplayer") || raw_low.contains("vlc") {
        let vk = if is_next { VK_NEXT } else { VK_PRIOR };
        post_background_key(top_hwnd, vk, true)
    } else {
        let cmd = if is_next {
            APPCOMMAND_MEDIA_NEXTTRACK
        } else {
            APPCOMMAND_MEDIA_PREVIOUSTRACK
        };
        post_background_appcommand(top_hwnd, cmd)
    }
}

/// Zero-focus background play/pause fallback for native Win32 players (PotPlayer / VLC) when SMTC is unavailable.
pub fn send_media_play_pause_to_window(
    raw_app_id: &str,
    title_hint: &str,
    audio_pid: Option<u32>,
) -> Result<(), String> {
    let Some((top_hwnd, app_label)) = find_media_target_window(raw_app_id, title_hint, audio_pid)
    else {
        return Err("未找到目标播放器窗口".to_string());
    };
    if unsafe { IsIconic(top_hwnd).as_bool() } {
        return Err(format!("{app_label} 窗口已最小化，无法后台播停"));
    }
    post_background_appcommand(top_hwnd, APPCOMMAND_MEDIA_PLAY_PAUSE)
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
            let _ = force_foreground(hwnd);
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
        assert_eq!(parse_single_vk("ArrowUp"), Some(VK_UP));
        assert_eq!(parse_single_vk("PrintScreen"), Some(VK_SNAPSHOT));
        assert_eq!(parse_single_vk("UnknownKey"), None);
    }

    #[test]
    fn recorded_hotkey_tokens_roundtrip() {
        let samples = [
            VK_F1.0 as u32,
            VK_F12.0 as u32,
            b'S' as u32,
            VK_TAB.0 as u32,
            VK_SNAPSHOT.0 as u32,
            VK_OEM_MINUS.0 as u32,
        ];
        for vk in samples {
            let tok = vk_to_hotkey_token(vk).expect("token");
            assert_eq!(parse_single_vk(&tok), Some(VIRTUAL_KEY(vk as u16)));
        }
        assert_eq!(
            format_recorded_chord(true, false, true, true, "S"),
            "Ctrl+Shift+Win+S"
        );
    }

    #[test]
    fn packs_background_mousewheel_and_key_params_for_multi_monitor() {
        let wp_next = make_mousewheel_wparam(-120);
        let wp_prev = make_mousewheel_wparam(120);
        assert_eq!(((wp_next.0 >> 16) & 0xFFFF) as u16 as i16, -120);
        assert_eq!(((wp_prev.0 >> 16) & 0xFFFF) as u16 as i16, 120);

        // Verify negative X coordinates on left secondary monitors round-trip via Win32 signed 16-bit layout.
        let lp = make_mousewheel_lparam(-2048, 1104);
        let raw = lp.0 as usize as u32;
        assert_eq!((raw & 0xFFFF) as u16 as i16, -2048);
        assert_eq!(((raw >> 16) & 0xFFFF) as u16 as i16, 1104);

        let key_down = make_key_lparam(0x50, true, false).0 as usize as u32;
        let key_up = make_key_lparam(0x50, true, true).0 as usize as u32;
        assert_eq!(key_down & 0xFFFF, 1);
        assert_eq!((key_down >> 16) & 0xFF, 0x50);
        assert_ne!(key_down & (1 << 24), 0);
        assert_eq!(key_down & (1 << 31), 0);
        assert_ne!(key_up & (1 << 30), 0);
        assert_ne!(key_up & (1 << 31), 0);
    }

    #[test]
    fn filters_shell_noise_while_keeping_user_and_muse_helm_windows() {
        assert!(is_shell_noise_window("TextInputHost.exe", "Microsoft Text Input Application"));
        assert!(is_shell_noise_window("explorer.exe", "Program Manager"));
        assert!(is_shell_noise_window("SearchHost.exe", "Search"));
        assert!(!is_shell_noise_window("Muse_Helm.exe", "Muse Helm"));
        assert!(!is_shell_noise_window("Code.exe", "Muse_Helm - Visual Studio Code"));
        assert!(!is_shell_noise_window("explorer.exe", "下载"));
        assert!(focus_window_by_hwnd(0, "").is_err());
    }
}
