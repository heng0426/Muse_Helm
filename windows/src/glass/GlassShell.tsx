import { Clipboard, Upload } from 'lucide-react';
import { GlassTabs } from '@/components/liquid-glass/glass-tabs';
import { GlassToaster } from '@/components/liquid-glass/glass-toast';
import { TitleBar } from './TitleBar';
import { ConnectView } from './ConnectView';
import { LayoutStudioView } from './LayoutStudioView';
import { ClipboardView } from './ClipboardView';
import { FileTransferView } from './FileTransferView';
import { VoiceView } from './VoiceView';
import { MediaView } from './MediaView';
import { SettingsView } from './SettingsView';
import { FileDropOverlay } from './FileDropOverlay';
import { PairRequestDialog } from './PairRequestDialog';
import { AppUpdateDialog } from './AppUpdateDialog';
import type { AppShellProps } from '@/shell-types';

export function GlassShell(props: AppShellProps) {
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

  return (
    <div className="app-ambient-bg flex h-full w-full flex-col overflow-hidden">
      <TitleBar
        activeTab={activeTab}
        onTabChange={onTabChange}
        onlineCount={onlineCount}
        fileBadgeCount={pendingFileCount}
        hasUpdateBadge={hasUpdateBadge}
      />

      <main
        className={`min-h-0 flex-1 overflow-x-hidden px-5 ${
          activeTab === 'layout' ? 'overflow-hidden py-3' : 'overflow-y-scroll py-4'
        }`}
      >
        {!data ? (
          <div className="flex h-full items-center justify-center text-[13px] text-[var(--text-muted)]">
            正在初始化 Muse Helm 中枢...
          </div>
        ) : (
          <div
            className={`mx-auto ${
              activeTab === 'layout' ? 'h-full max-w-[1440px]' : 'max-w-6xl'
            }`}
          >
            {activeTab === 'connect' && (
              <ConnectView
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
              <LayoutStudioView data={data} onRefreshState={onRefreshState} />
            )}

            {activeTab === 'clipboard' && (
              <div className="space-y-4">
                <div className="flex items-center justify-between">
                  <GlassTabs<'clipboard' | 'files'>
                    aria-label="剪贴板与文件子页"
                    size="sm"
                    value={transferSubTab}
                    onValueChange={onTransferSubTabChange}
                    highlightClassName="bg-white dark:bg-[#232B3B]"
                    options={[
                      { value: 'clipboard', label: '剪贴板', icon: <Clipboard /> },
                      {
                        value: 'files',
                        label: pendingFileCount > 0 ? `文件 (${pendingFileCount})` : '文件',
                        icon: <Upload />,
                      },
                    ]}
                  />
                </div>

                {transferSubTab === 'clipboard' ? (
                  <ClipboardView
                    clipboard={data.clipboard}
                    onSaveConfig={props.onSaveClipboardConfig}
                    onSetRoute={props.onSetClipboardRoute}
                    onPushCurrent={props.onPushCurrentClipboard}
                    onApplyEntry={props.onApplyClipboardEntry}
                    onDeleteEntry={props.onDeleteClipboardEntry}
                    onClearHistory={props.onClearClipboardHistory}
                  />
                ) : (
                  <FileTransferView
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
                )}
              </div>
            )}

            {activeTab === 'voice' && (
              <VoiceView
                asr={data.config.asr}
                localReady={data.localModelReady}
                installProgress={data.modelProgress}
                onSaveAsr={props.onSaveAsr}
                onInstallLocalModel={props.onInstallLocalModel}
              />
            )}

            {activeTab === 'media' && (
              <MediaView
                volume={data.volume}
                media={data.media}
                onSetMasterVolume={props.onSetMasterVolume}
                onSetAppVolume={props.onSetAppVolume}
                onSelectSource={props.onSelectMediaSource}
                onMediaControl={props.onMediaControl}
              />
            )}

            {activeTab === 'settings' && (
              <SettingsView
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

      <FileDropOverlay
        hovering={dragHovering}
        pendingBatch={pendingSendBatch}
        onlineDevices={onlineDevices}
        onCancelBatch={onCancelSendBatch}
        onConfirmSend={props.onConfirmSendBatch}
      />

      <PairRequestDialog
        requests={data?.pendingPairRequests ?? []}
        onRespond={props.onRespondPairRequest}
      />

      <AppUpdateDialog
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

      <GlassToaster
        side="bottom"
        align="end"
        title="通知"
        aria-label="通知提示"
        labels={{ less: '收起', clear: '清空' }}
      />
    </div>
  );
}
