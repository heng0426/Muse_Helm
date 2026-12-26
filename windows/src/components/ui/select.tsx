import { ListBox, Select } from '@heroui/react';
import {
  GlassSelect,
  type GlassSelectOption,
} from '@/components/GlassSelect';
import { useUiStyle } from './ui-style';

export type SelectOption<T extends string = string> = GlassSelectOption<T>;

export interface AppSelectProps<T extends string = string> {
  value: T;
  onValueChange: (value: T) => void;
  options: SelectOption<T>[];
  placeholder?: string;
  'aria-label'?: string;
  className?: string;
  size?: 'sm' | 'md';
}

export function AppSelect<T extends string = string>({
  value,
  onValueChange,
  options,
  placeholder = '请选择',
  'aria-label': ariaLabel,
  className = '',
  size = 'sm',
}: AppSelectProps<T>) {
  const style = useUiStyle();
  if (style === 'glass') {
    return (
      <GlassSelect
        value={value}
        onValueChange={onValueChange}
        options={options}
        placeholder={placeholder}
        aria-label={ariaLabel}
        className={className}
        size={size}
      />
    );
  }

  const triggerCls =
    size === 'md'
      ? 'h-10 min-h-10 px-3.5 text-[13px]'
      : 'h-8 min-h-8 px-3 text-[12.5px]';

  return (
    <Select
      aria-label={ariaLabel || placeholder}
      placeholder={placeholder}
      fullWidth
      variant="secondary"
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
                  <span
                    className={`h-2.5 w-2.5 shrink-0 rounded-full ${opt.dotClassName}`}
                  />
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
