// Muse_Helm Protocol v1 — Shared Schema (Windows / Web-Lite / Browser Extension / Android mirror)

export const PROTOCOL_VERSION = 1;
export const DEFAULT_HTTP_PORT = 28910;
export const DEFAULT_DISCOVERY_UDP_PORT = 28911;

export type DevicePlatform = "android" | "web";

export interface ServerInfo {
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
}

export interface PairExchangeResponse {
  deviceId: string;
  deviceToken: string;
  serverName: string;
  protocolVersion: number;
}

export interface PairedDevice {
  id: string;
  name: string;
  platform: DevicePlatform;
  pairedAt: string;
  lastSeenAt: string;
  online: boolean;
}

// ---------------- Profiles & Custom Actions ----------------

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

export interface SceneProfile {
  id: string;
  name: string;
  icon: string;
  matchProcesses: string[]; // e.g. ["Code.exe", "Antigravity.exe"] for auto-switch
  buttons: CustomButton[];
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

// ---------------- HUD & Notifications ----------------

export interface HudStats {
  foregroundApp: string;
  foregroundTitle: string;
  cpuPercent: number;
  memoryPercent: number;
  elevatedWarning: boolean;
  activeProfileId: string;
  autoSwitchProfiles: boolean;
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

// ---------------- Wire Envelopes ----------------

export interface WsEnvelope<T = unknown> {
  v: number;
  type: string;
  seq?: number;
  ts?: number;
  payload?: T;
}

// Binary audio frame format:
// Byte 0: 0x01 (PCM_16K_S16LE_MONO)
// Byte 1..4: uint32 little-endian sessionId
// Byte 5..N: raw 16kHz 16-bit signed little-endian mono PCM samples
export const BINARY_FRAME_PCM_16K = 0x01;
