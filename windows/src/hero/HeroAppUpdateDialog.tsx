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
  Alert,
  Button,
  Chip,
  Modal,
  ProgressBar,
  ScrollShadow,
  Surface,
} from '@heroui/react';
import type { AppUpdateStatus } from '@/types';

interface HeroAppUpdateDialogProps {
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

export function HeroAppUpdateDialog({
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
}: HeroAppUpdateDialogProps) {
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

  const iconTone = isReady
    ? 'bg-success-soft text-success-soft-foreground'
    : isError
      ? 'bg-danger-soft text-danger-soft-foreground'
      : 'bg-accent-soft text-accent';

  const iconNode = (() => {
    if (isDownloading || isVerifying || isInstalling) {
      return <Loader2 className="size-5 animate-spin" />;
    }
    if (isReady) return <CheckCircle2 className="size-5" />;
    if (isError) return <AlertTriangle className="size-5" />;
    return <Sparkles className="size-5" />;
  })();

  return (
    <Modal.Backdrop
      isOpen={open}
      onOpenChange={(next) => {
        if (isInstalling) return;
        onOpenChange(next);
      }}
      variant="blur"
    >
      <Modal.Container placement="center" scroll="inside">
        <Modal.Dialog className="w-[min(30rem,calc(100vw-2rem))] max-w-none">
          {!isInstalling && <Modal.CloseTrigger />}

          <Modal.Header className="gap-3">
            <div className="flex items-center justify-between pr-6">
              <Modal.Icon className={iconTone}>{iconNode}</Modal.Icon>
              {latest && (
                <Chip size="sm" variant="soft" color="default" className="font-mono text-xs">
                  V{status.currentVersion} → V{latest.version}
                </Chip>
              )}
            </div>
            <div>
              <Modal.Heading>{title}</Modal.Heading>
              {latest && (
                <div className="mt-1 flex min-h-5 flex-wrap items-center gap-2 text-xs text-muted">
                  <span className="font-mono">{formatBytes(latest.sizeBytes)}</span>
                  {status.publishedAt && <span>· {status.publishedAt}</span>}
                  {status.stagedReady && !isDownloading && !isVerifying && (
                    <Chip size="sm" variant="soft" color="success">
                      已校验缓存
                    </Chip>
                  )}
                </div>
              )}
            </div>
          </Modal.Header>

          <Modal.Body className="space-y-3">
            {status.changelog.length > 0 && !isInstalling && (
              <Surface variant="secondary" className="rounded-xl p-0">
                <ScrollShadow className="max-h-44 space-y-1.5 px-3.5 py-3 text-[12.5px] leading-relaxed text-foreground">
                  {status.changelog.map((line, idx) => (
                    <div key={idx} className="flex items-start gap-2">
                      <span className="mt-2 size-1.5 shrink-0 rounded-full bg-accent" />
                      <span>{line}</span>
                    </div>
                  ))}
                </ScrollShadow>
              </Surface>
            )}

            {(isDownloading || isVerifying) && (
              <Surface variant="secondary" className="space-y-2 rounded-xl px-3.5 py-3">
                <ProgressBar
                  aria-label="更新下载进度"
                  value={isVerifying ? undefined : status.percent}
                  isIndeterminate={isVerifying}
                  color={isVerifying ? 'success' : 'accent'}
                  size="sm"
                  className="w-full"
                >
                  <ProgressBar.Track>
                    <ProgressBar.Fill />
                  </ProgressBar.Track>
                </ProgressBar>
                <div className="flex items-center justify-between font-mono text-xs text-muted tabular-nums">
                  {isVerifying ? (
                    <span>正在核对 SHA-256 与文件完整性…</span>
                  ) : (
                    <>
                      <span>
                        {formatBytes(status.downloadedBytes)} / {formatBytes(status.totalBytes)}
                        {status.speedBps > 0 ? ` · ${formatBytes(status.speedBps)}/s` : ''}
                      </span>
                      <span className="font-semibold text-foreground">{status.percent}%</span>
                    </>
                  )}
                </div>
              </Surface>
            )}

            {!isError &&
              (status.androidSyncing ||
                status.androidSyncMessage ||
                (autoSyncAndroidOta && status.androidSyncNeeded && status.latestAndroid)) && (
                <Alert status="success">
                  <Alert.Indicator>
                    {status.androidSyncing ? (
                      <Loader2 className="size-4 animate-spin" />
                    ) : (
                      <CheckCircle2 className="size-4" />
                    )}
                  </Alert.Indicator>
                  <Alert.Content>
                    <Alert.Description className="text-xs">
                      {status.androidSyncMessage ??
                        `更新时将顺带同步手机局域网安装包 V${status.latestAndroid?.versionName}`}
                    </Alert.Description>
                  </Alert.Content>
                </Alert>
              )}

            {isReady && !status.canSelfReplace && status.selfReplaceBlockReason && (
              <Alert status="warning">
                <Alert.Indicator />
                <Alert.Content>
                  <Alert.Description className="text-xs">
                    {status.selfReplaceBlockReason}
                  </Alert.Description>
                </Alert.Content>
              </Alert>
            )}

            {isError && status.error && (
              <Alert status="danger">
                <Alert.Indicator />
                <Alert.Content>
                  <Alert.Description className="text-xs">{status.error}</Alert.Description>
                </Alert.Content>
              </Alert>
            )}
          </Modal.Body>

          {phase === 'available' && latest && (
            <Modal.Footer>
              <Button
                variant="secondary"
                isDisabled={busyAction !== null}
                onPress={() =>
                  void runAction('skip', async () => {
                    await onSkipVersion(latest.version);
                    onOpenChange(false);
                  })
                }
              >
                跳过此版
              </Button>
              <Button
                variant="primary"
                isPending={busyAction === 'download'}
                isDisabled={busyAction !== null && busyAction !== 'download'}
                onPress={() => void runAction('download', onStartDownload)}
                className="[&_svg]:size-4"
              >
                <Download />
                {busyAction === 'download' ? '准备中...' : '立即下载'}
              </Button>
            </Modal.Footer>
          )}

          {(isDownloading || isVerifying) && (
            <Modal.Footer>
              <Button
                variant="danger-soft"
                isDisabled={busyAction !== null}
                onPress={() => void runAction('cancel', onCancelDownload)}
              >
                取消下载
              </Button>
              <Button variant="secondary" onPress={() => onOpenChange(false)}>
                后台下载
              </Button>
            </Modal.Footer>
          )}

          {isReady && status.canSelfReplace && (
            <Modal.Footer>
              <Button
                variant="secondary"
                isDisabled={busyAction !== null}
                onPress={() => onOpenChange(false)}
              >
                稍后重启
              </Button>
              <Button
                variant="primary"
                isPending={busyAction === 'apply'}
                isDisabled={busyAction !== null && busyAction !== 'apply'}
                onPress={() => void runAction('apply', onApplyUpdate)}
                className="[&_svg]:size-4"
              >
                <RefreshCw />
                {busyAction === 'apply' ? '正在重启...' : '立即重启并更新'}
              </Button>
            </Modal.Footer>
          )}

          {isReady && !status.canSelfReplace && (
            <Modal.Footer className={!selfElevated ? 'flex-col' : undefined}>
              <Button
                variant="secondary"
                fullWidth={!selfElevated}
                isDisabled={busyAction !== null}
                onPress={() => onOpenChange(false)}
              >
                关闭
              </Button>
              {!selfElevated && (
                <Button
                  variant="secondary"
                  fullWidth
                  isDisabled={busyAction !== null}
                  onPress={() => void runAction('admin', onRelaunchAdmin)}
                  className="[&_svg]:size-4"
                >
                  <Shield />
                  以管理员权限重启
                </Button>
              )}
              <Button
                variant="primary"
                fullWidth={!selfElevated}
                isDisabled={busyAction !== null}
                onPress={() => void runAction('export', onExportManual)}
                className="[&_svg]:size-4"
              >
                <FolderDown />
                保存到下载目录
              </Button>
            </Modal.Footer>
          )}

          {isError && (
            <Modal.Footer className={status.stagedReady ? 'flex-col' : undefined}>
              <Button
                variant="secondary"
                fullWidth={status.stagedReady}
                isDisabled={busyAction !== null}
                onPress={() => onOpenChange(false)}
              >
                关闭
              </Button>
              {status.stagedReady && (
                <Button
                  variant="secondary"
                  fullWidth
                  isDisabled={busyAction !== null}
                  onPress={() => void runAction('export', onExportManual)}
                  className="[&_svg]:size-4"
                >
                  <FolderDown />
                  保存到下载目录
                </Button>
              )}
              <Button
                variant="primary"
                fullWidth={status.stagedReady}
                isDisabled={busyAction !== null}
                onPress={() =>
                  void runAction('retry', latest ? onStartDownload : onRetryCheck)
                }
              >
                {latest ? '重试下载' : '重新检查'}
              </Button>
            </Modal.Footer>
          )}
        </Modal.Dialog>
      </Modal.Container>
    </Modal.Backdrop>
  );
}
