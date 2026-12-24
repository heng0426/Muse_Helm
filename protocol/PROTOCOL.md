# Muse_Helm Communication Protocol (v2)

## Transport

- **HTTP + WebSocket Server (PC)**: `0.0.0.0:28910` (configurable)
- **Remote Direct / Tunnel (Optional)**: Prefers private Tailscale P2P direct links (`100.64.0.0/10` or `.ts.net`, e.g., `http://100.116.7.63:28910` / `ws://...`, auto-normalized from bare IP) and also supports HTTPS/WSS reverse proxies (`https://<domain>` / `wss://<domain>`). Android automatically prioritizes Tailscale/Remote on cellular networks, probes LAN quietly on Wi-Fi transitions, and retries the sticky remote endpoint before rolling back to LAN.
- **UDP LAN Discovery (PC)**: `0.0.0.0:28911` (responds to `MUSE_HELM_DISCOVER_V1` with `serverId`, `name`, `port`, `ips`, `tailscaleIp`, `remoteUrl`)
- **mDNS Service**: `_musehelm._tcp.local.` (TXT: `v=2`, `port=28910`, `name=<hostname>`)
- **USB Tunnel**: `adb reverse tcp:28910 tcp:28910` → Android connects directly to `127.0.0.1:28910`

## HTTP Endpoints

| Method | Path | Auth | Purpose |
| :--- | :--- | :--- | :--- |
| `GET` | `/` | Public | Lightweight companion Web Console (`web-lite`) |
| `GET` | `/api/info` | Public | Server metadata (`serverId`, LAN/Tailscale IPs, `protocolVersion: 2`, capability list) |
| `GET` | `/api/auth/verify` | Bearer / Query / Cookie | Verify persistent `deviceToken` validity |
| `POST` | `/api/pair/exchange` | One-time 6-char code (blocked on proxied remote by default) | Exchange QR/pairing code for persistent `deviceToken` + full server network profile (`serverId`, `lanIps`, `tailscaleIp`, `remoteUrl`) |
| `POST` | `/api/pair/request` | Direct LAN / USB only (remote/proxied rejected `403`) | Request zero-code pairing confirmation on PC (pops confirmation dialog with 4-digit visual `verifyCode`, 60s TTL, 15s rejection cooldown) |
| `GET` | `/api/pair/request/{id}` | `X-Muse-Poll-Secret` | Long-poll pairing confirmation result (`pending` / one-time `approved` credentials / `rejected` / `cancelled` / `expired`) |
| `DELETE` | `/api/pair/request/{id}` | `X-Muse-Poll-Secret` | Cancel an in-flight LAN/USB pairing confirmation request and dismiss the PC dialog |
| `POST` | `/api/notify` | Direct Loopback `127.0.0.1` (non-proxied), or Bearer token if LAN enabled | Push wake/vibrate alert to connected consoles |
| `GET` | `/api/android/update` | Device Token | Query LAN/Remote OTA Android update manifest |
| `GET` | `/api/android/apk` | Device Token | Stream verified APK for OTA update |
| `GET` | `/api/clipboard/history` | Device Token | Fetch clipboard sync configuration, peer routing roster, and history visible to caller |
| `POST` | `/api/clipboard/text` | Device Token | Push text clipboard item over HTTP (delivered only over open push → accept routes) |
| `POST` | `/api/clipboard/blob` | Device Token | Upload image (`image/png`) or large text (`text/plain`) clipboard payload over HTTP |
| `GET` | `/api/clipboard/blob/{id}` | Device Token | Download raw image/text blob (strictly authorized to source or delivered recipients) |
| `GET` | `/api/files/state` | Device Token | Fetch file transfer configuration and recent items metadata (scoped per device) |
| `GET` | `/api/files/item/{id}` | Device Token | Stream a PC-to-phone file with HTTP `Range` (`206 Partial Content`), `Accept-Ranges: bytes`, and `ETag` |
| `GET` | `/api/files/item/{id}/thumb` | Device Token | Lazy-generated ≤256px PNG thumbnail for image file offers |
| `POST` | `/api/files/item/{id}/ack` | Device Token | Report per-device transfer outcome (`completed` / `rejected` / `failed`) |
| `POST` | `/api/files/upload` | Device Token | Uncapped streaming upload (phone → PC) to `<Downloads>\Muse_Helm\` with streaming SHA-256 verification |

## Console WebSocket (`WS /ws/console`)

Authentication accepts `Authorization: Bearer <deviceToken>` (preferred so tokens never enter proxy URL access logs), with `?token=<deviceToken>` and `Cookie: muse_helm_token=<deviceToken>` retained for browser `web-lite`. Unauthorized (`401`) responses include `X-Muse-Server-Id: <serverId>` so multi-PC clients never mistake a cross-PC endpoint mismatch for target token revocation.

Connections are tracked per device (`deviceKey = clientKey`), so layout snapshots, layout edits, and foreground auto-switching are routed strictly per phone without cross-device interference.

### Client → Server (`type`)

- `ping` `{ clientTs }`
- `hello` `{ deviceName, platform, clientKey?, transport?, capabilities, screen?: { widthDp, heightDp, aspectRatio, orientation } }`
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
- `clipboard.push_text` `{ text: string, apply?: boolean }`
- `clipboard.apply` `{ id: string }`
- `clipboard.delete` `{ id: string }`
- `clipboard.clear` `{}`
- `clipboard.set_config` `{ enabled?: boolean, autoPushPc?: boolean, autoApplyRemote?: boolean, syncImages?: boolean, maxImageMb?: number, maxHistory?: number }`
- `clipboard.set_route` `{ peerKey: string, pushTo?: boolean, acceptFrom?: boolean }` (updates caller's own push/accept permissions; channel `A → B` is open only when `A.pushTo(B) && B.acceptFrom(A)`)
- `files.set_config` `{ enabled?: boolean, autoOfferClipboardFiles?: boolean, autoReceiveMaxMb?: number }`
- `files.delete` `{ id: string }`
- `files.clear` `{}`
- **Binary Frames**:
  - `[0x01][sessionId: u32 LE][PCM 16kHz 16-bit LE mono]` — real-time voice audio stream
  - `[0x02][dx: i16 LE][dy: i16 LE]` — 5-byte low-latency mouse delta (120Hz)
  - `[0x03][wheelDelta: i16 LE]` — 3-byte high-resolution smooth mouse scroll

### Server → Client (`type`)

- `pong` `{ clientTs, serverTs }`
- `state.snapshot` `{ serverId, serverName, deviceKey, hasDeviceLayout, layoutRevision, pages, macroGroups, activePageId, autoSwitchPages, availableDeviceLayouts, lanIps, tailscaleIp, volume, media, voice, hud, clipboard, fileTransfer, androidUpdate }`
- `network.hint` `{ serverId, serverName, port, lanIps, tailscaleIp, remoteUrl, usbReady }`
- `layout.updated` `{ serverId, deviceKey, hasDeviceLayout, layoutRevision, pages, macroGroups, activePageId, autoSwitchPages, availableDeviceLayouts, reason, followPreviewPageId? }`
- `windows.list` `{ windows: SwitchableWindow[] }`
- `volume.updated` `{ volume }`
- `media.updated` `{ media }`
- `hud.stats` `{ hud }`
- `clipboard.item` `{ entry: ClipboardEntry, apply: boolean }`
- `clipboard.state` `{ config: ClipboardConfig, entries: ClipboardEntry[], peers: ClipboardPeerInfo[] }`
- `files.offer` `{ batchId, mode: "copy_offer"|"drag_push", items: FileTransferItem[], batchSizeBytes }`
- `files.state` `{ config: FileTransferConfig, items: FileTransferItem[], sendToInstalled: boolean, effectiveDownloadDir: string }`
- `voice.status` `{ sessionId, state: "listening"|"recognizing"|"cancelled"|"error", message? }`
- `voice.result` `{ sessionId, rawText, finalText, injected, draftMode, elapsedMs }`
- `input.blocked_uipi` `{ foregroundApp, message }`
- `notify.push` `{ id, title, body, level, vibrate, wakeScreen, timestamp }`
- `error` `{ code, message }`

## Browser Extension WebSocket (`WS /ws/extension`, Loopback Only)

- **Extension → PC**: `ext.hello` `{ browserName, version }`, `ext.tabs_update` `{ browserName, tabs: [...] }`
- **PC → Extension**: `ext.media_control` `{ tabId, action: "play_pause"|"play"|"pause"|"next"|"prev"|"seek_to"|"seek_by", value?: number }`
