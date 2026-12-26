export type DevicePlatform = 'android' | 'web';
export type ConnectionTransport = 'usb' | 'lan' | 'tailscale' | 'remote';
export type CanvasOrientation = 'portrait' | 'landscape';

export const DEFAULT_TEMPLATE_KEY = '__default__';
export const PORTRAIT_COLS = 4;
export const PORTRAIT_ROWS = 10;
export const LANDSCAPE_COLS = 12;
export const LANDSCAPE_ROWS = 6;

export interface PairedDevice {
  id: string;
  clientKey: string;
  name: string;
  modelName?: string;
  customName?: string | null;
  platform: DevicePlatform;
  token?: string;
  pairedAt: string;
  lastSeenAt: string;
  online?: boolean;
  transport?: ConnectionTransport | null;
  peerIp?: string | null;
}

export interface DeviceScreenInfo {
  widthDp: number;
  heightDp: number;
  aspectRatio: number;
  orientation: CanvasOrientation;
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

export interface MacroGroup {
  id: string;
  name: string;
  icon: string;
  buttons: CustomButton[];
}

export type WidgetType =
  | 'macro_grid'
  | 'single_macro'
  | 'voice_pad'
  | 'trackpad'
  | 'cursor_bar'
  | 'media_player'
  | 'master_volume'
  | 'app_mixer'
  | 'window_switcher'
  | 'system_hud'
  | 'page_jump';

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

export type ClipboardEntryKind = 'text' | 'image';

export interface ClipboardNodeRoute {
  pushTargets: string[];
  acceptSources: string[];
}

export interface ClipboardPeerInfo {
  deviceKey: string;
  name: string;
  platform: 'pc' | DevicePlatform;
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

export type FileTransferDirection = 'pc_to_phone' | 'phone_to_pc';
export type FileTransferMode = 'copy_offer' | 'drag_push' | 'phone_upload';
export type FileTransferItemStatus =
  | 'pending'
  | 'queued'
  | 'completed'
  | 'rejected'
  | 'expired'
  | 'failed';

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

export interface FileTransferProgress {
  transferId: string;
  itemId: string;
  direction: FileTransferDirection;
  mode: FileTransferMode;
  fileName: string;
  mimeType: string;
  peerDeviceName: string;
  bytesTransferred: number;
  totalBytes: number;
  speedBps: number;
  startedAt: number;
}

export interface FileTransferState {
  config: FileTransferConfig;
  items: FileTransferItem[];
  sendToInstalled: boolean;
  effectiveDownloadDir: string;
  activeTransfers?: FileTransferProgress[];
}

export interface PreparedFileSend {
  batchId: string;
  items: FileTransferItem[];
  batchSizeBytes: number;
  skippedFolders: number;
  skippedMissing: number;
}

export interface UpdateConfig {
  autoCheck: boolean;
  autoSyncAndroidOta: boolean;
  skippedVersion: string;
  lastCheckedAt: number;
}

export type UiStyle = 'heroui' | 'glass';

export interface AppConfig {
  version: number;
  serverId: string;
  serverName: string;
  port: number;
  theme: 'system' | 'light' | 'dark';
  uiStyle?: UiStyle;
  autostart: boolean;
  minimizeToTray: boolean;
  allowLanWebhook: boolean;
  webhookToken: string;
  adbPath: string;
  autoUsbTunnel?: boolean;
  remoteUrl: string;
  blockRemotePairing: boolean;
  proxy: ProxyConfig;
  update?: UpdateConfig;
  clipboard: ClipboardConfig;
  fileTransfer: FileTransferConfig;
  pairedDevices: PairedDevice[];
  macroGroups: MacroGroup[];
  defaultDeviceLayout: DeviceLayoutTemplate;
  deviceLayouts: Record<string, DeviceLayoutProfile>;
  asr: AsrConfig;
}

export interface NetworkEndpoints {
  lanIps: string[];
  tailscaleIp: string | null;
  primaryIp: string;
  port: number;
  remoteUrl: string;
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
}

export interface SwitchableWindow {
  hwnd: number;
  pid: number;
  processName: string;
  windowTitle: string;
  isForeground: boolean;
  isMinimized: boolean;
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

export type AppUpdatePhase =
  | 'idle'
  | 'checking'
  | 'up_to_date'
  | 'available'
  | 'downloading'
  | 'verifying'
  | 'ready_to_install'
  | 'installing'
  | 'error';

export interface WindowsUpdateInfo {
  version: string;
  fileName: string;
  sha256: string;
  sizeBytes: number;
}

export interface AndroidUpdateCloudInfo {
  versionCode: number;
  versionName: string;
  fileName: string;
  sha256: string;
  sizeBytes: number;
  minSdk: number;
}

export interface AppUpdateStatus {
  phase: AppUpdatePhase;
  currentVersion: string;
  latestWindows: WindowsUpdateInfo | null;
  latestAndroid: AndroidUpdateCloudInfo | null;
  androidSyncNeeded: boolean;
  androidSyncing: boolean;
  androidSyncMessage: string | null;
  changelog: string[];
  publishedAt: string | null;
  downloadedBytes: number;
  totalBytes: number;
  speedBps: number;
  percent: number;
  stagedReady: boolean;
  canSelfReplace: boolean;
  selfReplaceBlockReason: string | null;
  lastCheckedAt: number;
  error: string | null;
  skipped: boolean;
  postUpdateNotice: string | null;
}

export interface PendingPairRequest {
  id: string;
  clientKey: string;
  deviceName: string;
  platform: DevicePlatform;
  transport: ConnectionTransport;
  peerIp: string;
  verifyCode: string;
  createdAt: number;
  expiresAt: number;
}

export interface DashboardPayload {
  config: AppConfig;
  endpoints: NetworkEndpoints;
  devices: PairedDevice[];
  pendingPairRequests: PendingPairRequest[];
  deviceLayoutSummaries: DeviceLayoutSummary[];
  volume: VolumeState;
  media: MediaState;
  hud: HudStats;
  clipboard: ClipboardSyncState;
  fileTransfer: FileTransferState;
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
