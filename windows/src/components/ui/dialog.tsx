import { createContext, useContext, type ReactNode } from 'react';
import { AlertDialog, Modal } from '@heroui/react';
import {
  GlassDialog,
  GlassDialogContent,
  GlassDialogDescription,
  GlassDialogFooter,
  GlassDialogIcon,
  GlassDialogTitle,
} from '@/components/liquid-glass/glass-dialog';
import { useUiStyle } from './ui-style';

interface DialogCtxValue {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  alert: boolean;
}

const DialogCtx = createContext<DialogCtxValue | null>(null);

export interface AppDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  alert?: boolean;
  children?: ReactNode;
}

export function AppDialog({
  open,
  onOpenChange,
  alert = false,
  children,
}: AppDialogProps) {
  const style = useUiStyle();
  if (style === 'glass') {
    return (
      <GlassDialog alert={alert} open={open} onOpenChange={onOpenChange}>
        {children}
      </GlassDialog>
    );
  }

  return (
    <DialogCtx.Provider value={{ open, onOpenChange, alert }}>
      {children}
    </DialogCtx.Provider>
  );
}

export function AppDialogContent({
  children,
  className = '',
}: {
  children?: ReactNode;
  className?: string;
}) {
  const style = useUiStyle();
  const ctx = useContext(DialogCtx);

  if (style === 'glass') {
    return <GlassDialogContent className={className}>{children}</GlassDialogContent>;
  }

  if (!ctx) return null;

  const hasCustomWidth = /\bw-\[|\bmax-w-/.test(className);
  const widthOverride = hasCustomWidth
    ? 'max-w-none'
    : ctx.alert
      ? 'w-[min(22rem,calc(100vw-2rem))] max-w-none'
      : 'w-[min(28rem,calc(100vw-2rem))] max-w-none';

  if (ctx.alert) {
    return (
      <AlertDialog.Backdrop
        isOpen={ctx.open}
        onOpenChange={ctx.onOpenChange}
        isDismissable={false}
        isKeyboardDismissDisabled
        variant="blur"
      >
        <AlertDialog.Container placement="center">
          <AlertDialog.Dialog className={`flex flex-col gap-4 ${widthOverride} ${className}`}>
            {children}
          </AlertDialog.Dialog>
        </AlertDialog.Container>
      </AlertDialog.Backdrop>
    );
  }

  return (
    <Modal.Backdrop
      isOpen={ctx.open}
      onOpenChange={ctx.onOpenChange}
      variant="blur"
    >
      <Modal.Container placement="center" scroll="inside">
        <Modal.Dialog className={`flex flex-col gap-4 ${widthOverride} ${className}`}>
          <Modal.CloseTrigger />
          {children}
        </Modal.Dialog>
      </Modal.Container>
    </Modal.Backdrop>
  );
}

export function AppDialogTitle({
  children,
  className = '',
}: {
  children?: ReactNode;
  className?: string;
}) {
  const style = useUiStyle();
  const ctx = useContext(DialogCtx);
  if (style === 'glass') {
    return <GlassDialogTitle className={className}>{children}</GlassDialogTitle>;
  }
  if (ctx?.alert) {
    return (
      <AlertDialog.Heading className={`text-[17px] font-semibold ${className}`}>
        {children}
      </AlertDialog.Heading>
    );
  }
  return (
    <Modal.Heading className={`pr-7 text-[17px] font-semibold ${className}`}>
      {children}
    </Modal.Heading>
  );
}

export function AppDialogDescription({
  children,
  className = '',
}: {
  children?: ReactNode;
  className?: string;
}) {
  const style = useUiStyle();
  if (style === 'glass') {
    return <GlassDialogDescription className={className}>{children}</GlassDialogDescription>;
  }
  return <p className={`text-[13px] text-muted ${className}`}>{children}</p>;
}

export function AppDialogIcon({
  children,
  className = '',
}: {
  children?: ReactNode;
  className?: string;
}) {
  const style = useUiStyle();
  const ctx = useContext(DialogCtx);
  if (style === 'glass') {
    return <GlassDialogIcon className={className}>{children}</GlassDialogIcon>;
  }
  if (ctx?.alert) {
    return (
      <AlertDialog.Icon className={`bg-default text-foreground [&_svg]:size-5 ${className}`}>
        {children}
      </AlertDialog.Icon>
    );
  }
  return (
    <Modal.Icon className={`bg-default text-foreground [&_svg]:size-5 ${className}`}>
      {children}
    </Modal.Icon>
  );
}

export function AppDialogFooter({
  children,
  stack = false,
  className = '',
}: {
  children?: ReactNode;
  stack?: boolean;
  className?: string;
}) {
  const style = useUiStyle();
  const ctx = useContext(DialogCtx);
  if (style === 'glass') {
    return (
      <GlassDialogFooter stack={stack} className={className}>
        {children}
      </GlassDialogFooter>
    );
  }
  const layoutCls = stack ? 'flex flex-col gap-2' : 'flex items-center justify-end gap-2';
  if (ctx?.alert) {
    return <AlertDialog.Footer className={`${layoutCls} ${className}`}>{children}</AlertDialog.Footer>;
  }
  return <Modal.Footer className={`${layoutCls} ${className}`}>{children}</Modal.Footer>;
}
