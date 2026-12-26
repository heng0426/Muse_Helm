import { CloseButton, InputGroup } from '@heroui/react';
import {
  GlassInput,
  type GlassInputProps,
} from '@/components/liquid-glass/glass-input';
import { useUiStyle } from './ui-style';

export type AppInputProps = GlassInputProps;

export function AppInput({
  size = 'md',
  start,
  end,
  clearable = true,
  clearLabel = '清空',
  className = '',
  inputClassName = '',
  value,
  onValueChange,
  onChange,
  readOnly,
  disabled,
  placeholder,
  type,
  autoFocus,
  min,
  max,
  onKeyDown,
  onBlur,
  ...rest
}: AppInputProps) {
  const style = useUiStyle();
  if (style === 'glass') {
    return (
      <GlassInput
        size={size}
        start={start}
        end={end}
        clearable={clearable}
        clearLabel={clearLabel}
        className={className}
        inputClassName={inputClassName}
        value={value}
        onValueChange={onValueChange}
        onChange={onChange}
        readOnly={readOnly}
        disabled={disabled}
        placeholder={placeholder}
        type={type}
        autoFocus={autoFocus}
        min={min}
        max={max}
        onKeyDown={onKeyDown}
        onBlur={onBlur}
        {...rest}
      />
    );
  }

  const strValue = value === undefined || value === null ? '' : String(value);
  const showClear = clearable && !readOnly && !disabled && strValue.length > 0 && Boolean(onValueChange);
  const heightCls =
    size === 'sm' ? 'h-8 min-h-8 text-[13px]' : size === 'lg' ? 'h-11 min-h-11 text-[15px]' : 'h-9 min-h-9 text-sm';

  return (
    <InputGroup
      variant="secondary"
      fullWidth
      className={`${heightCls} ${className}`}
    >
      {start && <InputGroup.Prefix>{start}</InputGroup.Prefix>}
      <InputGroup.Input
        type={type}
        value={value}
        readOnly={readOnly}
        disabled={disabled}
        placeholder={placeholder}
        autoFocus={autoFocus}
        min={min}
        max={max}
        aria-label={rest['aria-label']}
        onKeyDown={onKeyDown}
        onBlur={onBlur}
        onChange={(e) => {
          onChange?.(e);
          onValueChange?.(e.target.value, {} as never);
        }}
        className={`h-full min-w-0 text-[13px] ${inputClassName}`}
      />
      {(end || showClear) && (
        <InputGroup.Suffix className="gap-1 pr-1.5">
          {end}
          {showClear && (
            <CloseButton
              aria-label={clearLabel}
              onPress={() => onValueChange?.('', {} as never)}
              className="size-5 min-w-5"
            />
          )}
        </InputGroup.Suffix>
      )}
    </InputGroup>
  );
}
