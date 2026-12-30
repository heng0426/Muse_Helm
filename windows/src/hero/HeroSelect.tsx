import type { ReactNode } from 'react';
import { ListBox, Select } from '@heroui/react';

export interface HeroSelectOption<T extends string = string> {
  value: T;
  label: string;
  dotClassName?: string;
  icon?: ReactNode;
}

interface HeroSelectProps<T extends string = string> {
  value: T;
  onValueChange: (value: T) => void;
  options: HeroSelectOption<T>[];
  placeholder?: string;
  'aria-label'?: string;
  className?: string;
  size?: 'sm' | 'md';
  variant?: 'primary' | 'secondary';
}

export function HeroSelect<T extends string = string>({
  value,
  onValueChange,
  options,
  placeholder = '请选择',
  'aria-label': ariaLabel,
  className = '',
  size = 'sm',
  variant = 'secondary',
}: HeroSelectProps<T>) {
  const triggerCls =
    size === 'md'
      ? 'h-10 min-h-10 px-3.5 text-[13px]'
      : 'h-8.5 min-h-8.5 px-3 text-[12.5px]';

  return (
    <Select
      aria-label={ariaLabel || placeholder}
      placeholder={placeholder}
      fullWidth
      variant={variant}
      value={value}
      onChange={(next) => {
        if (next !== null && next !== undefined) {
          onValueChange(String(next) as T);
        }
      }}
      className={className}
    >
      <Select.Trigger className={triggerCls}>
        <Select.Value className="flex min-w-0 items-center gap-2 truncate" />
        <Select.Indicator />
      </Select.Trigger>
      <Select.Popover>
        <ListBox>
          {options.map((opt) => (
            <ListBox.Item key={opt.value} id={opt.value} textValue={opt.label}>
              <span className="flex min-w-0 items-center gap-2 truncate">
                {opt.dotClassName && (
                  <span className={`size-2 shrink-0 rounded-full ${opt.dotClassName}`} />
                )}
                {opt.icon && (
                  <span className="flex shrink-0 items-center opacity-75 [&_svg]:size-3.5">
                    {opt.icon}
                  </span>
                )}
                <span className="truncate">{opt.label}</span>
              </span>
              <ListBox.ItemIndicator />
            </ListBox.Item>
          ))}
        </ListBox>
      </Select.Popover>
    </Select>
  );
}
