import { toast as heroToast } from '@heroui/react';
import { toast as glassToast } from '@/components/liquid-glass/glass-toast';
import type { UiStyle } from '@/types';

let currentUiStyle: UiStyle = 'heroui';

export function setDocumentUiStyle(style: UiStyle) {
  currentUiStyle = style;
  document.documentElement.setAttribute('data-ui-style', style);
  try {
    localStorage.setItem('musehelm_ui_style', style);
  } catch {
    // ignore storage failures
  }
}

export function getCurrentUiStyle(): UiStyle {
  return currentUiStyle;
}

export const notify = {
  success(message: string) {
    if (currentUiStyle === 'glass') {
      glassToast.success(message);
    } else {
      heroToast.success(message, { timeout: 2600 });
    }
  },
  error(message: string) {
    if (currentUiStyle === 'glass') {
      glassToast.error(message);
    } else {
      heroToast.danger(message, { timeout: 3800 });
    }
  },
  info(message: string) {
    if (currentUiStyle === 'glass') {
      glassToast.info(message);
    } else {
      heroToast.info(message, { timeout: 2800 });
    }
  },
  warning(message: string) {
    if (currentUiStyle === 'glass') {
      glassToast.info(message);
    } else {
      heroToast.warning(message, { timeout: 3200 });
    }
  },
};
