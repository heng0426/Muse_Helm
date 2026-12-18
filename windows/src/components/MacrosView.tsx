import { useEffect, useMemo, useRef, useState, type PointerEvent as ReactPointerEvent } from 'react';
import { invoke } from '@tauri-apps/api/core';
import { open } from '@tauri-apps/plugin-dialog';
import {
  FolderOpen,
  GripVertical,
  Keyboard,
  Pencil,
  Plus,
  Save,
  Trash2,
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
import { ProcessMatcherBar } from '@/components/ProcessMatcherBar';
import type { CustomButton, MacroActionType, SceneProfile } from '@/types';

interface MacrosViewProps {
  profiles: SceneProfile[];
  activeProfileId: string;
  autoSwitchProfiles: boolean;
  onSaveProfiles: (
    profiles: SceneProfile[],
    activeProfileId: string,
  ) => Promise<void>;
  onToggleAutoSwitch: (enabled: boolean) => Promise<void>;
}

const ACTION_LABELS: Record<MacroActionType, string> = {
  launch_app: '打开 / 置顶软件',
  hotkey: '快捷键组合',
  inject_text: '输入常用 Prompt / 文本',
  macro_sequence: '多步宏序列',
  run_command: '执行本地命令',
  console_action: '控制台动作',
};

const ACTION_OPTIONS: GlassSelectOption<MacroActionType>[] = (
  Object.entries(ACTION_LABELS) as [MacroActionType, string][]
).map(([value, label]) => ({ value, label }));

const COLOR_OPTIONS: GlassSelectOption<string>[] = [
  { value: 'neutral', label: '柔和中性', dotClassName: 'bg-slate-400' },
  { value: 'primary', label: '主色高亮', dotClassName: 'bg-blue-500' },
  { value: 'secondary', label: '靛紫强调', dotClassName: 'bg-indigo-500' },
  { value: 'tertiary', label: '薄荷清透', dotClassName: 'bg-emerald-500' },
  { value: 'danger', label: '警示红', dotClassName: 'bg-rose-500' },
];

const COLOR_STYLES: Record<string, string> = {
  primary: 'border-blue-500/35 bg-blue-500/12',
  secondary: 'border-indigo-500/35 bg-indigo-500/12',
  tertiary: 'border-emerald-500/35 bg-emerald-500/12',
  danger: 'border-rose-500/35 bg-rose-500/12',
  neutral: 'border-[var(--hairline)] bg-[var(--surface-card)]',
};

interface ActiveDrag {
  btn: CustomButton;
  width: number;
  height: number;
  offsetX: number;
  offsetY: number;
  x: number;
  y: number;
}

export function MacrosView({
  profiles,
  activeProfileId,
  autoSwitchProfiles,
  onSaveProfiles,
  onToggleAutoSwitch,
}: MacrosViewProps) {
  const [selectedProfileId, setSelectedProfileId] = useState(
    activeProfileId || profiles[0]?.id || '',
  );
  const [autoSwitch, setAutoSwitch] = useState(autoSwitchProfiles);
  const lastSyncedAutoRef = useRef(autoSwitchProfiles);

  const [editingBtn, setEditingBtn] = useState<CustomButton | null>(null);
  const [isNewBtn, setIsNewBtn] = useState(false);
  const [recordingKey, setRecordingKey] = useState(false);

  const [profileModalOpen, setProfileModalOpen] = useState(false);
  const [profileName, setProfileName] = useState('');
  const [profileProcs, setProfileProcs] = useState<string[]>([]);

  // Pointer-based drag-and-drop state (immune to WebView2/Tauri native DnD interception)
  const [activeDrag, setActiveDrag] = useState<ActiveDrag | null>(null);
  const [dragOrder, setDragOrder] = useState<CustomButton[] | null>(null);
  const cardRefs = useRef<Map<string, HTMLDivElement>>(new Map());
  const dragOrderRef = useRef<CustomButton[] | null>(null);
  const recordingRef = useRef(false);

  useEffect(() => {
    if (autoSwitchProfiles === lastSyncedAutoRef.current) return;
    lastSyncedAutoRef.current = autoSwitchProfiles;
    setAutoSwitch(autoSwitchProfiles);
  }, [autoSwitchProfiles]);

  useEffect(() => {
    return () => {
      if (recordingRef.current) {
        recordingRef.current = false;
        void invoke('cancel_hotkey_recording');
      }
    };
  }, []);

  useEffect(() => {
    if (!recordingKey) return;
    const onBlur = () => {
      if (recordingRef.current) {
        recordingRef.current = false;
        setRecordingKey(false);
        void invoke('cancel_hotkey_recording');
      }
    };
    window.addEventListener('blur', onBlur);
    return () => window.removeEventListener('blur', onBlur);
  }, [recordingKey]);

  const currentProfile = useMemo(
    () => profiles.find((p) => p.id === selectedProfileId) || profiles[0],
    [profiles, selectedProfileId],
  );

  const displayedButtons = dragOrder ?? currentProfile?.buttons ?? [];

  const persist = async (
    nextProfiles: SceneProfile[],
    nextActiveId = activeProfileId,
  ): Promise<boolean> => {
    try {
      await onSaveProfiles(nextProfiles, nextActiveId);
      return true;
    } catch (e) {
      toast.error(`保存失败: ${String(e)}`);
      return false;
    }
  };

  const handleToggleAutoSwitch = async (checked: boolean) => {
    setAutoSwitch(checked);
    lastSyncedAutoRef.current = checked;
    try {
      await onToggleAutoSwitch(checked);
      toast.success(
        checked
          ? '已开启跟随前台窗口切换'
          : '已关闭跟随前台窗口切换（手机端不再随窗口切换）',
      );
    } catch (e) {
      setAutoSwitch(autoSwitchProfiles);
      lastSyncedAutoRef.current = autoSwitchProfiles;
      toast.error(`切换失败: ${String(e)}`);
    }
  };

  const handleSetActiveProfile = (id: string) => {
    setSelectedProfileId(id);
    void persist(profiles, id);
  };

  const handleCreateProfile = async () => {
    const trimmed = profileName.trim();
    if (!trimmed) {
      toast.error('请填写场景名称');
      return;
    }
    const id = `scene-${Date.now()}`;
    const next: SceneProfile = {
      id,
      name: trimmed,
      icon: 'sparkles',
      matchProcesses: profileProcs,
      buttons: [],
    };
    const updated = [...profiles, next];
    setSelectedProfileId(id);
    setProfileModalOpen(false);
    setProfileName('');
    setProfileProcs([]);
    if (await persist(updated, id)) {
      toast.success(`已创建场景「${trimmed}」`);
    }
  };

  const handleDeleteProfile = async (id: string) => {
    if (profiles.length <= 1) {
      toast.info('至少保留一个场景');
      return;
    }
    const updated = profiles.filter((p) => p.id !== id);
    const nextActive = updated[0].id;
    setSelectedProfileId(nextActive);
    if (await persist(updated, nextActive)) {
      toast.success('已删除场景');
    }
  };

  const handleUpdateMatchProcesses = (list: string[]) => {
    if (!currentProfile) return;
    const updated = profiles.map((p) =>
      p.id === currentProfile.id ? { ...p, matchProcesses: list } : p,
    );
    void persist(updated);
  };

  const stopRecordingHotkey = () => {
    if (recordingRef.current) {
      recordingRef.current = false;
      setRecordingKey(false);
      void invoke('cancel_hotkey_recording');
    } else {
      setRecordingKey(false);
    }
  };

  const startRecordingHotkey = async () => {
    if (recordingRef.current) {
      stopRecordingHotkey();
      return;
    }
    recordingRef.current = true;
    setRecordingKey(true);
    try {
      const chord = await invoke<string | null>('record_hotkey_once');
      if (chord && chord.trim()) {
        setEditingBtn((prev) => (prev ? { ...prev, target: chord } : prev));
        toast.success(`已录制快捷键：${chord}`);
      }
    } catch (e) {
      toast.error(`录制失败: ${String(e)}`);
    } finally {
      recordingRef.current = false;
      setRecordingKey(false);
    }
  };

  const closeEditDialog = () => {
    stopRecordingHotkey();
    setEditingBtn(null);
  };

  const openNewButton = () => {
    stopRecordingHotkey();
    setIsNewBtn(true);
    setEditingBtn({
      id: `btn-${Date.now()}`,
      label: '',
      subtitle: '',
      icon: 'zap',
      color: 'neutral',
      actionType: 'hotkey',
      target: '',
      args: '',
      autoEnter: false,
      steps: [],
    });
  };

  const openEditButton = (btn: CustomButton) => {
    stopRecordingHotkey();
    setIsNewBtn(false);
    setEditingBtn({ ...btn, steps: [...(btn.steps || [])] });
  };

  const handleSaveButton = async () => {
    if (!currentProfile || !editingBtn) return;
    if (!editingBtn.label.trim() || !editingBtn.target.trim()) {
      toast.error('请填写按键名称与目标内容');
      return;
    }
    stopRecordingHotkey();
    const updated = profiles.map((p) => {
      if (p.id !== currentProfile.id) return p;
      const buttons = isNewBtn
        ? [...p.buttons, editingBtn]
        : p.buttons.map((b) => (b.id === editingBtn.id ? editingBtn : b));
      return { ...p, buttons };
    });
    setEditingBtn(null);
    if (await persist(updated)) {
      toast.success('按键已保存并同步到手机');
    }
  };

  const handleDeleteButton = async (btnId: string) => {
    if (!currentProfile) return;
    const updated = profiles.map((p) =>
      p.id === currentProfile.id
        ? { ...p, buttons: p.buttons.filter((b) => b.id !== btnId) }
        : p,
    );
    if (await persist(updated)) {
      toast.success('已移除按键');
    }
  };

  const startCardPointerDrag = (
    e: ReactPointerEvent<HTMLDivElement>,
    btn: CustomButton,
  ) => {
    if (e.button !== 0 || !currentProfile) return;
    if ((e.target as HTMLElement).closest('button')) return;

    const cardEl = cardRefs.current.get(btn.id);
    if (!cardEl) return;
    const rect = cardEl.getBoundingClientRect();
    const startX = e.clientX;
    const startY = e.clientY;
    const offsetX = startX - rect.left;
    const offsetY = startY - rect.top;
    const initialButtons = [...currentProfile.buttons];
    const initialIds = initialButtons.map((b) => b.id).join(',');
    const profileId = currentProfile.id;

    let dragging = false;

    const onPointerMove = (ev: PointerEvent) => {
      const dx = ev.clientX - startX;
      const dy = ev.clientY - startY;
      if (!dragging) {
        if (Math.hypot(dx, dy) < 5) return;
        dragging = true;
        document.body.style.userSelect = 'none';
        dragOrderRef.current = [...initialButtons];
        setDragOrder(dragOrderRef.current);
      }

      setActiveDrag({
        btn,
        width: rect.width,
        height: rect.height,
        offsetX,
        offsetY,
        x: ev.clientX - offsetX,
        y: ev.clientY - offsetY,
      });

      const list = dragOrderRef.current;
      if (!list) return;

      for (const candidate of list) {
        if (candidate.id === btn.id) continue;
        const el = cardRefs.current.get(candidate.id);
        if (!el) continue;
        const r = el.getBoundingClientRect();
        if (
          ev.clientX >= r.left &&
          ev.clientX <= r.right &&
          ev.clientY >= r.top &&
          ev.clientY <= r.bottom
        ) {
          const fromIdx = list.findIndex((b) => b.id === btn.id);
          const toIdx = list.findIndex((b) => b.id === candidate.id);
          if (fromIdx >= 0 && toIdx >= 0 && fromIdx !== toIdx) {
            const next = [...list];
            const [moved] = next.splice(fromIdx, 1);
            next.splice(toIdx, 0, moved);
            dragOrderRef.current = next;
            setDragOrder(next);
          }
          break;
        }
      }
    };

    const finishDrag = () => {
      window.removeEventListener('pointermove', onPointerMove);
      window.removeEventListener('pointerup', finishDrag);
      window.removeEventListener('pointercancel', finishDrag);
      document.body.style.userSelect = '';

      const finalOrder = dragOrderRef.current;
      dragOrderRef.current = null;
      setActiveDrag(null);
      setDragOrder(null);

      if (dragging && finalOrder) {
        const finalIds = finalOrder.map((b) => b.id).join(',');
        if (finalIds !== initialIds) {
          const updated = profiles.map((p) =>
            p.id === profileId ? { ...p, buttons: finalOrder } : p,
          );
          void persist(updated).then((ok) => {
            if (ok) toast.success('按键顺序已更新并同步');
          });
        }
      }
    };

    window.addEventListener('pointermove', onPointerMove);
    window.addEventListener('pointerup', finishDrag);
    window.addEventListener('pointercancel', finishDrag);
  };

  const pickExecutable = async () => {
    const selected = await open({
      multiple: false,
      filters: [{ name: '可执行文件', extensions: ['exe', 'bat', 'cmd', 'lnk'] }],
    });
    if (typeof selected === 'string' && editingBtn) {
      setEditingBtn({ ...editingBtn, target: selected });
    }
  };

  return (
    <div className="flex h-full gap-4">
      {/* Left Scene Rail */}
      <div className="flex w-60 shrink-0 flex-col gap-3 rounded-2xl border border-[var(--hairline)] bg-[var(--surface-card)] p-3.5">
        <div className="flex items-center justify-between">
          <span className="text-[13px] font-semibold">多场景列表</span>
          <GlassButton
            size="sm"
            onClick={() => setProfileModalOpen(true)}
            icon={<Plus />}
            iconPosition="start"
          >
            新建
          </GlassButton>
        </div>

        <div className="flex-1 space-y-1.5 overflow-y-auto pr-0.5">
          {profiles.map((p) => {
            const selected = p.id === currentProfile?.id;
            const liveActive = p.id === activeProfileId;
            return (
              <div
                key={p.id}
                onClick={() => handleSetActiveProfile(p.id)}
                className={`group flex cursor-pointer items-center justify-between rounded-xl px-3 py-2.5 text-[13px] transition ${
                  selected
                    ? 'bg-[var(--accent-soft)] font-semibold text-[var(--accent)]'
                    : 'hover:bg-black/5 dark:hover:bg-white/5'
                }`}
              >
                <div className="flex min-w-0 items-center gap-2">
                  <span
                    className={`h-1.5 w-1.5 shrink-0 rounded-full ${
                      liveActive ? 'bg-emerald-500' : 'bg-transparent'
                    }`}
                  />
                  <span className="truncate">{p.name}</span>
                </div>
                <div className="flex items-center gap-1.5">
                  <span className="text-[11px] opacity-65 tabular-nums">
                    {p.buttons.length}
                  </span>
                  {profiles.length > 1 && (
                    <button
                      type="button"
                      onClick={(e) => {
                        e.stopPropagation();
                        void handleDeleteProfile(p.id);
                      }}
                      className="opacity-0 transition group-hover:opacity-80 hover:text-rose-500"
                      aria-label="删除场景"
                    >
                      <Trash2 className="h-3.5 w-3.5" />
                    </button>
                  )}
                </div>
              </div>
            );
          })}
        </div>

        <div className="border-t border-[var(--hairline)] pt-3">
          <Switch
            size="sm"
            color="#007AFF"
            checked={autoSwitch}
            onChange={(checked) => void handleToggleAutoSwitch(checked)}
            label="跟随前台窗口切换"
          />
        </div>
      </div>

      {/* Right Buttons Matrix */}
      <div className="flex min-w-0 flex-1 flex-col gap-3 rounded-2xl border border-[var(--hairline)] bg-[var(--surface-card)] p-4">
        {currentProfile && (
          <>
            <div className="space-y-2.5 border-b border-[var(--hairline)] pb-3">
              <div className="flex items-center justify-between gap-3">
                <div className="flex min-w-0 items-center gap-2.5">
                  <span className="truncate text-[15px] font-semibold">
                    {currentProfile.name}
                  </span>
                  {currentProfile.id === activeProfileId && (
                    <span className="inline-flex shrink-0 items-center gap-1 rounded-full bg-emerald-500/12 px-2 py-0.5 text-[10.5px] font-medium text-emerald-600 dark:text-emerald-400">
                      <span className="h-1.5 w-1.5 rounded-full bg-emerald-500" />
                      手机当前生效
                    </span>
                  )}
                </div>
                <GlassButton
                  size="sm"
                  material="tinted"
                  onClick={openNewButton}
                  icon={<Plus />}
                  iconPosition="start"
                  className="bg-[#007AFF] text-white dark:bg-[#0A84FF]"
                >
                  添加按键
                </GlassButton>
              </div>

              <div className="flex items-center gap-2">
                <span className="shrink-0 text-[11.5px] text-[var(--text-muted)]">
                  自动匹配程序
                </span>
                <ProcessMatcherBar
                  processes={currentProfile.matchProcesses}
                  onChange={handleUpdateMatchProcesses}
                />
              </div>
            </div>

            <div className="grid flex-1 grid-cols-3 content-start gap-3 overflow-y-auto px-1 pt-1.5 pb-2">
              {displayedButtons.map((btn) => {
                const isDragging = activeDrag?.btn.id === btn.id;
                return (
                  <div
                    key={btn.id}
                    ref={(el) => {
                      if (el) cardRefs.current.set(btn.id, el);
                      else cardRefs.current.delete(btn.id);
                    }}
                    onPointerDown={(e) => startCardPointerDrag(e, btn)}
                    className={`group relative flex cursor-grab flex-col justify-between rounded-2xl border p-3.5 transition-[transform,opacity,box-shadow] duration-150 select-none active:cursor-grabbing ${
                      COLOR_STYLES[btn.color] || COLOR_STYLES.neutral
                    } ${
                      isDragging
                        ? 'scale-[0.98] border-dashed opacity-35'
                        : 'hover:-translate-y-0.5 hover:shadow-[0_6px_18px_rgba(15,23,42,0.07)]'
                    }`}
                  >
                    <div className="flex items-start justify-between gap-2">
                      <div className="flex min-w-0 items-center gap-1.5">
                        <GripVertical className="h-3.5 w-3.5 shrink-0 text-[var(--text-muted)] opacity-55 transition group-hover:opacity-90" />
                        <span className="truncate text-[13px] font-semibold">{btn.label}</span>
                      </div>
                      <div className="flex shrink-0 items-center gap-1 opacity-0 transition group-hover:opacity-100">
                        <button
                          type="button"
                          onClick={() => openEditButton(btn)}
                          aria-label="编辑按键"
                          className="cursor-pointer rounded-lg p-1 hover:bg-black/10 dark:hover:bg-white/10"
                        >
                          <Pencil className="h-3.5 w-3.5" />
                        </button>
                        <button
                          type="button"
                          onClick={() => void handleDeleteButton(btn.id)}
                          aria-label="删除按键"
                          className="cursor-pointer rounded-lg p-1 text-rose-500 hover:bg-rose-500/15"
                        >
                          <Trash2 className="h-3.5 w-3.5" />
                        </button>
                      </div>
                    </div>
                    <div className="mt-2 space-y-0.5">
                      <div className="truncate text-[11px] text-[var(--text-muted)]">
                        {ACTION_LABELS[btn.actionType]}
                      </div>
                      <div className="truncate font-mono text-[11px] text-[var(--text-secondary)]">
                        {btn.target}
                      </div>
                    </div>
                  </div>
                );
              })}
            </div>
          </>
        )}
      </div>

      {/* Floating Lifted Drag Ghost */}
      {activeDrag && (
        <div
          style={{
            position: 'fixed',
            left: activeDrag.x,
            top: activeDrag.y,
            width: activeDrag.width,
            height: activeDrag.height,
            zIndex: 60,
          }}
          className={`pointer-events-none flex scale-[1.03] flex-col justify-between rounded-2xl border p-3.5 shadow-[0_20px_42px_rgba(15,23,42,0.22)] ring-2 ring-[#007AFF]/45 backdrop-blur-xl ${
            COLOR_STYLES[activeDrag.btn.color] || COLOR_STYLES.neutral
          }`}
        >
          <div className="flex items-center gap-1.5">
            <GripVertical className="h-3.5 w-3.5 shrink-0 text-[var(--accent)]" />
            <span className="truncate text-[13px] font-semibold">
              {activeDrag.btn.label}
            </span>
          </div>
          <div className="mt-2 space-y-0.5">
            <div className="truncate text-[11px] text-[var(--text-muted)]">
              {ACTION_LABELS[activeDrag.btn.actionType]}
            </div>
            <div className="truncate font-mono text-[11px] text-[var(--text-secondary)]">
              {activeDrag.btn.target}
            </div>
          </div>
        </div>
      )}

      {/* Edit / Add Button Dialog */}
      <GlassDialog
        open={Boolean(editingBtn)}
        onOpenChange={(o) => {
          if (!o) closeEditDialog();
        }}
      >
        <GlassDialogContent className="w-[min(34rem,calc(100%-2rem))]!">
          <GlassDialogTitle>{isNewBtn ? '添加自定义按键' : '编辑按键'}</GlassDialogTitle>
          {editingBtn && (
            <div className="space-y-3 py-1">
              <div className="grid grid-cols-2 gap-3">
                <div>
                  <div className="mb-1 text-[12px] text-[var(--text-muted)]">名称</div>
                  <GlassInput
                    size="sm"
                    clearable={false}
                    value={editingBtn.label}
                    onValueChange={(v) => setEditingBtn({ ...editingBtn, label: v })}
                    placeholder="如：打开 VS Code"
                    className="w-full"
                  />
                </div>
                <div>
                  <div className="mb-1 text-[12px] text-[var(--text-muted)]">副标题</div>
                  <GlassInput
                    size="sm"
                    clearable={false}
                    value={editingBtn.subtitle}
                    onValueChange={(v) => setEditingBtn({ ...editingBtn, subtitle: v })}
                    placeholder="如：Ctrl+Shift+P"
                    className="w-full"
                  />
                </div>
              </div>

              <div className="grid grid-cols-2 gap-3">
                <div>
                  <div className="mb-1 text-[12px] text-[var(--text-muted)]">动作类型</div>
                  <GlassSelect<MacroActionType>
                    aria-label="动作类型"
                    value={editingBtn.actionType}
                    onValueChange={(actionType) => {
                      stopRecordingHotkey();
                      setEditingBtn({ ...editingBtn, actionType });
                    }}
                    options={ACTION_OPTIONS}
                  />
                </div>
                <div>
                  <div className="mb-1 text-[12px] text-[var(--text-muted)]">色系</div>
                  <GlassSelect
                    aria-label="色系"
                    value={editingBtn.color}
                    onValueChange={(color) => setEditingBtn({ ...editingBtn, color })}
                    options={COLOR_OPTIONS}
                  />
                </div>
              </div>

              <div>
                <div className="mb-1 text-[12px] text-[var(--text-muted)]">
                  {editingBtn.actionType === 'launch_app'
                    ? '软件路径 / 命令名'
                    : editingBtn.actionType === 'hotkey'
                      ? '快捷键组合（支持 F1、Win+Shift+S 等系统/全局快捷键）'
                      : editingBtn.actionType === 'inject_text'
                        ? '待输入文本 / Prompt'
                        : '目标命令或动作 ID'}
                </div>
                <div className="flex items-center gap-2">
                  <GlassInput
                    size="sm"
                    clearable={false}
                    readOnly={recordingKey}
                    value={recordingKey ? '请直接按下组合键（Esc 取消）...' : editingBtn.target}
                    onValueChange={(v) => {
                      if (!recordingKey) {
                        setEditingBtn({ ...editingBtn, target: v });
                      }
                    }}
                    placeholder="输入路径、快捷键或文本"
                    className={`w-full min-w-0 flex-1 ${
                      recordingKey ? 'ring-2 ring-[#007AFF]/60' : ''
                    }`}
                    inputClassName={recordingKey ? 'text-[var(--accent)] font-medium' : 'font-mono'}
                  />
                  {editingBtn.actionType === 'hotkey' && (
                    <GlassButton
                      size="sm"
                      material={recordingKey ? 'tinted' : 'clear'}
                      onClick={() => void startRecordingHotkey()}
                      icon={<Keyboard />}
                      iconPosition="start"
                      className={
                        recordingKey ? 'bg-rose-500 text-white' : undefined
                      }
                    >
                      {recordingKey ? '取消录制' : '录制快捷键'}
                    </GlassButton>
                  )}
                  {editingBtn.actionType === 'launch_app' && (
                    <GlassButton
                      size="sm"
                      onClick={() => void pickExecutable()}
                      icon={<FolderOpen />}
                      iconPosition="start"
                    >
                      选择文件
                    </GlassButton>
                  )}
                </div>
              </div>

              {editingBtn.actionType === 'inject_text' && (
                <div className="pt-1">
                  <Switch
                    size="sm"
                    color="#007AFF"
                    checked={editingBtn.autoEnter}
                    onChange={(checked) => setEditingBtn({ ...editingBtn, autoEnter: checked })}
                    label="注入文本后自动按回车"
                  />
                </div>
              )}

              <GlassDialogFooter>
                <GlassButton size="md" material="clear" onClick={closeEditDialog}>
                  取消
                </GlassButton>
                <GlassButton
                  size="md"
                  material="tinted"
                  onClick={() => void handleSaveButton()}
                  icon={<Save />}
                  iconPosition="start"
                  className="bg-[#007AFF] text-white dark:bg-[#0A84FF]"
                >
                  保存按键
                </GlassButton>
              </GlassDialogFooter>
            </div>
          )}
        </GlassDialogContent>
      </GlassDialog>

      {/* New Profile Dialog */}
      <GlassDialog
        open={profileModalOpen}
        onOpenChange={(o) => {
          setProfileModalOpen(o);
          if (!o) {
            setProfileName('');
            setProfileProcs([]);
          }
        }}
      >
        <GlassDialogContent className="w-[min(32rem,calc(100%-2rem))]!">
          <GlassDialogTitle>新建场景</GlassDialogTitle>
          <div className="space-y-3 py-1">
            <div>
              <div className="mb-1 text-[12px] text-[var(--text-muted)]">场景名称</div>
              <GlassInput
                size="sm"
                clearable={false}
                value={profileName}
                onValueChange={setProfileName}
                placeholder="场景名称（如：会议记录）"
                className="w-full"
              />
            </div>
            <div>
              <div className="mb-1 text-[12px] text-[var(--text-muted)]">
                自动匹配程序（可选）
              </div>
              <ProcessMatcherBar
                compact
                processes={profileProcs}
                onChange={setProfileProcs}
              />
            </div>
          </div>
          <GlassDialogFooter>
            <GlassButton
              size="md"
              material="clear"
              onClick={() => setProfileModalOpen(false)}
            >
              取消
            </GlassButton>
            <GlassButton
              size="md"
              material="tinted"
              onClick={() => void handleCreateProfile()}
              className="bg-[#007AFF] text-white dark:bg-[#0A84FF]"
            >
              创建
            </GlassButton>
          </GlassDialogFooter>
        </GlassDialogContent>
      </GlassDialog>
    </div>
  );
}
