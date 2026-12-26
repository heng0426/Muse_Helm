import type { ReactNode } from 'react';
import { Card, Chip, ProgressBar, type ChipProps, type ProgressBarProps } from '@heroui/react';
import { useUiStyle } from './ui-style';

export function AppCard({
  children,
  className = '',
  variant = 'default',
}: {
  children: ReactNode;
  className?: string;
  variant?: 'default' | 'secondary' | 'tertiary';
}) {
  const style = useUiStyle();
  if (style === 'glass') {
    return (
      <div
        className={`rounded-2xl border border-[var(--hairline)] bg-[var(--surface-card)] ${className}`}
      >
        {children}
      </div>
    );
  }

  return (
    <Card variant={variant} className={`rounded-2xl ${className}`}>
      {children}
    </Card>
  );
}

export function AppChip({
  children,
  color = 'default',
  size = 'sm',
  variant = 'soft',
  className = '',
}: {
  children: ReactNode;
  color?: ChipProps['color'];
  size?: ChipProps['size'];
  variant?: ChipProps['variant'];
  className?: string;
}) {
  const style = useUiStyle();
  if (style === 'glass') {
    const glassTone: Record<NonNullable<ChipProps['color']>, string> = {
      accent: 'bg-[var(--accent-soft)] text-[var(--accent)]',
      success: 'bg-emerald-500/15 text-emerald-600 dark:text-emerald-400',
      warning: 'bg-amber-500/15 text-amber-600 dark:text-amber-400',
      danger: 'bg-rose-500/15 text-rose-600 dark:text-rose-400',
      default: 'bg-slate-500/12 text-[var(--text-muted)]',
    };
    return (
      <span
        className={`inline-flex items-center gap-1.5 rounded-full px-2.5 py-0.5 text-[11px] font-medium ${glassTone[color ?? 'default']} ${className}`}
      >
        {children}
      </span>
    );
  }

  return (
    <Chip color={color} size={size} variant={variant} className={className}>
      {children}
    </Chip>
  );
}

export function AppProgressBar({
  'aria-label': ariaLabel,
  value,
  isIndeterminate = false,
  color = 'accent',
  size = 'sm',
  className = '',
}: {
  'aria-label': string;
  value?: number;
  isIndeterminate?: boolean;
  color?: ProgressBarProps['color'];
  size?: ProgressBarProps['size'];
  className?: string;
}) {
  const style = useUiStyle();
  if (style === 'glass') {
    const pct = Math.min(100, Math.max(0, value ?? 0));
    const fillCls =
      color === 'success'
        ? 'bg-emerald-500 dark:bg-emerald-400'
        : color === 'danger'
          ? 'bg-rose-500'
          : 'bg-[#007AFF] dark:bg-[#0A84FF]';
    return (
      <div
        role="progressbar"
        aria-label={ariaLabel}
        className={`h-1.5 w-full overflow-hidden rounded-full bg-black/10 dark:bg-white/10 ${className}`}
      >
        {isIndeterminate ? (
          <div className={`h-full w-2/5 animate-pulse rounded-full ${fillCls}`} />
        ) : (
          <div
            className={`h-full rounded-full transition-[width] duration-150 ease-out ${fillCls}`}
            style={{ width: `${pct}%` }}
          />
        )}
      </div>
    );
  }

  return (
    <ProgressBar
      aria-label={ariaLabel}
      value={isIndeterminate ? undefined : value}
      isIndeterminate={isIndeterminate}
      color={color}
      size={size}
      className={`w-full ${className}`}
    >
      <ProgressBar.Track>
        <ProgressBar.Fill />
      </ProgressBar.Track>
    </ProgressBar>
  );
}
