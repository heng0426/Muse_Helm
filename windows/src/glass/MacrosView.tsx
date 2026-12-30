import {
  useEffect,
  useLayoutEffect,
  useMemo,
  useRef,
  useState,
  type PointerEvent as ReactPointerEvent,
} from 'react';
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
import { BUTTON_ICON_OPTIONS, SemanticButtonIcon } from '@/components/ButtonIcons';
import type { CustomButton, MacroActionType, MacroGroup } from '@/types';

export const ACTION_LABELS: Record<MacroActionType, string> = {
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

export const BUTTON_COLOR_OPTIONS: GlassSelectOption<string>[] = [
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

interface ButtonEditorDialogProps {
  button: CustomButton | null;
  title: string;
  onClose: () => void;
  onSave: (button: CustomButton) => void | Promise<void>;
}

export function ButtonEditorDialog({
  button,
  title,
  onClose,
  onSave,
}: ButtonEditorDialogProps) {
  const [draft, setDraft] = useState<CustomButton | null>(button);
  const [recordingKey, setRecordingKey] = useState(false);
  const recordingRef = useRef(false);

  useEffect(() => {
    setDraft(button ? { ...button, steps: [...(button.steps || [])] } : null);
    if (!button && recordingRef.current) {
      recordingRef.current = false;
      setRecordingKey(false);
      void invoke('cancel_hotkey_recording');
    }
  }, [button]);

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
        setDraft((prev) => (prev ? { ...prev, target: chord } : prev));
        toast.success(`已录制快捷键：${chord}`);
      }
    } catch (e) {
      toast.error(`录制失败: ${String(e)}`);
    } finally {
      recordingRef.current = false;
      setRecordingKey(false);
    }
  };

  const pickExecutable = async () => {
    const selected = await open({
      multiple: false,
      filters: [{ name: '可执行文件', extensions: ['exe', 'bat', 'cmd', 'lnk'] }],
    });
    if (typeof selected === 'string' && draft) {
      setDraft({ ...draft, target: selected });
    }
  };

  const handleClose = () => {
    stopRecordingHotkey();
    onClose();
  };

  const handleConfirm = async () => {
    if (!draft) return;
    if (!draft.label.trim() || !draft.target.trim()) {
      toast.error('请填写按键名称与目标内容');
      return;
    }
    stopRecordingHotkey();
    await onSave(draft);
  };

  return (
    <GlassDialog
      open={Boolean(draft)}
      onOpenChange={(o) => {
        if (!o) handleClose();
      }}
    >
      <GlassDialogContent className="w-[min(34rem,calc(100%-2rem))]!">
        <GlassDialogTitle>{title}</GlassDialogTitle>
        {draft && (
          <div className="space-y-3 py-1">
            <div className="grid grid-cols-2 gap-3">
              <div>
                <div className="mb-1 text-[12px] text-[var(--text-muted)]">名称</div>
                <GlassInput
                  size="sm"
                  clearable={false}
                  value={draft.label}
                  onValueChange={(v) => setDraft({ ...draft, label: v })}
                  placeholder="如：打开 VS Code"
                  className="w-full"
                />
              </div>
              <div>
                <div className="mb-1 text-[12px] text-[var(--text-muted)]">副标题</div>
                <GlassInput
                  size="sm"
                  clearable={false}
                  value={draft.subtitle}
                  onValueChange={(v) => setDraft({ ...draft, subtitle: v })}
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
                  value={draft.actionType}
                  onValueChange={(actionType) => {
                    stopRecordingHotkey();
                    setDraft({ ...draft, actionType });
                  }}
                  options={ACTION_OPTIONS}
                />
              </div>
              <div>
                <div className="mb-1 text-[12px] text-[var(--text-muted)]">色系</div>
                <GlassSelect
                  aria-label="色系"
                  value={draft.color}
                  onValueChange={(color) => setDraft({ ...draft, color })}
                  options={BUTTON_COLOR_OPTIONS}
                />
              </div>
            </div>

            <div>
              <div className="mb-1.5 flex items-center justify-between text-[12px] text-[var(--text-muted)]">
                <span>按键图标</span>
                <span className="font-mono text-[11px] opacity-75">
                  {BUTTON_ICON_OPTIONS.find((o) => o.id === (draft.icon || 'zap'))?.label || draft.icon || '快捷闪电'}
                </span>
              </div>
              <div className="grid grid-cols-10 gap-1.5 rounded-2xl border border-[var(--hairline)] bg-black/[0.025] p-2 dark:bg-white/[0.04]">
                {BUTTON_ICON_OPTIONS.map(({ id, label, Icon }) => {
                  const active = (draft.icon || 'zap').toLowerCase() === id;
                  return (
                    <button
                      key={id}
                      type="button"
                      title={label}
                      aria-label={label}
                      aria-pressed={active}
                      onClick={() => setDraft({ ...draft, icon: id })}
                      className={`flex h-8 w-full cursor-pointer items-center justify-center rounded-xl transition ${
                        active
                          ? 'bg-[#007AFF] text-white shadow-sm ring-2 ring-[#007AFF]/35 dark:bg-[#0A84FF]'
                          : 'text-[var(--text-secondary)] hover:bg-black/8 hover:text-[var(--text-primary)] dark:hover:bg-white/10'
                      }`}
                    >
                      <Icon className="h-3.5 w-3.5" />
                    </button>
                  );
                })}
              </div>
            </div>

            <div>
              <div className="mb-1 text-[12px] text-[var(--text-muted)]">
                {draft.actionType === 'launch_app'
                  ? '软件路径 / 命令名'
                  : draft.actionType === 'hotkey'
                    ? '快捷键组合（支持 F1、Win+Shift+S 等系统/全局快捷键）'
                    : draft.actionType === 'inject_text'
                      ? '待输入文本 / Prompt'
                      : '目标命令或动作 ID'}
              </div>
              <div className="flex items-center gap-2">
                <GlassInput
                  size="sm"
                  clearable={false}
                  readOnly={recordingKey}
                  value={recordingKey ? '请直接按下组合键（Esc 取消）...' : draft.target}
                  onValueChange={(v) => {
                    if (!recordingKey) {
                      setDraft({ ...draft, target: v });
                    }
                  }}
                  placeholder="输入路径、快捷键或文本"
                  className={`w-full min-w-0 flex-1 ${
                    recordingKey ? 'ring-2 ring-[#007AFF]/60' : ''
                  }`}
                  inputClassName={recordingKey ? 'text-[var(--accent)] font-medium' : 'font-mono'}
                />
                {draft.actionType === 'hotkey' && (
                  <GlassButton
                    size="sm"
                    material={recordingKey ? 'tinted' : 'clear'}
                    onClick={() => void startRecordingHotkey()}
                    icon={<Keyboard />}
                    iconPosition="start"
                    className={recordingKey ? 'bg-rose-500 text-white' : undefined}
                  >
                    {recordingKey ? '取消录制' : '录制快捷键'}
                  </GlassButton>
                )}
                {draft.actionType === 'launch_app' && (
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

            {draft.actionType === 'inject_text' && (
              <div className="pt-1">
                <Switch
                  size="sm"
                  color="#007AFF"
                  checked={draft.autoEnter}
                  onChange={(checked) => setDraft({ ...draft, autoEnter: checked })}
                  label="注入文本后自动按回车"
                />
              </div>
            )}

            <GlassDialogFooter>
              <GlassButton size="md" material="clear" onClick={handleClose}>
                取消
              </GlassButton>
              <GlassButton
                size="md"
                material="tinted"
                onClick={() => void handleConfirm()}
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
  );
}

interface MacroGroupsEditorProps {
  macroGroups: MacroGroup[];
  initialGroupId?: string;
  onSaveMacroGroups: (groups: MacroGroup[]) => Promise<void>;
}

interface ActiveDrag {
  btn: CustomButton;
  width: number;
  height: number;
  dropping: boolean;
}

export function MacroGroupsEditor({
  macroGroups,
  initialGroupId,
  onSaveMacroGroups,
}: MacroGroupsEditorProps) {
  const [selectedGroupId, setSelectedGroupId] = useState(
    initialGroupId || macroGroups[0]?.id || '',
  );
  const [editingBtn, setEditingBtn] = useState<CustomButton | null>(null);
  const [isNewBtn, setIsNewBtn] = useState(false);

  const [groupModalOpen, setGroupModalOpen] = useState(false);
  const [groupName, setGroupName] = useState('');

  const [activeDrag, setActiveDrag] = useState<ActiveDrag | null>(null);
  const [dragOrder, setDragOrder] = useState<CustomButton[] | null>(null);
  const [justDroppedId, setJustDroppedId] = useState<string | null>(null);
  const gridRef = useRef<HTMLDivElement>(null);
  const ghostRef = useRef<HTMLDivElement>(null);
  const ghostVeilRef = useRef<HTMLDivElement>(null);
  const ghostAnimRef = useRef<Animation | null>(null);
  const cardRefs = useRef<Map<string, HTMLDivElement>>(new Map());
  const prevRectsRef = useRef<Map<string, DOMRect>>(new Map());
  const runningAnimsRef = useRef<Map<string, Animation>>(new Map());
  const dragOrderRef = useRef<CustomButton[] | null>(null);
  const draggingIdRef = useRef<string | null>(null);
  const dragPosRef = useRef<{ x: number; y: number }>({ x: 0, y: 0 });
  const settlingRef = useRef(false);

  useEffect(() => {
    if (initialGroupId && macroGroups.some((g) => g.id === initialGroupId)) {
      setSelectedGroupId(initialGroupId);
    }
  }, [initialGroupId, macroGroups]);

  const currentGroup = useMemo(
    () => macroGroups.find((g) => g.id === selectedGroupId) || macroGroups[0],
    [macroGroups, selectedGroupId],
  );

  const displayedButtons = dragOrder ?? currentGroup?.buttons ?? [];

  useLayoutEffect(() => {
    if (prevRectsRef.current.size === 0) return;
    const prevMap = prevRectsRef.current;
    prevRectsRef.current = new Map();
    const draggedId = draggingIdRef.current;

    cardRefs.current.forEach((el, id) => {
      if (id === draggedId) return;
      const prev = prevMap.get(id);
      if (!prev) return;
      const existing = runningAnimsRef.current.get(id);
      if (existing) {
        existing.cancel();
        runningAnimsRef.current.delete(id);
      }
      const next = el.getBoundingClientRect();
      const dx = prev.left - next.left;
      const dy = prev.top - next.top;
      if (Math.abs(dx) < 0.5 && Math.abs(dy) < 0.5) return;
      const anim = el.animate(
        [
          { transform: `translate3d(${dx}px, ${dy}px, 0)` },
          { transform: 'translate3d(0, 0, 0)' },
        ],
        { duration: 260, easing: 'cubic-bezier(0.22, 1, 0.36, 1)' },
      );
      runningAnimsRef.current.set(id, anim);
      anim.onfinish = () => {
        if (runningAnimsRef.current.get(id) === anim) {
          runningAnimsRef.current.delete(id);
        }
      };
    });
  }, [dragOrder]);

  useLayoutEffect(() => {
    if (!activeDrag || activeDrag.dropping) return;
    const el = ghostRef.current;
    if (!el) return;
    const { x, y } = dragPosRef.current;
    el.style.transform = `translate3d(${x}px, ${y}px, 0)`;
    ghostAnimRef.current?.cancel();
    ghostAnimRef.current = el.animate(
      [
        { scale: '1', boxShadow: '0 0 0 0px rgba(0,122,255,0), 0 4px 12px rgba(15,23,42,0.08)' },
        { scale: '1.035', boxShadow: '0 0 0 2px rgba(0,122,255,0.45), 0 22px 46px rgba(15,23,42,0.22)' },
      ],
      { duration: 140, easing: 'cubic-bezier(0.22, 1, 0.36, 1)', fill: 'forwards' },
    );
  }, [activeDrag?.btn.id]);

  const persist = async (nextGroups: MacroGroup[]): Promise<boolean> => {
    try {
      await onSaveMacroGroups(nextGroups);
      return true;
    } catch (e) {
      toast.error(`保存按键组失败: ${String(e)}`);
      return false;
    }
  };

  const handleCreateGroup = async () => {
    const trimmed = groupName.trim();
    if (!trimmed) {
      toast.error('请填写按键组名称');
      return;
    }
    const id = `group-${Date.now()}`;
    const next: MacroGroup = { id, name: trimmed, icon: 'sparkles', buttons: [] };
    const updated = [...macroGroups, next];
    setSelectedGroupId(id);
    setGroupModalOpen(false);
    setGroupName('');
    if (await persist(updated)) {
      toast.success(`已创建共享按键组「${trimmed}」`);
    }
  };

  const handleDeleteGroup = async (id: string) => {
    if (macroGroups.length <= 1) {
      toast.info('至少保留一个按键组');
      return;
    }
    const updated = macroGroups.filter((g) => g.id !== id);
    if (selectedGroupId === id) {
      setSelectedGroupId(updated[0].id);
    }
    if (await persist(updated)) {
      toast.success('已删除按键组');
    }
  };

  const openNewButton = () => {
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

  const handleSaveButton = async (btn: CustomButton) => {
    if (!currentGroup) return;
    const updated = macroGroups.map((g) => {
      if (g.id !== currentGroup.id) return g;
      const buttons = isNewBtn
        ? [...g.buttons, btn]
        : g.buttons.map((b) => (b.id === btn.id ? btn : b));
      return { ...g, buttons };
    });
    setEditingBtn(null);
    if (await persist(updated)) {
      toast.success('按键已保存并同步到在线设备');
    }
  };

  const handleDeleteButton = async (btnId: string) => {
    if (!currentGroup) return;
    const updated = macroGroups.map((g) =>
      g.id === currentGroup.id
        ? { ...g, buttons: g.buttons.filter((b) => b.id !== btnId) }
        : g,
    );
    if (await persist(updated)) {
      toast.success('已移除按键');
    }
  };

  const startCardPointerDrag = (e: ReactPointerEvent<HTMLDivElement>, btn: CustomButton) => {
    if (e.button !== 0 || !currentGroup || settlingRef.current) return;
    if ((e.target as HTMLElement).closest('button')) return;

    const cardEl = cardRefs.current.get(btn.id);
    if (!cardEl) return;
    const rect = cardEl.getBoundingClientRect();
    const startX = e.clientX;
    const startY = e.clientY;
    const offsetX = startX - rect.left;
    const offsetY = startY - rect.top;
    const initialButtons = [...currentGroup.buttons];
    const initialIds = initialButtons.map((b) => b.id).join(',');
    const groupId = currentGroup.id;

    let dragging = false;
    let slotRects: DOMRect[] = [];
    let startScrollTop = 0;

    const onPointerMove = (ev: PointerEvent) => {
      const dx = ev.clientX - startX;
      const dy = ev.clientY - startY;
      const gx = ev.clientX - offsetX;
      const gy = ev.clientY - offsetY;

      if (!dragging) {
        if (Math.hypot(dx, dy) < 5) return;
        dragging = true;
        setJustDroppedId(null);
        document.body.style.userSelect = 'none';
        startScrollTop = gridRef.current?.scrollTop ?? 0;
        slotRects = initialButtons.map((b) => {
          const el = cardRefs.current.get(b.id);
          return el ? el.getBoundingClientRect() : new DOMRect();
        });
        draggingIdRef.current = btn.id;
        dragPosRef.current = { x: gx, y: gy };
        dragOrderRef.current = [...initialButtons];
        setDragOrder(dragOrderRef.current);
        setActiveDrag({ btn, width: rect.width, height: rect.height, dropping: false });
        return;
      }

      dragPosRef.current = { x: gx, y: gy };
      if (ghostRef.current) {
        ghostRef.current.style.transform = `translate3d(${gx}px, ${gy}px, 0)`;
      }

      const list = dragOrderRef.current;
      if (!list || slotRects.length !== list.length) return;
      const scrollDelta = (gridRef.current?.scrollTop ?? 0) - startScrollTop;
      const testY = ev.clientY + scrollDelta;

      let targetIdx = -1;
      for (let i = 0; i < slotRects.length; i++) {
        const r = slotRects[i];
        if (ev.clientX >= r.left && ev.clientX <= r.right && testY >= r.top && testY <= r.bottom) {
          targetIdx = i;
          break;
        }
      }
      if (targetIdx < 0) return;
      const fromIdx = list.findIndex((b) => b.id === btn.id);
      if (fromIdx < 0 || fromIdx === targetIdx) return;

      const snap = new Map<string, DOMRect>();
      cardRefs.current.forEach((el, id) => snap.set(id, el.getBoundingClientRect()));
      prevRectsRef.current = snap;

      const next = [...list];
      const [moved] = next.splice(fromIdx, 1);
      next.splice(targetIdx, 0, moved);
      dragOrderRef.current = next;
      setDragOrder(next);
    };

    const finishDrag = () => {
      window.removeEventListener('pointermove', onPointerMove);
      window.removeEventListener('pointerup', finishDrag);
      window.removeEventListener('pointercancel', finishDrag);
      document.body.style.userSelect = '';
      if (!dragging) return;

      const finalOrder = dragOrderRef.current;
      const orderChanged = Boolean(
        finalOrder && finalOrder.map((b) => b.id).join(',') !== initialIds,
      );
      const savePromise =
        orderChanged && finalOrder
          ? persist(macroGroups.map((g) => (g.id === groupId ? { ...g, buttons: finalOrder } : g)))
          : Promise.resolve(false);

      const ghostEl = ghostRef.current;
      const veilEl = ghostVeilRef.current;
      const destRect = cardRefs.current.get(btn.id)?.getBoundingClientRect();
      settlingRef.current = true;
      setActiveDrag((prev) => (prev ? { ...prev, dropping: true } : null));

      const landPromise =
        ghostEl && destRect
          ? new Promise<void>((resolve) => {
              const { x, y } = dragPosRef.current;
              ghostAnimRef.current?.cancel();
              ghostAnimRef.current = null;
              if (veilEl) {
                veilEl.animate([{ opacity: 0.92 }, { opacity: 0 }], {
                  duration: 200,
                  easing: 'cubic-bezier(0.22, 1, 0.36, 1)',
                  fill: 'forwards',
                });
              }
              const anim = ghostEl.animate(
                [
                  { transform: `translate3d(${x}px, ${y}px, 0)`, scale: '1.035' },
                  { transform: `translate3d(${destRect.left}px, ${destRect.top}px, 0)`, scale: '1' },
                ],
                { duration: 200, easing: 'cubic-bezier(0.22, 1, 0.36, 1)', fill: 'forwards' },
              );
              anim.onfinish = () => resolve();
              anim.oncancel = () => resolve();
            })
          : Promise.resolve();

      void landPromise.then(() => {
        setJustDroppedId(btn.id);
        setActiveDrag(null);
        draggingIdRef.current = null;
        settlingRef.current = false;
        void savePromise.then((ok) => {
          dragOrderRef.current = null;
          setDragOrder(null);
          if (ok) toast.success('按键顺序已更新并同步');
        });
      });
    };

    window.addEventListener('pointermove', onPointerMove);
    window.addEventListener('pointerup', finishDrag);
    window.addEventListener('pointercancel', finishDrag);
  };

  return (
    <div className="flex min-h-0 flex-1 gap-4 overflow-hidden">
      <div className="flex min-h-0 w-56 shrink-0 flex-col gap-3 overflow-hidden rounded-2xl border border-[var(--hairline)] bg-[var(--surface-card)] p-3.5">
        <div className="flex shrink-0 items-center justify-between">
          <span className="text-[13px] font-semibold">共享按键组</span>
          <GlassButton
            size="sm"
            onClick={() => setGroupModalOpen(true)}
            icon={<Plus />}
            iconPosition="start"
          >
            新建
          </GlassButton>
        </div>

        <div className="scroll-stable min-h-0 flex-1 space-y-1.5 overflow-x-hidden overflow-y-auto pr-0.5">
          {macroGroups.map((g) => {
            const selected = g.id === currentGroup?.id;
            return (
              <div
                key={g.id}
                onClick={() => setSelectedGroupId(g.id)}
                className={`group flex cursor-pointer items-center justify-between rounded-xl px-3 py-2.5 text-[13px] transition ${
                  selected
                    ? 'bg-[var(--accent-soft)] font-semibold text-[var(--accent)]'
                    : 'hover:bg-black/5 dark:hover:bg-white/5'
                }`}
              >
                <span className="truncate">{g.name}</span>
                <div className="flex items-center gap-1.5">
                  <span className="text-[11px] opacity-65 tabular-nums">{g.buttons.length}</span>
                  {macroGroups.length > 1 && (
                    <button
                      type="button"
                      onClick={(e) => {
                        e.stopPropagation();
                        void handleDeleteGroup(g.id);
                      }}
                      className="opacity-0 transition group-hover:opacity-80 hover:text-rose-500"
                      aria-label="删除按键组"
                    >
                      <Trash2 className="h-3.5 w-3.5" />
                    </button>
                  )}
                </div>
              </div>
            );
          })}
        </div>
      </div>

      <div className="flex min-h-0 min-w-0 flex-1 flex-col gap-3 overflow-hidden rounded-2xl border border-[var(--hairline)] bg-[var(--surface-card)] p-4">
        {currentGroup && (
          <>
            <div className="flex shrink-0 items-center justify-between gap-3 border-b border-[var(--hairline)] pb-3">
              <div className="min-w-0">
                <div className="truncate text-[15px] font-semibold">{currentGroup.name}</div>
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

            <div
              ref={gridRef}
              className="scroll-stable grid min-h-0 flex-1 grid-cols-3 content-start gap-3 overflow-x-hidden overflow-y-auto px-1 pt-1.5 pb-2"
            >
              {displayedButtons.map((btn) => {
                const isDragging = activeDrag?.btn.id === btn.id;
                const isDropping = isDragging && activeDrag.dropping;
                return (
                  <div
                    key={btn.id}
                    ref={(el) => {
                      if (el) cardRefs.current.set(btn.id, el);
                      else cardRefs.current.delete(btn.id);
                    }}
                    onPointerDown={(e) => startCardPointerDrag(e, btn)}
                    onPointerLeave={() => {
                      if (justDroppedId === btn.id) setJustDroppedId(null);
                    }}
                    className={`group relative flex cursor-grab flex-col justify-between rounded-2xl border p-3.5 transition-[transform,translate,scale,box-shadow] duration-200 ease-out select-none active:cursor-grabbing ${
                      COLOR_STYLES[btn.color] || COLOR_STYLES.neutral
                    } ${
                      isDropping
                        ? 'invisible'
                        : isDragging
                          ? 'border-dashed opacity-30'
                          : activeDrag || justDroppedId === btn.id
                            ? ''
                            : 'hover:-translate-y-0.5 hover:shadow-[0_8px_22px_rgba(15,23,42,0.09)]'
                    }`}
                  >
                    <div className="flex items-start justify-between gap-2">
                      <div className="flex min-w-0 items-center gap-1.5">
                        <GripVertical className="h-3.5 w-3.5 shrink-0 text-[var(--text-muted)] opacity-55 transition group-hover:opacity-90" />
                        <span className="inline-flex h-5 w-5 shrink-0 items-center justify-center rounded-lg bg-black/6 text-[var(--text-primary)] dark:bg-white/10">
                          <SemanticButtonIcon name={btn.icon} className="h-3 w-3" />
                        </span>
                        <span className="truncate text-[13px] font-semibold">{btn.label}</span>
                      </div>
                      <div className="flex shrink-0 items-center gap-1 opacity-0 transition group-hover:opacity-100">
                        <button
                          type="button"
                          onClick={() => {
                            setIsNewBtn(false);
                            setEditingBtn(btn);
                          }}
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

      {activeDrag && (
        <div
          ref={ghostRef}
          style={{
            position: 'fixed',
            left: 0,
            top: 0,
            width: activeDrag.width,
            height: activeDrag.height,
            zIndex: 60,
            transform: `translate3d(${dragPosRef.current.x}px, ${dragPosRef.current.y}px, 0)`,
            scale: '1.035',
            boxShadow: '0 0 0 2px rgba(0,122,255,0.45), 0 22px 46px rgba(15,23,42,0.22)',
            willChange: 'transform',
          }}
          className="pointer-events-none rounded-2xl"
        >
          <div
            ref={ghostVeilRef}
            style={{ opacity: 0.92 }}
            className="pointer-events-none absolute inset-0 rounded-2xl bg-[var(--surface-card-solid)]"
          />
          <div
            className={`relative flex h-full w-full flex-col justify-between rounded-2xl border p-3.5 ${
              COLOR_STYLES[activeDrag.btn.color] || COLOR_STYLES.neutral
            }`}
          >
            <div className="flex items-center gap-1.5">
              <GripVertical className="h-3.5 w-3.5 shrink-0 text-[var(--text-muted)] opacity-55" />
              <span className="inline-flex h-5 w-5 shrink-0 items-center justify-center rounded-lg bg-black/6 text-[var(--text-primary)] dark:bg-white/10">
                <SemanticButtonIcon name={activeDrag.btn.icon} className="h-3 w-3" />
              </span>
              <span className="truncate text-[13px] font-semibold">{activeDrag.btn.label}</span>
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
        </div>
      )}

      <ButtonEditorDialog
        button={editingBtn}
        title={isNewBtn ? '添加自定义按键' : '编辑按键'}
        onClose={() => setEditingBtn(null)}
        onSave={handleSaveButton}
      />

      <GlassDialog
        open={groupModalOpen}
        onOpenChange={(o) => {
          setGroupModalOpen(o);
          if (!o) setGroupName('');
        }}
      >
        <GlassDialogContent className="w-[min(28rem,calc(100%-2rem))]!">
          <GlassDialogTitle>新建共享按键组</GlassDialogTitle>
          <div className="py-1">
            <div className="mb-1 text-[12px] text-[var(--text-muted)]">按键组名称</div>
            <GlassInput
              size="sm"
              clearable={false}
              value={groupName}
              onValueChange={setGroupName}
              placeholder="如：会议速记 / 剪辑快捷键"
              className="w-full"
            />
          </div>
          <GlassDialogFooter>
            <GlassButton size="md" material="clear" onClick={() => setGroupModalOpen(false)}>
              取消
            </GlassButton>
            <GlassButton
              size="md"
              material="tinted"
              onClick={() => void handleCreateGroup()}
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
