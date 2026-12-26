import { Tabs } from '@heroui/react';
import {
  GlassTabs,
  type GlassTabOption,
  type GlassTabsProps,
} from '@/components/liquid-glass/glass-tabs';
import { useUiStyle } from './ui-style';

export type TabOption<T extends string> = GlassTabOption<T>;

export interface AppTabsProps<T extends string> extends GlassTabsProps<T> {
  heroVariant?: 'primary' | 'secondary';
}

export function AppTabs<T extends string>({
  options,
  value,
  onValueChange,
  orientation = 'horizontal',
  size = 'md',
  heroVariant = 'primary',
  className = '',
  highlightClassName,
  ...rest
}: AppTabsProps<T>) {
  const style = useUiStyle();
  if (style === 'glass') {
    return (
      <GlassTabs
        options={options}
        value={value}
        onValueChange={onValueChange}
        orientation={orientation}
        size={size}
        highlightClassName={highlightClassName}
        className={className}
        {...rest}
      />
    );
  }

  const tabSizeCls =
    size === 'sm'
      ? 'h-7 px-3 text-[12.5px] gap-1.5 [&_svg]:size-3.5'
      : size === 'lg'
        ? 'h-10 px-4 text-sm gap-2 [&_svg]:size-4'
        : 'h-8 px-3.5 text-[13px] gap-1.5 [&_svg]:size-4';

  return (
    <Tabs
      selectedKey={value ?? undefined}
      onSelectionChange={(key) => {
        if (key !== null && key !== undefined) {
          onValueChange(String(key) as T);
        }
      }}
      orientation={orientation}
      variant={heroVariant}
      className={`w-auto ${className}`}
    >
      <Tabs.ListContainer>
        <Tabs.List
          aria-label={rest['aria-label']}
          className={size === 'sm' ? 'p-0.5' : undefined}
        >
          {options.map((o) => (
            <Tabs.Tab
              key={o.value}
              id={o.value}
              aria-label={o['aria-label']}
              className={`whitespace-nowrap [&_svg]:shrink-0 ${tabSizeCls}`}
            >
              {o.icon && <span className="flex items-center">{o.icon}</span>}
              {o.label !== undefined && o.label !== null && o.label !== '' && (
                <span>{o.label}</span>
              )}
              <Tabs.Indicator />
            </Tabs.Tab>
          ))}
        </Tabs.List>
      </Tabs.ListContainer>
    </Tabs>
  );
}
