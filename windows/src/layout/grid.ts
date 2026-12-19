import {
  LANDSCAPE_COLS,
  LANDSCAPE_ROWS,
  PORTRAIT_COLS,
  PORTRAIT_ROWS,
  type CanvasOrientation,
  type CustomButton,
  type PageCanvas,
  type WidgetInstance,
  type WidgetType,
  type WorkspacePage,
} from '@/types';

export interface WidgetMeta {
  type: WidgetType;
  label: string;
  description: string;
  category: '操控' | '语音' | '影音' | '系统';
  minPortrait: [number, number];
  defaultPortrait: [number, number];
  minLandscape: [number, number];
  defaultLandscape: [number, number];
  createDefaultConfig: (ctx?: {
    firstGroupId?: string;
    firstButtonId?: string;
    firstPageId?: string;
  }) => Record<string, unknown>;
}

export const WIDGET_CATALOG: WidgetMeta[] = [
  {
    type: 'macro_grid',
    label: '按键组面板',
    description: '绑定共享按键组，展示 3D 触感键帽网格',
    category: '操控',
    minPortrait: [2, 2],
    defaultPortrait: [4, 4],
    minLandscape: [3, 2],
    defaultLandscape: [5, 6],
    createDefaultConfig: (ctx) => ({
      groupId: ctx?.firstGroupId || 'vibe-coding',
      columns: 'auto',
      showHeader: false,
    }),
  },
  {
    type: 'single_macro',
    label: '单个独立按键',
    description: '将高频动作独立摆放至画布任意位置',
    category: '操控',
    minPortrait: [1, 1],
    defaultPortrait: [2, 1],
    minLandscape: [2, 1],
    defaultLandscape: [2, 2],
    createDefaultConfig: (ctx) => ({
      source: 'ref',
      groupId: ctx?.firstGroupId || 'vibe-coding',
      buttonId: ctx?.firstButtonId || 'vc-continue',
    }),
  },
  {
    type: 'voice_pad',
    label: '语音舱',
    description: '按住说话 / 锁录 / 输入法，大尺寸自动展开识别历史',
    category: '语音',
    minPortrait: [2, 1],
    defaultPortrait: [4, 2],
    minLandscape: [3, 2],
    defaultLandscape: [3, 6],
    createDefaultConfig: () => ({
      showHistory: false,
      showControls: true,
    }),
  },
  {
    type: 'trackpad',
    label: '磁力触控板',
    description: '120Hz 零死区光标/鼠标双模点阵触控面',
    category: '操控',
    minPortrait: [2, 3],
    defaultPortrait: [4, 5],
    minLandscape: [3, 3],
    defaultLandscape: [4, 6],
    createDefaultConfig: () => ({
      defaultMode: 'cursor',
      showBottomKeys: true,
    }),
  },
  {
    type: 'cursor_bar',
    label: '光标编辑键条',
    description: '独立退格、删词、回车、撤销、全选等高频键位',
    category: '操控',
    minPortrait: [2, 1],
    defaultPortrait: [4, 1],
    minLandscape: [3, 1],
    defaultLandscape: [4, 1],
    createDefaultConfig: () => ({
      keys: ['backspace', 'delete_word', 'enter', 'undo', 'select_all'],
    }),
  },
  {
    type: 'media_player',
    label: '媒体播控',
    description: '多源切换与进度/播停控制，1行呈迷你条、大格呈全屏卡',
    category: '影音',
    minPortrait: [2, 1],
    defaultPortrait: [4, 4],
    minLandscape: [4, 1],
    defaultLandscape: [6, 4],
    createDefaultConfig: () => ({
      showSourcePills: true,
    }),
  },
  {
    type: 'master_volume',
    label: '主音量推子',
    description: '横向呈胶囊条，竖长自动切换调音台竖向大推子',
    category: '影音',
    minPortrait: [2, 1],
    defaultPortrait: [4, 1],
    minLandscape: [2, 2],
    defaultLandscape: [2, 6],
    createDefaultConfig: () => ({
      orientation: 'auto',
    }),
  },
  {
    type: 'app_mixer',
    label: '应用混音台',
    description: 'WASAPI 分应用独立音量调节与一键静音',
    category: '影音',
    minPortrait: [2, 2],
    defaultPortrait: [4, 3],
    minLandscape: [3, 2],
    defaultLandscape: [4, 6],
    createDefaultConfig: () => ({
      maxVisible: 8,
    }),
  },
  {
    type: 'window_switcher',
    label: '快捷窗口列表',
    description: '画布常驻电脑桌面窗口列表，轻点一键置顶切换',
    category: '系统',
    minPortrait: [2, 2],
    defaultPortrait: [4, 2],
    minLandscape: [3, 2],
    defaultLandscape: [3, 4],
    createDefaultConfig: () => ({
      showRefresh: true,
    }),
  },
  {
    type: 'system_hud',
    label: '系统状态 HUD',
    description: '实时显示前台窗口、CPU/内存占用与网络延迟',
    category: '系统',
    minPortrait: [2, 1],
    defaultPortrait: [4, 1],
    minLandscape: [3, 1],
    defaultLandscape: [4, 2],
    createDefaultConfig: () => ({
      showCpuRam: true,
      showRtt: true,
      showWindowTitle: true,
    }),
  },
  {
    type: 'page_jump',
    label: '页面跳转按钮',
    description: '一键直达指定专属大屏页或返回工作台',
    category: '系统',
    minPortrait: [1, 1],
    defaultPortrait: [2, 1],
    minLandscape: [2, 1],
    defaultLandscape: [2, 1],
    createDefaultConfig: (ctx) => ({
      targetPageId: ctx?.firstPageId || 'media-studio',
      label: '快捷跳页',
      icon: 'layers',
      color: 'secondary',
    }),
  },
];

export const WIDGET_META_MAP: Record<WidgetType, WidgetMeta> = Object.fromEntries(
  WIDGET_CATALOG.map((m) => [m.type, m]),
) as Record<WidgetType, WidgetMeta>;

export const CURSOR_KEY_OPTIONS: { id: string; label: string }[] = [
  { id: 'backspace', label: '退格' },
  { id: 'delete_word', label: '删词' },
  { id: 'enter', label: '回车' },
  { id: 'undo', label: '撤销' },
  { id: 'redo', label: '重做' },
  { id: 'select_all', label: '全选' },
  { id: 'copy', label: '复制' },
  { id: 'paste', label: '粘贴' },
  { id: 'home', label: '行首' },
  { id: 'end', label: '行尾' },
  { id: 'tab', label: 'Tab' },
  { id: 'escape', label: 'Esc' },
];

export const PAGE_ICON_OPTIONS: { value: string; label: string }[] = [
  { value: 'code', label: '代码工作台' },
  { value: 'film', label: '影音娱乐' },
  { value: 'mic', label: '语音速记' },
  { value: 'touch', label: '触控鼠标' },
  { value: 'layout', label: '综合桌面' },
  { value: 'sparkles', label: '创意灵感' },
  { value: 'terminal', label: '终端效率' },
  { value: 'layers', label: '多窗口' },
];

export interface GridRect {
  x: number;
  y: number;
  w: number;
  h: number;
}

export function getMinSize(
  type: WidgetType,
  orientation: CanvasOrientation,
): [number, number] {
  const meta = WIDGET_META_MAP[type];
  return orientation === 'landscape' ? meta.minLandscape : meta.minPortrait;
}

export function getDefaultSize(
  type: WidgetType,
  orientation: CanvasOrientation,
): [number, number] {
  const meta = WIDGET_META_MAP[type];
  return orientation === 'landscape' ? meta.defaultLandscape : meta.defaultPortrait;
}

export function rectsOverlap(a: GridRect, b: GridRect): boolean {
  return a.x < b.x + b.w && a.x + a.w > b.x && a.y < b.y + b.h && a.y + a.h > b.y;
}

export function canPlaceRect(
  canvas: PageCanvas,
  rect: GridRect,
  ignoreWidgetId?: string,
): boolean {
  if (
    rect.x < 0 ||
    rect.y < 0 ||
    rect.w <= 0 ||
    rect.h <= 0 ||
    rect.x + rect.w > canvas.cols ||
    rect.y + rect.h > canvas.rows
  ) {
    return false;
  }
  return !canvas.widgets.some(
    (w) => w.id !== ignoreWidgetId && rectsOverlap(rect, w),
  );
}

export function findNearestValidPos(
  canvas: PageCanvas,
  desired: GridRect,
  ignoreWidgetId?: string,
): GridRect | null {
  const clampedX = Math.max(0, Math.min(canvas.cols - desired.w, Math.round(desired.x)));
  const clampedY = Math.max(0, Math.min(canvas.rows - desired.h, Math.round(desired.y)));
  const direct = { x: clampedX, y: clampedY, w: desired.w, h: desired.h };
  if (canPlaceRect(canvas, direct, ignoreWidgetId)) return direct;

  let best: GridRect | null = null;
  let bestDist = Infinity;
  for (let y = 0; y <= canvas.rows - desired.h; y++) {
    for (let x = 0; x <= canvas.cols - desired.w; x++) {
      const candidate = { x, y, w: desired.w, h: desired.h };
      if (canPlaceRect(canvas, candidate, ignoreWidgetId)) {
        const d = Math.hypot(x - desired.x, y - desired.y);
        if (d < bestDist) {
          bestDist = d;
          best = candidate;
        }
      }
    }
  }
  return best;
}

export function findFirstOpenSlot(
  canvas: PageCanvas,
  type: WidgetType,
  orientation: CanvasOrientation,
): GridRect | null {
  const [defW, defH] = getDefaultSize(type, orientation);
  const [minW, minH] = getMinSize(type, orientation);
  const sizes: [number, number][] = [[defW, defH]];
  if (defW !== minW || defH !== minH) {
    sizes.push([minW, minH]);
  }
  for (const [w, h] of sizes) {
    for (let y = 0; y <= canvas.rows - h; y++) {
      for (let x = 0; x <= canvas.cols - w; x++) {
        const rect = { x, y, w, h };
        if (canPlaceRect(canvas, rect)) {
          return rect;
        }
      }
    }
  }
  return null;
}

export function createInlineDefaultButton(): CustomButton {
  return {
    id: `inline-${Date.now()}`,
    label: '自定义键',
    subtitle: 'Ctrl+S',
    icon: 'zap',
    color: 'primary',
    actionType: 'hotkey',
    target: 'Ctrl+S',
    args: '',
    autoEnter: false,
    steps: [],
  };
}

export function createBlankWorkspacePage(name: string, icon = 'layout'): WorkspacePage {
  return {
    id: `page-${Date.now()}-${Math.random().toString(36).slice(2, 6)}`,
    name: name.trim() || '新建页面',
    icon,
    matchProcesses: [],
    lockAutoLeave: false,
    immersive: false,
    portrait: {
      cols: PORTRAIT_COLS,
      rows: PORTRAIT_ROWS,
      widgets: [],
    },
    landscape: {
      cols: LANDSCAPE_COLS,
      rows: LANDSCAPE_ROWS,
      widgets: [],
    },
  };
}

export function clonePageWithFreshIds(
  template: WorkspacePage,
  nameOverride?: string,
): WorkspacePage {
  const suffix = `${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 5)}`;
  const remapWidgets = (list: WidgetInstance[], tag: string) =>
    list.map((w, idx) => ({
      ...w,
      id: `${w.type}-${tag}-${idx}-${suffix}`,
      config: JSON.parse(JSON.stringify(w.config || {})),
    }));
  return {
    ...template,
    id: `page-${suffix}`,
    name: nameOverride?.trim() || `${template.name} 副本`,
    matchProcesses: [...template.matchProcesses],
    portrait: {
      cols: template.portrait.cols,
      rows: template.portrait.rows,
      widgets: remapWidgets(template.portrait.widgets, 'p'),
    },
    landscape: {
      cols: template.landscape.cols,
      rows: template.landscape.rows,
      widgets: remapWidgets(template.landscape.widgets, 'l'),
    },
  };
}
