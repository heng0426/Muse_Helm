import { Switch as HeroSwitch } from '@heroui/react';
import {
  Switch as GlassSwitch,
  type SwitchProps,
} from '@/components/liquid-glass/controls/Switch';
import { useUiStyle } from './ui-style';

export type AppSwitchProps = SwitchProps;

export function AppSwitch({
  checked = false,
  onChange,
  label,
  description,
  size = 'md',
  labelSide = 'right',
  disabled = false,
  name,
  color,
  ...rest
}: AppSwitchProps) {
  const style = useUiStyle();
  if (style === 'glass') {
    return (
      <GlassSwitch
        checked={checked}
        onChange={onChange}
        label={label}
        description={description}
        size={size}
        labelSide={labelSide}
        disabled={disabled}
        name={name}
        color={color}
        {...rest}
      />
    );
  }

  return (
    <HeroSwitch
      size={size}
      isSelected={checked}
      onChange={onChange}
      isDisabled={disabled}
      name={name}
      aria-label={!label ? '切换开关' : undefined}
    >
      <HeroSwitch.Content
        className={`items-start gap-2.5 ${labelSide === 'left' ? 'flex-row-reverse' : ''}`}
      >
        <HeroSwitch.Control className="mt-0.5 shrink-0">
          <HeroSwitch.Thumb />
        </HeroSwitch.Control>
        {(label || description) && (
          <span className="flex flex-col text-left select-none">
            {label && (
              <span className="text-[13px] leading-snug font-medium text-foreground">
                {label}
              </span>
            )}
            {description && (
              <span className="text-[11.5px] leading-snug text-muted">
                {description}
              </span>
            )}
          </span>
        )}
      </HeroSwitch.Content>
    </HeroSwitch>
  );
}
