import { useState } from 'react';
import { Pencil, Plus, Trash2 } from 'lucide-react';
import {
  Button,
  Card,
  Input,
  Label,
  Separator,
  Surface,
  Switch,
  TextField,
  Tooltip,
} from '@heroui/react';
import { HeroSelect, type HeroSelectOption } from './HeroSelect';
import { HeroProcessMatcherBar } from './HeroProcessMatcherBar';
import { HERO_BUTTON_COLOR_OPTIONS, HeroButtonEditorDialog } from './HeroMacrosView';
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

interface HeroWidgetInspectorProps {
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

export function HeroWidgetInspector({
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
}: HeroWidgetInspectorProps) {
  const [editingInlineBtn, setEditingInlineBtn] = useState<CustomButton | null>(null);
  const canvas: PageCanvas = orientation === 'landscape' ? page.landscape : page.portrait;

  if (!selectedWidget) {
    return (
      <Card className="scroll-stable flex min-h-0 w-[272px] shrink-0 flex-col gap-3.5 overflow-x-hidden overflow-y-auto p-3.5">
        <div className="flex items-center justify-between gap-2">
          <span className="text-[13.5px] font-semibold text-foreground">页面属性</span>
          <Button
            size="sm"
            variant="primary"
            onPress={onOpenAddWidget}
            className="h-7.5 px-2.5 text-xs [&_svg]:size-3.5"
          >
            <Plus />
            添加组件
          </Button>
        </div>

        <Separator />

        <div className="space-y-3.5">
          <TextField
            fullWidth
            variant="secondary"
            value={page.name}
            onChange={(name) => onUpdatePage({ name })}
          >
            <Label className="text-xs text-muted">页面名称</Label>
            <Input variant="secondary" className="h-8.5 text-[12.5px]" />
          </TextField>

          <div className="space-y-1.5">
            <Label className="block text-xs text-muted">页面图标</Label>
            <HeroSelect
              aria-label="页面图标"
              value={page.icon}
              onValueChange={(icon) => onUpdatePage({ icon })}
              options={PAGE_ICON_OPTIONS}
            />
          </div>

          <div className="space-y-1.5">
            <Label className="block text-xs text-muted">前台软件自动切到此页</Label>
            <HeroProcessMatcherBar
              compact
              processes={page.matchProcesses}
              onChange={(matchProcesses) => onUpdatePage({ matchProcesses })}
            />
          </div>

          <Separator />

          <div className="space-y-3">
            <Switch
              size="sm"
              isSelected={page.lockAutoLeave}
              onChange={(lockAutoLeave) => onUpdatePage({ lockAutoLeave })}
            >
              <Switch.Content className="gap-2.5 text-[12.5px]">
                <Switch.Control>
                  <Switch.Thumb />
                </Switch.Control>
                防自动切走（专心页锁）
              </Switch.Content>
            </Switch>

            <Switch
              size="sm"
              isSelected={page.immersive}
              onChange={(immersive) => onUpdatePage({ immersive })}
            >
              <Switch.Content className="gap-2.5 text-[12.5px]">
                <Switch.Control>
                  <Switch.Thumb />
                </Switch.Control>
                沉浸大屏（折叠顶/底栏）
              </Switch.Content>
            </Switch>
          </div>
        </div>
      </Card>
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
    if (resolved) onUpdateCanvas(resolved);
  };

  const patchConfig = (patch: Record<string, unknown>) => {
    onUpdateWidget(selectedWidget.id, (w) => ({
      ...w,
      config: { ...(w.config || {}), ...patch },
    }));
  };

  const groupOptions: HeroSelectOption<string>[] = macroGroups.map((g) => ({
    value: g.id,
    label: `${g.name} (${g.buttons.length})`,
  }));

  const pageOptions: HeroSelectOption<string>[] = pages.map((p) => ({
    value: p.id,
    label: p.name,
  }));

  const selectedRefGroup =
    macroGroups.find((g) => g.id === cfg.groupId) || macroGroups[0];
  const buttonOptions: HeroSelectOption<string>[] = (selectedRefGroup?.buttons || []).map(
    (b) => ({ value: b.id, label: b.label }),
  );

  return (
    <Card className="scroll-stable flex min-h-0 w-[272px] shrink-0 flex-col gap-3.5 overflow-x-hidden overflow-y-auto p-3.5">
      <div className="flex items-center justify-between gap-2">
        <div className="min-w-0">
          <div className="truncate text-[13.5px] font-semibold text-foreground">
            {meta.label}
          </div>
          <div className="font-mono text-[11px] text-muted tabular-nums">
            ({selectedWidget.x},{selectedWidget.y}) · {selectedWidget.w}×{selectedWidget.h}
          </div>
        </div>
        <Tooltip>
          <Button
            isIconOnly
            size="sm"
            variant="danger-soft"
            aria-label="删除组件"
            onPress={() => onDeleteWidget(selectedWidget.id)}
            className="size-7.5 min-w-7.5 [&_svg]:size-3.5"
          >
            <Trash2 />
          </Button>
          <Tooltip.Content>删除组件</Tooltip.Content>
        </Tooltip>
      </div>

      <Separator />

      {/* Geometry Controls */}
      <div className="space-y-2.5">
        <div className="grid grid-cols-2 gap-2">
          {(
            [
              ['x', '列 X', 0, canvas.cols - selectedWidget.w],
              ['y', '行 Y', 0, canvas.rows - selectedWidget.h],
              ['w', '宽 W', minW, canvas.cols],
              ['h', '高 H', minH, canvas.rows],
            ] as const
          ).map(([key, label, min, max]) => (
            <Surface key={key} variant="secondary" className="rounded-xl px-2.5 py-2">
              <div className="text-[10.5px] text-muted">{label}</div>
              <div className="mt-1 flex items-center justify-between gap-1">
                <button
                  type="button"
                  disabled={selectedWidget[key] <= min}
                  onClick={() => updateRect({ [key]: selectedWidget[key] - 1 })}
                  className="flex size-5.5 cursor-pointer items-center justify-center rounded-md bg-surface text-xs font-bold text-foreground transition-colors hover:bg-default disabled:cursor-not-allowed disabled:opacity-30"
                >
                  -
                </button>
                <span className="font-mono text-xs font-semibold text-foreground tabular-nums">
                  {selectedWidget[key]}
                </span>
                <button
                  type="button"
                  disabled={selectedWidget[key] >= max}
                  onClick={() => updateRect({ [key]: selectedWidget[key] + 1 })}
                  className="flex size-5.5 cursor-pointer items-center justify-center rounded-md bg-surface text-xs font-bold text-foreground transition-colors hover:bg-default disabled:cursor-not-allowed disabled:opacity-30"
                >
                  +
                </button>
              </div>
            </Surface>
          ))}
        </div>

        {/* Quick Size Presets */}
        <div className="grid grid-cols-4 gap-1.5">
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
              <Button
                key={preset.label}
                size="sm"
                variant="secondary"
                isDisabled={!enabled}
                onPress={() => updateRect(candidate)}
                className="h-7 min-w-0 px-1.5 text-[11px]"
              >
                {preset.label}
              </Button>
            );
          })}
        </div>
      </div>

      <Separator />

      {/* Widget-Specific Config */}
      <div className="space-y-3.5">
        {selectedWidget.type === 'macro_grid' && (
          <>
            <div className="space-y-1.5">
              <Label className="block text-xs text-muted">绑定共享按键组</Label>
              <HeroSelect
                aria-label="绑定按键组"
                value={String(cfg.groupId || macroGroups[0]?.id || '')}
                onValueChange={(groupId) => patchConfig({ groupId })}
                options={groupOptions}
              />
            </div>
            <div className="space-y-1.5">
              <Label className="block text-xs text-muted">列数</Label>
              <HeroSelect
                aria-label="列数"
                value={String(cfg.columns ?? 'auto')}
                onValueChange={(v) =>
                  patchConfig({ columns: v === 'auto' ? 'auto' : Number(v) })
                }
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
              isSelected={Boolean(cfg.showHeader)}
              onChange={(showHeader) => patchConfig({ showHeader })}
            >
              <Switch.Content className="gap-2.5 text-[12.5px]">
                <Switch.Control>
                  <Switch.Thumb />
                </Switch.Control>
                显示按键组标题栏
              </Switch.Content>
            </Switch>
            <Button
              size="sm"
              variant="secondary"
              fullWidth
              onPress={() =>
                onJumpEditMacroGroup(String(cfg.groupId || macroGroups[0]?.id || ''))
              }
              className="[&_svg]:size-3.5"
            >
              <Pencil />
              编辑该按键组内容
            </Button>
          </>
        )}

        {selectedWidget.type === 'single_macro' && (
          <>
            <div className="space-y-1.5">
              <Label className="block text-xs text-muted">按键来源</Label>
              <HeroSelect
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
              <Button
                size="sm"
                variant="primary"
                fullWidth
                onPress={() =>
                  setEditingInlineBtn(
                    (cfg.button as CustomButton) || createInlineDefaultButton(),
                  )
                }
                className="[&_svg]:size-3.5"
              >
                <Pencil />
                配置独立按键动作
              </Button>
            ) : (
              <>
                <div className="space-y-1.5">
                  <Label className="block text-xs text-muted">所属按键组</Label>
                  <HeroSelect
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
                  <div className="space-y-1.5">
                    <Label className="block text-xs text-muted">目标按键</Label>
                    <HeroSelect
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
          <div className="space-y-3">
            <Switch
              size="sm"
              isSelected={Boolean(cfg.showHistory)}
              onChange={(showHistory) => patchConfig({ showHistory })}
            >
              <Switch.Content className="gap-2.5 text-[12.5px]">
                <Switch.Control>
                  <Switch.Thumb />
                </Switch.Control>
                强制展示最近识别历史
              </Switch.Content>
            </Switch>
            <Switch
              size="sm"
              isSelected={cfg.showControls !== false}
              onChange={(showControls) => patchConfig({ showControls })}
            >
              <Switch.Content className="gap-2.5 text-[12.5px]">
                <Switch.Control>
                  <Switch.Thumb />
                </Switch.Control>
                显示回车 / 草稿 / 输入法开关
              </Switch.Content>
            </Switch>
          </div>
        )}

        {selectedWidget.type === 'trackpad' && (
          <>
            <div className="space-y-1.5">
              <Label className="block text-xs text-muted">默认模式</Label>
              <HeroSelect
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
              isSelected={cfg.showBottomKeys !== false}
              onChange={(showBottomKeys) => patchConfig({ showBottomKeys })}
            >
              <Switch.Content className="gap-2.5 text-[12.5px]">
                <Switch.Control>
                  <Switch.Thumb />
                </Switch.Control>
                显示底部实体左/右键条
              </Switch.Content>
            </Switch>
          </>
        )}

        {selectedWidget.type === 'cursor_bar' && (
          <div className="space-y-2">
            <Label className="block text-xs text-muted">启用的编辑键</Label>
            <div className="flex flex-wrap gap-1.5">
              {CURSOR_KEY_OPTIONS.map((opt) => {
                const current = Array.isArray(cfg.keys)
                  ? (cfg.keys as string[])
                  : ['backspace', 'delete_word', 'enter', 'undo', 'select_all'];
                const active = current.includes(opt.id);
                return (
                  <Button
                    key={opt.id}
                    size="sm"
                    variant={active ? 'primary' : 'secondary'}
                    onPress={() => {
                      const next = active
                        ? current.length > 1
                          ? current.filter((k) => k !== opt.id)
                          : current
                        : [...current, opt.id];
                      patchConfig({ keys: next });
                    }}
                    className="h-7 px-2.5 text-[11px]"
                  >
                    {opt.label}
                  </Button>
                );
              })}
            </div>
          </div>
        )}

        {selectedWidget.type === 'media_player' && (
          <Switch
            size="sm"
            isSelected={cfg.showSourcePills !== false}
            onChange={(showSourcePills) => patchConfig({ showSourcePills })}
          >
            <Switch.Content className="gap-2.5 text-[12.5px]">
              <Switch.Control>
                <Switch.Thumb />
              </Switch.Control>
              显示多源媒体切换胶囊
            </Switch.Content>
          </Switch>
        )}

        {selectedWidget.type === 'master_volume' && (
          <div className="space-y-1.5">
            <Label className="block text-xs text-muted">推子方向</Label>
            <HeroSelect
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
          <div className="space-y-3">
            <Switch
              size="sm"
              isSelected={cfg.showCpuRam !== false}
              onChange={(showCpuRam) => patchConfig({ showCpuRam })}
            >
              <Switch.Content className="gap-2.5 text-[12.5px]">
                <Switch.Control>
                  <Switch.Thumb />
                </Switch.Control>
                显示 CPU / 内存占用
              </Switch.Content>
            </Switch>
            <Switch
              size="sm"
              isSelected={cfg.showRtt !== false}
              onChange={(showRtt) => patchConfig({ showRtt })}
            >
              <Switch.Content className="gap-2.5 text-[12.5px]">
                <Switch.Control>
                  <Switch.Thumb />
                </Switch.Control>
                显示 RTT 网络延迟
              </Switch.Content>
            </Switch>
          </div>
        )}

        {selectedWidget.type === 'page_jump' && (
          <>
            <div className="space-y-1.5">
              <Label className="block text-xs text-muted">跳转目标页面</Label>
              <HeroSelect
                aria-label="跳转目标页面"
                value={String(cfg.targetPageId || pages[0]?.id || '')}
                onValueChange={(targetPageId) => patchConfig({ targetPageId })}
                options={pageOptions}
              />
            </div>
            <TextField
              fullWidth
              variant="secondary"
              value={String(cfg.label || '')}
              onChange={(label) => patchConfig({ label })}
            >
              <Label className="text-xs text-muted">自定义按钮文字</Label>
              <Input variant="secondary" placeholder="留空则显示目标页名" className="h-8.5 text-[12.5px]" />
            </TextField>
            <div className="space-y-1.5">
              <Label className="block text-xs text-muted">按钮色系</Label>
              <HeroSelect
                aria-label="按钮色系"
                value={String(cfg.color || 'secondary')}
                onValueChange={(color) => patchConfig({ color })}
                options={HERO_BUTTON_COLOR_OPTIONS}
              />
            </div>
          </>
        )}
      </div>

      <HeroButtonEditorDialog
        button={editingInlineBtn}
        title="配置独立按键动作"
        onClose={() => setEditingInlineBtn(null)}
        onSave={(saved) => {
          patchConfig({ source: 'inline', button: saved });
          setEditingInlineBtn(null);
        }}
      />
    </Card>
  );
}
