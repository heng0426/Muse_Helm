import { useEffect, useMemo, useState } from 'react';
import { invoke } from '@tauri-apps/api/core';
import {
  ArrowDownLeft,
  ArrowUpRight,
  Copy,
  FileText,
  Image as ImageIcon,
  Monitor,
  Send,
  Smartphone,
  Trash2,
} from 'lucide-react';
import {
  Button,
  Card,
  Chip,
  Modal,
  SearchField,
  Separator,
  Surface,
  Switch,
  Tabs,
  Tooltip,
} from '@heroui/react';
import { notify } from '@/lib/notify';
import type { ClipboardConfig, ClipboardEntry, ClipboardSyncState } from '@/types';

interface HeroClipboardViewProps {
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

export function HeroClipboardView({
  clipboard,
  onSaveConfig,
  onSetRoute,
  onPushCurrent,
  onApplyEntry,
  onDeleteEntry,
  onClearHistory,
}: HeroClipboardViewProps) {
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
      notify.error(String(e));
    } finally {
      setRouteBusyKey(null);
    }
  };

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
          // Ignore deleted cache items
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
      notify.error(String(e));
    }
  };

  const handlePushNow = async () => {
    setPushing(true);
    try {
      await onPushCurrent();
      notify.success('已同步当前电脑剪贴板');
    } catch (e) {
      notify.error(String(e));
    } finally {
      setPushing(false);
    }
  };

  const handleApply = async (entry: ClipboardEntry) => {
    setBusyId(entry.id);
    try {
      await onApplyEntry(entry.id);
      notify.success('已写入电脑并推送至在线设备');
    } catch (e) {
      notify.error(String(e));
    } finally {
      setBusyId(null);
    }
  };

  const handleDelete = async (id: string) => {
    setBusyId(id);
    try {
      await onDeleteEntry(id);
    } catch (e) {
      notify.error(String(e));
    } finally {
      setBusyId(null);
    }
  };

  const handleClear = async () => {
    try {
      await onClearHistory();
      setImageUrls({});
      notify.info('已清空剪贴板历史');
    } catch (e) {
      notify.error(String(e));
    }
  };

  return (
    <div className="space-y-5">
      {/* Sync Controls & Device Routes Card */}
      <Card className="p-5">
        <Card.Header className="min-h-8 flex-row items-center justify-between gap-3">
          <div className="flex min-w-0 items-center gap-2.5">
            <Card.Title className="shrink-0 text-[15px]">剪贴板同步策略</Card.Title>
            <Chip size="sm" variant="soft" color={cfg.enabled ? 'success' : 'default'} className="shrink-0 whitespace-nowrap">
              {cfg.enabled ? '运行中' : '已暂停'}
            </Chip>
          </div>

          <div className="flex shrink-0 items-center gap-2">
            <Button
              size="sm"
              variant="primary"
              isPending={pushing}
              onPress={() => void handlePushNow()}
              className="[&_svg]:size-3.5"
            >
              <Send />
              {pushing ? '同步中...' : '推送当前剪贴板'}
            </Button>
            {clipboard.entries.length > 0 && (
              <Button
                size="sm"
                variant="danger-soft"
                onPress={() => void handleClear()}
                className="[&_svg]:size-3.5"
              >
                <Trash2 />
                清空历史
              </Button>
            )}
          </div>
        </Card.Header>

        <Card.Content className="space-y-4 pt-2">
          <div className="grid grid-cols-2 gap-3.5 md:grid-cols-4">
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
              isSelected={cfg.autoPushPc}
              isDisabled={!cfg.enabled}
              onChange={(autoPushPc) => void updateConfig({ autoPushPc })}
            >
              <Switch.Content className="gap-2.5 text-[13px]">
                <Switch.Control>
                  <Switch.Thumb />
                </Switch.Control>
                电脑复制自动推手机
              </Switch.Content>
            </Switch>

            <Switch
              size="sm"
              isSelected={cfg.autoApplyRemote}
              isDisabled={!cfg.enabled}
              onChange={(autoApplyRemote) => void updateConfig({ autoApplyRemote })}
            >
              <Switch.Content className="gap-2.5 text-[13px]">
                <Switch.Control>
                  <Switch.Thumb />
                </Switch.Control>
                手机发来自动写剪贴板
              </Switch.Content>
            </Switch>

            <Switch
              size="sm"
              isSelected={cfg.syncImages}
              isDisabled={!cfg.enabled}
              onChange={(syncImages) => void updateConfig({ syncImages })}
            >
              <Switch.Content className="gap-2.5 text-[13px]">
                <Switch.Control>
                  <Switch.Thumb />
                </Switch.Control>
                同步图片（≤{cfg.maxImageMb}MB）
              </Switch.Content>
            </Switch>
          </div>

          {peers.length > 0 && (
            <>
              <Separator />
              <div className="space-y-2.5">
                <div className="flex flex-wrap items-center gap-2">
                  <span className="inline-flex w-14 shrink-0 items-center gap-1 text-xs font-medium text-muted">
                    <ArrowUpRight className="size-3.5 text-success" />
                    推给
                  </span>
                  {peers.map((peer) => {
                    const open = peer.pushTo && peer.peerAcceptsMe;
                    const waiting = peer.pushTo && !peer.peerAcceptsMe;
                    const busy = routeBusyKey === `${peer.deviceKey}:p`;
                    const tip = open
                      ? '双向已互通'
                      : waiting
                        ? '等待对方开启接收此电脑'
                        : '点击开启推送到此设备';
                    return (
                      <Tooltip key={`push-${peer.deviceKey}`}>
                        <Tooltip.Trigger className="inline-flex">
                          <button
                            type="button"
                            disabled={!cfg.enabled || busy}
                            onClick={() =>
                              void toggleRoute(peer.deviceKey, { pushTo: !peer.pushTo })
                            }
                            className={`inline-flex h-7 cursor-pointer items-center gap-1.5 rounded-full border px-3 text-xs font-medium whitespace-nowrap transition-colors disabled:cursor-not-allowed disabled:opacity-45 ${
                              open
                                ? 'border-success/40 bg-success-soft text-success-soft-foreground'
                                : waiting
                                  ? 'border-dashed border-warning/60 bg-warning-soft text-warning-soft-foreground'
                                  : 'border-border bg-surface-secondary text-muted hover:border-accent/50 hover:text-foreground'
                            }`}
                          >
                            <span
                              className={`size-1.5 rounded-full ${
                                peer.online ? 'bg-success' : 'bg-muted/50'
                              }`}
                            />
                            <span>{peer.name}</span>
                            {waiting && <span className="text-[10px] opacity-80">待接收</span>}
                          </button>
                        </Tooltip.Trigger>
                        <Tooltip.Content>{tip}</Tooltip.Content>
                      </Tooltip>
                    );
                  })}
                </div>

                <div className="flex flex-wrap items-center gap-2">
                  <span className="inline-flex w-14 shrink-0 items-center gap-1 text-xs font-medium text-muted">
                    <ArrowDownLeft className="size-3.5 text-accent" />
                    接收
                  </span>
                  {peers.map((peer) => {
                    const open = peer.acceptFrom && peer.peerPushesToMe;
                    const waiting = peer.acceptFrom && !peer.peerPushesToMe;
                    const busy = routeBusyKey === `${peer.deviceKey}:a`;
                    const tip = open
                      ? '双向已互通'
                      : waiting
                        ? '对方尚未开启推送到此电脑'
                        : '点击开启接收该设备';
                    return (
                      <Tooltip key={`accept-${peer.deviceKey}`}>
                        <Tooltip.Trigger className="inline-flex">
                          <button
                            type="button"
                            disabled={!cfg.enabled || busy}
                            onClick={() =>
                              void toggleRoute(peer.deviceKey, { acceptFrom: !peer.acceptFrom })
                            }
                            className={`inline-flex h-7 cursor-pointer items-center gap-1.5 rounded-full border px-3 text-xs font-medium whitespace-nowrap transition-colors disabled:cursor-not-allowed disabled:opacity-45 ${
                              open
                                ? 'border-accent/40 bg-accent-soft text-accent'
                                : waiting
                                  ? 'border-dashed border-warning/60 bg-warning-soft text-warning-soft-foreground'
                                  : 'border-border bg-surface-secondary text-muted hover:border-accent/50 hover:text-foreground'
                            }`}
                          >
                            <span
                              className={`size-1.5 rounded-full ${
                                peer.online ? 'bg-success' : 'bg-muted/50'
                              }`}
                            />
                            <span>{peer.name}</span>
                            {waiting && <span className="text-[10px] opacity-80">待推送</span>}
                          </button>
                        </Tooltip.Trigger>
                        <Tooltip.Content>{tip}</Tooltip.Content>
                      </Tooltip>
                    );
                  })}
                </div>
              </div>
            </>
          )}
        </Card.Content>
      </Card>

      {/* Clipboard History Card */}
      <Card className="p-5">
        <Card.Header className="min-h-9 flex-row flex-wrap items-center justify-between gap-3">
          <div className="flex flex-wrap items-center gap-3">
            <Card.Title className="text-[15px]">
              最近历史
              <span className="ml-1.5 font-mono text-xs font-normal text-muted tabular-nums">
                {clipboard.entries.length}/{cfg.maxHistory}
              </span>
            </Card.Title>

            <Tabs
              selectedKey={filter}
              onSelectionChange={(key) => {
                if (key === 'all' || key === 'text' || key === 'image') setFilter(key);
              }}
              className="w-auto"
            >
              <Tabs.ListContainer>
                <Tabs.List aria-label="筛选剪贴板类型" className="p-0.5">
                  <Tabs.Tab id="all" className="h-7 px-2.5 text-xs">
                    全部
                    <Tabs.Indicator />
                  </Tabs.Tab>
                  <Tabs.Tab id="text" className="h-7 gap-1 px-2.5 text-xs">
                    <FileText className="size-3" />
                    文本
                    <Tabs.Indicator />
                  </Tabs.Tab>
                  <Tabs.Tab id="image" className="h-7 gap-1 px-2.5 text-xs">
                    <ImageIcon className="size-3" />
                    图片
                    <Tabs.Indicator />
                  </Tabs.Tab>
                </Tabs.List>
              </Tabs.ListContainer>
            </Tabs>
          </div>

          <SearchField
            aria-label="搜索剪贴板历史"
            variant="secondary"
            value={query}
            onChange={setQuery}
            className="w-60 max-w-full"
          >
            <SearchField.Group className="h-8.5">
              <SearchField.SearchIcon />
              <SearchField.Input placeholder="搜索内容或来源..." className="text-xs" />
              <SearchField.ClearButton />
            </SearchField.Group>
          </SearchField>
        </Card.Header>

        <Card.Content className="pt-2">
          {filtered.length === 0 ? (
            <Surface
              variant="secondary"
              className="rounded-xl py-10 text-center text-[13px] text-muted"
            >
              {clipboard.entries.length === 0
                ? '复制文本或截图，或从手机推送后将自动显示在此处'
                : '没有匹配的剪贴板记录'}
            </Surface>
          ) : (
            <div className="space-y-2.5">
              {filtered.map((entry) => {
                const isPc = entry.sourceDeviceKey === '__pc__';
                const imgSrc = entry.kind === 'image' ? imageUrls[entry.id] : undefined;
                const isBusy = busyId === entry.id;
                return (
                  <Surface
                    key={entry.id}
                    variant="secondary"
                    className="flex items-start justify-between gap-4 rounded-xl p-3.5 transition-colors hover:bg-surface-tertiary/75"
                  >
                    <div className="min-w-0 flex-1 space-y-2">
                      <div className="flex h-6 min-w-0 flex-nowrap items-center gap-1.5 overflow-hidden whitespace-nowrap text-[11.5px] text-muted">
                        <Chip
                          size="sm"
                          variant="soft"
                          color={isPc ? 'accent' : 'success'}
                          className="shrink-0 gap-1"
                        >
                          {isPc ? <Monitor className="size-3" /> : <Smartphone className="size-3" />}
                          {entry.sourceDeviceName}
                        </Chip>
                        {isPc && (entry.deliveredTo ?? []).length > 0 && (() => {
                          const deliveredLabel = (entry.deliveredTo ?? [])
                            .map((k) => peerNameByKey.get(k) ?? k)
                            .join('、');
                          return (
                            <Tooltip>
                              <Tooltip.Trigger className="inline-flex min-w-0 max-w-[180px]">
                                <Chip size="sm" variant="soft" color="success" className="min-w-0 max-w-full">
                                  <span className="truncate">→ {deliveredLabel}</span>
                                </Chip>
                              </Tooltip.Trigger>
                              <Tooltip.Content>已送达：{deliveredLabel}</Tooltip.Content>
                            </Tooltip>
                          );
                        })()}
                        <Chip size="sm" variant="soft" color="default" className="shrink-0 font-mono">
                          {entry.kind === 'image'
                            ? `${entry.width ?? '?'}×${entry.height ?? '?'} PNG`
                            : '文本'}
                        </Chip>
                        <span className="shrink-0 font-mono tabular-nums">
                          {formatBytes(entry.byteSize)}
                        </span>
                        <span className="min-w-0 truncate">{formatTime(entry.createdAt)}</span>
                      </div>

                      {entry.kind === 'text' ? (
                        <div className="line-clamp-3 break-all whitespace-pre-wrap font-mono text-[12.5px] leading-relaxed text-foreground">
                          {entry.text ?? entry.preview}
                        </div>
                      ) : (
                        <div className="flex items-center gap-3">
                          {imgSrc ? (
                            <button
                              type="button"
                              onClick={() => setLightboxUrl(imgSrc)}
                              className="group cursor-pointer overflow-hidden rounded-xl border border-border bg-surface transition hover:border-accent/50"
                            >
                              <img
                                src={imgSrc}
                                alt={entry.preview}
                                className="max-h-28 max-w-64 object-contain transition-transform group-hover:scale-[1.02]"
                              />
                            </button>
                          ) : (
                            <div className="flex h-16 w-28 items-center justify-center rounded-xl border border-border bg-surface text-xs text-muted">
                              加载缩略图...
                            </div>
                          )}
                        </div>
                      )}
                    </div>

                    <div className="flex shrink-0 items-center gap-1.5">
                      <Button
                        size="sm"
                        variant="secondary"
                        isDisabled={isBusy}
                        onPress={() => void handleApply(entry)}
                        className="[&_svg]:size-3.5"
                      >
                        <Copy />
                        复制并同步
                      </Button>
                      <Tooltip>
                        <Button
                          isIconOnly
                          size="sm"
                          variant="ghost"
                          isDisabled={isBusy}
                          aria-label="删除记录"
                          onPress={() => void handleDelete(entry.id)}
                          className="text-muted hover:text-danger [&_svg]:size-3.5"
                        >
                          <Trash2 />
                        </Button>
                        <Tooltip.Content>删除</Tooltip.Content>
                      </Tooltip>
                    </div>
                  </Surface>
                );
              })}
            </div>
          )}
        </Card.Content>
      </Card>

      {/* HeroUI Modal Image Preview */}
      <Modal.Backdrop
        isOpen={Boolean(lightboxUrl)}
        onOpenChange={(open) => {
          if (!open) setLightboxUrl(null);
        }}
        variant="blur"
      >
        <Modal.Container placement="center">
          <Modal.Dialog className="max-w-[85vw] p-3">
            <Modal.CloseTrigger />
            {lightboxUrl && (
              <img
                src={lightboxUrl}
                alt="剪贴板图片预览"
                className="max-h-[80vh] max-w-[80vw] rounded-xl object-contain"
              />
            )}
          </Modal.Dialog>
        </Modal.Container>
      </Modal.Backdrop>
    </div>
  );
}
