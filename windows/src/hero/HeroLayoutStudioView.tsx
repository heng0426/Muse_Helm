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
import {
  Button,
  Card,
  Chip,
  Input,
  Kbd,
  Label,
  Modal,
  ScrollShadow,
  Separator,
  Surface,
  Switch,
  Tabs,
  TextField,
  Tooltip,
} from '@heroui/react';
import { notify } from '@/lib/notify';
import { PhoneCanvasStage } from '@/components/layout/PhoneCanvasStage';
import { HeroSelect, type HeroSelectOption } from './HeroSelect';
import { HeroMacroGroupsEditor } from './HeroMacrosView';
import { HeroWidgetInspector } from './HeroWidgetInspector';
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

interface HeroLayoutStudioViewProps {
  data: DashboardPayload;
  onRefreshState: () => Promise<void>;
}

interface LayoutDraftState {
  pages: WorkspacePage[];
  activePageId: string;
  autoSwitchPages: boolean;
}

const RATIO_PRESETS: HeroSelectOption<string>[] = [
  { value: 'auto', label: '跟随已连手机比例' },
  { value: '2.22', label: '20:9 直板机（小米 11）' },
  { value: '2.16', label: '19.5:9 全面屏' },
  { value: '1.60', label: '16:10 平板' },
];

export function HeroLayoutStudioView({
  data,
  onRefreshState,
}: HeroLayoutStudioViewProps) {
  const [studioMode, setStudioMode] = useState<'canvas' | 'macros'>('canvas');
  const [macroEditFocusGroupId, setMacroEditFocusGroupId] = useState<string | undefined>();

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
    return Array.from(map.values()).sort((a, b) => {
      if (a.online !== b.online) return a.online ? -1 : 1;
      return a.name.localeCompare(b.name);
    });
  }, [data.devices, data.config.deviceLayouts]);

  const [targetDeviceKey, setTargetDeviceKey] = useState<string>(
    () => deviceOptions[0]?.key || DEFAULT_TEMPLATE_KEY,
  );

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
  const [previewDark, setPreviewDark] = useState<boolean>(() =>
    document.documentElement.classList.contains('dark'),
  );
  const [liveSync, setLiveSync] = useState<boolean>(true);
  const [followPreviewPage, setFollowPreviewPage] = useState<boolean>(true);
  const [dirtyPendingPush, setDirtyPendingPush] = useState<boolean>(false);

  const [past, setPast] = useState<LayoutDraftState[]>([]);
  const [future, setFuture] = useState<LayoutDraftState[]>([]);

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
        notify.error(`保存布局失败: ${String(e)}`);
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
      notify.error('当前画布已满，请先缩小或删除其他组件腾出空位');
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
    notify.success(`已添加「${meta.label}」`);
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
    notify.success(`已新建页面「${page.name}」`);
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
      notify.info('至少需要保留 1 个页面');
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
      notify.success('已深拷贝布局，之后可独立调整互不影响');
    } catch (e) {
      notify.error(`复制布局失败: ${String(e)}`);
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
      notify.success('已将此手机布局设为新设备默认模板');
    } catch (e) {
      notify.error(`设置默认模板失败: ${String(e)}`);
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
      notify.success('已恢复出厂 5 套默认页面');
    } catch (e) {
      notify.error(`重置失败: ${String(e)}`);
    }
  };

  const deviceSelectOptions: HeroSelectOption<string>[] = [
    ...deviceOptions.map((d) => ({
      value: d.key,
      label: `${d.name}${d.online ? ' · 在线' : ' · 离线'}${d.hasLayout ? '' : ' (默认)'}`,
      dotClassName: d.online ? 'bg-success' : 'bg-muted/50',
    })),
    {
      value: DEFAULT_TEMPLATE_KEY,
      label: '新设备默认模板',
      dotClassName: 'bg-accent',
    },
  ];

  const cloneSourceOptions = deviceSelectOptions.filter((o) => o.value !== targetDeviceKey);

  return (
    <div className="flex h-full min-h-0 flex-col gap-3 overflow-hidden">
      {/* Top Studio Control Strip */}
      <Surface
        variant="default"
        className="flex min-h-[52px] shrink-0 items-center justify-between gap-2.5 rounded-2xl px-3.5 py-2 shadow-surface"
      >
        <div className="flex min-w-0 items-center gap-2">
          <Tabs
            selectedKey={studioMode}
            onSelectionChange={(key) => {
              if (key === 'canvas' || key === 'macros') setStudioMode(key);
            }}
            className="w-auto"
          >
            <Tabs.ListContainer>
              <Tabs.List aria-label="工作台视图切换" className="p-0.5">
                <Tabs.Tab id="canvas" className="h-7.5 gap-1.5 px-3 text-xs">
                  <LayoutGrid className="size-3.5" />
                  画布排布
                  <Tabs.Indicator />
                </Tabs.Tab>
                <Tabs.Tab id="macros" className="h-7.5 gap-1.5 px-3 text-xs">
                  <Keyboard className="size-3.5" />
                  按键组库 ({data.config.macroGroups.length})
                  <Tabs.Indicator />
                </Tabs.Tab>
              </Tabs.List>
            </Tabs.ListContainer>
          </Tabs>

          {studioMode === 'canvas' && (
            <>
              <Separator orientation="vertical" className="h-5" />

              <div className="w-44">
                <HeroSelect
                  aria-label="选择目标手机"
                  value={targetDeviceKey}
                  onValueChange={setTargetDeviceKey}
                  options={deviceSelectOptions}
                />
              </div>

              {cloneSourceOptions.length > 0 && (
                <Tooltip>
                  <Button
                    size="sm"
                    variant="secondary"
                    onPress={() => {
                      setCloneSourceKey(cloneSourceOptions[0].value);
                      setCloneModalOpen(true);
                    }}
                    className="[&_svg]:size-3.5"
                  >
                    <Copy />
                    复制自其他
                  </Button>
                  <Tooltip.Content>深拷贝其他设备的全套页面布局</Tooltip.Content>
                </Tooltip>
              )}

              {targetDeviceKey !== DEFAULT_TEMPLATE_KEY && (
                <Tooltip>
                  <Button
                    size="sm"
                    variant="secondary"
                    onPress={() => void handleSetAsDefaultTemplate()}
                    className="[&_svg]:size-3.5"
                  >
                    <BookmarkCheck />
                    设为默认
                  </Button>
                  <Tooltip.Content>将此手机布局保存为新设备默认模板</Tooltip.Content>
                </Tooltip>
              )}

              <Tooltip>
                <Button
                  isIconOnly
                  size="sm"
                  variant="tertiary"
                  aria-label="恢复出厂 5 套默认页面"
                  onPress={() => void handleResetFactory()}
                  className="[&_svg]:size-3.5"
                >
                  <RotateCcw />
                </Button>
                <Tooltip.Content>恢复 5 套出厂默认页面</Tooltip.Content>
              </Tooltip>
            </>
          )}
        </div>

        {studioMode === 'canvas' && (
          <div className="flex h-8.5 shrink-0 items-center gap-3">
            <Switch
              size="sm"
              isSelected={liveSync}
              onChange={(checked) => {
                setLiveSync(checked);
                if (checked && dirtyPendingPush) {
                  void persistDraftNow(draft, true, selectedPageId);
                }
              }}
            >
              <Switch.Content className="gap-2 text-xs">
                <Switch.Control>
                  <Switch.Thumb />
                </Switch.Control>
                实时同步
              </Switch.Content>
            </Switch>

            {liveSync && targetDeviceKey !== DEFAULT_TEMPLATE_KEY && (
              <Switch
                size="sm"
                isSelected={followPreviewPage}
                onChange={setFollowPreviewPage}
              >
                <Switch.Content className="gap-2 text-xs">
                  <Switch.Control>
                    <Switch.Thumb />
                  </Switch.Control>
                  跟随预览页
                </Switch.Content>
              </Switch>
            )}

            {(!liveSync || dirtyPendingPush) && (
              <Button
                size="sm"
                variant="primary"
                onPress={() => void persistDraftNow(draft, true, selectedPageId)}
                className="[&_svg]:size-3.5"
              >
                <Send />
                {dirtyPendingPush ? '推送改动' : '同步手机'}
              </Button>
            )}
          </div>
        )}
      </Surface>

      {studioMode === 'macros' ? (
        <HeroMacroGroupsEditor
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
        <div className="flex min-h-0 flex-1 gap-3.5 overflow-hidden">
          {/* Left Page Rail */}
          <Card className="flex min-h-0 w-48 shrink-0 flex-col gap-2.5 overflow-hidden p-3">
            <div className="flex shrink-0 items-center justify-between gap-1.5">
              <span className="text-[13px] font-semibold text-foreground">
                页面 ({draft.pages.length})
              </span>
              <Button
                size="sm"
                variant="secondary"
                onPress={() => setNewPageOpen(true)}
                className="h-7 px-2 text-xs [&_svg]:size-3.5"
              >
                <Plus />
                新建
              </Button>
            </div>

            <ScrollShadow className="min-h-0 flex-1 space-y-1 pr-0.5">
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
                    className={`group flex cursor-pointer items-center justify-between gap-1 rounded-xl px-2.5 py-2 text-[12.5px] transition-colors ${
                      selected
                        ? 'bg-accent-soft font-medium text-accent'
                        : 'text-foreground/85 hover:bg-surface-secondary'
                    }`}
                  >
                    <div className="min-w-0 flex-1">
                      <div className="truncate">{p.name}</div>
                      <div className="text-[10.5px] opacity-65">
                        {count} 组件
                        {p.matchProcesses.length > 0 ? ' · 自动匹配' : ''}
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
                        className="cursor-pointer rounded p-0.5 hover:bg-default disabled:opacity-25"
                        aria-label="上移"
                      >
                        <ArrowUp className="size-3" />
                      </button>
                      <button
                        type="button"
                        disabled={idx === draft.pages.length - 1}
                        onClick={(e) => {
                          e.stopPropagation();
                          handleMovePage(idx, 1);
                        }}
                        className="cursor-pointer rounded p-0.5 hover:bg-default disabled:opacity-25"
                        aria-label="下移"
                      >
                        <ArrowDown className="size-3" />
                      </button>
                      {draft.pages.length > 1 && (
                        <button
                          type="button"
                          onClick={(e) => {
                            e.stopPropagation();
                            handleDeletePage(p.id);
                          }}
                          className="cursor-pointer rounded p-0.5 text-danger hover:bg-danger/15"
                          aria-label="删除页面"
                        >
                          <Trash2 className="size-3" />
                        </button>
                      )}
                    </div>
                  </div>
                );
              })}
            </ScrollShadow>

            <Separator />

            <Switch
              size="sm"
              isSelected={draft.autoSwitchPages}
              onChange={(autoSwitchPages) =>
                commitDraft({ ...draft, autoSwitchPages }, currentPage?.id)
              }
            >
              <Switch.Content className="gap-2 text-[12px]">
                <Switch.Control>
                  <Switch.Thumb />
                </Switch.Control>
                随前台窗口自动切页
              </Switch.Content>
            </Switch>
          </Card>

          {/* Center Interactive Phone Canvas */}
          <Card className="flex min-h-0 min-w-0 flex-1 flex-col overflow-hidden p-3">
            <div className="mb-2 flex min-h-8.5 shrink-0 items-center justify-between gap-2 pb-2">
              <div className="flex min-w-0 items-center gap-2">
                <Tabs
                  selectedKey={orientation}
                  onSelectionChange={(key) => {
                    if (key === 'portrait' || key === 'landscape') {
                      setOrientation(key);
                      setSelectedWidgetId(null);
                    }
                  }}
                  className="w-auto shrink-0"
                >
                  <Tabs.ListContainer>
                    <Tabs.List aria-label="画布方向" className="p-0.5">
                      <Tabs.Tab id="portrait" className="h-7 gap-1 px-2.5 text-xs">
                        <Smartphone className="size-3.5" />
                        竖屏 4×10
                        <Tabs.Indicator />
                      </Tabs.Tab>
                      <Tabs.Tab id="landscape" className="h-7 gap-1 px-2.5 text-xs">
                        <Tablet className="size-3.5 rotate-90" />
                        横屏 12×6
                        <Tabs.Indicator />
                      </Tabs.Tab>
                    </Tabs.List>
                  </Tabs.ListContainer>
                </Tabs>

                <div className="w-36 shrink-0">
                  <HeroSelect
                    aria-label="预览比例"
                    value={ratioPreset}
                    onValueChange={setRatioPreset}
                    options={RATIO_PRESETS}
                  />
                </div>

                <Tooltip>
                  <Button
                    isIconOnly
                    size="sm"
                    variant="secondary"
                    aria-label="切换预览深浅主题"
                    onPress={() => setPreviewDark((d) => !d)}
                    className="[&_svg]:size-3.5"
                  >
                    {previewDark ? <Sun /> : <Moon />}
                  </Button>
                  <Tooltip.Content>
                    {previewDark ? '预览浅色手机主题' : '预览深色手机主题'}
                  </Tooltip.Content>
                </Tooltip>
              </div>

              <div className="flex items-center gap-1.5">
                <Tooltip>
                  <Button
                    isIconOnly
                    size="sm"
                    variant="secondary"
                    isDisabled={past.length === 0}
                    aria-label="撤销"
                    onPress={handleUndo}
                    className="[&_svg]:size-3.5"
                  >
                    <Undo2 />
                  </Button>
                  <Tooltip.Content className="flex items-center gap-1.5">
                    <span>撤销</span>
                    <Kbd>
                      <Kbd.Content>Ctrl+Z</Kbd.Content>
                    </Kbd>
                  </Tooltip.Content>
                </Tooltip>

                <Tooltip>
                  <Button
                    isIconOnly
                    size="sm"
                    variant="secondary"
                    isDisabled={future.length === 0}
                    aria-label="重做"
                    onPress={handleRedo}
                    className="[&_svg]:size-3.5"
                  >
                    <Redo2 />
                  </Button>
                  <Tooltip.Content className="flex items-center gap-1.5">
                    <span>重做</span>
                    <Kbd>
                      <Kbd.Content>Ctrl+Y</Kbd.Content>
                    </Kbd>
                  </Tooltip.Content>
                </Tooltip>

                <Button
                  size="sm"
                  variant="primary"
                  onPress={() => setAddWidgetOpen(true)}
                  className="[&_svg]:size-3.5"
                >
                  <Plus />
                  添加组件
                </Button>
              </div>
            </div>

            <Separator />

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
          </Card>

          {/* Right Inspector */}
          {currentPage && (
            <HeroWidgetInspector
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

      {/* Add Widget Modal */}
      <Modal.Backdrop isOpen={addWidgetOpen} onOpenChange={setAddWidgetOpen} variant="blur">
        <Modal.Container placement="center" scroll="inside">
          <Modal.Dialog className="w-[min(42rem,calc(100vw-2rem))] max-w-none">
            <Modal.CloseTrigger />
            <Modal.Header>
              <Modal.Heading>
                添加功能组件（{orientation === 'portrait' ? '竖屏 4×10' : '横屏 12×6'}）
              </Modal.Heading>
            </Modal.Header>
            <Modal.Body>
              <div className="grid max-h-[58vh] grid-cols-2 gap-2.5 overflow-y-auto pr-1">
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
                      className="flex cursor-pointer flex-col items-start gap-1.5 rounded-2xl border border-border bg-surface-secondary/70 p-3.5 text-left transition-colors hover:border-accent/55 hover:bg-accent-soft/50 disabled:cursor-not-allowed disabled:opacity-45"
                    >
                      <div className="flex w-full items-center justify-between gap-2">
                        <span className="text-[13px] font-semibold text-foreground">
                          {meta.label}
                        </span>
                        <Chip size="sm" variant="soft" color="default" className="font-mono text-[10px]">
                          {defW}×{defH} (最小 {minW}×{minH})
                        </Chip>
                      </div>
                      <p className="text-xs leading-snug text-muted">{meta.description}</p>
                    </button>
                  );
                })}
              </div>
            </Modal.Body>
            <Modal.Footer>
              <Button variant="secondary" onPress={() => setAddWidgetOpen(false)}>
                关闭
              </Button>
            </Modal.Footer>
          </Modal.Dialog>
        </Modal.Container>
      </Modal.Backdrop>

      {/* New Page Modal */}
      <Modal.Backdrop
        isOpen={newPageOpen}
        onOpenChange={(o) => {
          setNewPageOpen(o);
          if (!o) setNewPageName('');
        }}
        variant="blur"
      >
        <Modal.Container placement="center" scroll="inside">
          <Modal.Dialog className="w-[min(36rem,calc(100vw-2rem))] max-w-none">
            <Modal.CloseTrigger />
            <Modal.Header>
              <Modal.Heading>新建页面</Modal.Heading>
            </Modal.Header>
            <Modal.Body className="space-y-4">
              <TextField fullWidth variant="secondary" value={newPageName} onChange={setNewPageName}>
                <Label className="text-xs text-muted">页面名称（可选）</Label>
                <Input variant="secondary" placeholder="留空则沿用模板名，如：剪辑工作台" className="h-9 text-[13px]" />
              </TextField>

              <div className="grid grid-cols-2 gap-2.5">
                <button
                  type="button"
                  onClick={() => handleCreatePageFromTemplate(null)}
                  className="flex cursor-pointer flex-col items-start rounded-2xl border border-dashed border-accent/55 bg-accent-soft/35 p-3.5 text-left transition-colors hover:bg-accent-soft/65"
                >
                  <span className="text-[13px] font-semibold text-accent">空白画布</span>
                  <span className="mt-0.5 text-xs text-muted">
                    从零自由摆放竖屏与横屏组件
                  </span>
                </button>
                {templates.map((tpl) => (
                  <button
                    key={tpl.id}
                    type="button"
                    onClick={() => handleCreatePageFromTemplate(tpl)}
                    className="flex cursor-pointer flex-col items-start rounded-2xl border border-border bg-surface-secondary/70 p-3.5 text-left transition-colors hover:border-accent/50 hover:bg-accent-soft/45"
                  >
                    <span className="text-[13px] font-semibold text-foreground">{tpl.name}</span>
                    <span className="mt-0.5 text-xs text-muted">
                      竖屏 {tpl.portrait.widgets.length} 组件 · 横屏 {tpl.landscape.widgets.length} 组件
                    </span>
                  </button>
                ))}
              </div>
            </Modal.Body>
            <Modal.Footer>
              <Button variant="secondary" onPress={() => setNewPageOpen(false)}>
                取消
              </Button>
            </Modal.Footer>
          </Modal.Dialog>
        </Modal.Container>
      </Modal.Backdrop>

      {/* Clone From Another Device Modal */}
      <Modal.Backdrop isOpen={cloneModalOpen} onOpenChange={setCloneModalOpen} variant="blur">
        <Modal.Container placement="center">
          <Modal.Dialog className="w-[min(28rem,calc(100vw-2rem))] max-w-none">
            <Modal.CloseTrigger />
            <Modal.Header>
              <Modal.Heading>从其他手机复制布局</Modal.Heading>
            </Modal.Header>
            <Modal.Body className="space-y-3.5">
              <p className="text-xs leading-relaxed text-muted">
                深拷贝选定来源的全部页面与横竖屏排布到当前目标设备，复制完成后双方依然完全独立。
              </p>
              <div className="space-y-1.5">
                <Label className="block text-xs text-muted">选择复制来源</Label>
                <HeroSelect
                  aria-label="选择复制来源"
                  value={cloneSourceKey}
                  onValueChange={setCloneSourceKey}
                  options={cloneSourceOptions}
                />
              </div>
            </Modal.Body>
            <Modal.Footer>
              <Button variant="secondary" onPress={() => setCloneModalOpen(false)}>
                取消
              </Button>
              <Button variant="primary" onPress={() => void handleCloneFromDevice()}>
                确认复制覆盖
              </Button>
            </Modal.Footer>
          </Modal.Dialog>
        </Modal.Container>
      </Modal.Backdrop>
    </div>
  );
}
