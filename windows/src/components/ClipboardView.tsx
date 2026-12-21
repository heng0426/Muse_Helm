import { useEffect, useMemo, useState } from 'react';
import { invoke } from '@tauri-apps/api/core';
import {
  ArrowDownLeft,
  ArrowUpRight,
  Clipboard,
  Copy,
  FileText,
  Image as ImageIcon,
  Monitor,
  Search,
  Send,
  Smartphone,
  Trash2,
  X,
} from 'lucide-react';
import { GlassButton } from '@/components/liquid-glass/glass-button';
import { GlassInput } from '@/components/liquid-glass/glass-input';
import { GlassTabs } from '@/components/liquid-glass/glass-tabs';
import { Switch } from '@/components/liquid-glass/controls/Switch';
import { toast } from '@/components/liquid-glass/glass-toast';
import type { ClipboardConfig, ClipboardEntry, ClipboardSyncState } from '@/types';

interface ClipboardViewProps {
  clipboard: ClipboardSyncState;
  onSaveConfig: (next: ClipboardConfig) => Promise<void>;
  onSetRoute: (
    peerKey: string,
    patch: { pushTo?: boolean; acceptFrom?: boolean },
  ) => Promise<void>;
  onPushCurrent: () => Promise<void>;
  onApplyEntry: (id: string) => Promise<void>;
  onDeleteEntry: (id: string) => Promise<void>;
  onClearHistory: () => Promise<void>;
}

type FilterKind = 'all' | 'text' | 'image';

function formatBytes(bytes: number): string {
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(2)} MB`;
}

function formatTime(ts: number): string {
  const diffSec = Math.max(0, Math.floor((Date.now() - ts) / 1000));
  if (diffSec < 60) return '刚刚';
  if (diffSec < 3600) return `${Math.floor(diffSec / 60)} 分钟前`;
  if (diffSec < 86400) return `${Math.floor(diffSec / 3600)} 小时前`;
  return new Date(ts).toLocaleString();
}

export function ClipboardView({
  clipboard,
  onSaveConfig,
  onSetRoute,
  onPushCurrent,
  onApplyEntry,
  onDeleteEntry,
  onClearHistory,
}: ClipboardViewProps) {
  const [filter, setFilter] = useState<FilterKind>('all');
  const [query, setQuery] = useState('');
  const [pushing, setPushing] = useState(false);
  const [busyId, setBusyId] = useState<string | null>(null);
  const [routeBusyKey, setRouteBusyKey] = useState<string | null>(null);
  const [imageUrls, setImageUrls] = useState<Record<string, string>>({});
  const [lightboxUrl, setLightboxUrl] = useState<string | null>(null);

  const cfg = clipboard.config;
  const peers = clipboard.peers ?? [];
  const peerNameByKey = useMemo(() => {
    const map = new Map<string, string>();
    peers.forEach((p) => map.set(p.deviceKey, p.name));
    return map;
  }, [peers]);

  const toggleRoute = async (
    peerKey: string,
    patch: { pushTo?: boolean; acceptFrom?: boolean },
  ) => {
    const tag = `${peerKey}:${patch.pushTo !== undefined ? 'p' : 'a'}`;
    setRouteBusyKey(tag);
    try {
      await onSetRoute(peerKey, patch);
    } catch (e) {
      toast.error(String(e));
    } finally {
      setRouteBusyKey(null);
    }
  };

  // Lazily load PNG data URLs for image items via Tauri IPC
  useEffect(() => {
    let cancelled = false;
    const missing = clipboard.entries.filter(
      (e) => e.kind === 'image' && !imageUrls[e.id],
    );
    if (missing.length === 0) return;

    void (async () => {
      for (const item of missing) {
        try {
          const url = await invoke<string>('clipboard_get_image_data_url', { id: item.id });
          if (cancelled) return;
          setImageUrls((prev) => (prev[item.id] ? prev : { ...prev, [item.id]: url }));
        } catch {
          // Ignore deleted or unreadable cache items
        }
      }
    })();

    return () => {
      cancelled = true;
    };
  }, [clipboard.entries, imageUrls]);

  const filtered = useMemo(() => {
    const q = query.trim().toLowerCase();
    return clipboard.entries.filter((item) => {
      if (filter !== 'all' && item.kind !== filter) return false;
      if (!q) return true;
      return (
        item.preview.toLowerCase().includes(q) ||
        (item.text ?? '').toLowerCase().includes(q) ||
        item.sourceDeviceName.toLowerCase().includes(q)
      );
    });
  }, [clipboard.entries, filter, query]);

  const updateConfig = async (patch: Partial<ClipboardConfig>) => {
    try {
      await onSaveConfig({ ...cfg, ...patch });
    } catch (e) {
      toast.error(String(e));
    }
  };

  const handlePushNow = async () => {
    setPushing(true);
    try {
      await onPushCurrent();
      toast.success('已同步当前电脑剪贴板');
    } catch (e) {
      toast.error(String(e));
    } finally {
      setPushing(false);
    }
  };

  const handleApply = async (entry: ClipboardEntry) => {
    setBusyId(entry.id);
    try {
      await onApplyEntry(entry.id);
      toast.success('已写入电脑并推送至在线设备');
    } catch (e) {
      toast.error(String(e));
    } finally {
      setBusyId(null);
    }
  };

  const handleDelete = async (id: string) => {
    setBusyId(id);
    try {
      await onDeleteEntry(id);
    } catch (e) {
      toast.error(String(e));
    } finally {
      setBusyId(null);
    }
  };

  const handleClear = async () => {
    try {
      await onClearHistory();
      setImageUrls({});
      toast.info('已清空剪贴板历史');
    } catch (e) {
      toast.error(String(e));
    }
  };

  return (
    <div className="space-y-4">
      {/* Controls & Switches */}
      <div className="space-y-4 rounded-2xl border border-[var(--hairline)] bg-[var(--surface-card)] p-5">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="flex items-center gap-2.5">
            <Clipboard className="h-4 w-4 text-[var(--accent)]" />
            <span className="text-[14px] font-semibold">跨设备剪贴板同步</span>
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

          <div className="flex items-center gap-2">
            <GlassButton
              size="sm"
              material="tinted"
              disabled={pushing}
              onClick={() => void handlePushNow()}
              icon={<Send />}
              iconPosition="start"
              className="bg-[#007AFF] text-white dark:bg-[#0A84FF]"
            >
              {pushing ? '同步中...' : '推送当前剪贴板'}
            </GlassButton>
            {clipboard.entries.length > 0 && (
              <GlassButton
                size="sm"
                onClick={() => void handleClear()}
                icon={<Trash2 className="text-rose-500" />}
                iconPosition="start"
              >
                清空历史
              </GlassButton>
            )}
          </div>
        </div>

        <div className="grid grid-cols-2 gap-4 pt-1 md:grid-cols-4">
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
            checked={cfg.autoPushPc}
            disabled={!cfg.enabled}
            onChange={(autoPushPc) => void updateConfig({ autoPushPc })}
            label="电脑复制自动推手机"
          />
          <Switch
            size="sm"
            color="#5E5CE6"
            checked={cfg.autoApplyRemote}
            disabled={!cfg.enabled}
            onChange={(autoApplyRemote) => void updateConfig({ autoApplyRemote })}
            label="手机发来自动写剪贴板"
          />
          <Switch
            size="sm"
            color="#F59E0B"
            checked={cfg.syncImages}
            disabled={!cfg.enabled}
            onChange={(syncImages) => void updateConfig({ syncImages })}
            label={`同步图片（≤${cfg.maxImageMb}MB）`}
          />
        </div>

        {peers.length > 0 && (
          <div className="space-y-2.5 border-t border-[var(--hairline)] pt-3">
            <div className="flex flex-wrap items-center gap-2">
              <span className="inline-flex w-16 shrink-0 items-center gap-1 text-[12px] font-medium text-[var(--text-muted)]">
                <ArrowUpRight className="h-3.5 w-3.5 text-emerald-500" />
                推给
              </span>
              {peers.map((peer) => {
                const open = peer.pushTo && peer.peerAcceptsMe;
                const waiting = peer.pushTo && !peer.peerAcceptsMe;
                const busy = routeBusyKey === `${peer.deviceKey}:p`;
                return (
                  <button
                    key={`push-${peer.deviceKey}`}
                    type="button"
                    disabled={!cfg.enabled || busy}
                    onClick={() => void toggleRoute(peer.deviceKey, { pushTo: !peer.pushTo })}
                    title={
                      open
                        ? '已互通'
                        : waiting
                          ? '等待对方开启接收此电脑'
                          : '点击开启推送到该设备'
                    }
                    className={`inline-flex items-center gap-1.5 rounded-full border px-2.5 py-1 text-[12px] font-medium transition disabled:opacity-50 ${
                      open
                        ? 'border-emerald-500/45 bg-emerald-500/14 text-emerald-700 dark:text-emerald-300'
                        : waiting
                          ? 'border-dashed border-amber-500/60 bg-amber-500/10 text-amber-700 dark:text-amber-300'
                          : 'border-[var(--hairline)] bg-black/[0.025] text-[var(--text-muted)] hover:border-[var(--accent)]/40 dark:bg-white/[0.03]'
                    }`}
                  >
                    <span
                      className={`h-1.5 w-1.5 rounded-full ${
                        peer.online ? 'bg-emerald-500' : 'bg-slate-400/70'
                      }`}
                    />
                    <span className={peer.online ? '' : 'opacity-75'}>{peer.name}</span>
                    {waiting && (
                      <span className="rounded bg-amber-500/15 px-1 py-0.2 text-[10px]">
                        待接收
                      </span>
                    )}
                  </button>
                );
              })}
            </div>

            <div className="flex flex-wrap items-center gap-2">
              <span className="inline-flex w-16 shrink-0 items-center gap-1 text-[12px] font-medium text-[var(--text-muted)]">
                <ArrowDownLeft className="h-3.5 w-3.5 text-sky-500" />
                接收
              </span>
              {peers.map((peer) => {
                const open = peer.acceptFrom && peer.peerPushesToMe;
                const waiting = peer.acceptFrom && !peer.peerPushesToMe;
                const busy = routeBusyKey === `${peer.deviceKey}:a`;
                return (
                  <button
                    key={`accept-${peer.deviceKey}`}
                    type="button"
                    disabled={!cfg.enabled || busy}
                    onClick={() =>
                      void toggleRoute(peer.deviceKey, { acceptFrom: !peer.acceptFrom })
                    }
                    title={
                      open
                        ? '已互通'
                        : waiting
                          ? '对方尚未开启推送给此电脑'
                          : '点击开启接收该设备'
                    }
                    className={`inline-flex items-center gap-1.5 rounded-full border px-2.5 py-1 text-[12px] font-medium transition disabled:opacity-50 ${
                      open
                        ? 'border-sky-500/45 bg-sky-500/14 text-sky-700 dark:text-sky-300'
                        : waiting
                          ? 'border-dashed border-amber-500/60 bg-amber-500/10 text-amber-700 dark:text-amber-300'
                          : 'border-[var(--hairline)] bg-black/[0.025] text-[var(--text-muted)] hover:border-[var(--accent)]/40 dark:bg-white/[0.03]'
                    }`}
                  >
                    <span
                      className={`h-1.5 w-1.5 rounded-full ${
                        peer.online ? 'bg-emerald-500' : 'bg-slate-400/70'
                      }`}
                    />
                    <span className={peer.online ? '' : 'opacity-75'}>{peer.name}</span>
                    {waiting && (
                      <span className="rounded bg-amber-500/15 px-1 py-0.2 text-[10px]">
                        待推送
                      </span>
                    )}
                  </button>
                );
              })}
            </div>
          </div>
        )}
      </div>

      {/* History List */}
      <div className="space-y-3 rounded-2xl border border-[var(--hairline)] bg-[var(--surface-card)] p-5">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="flex items-center gap-2.5">
            <span className="text-[14px] font-semibold">
              最近历史（{clipboard.entries.length}/{cfg.maxHistory}）
            </span>
            <GlassTabs<FilterKind>
              aria-label="筛选剪贴板类型"
              size="sm"
              value={filter}
              onValueChange={setFilter}
              highlightClassName="bg-white dark:bg-[#232B3B]"
              options={[
                { value: 'all', label: '全部' },
                { value: 'text', label: '文本', icon: <FileText /> },
                { value: 'image', label: '图片', icon: <ImageIcon /> },
              ]}
            />
          </div>

          <div className="w-60 max-w-full">
            <GlassInput
              size="sm"
              value={query}
              onValueChange={setQuery}
              placeholder="搜索历史文本或来源..."
              start={<Search className="h-3.5 w-3.5 text-[var(--text-muted)]" />}
            />
          </div>
        </div>

        {filtered.length === 0 ? (
          <div className="py-12 text-center text-[13px] text-[var(--text-muted)]">
            {clipboard.entries.length === 0
              ? '复制任意文本或截图，或从手机推送后将自动出现在这里'
              : '没有匹配的剪贴板历史'}
          </div>
        ) : (
          <div className="space-y-2.5">
            {filtered.map((entry) => {
              const isPc = entry.sourceDeviceKey === '__pc__';
              const imgSrc = entry.kind === 'image' ? imageUrls[entry.id] : undefined;
              const isBusy = busyId === entry.id;
              return (
                <div
                  key={entry.id}
                  className="flex items-start justify-between gap-3 rounded-2xl border border-[var(--hairline)] bg-black/[0.025] p-3.5 transition hover:border-[var(--accent)]/40 dark:bg-white/[0.03]"
                >
                  <div className="min-w-0 flex-1 space-y-2">
                    <div className="flex flex-wrap items-center gap-2 text-[11px] text-[var(--text-muted)]">
                      <span
                        className={`inline-flex items-center gap-1 rounded-full px-2 py-0.5 font-medium ${
                          isPc
                            ? 'bg-indigo-500/12 text-indigo-600 dark:text-indigo-300'
                            : 'bg-emerald-500/12 text-emerald-600 dark:text-emerald-300'
                        }`}
                      >
                        {isPc ? (
                          <Monitor className="h-3 w-3" />
                        ) : (
                          <Smartphone className="h-3 w-3" />
                        )}
                        {entry.sourceDeviceName}
                      </span>
                      {isPc && (entry.deliveredTo ?? []).length > 0 && (
                        <span className="rounded-full bg-emerald-500/10 px-2 py-0.5 text-emerald-700 dark:text-emerald-300">
                          →{' '}
                          {(entry.deliveredTo ?? [])
                            .map((k) => peerNameByKey.get(k) ?? k)
                            .join('、')}
                        </span>
                      )}
                      <span className="rounded-full bg-black/5 px-2 py-0.5 font-mono dark:bg-white/10">
                        {entry.kind === 'image'
                          ? `${entry.width ?? '?'}×${entry.height ?? '?'} PNG`
                          : '文本'}
                      </span>
                      <span className="font-mono">{formatBytes(entry.byteSize)}</span>
                      <span>·</span>
                      <span>{formatTime(entry.createdAt)}</span>
                    </div>

                    {entry.kind === 'text' ? (
                      <div className="line-clamp-3 break-all whitespace-pre-wrap font-mono text-[12.5px] leading-relaxed text-[var(--text-primary)]">
                        {entry.text ?? entry.preview}
                      </div>
                    ) : (
                      <div className="flex items-center gap-3">
                        {imgSrc ? (
                          <button
                            type="button"
                            onClick={() => setLightboxUrl(imgSrc)}
                            className="group relative overflow-hidden rounded-xl border border-[var(--hairline)] bg-black/5 dark:bg-white/5"
                          >
                            <img
                              src={imgSrc}
                              alt={entry.preview}
                              className="max-h-28 max-w-64 object-contain transition group-hover:scale-[1.02]"
                            />
                          </button>
                        ) : (
                          <div className="flex h-16 w-28 items-center justify-center rounded-xl border border-[var(--hairline)] bg-black/5 text-[11px] text-[var(--text-muted)] dark:bg-white/5">
                            加载缩略图...
                          </div>
                        )}
                      </div>
                    )}
                  </div>

                  <div className="flex shrink-0 items-center gap-1.5">
                    <GlassButton
                      size="sm"
                      disabled={isBusy}
                      onClick={() => void handleApply(entry)}
                      icon={<Copy />}
                      iconPosition="start"
                    >
                      复制并同步
                    </GlassButton>
                    <GlassButton
                      size="sm"
                      disabled={isBusy}
                      aria-label="删除"
                      onClick={() => void handleDelete(entry.id)}
                      icon={<Trash2 className="text-rose-500" />}
                    />
                  </div>
                </div>
              );
            })}
          </div>
        )}
      </div>

      {/* Image Lightbox */}
      {lightboxUrl && (
        <div
          className="fixed inset-0 z-50 flex items-center justify-center bg-black/75 p-6 backdrop-blur-sm"
          onClick={() => setLightboxUrl(null)}
        >
          <div
            className="relative max-h-[85vh] max-w-[85vw]"
            onClick={(e) => e.stopPropagation()}
          >
            <button
              type="button"
              onClick={() => setLightboxUrl(null)}
              className="absolute -top-3 -right-3 flex h-8 w-8 items-center justify-center rounded-full bg-white text-slate-900 shadow-lg"
              aria-label="关闭预览"
            >
              <X className="h-4 w-4" />
            </button>
            <img
              src={lightboxUrl}
              alt="剪贴板图片预览"
              className="max-h-[85vh] max-w-[85vw] rounded-2xl border border-white/20 object-contain shadow-2xl"
            />
          </div>
        </div>
      )}
    </div>
  );
}
