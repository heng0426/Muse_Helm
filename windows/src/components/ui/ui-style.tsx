import { createContext, useContext, useLayoutEffect, type ReactNode } from 'react';
import type { UiStyle } from '@/types';

let currentUiStyle: UiStyle = 'heroui';

export function getCurrentUiStyle(): UiStyle {
  return currentUiStyle;
}

export function setDocumentUiStyle(style: UiStyle) {
  currentUiStyle = style;
  const root = document.documentElement;
  root.setAttribute('data-ui-style', style);
  try {
    localStorage.setItem('musehelm_ui_style', style);
  } catch {
    // ignore storage errors
  }
}

const UiStyleContext = createContext<UiStyle>('heroui');

export function UiStyleProvider({
  style,
  children,
}: {
  style: UiStyle;
  children: ReactNode;
}) {
  currentUiStyle = style;
  useLayoutEffect(() => {
    setDocumentUiStyle(style);
  }, [style]);

  return <UiStyleContext.Provider value={style}>{children}</UiStyleContext.Provider>;
}

export function useUiStyle(): UiStyle {
  return useContext(UiStyleContext);
}
