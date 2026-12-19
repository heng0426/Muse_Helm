# Muse_Helm Communication Protocol (v2)

## Transport

- **HTTP + WebSocket Server (PC)**: `0.0.0.0:28910` (configurable)
- **UDP LAN Discovery (PC)**: `0.0.0.0:28911` (responds to `MUSE_HELM_DISCOVER_V1`)
- **mDNS Service**: `_musehelm._tcp.local.` (TXT: `v=2`, `port=28910`, `name=<hostname>`)
- **USB Tunnel**: `adb reverse tcp:28910 tcp:28910` → Android connects directly to `127.0.0.1:28910`

## HTTP Endpoints

| Method | Path | Auth | Purpose |
| :--- | :--- | :--- | :--- |
| `GET` | `/` | Public | Lightweight companion Web Console (`web-lite`) |
| `GET` | `/api/info` | Public | Server metadata (`serverId`, LAN/Tailscale IPs, `protocolVersion: 2`, capability list) |
| `GET` | `/api/auth/verify` | Token / Cookie | Verify persistent `deviceToken` validity |
| `POST` | `/api/pair/exchange` | One-time 6-char code | Exchange QR/pairing code for persistent `deviceToken` (with stable `clientKey`) |
| `POST` | `/api/notify` | Loopback `127.0.0.1` (or Bearer token if LAN enabled) | Push wake/vibrate alert to connected consoles |
| `GET` | `/api/android/update` | Device Token | Query LAN OTA Android update manifest |
| `GET` | `/api/android/apk` | Device Token | Stream verified APK for LAN OTA update |

## Console WebSocket (`WS /ws/console?token=<deviceToken>`)

Connections are tracked per device (`deviceKey = clientKey`), so layout snapshots, layout edits, and foreground auto-switching are routed strictly per phone without cross-device interference.

### Client → Server (`type`)

- `ping` `{ clientTs }`
- `hello` `{ deviceName, platform, clientKey?, capabilities, screen?: { widthDp, heightDp, aspectRatio, orientation } }`
- `state.request` `{}`
- `windows.list` `{}`
- `window.focus` `{ hwnd: number, processName?: string }`
- `page.select` `{ pageId: string, manual?: boolean }`
- `page.set_auto_switch` `{ enabled: boolean }`
- `layout.update_canvas` `{ baseRevision: number, pageId: string, orientation: "portrait"|"landscape", widgets: WidgetInstance[] }`
- `layout.update_pages` `{ baseRevision: number, pages: WorkspacePage[] }`
- `layout.push_bundle` `{ pages: WorkspacePage[], macroGroups: MacroGroup[], activePageId?: string, autoSwitchPages?: boolean, setAsDefaultTemplate?: boolean }`
- `layout.accept_server_default` `{}`
- `layout.clone_from_device` `{ sourceDeviceKey: string }` (`"__default__"` clones the PC's default template)
- `macro.run` `{ groupId: string, buttonId: string }` **or** `{ pageId: string, orientation: "portrait"|"landscape", widgetId: string }`
- `macro.reorder` `{ groupId: string, buttonIds: string[] }`
- `cursor.step` `{ direction: "left"|"right"|"up"|"down", count?: number, word?: boolean, select?: boolean }`
- `cursor.key` `{ key: "backspace"|"delete_word"|"enter"|"home"|"end"|"undo"|"redo"|"select_all"|"copy"|"paste"|"escape"|"tab" }`
- `mouse.move` `{ dx: number, dy: number }`
- `mouse.click` `{ button: "left"|"right"|"middle", action?: "click"|"double"|"down"|"up" }`
- `mouse.scroll` `{ dy: number }`
- `text.inject` `{ text: string, autoEnter?: boolean, source?: "ime"|"draft" }`
- `volume.set_master` `{ volume: number }`
- `volume.toggle_mute` `{}`
- `volume.set_app` `{ pid: number, volume?: number, muted?: boolean }`
- `media.select` `{ sourceId: string }`
- `media.control` `{ sourceId?: string, action: "play_pause"|"play"|"pause"|"next"|"prev"|"seek_to"|"seek_by", value?: number }`
- `voice.start` `{ sessionId: number, autoEnter: boolean, draftMode: boolean }`
- `voice.stop` `{ sessionId: number }`
- `voice.cancel` `{ sessionId: number }`
- **Binary Frames**:
  - `[0x01][sessionId: u32 LE][PCM 16kHz 16-bit LE mono]` — real-time voice audio stream
  - `[0x02][dx: i16 LE][dy: i16 LE]` — 5-byte low-latency mouse delta (120Hz)
  - `[0x03][wheelDelta: i16 LE]` — 3-byte high-resolution smooth mouse scroll

### Server → Client (`type`)

- `pong` `{ clientTs, serverTs }`
- `state.snapshot` `{ serverId, serverName, deviceKey, hasDeviceLayout, layoutRevision, pages, macroGroups, activePageId, autoSwitchPages, availableDeviceLayouts, volume, media, voice, hud, androidUpdate }`
- `layout.updated` `{ serverId, deviceKey, hasDeviceLayout, layoutRevision, pages, macroGroups, activePageId, autoSwitchPages, availableDeviceLayouts, reason, followPreviewPageId? }`
- `windows.list` `{ windows: SwitchableWindow[] }`
- `volume.updated` `{ volume }`
- `media.updated` `{ media }`
- `hud.stats` `{ hud }`
- `voice.status` `{ sessionId, state: "listening"|"recognizing"|"cancelled"|"error", message? }`
- `voice.result` `{ sessionId, rawText, finalText, injected, draftMode, elapsedMs }`
- `input.blocked_uipi` `{ foregroundApp, message }`
- `notify.push` `{ id, title, body, level, vibrate, wakeScreen, timestamp }`
- `error` `{ code, message }`

## Browser Extension WebSocket (`WS /ws/extension`, Loopback Only)

- **Extension → PC**: `ext.hello` `{ browserName, version }`, `ext.tabs_update` `{ browserName, tabs: [...] }`
- **PC → Extension**: `ext.media_control` `{ tabId, action: "play_pause"|"play"|"pause"|"next"|"prev"|"seek_to"|"seek_by", value?: number }`
