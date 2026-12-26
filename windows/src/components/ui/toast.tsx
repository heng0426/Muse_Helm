import { Toast, toast as heroToast } from '@heroui/react';
import {
  GlassToaster,
  toast as glassToast,
  type GlassToasterProps,
} from '@/components/liquid-glass/glass-toast';
import { getCurrentUiStyle, useUiStyle } from './ui-style';

type ToastMessage = string;

function notify(message: ToastMessage) {
  if (getCurrentUiStyle() === 'glass') {
    glassToast(message);
  } else {
    heroToast(message);
  }
}

notify.success = (message: ToastMessage) => {
  if (getCurrentUiStyle() === 'glass') {
    glassToast.success(message);
  } else {
    heroToast.success(message);
  }
};

notify.error = (message: ToastMessage) => {
  if (getCurrentUiStyle() === 'glass') {
    glassToast.error(message);
  } else {
    heroToast.danger(message);
  }
};

notify.info = (message: ToastMessage) => {
  if (getCurrentUiStyle() === 'glass') {
    glassToast.info(message);
  } else {
    heroToast.info(message);
  }
};

notify.warning = (message: ToastMessage) => {
  if (getCurrentUiStyle() === 'glass') {
    glassToast.warning(message);
  } else {
    heroToast.warning(message);
  }
};

export const toast = notify;

export function AppToaster(props: GlassToasterProps) {
  const style = useUiStyle();
  if (style === 'glass') {
    return <GlassToaster {...props} />;
  }
  return <Toast.Provider placement="bottom end" width={360} />;
}
