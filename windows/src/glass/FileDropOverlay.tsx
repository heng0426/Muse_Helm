import { useEffect, useState } from 'react';
import { Check, Send, Smartphone, Upload, X } from 'lucide-react';
import { GlassButton } from '@/components/liquid-glass/glass-button';
import type { PairedDevice, PreparedFileSend } from '@/types';

interface FileDropOverlayProps {
  hovering: boolean;
  pendingBatch: PreparedFileSend | null;
  onlineDevices: PairedDevice[];
  onCancelBatch: () => void;
  onConfirmSend: (batchId: string, targetDeviceKeys: string[]) => Promise<void>;
}

function formatBytes(bytes: number): string {
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
  if (bytes < 1024 * 1024 * 1024) return `${(bytes / (1024 * 1024)).toFixed(2)} MB`;
  return `${(bytes / (1024 * 1024 * 1024)).toFixed(2)} GB`;
}

export function FileDropOverlay({
  hovering,
  pendingBatch,
  onlineDevices,
  onCancelBatch,
  onConfirmSend,
}: FileDropOverlayProps) {
  const [selectedKeys, setSelectedKeys] = useState<string[]>([]);
  const [sending, setSending] = useState(false);

  useEffect(() => {
    if (pendingBatch) {
      setSelectedKeys(onlineDevices.map((d) => d.clientKey));
    }
  }, [pendingBatch, onlineDevices]);

  if (!hovering && !pendingBatch) return null;

  const toggleKey = (key: string) => {
    setSelectedKeys((prev) =>
      prev.includes(key) ? prev.filter((k) => k !== key) : [...prev, key],
    );
  };

  const allSelected =
    onlineDevices.length > 0 && selectedKeys.length === onlineDevices.length;

  const handleConfirm = async () => {
    if (!pendingBatch || selectedKeys.length === 0) return;
    setSending(true);
    try {
      await onConfirmSend(pendingBatch.batchId, selectedKeys);
    } finally {
      setSending(false);
    }
  };

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/35 p-6 backdrop-blur-md">
      {hovering && !pendingBatch ? (
        <div className="pointer-events-none flex h-full w-full max-w-2xl flex-col items-center justify-center gap-3 rounded-3xl border-2 border-dashed border-[#007AFF] bg-white/80 p-8 text-center shadow-2xl dark:border-[#0A84FF] dark:bg-[#111827]/85">
          <div className="flex h-16 w-16 items-center justify-center rounded-2xl bg-[#007AFF]/12 text-[#007AFF] dark:bg-[#0A84FF]/20 dark:text-[#60A5FA]">
            <Upload className="h-8 w-8" />
          </div>
          <div className="text-[18px] font-semibold text-[var(--text-primary)]">
            松手发送文件到手机
          </div>
          <div className="text-[12.5px] text-[var(--text-muted)]">
            支持单文件或多选文件；局域网/USB 且未超阈值时手机自动接收保存
          </div>
        </div>
      ) : pendingBatch ? (
        <div className="w-full max-w-md space-y-4 rounded-3xl border border-[var(--hairline)] bg-[var(--surface-card)] p-5 shadow-2xl">
          <div className="flex items-center justify-between gap-2">
            <div className="flex items-center gap-2">
              <Send className="h-4 w-4 text-[var(--accent)]" />
              <span className="text-[15px] font-semibold">选择接收设备</span>
            </div>
            <button
              type="button"
              onClick={onCancelBatch}
              aria-label="取消发送"
              className="rounded-full p-1 text-[var(--text-muted)] transition hover:bg-black/5 dark:hover:bg-white/10"
            >
              <X className="h-4 w-4" />
            </button>
          </div>

          <div className="space-y-1 rounded-2xl border border-[var(--hairline)] bg-black/[0.025] p-3 text-[12.5px] dark:bg-white/[0.03]">
            <div className="font-medium text-[var(--text-primary)]">
              {pendingBatch.items.length === 1
                ? pendingBatch.items[0].fileName
                : `${pendingBatch.items.length} 个文件`}
              <span className="ml-2 font-mono text-[11.5px] text-[var(--text-muted)]">
                {formatBytes(pendingBatch.batchSizeBytes)}
              </span>
            </div>
            {pendingBatch.items.length > 1 && (
              <div className="truncate text-[11.5px] text-[var(--text-muted)]">
                {pendingBatch.items
                  .slice(0, 3)
                  .map((i) => i.fileName)
                  .join('、')}
                {pendingBatch.items.length > 3 ? ' 等' : ''}
              </div>
            )}
            {pendingBatch.skippedFolders > 0 && (
              <div className="text-[11.5px] text-amber-600 dark:text-amber-400">
                暂不支持文件夹，已跳过 {pendingBatch.skippedFolders} 项
              </div>
            )}
          </div>

          <div className="space-y-2">
            <div className="flex items-center justify-between text-[12px] text-[var(--text-muted)]">
              <span>在线设备（{onlineDevices.length}）</span>
              <button
                type="button"
                onClick={() =>
                  setSelectedKeys(
                    allSelected ? [] : onlineDevices.map((d) => d.clientKey),
                  )
                }
                className="font-medium text-[var(--accent)] hover:underline"
              >
                {allSelected ? '取消全选' : '发给全部'}
              </button>
            </div>
            <div className="max-h-56 space-y-1.5 overflow-y-auto">
              {onlineDevices.map((dev) => {
                const checked = selectedKeys.includes(dev.clientKey);
                return (
                  <button
                    key={dev.clientKey}
                    type="button"
                    onClick={() => toggleKey(dev.clientKey)}
                    className={`flex w-full items-center justify-between gap-2 rounded-2xl border px-3 py-2.5 text-left transition ${
                      checked
                        ? 'border-[#007AFF]/50 bg-[#007AFF]/10 dark:border-[#0A84FF]/50 dark:bg-[#0A84FF]/15'
                        : 'border-[var(--hairline)] bg-black/[0.02] hover:border-[var(--accent)]/40 dark:bg-white/[0.03]'
                    }`}
                  >
                    <div className="flex min-w-0 items-center gap-2.5">
                      <Smartphone className="h-4 w-4 shrink-0 text-[var(--accent)]" />
                      <span className="truncate text-[13px] font-medium text-[var(--text-primary)]">
                        {dev.name}
                      </span>
                      {dev.transport && (
                        <span className="shrink-0 rounded-full bg-black/5 px-1.5 py-0.5 text-[10.5px] uppercase text-[var(--text-muted)] dark:bg-white/10">
                          {dev.transport}
                        </span>
                      )}
                    </div>
                    <span
                      className={`flex h-5 w-5 shrink-0 items-center justify-center rounded-full border ${
                        checked
                          ? 'border-[#007AFF] bg-[#007AFF] text-white'
                          : 'border-[var(--hairline)]'
                      }`}
                    >
                      {checked && <Check className="h-3 w-3" />}
                    </span>
                  </button>
                );
              })}
            </div>
          </div>

          <div className="flex items-center justify-end gap-2 pt-1">
            <GlassButton size="sm" onClick={onCancelBatch} disabled={sending}>
              取消
            </GlassButton>
            <GlassButton
              size="sm"
              material="tinted"
              disabled={sending || selectedKeys.length === 0}
              onClick={() => void handleConfirm()}
              icon={<Send />}
              iconPosition="start"
              className="bg-[#007AFF] text-white dark:bg-[#0A84FF]"
            >
              {sending ? '发送中...' : `发送（${selectedKeys.length}）`}
            </GlassButton>
          </div>
        </div>
      ) : null}
    </div>
  );
}
