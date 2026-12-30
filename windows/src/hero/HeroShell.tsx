import { useEffect, useState, type ReactNode } from 'react';
import { getCurrentWindow } from '@tauri-apps/api/window';
import {
  ArrowDownToLine,
  ArrowLeftRight,
  Clipboard,
  Copy,
  LayoutGrid,
  Mic,
  Minus,
  Radio,
  Settings,
  SlidersHorizontal,
  Square,
  Upload,
  X,
} from 'lucide-react';
import {
  Button,
  Chip,
  Meter,
  Skeleton,
  Surface,
  Tabs,
  Toast,
  Tooltip,
} from '@heroui/react';
import appIconUrl from '../../src-tauri/icons/128x128.png';
import type { AppShellProps, NavTab } from '@/shell-types';
import { HeroConnectView } from './HeroConnectView';
import { HeroLayoutStudioView } from './HeroLayoutStudioView';
import { HeroClipboardView } from './HeroClipboardView';
import { HeroFileTransferView } from './HeroFileTransferView';
import { HeroVoiceView } from './HeroVoiceView';
import { HeroMediaView } from './HeroMediaView';
import { HeroSettingsView } from './HeroSettingsView';
import { HeroFileDropOverlay } from './HeroFileDropOverlay';
import { HeroPairRequestDialog } from './HeroPairRequestDialog';
import { HeroAppUpdateDialog } from './HeroAppUpdateDialog';

const NAV_ITEMS: Array<{
  id: NavTab;
  label: string;
  pageTitle: string;
  icon: ReactNode;
}> = [
  { id: 'connect', label: '连接与设备', pageTitle: '连接与设备', icon: <Radio className="size-4" /> },
  { id: 'layout', label: '页面与布局', pageTitle: '页面与布局工作台', icon: <LayoutGrid className="size-4" /> },
  {
    id: 'clipboard',
    label: '剪贴板与文件',
    pageTitle: '剪贴板与文件传输',
    icon: <ArrowLeftRight className="size-4" />,
  },
  { id: 'voice', label: '语音识别', pageTitle: '语音识别引擎', icon: <Mic className="size-4" /> },
  { id: 'media', label: '媒体混音', pageTitle: '媒体控制与混音台', icon: <SlidersHorizontal className="size-4" /> },
  { id: 'settings', label: '设置', pageTitle: '应用设置', icon: <Settings className="size-4" /> },
];

function meterTone(percent: number): 'accent' | 'warning' | 'danger' {
  if (percent >= 85) return 'danger';
  if (percent >= 65) return 'warning';
  return 'accent';
}

export function HeroShell(props: AppShellProps) {
  const {
    activeTab,
    onTabChange,
    transferSubTab,
    onTransferSubTabChange,
    uiStyle,
    onChangeUiStyle,
    onPreviewTheme,
    data,
    onlineDevices,
    onlineCount,
    pendingFileCount,
    activeTransfers,
    updateStatus,
    updateDialogOpen,
    onUpdateDialogOpenChange,
    hasUpdateBadge,
    dragHovering,
    pendingSendBatch,
    onCancelSendBatch,
    onRefreshState,
  } = props;

  const [maximized, setMaximized] = useState(false);

  useEffect(() => {
    const win = getCurrentWindow();
    void win.isMaximized().then(setMaximized).catch(() => {});
    let unlisten: (() => void) | undefined;
    void win
      .onResized(() => {
        void win.isMaximized().then(setMaximized).catch(() => {});
      })
      .then((fn) => {
        unlisten = fn;
      });
    return () => {
      unlisten?.();
    };
  }, []);

  const currentNav = NAV_ITEMS.find((item) => item.id === activeTab) ?? NAV_ITEMS[0];
  const cpuPct = Math.round(data?.hud.cpuPercent ?? 0);
  const memPct = Math.round(data?.hud.memoryPercent ?? 0);

  return (
    <div className="flex h-full w-full overflow-hidden bg-background text-foreground">
      {/* Left Navigation Sidebar */}
      <aside className="flex w-[216px] shrink-0 flex-col border-r border-separator bg-surface select-none">
        {/* Brand Header (draggable) */}
        <div
          data-tauri-drag-region
          className="flex h-12 shrink-0 items-center justify-between gap-2 px-4"
        >
          <div data-tauri-drag-region className="flex min-w-0 items-center gap-2.5">
            <img
              src={appIconUrl}
              alt="Muse Helm"
              draggable={false}
              className="pointer-events-none size-6 shrink-0 object-contain"
            />
            <span
              data-tauri-drag-region
              className="truncate text-[14px] font-semibold tracking-[-0.015em] text-foreground"
            >
              Muse Helm
            </span>
          </div>
          {data?.appVersion && (
            <span
              data-tauri-drag-region
              className="shrink-0 font-mono text-[10.5px] text-muted tabular-nums"
            >
              V{data.appVersion}
            </span>
          )}
        </div>

        {/* Navigation Links */}
        <nav aria-label="主功能导航" className="flex-1 space-y-1 overflow-y-auto px-2.5 py-2">
          {NAV_ITEMS.map((item) => {
            const active = item.id === activeTab;
            return (
              <button
                key={item.id}
                type="button"
                onClick={() => onTabChange(item.id)}
                className={`group flex h-9 w-full cursor-pointer items-center justify-between gap-2 rounded-xl px-3 text-[13px] transition-colors duration-150 focus-visible:ring-2 focus-visible:ring-focus ${
                  active
                    ? 'bg-accent-soft font-medium text-accent'
                    : 'text-foreground/80 hover:bg-default/75 hover:text-foreground'
                }`}
              >
                <span className="flex min-w-0 items-center gap-2.5">
                  <span
                    className={`shrink-0 transition-colors ${
                      active ? 'text-accent' : 'text-muted group-hover:text-foreground'
                    }`}
                  >
                    {item.icon}
                  </span>
                  <span className="truncate">{item.label}</span>
                </span>

                {item.id === 'connect' && onlineCount > 0 && (
                  <Chip size="sm" color="success" variant="soft" className="h-5 px-1.5 font-mono text-[10.5px] tabular-nums">
                    {onlineCount}
                  </Chip>
                )}

                {item.id === 'clipboard' && pendingFileCount > 0 && (
                  <Chip size="sm" color="accent" variant="soft" className="h-5 px-1.5 font-mono text-[10.5px] tabular-nums">
                    {pendingFileCount}
                  </Chip>
                )}

                {item.id === 'settings' && hasUpdateBadge && (
                  <span
                    aria-label="有可用更新"
                    className="size-2 shrink-0 rounded-full bg-danger"
                  />
                )}
              </button>
            );
          })}
        </nav>

        {/* Sidebar Footer: Update Banner + Live Host Dock */}
        <div className="shrink-0 space-y-2 border-t border-separator p-2.5">
          {hasUpdateBadge && updateStatus && (
            <button
              type="button"
              onClick={() => onUpdateDialogOpenChange(true)}
              className="flex w-full cursor-pointer items-center justify-between gap-2 rounded-xl bg-accent-soft px-3 py-2 text-left text-[12px] font-medium text-accent transition-colors hover:bg-accent-soft-hover"
            >
              <span className="flex min-w-0 items-center gap-1.5 truncate">
                <ArrowDownToLine className="size-3.5 shrink-0" />
                <span className="truncate">
                  {updateStatus.phase === 'ready_to_install'
                    ? '重启安装新版本'
                    : updateStatus.latestWindows
                      ? `新版 V${updateStatus.latestWindows.version}`
                      : '有可用更新'}
                </span>
              </span>
            </button>
          )}

          <Surface variant="secondary" className="space-y-2 rounded-xl px-3 py-2.5">
            <div className="flex items-center justify-between gap-2 text-[11.5px]">
              <span className="flex min-w-0 items-center gap-1.5 font-medium text-foreground">
                <span
                  className={`size-2 shrink-0 rounded-full ${
                    onlineCount > 0 ? 'bg-success' : 'bg-muted/45'
                  }`}
                />
                <span className="truncate">
                  {onlineCount > 0 ? `${onlineCount} 台设备在线` : '等待连接'}
                </span>
              </span>
              {data?.endpoints.port && (
                <span className="shrink-0 font-mono text-[10.5px] text-muted tabular-nums">
                  :{data.endpoints.port}
                </span>
              )}
            </div>

            {data && (
              <div className="grid grid-cols-2 gap-2.5 pt-0.5">
                <div className="space-y-1">
                  <div className="flex items-center justify-between text-[10.5px] text-muted">
                    <span>CPU</span>
                    <span className="font-mono tabular-nums">{cpuPct}%</span>
                  </div>
                  <Meter
                    aria-label="CPU 使用率"
                    size="sm"
                    color={meterTone(cpuPct)}
                    value={cpuPct}
                    className="block w-full"
                  >
                    <Meter.Track className="h-1.5 bg-border/80">
                      <Meter.Fill />
                    </Meter.Track>
                  </Meter>
                </div>
                <div className="space-y-1">
                  <div className="flex items-center justify-between text-[10.5px] text-muted">
                    <span>内存</span>
                    <span className="font-mono tabular-nums">{memPct}%</span>
                  </div>
                  <Meter
                    aria-label="内存使用率"
                    size="sm"
                    color={meterTone(memPct)}
                    value={memPct}
                    className="block w-full"
                  >
                    <Meter.Track className="h-1.5 bg-border/80">
                      <Meter.Fill />
                    </Meter.Track>
                  </Meter>
                </div>
              </div>
            )}
          </Surface>
        </div>
      </aside>

      {/* Right Main Column */}
      <div className="flex min-w-0 flex-1 flex-col overflow-hidden">
        {/* Slim Draggable Window Header */}
        <header
          data-tauri-drag-region
          className="flex h-12 shrink-0 items-center justify-between gap-3 border-b border-separator/80 bg-background px-5 select-none"
        >
          <div data-tauri-drag-region className="flex min-w-0 items-center gap-4">
            <h1
              data-tauri-drag-region
              className="truncate text-[15px] font-semibold tracking-[-0.015em] text-foreground"
            >
              {currentNav.pageTitle}
            </h1>

            {activeTab === 'clipboard' && (
              <Tabs
                selectedKey={transferSubTab}
                onSelectionChange={(key) => {
                  if (key === 'clipboard' || key === 'files') {
                    onTransferSubTabChange(key);
                  }
                }}
                variant="primary"
                className="w-auto"
              >
                <Tabs.ListContainer>
                  <Tabs.List aria-label="剪贴板与文件切换" className="p-0.5">
                    <Tabs.Tab id="clipboard" className="h-7 gap-1.5 px-3 text-[12px]">
                      <Clipboard className="size-3.5" />
                      <span>剪贴板</span>
                      <Tabs.Indicator />
                    </Tabs.Tab>
                    <Tabs.Tab id="files" className="h-7 gap-1.5 px-3 text-[12px]">
                      <Upload className="size-3.5" />
                      <span>
                        文件传输{pendingFileCount > 0 ? ` (${pendingFileCount})` : ''}
                      </span>
                      <Tabs.Indicator />
                    </Tabs.Tab>
                  </Tabs.List>
                </Tabs.ListContainer>
              </Tabs>
            )}
          </div>

          {/* Clean Native-Feel Window Controls */}
          <div className="flex shrink-0 items-center gap-1">
            <Tooltip>
              <Button
                isIconOnly
                size="sm"
                variant="ghost"
                aria-label="最小化"
                onPress={() => void getCurrentWindow().minimize()}
                className="size-8 rounded-lg text-muted hover:text-foreground [&_svg]:size-3.5"
              >
                <Minus />
              </Button>
              <Tooltip.Content>最小化</Tooltip.Content>
            </Tooltip>

            <Tooltip>
              <Button
                isIconOnly
                size="sm"
                variant="ghost"
                aria-label={maximized ? '还原窗口' : '最大化窗口'}
                onPress={() => void getCurrentWindow().toggleMaximize()}
                className="size-8 rounded-lg text-muted hover:text-foreground [&_svg]:size-3.5"
              >
                {maximized ? <Copy /> : <Square />}
              </Button>
              <Tooltip.Content>{maximized ? '还原' : '最大化'}</Tooltip.Content>
            </Tooltip>

            <Tooltip>
              <Button
                isIconOnly
                size="sm"
                variant="ghost"
                aria-label="隐藏到托盘或关闭"
                onPress={() => void getCurrentWindow().close()}
                className="size-8 rounded-lg text-muted hover:bg-danger/15 hover:text-danger [&_svg]:size-3.5"
              >
                <X />
              </Button>
              <Tooltip.Content>关闭</Tooltip.Content>
            </Tooltip>
          </div>
        </header>

        {/* Main Content Viewport */}
        <main
          className={`min-h-0 flex-1 overflow-x-hidden ${
            activeTab === 'layout'
              ? 'overflow-hidden p-3.5'
              : 'scroll-stable overflow-y-auto px-6 py-5'
          }`}
        >
          {!data ? (
            <div className="mx-auto max-w-[1140px] space-y-4">
              <div className="grid grid-cols-12 gap-5">
                <div className="col-span-7 space-y-4">
                  <Skeleton className="h-56 w-full rounded-2xl" />
                  <Skeleton className="h-32 w-full rounded-2xl" />
                </div>
                <div className="col-span-5">
                  <Skeleton className="h-92 w-full rounded-2xl" />
                </div>
              </div>
            </div>
          ) : (
            <div className={activeTab === 'layout' ? 'h-full w-full' : 'mx-auto max-w-[1140px]'}>
              {activeTab === 'connect' && (
                <HeroConnectView
                  data={data}
                  onRotateCode={props.onRotateCode}
                  onRevokeDevice={props.onRevokeDevice}
                  onRenameDevice={props.onRenameDevice}
                  onEnableAdb={props.onEnableAdb}
                  onTestNotify={props.onTestNotify}
                  onRelaunchAdmin={props.onRelaunchAdmin}
                />
              )}

              {activeTab === 'layout' && (
                <HeroLayoutStudioView data={data} onRefreshState={onRefreshState} />
              )}

              {activeTab === 'clipboard' &&
                (transferSubTab === 'clipboard' ? (
                  <HeroClipboardView
                    clipboard={data.clipboard}
                    onSaveConfig={props.onSaveClipboardConfig}
                    onSetRoute={props.onSetClipboardRoute}
                    onPushCurrent={props.onPushCurrentClipboard}
                    onApplyEntry={props.onApplyClipboardEntry}
                    onDeleteEntry={props.onDeleteClipboardEntry}
                    onClearHistory={props.onClearClipboardHistory}
                  />
                ) : (
                  <HeroFileTransferView
                    fileTransfer={data.fileTransfer}
                    activeTransfers={activeTransfers}
                    onlineDevices={onlineDevices}
                    onSaveConfig={props.onSaveFileTransferConfig}
                    onChooseAndSendFiles={props.onChooseAndSendFiles}
                    onChooseDownloadDir={props.onChooseDownloadDir}
                    onOpenDownloadDir={props.onOpenDownloadDir}
                    onToggleSendTo={props.onToggleSendTo}
                    onResendBatch={props.onResendFileBatch}
                    onOpenItem={props.onOpenFileItem}
                    onRevealItem={props.onRevealFileItem}
                    onDeleteItem={props.onDeleteFileItem}
                    onClearHistory={props.onClearFileHistory}
                  />
                ))}

              {activeTab === 'voice' && (
                <HeroVoiceView
                  asr={data.config.asr}
                  localReady={data.localModelReady}
                  installProgress={data.modelProgress}
                  onSaveAsr={props.onSaveAsr}
                  onInstallLocalModel={props.onInstallLocalModel}
                />
              )}

              {activeTab === 'media' && (
                <HeroMediaView
                  volume={data.volume}
                  media={data.media}
                  onSetMasterVolume={props.onSetMasterVolume}
                  onSetAppVolume={props.onSetAppVolume}
                  onSelectSource={props.onSelectMediaSource}
                  onMediaControl={props.onMediaControl}
                />
              )}

              {activeTab === 'settings' && (
                <HeroSettingsView
                  config={data.config}
                  configDir={data.configDir}
                  appVersion={data.appVersion}
                  androidUpdate={data.androidUpdate}
                  updateStatus={updateStatus}
                  selfElevated={data.selfElevated}
                  systemProxy={data.systemProxy}
                  onScanSystemProxy={props.onScanSystemProxy}
                  onPreviewTheme={onPreviewTheme}
                  uiStyle={uiStyle}
                  onChangeUiStyle={onChangeUiStyle}
                  onSaveSettings={props.onSaveSettings}
                  onSaveUpdateSettings={props.onSaveUpdateSettings}
                  onCheckUpdate={props.onCheckUpdate}
                  onOpenUpdateDialog={() => onUpdateDialogOpenChange(true)}
                  onSyncAndroidOta={props.onSyncAndroidOta}
                  onRelaunchAdmin={props.onRelaunchAdmin}
                />
              )}
            </div>
          )}
        </main>
      </div>

      <HeroFileDropOverlay
        hovering={dragHovering}
        pendingBatch={pendingSendBatch}
        onlineDevices={onlineDevices}
        onCancelBatch={onCancelSendBatch}
        onConfirmSend={props.onConfirmSendBatch}
      />

      <HeroPairRequestDialog
        requests={data?.pendingPairRequests ?? []}
        onRespond={props.onRespondPairRequest}
      />

      <HeroAppUpdateDialog
        open={updateDialogOpen}
        status={updateStatus}
        autoSyncAndroidOta={data?.config.update?.autoSyncAndroidOta ?? true}
        selfElevated={data?.selfElevated ?? false}
        onOpenChange={onUpdateDialogOpenChange}
        onStartDownload={props.onStartUpdateDownload}
        onCancelDownload={props.onCancelUpdateDownload}
        onApplyUpdate={props.onApplyUpdate}
        onSkipVersion={props.onSkipUpdateVersion}
        onExportManual={props.onExportManualUpdate}
        onRelaunchAdmin={props.onRelaunchAdmin}
        onRetryCheck={props.onCheckUpdate}
      />

      <Toast.Provider placement="bottom end" />
    </div>
  );
}
