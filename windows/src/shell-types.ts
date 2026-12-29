import type {
  AdbTunnelResult,
  AppUpdateStatus,
  AsrConfig,
  ClipboardConfig,
  DashboardPayload,
  FileTransferConfig,
  FileTransferProgress,
  PairedDevice,
  PreparedFileSend,
  ProxyConfig,
  UiStyle,
} from '@/types';

export type NavTab = 'connect' | 'layout' | 'clipboard' | 'voice' | 'media' | 'settings';

export type GeneralSettingsPayload = {
  serverName: string;
  port: number;
  theme: 'system' | 'light' | 'dark';
  uiStyle?: UiStyle;
  autostart: boolean;
  minimizeToTray: boolean;
  allowLanWebhook: boolean;
  adbPath: string;
  autoUsbTunnel: boolean;
  remoteUrl: string;
  blockRemotePairing: boolean;
  proxy: ProxyConfig;
};

export interface AppShellProps {
  activeTab: NavTab;
  onTabChange: (tab: NavTab) => void;
  transferSubTab: 'clipboard' | 'files';
  onTransferSubTabChange: (tab: 'clipboard' | 'files') => void;
  uiStyle: UiStyle;
  onChangeUiStyle: (style: UiStyle) => Promise<void>;
  onPreviewTheme: (mode: 'system' | 'light' | 'dark') => void;

  data: DashboardPayload | null;
  onlineDevices: PairedDevice[];
  onlineCount: number;
  pendingFileCount: number;
  activeTransfers: FileTransferProgress[];
  updateStatus: AppUpdateStatus | null;
  updateDialogOpen: boolean;
  onUpdateDialogOpenChange: (open: boolean) => void;
  hasUpdateBadge: boolean;
  dragHovering: boolean;
  pendingSendBatch: PreparedFileSend | null;
  onCancelSendBatch: () => void;

  onRefreshState: () => Promise<void>;

  onRotateCode: () => Promise<void>;
  onRevokeDevice: (deviceId: string) => Promise<void>;
  onRenameDevice: (deviceId: string, customName: string | null) => Promise<void>;
  onEnableAdb: () => Promise<AdbTunnelResult>;
  onTestNotify: () => Promise<void>;
  onRelaunchAdmin: () => Promise<void>;

  onSaveClipboardConfig: (next: ClipboardConfig) => Promise<void>;
  onSetClipboardRoute: (
    peerKey: string,
    patch: { pushTo?: boolean; acceptFrom?: boolean },
  ) => Promise<void>;
  onPushCurrentClipboard: () => Promise<void>;
  onApplyClipboardEntry: (id: string) => Promise<void>;
  onDeleteClipboardEntry: (id: string) => Promise<void>;
  onClearClipboardHistory: () => Promise<void>;

  onSaveFileTransferConfig: (next: FileTransferConfig) => Promise<void>;
  onChooseAndSendFiles: () => Promise<void>;
  onChooseDownloadDir: () => Promise<void>;
  onOpenDownloadDir: () => Promise<void>;
  onToggleSendTo: (install: boolean) => Promise<void>;
  onResendFileBatch: (batchId: string) => Promise<void>;
  onOpenFileItem: (id: string) => Promise<void>;
  onRevealFileItem: (id: string) => Promise<void>;
  onDeleteFileItem: (id: string) => Promise<void>;
  onClearFileHistory: () => Promise<void>;
  onConfirmSendBatch: (batchId: string, targetDeviceKeys: string[]) => Promise<void>;

  onSaveAsr: (next: AsrConfig) => Promise<void>;
  onInstallLocalModel: () => Promise<void>;

  onSetMasterVolume: (vol: number) => Promise<void>;
  onSetAppVolume: (pid: number, vol?: number, muted?: boolean) => Promise<void>;
  onSelectMediaSource: (sourceId: string) => Promise<void>;
  onMediaControl: (action: string, value?: number, sourceId?: string) => Promise<void>;

  onScanSystemProxy: () => Promise<string | null>;
  onSaveSettings: (payload: GeneralSettingsPayload) => Promise<void>;
  onSaveUpdateSettings: (payload: {
    autoCheck: boolean;
    autoSyncAndroidOta: boolean;
  }) => Promise<void>;
  onCheckUpdate: () => Promise<void>;
  onSyncAndroidOta: () => Promise<void>;
  onStartUpdateDownload: () => Promise<void>;
  onCancelUpdateDownload: () => Promise<void>;
  onApplyUpdate: () => Promise<void>;
  onSkipUpdateVersion: (version: string) => Promise<void>;
  onExportManualUpdate: () => Promise<void>;
  onRespondPairRequest: (requestId: string, approve: boolean) => Promise<void>;
}
