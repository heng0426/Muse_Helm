import { useCallback, useEffect, useRef, useState } from 'react';
import { invoke } from '@tauri-apps/api/core';
import { listen } from '@tauri-apps/api/event';
import { setGlassTempo } from '@/components/liquid-glass/engine';
import { GlassToaster, toast } from '@/components/liquid-glass/glass-toast';
import { TitleBar, type NavTab } from '@/components/TitleBar';
import { ConnectView } from '@/components/ConnectView';
import { ClipboardView } from '@/components/ClipboardView';
import { LayoutStudioView } from '@/components/layout/LayoutStudioView';
import { VoiceView } from '@/components/VoiceView';
import { MediaView } from '@/components/MediaView';
import { SettingsView } from '@/components/SettingsView';
import type { AdbTunnelResult, AsrConfig, ClipboardConfig, DashboardPayload } from '@/types';

setGlassTempo('quick');

function applyTheme(mode: 'system' | 'light' | 'dark') {
  const root = document.documentElement;
  if (mode === 'dark') {
    root.classList.add('dark');
  } else if (mode === 'light') {
    root.classList.remove('dark');
  } else {
    const prefersDark = window.matchMedia('(prefers-color-scheme: dark)').matches;
    root.classList.toggle('dark', prefersDark);
  }
}

export function App() {
  const [activeTab, setActiveTab] = useState<NavTab>('connect');
  const [data, setData] = useState<DashboardPayload | null>(null);
  const lastThemeRef = useRef<string | null>(null);
  const activeTabRef = useRef<NavTab>(activeTab);
  activeTabRef.current = activeTab;
  const lastRenderKeyRef = useRef<string>('');
  const fetchSeqRef = useRef(0);

  const fetchState = useCallback(async () => {
    const seq = ++fetchSeqRef.current;
    try {
      const payload = await invoke<DashboardPayload>('get_dashboard_state');
      if (seq !== fetchSeqRef.current) return;
      if (lastThemeRef.current !== payload.config.theme) {
        lastThemeRef.current = payload.config.theme;
        applyTheme(payload.config.theme);
      }
      // Scope renderKey to fields used by the active tab so 1Hz HUD/media ticks never trigger
      // unrelated full-tree rerenders (avoids periodic Switch WebGL2 texture re-uploads).
      const renderKey =
        activeTabRef.current === 'connect'
          ? JSON.stringify({ ...payload, media: null, volume: null })
          : activeTabRef.current === 'media'
            ? JSON.stringify({ ...payload, hud: null })
            : activeTabRef.current === 'layout'
              ? JSON.stringify(payload)
              : JSON.stringify({ ...payload, hud: null, media: null, volume: null });
      if (renderKey !== lastRenderKeyRef.current) {
        lastRenderKeyRef.current = renderKey;
        setData(payload);
      }
    } catch (e) {
      console.error('Failed to load state:', e);
    }
  }, []);

  useEffect(() => {
    void fetchState();
    const timer = window.setInterval(() => {
      if (!document.hidden) {
        void fetchState();
      }
    }, 1500);
    const onVisibilityChange = () => {
      if (!document.hidden) {
        void fetchState();
      }
    };
    document.addEventListener('visibilitychange', onVisibilityChange);
    let unlistenLayout: (() => void) | null = null;
    let unlistenDevices: (() => void) | null = null;
    let unlistenMedia: (() => void) | null = null;
    let unlistenClipboard: (() => void) | null = null;
    void listen('layout-updated', () => {
      void fetchState();
    }).then((fn) => {
      unlistenLayout = fn;
    });
    void listen('devices-updated', () => {
      void fetchState();
    }).then((fn) => {
      unlistenDevices = fn;
    });
    void listen('media-updated', () => {
      if (
        (activeTabRef.current === 'media' || activeTabRef.current === 'layout') &&
        !document.hidden
      ) {
        void fetchState();
      }
    }).then((fn) => {
      unlistenMedia = fn;
    });
    void listen('clipboard-updated', () => {
      if (!document.hidden) {
        void fetchState();
      }
    }).then((fn) => {
      unlistenClipboard = fn;
    });
    return () => {
      window.clearInterval(timer);
      document.removeEventListener('visibilitychange', onVisibilityChange);
      unlistenLayout?.();
      unlistenDevices?.();
      unlistenMedia?.();
      unlistenClipboard?.();
    };
  }, [fetchState]);

  useEffect(() => {
    if (
      activeTab === 'connect' ||
      activeTab === 'media' ||
      activeTab === 'layout' ||
      activeTab === 'clipboard'
    ) {
      lastRenderKeyRef.current = '';
      void fetchState();
    }
  }, [activeTab, fetchState]);

  useEffect(() => {
    const handler = (e: MouseEvent) => {
      const target = e.target as HTMLElement | null;
      if (
        target &&
        (target.tagName === 'INPUT' ||
          target.tagName === 'TEXTAREA' ||
          target.isContentEditable)
      ) {
        return;
      }
      e.preventDefault();
    };
    window.addEventListener('contextmenu', handler);
    return () => window.removeEventListener('contextmenu', handler);
  }, []);

  useEffect(() => {
    const mq = window.matchMedia('(prefers-color-scheme: dark)');
    const onChange = () => {
      if (data?.config.theme === 'system') applyTheme('system');
    };
    mq.addEventListener('change', onChange);
    return () => mq.removeEventListener('change', onChange);
  }, [data?.config.theme]);

  const onlineCount = data?.devices.filter((d) => d.online).length ?? 0;

  return (
    <div className="app-ambient-bg flex h-full w-full flex-col overflow-hidden">
      <TitleBar
        activeTab={activeTab}
        onTabChange={setActiveTab}
        onlineCount={onlineCount}
      />

      <main
        className={`min-h-0 flex-1 overflow-x-hidden px-5 ${
          activeTab === 'layout'
            ? 'overflow-hidden py-3'
            : 'overflow-y-scroll py-4'
        }`}
      >
        {!data ? (
          <div className="flex h-full items-center justify-center text-[13px] text-[var(--text-muted)]">
            正在初始化 Muse Helm 中枢...
          </div>
        ) : (
          <div
            className={`mx-auto ${
              activeTab === 'layout' ? 'h-full max-w-[1440px]' : 'max-w-6xl'
            }`}
          >
            {activeTab === 'connect' && (
              <ConnectView
                data={data}
                onRotateCode={async () => {
                  await invoke('rotate_pair_code');
                  await fetchState();
                }}
                onRevokeDevice={async (deviceId) => {
                  await invoke('revoke_device', { deviceId });
                  await fetchState();
                  toast.success('已撤销设备授权');
                }}
                onEnableAdb={async () => invoke<AdbTunnelResult>('trigger_adb_tunnel')}
                onTestNotify={async () => {
                  await invoke('test_notify_phone', {
                    title: 'Muse Helm 任务完成提醒',
                    body: '来自电脑端的测试唤醒通知，点击确认即可。',
                  });
                }}
                onRelaunchAdmin={async () => {
                  try {
                    await invoke('desktop_relaunch_admin');
                  } catch (e) {
                    toast.error(String(e));
                  }
                }}
              />
            )}

            {activeTab === 'layout' && (
              <LayoutStudioView data={data} onRefreshState={fetchState} />
            )}

            {activeTab === 'clipboard' && (
              <ClipboardView
                clipboard={data.clipboard}
                onSaveConfig={async (next: ClipboardConfig) => {
                  await invoke('save_clipboard_config', { clipboardCfg: next });
                  await fetchState();
                }}
                onPushCurrent={async () => {
                  await invoke('clipboard_push_current');
                  await fetchState();
                }}
                onApplyEntry={async (id) => {
                  await invoke('clipboard_apply_entry', { id });
                  await fetchState();
                }}
                onDeleteEntry={async (id) => {
                  await invoke('clipboard_delete_entry', { id });
                  await fetchState();
                }}
                onClearHistory={async () => {
                  await invoke('clipboard_clear_history');
                  await fetchState();
                }}
              />
            )}

            {activeTab === 'voice' && (
              <VoiceView
                asr={data.config.asr}
                localReady={data.localModelReady}
                installProgress={data.modelProgress}
                onSaveAsr={async (next: AsrConfig) => {
                  await invoke('save_asr_config', { asrCfg: next });
                  await fetchState();
                }}
                onInstallLocalModel={async () => {
                  await invoke('start_local_model_install');
                  await fetchState();
                }}
              />
            )}

            {activeTab === 'media' && (
              <MediaView
                volume={data.volume}
                media={data.media}
                onSetMasterVolume={async (volume) => {
                  await invoke('desktop_set_master_volume', { volume });
                  await fetchState();
                }}
                onSetAppVolume={async (pid, volume, muted) => {
                  await invoke('desktop_set_app_volume', { pid, volume, muted });
                  await fetchState();
                }}
                onSelectSource={async (sourceId) => {
                  await invoke('desktop_media_select', { sourceId });
                  await fetchState();
                }}
                onMediaControl={async (action, value, sourceId) => {
                  try {
                    await invoke('desktop_media_control', { action, value, sourceId });
                    await fetchState();
                  } catch (e) {
                    toast.error(String(e));
                  }
                }}
              />
            )}

            {activeTab === 'settings' && (
              <SettingsView
                config={data.config}
                configDir={data.configDir}
                appVersion={data.appVersion}
                androidUpdate={data.androidUpdate}
                selfElevated={data.selfElevated}
                systemProxy={data.systemProxy}
                onScanSystemProxy={async () => {
                  const found = await invoke<string | null>('scan_system_proxy');
                  await fetchState();
                  return found;
                }}
                onPreviewTheme={applyTheme}
                onSaveSettings={async (payload) => {
                  await invoke('save_general_settings', payload);
                  lastThemeRef.current = payload.theme;
                  applyTheme(payload.theme);
                  await fetchState();
                }}
                onRelaunchAdmin={async () => {
                  try {
                    await invoke('desktop_relaunch_admin');
                  } catch (e) {
                    toast.error(String(e));
                  }
                }}
              />
            )}
          </div>
        )}
      </main>

      <GlassToaster
        side="bottom"
        align="end"
        title="通知"
        aria-label="通知提示"
        labels={{ less: '收起', clear: '清空' }}
      />
    </div>
  );
}
export default App;
