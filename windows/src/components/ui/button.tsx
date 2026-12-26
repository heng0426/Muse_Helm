import { Children, cloneElement, isValidElement } from 'react';
import {
  BUTTON_GROUP_CHILD,
  Button,
  ButtonGroup,
  type ButtonGroupProps,
  type ButtonProps,
} from '@heroui/react';
import {
  GlassButton,
  type GlassButtonProps,
} from '@/components/liquid-glass/glass-button';
import {
  GlassButtonGroup,
  GlassButtonGroupItem,
  GlassButtonGroupSeparator,
  type GlassButtonGroupItemProps,
  type GlassButtonGroupProps,
} from '@/components/liquid-glass/glass-button-group';
import { useUiStyle } from './ui-style';

export interface AppButtonProps extends GlassButtonProps {
  /** Explicit HeroUI button variant override when in HeroUI mode. */
  heroVariant?: ButtonProps['variant'];
}

function inferHeroVariant(
  material: GlassButtonProps['material'],
  className: string,
  hasChildren: boolean,
): { variant: NonNullable<ButtonProps['variant']>; cleanedClassName: string } {
  const stripGlassTint = (cls: string) =>
    cls
      .replace(/\b(?:dark:)?bg-\[#007AFF\]\b/gi, '')
      .replace(/\b(?:dark:)?bg-\[#0A84FF\]\b/gi, '')
      .replace(/\b(?:dark:)?bg-\[#0088ff\]\b/gi, '')
      .replace(/\b(?:dark:)?bg-\[#0091ff\]\b/gi, '')
      .replace(/\b(?:dark:)?bg-rose-500\b/g, '')
      .replace(/\btext-white\b/g, '')
      .replace(/\s+/g, ' ')
      .trim();

  if (material === 'tinted') {
    if (/\bbg-(?:rose|red)-/.test(className)) {
      return { variant: 'danger', cleanedClassName: stripGlassTint(className) };
    }
    if (/\bbg-amber-/.test(className)) {
      return { variant: 'primary', cleanedClassName: className };
    }
    return { variant: 'primary', cleanedClassName: stripGlassTint(className) };
  }

  return {
    variant: hasChildren ? 'secondary' : 'tertiary',
    cleanedClassName: className,
  };
}

export function AppButton({
  heroVariant,
  children,
  material = 'clear',
  size = 'md',
  icon,
  iconPosition = 'end',
  className = '',
  disabled,
  onClick,
  type = 'button',
  ...rest
}: AppButtonProps) {
  const style = useUiStyle();
  if (style === 'glass') {
    return (
      <GlassButton
        material={material}
        size={size}
        icon={icon}
        iconPosition={iconPosition}
        className={className}
        disabled={disabled}
        onClick={onClick}
        type={type}
        {...rest}
      >
        {children}
      </GlassButton>
    );
  }

  const hasChildren =
    children !== undefined && children !== null && children !== '' && children !== false;
  const isIconOnly = !hasChildren && Boolean(icon);
  const inferred = inferHeroVariant(material, className, hasChildren);
  const variant = heroVariant ?? inferred.variant;
  const finalClass = heroVariant ? className : inferred.cleanedClassName;
  const heroSize: ButtonProps['size'] = size === 'xl' ? 'lg' : size;
  const iconCls =
    heroSize === 'sm' ? '[&_svg]:size-3.5' : heroSize === 'lg' ? '[&_svg]:size-[18px]' : '[&_svg]:size-4';

  const {
    // Strip liquid-glass specific props not applicable to HeroUI Button
    tint: _tint,
    pull: _pull,
    asChild: _asChild,
    tempo: _tempo,
    onPointerDown: _onPointerDown,
    ...ariaRest
  } = rest as Record<string, unknown>;

  return (
    <Button
      type={type}
      size={heroSize}
      variant={variant}
      isIconOnly={isIconOnly}
      isDisabled={disabled}
      onPress={
        onClick
          ? (e) => {
              (onClick as unknown as (ev: unknown) => void)(e);
            }
          : undefined
      }
      className={`shrink-0 ${iconCls} ${finalClass}`}
      aria-label={ariaRest['aria-label'] as string | undefined}
    >
      {icon && iconPosition === 'start' && icon}
      {children}
      {icon && iconPosition === 'end' && icon}
    </Button>
  );
}

export interface AppButtonGroupProps extends GlassButtonGroupProps {
  heroVariant?: ButtonGroupProps['variant'];
}

export function AppButtonGroup({
  heroVariant = 'tertiary',
  children,
  size = 'md',
  orientation = 'horizontal',
  className = '',
  disabled,
  ...rest
}: AppButtonGroupProps) {
  const style = useUiStyle();
  if (style === 'glass') {
    return (
      <GlassButtonGroup
        size={size}
        orientation={orientation}
        className={className}
        disabled={disabled}
        {...rest}
      >
        {children}
      </GlassButtonGroup>
    );
  }

  // In HeroUI ButtonGroup, separators live inside the following button so
  // :first-child and :last-child pill radii apply cleanly to the outer buttons.
  const rawChildren = Children.toArray(children);
  const heroChildren: typeof rawChildren = [];
  let pendingSep = false;
  for (const child of rawChildren) {
    if (isValidElement(child) && child.type === AppButtonGroupSeparator) {
      pendingSep = true;
      continue;
    }
    if (pendingSep && isValidElement<{ showLeadingSeparator?: boolean }>(child)) {
      heroChildren.push(cloneElement(child, { showLeadingSeparator: true }));
      pendingSep = false;
    } else {
      heroChildren.push(child);
    }
  }

  return (
    <ButtonGroup
      size={size}
      variant={heroVariant}
      orientation={orientation}
      isDisabled={disabled}
      aria-label={rest['aria-label']}
      className={className}
    >
      {heroChildren}
    </ButtonGroup>
  );
}

export function AppButtonGroupItem({
  children,
  className = '',
  disabled,
  onClick,
  type = 'button',
  showLeadingSeparator = false,
  ...rest
}: GlassButtonGroupItemProps & {
  showLeadingSeparator?: boolean;
  [BUTTON_GROUP_CHILD]?: boolean;
}) {
  const style = useUiStyle();
  if (style === 'glass') {
    const { [BUTTON_GROUP_CHILD]: _childFlag, ...glassRest } = rest;
    return (
      <GlassButtonGroupItem
        className={className}
        disabled={disabled}
        onClick={onClick}
        type={type}
        {...glassRest}
      >
        {children}
      </GlassButtonGroupItem>
    );
  }

  return (
    <Button
      type={type}
      isIconOnly
      isDisabled={disabled}
      aria-label={rest['aria-label']}
      {...{ [BUTTON_GROUP_CHILD]: rest[BUTTON_GROUP_CHILD] ?? true }}
      onPress={
        onClick
          ? (e) => {
              (onClick as unknown as (ev: unknown) => void)(e);
            }
          : undefined
      }
      className={`relative [&_svg]:size-3.5 ${className}`}
    >
      {showLeadingSeparator && <ButtonGroup.Separator />}
      {children}
    </Button>
  );
}

export function AppButtonGroupSeparator({ className = '' }: { className?: string }) {
  const style = useUiStyle();
  if (style === 'glass') {
    return <GlassButtonGroupSeparator className={className} />;
  }
  return null;
}
