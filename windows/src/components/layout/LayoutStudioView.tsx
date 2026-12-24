import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { invoke } from '@tauri-apps/api/core';
import {
  ArrowDown,
  ArrowUp,
  BookmarkCheck,
  Copy,
  Keyboard,
  LayoutGrid,
  Moon,
  Plus,
  Redo2,
  RotateCcw,
  Send,
  Smartphone,
  Sun,
  Tablet,
  Trash2,
  Undo2,
} from 'lucide-react';
import { GlassButton } from '@/components/liquid-glass/glass-button';
import {
  GlassDialog,
  GlassDialogContent,
  GlassDialogFooter,
  GlassDialogTitle,
} from '@/components/liquid-glass/glass-dialog';
import { GlassInput } from '@/components/liquid-glass/glass-input';
import { Switch } from '@/components/liquid-glass/controls/Switch';
import { toast } from '@/components/liquid-glass/glass-toast';
import { GlassSelect, type GlassSelectOption } from '@/components/GlassSelect';
import { MacroGroupsEditor } from '@/components/MacrosView';
import { PhoneCanvasStage } from '@/components/layout/PhoneCanvasStage';
import { WidgetInspector } from '@/components/layout/WidgetInspector';
import {
  clonePageWithFreshIds,
  createBlankWorkspacePage,
  findFirstOpenSlot,
  WIDGET_CATALOG,
  WIDGET_META_MAP,
} from '@/layout/grid';
import {
  DEFAULT_TEMPLATE_KEY,
  type CanvasOrientation,
  type DashboardPayload,
  type MacroGroup,
  type SwitchableWindow,
  type WidgetInstance,
  type WidgetType,
  type WorkspacePage,
} from '@/types';

interface LayoutStudioViewProps {
  data: DashboardPayload;
  onRefreshState: () => Promise<void>;
}

interface LayoutDraftState {
  pages: WorkspacePage[];
  activePageId: string;
  autoSwitchPages: boolean;
}

const RATIO_PRESETS: GlassSelectOption<string>[] = [
  { value: 'auto', label: '跟随已连手机比例' },
  { value: '2.22', label: '20:9 直板机（小米 11）' },
  { value: '2.16', label: '19.5:9 全面屏' },
  { value: '1.60', label: '16:10 平板' },
];

export function LayoutStudioView({ data, onRefreshState }: LayoutStudioViewProps) {
  const [studioMode, setStudioMode] = useState<'canvas' | 'macros'>('canvas');
  const [macroEditFocusGroupId, setMacroEditFocusGroupId] = useState<string | undefined>();

  // Build selectable target devices: online Android phones -> saved offline phones -> Default Template
  const deviceOptions = useMemo(() => {
    const map = new Map<
      string,
      { key: string; name: string; online: boolean; hasLayout: boolean; aspectRatio?: number }
    >();
    for (const dev of data.devices) {
      if (dev.platform !== 'android') continue;
      const key = dev.clientKey;
      const saved = data.config.deviceLayouts[key];
      map.set(key, {
        key,
        name: saved?.deviceName || dev.name,
        online: Boolean(dev.online),
        hasLayout: Boolean(saved),
        aspectRatio: saved?.screen?.aspectRatio,
      });
    }
    for (const [key, prof] of Object.entries(data.config.deviceLayouts)) {
      if (!map.has(key)) {
        map.set(key, {
          key,
          name: prof.deviceName || key,
          online: false,
          hasLayout: true,
          aspectRatio: prof.screen?.aspectRatio,
        });
      }
    }
    const phones = Array.from(map.values()).sort((a, b) => {
      if (a.online !== b.online) return a.online ? -1 : 1;
      return a.name.localeCompare(b.name);
    });
    return phones;
  }, [data.devices, data.config.deviceLayouts]);

  const [targetDeviceKey, setTargetDeviceKey] = useState<string>(
    () => deviceOptions[0]?.key || DEFAULT_TEMPLATE_KEY,
  );

  // If currently selected phone was deleted, fall back cleanly
  useEffect(() => {
    if (
      targetDeviceKey !== DEFAULT_TEMPLATE_KEY &&
      !deviceOptions.some((d) => d.key === targetDeviceKey)
    ) {
      setTargetDeviceKey(deviceOptions[0]?.key || DEFAULT_TEMPLATE_KEY);
    }
  }, [deviceOptions, targetDeviceKey]);

  const serverDraftForTarget = useMemo<LayoutDraftState>(() => {
    if (targetDeviceKey !== DEFAULT_TEMPLATE_KEY) {
      const prof = data.config.deviceLayouts[targetDeviceKey];
      if (prof) {
        return {
          pages: prof.pages,
          activePageId: prof.activePageId,
          autoSwitchPages: prof.autoSwitchPages,
        };
      }
    }
    return {
      pages: data.config.defaultDeviceLayout.pages,
      activePageId: data.config.defaultDeviceLayout.activePageId,
      autoSwitchPages: data.config.defaultDeviceLayout.autoSwitchPages,
    };
  }, [targetDeviceKey, data.config.deviceLayouts, data.config.defaultDeviceLayout]);

  const [draft, setDraft] = useState<LayoutDraftState>(serverDraftForTarget);
  const [selectedPageId, setSelectedPageId] = useState<string>(
    serverDraftForTarget.activePageId || serverDraftForTarget.pages[0]?.id || '',
  );
  const [selectedWidgetId, setSelectedWidgetId] = useState<string | null>(null);
  const [orientation, setOrientation] = useState<CanvasOrientation>('portrait');
  const [ratioPreset, setRatioPreset] = useState<string>('auto');
  const [previewDark, setPreviewDark] = useState<boolean>(
    () => document.documentElement.classList.contains('dark'),
  );
  const [liveSync, setLiveSync] = useState<boolean>(true);
  const [followPreviewPage, setFollowPreviewPage] = useState<boolean>(true);
  const [dirtyPendingPush, setDirtyPendingPush] = useState<boolean>(false);

  // Undo / Redo stacks (up to 40 steps)
  const [past, setPast] = useState<LayoutDraftState[]>([]);
  const [future, setFuture] = useState<LayoutDraftState[]>([]);

  // Modals & auxiliary state
  const [addWidgetOpen, setAddWidgetOpen] = useState(false);
  const [newPageOpen, setNewPageOpen] = useState(false);
  const [newPageName, setNewPageName] = useState('');
  const [templates, setTemplates] = useState<WorkspacePage[]>([]);
  const [cloneModalOpen, setCloneModalOpen] = useState(false);
  const [cloneSourceKey, setCloneSourceKey] = useState<string>(DEFAULT_TEMPLATE_KEY);
  const [liveWindows, setLiveWindows] = useState<SwitchableWindow[]>([]);

  const saveTimerRef = useRef<number | null>(null);
  const lastServerSigRef = useRef<string>('');
  const lastTargetRef = useRef<string>(targetDeviceKey);

  // Sync draft when switching target device or receiving fresh server edits (e.g., from Android!)
  useEffect(() => {
    const sig = JSON.stringify(serverDraftForTarget);
    const switchedDevice = lastTargetRef.current !== targetDeviceKey;
    if (switchedDevice) {
      lastTargetRef.current = targetDeviceKey;
      lastServerSigRef.current = sig;
      setDraft(serverDraftForTarget);
      setSelectedPageId(
        serverDraftForTarget.activePageId || serverDraftForTarget.pages[0]?.id || '',
      );
      setSelectedWidgetId(null);
      setPast([]);
      setFuture([]);
      setDirtyPendingPush(false);
      return;
    }
    if (sig !== lastServerSigRef.current && !dirtyPendingPush) {
      lastServerSigRef.current = sig;
      setDraft(serverDraftForTarget);
      if (!serverDraftForTarget.pages.some((p) => p.id === selectedPageId)) {
        setSelectedPageId(
          serverDraftForTarget.activePageId || serverDraftForTarget.pages[0]?.id || '',
        );
      }
    }
  }, [serverDraftForTarget, targetDeviceKey, dirtyPendingPush, selectedPageId]);

  useEffect(() => {
    void invoke<WorkspacePage[]>('get_layout_templates')
      .then(setTemplates)
      .catch(() => {});
    const fetchWins = () => {
      void invoke<SwitchableWindow[]>('list_switchable_windows')
        .then(setLiveWindows)
        .catch(() => {});
    };
    fetchWins();
    const id = window.setInterval(fetchWins, 4000);
    return () => window.clearInterval(id);
  }, []);

  const currentPage = useMemo(
    () => draft.pages.find((p) => p.id === selectedPageId) || draft.pages[0],
    [draft.pages, selectedPageId],
  );

  const currentCanvas =
    orientation === 'landscape' ? currentPage?.landscape : currentPage?.portrait;

  const selectedWidget = useMemo(
    () => currentCanvas?.widgets.find((w) => w.id === selectedWidgetId) || null,
    [currentCanvas, selectedWidgetId],
  );

  const selectedDeviceMeta = deviceOptions.find((d) => d.key === targetDeviceKey);
  const resolvedAspectRatio =
    ratioPreset === 'auto'
      ? selectedDeviceMeta?.aspectRatio || 2.22
      : parseFloat(ratioPreset) || 2.22;

  const persistDraftNow = useCallback(
    async (
      nextDraft: LayoutDraftState,
      pushToDevice: boolean,
      followPageId?: string,
    ) => {
      try {
        lastServerSigRef.current = JSON.stringify(nextDraft);
        await invoke<number>('save_device_layout', {
          deviceKey: targetDeviceKey,
          pages: nextDraft.pages,
          activePageId: nextDraft.activePageId,
          autoSwitchPages: nextDraft.autoSwitchPages,
          pushToDevice,
          followPreviewPageId:
            pushToDevice && followPreviewPage ? followPageId || selectedPageId : null,
        });
        setDirtyPendingPush(false);
        await onRefreshState();
      } catch (e) {
        toast.error(`保存布局失败: ${String(e)}`);
      }
    },
    [targetDeviceKey, followPreviewPage, selectedPageId, onRefreshState],
  );

  const commitDraft = useCallback(
    (next: LayoutDraftState, followPageId?: string, recordUndo = true) => {
      if (recordUndo) {
        setPast((prev) => [...prev.slice(-39), draft]);
        setFuture([]);
      }
      setDraft(next);
      if (liveSync) {
        if (saveTimerRef.current) window.clearTimeout(saveTimerRef.current);
        saveTimerRef.current = window.setTimeout(() => {
          void persistDraftNow(next, true, followPageId);
        }, 150);
      } else {
        setDirtyPendingPush(true);
      }
    },
    [draft, liveSync, persistDraftNow],
  );

  const handleUndo = useCallback(() => {
    if (past.length === 0) return;
    const prev = past[past.length - 1];
    setPast((p) => p.slice(0, -1));
    setFuture((f) => [draft, ...f.slice(0, 39)]);
    setDraft(prev);
    if (liveSync) {
      void persistDraftNow(prev, true, selectedPageId);
    } else {
      setDirtyPendingPush(true);
    }
  }, [past, draft, liveSync, persistDraftNow, selectedPageId]);

  const handleRedo = useCallback(() => {
    if (future.length === 0) return;
    const next = future[0];
    setFuture((f) => f.slice(1));
    setPast((p) => [...p.slice(-39), draft]);
    setDraft(next);
    if (liveSync) {
      void persistDraftNow(next, true, selectedPageId);
    } else {
      setDirtyPendingPush(true);
    }
  }, [future, draft, liveSync, persistDraftNow, selectedPageId]);

  // Global Ctrl+Z / Ctrl+Y shortcuts inside Canvas mode
  useEffect(() => {
    if (studioMode !== 'canvas') return;
    const onKeyDown = (e: KeyboardEvent) => {
      const target = e.target as HTMLElement | null;
      if (
        target &&
        (target.tagName === 'INPUT' || target.tagName === 'TEXTAREA' || target.isContentEditable)
      ) {
        return;
      }
      if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'z') {
        e.preventDefault();
        if (e.shiftKey) handleRedo();
        else handleUndo();
      } else if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'y') {
        e.preventDefault();
        handleRedo();
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [studioMode, handleUndo, handleRedo]);

  const updateCurrentPage = (updater: (p: WorkspacePage) => WorkspacePage) => {
    if (!currentPage) return;
    const nextPages = draft.pages.map((p) => (p.id === currentPage.id ? updater(p) : p));
    commitDraft({ ...draft, pages: nextPages }, currentPage.id);
  };

  const handleUpdateCanvasWidgets = (nextWidgets: WidgetInstance[]) => {
    updateCurrentPage((p) =>
      orientation === 'landscape'
        ? { ...p, landscape: { ...p.landscape, widgets: nextWidgets } }
        : { ...p, portrait: { ...p.portrait, widgets: nextWidgets } },
    );
  };

  const handleAddWidget = (type: WidgetType) => {
    if (!currentPage || !currentCanvas) return;
    const slot = findFirstOpenSlot(currentCanvas, type, orientation);
    if (!slot) {
      toast.error('当前画布已满，请先缩小或删除其他组件腾出空位');
      return;
    }
    const meta = WIDGET_META_MAP[type];
    const firstGroup = data.config.macroGroups[0];
    const otherPage = draft.pages.find((p) => p.id !== currentPage.id) || draft.pages[0];
    const newWidget: WidgetInstance = {
      id: `${type}-${Date.now().toString(36)}`,
      type,
      x: slot.x,
      y: slot.y,
      w: slot.w,
      h: slot.h,
      config: meta.createDefaultConfig({
        firstGroupId: firstGroup?.id,
        firstButtonId: firstGroup?.buttons[0]?.id,
        firstPageId: otherPage?.id,
      }),
    };
    handleUpdateCanvasWidgets([...currentCanvas.widgets, newWidget]);
    setSelectedWidgetId(newWidget.id);
    setAddWidgetOpen(false);
    toast.success(`已添加「${meta.label}」`);
  };

  const handleDeleteWidget = (id: string) => {
    if (!currentCanvas) return;
    handleUpdateCanvasWidgets(currentCanvas.widgets.filter((w) => w.id !== id));
    if (selectedWidgetId === id) setSelectedWidgetId(null);
  };

  const handleCreatePageFromTemplate = (tpl: WorkspacePage | null) => {
    const page = tpl
      ? clonePageWithFreshIds(tpl, newPageName.trim() || tpl.name)
      : createBlankWorkspacePage(newPageName.trim() || `页面 ${draft.pages.length + 1}`);
    const nextDraft: LayoutDraftState = {
      ...draft,
      pages: [...draft.pages, page],
      activePageId: page.id,
    };
    setSelectedPageId(page.id);
    setSelectedWidgetId(null);
    setNewPageOpen(false);
    setNewPageName('');
    commitDraft(nextDraft, page.id);
    toast.success(`已新建页面「${page.name}」`);
  };

  const handleMovePage = (idx: number, dir: -1 | 1) => {
    const nextIdx = idx + dir;
    if (nextIdx < 0 || nextIdx >= draft.pages.length) return;
    const nextPages = [...draft.pages];
    const [moved] = nextPages.splice(idx, 1);
    nextPages.splice(nextIdx, 0, moved);
    commitDraft({ ...draft, pages: nextPages });
  };

  const handleDeletePage = (id: string) => {
    if (draft.pages.length <= 1) {
      toast.info('至少需要保留 1 个页面');
      return;
    }
    const nextPages = draft.pages.filter((p) => p.id !== id);
    const nextActive = draft.activePageId === id ? nextPages[0].id : draft.activePageId;
    if (selectedPageId === id) {
      setSelectedPageId(nextPages[0].id);
      setSelectedWidgetId(null);
    }
    commitDraft({ ...draft, pages: nextPages, activePageId: nextActive }, nextPages[0].id);
  };

  const handleCloneFromDevice = async () => {
    try {
      await invoke('clone_device_layout', {
        sourceDeviceKey: cloneSourceKey,
        targetDeviceKey,
        pushToDevice: liveSync,
      });
      setCloneModalOpen(false);
      setDirtyPendingPush(false);
      await onRefreshState();
      toast.success('已深拷贝布局，之后可独立调整互不影响');
    } catch (e) {
      toast.error(`复制布局失败: ${String(e)}`);
    }
  };

  const handleSetAsDefaultTemplate = async () => {
    if (targetDeviceKey === DEFAULT_TEMPLATE_KEY) return;
    try {
      if (dirtyPendingPush) {
        await persistDraftNow(draft, liveSync, selectedPageId);
      }
      await invoke('clone_device_layout', {
        sourceDeviceKey: targetDeviceKey,
        targetDeviceKey: DEFAULT_TEMPLATE_KEY,
        pushToDevice: false,
      });
      await onRefreshState();
      toast.success('已将此手机布局设为新设备默认模板');
    } catch (e) {
      toast.error(`设置默认模板失败: ${String(e)}`);
    }
  };

  const handleResetFactory = async () => {
    try {
      await invoke('reset_device_layout', {
        targetDeviceKey,
        pushToDevice: liveSync,
      });
      setDirtyPendingPush(false);
      await onRefreshState();
      toast.success('已恢复出厂 5 套默认页面');
    } catch (e) {
      toast.error(`重置失败: ${String(e)}`);
    }
  };

  const deviceSelectOptions: GlassSelectOption<string>[] = [
    ...deviceOptions.map((d) => ({
      value: d.key,
      label: `${d.name}${d.online ? ' · 在线' : ' · 离线'}${d.hasLayout ? '' : ' (默认)'}`,
      dotClassName: d.online ? 'bg-emerald-500' : 'bg-slate-400',
    })),
    {
      value: DEFAULT_TEMPLATE_KEY,
      label: '新设备默认模板',
      dotClassName: 'bg-indigo-500',
    },
  ];

  const cloneSourceOptions: GlassSelectOption<string>[] = deviceSelectOptions.filter(
    (o) => o.value !== targetDeviceKey,
  );

  return (
    <div className="flex h-full min-h-0 flex-col gap-2.5 overflow-hidden">
      {/* Top Studio Header Bar: Device Target + Cross-Device Actions + Mode Switch */}
      <div className="flex shrink-0 flex-wrap items-center justify-between gap-2 rounded-2xl border border-[var(--hairline)] bg-[var(--surface-card)] px-3 py-1.5">
        <div className="flex flex-wrap items-center gap-1.5">
          <div className="inline-flex shrink-0 rounded-xl border border-[var(--hairline)] bg-black/[0.03] p-0.5 dark:bg-white/[0.04]">
            <button
              type="button"
              onClick={() => setStudioMode('canvas')}
              className={`flex cursor-pointer items-center gap-1.5 rounded-lg px-2.5 py-1 text-[12px] font-semibold transition ${
                studioMode === 'canvas'
                  ? 'bg-white text-[var(--accent)] shadow-sm dark:bg-[#232B3B]'
                  : 'text-[var(--text-muted)] hover:text-[var(--text-primary)]'
              }`}
            >
              <LayoutGrid className="h-3.5 w-3.5" />
              画布预览与排布
            </button>
            <button
              type="button"
              onClick={() => setStudioMode('macros')}
              className={`flex cursor-pointer items-center gap-1.5 rounded-lg px-2.5 py-1 text-[12px] font-semibold transition ${
                studioMode === 'macros'
                  ? 'bg-white text-[var(--accent)] shadow-sm dark:bg-[#232B3B]'
                  : 'text-[var(--text-muted)] hover:text-[var(--text-primary)]'
              }`}
            >
              <Keyboard className="h-3.5 w-3.5" />
              共享按键组库 ({data.config.macroGroups.length})
            </button>
          </div>

          {studioMode === 'canvas' && (
            <div className="flex flex-wrap items-center gap-1.5">
              <div className="w-44">
                <GlassSelect
                  aria-label="选择目标手机"
                  value={targetDeviceKey}
                  onValueChange={setTargetDeviceKey}
                  options={deviceSelectOptions}
                />
              </div>

              {cloneSourceOptions.length > 0 && (
                <GlassButton
                  size="sm"
                  onClick={() => {
                    setCloneSourceKey(cloneSourceOptions[0].value);
                    setCloneModalOpen(true);
                  }}
                  icon={<Copy />}
                  iconPosition="start"
                >
                  复制其他手机
                </GlassButton>
              )}

              {targetDeviceKey !== DEFAULT_TEMPLATE_KEY && (
                <GlassButton
                  size="sm"
                  onClick={() => void handleSetAsDefaultTemplate()}
                  icon={<BookmarkCheck />}
                  iconPosition="start"
                >
                  设为默认模板
                </GlassButton>
              )}

              <GlassButton
                size="sm"
                onClick={() => void handleResetFactory()}
                icon={<RotateCcw />}
                iconPosition="start"
              >
                恢复 5 套默认
              </GlassButton>
            </div>
          )}
        </div>

        {studioMode === 'canvas' && (
          <div className="flex items-center gap-2.5">
            <Switch
              size="sm"
              color="#007AFF"
              checked={liveSync}
              onChange={(checked) => {
                setLiveSync(checked);
                if (checked && dirtyPendingPush) {
                  void persistDraftNow(draft, true, selectedPageId);
                }
              }}
              label="实时同步"
            />
            {liveSync && targetDeviceKey !== DEFAULT_TEMPLATE_KEY && (
              <Switch
                size="sm"
                color="#007AFF"
                checked={followPreviewPage}
                onChange={setFollowPreviewPage}
                label="跟随预览页"
              />
            )}
            {(!liveSync || dirtyPendingPush) && (
              <GlassButton
                size="sm"
                material="tinted"
                onClick={() => void persistDraftNow(draft, true, selectedPageId)}
                icon={<Send />}
                iconPosition="start"
                className="bg-[#007AFF] text-white dark:bg-[#0A84FF]"
              >
                {dirtyPendingPush ? '推送改动' : '同步到手机'}
              </GlassButton>
            )}
          </div>
        )}
      </div>

      {studioMode === 'macros' ? (
        <MacroGroupsEditor
          macroGroups={data.config.macroGroups}
          initialGroupId={macroEditFocusGroupId}
          onSaveMacroGroups={async (groups: MacroGroup[]) => {
            await invoke('save_macro_groups', {
              macroGroups: groups,
              pushToDevices: true,
            });
            await onRefreshState();
          }}
        />
      ) : (
        <div className="flex min-h-0 flex-1 gap-3 overflow-hidden">
          {/* Left Page Rail */}
          <div className="flex min-h-0 w-48 shrink-0 flex-col gap-2 overflow-hidden rounded-2xl border border-[var(--hairline)] bg-[var(--surface-card)] p-3">
            <div className="flex shrink-0 items-center justify-between">
              <span className="text-[13px] font-semibold">页面列表 ({draft.pages.length})</span>
              <GlassButton
                size="sm"
                onClick={() => setNewPageOpen(true)}
                icon={<Plus />}
                iconPosition="start"
              >
                新建
              </GlassButton>
            </div>

            <div className="scroll-stable min-h-0 flex-1 space-y-1.5 overflow-x-hidden overflow-y-auto pr-0.5">
              {draft.pages.map((p, idx) => {
                const selected = p.id === currentPage?.id;
                const count =
                  orientation === 'landscape'
                    ? p.landscape.widgets.length
                    : p.portrait.widgets.length;
                return (
                  <div
                    key={p.id}
                    onClick={() => {
                      setSelectedPageId(p.id);
                      setSelectedWidgetId(null);
                      if (liveSync && followPreviewPage && targetDeviceKey !== DEFAULT_TEMPLATE_KEY) {
                        void persistDraftNow({ ...draft, activePageId: p.id }, true, p.id);
                      }
                    }}
                    className={`group flex cursor-pointer items-center justify-between gap-1 rounded-xl px-2.5 py-2 text-[12.5px] transition ${
                      selected
                        ? 'bg-[var(--accent-soft)] font-semibold text-[var(--accent)]'
                        : 'hover:bg-black/5 dark:hover:bg-white/5'
                    }`}
                  >
                    <div className="min-w-0 flex-1">
                      <div className="truncate">{p.name}</div>
                      <div className="text-[10px] opacity-60">
                        {count} 组件
                        {p.matchProcesses.length > 0 ? ` · 自动匹配` : ''}
                      </div>
                    </div>
                    <div className="flex shrink-0 items-center gap-0.5 opacity-0 transition group-hover:opacity-100">
                      <button
                        type="button"
                        disabled={idx === 0}
                        onClick={(e) => {
                          e.stopPropagation();
                          handleMovePage(idx, -1);
                        }}
                        className="cursor-pointer rounded p-0.5 hover:bg-black/10 disabled:opacity-25 dark:hover:bg-white/10"
                        aria-label="上移"
                      >
                        <ArrowUp className="h-3 w-3" />
                      </button>
                      <button
                        type="button"
                        disabled={idx === draft.pages.length - 1}
                        onClick={(e) => {
                          e.stopPropagation();
                          handleMovePage(idx, 1);
                        }}
                        className="cursor-pointer rounded p-0.5 hover:bg-black/10 disabled:opacity-25 dark:hover:bg-white/10"
                        aria-label="下移"
                      >
                        <ArrowDown className="h-3 w-3" />
                      </button>
                      {draft.pages.length > 1 && (
                        <button
                          type="button"
                          onClick={(e) => {
                            e.stopPropagation();
                            handleDeletePage(p.id);
                          }}
                          className="cursor-pointer rounded p-0.5 text-rose-500 hover:bg-rose-500/15"
                          aria-label="删除页面"
                        >
                          <Trash2 className="h-3 w-3" />
                        </button>
                      )}
                    </div>
                  </div>
                );
              })}
            </div>

            <div className="border-t border-[var(--hairline)] pt-2.5">
              <Switch
                size="sm"
                color="#007AFF"
                checked={draft.autoSwitchPages}
                onChange={(autoSwitchPages) =>
                  commitDraft({ ...draft, autoSwitchPages }, currentPage?.id)
                }
                label="随前台窗口自动切页"
              />
            </div>
          </div>

          {/* Center Live Preview & Interactive Canvas */}
          <div className="flex min-h-0 min-w-0 flex-1 flex-col overflow-hidden rounded-2xl border border-[var(--hairline)] bg-[var(--surface-card)] p-3">
            {/* Canvas Toolbar */}
            <div className="mb-2 flex shrink-0 flex-wrap items-center justify-between gap-2 border-b border-[var(--hairline)] pb-2">
              <div className="flex items-center gap-1.5">
                <div className="inline-flex rounded-xl border border-[var(--hairline)] bg-black/[0.03] p-0.5 dark:bg-white/[0.04]">
                  <button
                    type="button"
                    onClick={() => {
                      setOrientation('portrait');
                      setSelectedWidgetId(null);
                    }}
                    className={`flex cursor-pointer items-center gap-1 rounded-lg px-2 py-1 text-[11.5px] font-semibold ${
                      orientation === 'portrait'
                        ? 'bg-white text-[var(--accent)] shadow-sm dark:bg-[#232B3B]'
                        : 'text-[var(--text-muted)]'
                    }`}
                  >
                    <Smartphone className="h-3.5 w-3.5" /> 竖屏 4×10
                  </button>
                  <button
                    type="button"
                    onClick={() => {
                      setOrientation('landscape');
                      setSelectedWidgetId(null);
                    }}
                    className={`flex cursor-pointer items-center gap-1 rounded-lg px-2 py-1 text-[11.5px] font-semibold ${
                      orientation === 'landscape'
                        ? 'bg-white text-[var(--accent)] shadow-sm dark:bg-[#232B3B]'
                        : 'text-[var(--text-muted)]'
                    }`}
                  >
                    <Tablet className="h-3.5 w-3.5 rotate-90" /> 横屏 12×6
                  </button>
                </div>

                <div className="w-40">
                  <GlassSelect
                    aria-label="预览比例"
                    value={ratioPreset}
                    onValueChange={setRatioPreset}
                    options={RATIO_PRESETS}
                  />
                </div>

                <button
                  type="button"
                  onClick={() => setPreviewDark((d) => !d)}
                  title="切换手机预览深浅主题"
                  className="inline-flex h-8 w-8 cursor-pointer items-center justify-center rounded-xl border border-[var(--hairline)] hover:bg-black/5 dark:hover:bg-white/8"
                >
                  {previewDark ? <Sun className="h-3.5 w-3.5" /> : <Moon className="h-3.5 w-3.5" />}
                </button>
              </div>

              <div className="flex items-center gap-1.5">
                <button
                  type="button"
                  disabled={past.length === 0}
                  onClick={handleUndo}
                  title="撤销 (Ctrl+Z)"
                  className="inline-flex h-8 w-8 cursor-pointer items-center justify-center rounded-xl border border-[var(--hairline)] hover:bg-black/5 disabled:opacity-35 dark:hover:bg-white/8"
                >
                  <Undo2 className="h-3.5 w-3.5" />
                </button>
                <button
                  type="button"
                  disabled={future.length === 0}
                  onClick={handleRedo}
                  title="重做 (Ctrl+Y)"
                  className="inline-flex h-8 w-8 cursor-pointer items-center justify-center rounded-xl border border-[var(--hairline)] hover:bg-black/5 disabled:opacity-35 dark:hover:bg-white/8"
                >
                  <Redo2 className="h-3.5 w-3.5" />
                </button>
                <GlassButton
                  size="sm"
                  material="tinted"
                  onClick={() => setAddWidgetOpen(true)}
                  icon={<Plus />}
                  iconPosition="start"
                  className="bg-[#007AFF] text-white dark:bg-[#0A84FF]"
                >
                  添加组件
                </GlassButton>
              </div>
            </div>

            {currentPage && (
              <PhoneCanvasStage
                page={currentPage}
                pages={draft.pages}
                orientation={orientation}
                aspectRatio={resolvedAspectRatio}
                dark={previewDark}
                selectedWidgetId={selectedWidgetId}
                macroGroups={data.config.macroGroups}
                media={data.media}
                volume={data.volume}
                hud={data.hud}
                windows={liveWindows}
                onSelectWidget={setSelectedWidgetId}
                onSelectPage={(pid) => {
                  setSelectedPageId(pid);
                  setSelectedWidgetId(null);
                }}
                onUpdateCanvas={handleUpdateCanvasWidgets}
                onDeleteWidget={handleDeleteWidget}
              />
            )}
          </div>

          {/* Right Inspector */}
          {currentPage && (
            <WidgetInspector
              page={currentPage}
              pages={draft.pages}
              orientation={orientation}
              selectedWidget={selectedWidget}
              macroGroups={data.config.macroGroups}
              onUpdatePage={(patch) => updateCurrentPage((p) => ({ ...p, ...patch }))}
              onUpdateWidget={(wid, updater) => {
                if (!currentCanvas) return;
                handleUpdateCanvasWidgets(
                  currentCanvas.widgets.map((w) => (w.id === wid ? updater(w) : w)),
                );
              }}
              onUpdateCanvas={handleUpdateCanvasWidgets}
              onDeleteWidget={handleDeleteWidget}
              onOpenAddWidget={() => setAddWidgetOpen(true)}
              onJumpEditMacroGroup={(gid) => {
                setMacroEditFocusGroupId(gid);
                setStudioMode('macros');
              }}
            />
          )}
        </div>
      )}

      {/* Add Widget Dialog (11 Adaptive Widgets) */}
      <GlassDialog open={addWidgetOpen} onOpenChange={setAddWidgetOpen}>
        <GlassDialogContent className="w-[min(42rem,calc(100%-2rem))]!">
          <GlassDialogTitle>添加功能组件（{orientation === 'portrait' ? '竖屏 4×10' : '横屏 12×6'}）</GlassDialogTitle>
          <div className="grid max-h-[60vh] grid-cols-2 gap-2.5 overflow-y-auto py-1 pr-1">
            {WIDGET_CATALOG.map((meta) => {
              const [defW, defH] =
                orientation === 'landscape' ? meta.defaultLandscape : meta.defaultPortrait;
              const [minW, minH] =
                orientation === 'landscape' ? meta.minLandscape : meta.minPortrait;
              const canFit = currentCanvas
                ? Boolean(findFirstOpenSlot(currentCanvas, meta.type, orientation))
                : false;
              return (
                <button
                  key={meta.type}
                  type="button"
                  disabled={!canFit}
                  onClick={() => handleAddWidget(meta.type)}
                  className="flex cursor-pointer flex-col items-start gap-1 rounded-2xl border border-[var(--hairline)] bg-[var(--surface-card)] p-3 text-left transition hover:border-[#007AFF]/60 hover:bg-[var(--accent-soft)]/50 disabled:cursor-not-allowed disabled:opacity-45"
                >
                  <div className="flex w-full items-center justify-between gap-2">
                    <span className="text-[13px] font-semibold">{meta.label}</span>
                    <span className="rounded-full bg-black/5 px-2 py-0.5 font-mono text-[10px] text-[var(--text-muted)] dark:bg-white/10">
                      推荐 {defW}×{defH} · 最小 {minW}×{minH}
                    </span>
                  </div>
                  <p className="text-[11.5px] leading-snug text-[var(--text-muted)]">
                    {meta.description}
                  </p>
                </button>
              );
            })}
          </div>
          <GlassDialogFooter>
            <GlassButton size="md" material="clear" onClick={() => setAddWidgetOpen(false)}>
              关闭
            </GlassButton>
          </GlassDialogFooter>
        </GlassDialogContent>
      </GlassDialog>

      {/* New Page From Template Dialog */}
      <GlassDialog
        open={newPageOpen}
        onOpenChange={(o) => {
          setNewPageOpen(o);
          if (!o) setNewPageName('');
        }}
      >
        <GlassDialogContent className="w-[min(36rem,calc(100%-2rem))]!">
          <GlassDialogTitle>新建页面</GlassDialogTitle>
          <div className="space-y-3 py-1">
            <div>
              <div className="mb-1 text-[12px] text-[var(--text-muted)]">页面名称（可选）</div>
              <GlassInput
                size="sm"
                clearable={false}
                value={newPageName}
                onValueChange={setNewPageName}
                placeholder="留空则沿用模板名，如：剪辑工作台"
                className="w-full"
              />
            </div>
            <div className="grid grid-cols-2 gap-2">
              <button
                type="button"
                onClick={() => handleCreatePageFromTemplate(null)}
                className="flex cursor-pointer flex-col items-start rounded-2xl border border-dashed border-[#007AFF]/50 p-3 text-left transition hover:bg-[var(--accent-soft)]/45"
              >
                <span className="text-[13px] font-semibold text-[var(--accent)]">空白画布</span>
                <span className="mt-0.5 text-[11px] text-[var(--text-muted)]">
                  从零自由摆放竖屏与横屏组件
                </span>
              </button>
              {templates.map((tpl) => (
                <button
                  key={tpl.id}
                  type="button"
                  onClick={() => handleCreatePageFromTemplate(tpl)}
                  className="flex cursor-pointer flex-col items-start rounded-2xl border border-[var(--hairline)] p-3 text-left transition hover:border-[#007AFF]/50 hover:bg-[var(--accent-soft)]/45"
                >
                  <span className="text-[13px] font-semibold">{tpl.name}</span>
                  <span className="mt-0.5 text-[11px] text-[var(--text-muted)]">
                    竖屏 {tpl.portrait.widgets.length} 组件 · 横屏 {tpl.landscape.widgets.length} 组件
                  </span>
                </button>
              ))}
            </div>
          </div>
          <GlassDialogFooter>
            <GlassButton size="md" material="clear" onClick={() => setNewPageOpen(false)}>
              取消
            </GlassButton>
          </GlassDialogFooter>
        </GlassDialogContent>
      </GlassDialog>

      {/* Clone From Another Phone Dialog */}
      <GlassDialog open={cloneModalOpen} onOpenChange={setCloneModalOpen}>
        <GlassDialogContent className="w-[min(28rem,calc(100%-2rem))]!">
          <GlassDialogTitle>从其他手机复制布局</GlassDialogTitle>
          <div className="space-y-3 py-1">
            <p className="text-[12px] text-[var(--text-muted)]">
              深拷贝选定来源的全部页面与横竖屏排布到当前目标设备，复制完成后双方依然完全独立。
            </p>
            <div>
              <div className="mb-1 text-[12px] text-[var(--text-muted)]">选择复制来源</div>
              <GlassSelect
                aria-label="选择复制来源"
                value={cloneSourceKey}
                onValueChange={setCloneSourceKey}
                options={cloneSourceOptions}
              />
            </div>
          </div>
          <GlassDialogFooter>
            <GlassButton size="md" material="clear" onClick={() => setCloneModalOpen(false)}>
              取消
            </GlassButton>
            <GlassButton
              size="md"
              material="tinted"
              onClick={() => void handleCloneFromDevice()}
              className="bg-[#007AFF] text-white dark:bg-[#0A84FF]"
            >
              确认复制覆盖
            </GlassButton>
          </GlassDialogFooter>
        </GlassDialogContent>
      </GlassDialog>
    </div>
  );
}
