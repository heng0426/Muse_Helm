// Muse_Helm Protocol v2 — Shared Schema (Windows / Web-Lite / Browser Extension / Android mirror)

export const PROTOCOL_VERSION = 2;
export const DEFAULT_HTTP_PORT = 28910;
export const DEFAULT_DISCOVERY_UDP_PORT = 28911;
export const PORTRAIT_GRID_COLS = 4;
export const PORTRAIT_GRID_ROWS = 10;
export const LANDSCAPE_GRID_COLS = 12;
export const LANDSCAPE_GRID_ROWS = 6;
export const DEFAULT_TEMPLATE_DEVICE_KEY = "__default__";

export type DevicePlatform = "android" | "web";
export type CanvasOrientation = "portrait" | "landscape";

export interface ServerInfo {
  serverId: string;
  name: string;
  version: string;
  protocolVersion: number;
  port: number;
  ips: string[];
  tailscaleIp?: string | null;
  pairingRequired: boolean;
  capabilities: string[];
}

export interface PairExchangeRequest {
  code: string;
  deviceName: string;
  platform: DevicePlatform;
  clientKey?: string;
}

export interface PairExchangeResponse {
  deviceId: string;
  deviceToken: string;
  serverName: string;
  protocolVersion: number;
}

export interface PairedDevice {
  id: string;
  clientKey: string;
  name: string;
  modelName?: string;
  customName?: string | null;
  platform: DevicePlatform;
  pairedAt: string;
  lastSeenAt: string;
  online: boolean;
}

export interface DeviceScreenInfo {
  widthDp: number;
  heightDp: number;
  aspectRatio: number;
  orientation: CanvasOrientation;
}

// ---------------- Macro Groups & Custom Actions ----------------

export type MacroActionType =
  | "launch_app"
  | "hotkey"
  | "macro_sequence"
  | "inject_text"
  | "run_command"
  | "console_action";

export interface MacroStep {
  kind: "hotkey" | "text" | "delay";
  value: string; // e.g. "Ctrl+Shift+P" | "hello" | "120" (ms)
}

export interface CustomButton {
  id: string;
  label: string;
  subtitle?: string;
  icon: string; // lucide / semantic icon key
  color?: "primary" | "secondary" | "tertiary" | "danger" | "neutral";
  actionType: MacroActionType;
  target: string; // exe path, hotkey chord, text snippet, cli command, or console action id
  args?: string;
  autoEnter?: boolean;
  steps?: MacroStep[];
}

export interface MacroGroup {
  id: string;
  name: string;
  icon: string;
  buttons: CustomButton[];
}

// ---------------- Modular Pages & Multi-Device Layouts ----------------

export type WidgetType =
  | "macro_grid"
  | "single_macro"
  | "voice_pad"
  | "trackpad"
  | "cursor_bar"
  | "media_player"
  | "master_volume"
  | "app_mixer"
  | "window_switcher"
  | "system_hud"
  | "page_jump";

export interface WidgetInstance {
  id: string;
  type: WidgetType;
  x: number;
  y: number;
  w: number;
  h: number;
  config: Record<string, unknown>;
}

export interface PageCanvas {
  cols: number;
  rows: number;
  widgets: WidgetInstance[];
}

export interface WorkspacePage {
  id: string;
  name: string;
  icon: string;
  matchProcesses: string[];
  lockAutoLeave: boolean;
  immersive: boolean;
  portrait: PageCanvas;
  landscape: PageCanvas;
}

export interface DeviceLayoutTemplate {
  autoSwitchPages: boolean;
  activePageId: string;
  pages: WorkspacePage[];
}

export interface DeviceLayoutProfile {
  deviceKey: string;
  deviceName: string;
  screen?: DeviceScreenInfo | null;
  layoutRevision: number;
  autoSwitchPages: boolean;
  activePageId: string;
  pages: WorkspacePage[];
  updatedAt: string;
}

export interface DeviceLayoutSummary {
  deviceKey: string;
  deviceName: string;
  pageCount: number;
  updatedAt: string;
  online: boolean;
  screen?: DeviceScreenInfo | null;
}

export interface LocalPhoneLayoutBundle {
  schemaVersion: 2;
  deviceKey: string;
  deviceName: string;
  customized: boolean;
  lastSyncedServerId: string;
  lastSyncedServerName: string;
  layoutRevision: number;
  updatedAt: string;
  autoSwitchPages: boolean;
  activePageId: string;
  pages: WorkspacePage[];
  macroGroups: MacroGroup[];
}

// ---------------- Audio & Multi-Source Media ----------------

export interface AppAudioSession {
  id: string;
  pid: number;
  processName: string;
  displayName: string;
  volume: number; // 0.0..1.0
  muted: boolean;
  active: boolean;
}

export interface VolumeState {
  master: number; // 0.0..1.0
  muted: boolean;
  sessions: AppAudioSession[];
}

export type MediaSourceKind = "browser_tab" | "smtc" | "wasapi_only";

export interface MediaSource {
  id: string;
  kind: MediaSourceKind;
  appName: string;
  badge: string; // e.g. "抖音", "B站", "YouTube", "网易云"
  title: string;
  artist?: string;
  status: "playing" | "paused" | "stopped";
  positionSec?: number;
  durationSec?: number;
  canSeek: boolean;
  canSkip: boolean;
  volume?: number;
  muted?: boolean;
  pid?: number;
  browserName?: string;
  siteAdapter?: "douyin" | "bilibili" | "youtube" | "generic";
}

export interface MediaState {
  activeSourceId: string | null;
  locked: boolean;
  extensionConnected: boolean;
  sources: MediaSource[];
}

// ---------------- Voice & ASR ----------------

export type AsrEngineKind = "sensevoice_local" | "cloud_openai_compat";

export interface GlossaryEntry {
  from: string;
  to: string;
  caseSensitive?: boolean;
}

export interface VoiceConfigSummary {
  engine: AsrEngineKind;
  localModelReady: boolean;
  cloudConfigured: boolean;
  llmPolishEnabled: boolean; // reserved V2 hook
  glossaryCount: number;
}

// ---------------- HUD, Windows & Notifications ----------------

export interface HudStats {
  foregroundApp: string;
  foregroundTitle: string;
  cpuPercent: number;
  memoryPercent: number;
  elevatedWarning: boolean;
}

export interface SwitchableWindow {
  hwnd: number;
  pid: number;
  processName: string;
  windowTitle: string;
  isForeground: boolean;
  isMinimized: boolean;
}

export interface NotifyPayload {
  id: string;
  title: string;
  body: string;
  level: "info" | "success" | "warning" | "error";
  vibrate: boolean;
  wakeScreen: boolean;
  timestamp: number;
}

// ---------------- Clipboard Sync ----------------

export type ClipboardEntryKind = "text" | "image";

export interface ClipboardNodeRoute {
  pushTargets: string[];
  acceptSources: string[];
}

export interface ClipboardPeerInfo {
  deviceKey: string;
  name: string;
  platform: "pc" | DevicePlatform;
  online: boolean;
  pushTo: boolean;
  acceptFrom: boolean;
  peerAcceptsMe: boolean;
  peerPushesToMe: boolean;
}

export interface ClipboardConfig {
  enabled: boolean;
  autoPushPc: boolean;
  autoApplyRemote: boolean;
  syncImages: boolean;
  maxImageMb: number;
  maxHistory: number;
  routes?: Record<string, ClipboardNodeRoute>;
}

export interface ClipboardEntry {
  id: string;
  kind: ClipboardEntryKind;
  sha256: string;
  sourceDeviceKey: string;
  sourceDeviceName: string;
  deliveredTo: string[];
  createdAt: number;
  byteSize: number;
  text?: string | null;
  preview: string;
  mimeType: string;
  width?: number | null;
  height?: number | null;
  hasBlob: boolean;
}

export interface ClipboardSyncState {
  config: ClipboardConfig;
  entries: ClipboardEntry[];
  peers: ClipboardPeerInfo[];
}

// ---------------- File Transfer (files.v1) ----------------

export type FileTransferDirection = "pc_to_phone" | "phone_to_pc";
export type FileTransferMode = "copy_offer" | "drag_push" | "phone_upload";
export type FileTransferItemStatus =
  | "pending"
  | "queued"
  | "completed"
  | "rejected"
  | "expired"
  | "failed";

export interface FileTransferConfig {
  enabled: boolean;
  autoOfferClipboardFiles: boolean;
  autoReceiveMaxMb: number;
  downloadDir: string;
  maxHistory: number;
}

export interface FileTransferItem {
  id: string;
  batchId: string;
  direction: FileTransferDirection;
  mode: FileTransferMode;
  fileName: string;
  sizeBytes: number;
  mimeType: string;
  sha256?: string | null;
  hasThumbnail: boolean;
  targetDeviceKeys: string[];
  sourceDeviceKey: string;
  sourceDeviceName: string;
  createdAt: number;
  expiresAt: number;
  status: FileTransferItemStatus;
  batchSizeBytes: number;
  batchCount: number;
  batchIndex: number;
  error?: string | null;
}

export interface FileTransferState {
  config: FileTransferConfig;
  items: FileTransferItem[];
  sendToInstalled: boolean;
  effectiveDownloadDir: string;
}

// ---------------- Wire Envelopes ----------------

export interface WsEnvelope<T = unknown> {
  v: number;
  type: string;
  seq?: number;
  ts?: number;
  payload?: T;
}

export const BINARY_FRAME_PCM_16K = 0x01;
export const BINARY_FRAME_MOUSE_MOVE = 0x02;
export const BINARY_FRAME_MOUSE_SCROLL = 0x03;
