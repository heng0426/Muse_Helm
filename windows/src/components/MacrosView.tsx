import { useMemo, useState } from 'react';
import { open } from '@tauri-apps/plugin-dialog';
import {
  FolderOpen,
  GripVertical,
  Pencil,
  Plus,
  Save,
  Trash2,
} from 'lucide-react';
import { GlassButton } from '@/components/liquid-glass/glass-button';
import {
  GlassDialog,
  GlassDialogClose,
  GlassDialogContent,
  GlassDialogFooter,
  GlassDialogTitle,
} from '@/components/liquid-glass/glass-dialog';
import { GlassInput } from '@/components/liquid-glass/glass-input';
import { Switch } from '@/components/liquid-glass/controls/Switch';
import { toast } from '@/components/liquid-glass/glass-toast';
import type { CustomButton, MacroActionType, SceneProfile } from '@/types';

interface MacrosViewProps {
  profiles: SceneProfile[];
  activeProfileId: string;
  autoSwitchProfiles: boolean;
  onSaveProfiles: (
    profiles: SceneProfile[],
    activeProfileId: string,
    autoSwitch: boolean,
  ) => Promise<void>;
}

const ACTION_LABELS: Record<MacroActionType, string> = {
  launch_app: '打开 / 置顶软件',
  hotkey: '快捷键组合',
  inject_text: '输入常用 Prompt / 文本',
  macro_sequence: '多步宏序列',
  run_command: '执行本地命令',
  console_action: '控制台动作',
};

const COLOR_STYLES: Record<string, string> = {
  primary: 'border-blue-500/35 bg-blue-500/12',
  secondary: 'border-indigo-500/35 bg-indigo-500/12',
  tertiary: 'border-emerald-500/35 bg-emerald-500/12',
  danger: 'border-rose-500/35 bg-rose-500/12',
  neutral: 'border-[var(--hairline)] bg-[var(--surface-card)]',
};

export function MacrosView({
  profiles,
  activeProfileId,
  autoSwitchProfiles,
  onSaveProfiles,
}: MacrosViewProps) {
  const [selectedProfileId, setSelectedProfileId] = useState(
    activeProfileId || profiles[0]?.id || '',
  );
  const [draggingId, setDraggingId] = useState<string | null>(null);
  const [editingBtn, setEditingBtn] = useState<CustomButton | null>(null);
  const [isNewBtn, setIsNewBtn] = useState(false);
  const [recordingKey, setRecordingKey] = useState(false);

  const [profileModalOpen, setProfileModalOpen] = useState(false);
  const [profileName, setProfileName] = useState('');
  const [profileProcs, setProfileProcs] = useState('');

  const currentProfile = useMemo(
    () => profiles.find((p) => p.id === selectedProfileId) || profiles[0],
    [profiles, selectedProfileId],
  );

  const persist = async (
    nextProfiles: SceneProfile[],
    nextActiveId = activeProfileId,
    nextAuto = autoSwitchProfiles,
  ) => {
    try {
      await onSaveProfiles(nextProfiles, nextActiveId, nextAuto);
    } catch (e) {
      toast.error(`保存失败: ${String(e)}`);
    }
  };

  const handleToggleAutoSwitch = (checked: boolean) => {
    void persist(profiles, activeProfileId, checked);
  };

  const handleSetActiveProfile = (id: string) => {
    setSelectedProfileId(id);
    void persist(profiles, id, autoSwitchProfiles);
  };

  const handleCreateProfile = async () => {
    const trimmed = profileName.trim();
    if (!trimmed) return;
    const id = `scene-${Date.now()}`;
    const next: SceneProfile = {
      id,
      name: trimmed,
      icon: 'sparkles',
      matchProcesses: profileProcs
        .split(',')
        .map((s) => s.trim())
        .filter(Boolean),
      buttons: [],
    };
    const updated = [...profiles, next];
    setSelectedProfileId(id);
    setProfileModalOpen(false);
    setProfileName('');
    setProfileProcs('');
    await persist(updated, id, autoSwitchProfiles);
    toast.success(`已创建场景「${trimmed}」`);
  };

  const handleDeleteProfile = async (id: string) => {
    if (profiles.length <= 1) {
      toast.info('至少保留一个场景');
      return;
    }
    const updated = profiles.filter((p) => p.id !== id);
    const nextActive = updated[0].id;
    setSelectedProfileId(nextActive);
    await persist(updated, nextActive, autoSwitchProfiles);
    toast.success('已删除场景');
  };

  const handleUpdateMatchProcesses = (raw: string) => {
    if (!currentProfile) return;
    const list = raw
      .split(',')
      .map((s) => s.trim())
      .filter(Boolean);
    const updated = profiles.map((p) =>
      p.id === currentProfile.id ? { ...p, matchProcesses: list } : p,
    );
    void persist(updated);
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

  const openEditButton = (btn: CustomButton) => {
    setIsNewBtn(false);
    setEditingBtn({ ...btn, steps: [...(btn.steps || [])] });
  };

  const handleSaveButton = async () => {
    if (!currentProfile || !editingBtn) return;
    if (!editingBtn.label.trim() || !editingBtn.target.trim()) {
      toast.error('请填写按键名称与目标内容');
      return;
    }
    const updated = profiles.map((p) => {
      if (p.id !== currentProfile.id) return p;
      const buttons = isNewBtn
        ? [...p.buttons, editingBtn]
        : p.buttons.map((b) => (b.id === editingBtn.id ? editingBtn : b));
      return { ...p, buttons };
    });
    setEditingBtn(null);
    await persist(updated);
    toast.success('按键已保存并同步到手机');
  };

  const handleDeleteButton = async (btnId: string) => {
    if (!currentProfile) return;
    const updated = profiles.map((p) =>
      p.id === currentProfile.id
        ? { ...p, buttons: p.buttons.filter((b) => b.id !== btnId) }
        : p,
    );
    await persist(updated);
    toast.success('已移除按键');
  };

  const handleReorder = (fromId: string, toId: string) => {
    if (!currentProfile || fromId === toId) return;
    const list = [...currentProfile.buttons];
    const fromIdx = list.findIndex((b) => b.id === fromId);
    const toIdx = list.findIndex((b) => b.id === toId);
    if (fromIdx < 0 || toIdx < 0) return;
    const [moved] = list.splice(fromIdx, 1);
    list.splice(toIdx, 0, moved);
    const updated = profiles.map((p) =>
      p.id === currentProfile.id ? { ...p, buttons: list } : p,
    );
    void persist(updated);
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
      <div className="flex w-60 shrink-0 flex-col gap-3 rounded-2xl border border-[var(--hairline)] bg-[var(--surface-card)] p-3.5 backdrop-blur-md">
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
            const active = p.id === currentProfile?.id;
            return (
              <div
                key={p.id}
                onClick={() => handleSetActiveProfile(p.id)}
                className={`group flex cursor-pointer items-center justify-between rounded-xl px-3 py-2.5 text-[13px] transition ${
                  active
                    ? 'bg-[var(--accent-soft)] font-semibold text-[var(--accent)]'
                    : 'hover:bg-black/5 dark:hover:bg-white/5'
                }`}
              >
                <span className="truncate">{p.name}</span>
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
            checked={autoSwitchProfiles}
            onChange={handleToggleAutoSwitch}
            label="跟随前台窗口切换"
          />
        </div>
      </div>

      {/* Right Buttons Matrix */}
      <div className="flex min-w-0 flex-1 flex-col gap-3 rounded-2xl border border-[var(--hairline)] bg-[var(--surface-card)] p-4 backdrop-blur-md">
        {currentProfile && (
          <>
            <div className="flex flex-wrap items-center justify-between gap-3 border-b border-[var(--hairline)] pb-3">
              <div className="flex min-w-0 flex-1 items-center gap-3">
                <span className="text-[15px] font-semibold">{currentProfile.name}</span>
                <GlassInput
                  size="sm"
                  value={currentProfile.matchProcesses.join(', ')}
                  onValueChange={handleUpdateMatchProcesses}
                  placeholder="自动匹配进程名，如 Code.exe, Douyin.exe"
                  aria-label="自动切换匹配进程"
                  className="max-w-xs flex-1"
                />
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

            <div className="grid grid-cols-3 gap-3 overflow-y-auto pr-1">
              {currentProfile.buttons.map((btn) => (
                <div
                  key={btn.id}
                  draggable
                  onDragStart={() => setDraggingId(btn.id)}
                  onDragOver={(e) => {
                    e.preventDefault();
                    if (draggingId && draggingId !== btn.id) {
                      handleReorder(draggingId, btn.id);
                    }
                  }}
                  onDragEnd={() => setDraggingId(null)}
                  className={`group relative flex cursor-grab flex-col justify-between rounded-2xl border p-3.5 transition-transform duration-150 active:cursor-grabbing ${
                    COLOR_STYLES[btn.color] || COLOR_STYLES.neutral
                  } ${draggingId === btn.id ? 'scale-95 opacity-60' : 'hover:-translate-y-0.5'}`}
                >
                  <div className="flex items-start justify-between gap-2">
                    <div className="flex items-center gap-1.5">
                      <GripVertical className="h-3.5 w-3.5 text-[var(--text-muted)] opacity-50" />
                      <span className="text-[13px] font-semibold">{btn.label}</span>
                    </div>
                    <div className="flex items-center gap-1 opacity-0 transition group-hover:opacity-100">
                      <button
                        type="button"
                        onClick={() => openEditButton(btn)}
                        aria-label="编辑按键"
                        className="rounded-lg p-1 hover:bg-black/10 dark:hover:bg-white/10"
                      >
                        <Pencil className="h-3.5 w-3.5" />
                      </button>
                      <button
                        type="button"
                        onClick={() => void handleDeleteButton(btn.id)}
                        aria-label="删除按键"
                        className="rounded-lg p-1 text-rose-500 hover:bg-rose-500/15"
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
              ))}
            </div>
          </>
        )}
      </div>

      {/* Edit / Add Button Dialog */}
      <GlassDialog
        open={Boolean(editingBtn)}
        onOpenChange={(o) => {
          if (!o) {
            setEditingBtn(null);
            setRecordingKey(false);
          }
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
                    value={editingBtn.label}
                    onValueChange={(v) => setEditingBtn({ ...editingBtn, label: v })}
                    placeholder="如：打开 VS Code"
                  />
                </div>
                <div>
                  <div className="mb-1 text-[12px] text-[var(--text-muted)]">副标题</div>
                  <GlassInput
                    size="sm"
                    value={editingBtn.subtitle}
                    onValueChange={(v) => setEditingBtn({ ...editingBtn, subtitle: v })}
                    placeholder="如：Ctrl+Shift+P"
                  />
                </div>
              </div>

              <div className="grid grid-cols-2 gap-3">
                <div>
                  <div className="mb-1 text-[12px] text-[var(--text-muted)]">动作类型</div>
                  <select
                    value={editingBtn.actionType}
                    onChange={(e) =>
                      setEditingBtn({
                        ...editingBtn,
                        actionType: e.target.value as MacroActionType,
                      })
                    }
                    className="h-8 w-full rounded-xl border border-[var(--hairline)] bg-[var(--surface-card-solid)] px-2.5 text-[12px]"
                  >
                    {Object.entries(ACTION_LABELS).map(([k, label]) => (
                      <option key={k} value={k}>
                        {label}
                      </option>
                    ))}
                  </select>
                </div>
                <div>
                  <div className="mb-1 text-[12px] text-[var(--text-muted)]">色系</div>
                  <select
                    value={editingBtn.color}
                    onChange={(e) => setEditingBtn({ ...editingBtn, color: e.target.value })}
                    className="h-8 w-full rounded-xl border border-[var(--hairline)] bg-[var(--surface-card-solid)] px-2.5 text-[12px]"
                  >
                    <option value="neutral">柔和中性</option>
                    <option value="primary">主色高亮</option>
                    <option value="secondary">靛紫强调</option>
                    <option value="tertiary">薄荷清透</option>
                    <option value="danger">警示红</option>
                  </select>
                </div>
              </div>

              <div>
                <div className="mb-1 flex items-center justify-between text-[12px] text-[var(--text-muted)]">
                  <span>
                    {editingBtn.actionType === 'launch_app'
                      ? '软件路径 / 命令名'
                      : editingBtn.actionType === 'hotkey'
                        ? '快捷键组合（如 Ctrl+Shift+P）'
                        : editingBtn.actionType === 'inject_text'
                          ? '待输入文本 / Prompt'
                          : '目标命令或动作 ID'}
                  </span>
                  {editingBtn.actionType === 'hotkey' && (
                    <button
                      type="button"
                      onClick={() => setRecordingKey((r) => !r)}
                      className="text-[var(--accent)] hover:underline"
                    >
                      {recordingKey ? '请直接按下组合键...' : '录制快捷键'}
                    </button>
                  )}
                </div>
                <div className="flex items-center gap-2">
                  <input
                    value={editingBtn.target}
                    onChange={(e) => setEditingBtn({ ...editingBtn, target: e.target.value })}
                    onKeyDown={(e) => {
                      if (!recordingKey) return;
                      e.preventDefault();
                      const parts: string[] = [];
                      if (e.ctrlKey) parts.push('Ctrl');
                      if (e.altKey) parts.push('Alt');
                      if (e.shiftKey) parts.push('Shift');
                      if (e.metaKey) parts.push('Win');
                      const k = e.key.length === 1 ? e.key.toUpperCase() : e.key;
                      if (!['Control', 'Alt', 'Shift', 'Meta'].includes(e.key)) {
                        parts.push(k);
                        setEditingBtn({ ...editingBtn, target: parts.join('+') });
                        setRecordingKey(false);
                      }
                    }}
                    placeholder={recordingKey ? '按下目标组合键...' : '输入路径、快捷键或文本'}
                    className="h-9 min-w-0 flex-1 rounded-xl border border-[var(--hairline)] bg-[var(--surface-card-solid)] px-3 font-mono text-[12px]"
                  />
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
                <GlassDialogClose>取消</GlassDialogClose>
                <GlassButton
                  size="sm"
                  material="tinted"
                  onClick={() => void handleSaveButton()}
                  icon={<Save />}
                  iconPosition="start"
                  className="bg-[#007AFF] text-white"
                >
                  保存按键
                </GlassButton>
              </GlassDialogFooter>
            </div>
          )}
        </GlassDialogContent>
      </GlassDialog>

      {/* New Profile Dialog */}
      <GlassDialog open={profileModalOpen} onOpenChange={setProfileModalOpen}>
        <GlassDialogContent>
          <GlassDialogTitle>新建场景</GlassDialogTitle>
          <div className="space-y-3 py-1">
            <GlassInput
              size="sm"
              value={profileName}
              onValueChange={setProfileName}
              placeholder="场景名称（如：会议记录）"
            />
            <GlassInput
              size="sm"
              value={profileProcs}
              onValueChange={setProfileProcs}
              placeholder="自动匹配进程（可选，逗号分隔）"
            />
          </div>
          <GlassDialogFooter>
            <GlassDialogClose>取消</GlassDialogClose>
            <GlassButton
              size="sm"
              material="tinted"
              onClick={() => void handleCreateProfile()}
              className="bg-[#007AFF] text-white"
            >
              创建
            </GlassButton>
          </GlassDialogFooter>
        </GlassDialogContent>
      </GlassDialog>
    </div>
  );
}
