import { useCallback, useEffect, useId, useLayoutEffect, useRef, useState, type CSSProperties, type ReactNode } from 'react';
import { createPortal } from 'react-dom';
import { Check, ChevronDown } from 'lucide-react';

export interface GlassSelectOption<T extends string = string> {
  value: T;
  label: string;
  dotClassName?: string;
  icon?: ReactNode;
}

interface GlassSelectProps<T extends string = string> {
  value: T;
  onValueChange: (value: T) => void;
  options: GlassSelectOption<T>[];
  placeholder?: string;
  'aria-label'?: string;
  className?: string;
  size?: 'sm' | 'md';
}

export function GlassSelect<T extends string = string>({
  value,
  onValueChange,
  options,
  placeholder = '请选择',
  'aria-label': ariaLabel,
  className = '',
  size = 'sm',
}: GlassSelectProps<T>) {
  const [open, setOpen] = useState(false);
  const [menuStyle, setMenuStyle] = useState<CSSProperties | null>(null);
  const [portalHost, setPortalHost] = useState<Element | null>(null);
  const [activeIdx, setActiveIdx] = useState(-1);
  const rootRef = useRef<HTMLDivElement>(null);
  const triggerRef = useRef<HTMLButtonElement>(null);
  const listRef = useRef<HTMLDivElement>(null);
  const listId = useId();

  const selected = options.find((o) => o.value === value);

  const updateMenuPosition = useCallback(() => {
    const trigger = triggerRef.current;
    if (!trigger) return;
    const rect = trigger.getBoundingClientRect();
    const estHeight = Math.min(options.length * 36 + 16, 240);
    const shouldOpenUp =
      window.innerHeight - rect.bottom < estHeight + 12 && rect.top > estHeight + 12;
    const width = Math.max(rect.width, 120);
    const left = Math.max(8, Math.min(rect.left, window.innerWidth - width - 8));
    setMenuStyle(
      shouldOpenUp
        ? {
            position: 'fixed',
            inset: 'auto',
            margin: 0,
            left,
            bottom: window.innerHeight - rect.top + 6,
            width,
            zIndex: 1200,
          }
        : {
            position: 'fixed',
            inset: 'auto',
            margin: 0,
            left,
            top: rect.bottom + 6,
            width,
            zIndex: 1200,
          },
    );
  }, [options.length]);

  const toggleOpen = () => {
    if (!open) {
      setPortalHost(rootRef.current?.closest('[popover], dialog') ?? document.body);
      updateMenuPosition();
      const idx = options.findIndex((o) => o.value === value);
      setActiveIdx(idx >= 0 ? idx : 0);
    }
    setOpen((prev) => !prev);
  };

  useLayoutEffect(() => {
    if (!open) return;
    updateMenuPosition();
    const el = listRef.current as
      | (HTMLDivElement & { showPopover?: () => void; hidePopover?: () => void })
      | null;
    if (!el) return;
    try {
      if (!el.matches(':popover-open')) {
        el.showPopover?.();
      }
    } catch {
      // Fallback safely if Popover API is unavailable
    }
    return () => {
      try {
        if (el.matches(':popover-open')) {
          el.hidePopover?.();
        }
      } catch {
        // ignore
      }
    };
  }, [open, portalHost, updateMenuPosition]);

  useEffect(() => {
    if (!open) return;
    const onPointerDown = (e: PointerEvent) => {
      const target = e.target as Node;
      if (
        rootRef.current &&
        !rootRef.current.contains(target) &&
        (!listRef.current || !listRef.current.contains(target))
      ) {
        setOpen(false);
      }
    };
    const onScrollOrResize = (e: Event) => {
      if (listRef.current && e.target instanceof Node && listRef.current.contains(e.target)) {
        return;
      }
      updateMenuPosition();
    };
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        e.preventDefault();
        e.stopPropagation();
        setOpen(false);
        triggerRef.current?.focus();
      } else if (e.key === 'ArrowDown') {
        e.preventDefault();
        setActiveIdx((i) => (i + 1) % Math.max(1, options.length));
      } else if (e.key === 'ArrowUp') {
        e.preventDefault();
        setActiveIdx((i) => (i - 1 + options.length) % Math.max(1, options.length));
      } else if (e.key === 'Enter' && activeIdx >= 0 && options[activeIdx]) {
        e.preventDefault();
        onValueChange(options[activeIdx].value);
        setOpen(false);
        triggerRef.current?.focus();
      }
    };
    document.addEventListener('pointerdown', onPointerDown, true);
    window.addEventListener('keydown', onKeyDown, true);
    window.addEventListener('resize', onScrollOrResize);
    window.addEventListener('scroll', onScrollOrResize, true);
    return () => {
      document.removeEventListener('pointerdown', onPointerDown, true);
      window.removeEventListener('keydown', onKeyDown, true);
      window.removeEventListener('resize', onScrollOrResize);
      window.removeEventListener('scroll', onScrollOrResize, true);
    };
  }, [open, activeIdx, options, onValueChange, updateMenuPosition]);

  const heightCls = size === 'md' ? 'h-10 px-4 text-[13px]' : 'h-8 px-3.5 text-[12.5px]';

  return (
    <div ref={rootRef} className={`relative w-full ${className}`}>
      <button
        ref={triggerRef}
        type="button"
        role="combobox"
        aria-expanded={open}
        aria-controls={listId}
        aria-label={ariaLabel}
        onClick={toggleOpen}
        className={`flex w-full cursor-pointer items-center justify-between gap-2 rounded-full border border-black/10 bg-white/75 font-medium text-[var(--text-primary)] shadow-[0_1px_2px_rgba(15,23,42,0.05),inset_0_1px_0_rgba(255,255,255,0.65)] backdrop-blur-md transition-all duration-150 hover:border-black/15 hover:bg-white/92 focus-visible:ring-2 focus-visible:ring-[#3291FF] dark:border-white/15 dark:bg-white/10 dark:shadow-[0_1px_3px_rgba(0,0,0,0.25),inset_0_1px_0_rgba(255,255,255,0.12)] dark:hover:border-white/25 dark:hover:bg-white/15 ${heightCls}`}
      >
        <span className="flex min-w-0 items-center gap-2 truncate">
          {selected?.dotClassName && (
            <span className={`h-2.5 w-2.5 shrink-0 rounded-full ${selected.dotClassName}`} />
          )}
          {selected?.icon && (
            <span className="flex shrink-0 items-center opacity-75 [&_svg]:size-3.5">
              {selected.icon}
            </span>
          )}
          <span className="truncate">{selected ? selected.label : placeholder}</span>
        </span>
        <ChevronDown
          className={`h-3.5 w-3.5 shrink-0 text-[var(--text-muted)] transition-transform duration-200 ${
            open ? 'rotate-180 text-[var(--accent)]' : ''
          }`}
        />
      </button>

      {open &&
        menuStyle &&
        createPortal(
          <div
            ref={listRef}
            id={listId}
            role="listbox"
            popover="manual"
            style={menuStyle}
            className="m-0 max-h-60 overflow-x-hidden overflow-y-auto rounded-2xl border border-black/10 bg-white/95 p-1.5 text-[var(--text-primary)] shadow-[0_18px_46px_rgba(15,23,42,0.16),0_3px_10px_rgba(15,23,42,0.06)] backdrop-blur-2xl dark:border-white/15 dark:bg-[#192132]/96 dark:shadow-[0_20px_54px_rgba(0,0,0,0.5)]"
          >
            {options.map((opt, idx) => {
              const isSelected = opt.value === value;
              const isActive = idx === activeIdx;
              return (
                <button
                  key={opt.value}
                  type="button"
                  role="option"
                  aria-selected={isSelected}
                  onMouseEnter={() => setActiveIdx(idx)}
                  onClick={() => {
                    onValueChange(opt.value);
                    setOpen(false);
                  }}
                  className={`flex w-full cursor-pointer items-center justify-between gap-2 rounded-xl px-2.5 py-2 text-left text-[12.5px] transition-colors ${
                    isSelected
                      ? 'bg-[var(--accent-soft)] font-semibold text-[var(--accent)]'
                      : isActive
                        ? 'bg-black/6 text-[var(--text-primary)] dark:bg-white/10'
                        : 'text-[var(--text-primary)] hover:bg-black/5 dark:hover:bg-white/8'
                  }`}
                >
                  <span className="flex min-w-0 items-center gap-2 truncate">
                    {opt.dotClassName && (
                      <span className={`h-2.5 w-2.5 shrink-0 rounded-full ${opt.dotClassName}`} />
                    )}
                    {opt.icon && (
                      <span className="flex shrink-0 items-center opacity-75 [&_svg]:size-3.5">
                        {opt.icon}
                      </span>
                    )}
                    <span className="truncate">{opt.label}</span>
                  </span>
                  {isSelected && <Check className="h-3.5 w-3.5 shrink-0 text-[var(--accent)]" />}
                </button>
              );
            })}
          </div>,
          portalHost || document.body,
        )}
    </div>
  );
}
