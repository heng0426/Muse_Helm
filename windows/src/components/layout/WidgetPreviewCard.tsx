import {
  Activity,
  AppWindow,
  CornerDownRight,
  Cpu,
  ExternalLink,
  Film,
  Keyboard,
  Layers,
  Mic,
  MousePointerClick,
  Music2,
  Pause,
  Play,
  SkipBack,
  SkipForward,
  Sliders,
  Volume2,
  VolumeX,
} from 'lucide-react';
import { SemanticButtonIcon } from '@/components/ButtonIcons';
import { CURSOR_KEY_OPTIONS } from '@/layout/grid';
import type {
  CanvasOrientation,
  CustomButton,
  HudStats,
  MacroGroup,
  MediaState,
  SwitchableWindow,
  VolumeState,
  WidgetInstance,
  WorkspacePage,
} from '@/types';

interface WidgetPreviewCardProps {
  widget: WidgetInstance;
  orientation: CanvasOrientation;
  dark: boolean;
  macroGroups: MacroGroup[];
  pages: WorkspacePage[];
  media: MediaState;
  volume: VolumeState;
  hud: HudStats;
  windows: SwitchableWindow[];
}

const KEYCAP_TONE_LIGHT: Record<string, string> = {
  primary: 'bg-indigo-100/95 border-indigo-300/80 text-indigo-950',
  secondary: 'bg-sky-100/95 border-sky-300/80 text-sky-950',
  tertiary: 'bg-emerald-100/95 border-emerald-300/80 text-emerald-950',
  danger: 'bg-rose-100/95 border-rose-300/80 text-rose-950',
  neutral: 'bg-white/95 border-slate-200/90 text-slate-800',
};

const KEYCAP_TONE_DARK: Record<string, string> = {
  primary: 'bg-indigo-500/25 border-indigo-400/40 text-indigo-100',
  secondary: 'bg-sky-500/25 border-sky-400/40 text-sky-100',
  tertiary: 'bg-emerald-500/25 border-emerald-400/40 text-emerald-100',
  danger: 'bg-rose-500/25 border-rose-400/40 text-rose-100',
  neutral: 'bg-slate-800/90 border-slate-700/80 text-slate-100',
};

function toneClass(color: string | undefined, dark: boolean): string {
  const map = dark ? KEYCAP_TONE_DARK : KEYCAP_TONE_LIGHT;
  return map[color || 'neutral'] || map.neutral;
}

function resolveSingleMacro(
  widget: WidgetInstance,
  macroGroups: MacroGroup[],
): CustomButton | null {
  const cfg = widget.config || {};
  if (cfg.source === 'inline' && cfg.button && typeof cfg.button === 'object') {
    return cfg.button as CustomButton;
  }
  const group = macroGroups.find((g) => g.id === cfg.groupId) || macroGroups[0];
  return group?.buttons.find((b) => b.id === cfg.buttonId) || group?.buttons[0] || null;
}

export function WidgetPreviewCard({
  widget,
  orientation,
  dark,
  macroGroups,
  pages,
  media,
  volume,
  hud,
  windows,
}: WidgetPreviewCardProps) {
  const surface = dark
    ? 'bg-[#191E2D]/90 border-white/10 text-slate-100'
    : 'bg-white/88 border-indigo-200/60 text-slate-900';
  const recessed = dark ? 'bg-slate-900/75 text-slate-300' : 'bg-slate-100/90 text-slate-600';
  const muted = dark ? 'text-slate-400' : 'text-slate-500';
  const cfg = widget.config || {};

  switch (widget.type) {
    case 'macro_grid': {
      const group =
        macroGroups.find((g) => g.id === cfg.groupId) || macroGroups[0];
      const buttons = group?.buttons || [];
      const explicitCols = typeof cfg.columns === 'number' ? cfg.columns : null;
      const cols =
        explicitCols ??
        (orientation === 'landscape'
          ? widget.w >= 5
            ? 2
            : 2
          : widget.w <= 2
            ? 1
            : 2);
      const maxShown = Math.max(2, cols * Math.min(4, Math.max(1, Math.floor(widget.h * 0.9))));
      return (
        <div
          className={`flex h-full w-full flex-col overflow-hidden rounded-[16px] border p-1.5 ${surface}`}
        >
          {Boolean(cfg.showHeader) && (
            <div className="mb-1 flex items-center justify-between px-1">
              <span className="truncate text-[9px] font-bold">{group?.name || '按键组'}</span>
              <span className={`text-[8px] ${muted}`}>{buttons.length}</span>
            </div>
          )}
          <div
            className="grid min-h-0 flex-1 gap-1 overflow-hidden"
            style={{
              gridTemplateColumns: `repeat(${cols}, minmax(0, 1fr))`,
            }}
          >
            {buttons.slice(0, maxShown).map((b) => (
              <div
                key={b.id}
                className={`flex min-h-0 flex-col justify-between rounded-[10px] border px-1.5 py-1 shadow-[0_2px_0_rgba(15,23,42,0.12)] ${toneClass(
                  b.color,
                  dark,
                )}`}
              >
                <div className="flex items-center justify-between gap-1">
                  <span className="inline-flex h-3.5 w-3.5 items-center justify-center rounded-md bg-indigo-500/85 text-white">
                    <SemanticButtonIcon name={b.icon} className="h-2.5 w-2.5" />
                  </span>
                  {b.subtitle && (
                    <span className="truncate rounded bg-black/8 px-1 text-[7px] opacity-75 dark:bg-white/10">
                      {b.subtitle}
                    </span>
                  )}
                </div>
                <span className="truncate text-[9px] font-bold">{b.label}</span>
              </div>
            ))}
          </div>
        </div>
      );
    }

    case 'single_macro': {
      const btn = resolveSingleMacro(widget, macroGroups);
      const compact = widget.w === 1 && widget.h === 1;
      return (
        <div
          className={`flex h-full w-full flex-col justify-between rounded-[14px] border p-2 shadow-[0_3px_0_rgba(15,23,42,0.14)] ${toneClass(
            btn?.color || 'primary',
            dark,
          )}`}
        >
          <div className="flex items-center justify-between">
            <span className="inline-flex h-5 w-5 items-center justify-center rounded-lg bg-indigo-500 text-white">
              <SemanticButtonIcon name={btn?.icon} className="h-3 w-3" />
            </span>
            {!compact && btn?.subtitle && (
              <span className="truncate rounded bg-black/8 px-1.5 py-0.5 text-[8px] opacity-80 dark:bg-white/10">
                {btn.subtitle}
              </span>
            )}
          </div>
          <div className="truncate text-[10.5px] font-bold">
            {btn?.label || '未绑定按键'}
          </div>
        </div>
      );
    }

    case 'voice_pad': {
      const isExpanded =
        Boolean(cfg.showHistory) ||
        (orientation === 'portrait' ? widget.h >= 5 : widget.w >= 6 && widget.h >= 4);
      const isCompact = widget.h <= 1 || (orientation === 'portrait' && widget.h <= 2);
      const showControls = cfg.showControls !== false;

      if (isExpanded) {
        const isWide = orientation === 'landscape' && widget.w >= 6;
        return (
          <div
            className={`flex h-full w-full overflow-hidden rounded-[16px] border p-2 ${surface} ${
              isWide ? 'flex-row gap-2' : 'flex-col gap-1.5'
            }`}
          >
            <div className="flex min-h-0 flex-1 flex-col justify-between rounded-[14px] bg-gradient-to-br from-indigo-500 via-violet-500 to-cyan-500 p-2.5 text-white shadow-inner">
              <div className="flex items-center justify-between">
                <span className="rounded-full bg-white/20 px-2 py-0.5 text-[8px] font-semibold">
                  语音大屏 · 按住说话
                </span>
                <div className="flex gap-1 text-[8px]">
                  <span className="rounded-full bg-white/25 px-1.5 py-0.5">回车</span>
                  <span className="rounded-full bg-white/15 px-1.5 py-0.5">草稿</span>
                </div>
              </div>
              <div className="my-auto flex flex-col items-center gap-1">
                <span className="inline-flex h-8 w-8 items-center justify-center rounded-full bg-white/25">
                  <Mic className="h-4 w-4" />
                </span>
                <span className="text-[11px] font-bold">按住说话 · 松手上屏</span>
              </div>
              <div className="flex items-center justify-center gap-1">
                {[4, 8, 12, 16, 10, 14, 7, 11, 5].map((h, i) => (
                  <span
                    key={i}
                    className="w-1 rounded-full bg-white/75"
                    style={{ height: `${h}px` }}
                  />
                ))}
              </div>
            </div>

            <div
              className={`flex min-h-0 flex-col gap-1 rounded-[12px] p-2 ${recessed} ${
                isWide ? 'w-[44%]' : 'h-[40%]'
              }`}
            >
              <div className="flex items-center justify-between text-[8.5px] font-semibold">
                <span>最近识别历史</span>
                <span className="opacity-65">点击重发</span>
              </div>
              <div className="space-y-1 overflow-hidden">
                <div className="truncate rounded-lg bg-white/75 px-2 py-1 text-[8.5px] text-slate-800 dark:bg-slate-800/90 dark:text-slate-100">
                  请定位这个报错的根因并修复
                </div>
                <div className="truncate rounded-lg bg-white/55 px-2 py-1 text-[8.5px] text-slate-700 dark:bg-slate-800/70 dark:text-slate-300">
                  运行单元测试确认全部通过
                </div>
              </div>
            </div>
          </div>
        );
      }

      if (isCompact) {
        return (
          <div
            className={`flex h-full w-full flex-col justify-between gap-1 rounded-[15px] border p-1.5 ${surface}`}
          >
            {showControls && widget.h >= 2 && (
              <div className="flex items-center justify-between px-1 text-[8px]">
                <span className="flex items-center gap-1 font-semibold">
                  <span className="h-1.5 w-1.5 rounded-full bg-indigo-500" />
                  语音输入
                </span>
                <div className="flex gap-1">
                  <span className="rounded-full bg-indigo-500 px-1.5 py-0.5 text-[7.5px] text-white">
                    回车
                  </span>
                  <span className={`rounded-full px-1.5 py-0.5 text-[7.5px] ${recessed}`}>
                    草稿
                  </span>
                </div>
              </div>
            )}
            <div className="flex min-h-0 flex-1 items-center gap-1">
              <div className="flex h-full flex-1 items-center justify-between rounded-[11px] bg-gradient-to-r from-indigo-500 to-cyan-500 px-2.5 text-white">
                <span className="flex items-center gap-1.5 text-[10px] font-bold">
                  <Mic className="h-3.5 w-3.5" /> 按住说话
                </span>
                <div className="flex items-center gap-0.5">
                  {[5, 9, 6, 11, 7].map((h, idx) => (
                    <span key={idx} className="w-0.5 rounded-full bg-white/80" style={{ height: h }} />
                  ))}
                </div>
              </div>
              {showControls && (
                <div className={`flex h-full w-7 items-center justify-center rounded-[10px] ${recessed}`}>
                  <Keyboard className="h-3 w-3" />
                </div>
              )}
            </div>
          </div>
        );
      }

      // Tall studio voice pillar (landscape left column)
      return (
        <div
          className={`flex h-full w-full flex-col gap-1.5 rounded-[16px] border p-1.5 ${surface}`}
        >
          <div className="flex flex-1 flex-col items-center justify-center gap-1.5 rounded-[14px] bg-gradient-to-b from-indigo-500 via-violet-500 to-cyan-500 p-2 text-white">
            <span className="inline-flex h-8 w-8 items-center justify-center rounded-full bg-white/25">
              <Mic className="h-4 w-4" />
            </span>
            <span className="text-[10.5px] font-bold">按住说话</span>
            <div className="flex items-center gap-0.5">
              {[4, 8, 12, 9, 13, 7, 5].map((h, i) => (
                <span key={i} className="w-0.5 rounded-full bg-white/80" style={{ height: h }} />
              ))}
            </div>
          </div>
          {showControls && (
            <div className="grid grid-cols-2 gap-1 text-center text-[8px] font-semibold">
              <span className="rounded-lg bg-indigo-500 py-1 text-white">回车</span>
              <span className={`rounded-lg py-1 ${recessed}`}>草稿</span>
            </div>
          )}
        </div>
      );
    }

    case 'trackpad': {
      const isMouse = cfg.defaultMode === 'mouse';
      const showKeys = cfg.showBottomKeys !== false;
      return (
        <div
          className={`flex h-full w-full flex-col gap-1.5 rounded-[16px] border p-1.5 ${surface}`}
        >
          <div className="flex items-center justify-between gap-1">
            <div className={`grid flex-1 grid-cols-2 rounded-full p-0.5 text-[8px] font-bold ${recessed}`}>
              <span
                className={`rounded-full py-0.5 text-center ${
                  !isMouse ? 'bg-indigo-500 text-white' : ''
                }`}
              >
                光标
              </span>
              <span
                className={`rounded-full py-0.5 text-center ${
                  isMouse ? 'bg-rose-500 text-white' : ''
                }`}
              >
                鼠标
              </span>
            </div>
          </div>
          <div
            className="flex min-h-0 flex-1 flex-col items-center justify-center rounded-[12px] border border-indigo-400/35"
            style={{
              backgroundImage: dark
                ? 'radial-gradient(rgba(129,140,248,0.32) 1px, transparent 1px)'
                : 'radial-gradient(rgba(99,102,241,0.28) 1px, transparent 1px)',
              backgroundSize: '10px 10px',
            }}
          >
            <MousePointerClick className="h-4 w-4 text-indigo-500/75" />
            <span className={`mt-1 text-[8px] ${muted}`}>
              {isMouse ? '120Hz 顺滑鼠标' : '精密光标滑板'}
            </span>
          </div>
          {showKeys && (
            <div className="grid grid-cols-2 gap-1 text-center text-[8.5px] font-bold">
              <span className={`rounded-lg py-1 ${recessed}`}>
                {isMouse ? '左键' : '退格'}
              </span>
              <span className={`rounded-lg py-1 ${recessed}`}>
                {isMouse ? '右键' : '回车'}
              </span>
            </div>
          )}
        </div>
      );
    }

    case 'cursor_bar': {
      const keys = Array.isArray(cfg.keys)
        ? (cfg.keys as string[])
        : ['backspace', 'delete_word', 'enter', 'undo', 'select_all'];
      const labelMap = Object.fromEntries(CURSOR_KEY_OPTIONS.map((k) => [k.id, k.label]));
      const twoRows = widget.h >= 2;
      return (
        <div
          className={`grid h-full w-full items-center gap-1 rounded-[14px] border p-1.5 ${surface}`}
          style={{
            gridTemplateColumns: `repeat(${
              twoRows ? Math.max(2, Math.ceil(keys.length / 2)) : Math.max(2, keys.length)
            }, minmax(0, 1fr))`,
          }}
        >
          {keys.map((k) => (
            <div
              key={k}
              className={`flex h-full items-center justify-center truncate rounded-[9px] px-1 text-[8.5px] font-bold ${recessed}`}
            >
              {labelMap[k] || k}
            </div>
          ))}
        </div>
      );
    }

    case 'media_player': {
      const active =
        media.sources.find((s) => s.id === media.activeSourceId) || media.sources[0];
      const title = active?.title || active?.appName || '暂无活跃媒体';
      const badge = active?.badge || active?.appName || '媒体';
      const playing = active?.status === 'playing';
      const frac =
        active?.durationSec && active.durationSec > 0 && active.positionSec != null
          ? Math.min(100, Math.max(0, (active.positionSec / active.durationSec) * 100))
          : 38;

      if (widget.h <= 1) {
        return (
          <div
            className={`flex h-full w-full items-center gap-2 rounded-[14px] border px-2 ${surface}`}
          >
            <span className="inline-flex h-5 w-5 shrink-0 items-center justify-center rounded-md bg-indigo-500 text-white">
              <Music2 className="h-3 w-3" />
            </span>
            <div className="min-w-0 flex-1">
              <div className="truncate text-[9px] font-bold">{title}</div>
              <div className={`truncate text-[7.5px] ${muted}`}>{badge}</div>
            </div>
            <span className="inline-flex h-5 w-5 items-center justify-center rounded-full bg-indigo-500/15 text-indigo-500">
              {playing ? <Pause className="h-2.5 w-2.5" /> : <Play className="h-2.5 w-2.5" />}
            </span>
            <SkipForward className={`h-3 w-3 shrink-0 ${muted}`} />
          </div>
        );
      }

      return (
        <div
          className={`flex h-full w-full flex-col justify-between rounded-[16px] border p-2 ${surface}`}
        >
          <div className="flex items-center justify-between gap-1">
            <span className="flex items-center gap-1 text-[9px] font-bold">
              <Film className="h-3 w-3 text-indigo-500" /> 多源媒体
            </span>
            <span className="rounded-full bg-indigo-500/15 px-1.5 py-0.5 text-[7.5px] font-semibold text-indigo-500">
              {media.sources.length || 1} 源
            </span>
          </div>
          <div className="flex items-center gap-2">
            <span className="inline-flex h-7 w-7 shrink-0 items-center justify-center rounded-xl bg-gradient-to-br from-indigo-500 to-cyan-500 text-white">
              <Music2 className="h-3.5 w-3.5" />
            </span>
            <div className="min-w-0 flex-1">
              <div className="truncate text-[10px] font-bold">{title}</div>
              <div className={`truncate text-[8px] ${muted}`}>{badge}</div>
            </div>
          </div>
          <div className="space-y-1">
            <div className={`h-2.5 w-full overflow-hidden rounded-full ${recessed}`}>
              <div
                className="h-full rounded-full bg-gradient-to-r from-indigo-500 to-cyan-500"
                style={{ width: `${frac}%` }}
              />
            </div>
            <div className="flex items-center justify-evenly pt-0.5">
              <SkipBack className="h-3.5 w-3.5 opacity-75" />
              <span className="inline-flex h-7 w-7 items-center justify-center rounded-xl bg-indigo-500 text-white shadow">
                {playing ? <Pause className="h-3.5 w-3.5" /> : <Play className="h-3.5 w-3.5" />}
              </span>
              <SkipForward className="h-3.5 w-3.5 opacity-75" />
            </div>
          </div>
        </div>
      );
    }

    case 'master_volume': {
      const pct = Math.round((volume.muted ? 0 : volume.master) * 100);
      const orientCfg = String(cfg.orientation || 'auto');
      const vertical =
        orientCfg === 'vertical' || (orientCfg === 'auto' && widget.h > widget.w);

      if (vertical) {
        const slim = widget.w <= 1;
        return (
          <div
            className={`flex h-full w-full flex-col items-center justify-between overflow-hidden rounded-[16px] border ${
              slim ? 'px-1 py-1.5' : 'p-2'
            } ${surface}`}
          >
            <span className={`font-mono font-bold tabular-nums ${slim ? 'text-[8px]' : 'text-[9px]'}`}>
              {pct}%
            </span>
            <div
              className={`relative my-1 flex-1 overflow-hidden rounded-full ${
                slim ? 'w-4' : 'w-6'
              } ${recessed}`}
            >
              <div
                className="absolute inset-x-0 bottom-0 rounded-full bg-gradient-to-t from-indigo-500 to-cyan-400"
                style={{ height: `${pct}%` }}
              />
            </div>
            <span
              className={`inline-flex shrink-0 items-center justify-center rounded-full ${
                slim ? 'h-5 w-5' : 'h-6 w-6'
              } ${volume.muted ? 'bg-rose-500 text-white' : recessed}`}
            >
              {volume.muted ? (
                <VolumeX className={slim ? 'h-2.5 w-2.5' : 'h-3 w-3'} />
              ) : (
                <Volume2 className={slim ? 'h-2.5 w-2.5' : 'h-3 w-3'} />
              )}
            </span>
          </div>
        );
      }

      return (
        <div
          className={`flex h-full w-full items-center gap-1.5 rounded-[14px] border px-2 ${surface}`}
        >
          <span
            className={`inline-flex h-6 w-6 shrink-0 items-center justify-center rounded-lg ${
              volume.muted ? 'bg-rose-500 text-white' : recessed
            }`}
          >
            {volume.muted ? <VolumeX className="h-3 w-3" /> : <Volume2 className="h-3 w-3" />}
          </span>
          <div className={`relative h-6 flex-1 overflow-hidden rounded-xl ${recessed}`}>
            <div
              className="h-full rounded-xl bg-gradient-to-r from-indigo-500 to-cyan-500"
              style={{ width: `${pct}%` }}
            />
            <div className="absolute inset-0 flex items-center justify-between px-2 text-[8.5px] font-bold">
              <span className={pct > 30 ? 'text-white' : ''}>主音量</span>
              <span className={`font-mono ${pct > 80 ? 'text-white' : ''}`}>{pct}%</span>
            </div>
          </div>
        </div>
      );
    }

    case 'app_mixer': {
      const sessions = volume.sessions.slice(0, Math.max(2, widget.h + 1));
      return (
        <div
          className={`flex h-full w-full flex-col gap-1 overflow-hidden rounded-[16px] border p-2 ${surface}`}
        >
          <div className="flex items-center justify-between text-[9px] font-bold">
            <span className="flex items-center gap-1">
              <Sliders className="h-3 w-3 text-indigo-500" /> 应用混音
            </span>
            <span className={`text-[8px] ${muted}`}>{volume.sessions.length}</span>
          </div>
          <div className="flex-1 space-y-1 overflow-hidden">
            {sessions.length === 0 ? (
              <div className={`flex h-full items-center justify-center rounded-xl text-[8.5px] ${recessed}`}>
                暂无出声应用
              </div>
            ) : (
              sessions.map((s) => (
                <div
                  key={s.id}
                  className={`relative h-5 overflow-hidden rounded-lg ${recessed}`}
                >
                  <div
                    className="h-full rounded-lg bg-gradient-to-r from-sky-500/85 to-emerald-400/85"
                    style={{ width: `${Math.round((s.muted ? 0 : s.volume) * 100)}%` }}
                  />
                  <div className="absolute inset-0 flex items-center justify-between px-1.5 text-[8px] font-semibold">
                    <span className="truncate">{s.displayName}</span>
                    <span className="font-mono">{Math.round(s.volume * 100)}%</span>
                  </div>
                </div>
              ))
            )}
          </div>
        </div>
      );
    }

    case 'window_switcher': {
      const list = windows.slice(0, Math.max(2, widget.h + 1));
      return (
        <div
          className={`flex h-full w-full flex-col gap-1 overflow-hidden rounded-[16px] border p-2 ${surface}`}
        >
          <div className="flex items-center justify-between text-[9px] font-bold">
            <span className="flex items-center gap-1">
              <AppWindow className="h-3 w-3 text-indigo-500" /> 窗口切换
            </span>
            <span className={`text-[8px] ${muted}`}>{windows.length}</span>
          </div>
          <div className="flex-1 space-y-1 overflow-hidden">
            {list.length === 0 ? (
              <div className={`flex h-full items-center justify-center rounded-xl text-[8.5px] ${recessed}`}>
                实时窗口列表
              </div>
            ) : (
              list.map((w) => (
                <div
                  key={w.hwnd}
                  className={`flex items-center justify-between gap-1 rounded-lg px-1.5 py-0.5 text-[8px] ${
                    w.isForeground
                      ? 'bg-indigo-500/18 font-bold text-indigo-500 dark:text-indigo-300'
                      : recessed
                  }`}
                >
                  <span className="truncate">{w.processName}</span>
                  <ExternalLink className="h-2.5 w-2.5 shrink-0 opacity-60" />
                </div>
              ))
            )}
          </div>
        </div>
      );
    }

    case 'system_hud': {
      const cpu = Math.min(100, Math.max(0, Math.round(hud.cpuPercent)));
      const ram = Math.min(100, Math.max(0, Math.round(hud.memoryPercent)));
      return (
        <div
          className={`flex h-full w-full flex-col justify-center gap-1.5 rounded-[14px] border px-2.5 py-1.5 ${surface}`}
        >
          <div className="flex items-center justify-between gap-1">
            <span className="flex min-w-0 items-center gap-1 text-[9px] font-bold">
              <Activity className="h-3 w-3 shrink-0 text-emerald-500" />
              <span className="truncate">{hud.foregroundApp || 'Windows Desktop'}</span>
            </span>
            <span className="rounded-full bg-indigo-500/15 px-1.5 py-0.5 font-mono text-[8px] font-bold text-indigo-500">
              12ms
            </span>
          </div>
          <div className="grid grid-cols-2 gap-1.5 font-mono text-[7.5px]">
            <div className={`rounded-lg px-1.5 py-1 ${recessed}`}>
              <div className="flex items-center justify-between">
                <span className="flex items-center gap-0.5 opacity-75">
                  <Cpu className="h-2.5 w-2.5" /> CPU
                </span>
                <span className="font-bold">{cpu}%</span>
              </div>
              <div className="mt-0.5 h-1 overflow-hidden rounded-full bg-black/10 dark:bg-white/10">
                <div className="h-full rounded-full bg-indigo-500" style={{ width: `${Math.max(4, cpu)}%` }} />
              </div>
            </div>
            <div className={`rounded-lg px-1.5 py-1 ${recessed}`}>
              <div className="flex items-center justify-between">
                <span className="opacity-75">RAM</span>
                <span className="font-bold">{ram}%</span>
              </div>
              <div className="mt-0.5 h-1 overflow-hidden rounded-full bg-black/10 dark:bg-white/10">
                <div className="h-full rounded-full bg-emerald-500" style={{ width: `${Math.max(4, ram)}%` }} />
              </div>
            </div>
          </div>
        </div>
      );
    }

    case 'page_jump': {
      const targetPage = pages.find((p) => p.id === cfg.targetPageId);
      const label =
        (typeof cfg.label === 'string' && cfg.label.trim()) ||
        targetPage?.name ||
        '页面跳转';
      return (
        <div
          className={`flex h-full w-full items-center justify-between rounded-[14px] border px-2.5 py-1 shadow-[0_2px_0_rgba(15,23,42,0.12)] ${toneClass(
            String(cfg.color || 'secondary'),
            dark,
          )}`}
        >
          <div className="flex min-w-0 items-center gap-1.5">
            <Layers className="h-3.5 w-3.5 shrink-0 text-indigo-500" />
            <span className="truncate text-[9.5px] font-bold">{label}</span>
          </div>
          <CornerDownRight className="h-3 w-3 shrink-0 opacity-65" />
        </div>
      );
    }
  }
}
