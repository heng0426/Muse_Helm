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
  Upload,
} from 'lucide-react';
import { GlassButton } from '@/components/liquid-glass/glass-button';
import { GlassInput } from '@/components/liquid-glass/glass-input';
import { Switch } from '@/components/liquid-glass/controls/Switch';
import { toast } from '@/components/liquid-glass/glass-toast';
import type {
  FileTransferConfig,
  FileTransferItem,
  FileTransferProgress,
  FileTransferState,
  PairedDevice,
} from '@/types';

interface FileTransferViewProps {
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

function statusBadge(status: FileTransferItem['status']): { label: string; cls: string } {
  switch (status) {
    case 'completed':
      return { label: '已完成', cls: 'bg-emerald-500/15 text-emerald-600 dark:text-emerald-400' };
    case 'pending':
      return { label: '待接收', cls: 'bg-sky-500/15 text-sky-600 dark:text-sky-400' };
    case 'queued':
      return { label: '待重连', cls: 'bg-amber-500/15 text-amber-600 dark:text-amber-400' };
    case 'rejected':
      return { label: '已忽略', cls: 'bg-slate-500/15 text-[var(--text-muted)]' };
    case 'expired':
      return { label: '已失效', cls: 'bg-slate-500/15 text-[var(--text-muted)]' };
    case 'failed':
      return { label: '失败', cls: 'bg-rose-500/15 text-rose-600 dark:text-rose-400' };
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

function TransferProgressBar({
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
  const fillCls =
    tone === 'incoming'
      ? 'bg-emerald-500 dark:bg-emerald-400'
      : 'bg-[#007AFF] dark:bg-[#0A84FF]';
  const pctCls =
    tone === 'incoming'
      ? 'text-emerald-600 dark:text-emerald-400'
      : 'text-[#007AFF] dark:text-[#60A5FA]';

  return (
    <div className="space-y-1 pt-0.5">
      <div className="h-1.5 w-full overflow-hidden rounded-full bg-black/10 dark:bg-white/10">
        {pct !== null ? (
          <div
            className={`h-full rounded-full transition-[width] duration-150 ease-out ${fillCls}`}
            style={{ width: `${pct}%` }}
          />
        ) : (
          <div className={`h-full w-2/5 animate-pulse rounded-full ${fillCls}`} />
        )}
      </div>
      <div className="flex items-center justify-between gap-2 text-[11px]">
        <span className="truncate font-mono tabular-nums text-[var(--text-muted)]">
          {showPeer && progress.peerDeviceName ? `→ ${progress.peerDeviceName} · ` : ''}
          {formatBytes(progress.bytesTransferred)}
          {hasTotal ? ` / ${formatBytes(progress.totalBytes)}` : ''}
          {progress.speedBps > 0 ? ` · ${formatBytes(progress.speedBps)}/s` : ''}
        </span>
        <span className={`shrink-0 font-mono font-medium tabular-nums ${pctCls}`}>
          {pct !== null ? `${Math.round(pct)}%` : '传输中'}
        </span>
      </div>
    </div>
  );
}

export function FileTransferView({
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
}: FileTransferViewProps) {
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
      toast.error(String(e));
    }
  };

  const commitThreshold = async () => {
    const parsed = Math.round(Number(thresholdInput));
    if (!Number.isFinite(parsed) || parsed < 1) {
      setThresholdInput(String(cfg.autoReceiveMaxMb));
      toast.error('自动接收阈值需为 1–4096 MB 之间的整数');
      return;
    }
    const clamped = Math.min(4096, Math.max(1, parsed));
    setThresholdInput(String(clamped));
    if (clamped !== cfg.autoReceiveMaxMb) {
      await updateConfig({ autoReceiveMaxMb: clamped });
      toast.success(`自动接收阈值已设为 ${clamped} MB`);
    }
  };

  const handleToggleSendTo = async (next: boolean) => {
    setTogglingSendTo(true);
    try {
      await onToggleSendTo(next);
      toast.success(next ? '已添加到资源管理器「发送到」菜单' : '已移除「发送到」快捷方式');
    } catch (e) {
      toast.error(String(e));
    } finally {
      setTogglingSendTo(false);
    }
  };

  const runItemAction = async (id: string, fn: () => Promise<void>) => {
    setBusyId(id);
    try {
      await fn();
    } catch (e) {
      toast.error(String(e));
    } finally {
      setBusyId(null);
    }
  };

  return (
    <div className="space-y-4">
      <div className="space-y-4 rounded-2xl border border-[var(--hairline)] bg-[var(--surface-card)] p-5">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="flex items-center gap-2.5">
            <Upload className="h-4 w-4 text-[var(--accent)]" />
            <span className="text-[14px] font-semibold">双向文件传输</span>
            <span
              className={`rounded-full px-2 py-0.5 text-[11px] font-medium ${
                cfg.enabled
                  ? 'bg-emerald-500/15 text-emerald-600 dark:text-emerald-400'
                  : 'bg-slate-500/15 text-[var(--text-muted)]'
              }`}
            >
              {cfg.enabled ? '已开启' : '已暂停'}
            </span>
          </div>

          <div className="flex flex-wrap items-center gap-2">
            <GlassButton
              size="sm"
              material="tinted"
              disabled={!cfg.enabled}
              onClick={() => void onChooseAndSendFiles().catch((e) => toast.error(String(e)))}
              icon={<Send />}
              iconPosition="start"
              className="bg-[#007AFF] text-white dark:bg-[#0A84FF]"
            >
              选择文件发送
            </GlassButton>
            <GlassButton
              size="sm"
              onClick={() => void onOpenDownloadDir().catch((e) => toast.error(String(e)))}
              icon={<FolderOpen />}
              iconPosition="start"
            >
              接收目录
            </GlassButton>
            {fileTransfer.items.length > 0 && (
              <GlassButton
                size="sm"
                onClick={() =>
                  void onClearHistory()
                    .then(() => toast.info('已清空传输记录'))
                    .catch((e) => toast.error(String(e)))
                }
                icon={<Trash2 className="text-rose-500" />}
                iconPosition="start"
              >
                清空记录
              </GlassButton>
            )}
          </div>
        </div>

        <div className="grid grid-cols-1 gap-4 pt-1 md:grid-cols-3">
          <Switch
            size="sm"
            color="#007AFF"
            checked={cfg.enabled}
            onChange={(enabled) => void updateConfig({ enabled })}
            label="总开关"
          />
          <Switch
            size="sm"
            color="#10B981"
            checked={cfg.autoOfferClipboardFiles}
            disabled={!cfg.enabled}
            onChange={(autoOfferClipboardFiles) =>
              void updateConfig({ autoOfferClipboardFiles })
            }
            label="复制文件推送待收卡片"
          />
          <Switch
            size="sm"
            color="#5E5CE6"
            checked={fileTransfer.sendToInstalled}
            disabled={togglingSendTo}
            onChange={(v) => void handleToggleSendTo(v)}
            label="右键「发送到 → Muse Helm」"
          />
        </div>

        <div className="flex flex-wrap items-center justify-between gap-3 border-t border-[var(--hairline)] pt-3 text-[12.5px]">
          <div className="flex items-center gap-2">
            <span className="shrink-0 text-[var(--text-muted)]">
              拖拽自动接收阈值（LAN/USB）
            </span>
            <div className="w-24">
              <GlassInput
                size="sm"
                type="number"
                min={1}
                max={4096}
                value={thresholdInput}
                onValueChange={setThresholdInput}
                onBlur={() => void commitThreshold()}
                onKeyDown={(e) => {
                  if (e.key === 'Enter') void commitThreshold();
                }}
              />
            </div>
            <span className="text-[var(--text-muted)]">MB</span>
          </div>

          <div className="flex min-w-0 items-center gap-2">
            <span
              className="max-w-[300px] truncate rounded-lg bg-black/5 px-2.5 py-1 font-mono text-[11.5px] text-[var(--text-muted)] dark:bg-white/10"
              title={fileTransfer.effectiveDownloadDir}
            >
              {fileTransfer.effectiveDownloadDir}
            </span>
            <GlassButton
              size="sm"
              onClick={() => void onChooseDownloadDir().catch((e) => toast.error(String(e)))}
            >
              更改
            </GlassButton>
            {cfg.downloadDir.trim() !== '' && (
              <GlassButton
                size="sm"
                onClick={() => void updateConfig({ downloadDir: '' })}
              >
                默认
              </GlassButton>
            )}
          </div>
        </div>
      </div>

      <div className="space-y-3 rounded-2xl border border-[var(--hairline)] bg-[var(--surface-card)] p-5">
        <div className="flex items-center justify-between gap-3">
          <div className="flex items-center gap-2">
            <span className="text-[14px] font-semibold">
              传输记录（{fileTransfer.items.length}/{cfg.maxHistory}）
            </span>
            {activeTransfers.length > 0 && (
              <span className="inline-flex items-center gap-1.5 rounded-full bg-[#007AFF]/12 px-2 py-0.5 text-[11px] font-medium text-[#007AFF] dark:bg-[#0A84FF]/20 dark:text-[#60A5FA]">
                <span className="h-1.5 w-1.5 animate-pulse rounded-full bg-current" />
                {activeTransfers.length} 项传输中
              </span>
            )}
          </div>
          <span className="text-[11.5px] text-[var(--text-muted)]">
            任意页面可直接拖入文件发送
          </span>
        </div>

        {incomingActive.length === 0 && fileTransfer.items.length === 0 ? (
          <div className="py-12 text-center text-[13px] text-[var(--text-muted)]">
            复制电脑文件（不默认发送）或直接拖入窗口发送，手机分享的文件也会出现在这里
          </div>
        ) : (
          <div className="space-y-2.5">
            {incomingActive.map((transfer) => {
              const isImage = transfer.mimeType.startsWith('image/');
              return (
                <div
                  key={transfer.itemId}
                  className="flex items-start justify-between gap-3 rounded-2xl border border-emerald-500/45 bg-emerald-500/[0.04] p-3.5 transition dark:border-emerald-400/45 dark:bg-emerald-400/[0.06]"
                >
                  <div className="flex min-w-0 flex-1 items-start gap-3">
                    <div className="mt-0.5 flex h-9 w-9 shrink-0 items-center justify-center rounded-xl bg-emerald-500/12 text-emerald-600 dark:text-emerald-400">
                      {isImage ? (
                        <ImageIcon className="h-4 w-4" />
                      ) : (
                        <FileIcon className="h-4 w-4" />
                      )}
                    </div>

                    <div className="min-w-0 flex-1 space-y-1.5">
                      <div className="truncate text-[13.5px] font-medium text-[var(--text-primary)]">
                        {transfer.fileName}
                      </div>
                      <div className="flex flex-wrap items-center gap-2 text-[11px] text-[var(--text-muted)]">
                        <span className="inline-flex items-center gap-1 rounded-full bg-black/5 px-2 py-0.5 dark:bg-white/10">
                          <ArrowDownLeft className="h-3 w-3 text-emerald-500" />
                          {modeLabel(transfer.mode)}
                        </span>
                        <span className="rounded-full bg-emerald-500/15 px-2 py-0.5 font-medium text-emerald-600 dark:text-emerald-400">
                          接收中
                        </span>
                        {transfer.totalBytes > 0 && (
                          <span className="font-mono">{formatBytes(transfer.totalBytes)}</span>
                        )}
                        <span>·</span>
                        <span>{transfer.peerDeviceName}</span>
                      </div>
                      <TransferProgressBar progress={transfer} tone="incoming" />
                    </div>
                  </div>
                </div>
              );
            })}

            {fileTransfer.items.map((item) => {
              const activeList = outgoingByItemId.get(item.id) ?? [];
              const isActivelySending = activeList.length > 0;
              const badge = isActivelySending
                ? {
                    label: '发送中',
                    cls: 'bg-[#007AFF]/15 text-[#007AFF] dark:bg-[#0A84FF]/20 dark:text-[#60A5FA]',
                  }
                : statusBadge(item.status);
              const isIncoming = item.direction === 'phone_to_pc';
              const isBusy = busyId === item.id;
              const isImage = item.mimeType.startsWith('image/');
              return (
                <div
                  key={item.id}
                  className={`flex items-start justify-between gap-3 rounded-2xl border p-3.5 transition ${
                    isActivelySending
                      ? 'border-[#007AFF]/45 bg-[#007AFF]/[0.04] dark:border-[#0A84FF]/45 dark:bg-[#0A84FF]/[0.06]'
                      : 'border-[var(--hairline)] bg-black/[0.025] hover:border-[var(--accent)]/40 dark:bg-white/[0.03]'
                  }`}
                >
                  <div className="flex min-w-0 flex-1 items-start gap-3">
                    <div
                      className={`mt-0.5 flex h-9 w-9 shrink-0 items-center justify-center rounded-xl ${
                        isIncoming
                          ? 'bg-emerald-500/12 text-emerald-600 dark:text-emerald-400'
                          : 'bg-indigo-500/12 text-indigo-600 dark:text-indigo-300'
                      }`}
                    >
                      {isImage ? (
                        <ImageIcon className="h-4 w-4" />
                      ) : (
                        <FileIcon className="h-4 w-4" />
                      )}
                    </div>

                    <div className="min-w-0 flex-1 space-y-1.5">
                      <div className="truncate text-[13.5px] font-medium text-[var(--text-primary)]">
                        {item.fileName}
                      </div>
                      <div className="flex flex-wrap items-center gap-2 text-[11px] text-[var(--text-muted)]">
                        <span className="inline-flex items-center gap-1 rounded-full bg-black/5 px-2 py-0.5 dark:bg-white/10">
                          {isIncoming ? (
                            <ArrowDownLeft className="h-3 w-3 text-emerald-500" />
                          ) : (
                            <ArrowUpRight className="h-3 w-3 text-indigo-500" />
                          )}
                          {modeLabel(item.mode)}
                        </span>
                        <span className={`rounded-full px-2 py-0.5 font-medium ${badge.cls}`}>
                          {badge.label}
                        </span>
                        <span className="font-mono">{formatBytes(item.sizeBytes)}</span>
                        <span>·</span>
                        <span>{item.sourceDeviceName}</span>
                        <span>·</span>
                        <span>{formatTime(item.createdAt)}</span>
                      </div>
                      {isActivelySending && (
                        <div className="space-y-1.5">
                          {activeList.map((progress) => (
                            <TransferProgressBar
                              key={progress.transferId}
                              progress={progress}
                              tone="outgoing"
                              showPeer={Boolean(progress.peerDeviceName)}
                            />
                          ))}
                        </div>
                      )}
                      {item.error && !isActivelySending && (
                        <div className="text-[11.5px] text-rose-500">{item.error}</div>
                      )}
                    </div>
                  </div>

                  <div className="flex shrink-0 items-center gap-1.5">
                    {!isIncoming &&
                      !isActivelySending &&
                      (item.status === 'pending' || item.status === 'queued') &&
                      onlineDevices.length > 0 && (
                        <GlassButton
                          size="sm"
                          disabled={isBusy}
                          onClick={() =>
                            void runItemAction(item.id, () => onResendBatch(item.batchId))
                          }
                          icon={<Send />}
                          iconPosition="start"
                        >
                          推送
                        </GlassButton>
                      )}
                    <GlassButton
                      size="sm"
                      disabled={isBusy}
                      aria-label="打开文件"
                      onClick={() => void runItemAction(item.id, () => onOpenItem(item.id))}
                      icon={<ExternalLink />}
                    />
                    <GlassButton
                      size="sm"
                      disabled={isBusy}
                      aria-label="打开所在文件夹"
                      onClick={() => void runItemAction(item.id, () => onRevealItem(item.id))}
                      icon={<FolderOpen />}
                    />
                    <GlassButton
                      size="sm"
                      disabled={isBusy}
                      aria-label="删除记录"
                      onClick={() => void runItemAction(item.id, () => onDeleteItem(item.id))}
                      icon={<Trash2 className="text-rose-500" />}
                    />
                  </div>
                </div>
              );
            })}
          </div>
        )}
      </div>
    </div>
  );
}
