import { useState } from 'react';
import {
  AlertTriangle,
  CheckCircle2,
  Download,
  FolderDown,
  Loader2,
  RefreshCw,
  Shield,
  Sparkles,
} from 'lucide-react';
import {
  AppButton,
  AppChip,
  AppDialog,
  AppDialogContent,
  AppDialogFooter,
  AppDialogIcon,
  AppDialogTitle,
  AppProgressBar,
} from '@/components/ui';
import type { AppUpdateStatus } from '@/types';

interface AppUpdateDialogProps {
  open: boolean;
  status: AppUpdateStatus | null;
  autoSyncAndroidOta: boolean;
  selfElevated: boolean;
  onOpenChange: (open: boolean) => void;
  onStartDownload: () => Promise<void>;
  onCancelDownload: () => Promise<void>;
  onApplyUpdate: () => Promise<void>;
  onSkipVersion: (version: string) => Promise<void>;
  onExportManual: () => Promise<void>;
  onRelaunchAdmin: () => Promise<void>;
  onRetryCheck: () => Promise<void>;
}

function formatBytes(bytes: number): string {
  if (!Number.isFinite(bytes) || bytes <= 0) return '0 B';
  const units = ['B', 'KB', 'MB', 'GB'];
  let idx = 0;
  let val = bytes;
  while (val >= 1024 && idx < units.length - 1) {
    val /= 1024;
    idx += 1;
  }
  return idx === 0 ? `${Math.round(val)} B` : `${val.toFixed(1)} ${units[idx]}`;
}

export function AppUpdateDialog({
  open,
  status,
  autoSyncAndroidOta,
  selfElevated,
  onOpenChange,
  onStartDownload,
  onCancelDownload,
  onApplyUpdate,
  onSkipVersion,
  onExportManual,
  onRelaunchAdmin,
  onRetryCheck,
}: AppUpdateDialogProps) {
  const [busyAction, setBusyAction] = useState<string | null>(null);

  if (!status) return null;

  const latest = status.latestWindows;
  const phase = status.phase;
  const isDownloading = phase === 'downloading';
  const isVerifying = phase === 'verifying';
  const isInstalling = phase === 'installing';
  const isReady = phase === 'ready_to_install';
  const isError = phase === 'error';

  const runAction = async (key: string, fn: () => Promise<void>) => {
    if (busyAction) return;
    setBusyAction(key);
    try {
      await fn();
    } finally {
      setBusyAction(null);
    }
  };

  const title = (() => {
    if (isDownloading) return `正在下载 V${latest?.version ?? ''}`;
    if (isVerifying) return '正在校验更新包';
    if (isInstalling) return '正在替换程序并重启';
    if (isReady) return `V${latest?.version ?? ''} 已准备就绪`;
    if (isError) return '更新未完成';
    return `发现新版本 V${latest?.version ?? ''}`;
  })();

  const iconNode = (() => {
    if (isDownloading || isVerifying || isInstalling) {
      return <Loader2 className="animate-spin text-[#007AFF] dark:text-[#0A84FF]" />;
    }
    if (isReady) {
      return <CheckCircle2 className="text-emerald-500" />;
    }
    if (isError) {
      return <AlertTriangle className="text-rose-500" />;
    }
    return <Sparkles className="text-[#007AFF] dark:text-[#0A84FF]" />;
  })();

  return (
    <AppDialog
      open={open}
      onOpenChange={(next) => {
        if (isInstalling) return;
        onOpenChange(next);
      }}
    >
      <AppDialogContent>
        <div className="flex items-center justify-between">
          <AppDialogIcon>{iconNode}</AppDialogIcon>
          {latest && (
            <AppChip color="default" className="font-mono text-[11px]">
              V{status.currentVersion} → V{latest.version}
            </AppChip>
          )}
        </div>

        <AppDialogTitle>{title}</AppDialogTitle>

        {latest && (
          <div className="-mt-2 flex flex-wrap items-center gap-2 text-[12px] text-[var(--text-muted)]">
            <span className="font-mono">{formatBytes(latest.sizeBytes)}</span>
            {status.publishedAt && <span>· {status.publishedAt}</span>}
            {status.stagedReady && !isDownloading && !isVerifying && (
              <AppChip color="success">已校验缓存</AppChip>
            )}
          </div>
        )}

        {/* Changelog */}
        {status.changelog.length > 0 && !isInstalling && (
          <div className="max-h-40 space-y-1.5 overflow-y-auto rounded-2xl border border-[var(--hairline)] bg-black/4 px-3.5 py-3 text-[12.5px] leading-relaxed text-[var(--text-primary)] dark:bg-white/5">
            {status.changelog.map((line, idx) => (
              <div key={idx} className="flex items-start gap-2">
                <span className="mt-1.5 h-1.5 w-1.5 shrink-0 rounded-full bg-[var(--accent)]" />
                <span>{line}</span>
              </div>
            ))}
          </div>
        )}

        {/* Download / Verify Progress */}
        {(isDownloading || isVerifying) && (
          <div className="space-y-2 rounded-2xl border border-[var(--hairline)] bg-black/4 px-3.5 py-3 dark:bg-white/5">
            <AppProgressBar
              aria-label="更新下载进度"
              value={isVerifying ? undefined : status.percent}
              isIndeterminate={isVerifying}
              color={isVerifying ? 'success' : 'accent'}
            />
            <div className="flex items-center justify-between font-mono text-[11.5px] text-[var(--text-secondary)] tabular-nums">
              {isVerifying ? (
                <span>正在核对 SHA-256 与文件完整性…</span>
              ) : (
                <>
                  <span>
                    {formatBytes(status.downloadedBytes)} / {formatBytes(status.totalBytes)}
                    {status.speedBps > 0 ? ` · ${formatBytes(status.speedBps)}/s` : ''}
                  </span>
                  <span className="font-semibold text-[var(--text-primary)]">{status.percent}%</span>
                </>
              )}
            </div>
          </div>
        )}

        {/* Companion Android OTA sync status */}
        {!isError &&
          (status.androidSyncing ||
            status.androidSyncMessage ||
            (autoSyncAndroidOta && status.androidSyncNeeded && status.latestAndroid)) && (
            <div className="flex items-center gap-2 rounded-xl border border-[var(--hairline)] bg-emerald-500/8 px-3 py-2 text-[11.5px] text-emerald-700 dark:text-emerald-300">
              {status.androidSyncing ? (
                <Loader2 className="h-3.5 w-3.5 shrink-0 animate-spin" />
              ) : (
                <CheckCircle2 className="h-3.5 w-3.5 shrink-0" />
              )}
              <span>
                {status.androidSyncMessage ??
                  `更新时将顺带同步手机局域网安装包 V${status.latestAndroid?.versionName}`}
              </span>
            </div>
          )}

        {/* Self-replace capability block reason */}
        {isReady && !status.canSelfReplace && status.selfReplaceBlockReason && (
          <div className="rounded-xl border border-amber-500/30 bg-amber-500/10 px-3 py-2 text-[12px] text-amber-700 dark:text-amber-300">
            {status.selfReplaceBlockReason}
          </div>
        )}

        {/* Error Box */}
        {isError && status.error && (
          <div className="rounded-xl border border-rose-500/30 bg-rose-500/10 px-3 py-2.5 text-[12.5px] text-rose-700 dark:text-rose-300">
            {status.error}
          </div>
        )}

        {/* Footer Actions */}
        {phase === 'available' && latest && (
          <AppDialogFooter>
            <AppButton
              size="md"
              material="clear"
              heroVariant="secondary"
              disabled={busyAction !== null}
              onClick={() =>
                void runAction('skip', async () => {
                  await onSkipVersion(latest.version);
                  onOpenChange(false);
                })
              }
            >
              跳过此版
            </AppButton>
            <AppButton
              size="md"
              material="tinted"
              heroVariant="primary"
              disabled={busyAction !== null}
              onClick={() => void runAction('download', onStartDownload)}
              icon={<Download />}
              iconPosition="start"
              className="bg-[#0088ff] text-white dark:bg-[#0091ff]"
            >
              {busyAction === 'download' ? '准备中...' : '立即下载'}
            </AppButton>
          </AppDialogFooter>
        )}

        {(isDownloading || isVerifying) && (
          <AppDialogFooter>
            <AppButton
              size="md"
              material="clear"
              heroVariant="danger-soft"
              disabled={busyAction !== null}
              onClick={() => void runAction('cancel', onCancelDownload)}
              className="text-rose-500"
            >
              取消下载
            </AppButton>
            <AppButton
              size="md"
              material="clear"
              heroVariant="secondary"
              onClick={() => onOpenChange(false)}
            >
              后台下载
            </AppButton>
          </AppDialogFooter>
        )}

        {isReady && status.canSelfReplace && (
          <AppDialogFooter>
            <AppButton
              size="md"
              material="clear"
              heroVariant="secondary"
              disabled={busyAction !== null}
              onClick={() => onOpenChange(false)}
            >
              稍后重启
            </AppButton>
            <AppButton
              size="md"
              material="tinted"
              heroVariant="primary"
              disabled={busyAction !== null}
              onClick={() => void runAction('apply', onApplyUpdate)}
              icon={<RefreshCw />}
              iconPosition="start"
              className="bg-[#0088ff] text-white dark:bg-[#0091ff]"
            >
              {busyAction === 'apply' ? '正在重启...' : '立即重启并更新'}
            </AppButton>
          </AppDialogFooter>
        )}

        {isReady && !status.canSelfReplace && (
          <AppDialogFooter stack={!selfElevated}>
            <AppButton
              size="md"
              material="clear"
              heroVariant="secondary"
              disabled={busyAction !== null}
              onClick={() => onOpenChange(false)}
            >
              关闭
            </AppButton>
            {!selfElevated && (
              <AppButton
                size="md"
                material="clear"
                heroVariant="secondary"
                disabled={busyAction !== null}
                onClick={() => void runAction('admin', onRelaunchAdmin)}
                icon={<Shield />}
                iconPosition="start"
              >
                以管理员权限重启
              </AppButton>
            )}
            <AppButton
              size="md"
              material="tinted"
              heroVariant="primary"
              disabled={busyAction !== null}
              onClick={() => void runAction('export', onExportManual)}
              icon={<FolderDown />}
              iconPosition="start"
              className="bg-[#0088ff] text-white dark:bg-[#0091ff]"
            >
              保存到下载目录
            </AppButton>
          </AppDialogFooter>
        )}

        {isError && (
          <AppDialogFooter stack={status.stagedReady}>
            <AppButton
              size="md"
              material="clear"
              heroVariant="secondary"
              disabled={busyAction !== null}
              onClick={() => onOpenChange(false)}
            >
              关闭
            </AppButton>
            {status.stagedReady && (
              <AppButton
                size="md"
                material="clear"
                heroVariant="secondary"
                disabled={busyAction !== null}
                onClick={() => void runAction('export', onExportManual)}
                icon={<FolderDown />}
                iconPosition="start"
              >
                保存到下载目录
              </AppButton>
            )}
            <AppButton
              size="md"
              material="tinted"
              heroVariant="primary"
              disabled={busyAction !== null}
              onClick={() =>
                void runAction('retry', latest ? onStartDownload : onRetryCheck)
              }
              className="bg-[#0088ff] text-white dark:bg-[#0091ff]"
            >
              {latest ? '重试下载' : '重新检查'}
            </AppButton>
          </AppDialogFooter>
        )}
      </AppDialogContent>
    </AppDialog>
  );
}
