import { useEffect, useState } from 'react';
import {
  ArrowDownLeft,
  ArrowUpRight,
  ExternalLink,
  File as FileIcon,
  FolderOpen,
  Image as ImageIcon,
  Send,
  Trash2,
} from 'lucide-react';
import {
  Button,
  Card,
  Chip,
  Input,
  Label,
  ProgressBar,
  Separator,
  Surface,
  Switch,
  Tooltip,
  type ChipProps,
} from '@heroui/react';
import { notify } from '@/lib/notify';
import type {
  FileTransferConfig,
  FileTransferItem,
  FileTransferProgress,
  FileTransferState,
  PairedDevice,
} from '@/types';

interface HeroFileTransferViewProps {
  fileTransfer: FileTransferState;
  activeTransfers: FileTransferProgress[];
  onlineDevices: PairedDevice[];
  onSaveConfig: (next: FileTransferConfig) => Promise<void>;
  onChooseAndSendFiles: () => Promise<void>;
  onChooseDownloadDir: () => Promise<void>;
  onOpenDownloadDir: () => Promise<void>;
  onToggleSendTo: (install: boolean) => Promise<void>;
  onResendBatch: (batchId: string) => Promise<void>;
  onOpenItem: (id: string) => Promise<void>;
  onRevealItem: (id: string) => Promise<void>;
  onDeleteItem: (id: string) => Promise<void>;
  onClearHistory: () => Promise<void>;
}

function formatBytes(bytes: number): string {
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
  if (bytes < 1024 * 1024 * 1024) return `${(bytes / (1024 * 1024)).toFixed(2)} MB`;
  return `${(bytes / (1024 * 1024 * 1024)).toFixed(2)} GB`;
}

function formatTime(ts: number): string {
  const diffSec = Math.max(0, Math.floor((Date.now() - ts) / 1000));
  if (diffSec < 60) return '刚刚';
  if (diffSec < 3600) return `${Math.floor(diffSec / 60)} 分钟前`;
  if (diffSec < 86400) return `${Math.floor(diffSec / 3600)} 小时前`;
  return new Date(ts).toLocaleString();
}

function statusChipInfo(status: FileTransferItem['status']): {
  label: string;
  color: NonNullable<ChipProps['color']>;
} {
  switch (status) {
    case 'completed':
      return { label: '已完成', color: 'success' };
    case 'pending':
      return { label: '待接收', color: 'accent' };
    case 'queued':
      return { label: '待重连', color: 'warning' };
    case 'rejected':
      return { label: '已忽略', color: 'default' };
    case 'expired':
      return { label: '已失效', color: 'default' };
    case 'failed':
      return { label: '失败', color: 'danger' };
  }
}

function modeLabel(mode: FileTransferItem['mode']): string {
  switch (mode) {
    case 'copy_offer':
      return '复制待收';
    case 'drag_push':
      return '拖拽发送';
    case 'phone_upload':
      return '手机发来';
  }
}

function TransferProgressStrip({
  progress,
  tone,
  showPeer = false,
}: {
  progress: FileTransferProgress;
  tone: 'incoming' | 'outgoing';
  showPeer?: boolean;
}) {
  const hasTotal = progress.totalBytes > 0;
  const pct = hasTotal
    ? Math.min(100, Math.max(0, (progress.bytesTransferred / progress.totalBytes) * 100))
    : null;

  return (
    <div className="space-y-1.5 pt-1">
      <ProgressBar
        aria-label={progress.fileName}
        value={pct ?? undefined}
        isIndeterminate={pct === null}
        color={tone === 'incoming' ? 'success' : 'accent'}
        size="sm"
        className="w-full"
      >
        <ProgressBar.Track>
          <ProgressBar.Fill />
        </ProgressBar.Track>
      </ProgressBar>
      <div className="flex items-center justify-between gap-2 text-[11px]">
        <span className="truncate font-mono text-muted tabular-nums">
          {showPeer && progress.peerDeviceName ? `→ ${progress.peerDeviceName} · ` : ''}
          {formatBytes(progress.bytesTransferred)}
          {hasTotal ? ` / ${formatBytes(progress.totalBytes)}` : ''}
          {progress.speedBps > 0 ? ` · ${formatBytes(progress.speedBps)}/s` : ''}
        </span>
        <span
          className={`shrink-0 font-mono font-medium tabular-nums ${
            tone === 'incoming' ? 'text-success' : 'text-accent'
          }`}
        >
          {pct !== null ? `${Math.round(pct)}%` : '传输中'}
        </span>
      </div>
    </div>
  );
}

export function HeroFileTransferView({
  fileTransfer,
  activeTransfers,
  onlineDevices,
  onSaveConfig,
  onChooseAndSendFiles,
  onChooseDownloadDir,
  onOpenDownloadDir,
  onToggleSendTo,
  onResendBatch,
  onOpenItem,
  onRevealItem,
  onDeleteItem,
  onClearHistory,
}: HeroFileTransferViewProps) {
  const cfg = fileTransfer.config;
  const [thresholdInput, setThresholdInput] = useState(String(cfg.autoReceiveMaxMb));
  const [busyId, setBusyId] = useState<string | null>(null);
  const [togglingSendTo, setTogglingSendTo] = useState(false);

  const itemIds = new Set(fileTransfer.items.map((item) => item.id));
  const incomingActive = activeTransfers.filter(
    (t) => t.direction === 'phone_to_pc' && !itemIds.has(t.itemId),
  );
  const outgoingByItemId = new Map<string, FileTransferProgress[]>();
  for (const t of activeTransfers) {
    if (t.direction === 'pc_to_phone') {
      const list = outgoingByItemId.get(t.itemId);
      if (list) list.push(t);
      else outgoingByItemId.set(t.itemId, [t]);
    }
  }

  useEffect(() => {
    setThresholdInput(String(cfg.autoReceiveMaxMb));
  }, [cfg.autoReceiveMaxMb]);

  const updateConfig = async (patch: Partial<FileTransferConfig>) => {
    try {
      await onSaveConfig({ ...cfg, ...patch });
    } catch (e) {
      notify.error(String(e));
    }
  };

  const commitThreshold = async () => {
    const parsed = Math.round(Number(thresholdInput));
    if (!Number.isFinite(parsed) || parsed < 1) {
      setThresholdInput(String(cfg.autoReceiveMaxMb));
      notify.error('自动接收阈值需为 1–4096 MB 之间的整数');
      return;
    }
    const clamped = Math.min(4096, Math.max(1, parsed));
    setThresholdInput(String(clamped));
    if (clamped !== cfg.autoReceiveMaxMb) {
      await updateConfig({ autoReceiveMaxMb: clamped });
      notify.success(`自动接收阈值已设为 ${clamped} MB`);
    }
  };

  const handleToggleSendTo = async (next: boolean) => {
    setTogglingSendTo(true);
    try {
      await onToggleSendTo(next);
      notify.success(next ? '已添加到资源管理器「发送到」菜单' : '已移除「发送到」快捷方式');
    } catch (e) {
      notify.error(String(e));
    } finally {
      setTogglingSendTo(false);
    }
  };

  const runItemAction = async (id: string, fn: () => Promise<void>) => {
    setBusyId(id);
    try {
      await fn();
    } catch (e) {
      notify.error(String(e));
    } finally {
      setBusyId(null);
    }
  };

  return (
    <div className="space-y-5">
      {/* File Transfer Settings Card */}
      <Card className="p-5">
        <Card.Header className="min-h-8 flex-row items-center justify-between gap-3">
          <div className="flex min-w-0 items-center gap-2.5">
            <Card.Title className="shrink-0 text-[15px]">双向文件传输</Card.Title>
            <Chip size="sm" variant="soft" color={cfg.enabled ? 'success' : 'default'} className="shrink-0 whitespace-nowrap">
              {cfg.enabled ? '已开启' : '已暂停'}
            </Chip>
          </div>

          <div className="flex shrink-0 items-center gap-2">
            <Button
              size="sm"
              variant="primary"
              isDisabled={!cfg.enabled}
              onPress={() => void onChooseAndSendFiles().catch((e) => notify.error(String(e)))}
              className="[&_svg]:size-3.5"
            >
              <Send />
              选择文件发送
            </Button>
            <Button
              size="sm"
              variant="secondary"
              onPress={() => void onOpenDownloadDir().catch((e) => notify.error(String(e)))}
              className="[&_svg]:size-3.5"
            >
              <FolderOpen />
              接收目录
            </Button>
            {fileTransfer.items.length > 0 && (
              <Button
                size="sm"
                variant="danger-soft"
                onPress={() =>
                  void onClearHistory()
                    .then(() => notify.info('已清空传输记录'))
                    .catch((e) => notify.error(String(e)))
                }
                className="[&_svg]:size-3.5"
              >
                <Trash2 />
                清空记录
              </Button>
            )}
          </div>
        </Card.Header>

        <Card.Content className="space-y-4 pt-2">
          <div className="grid grid-cols-1 gap-3.5 md:grid-cols-3">
            <Switch
              size="sm"
              isSelected={cfg.enabled}
              onChange={(enabled) => void updateConfig({ enabled })}
            >
              <Switch.Content className="gap-2.5 text-[13px]">
                <Switch.Control>
                  <Switch.Thumb />
                </Switch.Control>
                总开关
              </Switch.Content>
            </Switch>

            <Switch
              size="sm"
              isSelected={cfg.autoOfferClipboardFiles}
              isDisabled={!cfg.enabled}
              onChange={(autoOfferClipboardFiles) =>
                void updateConfig({ autoOfferClipboardFiles })
              }
            >
              <Switch.Content className="gap-2.5 text-[13px]">
                <Switch.Control>
                  <Switch.Thumb />
                </Switch.Control>
                复制文件推送待收卡片
              </Switch.Content>
            </Switch>

            <Switch
              size="sm"
              isSelected={fileTransfer.sendToInstalled}
              isDisabled={togglingSendTo}
              onChange={(v) => void handleToggleSendTo(v)}
            >
              <Switch.Content className="gap-2.5 text-[13px]">
                <Switch.Control>
                  <Switch.Thumb />
                </Switch.Control>
                右键「发送到 → Muse Helm」
              </Switch.Content>
            </Switch>
          </div>

          <Separator />

          <div className="flex min-h-8 flex-wrap items-center justify-between gap-4">
            <div className="flex items-center gap-2.5">
              <Label className="text-xs text-muted">拖拽自动接收阈值（LAN/USB）</Label>
              <Input
                variant="secondary"
                type="number"
                min={1}
                max={4096}
                value={thresholdInput}
                onChange={(e) => setThresholdInput(e.target.value)}
                onBlur={() => void commitThreshold()}
                onKeyDown={(e) => {
                  if (e.key === 'Enter') void commitThreshold();
                }}
                className="h-8 w-20 font-mono text-xs tabular-nums"
              />
              <span className="text-xs text-muted">MB</span>
            </div>

            <div className="flex min-w-0 items-center gap-2">
              <Tooltip>
                <Tooltip.Trigger className="min-w-0 max-w-[240px]">
                  <Surface
                    variant="secondary"
                    className="max-w-full truncate rounded-lg px-2.5 py-1.5 font-mono text-[11.5px] text-muted"
                  >
                    {fileTransfer.effectiveDownloadDir}
                  </Surface>
                </Tooltip.Trigger>
                <Tooltip.Content>{fileTransfer.effectiveDownloadDir}</Tooltip.Content>
              </Tooltip>
              <Button
                size="sm"
                variant="secondary"
                onPress={() => void onChooseDownloadDir().catch((e) => notify.error(String(e)))}
              >
                更改
              </Button>
              {cfg.downloadDir.trim() !== '' && (
                <Button
                  size="sm"
                  variant="tertiary"
                  onPress={() => void updateConfig({ downloadDir: '' })}
                >
                  默认
                </Button>
              )}
            </div>
          </div>
        </Card.Content>
      </Card>

      {/* Transfer Records Card */}
      <Card className="p-5">
        <Card.Header className="min-h-7 flex-row items-center justify-between gap-3">
          <div className="flex min-w-0 items-center gap-2.5">
            <Card.Title className="shrink-0 text-[15px]">
              传输记录
              <span className="ml-1.5 font-mono text-xs font-normal text-muted tabular-nums">
                {fileTransfer.items.length}/{cfg.maxHistory}
              </span>
            </Card.Title>
            {activeTransfers.length > 0 && (
              <Chip size="sm" variant="soft" color="accent" className="shrink-0 gap-1.5 whitespace-nowrap">
                <span className="size-1.5 animate-pulse rounded-full bg-accent" />
                {activeTransfers.length} 项传输中
              </Chip>
            )}
          </div>
          <span className="shrink-0 text-xs text-muted">拖入窗口任意位置即可直接发送</span>
        </Card.Header>

        <Card.Content className="pt-2">
          {incomingActive.length === 0 && fileTransfer.items.length === 0 ? (
            <Surface
              variant="secondary"
              className="rounded-xl py-10 text-center text-[13px] text-muted"
            >
              复制或拖入文件即可发送至手机，手机分享的文件也会显示在此处
            </Surface>
          ) : (
            <div className="space-y-2.5">
              {incomingActive.map((transfer) => {
                const isImage = transfer.mimeType.startsWith('image/');
                return (
                  <Surface
                    key={transfer.itemId}
                    variant="secondary"
                    className="flex items-start gap-3 rounded-xl p-3.5 ring-1 ring-success/40"
                  >
                    <div className="mt-0.5 flex size-9 shrink-0 items-center justify-center rounded-xl bg-success-soft text-success-soft-foreground">
                      {isImage ? (
                        <ImageIcon className="size-4" />
                      ) : (
                        <FileIcon className="size-4" />
                      )}
                    </div>

                    <div className="min-w-0 flex-1 space-y-1.5">
                      <div className="truncate text-[13.5px] font-medium text-foreground">
                        {transfer.fileName}
                      </div>
                      <div className="flex h-6 min-w-0 flex-nowrap items-center gap-1.5 overflow-hidden whitespace-nowrap text-[11.5px] text-muted">
                        <Chip size="sm" variant="soft" color="default" className="shrink-0 gap-1">
                          <ArrowDownLeft className="size-3 text-success" />
                          {modeLabel(transfer.mode)}
                        </Chip>
                        <Chip size="sm" variant="soft" color="success" className="shrink-0">
                          接收中
                        </Chip>
                        {transfer.totalBytes > 0 && (
                          <span className="shrink-0 font-mono tabular-nums">
                            {formatBytes(transfer.totalBytes)}
                          </span>
                        )}
                        <span className="min-w-0 truncate">{transfer.peerDeviceName}</span>
                      </div>
                      <TransferProgressStrip progress={transfer} tone="incoming" />
                    </div>
                  </Surface>
                );
              })}

              {fileTransfer.items.map((item) => {
                const activeList = outgoingByItemId.get(item.id) ?? [];
                const isActivelySending = activeList.length > 0;
                const badge = isActivelySending
                  ? { label: '发送中', color: 'accent' as const }
                  : statusChipInfo(item.status);
                const isIncoming = item.direction === 'phone_to_pc';
                const isBusy = busyId === item.id;
                const isImage = item.mimeType.startsWith('image/');

                return (
                  <Surface
                    key={item.id}
                    variant="secondary"
                    className={`flex items-start justify-between gap-3 rounded-xl p-3.5 transition-colors ${
                      isActivelySending
                        ? 'ring-1 ring-accent/40'
                        : 'hover:bg-surface-tertiary/75'
                    }`}
                  >
                    <div className="flex min-w-0 flex-1 items-start gap-3">
                      <div
                        className={`mt-0.5 flex size-9 shrink-0 items-center justify-center rounded-xl ${
                          isIncoming
                            ? 'bg-success-soft text-success-soft-foreground'
                            : 'bg-accent-soft text-accent'
                        }`}
                      >
                        {isImage ? (
                          <ImageIcon className="size-4" />
                        ) : (
                          <FileIcon className="size-4" />
                        )}
                      </div>

                      <div className="min-w-0 flex-1 space-y-1.5">
                        <div className="truncate text-[13.5px] font-medium text-foreground">
                          {item.fileName}
                        </div>
                        <div className="flex h-6 min-w-0 flex-nowrap items-center gap-1.5 overflow-hidden whitespace-nowrap text-[11.5px] text-muted">
                          <Chip size="sm" variant="soft" color="default" className="shrink-0 gap-1">
                            {isIncoming ? (
                              <ArrowDownLeft className="size-3 text-success" />
                            ) : (
                              <ArrowUpRight className="size-3 text-accent" />
                            )}
                            {modeLabel(item.mode)}
                          </Chip>
                          <Chip size="sm" variant="soft" color={badge.color} className="shrink-0">
                            {badge.label}
                          </Chip>
                          <span className="shrink-0 font-mono tabular-nums">
                            {formatBytes(item.sizeBytes)}
                          </span>
                          <span className="min-w-0 truncate">{item.sourceDeviceName}</span>
                          <span className="shrink-0">{formatTime(item.createdAt)}</span>
                        </div>

                        {isActivelySending && (
                          <div className="space-y-1.5">
                            {activeList.map((progress) => (
                              <TransferProgressStrip
                                key={progress.transferId}
                                progress={progress}
                                tone="outgoing"
                                showPeer={Boolean(progress.peerDeviceName)}
                              />
                            ))}
                          </div>
                        )}

                        {item.error && !isActivelySending && (
                          <div className="text-xs text-danger">{item.error}</div>
                        )}
                      </div>
                    </div>

                    <div className="flex shrink-0 items-center gap-1">
                      {!isIncoming &&
                        !isActivelySending &&
                        (item.status === 'pending' || item.status === 'queued') &&
                        onlineDevices.length > 0 && (
                          <Button
                            size="sm"
                            variant="secondary"
                            isDisabled={isBusy}
                            onPress={() =>
                              void runItemAction(item.id, () => onResendBatch(item.batchId))
                            }
                            className="[&_svg]:size-3.5"
                          >
                            <Send />
                            推送
                          </Button>
                        )}
                      <Tooltip>
                        <Button
                          isIconOnly
                          size="sm"
                          variant="ghost"
                          isDisabled={isBusy}
                          aria-label="打开文件"
                          onPress={() =>
                            void runItemAction(item.id, () => onOpenItem(item.id))
                          }
                          className="text-muted hover:text-foreground [&_svg]:size-3.5"
                        >
                          <ExternalLink />
                        </Button>
                        <Tooltip.Content>打开文件</Tooltip.Content>
                      </Tooltip>
                      <Tooltip>
                        <Button
                          isIconOnly
                          size="sm"
                          variant="ghost"
                          isDisabled={isBusy}
                          aria-label="打开所在文件夹"
                          onPress={() =>
                            void runItemAction(item.id, () => onRevealItem(item.id))
                          }
                          className="text-muted hover:text-foreground [&_svg]:size-3.5"
                        >
                          <FolderOpen />
                        </Button>
                        <Tooltip.Content>所在文件夹</Tooltip.Content>
                      </Tooltip>
                      <Tooltip>
                        <Button
                          isIconOnly
                          size="sm"
                          variant="ghost"
                          isDisabled={isBusy}
                          aria-label="删除记录"
                          onPress={() =>
                            void runItemAction(item.id, () => onDeleteItem(item.id))
                          }
                          className="text-muted hover:text-danger [&_svg]:size-3.5"
                        >
                          <Trash2 />
                        </Button>
                        <Tooltip.Content>删除记录</Tooltip.Content>
                      </Tooltip>
                    </div>
                  </Surface>
                );
              })}
            </div>
          )}
        </Card.Content>
      </Card>
    </div>
  );
}
