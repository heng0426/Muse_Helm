import {
  useEffect,
  useRef,
  useState,
  type PointerEvent as ReactPointerEvent,
  type WheelEvent as ReactWheelEvent,
} from 'react';
import { Trash2, Wifi } from 'lucide-react';
import {
  getMinSize,
  resolveWidgetPlacement,
  WIDGET_META_MAP,
  type GridRect,
} from '@/layout/grid';
import { WidgetPreviewCard } from '@/components/layout/WidgetPreviewCard';
import type {
  CanvasOrientation,
  HudStats,
  MacroGroup,
  MediaState,
  PageCanvas,
  SwitchableWindow,
  VolumeState,
  WidgetInstance,
  WorkspacePage,
} from '@/types';

interface PhoneCanvasStageProps {
  page: WorkspacePage;
  pages: WorkspacePage[];
  orientation: CanvasOrientation;
  aspectRatio: number; // longSide / shortSide, e.g. 2.22 for 20:9
  dark: boolean;
  selectedWidgetId: string | null;
  macroGroups: MacroGroup[];
  media: MediaState;
  volume: VolumeState;
  hud: HudStats;
  windows: SwitchableWindow[];
  onSelectWidget: (id: string | null) => void;
  onSelectPage: (pageId: string) => void;
  onUpdateCanvas: (nextWidgets: WidgetInstance[]) => void;
  onDeleteWidget: (id: string) => void;
}

interface DragInteraction {
  mode: 'move' | 'resize';
  widgetId: string;
  previewRect: GridRect;
  previewWidgets: WidgetInstance[] | null;
  valid: boolean;
}

export function PhoneCanvasStage({
  page,
  pages,
  orientation,
  aspectRatio,
  dark,
  selectedWidgetId,
  macroGroups,
  media,
  volume,
  hud,
  windows,
  onSelectWidget,
  onSelectPage,
  onUpdateCanvas,
  onDeleteWidget,
}: PhoneCanvasStageProps) {
  const canvas: PageCanvas = orientation === 'landscape' ? page.landscape : page.portrait;
  const stageRef = useRef<HTMLDivElement>(null);
  const gridRef = useRef<HTMLDivElement>(null);
  const [stageSize, setStageSize] = useState<{ w: number; h: number }>({ w: 0, h: 0 });
  const [drag, setDrag] = useState<DragInteraction | null>(null);
  const dragRef = useRef<DragInteraction | null>(null);

  useEffect(() => {
    const el = stageRef.current;
    if (!el) return;
    const measure = () => {
      const rect = el.getBoundingClientRect();
      setStageSize((prev) => {
        const w = Math.max(0, Math.floor(rect.width - 16));
        const h = Math.max(0, Math.floor(rect.height - 16));
        return prev.w === w && prev.h === h ? prev : { w, h };
      });
    };
    measure();
    const ro = new ResizeObserver(measure);
    ro.observe(el);
    return () => ro.disconnect();
  }, []);

  // Compute exact aspect-preserving phone frame size that NEVER overflows the stage
  const clampedRatio = Math.max(1.45, Math.min(2.35, aspectRatio || 2.15));
  const frameStyle = (() => {
    const availW = stageSize.w;
    const availH = stageSize.h;
    if (availW <= 0 || availH <= 0) {
      return orientation === 'portrait'
        ? { height: '100%', aspectRatio: `${1 / clampedRatio}`, maxWidth: '100%' }
        : { width: '100%', aspectRatio: `${clampedRatio}`, maxHeight: '100%' };
    }
    if (orientation === 'portrait') {
      const maxH = Math.min(availH, 580);
      const maxW = availW;
      const h = Math.max(200, Math.floor(Math.min(maxH, maxW * clampedRatio)));
      const w = Math.max(110, Math.floor(h / clampedRatio));
      return { width: `${w}px`, height: `${h}px` };
    }
    const maxW = Math.min(availW, 680);
    const maxH = availH;
    const w = Math.max(260, Math.floor(Math.min(maxW, maxH * clampedRatio)));
    const h = Math.max(150, Math.floor(w / clampedRatio));
    return { width: `${w}px`, height: `${h}px` };
  })();

  const handleHorizontalWheel = (e: ReactWheelEvent<HTMLDivElement>) => {
    if (Math.abs(e.deltaY) > Math.abs(e.deltaX)) {
      e.currentTarget.scrollLeft += e.deltaY;
    }
  };

  const beginInteraction = (
    e: ReactPointerEvent<HTMLElement>,
    widget: WidgetInstance,
    mode: 'move' | 'resize',
  ) => {
    if (e.button !== 0) return;
    if (mode === 'move' && (e.target as HTMLElement).closest('button')) return;
    e.stopPropagation();
    onSelectWidget(widget.id);

    const gridEl = gridRef.current;
    if (!gridEl) return;
    const gridRect = gridEl.getBoundingClientRect();
    const cellW = gridRect.width / canvas.cols;
    const cellH = gridRect.height / canvas.rows;
    const startX = e.clientX;
    const startY = e.clientY;
    const [minW, minH] = getMinSize(widget.type, orientation);
    let moved = false;

    const onPointerMove = (ev: PointerEvent) => {
      const dx = ev.clientX - startX;
      const dy = ev.clientY - startY;
      if (!moved && Math.hypot(dx, dy) < 4) return;
      moved = true;
      document.body.style.userSelect = 'none';

      let candidate: GridRect;
      let resolved: WidgetInstance[] | null = null;

      if (mode === 'move') {
        const rawX = widget.x + dx / cellW;
        const rawY = widget.y + dy / cellH;
        candidate = {
          x: Math.max(0, Math.min(canvas.cols - widget.w, Math.round(rawX))),
          y: Math.max(0, Math.min(canvas.rows - widget.h, Math.round(rawY))),
          w: widget.w,
          h: widget.h,
        };
        resolved = resolveWidgetPlacement(canvas, widget.id, candidate);
      } else {
        const nextW = Math.max(
          minW,
          Math.min(canvas.cols - widget.x, Math.round(widget.w + dx / cellW)),
        );
        const nextH = Math.max(
          minH,
          Math.min(canvas.rows - widget.y, Math.round(widget.h + dy / cellH)),
        );
        candidate = { x: widget.x, y: widget.y, w: nextW, h: nextH };
        resolved = resolveWidgetPlacement(canvas, widget.id, candidate);
      }

      const nextDrag: DragInteraction = {
        mode,
        widgetId: widget.id,
        previewRect: candidate,
        previewWidgets: resolved,
        valid: Boolean(resolved),
      };
      dragRef.current = nextDrag;
      setDrag(nextDrag);
    };

    const onPointerUp = () => {
      window.removeEventListener('pointermove', onPointerMove);
      window.removeEventListener('pointerup', onPointerUp);
      window.removeEventListener('pointercancel', onPointerUp);
      document.body.style.userSelect = '';

      const finalDrag = dragRef.current;
      dragRef.current = null;
      setDrag(null);

      if (moved && finalDrag && finalDrag.valid && finalDrag.previewWidgets) {
        const changed = finalDrag.previewWidgets.some((nextItem, idx) => {
          const prevItem = canvas.widgets[idx];
          return (
            !prevItem ||
            prevItem.id !== nextItem.id ||
            prevItem.x !== nextItem.x ||
            prevItem.y !== nextItem.y ||
            prevItem.w !== nextItem.w ||
            prevItem.h !== nextItem.h
          );
        });
        if (changed) {
          onUpdateCanvas(finalDrag.previewWidgets);
        }
      }
    };

    window.addEventListener('pointermove', onPointerMove);
    window.addEventListener('pointerup', onPointerUp);
    window.addEventListener('pointercancel', onPointerUp);
  };

  const displayedWidgets = drag?.valid && drag.previewWidgets ? drag.previewWidgets : canvas.widgets;
  const displayedById = new Map(displayedWidgets.map((item) => [item.id, item]));

  return (
    <div
      ref={stageRef}
      className="flex min-h-0 flex-1 items-center justify-center overflow-hidden p-2"
      onClick={() => onSelectWidget(null)}
    >
      {/* Realistic Device Frame */}
      <div
        style={frameStyle}
        onClick={(e) => e.stopPropagation()}
        className={`relative flex flex-col overflow-hidden rounded-[32px] border-[4px] p-2.5 shadow-[0_24px_56px_rgba(15,23,42,0.22)] transition-all duration-200 ${
          dark
            ? 'border-slate-700/90 bg-gradient-to-b from-[#111524] via-[#151A2C] to-[#0E1320] text-slate-100'
            : 'border-slate-300/95 bg-gradient-to-b from-[#F4F1FF] via-[#EEF7FF] to-[#F0FDF4] text-slate-900'
        }`}
      >
        {/* Simulated Slim Top HUD (or Immersive Handle) */}
        {page.immersive ? (
          <div className="mb-1 flex h-3.5 shrink-0 items-center justify-center">
            <div className="h-1 w-14 rounded-full bg-indigo-500/45" title="沉浸模式：自动收起顶栏与页栏" />
          </div>
        ) : (
          <div className="mb-1.5 flex h-7 shrink-0 items-center justify-between gap-1.5">
            <div
              className={`flex h-full items-center gap-1.5 rounded-full border px-2.5 text-[9.5px] font-semibold ${
                orientation === 'landscape' ? 'max-w-[140px] shrink-0' : 'flex-1'
              } ${
                dark
                  ? 'border-white/10 bg-[#1A2033]/90 text-slate-100'
                  : 'border-indigo-200/70 bg-white/85 text-slate-800'
              }`}
            >
              <span className="h-2 w-2 shrink-0 rounded-full bg-emerald-500" />
              <span className="truncate">{hud.foregroundApp || 'Muse Helm PC'}</span>
              <span className="ml-auto shrink-0 rounded-full bg-indigo-500/15 px-1.5 text-[8px] font-mono text-indigo-500">
                12ms
              </span>
            </div>
            {orientation === 'landscape' && (
              <div
                onWheel={handleHorizontalWheel}
                className={`no-scrollbar flex h-full min-w-0 flex-1 items-center gap-0.5 overflow-x-auto overflow-y-hidden rounded-full border px-1 ${
                  dark
                    ? 'border-white/10 bg-[#1A2033]/90'
                    : 'border-indigo-200/70 bg-white/80'
                }`}
              >
                {pages.slice(0, 6).map((p) => (
                  <button
                    key={p.id}
                    type="button"
                    onClick={() => onSelectPage(p.id)}
                    className={`shrink-0 cursor-pointer rounded-full px-2 py-0.5 text-[8.5px] font-semibold transition ${
                      p.id === page.id
                        ? 'bg-indigo-500 text-white'
                        : 'opacity-70 hover:opacity-100'
                    }`}
                  >
                    {p.name}
                  </button>
                ))}
              </div>
            )}
            <span
              className={`inline-flex h-6 w-6 items-center justify-center rounded-full border ${
                dark
                  ? 'border-white/10 bg-[#1A2033]/90 text-slate-300'
                  : 'border-indigo-200/70 bg-white/85 text-slate-600'
              }`}
            >
              <Wifi className="h-3 w-3" />
            </span>
          </div>
        )}

        {/* Interactive Elastic Grid Canvas */}
        <div
          ref={gridRef}
          onClick={() => onSelectWidget(null)}
          className="relative min-h-0 flex-1 select-none"
        >
          {/* Background Grid Guide Cells */}
          <div
            className="pointer-events-none absolute inset-0 grid gap-1.5"
            style={{
              gridTemplateColumns: `repeat(${canvas.cols}, minmax(0, 1fr))`,
              gridTemplateRows: `repeat(${canvas.rows}, minmax(0, 1fr))`,
            }}
          >
            {Array.from({ length: canvas.cols * canvas.rows }).map((_, idx) => (
              <div
                key={idx}
                className={`rounded-[10px] border border-dashed ${
                  dark ? 'border-white/8 bg-white/[0.015]' : 'border-indigo-400/18 bg-white/30'
                }`}
              />
            ))}
          </div>

          {/* Drag / Resize Landing Ghost */}
          {drag && (
            <div
              style={{
                left: `calc(${(drag.previewRect.x / canvas.cols) * 100}% + 2px)`,
                top: `calc(${(drag.previewRect.y / canvas.rows) * 100}% + 2px)`,
                width: `calc(${(drag.previewRect.w / canvas.cols) * 100}% - 4px)`,
                height: `calc(${(drag.previewRect.h / canvas.rows) * 100}% - 4px)`,
              }}
              className={`pointer-events-none absolute z-20 rounded-[16px] border-2 border-dashed transition-all duration-75 ${
                drag.valid
                  ? 'border-[#007AFF] bg-[#007AFF]/18'
                  : 'border-rose-500 bg-rose-500/20'
              }`}
            />
          )}

          {/* Placed Widgets (with live auto-reflow displacement preview) */}
          {canvas.widgets.map((w) => {
            const isSelected = w.id === selectedWidgetId;
            const isInteracting = drag?.widgetId === w.id;
            const live = displayedById.get(w.id) || w;
            const rect = { x: live.x, y: live.y, w: live.w, h: live.h };
            const meta = WIDGET_META_MAP[w.type];
            return (
              <div
                key={w.id}
                onPointerDown={(e) => beginInteraction(e, w, 'move')}
                onClick={(e) => {
                  e.stopPropagation();
                  onSelectWidget(w.id);
                }}
                style={{
                  left: `calc(${(rect.x / canvas.cols) * 100}% + 2px)`,
                  top: `calc(${(rect.y / canvas.rows) * 100}% + 2px)`,
                  width: `calc(${(rect.w / canvas.cols) * 100}% - 4px)`,
                  height: `calc(${(rect.h / canvas.rows) * 100}% - 4px)`,
                }}
                className={`group absolute cursor-grab transition-[left,top,width,height] duration-150 ease-out active:cursor-grabbing ${
                  isInteracting ? 'z-40' : isSelected ? 'z-30' : 'z-10'
                }`}
              >
                <div
                  className={`relative h-full w-full rounded-[16px] ${
                    isSelected
                      ? 'ring-2 ring-[#007AFF] ring-offset-1 ring-offset-transparent'
                      : 'hover:ring-1 hover:ring-[#007AFF]/50'
                  }`}
                >
                  <WidgetPreviewCard
                    widget={{ ...w, w: rect.w, h: rect.h }}
                    orientation={orientation}
                    dark={dark}
                    macroGroups={macroGroups}
                    pages={pages}
                    media={media}
                    volume={volume}
                    hud={hud}
                    windows={windows}
                  />

                  {/* Hover / Selected Floating Controls */}
                  {isSelected && (
                    <>
                      <div className="pointer-events-none absolute -top-2.5 left-1.5 rounded-full bg-[#007AFF] px-1.5 py-0.5 text-[8px] font-bold whitespace-nowrap text-white shadow">
                        {rect.w <= 1 ? `${rect.w}×${rect.h}` : `${meta.label} · ${rect.w}×${rect.h}`}
                      </div>
                      <button
                        type="button"
                        onClick={(e) => {
                          e.stopPropagation();
                          onDeleteWidget(w.id);
                        }}
                        aria-label="删除组件"
                        className="absolute -top-2 -right-2 inline-flex h-5 w-5 cursor-pointer items-center justify-center rounded-full bg-rose-500 text-white shadow hover:bg-rose-600"
                      >
                        <Trash2 className="h-2.5 w-2.5" />
                      </button>
                      {/* Bottom-Right Resize Handle */}
                      <div
                        onPointerDown={(e) => beginInteraction(e, w, 'resize')}
                        title="拖动调整大小"
                        className="absolute right-0.5 bottom-0.5 flex h-5 w-5 cursor-nwse-resize items-center justify-center rounded-br-[14px] rounded-tl-lg bg-[#007AFF] text-white shadow"
                      >
                        <svg viewBox="0 0 10 10" className="h-2.5 w-2.5 fill-none stroke-current stroke-[1.8]">
                          <path d="M2 8L8 2M5.5 8L8 5.5" strokeLinecap="round" />
                        </svg>
                      </div>
                    </>
                  )}
                </div>
              </div>
            );
          })}

          {canvas.widgets.length === 0 && (
            <div className="pointer-events-none absolute inset-0 flex items-center justify-center">
              <div className="rounded-2xl border border-dashed border-indigo-400/40 bg-white/60 px-4 py-2 text-[11px] font-medium text-slate-600 dark:bg-slate-900/60 dark:text-slate-300">
                空白画布 · 点击上方「添加组件」自由摆放
              </div>
            </div>
          )}
        </div>

        {/* Simulated Portrait Bottom Page Bar */}
        {!page.immersive && orientation === 'portrait' && (
          <div
            onWheel={handleHorizontalWheel}
            className={`no-scrollbar mt-1.5 flex h-8 shrink-0 items-center gap-1 overflow-x-auto overflow-y-hidden rounded-full border px-1 ${
              dark
                ? 'border-white/10 bg-[#1A2033]/90'
                : 'border-indigo-200/70 bg-white/85'
            }`}
          >
            {pages.map((p) => (
              <button
                key={p.id}
                type="button"
                onClick={() => onSelectPage(p.id)}
                className={`shrink-0 cursor-pointer rounded-full px-2.5 py-1 text-[9px] font-semibold transition ${
                  p.id === page.id
                    ? 'bg-indigo-500 text-white shadow-sm'
                    : 'opacity-70 hover:opacity-100'
                }`}
              >
                {p.name}
              </button>
            ))}
          </div>
        )}
      </div>
    </div>
  );
}
