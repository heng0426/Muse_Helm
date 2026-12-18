export type DevicePlatform = 'android' | 'web';

export interface PairedDevice {
  id: string;
  name: string;
  platform: DevicePlatform;
  token?: string;
  pairedAt: string;
  lastSeenAt: string;
  online?: boolean;
}

export type MacroActionType =
  | 'launch_app'
  | 'hotkey'
  | 'macro_sequence'
  | 'inject_text'
  | 'run_command'
  | 'console_action';

export interface MacroStep {
  kind: 'hotkey' | 'text' | 'delay';
  value: string;
}

export interface CustomButton {
  id: string;
  label: string;
  subtitle: string;
  icon: string;
  color: string;
  actionType: MacroActionType;
  target: string;
  args: string;
  autoEnter: boolean;
  steps: MacroStep[];
}

export interface SceneProfile {
  id: string;
  name: string;
  icon: string;
  matchProcesses: string[];
  buttons: CustomButton[];
}

export type AsrEngineKind = 'sensevoice_local' | 'cloud_openai_compat';

export interface GlossaryEntry {
  from: string;
  to: string;
  caseSensitive: boolean;
}

export interface AsrConfig {
  engine: AsrEngineKind;
  modelDir: string;
  cloudProvider: string;
  cloudBaseUrl: string;
  cloudApiKey: string;
  cloudModel: string;
  language: string;
  llmPolishEnabled: boolean;
  llmBaseUrl: string;
  llmApiKey: string;
  llmModel: string;
  glossary: GlossaryEntry[];
}

export type ProxyMode = 'system' | 'custom' | 'direct';

export interface ProxyConfig {
  mode: ProxyMode;
  url: string;
}

export interface AppConfig {
  version: number;
  serverName: string;
  port: number;
  theme: 'system' | 'light' | 'dark';
  autostart: boolean;
  minimizeToTray: boolean;
  autoSwitchProfiles: boolean;
  activeProfileId: string;
  allowLanWebhook: boolean;
  webhookToken: string;
  adbPath: string;
  proxy: ProxyConfig;
  pairedDevices: PairedDevice[];
  profiles: SceneProfile[];
  asr: AsrConfig;
}

export interface NetworkEndpoints {
  lanIps: string[];
  tailscaleIp: string | null;
  primaryIp: string;
  port: number;
  pairCode: string;
  pairUri: string;
  pairQrSvg: string;
  webUrl: string;
  webQrSvg: string;
}

export interface AppAudioSession {
  id: string;
  pid: number;
  processName: string;
  displayName: string;
  volume: number;
  muted: boolean;
  active: boolean;
}

export interface VolumeState {
  master: number;
  muted: boolean;
  sessions: AppAudioSession[];
}

export interface MediaSource {
  id: string;
  kind: 'browser_tab' | 'smtc' | 'wasapi_only';
  appName: string;
  badge: string;
  title: string;
  artist: string;
  status: 'playing' | 'paused' | 'stopped';
  positionSec: number | null;
  durationSec: number | null;
  canSeek: boolean;
  canSkip: boolean;
  volume: number | null;
  muted: boolean | null;
  pid: number | null;
  browserName: string | null;
  siteAdapter: string | null;
}

export interface MediaState {
  activeSourceId: string | null;
  locked: boolean;
  extensionConnected: boolean;
  sources: MediaSource[];
}

export interface HudStats {
  foregroundApp: string;
  foregroundTitle: string;
  cpuPercent: number;
  memoryPercent: number;
  elevatedWarning: boolean;
  activeProfileId: string;
  autoSwitchProfiles: boolean;
}

export interface ModelInstallProgress {
  running: boolean;
  stage: string;
  percent: number;
  error: string | null;
}

export interface AndroidUpdateManifest {
  versionCode: number;
  versionName: string;
  fileName: string;
  sha256: string;
  sizeBytes: number;
  minSdk: number;
  changelog: string[];
  publishedAt: string | null;
}

export interface DashboardPayload {
  config: AppConfig;
  endpoints: NetworkEndpoints;
  devices: PairedDevice[];
  volume: VolumeState;
  media: MediaState;
  hud: HudStats;
  localModelReady: boolean;
  modelProgress: ModelInstallProgress;
  selfElevated: boolean;
  systemProxy: string | null;
  configDir: string;
  appVersion: string;
  androidUpdate: AndroidUpdateManifest | null;
}

export interface AdbTunnelResult {
  ok: boolean;
  devices: string[];
  message: string;
}

export interface RunningAppInfo {
  processName: string;
  windowTitle: string;
  exePath: string;
}
