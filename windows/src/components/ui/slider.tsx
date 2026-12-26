import { Slider } from '@heroui/react';
import { useUiStyle } from './ui-style';

export interface AppSliderProps {
  'aria-label': string;
  min?: number;
  max?: number;
  step?: number;
  value: number;
  disabled?: boolean;
  onChange: (value: number) => void;
  onChangeEnd?: (value: number) => void;
  onPointerDown?: () => void;
  onPointerCancel?: () => void;
  className?: string;
}

export function AppSlider({
  'aria-label': ariaLabel,
  min = 0,
  max = 100,
  step = 1,
  value,
  disabled = false,
  onChange,
  onChangeEnd,
  onPointerDown,
  onPointerCancel,
  className = '',
}: AppSliderProps) {
  const style = useUiStyle();

  if (style === 'glass') {
    return (
      <input
        type="range"
        aria-label={ariaLabel}
        min={min}
        max={max}
        step={step}
        value={value}
        disabled={disabled}
        onPointerDown={onPointerDown}
        onChange={(e) => onChange(Number(e.target.value))}
        onPointerUp={(e) => onChangeEnd?.(Number(e.currentTarget.value))}
        onPointerCancel={onPointerCancel}
        className={`h-1.5 flex-1 cursor-pointer accent-[#007AFF] disabled:cursor-not-allowed disabled:opacity-45 ${className}`}
      />
    );
  }

  return (
    <Slider
      aria-label={ariaLabel}
      minValue={min}
      maxValue={max}
      step={step}
      value={value}
      isDisabled={disabled}
      onChange={(next) => {
        const v = Array.isArray(next) ? next[0] : next;
        onChange(v);
      }}
      onChangeEnd={(next) => {
        const v = Array.isArray(next) ? next[0] : next;
        onChangeEnd?.(v);
      }}
      className={`block flex-1 ${className}`}
    >
      <Slider.Track>
        <Slider.Fill />
        <Slider.Thumb />
      </Slider.Track>
    </Slider>
  );
}
