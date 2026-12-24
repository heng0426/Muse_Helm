import { useState } from 'react';
import { Pencil, Plus, Trash2 } from 'lucide-react';
import { GlassButton } from '@/components/liquid-glass/glass-button';
import { GlassInput } from '@/components/liquid-glass/glass-input';
import { Switch } from '@/components/liquid-glass/controls/Switch';
import { GlassSelect, type GlassSelectOption } from '@/components/GlassSelect';
import { ProcessMatcherBar } from '@/components/ProcessMatcherBar';
import {
  BUTTON_COLOR_OPTIONS,
  ButtonEditorDialog,
} from '@/components/MacrosView';
import {
  createInlineDefaultButton,
  CURSOR_KEY_OPTIONS,
  getMinSize,
  PAGE_ICON_OPTIONS,
  resolveWidgetPlacement,
  WIDGET_META_MAP,
} from '@/layout/grid';
import type {
  CanvasOrientation,
  CustomButton,
  MacroGroup,
  PageCanvas,
  WidgetInstance,
  WorkspacePage,
} from '@/types';

interface WidgetInspectorProps {
  page: WorkspacePage;
  pages: WorkspacePage[];
  orientation: CanvasOrientation;
  selectedWidget: WidgetInstance | null;
  macroGroups: MacroGroup[];
  onUpdatePage: (patch: Partial<WorkspacePage>) => void;
  onUpdateWidget: (widgetId: string, updater: (w: WidgetInstance) => WidgetInstance) => void;
  onUpdateCanvas: (nextWidgets: WidgetInstance[]) => void;
  onDeleteWidget: (widgetId: string) => void;
  onOpenAddWidget: () => void;
  onJumpEditMacroGroup: (groupId: string) => void;
}

export function WidgetInspector({
  page,
  pages,
  orientation,
  selectedWidget,
  macroGroups,
  onUpdatePage,
  onUpdateWidget,
  onUpdateCanvas,
  onDeleteWidget,
  onOpenAddWidget,
  onJumpEditMacroGroup,
}: WidgetInspectorProps) {
  const [editingInlineBtn, setEditingInlineBtn] = useState<CustomButton | null>(null);
  const canvas: PageCanvas = orientation === 'landscape' ? page.landscape : page.portrait;

  if (!selectedWidget) {
    return (
      <div className="scroll-stable flex min-h-0 w-[268px] shrink-0 flex-col gap-3 overflow-x-hidden overflow-y-auto rounded-2xl border border-[var(--hairline)] bg-[var(--surface-card)] p-3.5">
        <div className="flex items-center justify-between border-b border-[var(--hairline)] pb-2.5">
          <span className="text-[13px] font-semibold">页面属性</span>
          <GlassButton
            size="sm"
            material="tinted"
            onClick={onOpenAddWidget}
            icon={<Plus />}
            iconPosition="start"
            className="bg-[#007AFF] text-white dark:bg-[#0A84FF]"
          >
            添加组件
          </GlassButton>
        </div>

        <div className="space-y-3">
          <div>
            <div className="mb-1 text-[11.5px] text-[var(--text-muted)]">页面名称</div>
            <GlassInput
              size="sm"
              clearable={false}
              value={page.name}
              onValueChange={(name) => onUpdatePage({ name })}
              className="w-full"
            />
          </div>

          <div>
            <div className="mb-1 text-[11.5px] text-[var(--text-muted)]">页面图标</div>
            <GlassSelect
              aria-label="页面图标"
              value={page.icon}
              onValueChange={(icon) => onUpdatePage({ icon })}
              options={PAGE_ICON_OPTIONS}
            />
          </div>

          <div>
            <div className="mb-1 text-[11.5px] text-[var(--text-muted)]">
              前台软件自动切到此页
            </div>
            <ProcessMatcherBar
              compact
              processes={page.matchProcesses}
              onChange={(matchProcesses) => onUpdatePage({ matchProcesses })}
            />
          </div>

          <div className="space-y-2.5 border-t border-[var(--hairline)] pt-2.5">
            <Switch
              size="sm"
              color="#007AFF"
              checked={page.lockAutoLeave}
              onChange={(lockAutoLeave) => onUpdatePage({ lockAutoLeave })}
              label="防自动切走（专心页锁）"
            />
            <Switch
              size="sm"
              color="#007AFF"
              checked={page.immersive}
              onChange={(immersive) => onUpdatePage({ immersive })}
              label="沉浸大屏（折叠顶/底栏）"
            />
          </div>
        </div>
      </div>
    );
  }

  const meta = WIDGET_META_MAP[selectedWidget.type];
  const [minW, minH] = getMinSize(selectedWidget.type, orientation);
  const cfg = selectedWidget.config || {};

  const updateRect = (patch: Partial<{ x: number; y: number; w: number; h: number }>) => {
    const nextRect = {
      x: Math.max(0, Math.min(canvas.cols - minW, patch.x ?? selectedWidget.x)),
      y: Math.max(0, Math.min(canvas.rows - minH, patch.y ?? selectedWidget.y)),
      w: Math.max(minW, Math.min(canvas.cols, patch.w ?? selectedWidget.w)),
      h: Math.max(minH, Math.min(canvas.rows, patch.h ?? selectedWidget.h)),
    };
    if (nextRect.x + nextRect.w > canvas.cols) {
      nextRect.x = Math.max(0, canvas.cols - nextRect.w);
    }
    if (nextRect.y + nextRect.h > canvas.rows) {
      nextRect.y = Math.max(0, canvas.rows - nextRect.h);
    }
    const resolved = resolveWidgetPlacement(canvas, selectedWidget.id, nextRect);
    if (resolved) {
      onUpdateCanvas(resolved);
    }
  };

  const patchConfig = (patch: Record<string, unknown>) => {
    onUpdateWidget(selectedWidget.id, (w) => ({
      ...w,
      config: { ...(w.config || {}), ...patch },
    }));
  };

  const groupOptions: GlassSelectOption<string>[] = macroGroups.map((g) => ({
    value: g.id,
    label: `${g.name} (${g.buttons.length})`,
  }));

  const pageOptions: GlassSelectOption<string>[] = pages.map((p) => ({
    value: p.id,
    label: p.name,
  }));

  const selectedRefGroup =
    macroGroups.find((g) => g.id === cfg.groupId) || macroGroups[0];
  const buttonOptions: GlassSelectOption<string>[] = (selectedRefGroup?.buttons || []).map(
    (b) => ({ value: b.id, label: b.label }),
  );

  return (
    <div className="scroll-stable flex min-h-0 w-[268px] shrink-0 flex-col gap-3 overflow-x-hidden overflow-y-auto rounded-2xl border border-[var(--hairline)] bg-[var(--surface-card)] p-3.5">
      <div className="flex items-center justify-between border-b border-[var(--hairline)] pb-2.5">
        <div className="min-w-0">
          <div className="truncate text-[13px] font-semibold">{meta.label}</div>
          <div className="text-[10.5px] font-mono text-[var(--text-muted)]">
            ({selectedWidget.x},{selectedWidget.y}) · {selectedWidget.w}×{selectedWidget.h}
          </div>
        </div>
        <button
          type="button"
          onClick={() => onDeleteWidget(selectedWidget.id)}
          aria-label="删除组件"
          className="cursor-pointer rounded-lg p-1.5 text-rose-500 hover:bg-rose-500/12"
        >
          <Trash2 className="h-4 w-4" />
        </button>
      </div>

      {/* Geometry Controls */}
      <div className="space-y-2">
        <div className="grid grid-cols-2 gap-2">
          {(
            [
              ['x', '列 X', 0, canvas.cols - selectedWidget.w],
              ['y', '行 Y', 0, canvas.rows - selectedWidget.h],
              ['w', '宽 W', minW, canvas.cols],
              ['h', '高 H', minH, canvas.rows],
            ] as const
          ).map(([key, label, min, max]) => (
            <div key={key} className="rounded-xl border border-[var(--hairline)] px-2 py-1.5">
              <div className="text-[10px] text-[var(--text-muted)]">{label}</div>
              <div className="mt-1 flex items-center justify-between gap-1">
                <button
                  type="button"
                  disabled={selectedWidget[key] <= min}
                  onClick={() => updateRect({ [key]: selectedWidget[key] - 1 })}
                  className="h-5 w-5 cursor-pointer rounded-md bg-black/5 text-[12px] font-bold disabled:opacity-30 dark:bg-white/10"
                >
                  -
                </button>
                <span className="font-mono text-[12px] font-semibold tabular-nums">
                  {selectedWidget[key]}
                </span>
                <button
                  type="button"
                  disabled={selectedWidget[key] >= max}
                  onClick={() => updateRect({ [key]: selectedWidget[key] + 1 })}
                  className="h-5 w-5 cursor-pointer rounded-md bg-black/5 text-[12px] font-bold disabled:opacity-30 dark:bg-white/10"
                >
                  +
                </button>
              </div>
            </div>
          ))}
        </div>

        {/* Quick Size Presets */}
        <div className="flex flex-wrap gap-1.5">
          {[
            { label: '最小', w: minW, h: minH },
            { label: '满宽', w: canvas.cols, h: selectedWidget.h },
            { label: '满高', w: selectedWidget.w, h: canvas.rows },
            { label: '整屏', w: canvas.cols, h: canvas.rows },
          ].map((preset) => {
            const candidate = {
              x: preset.w === canvas.cols ? 0 : selectedWidget.x,
              y: preset.h === canvas.rows ? 0 : selectedWidget.y,
              w: preset.w,
              h: preset.h,
            };
            const enabled = Boolean(resolveWidgetPlacement(canvas, selectedWidget.id, candidate));
            return (
              <button
                key={preset.label}
                type="button"
                disabled={!enabled}
                onClick={() => updateRect(candidate)}
                className="cursor-pointer rounded-lg border border-[var(--hairline)] px-2 py-1 text-[11px] font-medium hover:bg-black/5 disabled:cursor-not-allowed disabled:opacity-35 dark:hover:bg-white/8"
              >
                {preset.label}
              </button>
            );
          })}
        </div>
      </div>

      {/* Widget-Specific Config */}
      <div className="space-y-3 border-t border-[var(--hairline)] pt-3">
        {selectedWidget.type === 'macro_grid' && (
          <>
            <div>
              <div className="mb-1 text-[11.5px] text-[var(--text-muted)]">绑定共享按键组</div>
              <GlassSelect
                aria-label="绑定按键组"
                value={String(cfg.groupId || macroGroups[0]?.id || '')}
                onValueChange={(groupId) => patchConfig({ groupId })}
                options={groupOptions}
              />
            </div>
            <div>
              <div className="mb-1 text-[11.5px] text-[var(--text-muted)]">列数</div>
              <GlassSelect
                aria-label="列数"
                value={String(cfg.columns ?? 'auto')}
                onValueChange={(v) => patchConfig({ columns: v === 'auto' ? 'auto' : Number(v) })}
                options={[
                  { value: 'auto', label: '自适应列数' },
                  { value: '1', label: '1 列' },
                  { value: '2', label: '2 列' },
                  { value: '3', label: '3 列' },
                  { value: '4', label: '4 列' },
                ]}
              />
            </div>
            <Switch
              size="sm"
              color="#007AFF"
              checked={Boolean(cfg.showHeader)}
              onChange={(showHeader) => patchConfig({ showHeader })}
              label="显示按键组标题栏"
            />
            <GlassButton
              size="sm"
              onClick={() =>
                onJumpEditMacroGroup(String(cfg.groupId || macroGroups[0]?.id || ''))
              }
              icon={<Pencil />}
              iconPosition="start"
              className="w-full"
            >
              编辑该按键组内容
            </GlassButton>
          </>
        )}

        {selectedWidget.type === 'single_macro' && (
          <>
            <div>
              <div className="mb-1 text-[11.5px] text-[var(--text-muted)]">按键来源</div>
              <GlassSelect
                aria-label="按键来源"
                value={String(cfg.source || 'ref')}
                onValueChange={(source) => {
                  if (source === 'inline') {
                    patchConfig({
                      source: 'inline',
                      button:
                        cfg.button && typeof cfg.button === 'object'
                          ? cfg.button
                          : createInlineDefaultButton(),
                    });
                  } else {
                    patchConfig({
                      source: 'ref',
                      groupId: selectedRefGroup?.id || 'vibe-coding',
                      buttonId: selectedRefGroup?.buttons[0]?.id || '',
                    });
                  }
                }}
                options={[
                  { value: 'ref', label: '引用共享按键组中的按键' },
                  { value: 'inline', label: '独立自定义动作（仅此格）' },
                ]}
              />
            </div>

            {cfg.source === 'inline' ? (
              <GlassButton
                size="sm"
                material="tinted"
                onClick={() =>
                  setEditingInlineBtn(
                    (cfg.button as CustomButton) || createInlineDefaultButton(),
                  )
                }
                icon={<Pencil />}
                iconPosition="start"
                className="w-full bg-[#007AFF] text-white dark:bg-[#0A84FF]"
              >
                配置独立按键动作
              </GlassButton>
            ) : (
              <>
                <div>
                  <div className="mb-1 text-[11.5px] text-[var(--text-muted)]">所属按键组</div>
                  <GlassSelect
                    aria-label="所属按键组"
                    value={String(cfg.groupId || selectedRefGroup?.id || '')}
                    onValueChange={(groupId) => {
                      const nextGroup = macroGroups.find((g) => g.id === groupId);
                      patchConfig({
                        groupId,
                        buttonId: nextGroup?.buttons[0]?.id || '',
                      });
                    }}
                    options={groupOptions}
                  />
                </div>
                {buttonOptions.length > 0 && (
                  <div>
                    <div className="mb-1 text-[11.5px] text-[var(--text-muted)]">目标按键</div>
                    <GlassSelect
                      aria-label="目标按键"
                      value={String(cfg.buttonId || buttonOptions[0]?.value || '')}
                      onValueChange={(buttonId) => patchConfig({ buttonId })}
                      options={buttonOptions}
                    />
                  </div>
                )}
              </>
            )}
          </>
        )}

        {selectedWidget.type === 'voice_pad' && (
          <>
            <Switch
              size="sm"
              color="#007AFF"
              checked={Boolean(cfg.showHistory)}
              onChange={(showHistory) => patchConfig({ showHistory })}
              label="强制展示最近识别历史"
            />
            <Switch
              size="sm"
              color="#007AFF"
              checked={cfg.showControls !== false}
              onChange={(showControls) => patchConfig({ showControls })}
              label="显示回车 / 草稿 / 输入法开关"
            />
          </>
        )}

        {selectedWidget.type === 'trackpad' && (
          <>
            <div>
              <div className="mb-1 text-[11.5px] text-[var(--text-muted)]">默认模式</div>
              <GlassSelect
                aria-label="触控板默认模式"
                value={String(cfg.defaultMode || 'cursor')}
                onValueChange={(defaultMode) => patchConfig({ defaultMode })}
                options={[
                  { value: 'cursor', label: '文字光标模式' },
                  { value: 'mouse', label: '顺滑鼠标模式' },
                ]}
              />
            </div>
            <Switch
              size="sm"
              color="#007AFF"
              checked={cfg.showBottomKeys !== false}
              onChange={(showBottomKeys) => patchConfig({ showBottomKeys })}
              label="显示底部实体左/右键条"
            />
          </>
        )}

        {selectedWidget.type === 'cursor_bar' && (
          <div>
            <div className="mb-1.5 text-[11.5px] text-[var(--text-muted)]">启用的编辑键</div>
            <div className="flex flex-wrap gap-1.5">
              {CURSOR_KEY_OPTIONS.map((opt) => {
                const current = Array.isArray(cfg.keys)
                  ? (cfg.keys as string[])
                  : ['backspace', 'delete_word', 'enter', 'undo', 'select_all'];
                const active = current.includes(opt.id);
                return (
                  <button
                    key={opt.id}
                    type="button"
                    onClick={() => {
                      const next = active
                        ? current.length > 1
                          ? current.filter((k) => k !== opt.id)
                          : current
                        : [...current, opt.id];
                      patchConfig({ keys: next });
                    }}
                    className={`cursor-pointer rounded-lg px-2 py-1 text-[11px] font-semibold transition ${
                      active
                        ? 'bg-[#007AFF] text-white'
                        : 'border border-[var(--hairline)] hover:bg-black/5 dark:hover:bg-white/8'
                    }`}
                  >
                    {opt.label}
                  </button>
                );
              })}
            </div>
          </div>
        )}

        {selectedWidget.type === 'media_player' && (
          <Switch
            size="sm"
            color="#007AFF"
            checked={cfg.showSourcePills !== false}
            onChange={(showSourcePills) => patchConfig({ showSourcePills })}
            label="显示多源媒体切换胶囊"
          />
        )}

        {selectedWidget.type === 'master_volume' && (
          <div>
            <div className="mb-1 text-[11.5px] text-[var(--text-muted)]">推子方向</div>
            <GlassSelect
              aria-label="推子方向"
              value={String(cfg.orientation || 'auto')}
              onValueChange={(o) => patchConfig({ orientation: o })}
              options={[
                { value: 'auto', label: '随格子宽高自动切换' },
                { value: 'horizontal', label: '固定横向胶囊' },
                { value: 'vertical', label: '固定竖向调音台推子' },
              ]}
            />
          </div>
        )}

        {selectedWidget.type === 'system_hud' && (
          <>
            <Switch
              size="sm"
              color="#007AFF"
              checked={cfg.showCpuRam !== false}
              onChange={(showCpuRam) => patchConfig({ showCpuRam })}
              label="显示 CPU / 内存占用"
            />
            <Switch
              size="sm"
              color="#007AFF"
              checked={cfg.showRtt !== false}
              onChange={(showRtt) => patchConfig({ showRtt })}
              label="显示 RTT 网络延迟"
            />
          </>
        )}

        {selectedWidget.type === 'page_jump' && (
          <>
            <div>
              <div className="mb-1 text-[11.5px] text-[var(--text-muted)]">跳转目标页面</div>
              <GlassSelect
                aria-label="跳转目标页面"
                value={String(cfg.targetPageId || pages[0]?.id || '')}
                onValueChange={(targetPageId) => patchConfig({ targetPageId })}
                options={pageOptions}
              />
            </div>
            <div>
              <div className="mb-1 text-[11.5px] text-[var(--text-muted)]">自定义按钮文字</div>
              <GlassInput
                size="sm"
                clearable={false}
                value={String(cfg.label || '')}
                onValueChange={(label) => patchConfig({ label })}
                placeholder="留空则显示目标页名"
                className="w-full"
              />
            </div>
            <div>
              <div className="mb-1 text-[11.5px] text-[var(--text-muted)]">按钮色系</div>
              <GlassSelect
                aria-label="按钮色系"
                value={String(cfg.color || 'secondary')}
                onValueChange={(color) => patchConfig({ color })}
                options={BUTTON_COLOR_OPTIONS}
              />
            </div>
          </>
        )}
      </div>

      <ButtonEditorDialog
        button={editingInlineBtn}
        title="配置独立按键动作"
        onClose={() => setEditingInlineBtn(null)}
        onSave={(saved) => {
          patchConfig({ source: 'inline', button: saved });
          setEditingInlineBtn(null);
        }}
      />
    </div>
  );
}
