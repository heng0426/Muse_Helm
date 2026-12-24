import { useEffect, useState } from 'react';
import { getCurrentWindow } from '@tauri-apps/api/window';
import {
  Clipboard,
  Copy,
  LayoutGrid,
  Mic,
  Minus,
  Radio,
  Settings,
  SlidersHorizontal,
  Square,
  X,
} from 'lucide-react';
import appIconUrl from '../../src-tauri/icons/128x128.png';
import {
  GlassButtonGroup,
  GlassButtonGroupItem,
  GlassButtonGroupSeparator,
} from '@/components/liquid-glass/glass-button-group';
import { GlassTabs } from '@/components/liquid-glass/glass-tabs';

export type NavTab = 'connect' | 'layout' | 'clipboard' | 'voice' | 'media' | 'settings';

interface TitleBarProps {
  activeTab: NavTab;
  onTabChange: (tab: NavTab) => void;
  onlineCount: number;
  fileBadgeCount?: number;
  hasUpdateBadge?: boolean;
}

export function TitleBar({
  activeTab,
  onTabChange,
  onlineCount,
  fileBadgeCount = 0,
  hasUpdateBadge = false,
}: TitleBarProps) {
  const [maximized, setMaximized] = useState(false);

  useEffect(() => {
    const win = getCurrentWindow();
    void win.isMaximized().then(setMaximized).catch(() => {});
    let unlisten: (() => void) | undefined;
    void win
      .onResized(() => {
        void win.isMaximized().then(setMaximized).catch(() => {});
      })
      .then((fn) => {
        unlisten = fn;
      });
    return () => {
      unlisten?.();
    };
  }, []);

  const handleMinimize = () => void getCurrentWindow().minimize();
  const handleToggleMax = () => void getCurrentWindow().toggleMaximize();
  const handleClose = () => void getCurrentWindow().close();

  return (
    <header className="flex h-14 shrink-0 items-center justify-between gap-3 border-b border-[var(--hairline)] bg-[var(--bg-sidebar)] px-4">
      <div
        data-tauri-drag-region
        className="flex shrink-0 items-center gap-2.5 select-none"
      >
        <img
          src={appIconUrl}
          alt="Muse Helm"
          draggable={false}
          className="pointer-events-none h-7 w-7 shrink-0 object-contain"
        />
        <span
          data-tauri-drag-region
          className="text-[14px] font-semibold tracking-[-0.015em] text-[var(--text-primary)]"
        >
          Muse Helm
        </span>
        <span
          data-tauri-drag-region
          className={`inline-flex items-center gap-1.5 rounded-full px-2 py-0.5 text-[11px] font-medium ${
            onlineCount > 0
              ? 'bg-emerald-500/15 text-emerald-600 dark:text-emerald-400'
              : 'bg-slate-500/12 text-[var(--text-muted)]'
          }`}
        >
          <span
            className={`h-1.5 w-1.5 rounded-full ${
              onlineCount > 0
                ? 'bg-emerald-500 shadow-[0_0_6px_rgba(16,185,129,0.65)]'
                : 'bg-slate-400'
            }`}
          />
          {onlineCount > 0 ? `${onlineCount} 台在线` : '待连接'}
        </span>
      </div>

      <div data-tauri-drag-region className="flex flex-1 items-center justify-center">
        <GlassTabs<NavTab>
          aria-label="主功能导航"
          size="sm"
          value={activeTab}
          onValueChange={onTabChange}
          highlightClassName="bg-white dark:bg-[#232B3B]"
          options={[
            { value: 'connect', label: '连接', icon: <Radio /> },
            { value: 'layout', label: '页面与布局', icon: <LayoutGrid /> },
            {
              value: 'clipboard',
              label: fileBadgeCount > 0 ? `剪贴板·文件 (${fileBadgeCount})` : '剪贴板·文件',
              icon: <Clipboard />,
            },
            { value: 'voice', label: '语音识别', icon: <Mic /> },
            { value: 'media', label: '媒体混音', icon: <SlidersHorizontal /> },
            {
              value: 'settings',
              label: (
                <span className="inline-flex items-center gap-1.5">
                  设置
                  {hasUpdateBadge && (
                    <span
                      aria-hidden
                      className="h-1.5 w-1.5 rounded-full bg-rose-500 shadow-[0_0_6px_rgba(244,63,94,0.75)]"
                    />
                  )}
                </span>
              ),
              icon: <Settings />,
            },
          ]}
        />
      </div>

      <div className="flex shrink-0 items-center">
        <GlassButtonGroup size="sm" material="clear" aria-label="窗口控制">
          <GlassButtonGroupItem
            onClick={handleMinimize}
            aria-label="最小化"
            className="px-2.5"
          >
            <Minus />
          </GlassButtonGroupItem>
          <GlassButtonGroupItem
            onClick={handleToggleMax}
            aria-label={maximized ? '还原窗口' : '最大化窗口'}
            className="px-2.5"
          >
            {maximized ? <Copy /> : <Square />}
          </GlassButtonGroupItem>
          <GlassButtonGroupSeparator />
          <GlassButtonGroupItem
            onClick={handleClose}
            aria-label="隐藏到托盘或关闭"
            className="px-2.5 text-rose-600 hover:text-rose-700 dark:text-rose-400 dark:hover:text-rose-300"
          >
            <X />
          </GlassButtonGroupItem>
        </GlassButtonGroup>
      </div>
    </header>
  );
}
