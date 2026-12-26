import { useCallback, useEffect, useRef, useState } from 'react';
import { invoke } from '@tauri-apps/api/core';
import { listen } from '@tauri-apps/api/event';
import { getCurrentWebview } from '@tauri-apps/api/webview';
import { Clipboard, Upload } from 'lucide-react';
import { setGlassTempo } from '@/components/liquid-glass/engine';
import {
  AppTabs,
  AppToaster,
  toast,
  UiStyleProvider,
} from '@/components/ui';
import { TitleBar, type NavTab } from '@/components/TitleBar';
import { ConnectView } from '@/components/ConnectView';
import { ClipboardView } from '@/components/ClipboardView';
import { FileTransferView } from '@/components/FileTransferView';
import { FileDropOverlay } from '@/components/FileDropOverlay';
import { PairRequestDialog } from '@/components/PairRequestDialog';
import { AppUpdateDialog } from '@/components/AppUpdateDialog';
import { LayoutStudioView } from '@/components/layout/LayoutStudioView';
import { VoiceView } from '@/components/VoiceView';
import { MediaView } from '@/components/MediaView';
import { SettingsView } from '@/components/SettingsView';
import type {
  AdbTunnelResult,
  AppUpdateStatus,
  AsrConfig,
  ClipboardConfig,
  DashboardPayload,
  FileTransferConfig,
  FileTransferProgress,
  PreparedFileSend,
  UiStyle,
} from '@/types';

setGlassTempo('quick');

function readInitialUiStyle(): UiStyle {
  try {
    return localStorage.getItem('musehelm_ui_style') === 'glass' ? 'glass' : 'heroui';
  } catch {
    return 'heroui';
  }
}

function applyTheme(mode: 'system' | 'light' | 'dark') {
  const root = document.documentElement;
  const isDark =
    mode === 'dark' ||
    (mode === 'system' && window.matchMedia('(prefers-color-scheme: dark)').matches);
  root.classList.toggle('dark', isDark);
  root.classList.toggle('light', !isDark);
  root.setAttribute('data-theme', isDark ? 'dark' : 'light');
  root.style.colorScheme = isDark ? 'dark' : 'light';
  try {
    localStorage.setItem('musehelm_theme', mode);
  } catch {
    // ignore
  }
}

export function App() {
  const [uiStyle, setUiStyle] = useState<UiStyle>(readInitialUiStyle);
  const [activeTab, setActiveTab] = useState<NavTab>('connect');
  const [transferSubTab, setTransferSubTab] = useState<'clipboard' | 'files'>('clipboard');
  const [data, setData] = useState<DashboardPayload | null>(null);
  const [activeTransfers, setActiveTransfers] = useState<FileTransferProgress[]>([]);
  const [updateStatus, setUpdateStatus] = useState<AppUpdateStatus | null>(null);
  const [updateDialogOpen, setUpdateDialogOpen] = useState(false);
  const [dragHovering, setDragHovering] = useState(false);
  const [pendingSendBatch, setPendingSendBatch] = useState<PreparedFileSend | null>(null);
  const lastThemeRef = useRef<string | null>(null);
  const lastUiStyleRef = useRef<UiStyle | null>(null);
  const activeTabRef = useRef<NavTab>(activeTab);
  activeTabRef.current = activeTab;
  const dataRef = useRef<DashboardPayload | null>(null);
  dataRef.current = data;
  const lastRenderKeyRef = useRef<string>('');
  const lastProgressKeyRef = useRef<string>('');
  const hasHydratedProgressRef = useRef(false);
  const lastProgressEventAtRef = useRef(0);
  const fetchSeqRef = useRef(0);

  const syncActiveTransfers = useCallback((list: FileTransferProgress[]) => {
    const key = JSON.stringify(list);
    if (key !== lastProgressKeyRef.current) {
      lastProgressKeyRef.current = key;
      setActiveTransfers(list);
    }
  }, []);

  const fetchState = useCallback(async () => {
    const seq = ++fetchSeqRef.current;
    try {
      const payload = await invoke<DashboardPayload>('get_dashboard_state');
      if (seq !== fetchSeqRef.current) return;
      if (lastThemeRef.current !== payload.config.theme) {
        lastThemeRef.current = payload.config.theme;
        applyTheme(payload.config.theme);
      }
      const nextStyle: UiStyle = payload.config.uiStyle === 'glass' ? 'glass' : 'heroui';
      if (lastUiStyleRef.current !== nextStyle) {
        lastUiStyleRef.current = nextStyle;
        setUiStyle(nextStyle);
      }
      if (
        !hasHydratedProgressRef.current ||
        Date.now() - lastProgressEventAtRef.current > 800
      ) {
        hasHydratedProgressRef.current = true;
        syncActiveTransfers(payload.fileTransfer.activeTransfers ?? []);
      }
      // Scope renderKey to fields used by the active tab so 1Hz HUD/media ticks never trigger
      // unrelated full-tree rerenders (avoids periodic Switch WebGL2 texture re-uploads).
      const payloadForKey = {
        ...payload,
        fileTransfer: { ...payload.fileTransfer, activeTransfers: [] },
      };
      const renderKey =
        activeTabRef.current === 'connect'
          ? JSON.stringify({ ...payloadForKey, media: null, volume: null })
          : activeTabRef.current === 'media'
            ? JSON.stringify({ ...payloadForKey, hud: null })
            : activeTabRef.current === 'layout'
              ? JSON.stringify(payloadForKey)
              : JSON.stringify({ ...payloadForKey, hud: null, media: null, volume: null });
      if (renderKey !== lastRenderKeyRef.current) {
        lastRenderKeyRef.current = renderKey;
        setData(payload);
      }
    } catch (e) {
      console.error('Failed to load state:', e);
    }
  }, [syncActiveTransfers]);

  const initiateFileSendFromPaths = useCallback(
    async (paths: string[]) => {
      if (paths.length === 0) return;
      try {
        const prepared = await invoke<PreparedFileSend>('file_transfer_prepare_send', { paths });
        if (prepared.skippedFolders > 0) {
          toast.info(`暂不支持文件夹，已跳过 ${prepared.skippedFolders} 项`);
        }
        const online = (dataRef.current?.devices ?? []).filter((d) => d.online);
        if (online.length === 1) {
          await invoke('file_transfer_dispatch_batch', {
            batchId: prepared.batchId,
            targetDeviceKeys: [online[0].clientKey],
          });
          toast.success(`已向 ${online[0].name} 发送 ${prepared.items.length} 个文件`);
        } else if (online.length === 0) {
          toast.info(`已暂存 ${prepared.items.length} 个文件，手机重连后将自动提醒`);
        } else {
          setPendingSendBatch(prepared);
        }
        setActiveTab('clipboard');
        setTransferSubTab('files');
        await fetchState();
      } catch (e) {
        toast.error(String(e));
      }
    },
    [fetchState],
  );

  useEffect(() => {
    void fetchState();
    void invoke<AppUpdateStatus>('get_app_update_state')
      .then((st) => setUpdateStatus(st))
      .catch(() => {});
    void invoke<string | null>('consume_post_update_notice')
      .then((notice) => {
        if (notice) toast.success(notice);
      })
      .catch(() => {});
    void invoke<PreparedFileSend | null>('file_transfer_take_pending_send')
      .then((batch) => {
        if (batch) {
          setPendingSendBatch(batch);
          setActiveTab('clipboard');
          setTransferSubTab('files');
        }
      })
      .catch(() => {});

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
    let unlistenPairRequests: (() => void) | null = null;
    let unlistenPairIncoming: (() => void) | null = null;
    let unlistenMedia: (() => void) | null = null;
    let unlistenClipboard: (() => void) | null = null;
    let unlistenFileTransfer: (() => void) | null = null;
    let unlistenFileProgress: (() => void) | null = null;
    let unlistenAppUpdate: (() => void) | null = null;
    let unlistenFileReceived: (() => void) | null = null;
    let unlistenSendRequested: (() => void) | null = null;
    let unlistenSendDispatched: (() => void) | null = null;
    let unlistenSendError: (() => void) | null = null;
    let unlistenDragDrop: (() => void) | null = null;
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
    void listen('pair-request-updated', () => {
      void fetchState();
    }).then((fn) => {
      unlistenPairRequests = fn;
    });
    void listen('pair-request-incoming', () => {
      void fetchState();
    }).then((fn) => {
      unlistenPairIncoming = fn;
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
    void listen('file-transfer-updated', () => {
      if (!document.hidden) {
        void fetchState();
      }
    }).then((fn) => {
      unlistenFileTransfer = fn;
    });
    void listen<FileTransferProgress[]>('file-transfer-progress', (evt) => {
      hasHydratedProgressRef.current = true;
      lastProgressEventAtRef.current = Date.now();
      syncActiveTransfers(evt.payload ?? []);
    }).then((fn) => {
      unlistenFileProgress = fn;
    });
    void listen<AppUpdateStatus>('app-update-state', (evt) => {
      if (evt.payload) {
        setUpdateStatus(evt.payload);
      }
    }).then((fn) => {
      unlistenAppUpdate = fn;
    });
    void listen('file-received', () => {
      toast.success('已收到手机发来的文件');
      setActiveTab('clipboard');
      setTransferSubTab('files');
      void fetchState();
    }).then((fn) => {
      unlistenFileReceived = fn;
    });
    void listen('send-files-requested', () => {
      void invoke<PreparedFileSend | null>('file_transfer_take_pending_send')
        .then((batch) => {
          if (batch) {
            setPendingSendBatch(batch);
            setActiveTab('clipboard');
            setTransferSubTab('files');
          }
        })
        .catch(() => {});
    }).then((fn) => {
      unlistenSendRequested = fn;
    });
    void listen<PreparedFileSend>('send-files-dispatched', (evt) => {
      toast.success(`已向在线手机发送 ${evt.payload.items.length} 个文件`);
      setActiveTab('clipboard');
      setTransferSubTab('files');
      void fetchState();
    }).then((fn) => {
      unlistenSendDispatched = fn;
    });
    void listen<string>('send-files-error', (evt) => {
      toast.error(evt.payload);
    }).then((fn) => {
      unlistenSendError = fn;
    });
    void getCurrentWebview()
      .onDragDropEvent((event) => {
        const kind = event.payload.type;
        if (kind === 'enter' || kind === 'over') {
          setDragHovering(true);
        } else if (kind === 'leave') {
          setDragHovering(false);
        } else if (kind === 'drop') {
          setDragHovering(false);
          const droppedPaths = event.payload.paths ?? [];
          void initiateFileSendFromPaths(droppedPaths);
        }
      })
      .then((fn) => {
        unlistenDragDrop = fn;
      })
      .catch(() => {});
    return () => {
      window.clearInterval(timer);
      document.removeEventListener('visibilitychange', onVisibilityChange);
      unlistenLayout?.();
      unlistenDevices?.();
      unlistenPairRequests?.();
      unlistenPairIncoming?.();
      unlistenMedia?.();
      unlistenClipboard?.();
      unlistenFileTransfer?.();
      unlistenFileProgress?.();
      unlistenAppUpdate?.();
      unlistenFileReceived?.();
      unlistenSendRequested?.();
      unlistenSendDispatched?.();
      unlistenSendError?.();
      unlistenDragDrop?.();
    };
  }, [fetchState, initiateFileSendFromPaths, syncActiveTransfers]);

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

  const onlineDevices = data?.devices.filter((d) => d.online) ?? [];
  const onlineCount = onlineDevices.length;
  const knownFileIds = new Set(data?.fileTransfer.items.map((i) => i.id) ?? []);
  const activeIncomingCount = activeTransfers.filter(
    (t) => t.direction === 'phone_to_pc' && !knownFileIds.has(t.itemId),
  ).length;
  const pendingFileCount =
    (data?.fileTransfer.items.filter(
      (i) => i.status === 'pending' || i.status === 'queued',
    ).length ?? 0) + activeIncomingCount;
  const hasUpdateBadge = Boolean(
    updateStatus &&
      ((updateStatus.latestWindows && !updateStatus.skipped) ||
        updateStatus.phase === 'ready_to_install' ||
        updateStatus.androidSyncNeeded),
  );

  const handleCheckUpdate = useCallback(async () => {
    try {
      const next = await invoke<AppUpdateStatus>('check_app_update');
      setUpdateStatus(next);
      if (next.latestWindows) {
        setUpdateDialogOpen(true);
      } else if (next.phase === 'error') {
        setUpdateDialogOpen(true);
      } else if (next.error) {
        toast.info(next.error);
      } else if (next.androidSyncNeeded && next.latestAndroid) {
        toast.info(
          `电脑端已是最新（V${next.currentVersion}），发现新版手机安装包 V${next.latestAndroid.versionName} 可同步`,
        );
      } else {
        toast.success(`当前已是最新版本（V${next.currentVersion}）`);
      }
    } catch (e) {
      toast.error(String(e));
    }
  }, []);

  const handleChangeUiStyle = useCallback(
    async (next: UiStyle) => {
      lastUiStyleRef.current = next;
      setUiStyle(next);
      try {
        await invoke<string>('save_ui_style', { uiStyle: next });
        await fetchState();
        toast.success(next === 'heroui' ? '已切换为 HeroUI 界面风格' : '已切换为液态玻璃界面风格');
      } catch (e) {
        toast.error(String(e));
      }
    },
    [fetchState],
  );

  return (
    <UiStyleProvider style={uiStyle}>
    <div className="app-ambient-bg flex h-full w-full flex-col overflow-hidden">
      <TitleBar
        activeTab={activeTab}
        onTabChange={setActiveTab}
        onlineCount={onlineCount}
        fileBadgeCount={pendingFileCount}
        hasUpdateBadge={hasUpdateBadge}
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
                onRenameDevice={async (deviceId, customName) => {
                  await invoke('rename_paired_device', { deviceId, customName });
                  await fetchState();
                  toast.success(customName?.trim() ? '已更新设备名称' : '已恢复设备默认名称');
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
              <div className="space-y-4">
                <div className="flex items-center justify-between">
                  <AppTabs<'clipboard' | 'files'>
                    aria-label="剪贴板与文件子页"
                    size="sm"
                    value={transferSubTab}
                    onValueChange={setTransferSubTab}
                    highlightClassName="bg-white dark:bg-[#232B3B]"
                    options={[
                      { value: 'clipboard', label: '剪贴板', icon: <Clipboard /> },
                      {
                        value: 'files',
                        label: pendingFileCount > 0 ? `文件 (${pendingFileCount})` : '文件',
                        icon: <Upload />,
                      },
                    ]}
                  />
                </div>

                {transferSubTab === 'clipboard' ? (
                  <ClipboardView
                    clipboard={data.clipboard}
                    onSaveConfig={async (next: ClipboardConfig) => {
                      await invoke('save_clipboard_config', { clipboardCfg: next });
                      await fetchState();
                    }}
                    onSetRoute={async (peerKey, patch) => {
                      await invoke('clipboard_set_route', {
                        peerKey,
                        pushTo: patch.pushTo ?? null,
                        acceptFrom: patch.acceptFrom ?? null,
                      });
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
                ) : (
                  <FileTransferView
                    fileTransfer={data.fileTransfer}
                    activeTransfers={activeTransfers}
                    onlineDevices={onlineDevices}
                    onSaveConfig={async (next: FileTransferConfig) => {
                      await invoke('save_file_transfer_config', { fileTransferCfg: next });
                      await fetchState();
                    }}
                    onChooseAndSendFiles={async () => {
                      const picked = await invoke<string[]>('file_transfer_choose_files');
                      if (picked.length > 0) {
                        await initiateFileSendFromPaths(picked);
                      }
                    }}
                    onChooseDownloadDir={async () => {
                      const dir = await invoke<string | null>('file_transfer_choose_download_dir');
                      if (dir) {
                        await invoke('save_file_transfer_config', {
                          fileTransferCfg: { ...data.fileTransfer.config, downloadDir: dir },
                        });
                        toast.success('已更新文件接收目录');
                        await fetchState();
                      }
                    }}
                    onOpenDownloadDir={async () => {
                      await invoke('file_transfer_open_download_dir');
                    }}
                    onToggleSendTo={async (install) => {
                      await invoke('file_transfer_toggle_sendto', { install });
                      await fetchState();
                    }}
                    onResendBatch={async (batchId) => {
                      if (onlineDevices.length === 1) {
                        await invoke('file_transfer_dispatch_batch', {
                          batchId,
                          targetDeviceKeys: [onlineDevices[0].clientKey],
                        });
                        toast.success(`已重新推送至 ${onlineDevices[0].name}`);
                      } else {
                        await invoke('file_transfer_dispatch_batch', {
                          batchId,
                          targetDeviceKeys: onlineDevices.map((d) => d.clientKey),
                        });
                        toast.success(`已重新推送至 ${onlineDevices.length} 台在线设备`);
                      }
                      await fetchState();
                    }}
                    onOpenItem={async (id) => {
                      await invoke('file_transfer_open_item', { id });
                    }}
                    onRevealItem={async (id) => {
                      await invoke('file_transfer_reveal_item', { id });
                    }}
                    onDeleteItem={async (id) => {
                      await invoke('file_transfer_delete_item', { id });
                      await fetchState();
                    }}
                    onClearHistory={async () => {
                      await invoke('file_transfer_clear_history');
                      await fetchState();
                    }}
                  />
                )}
              </div>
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
                updateStatus={updateStatus}
                selfElevated={data.selfElevated}
                systemProxy={data.systemProxy}
                onScanSystemProxy={async () => {
                  const found = await invoke<string | null>('scan_system_proxy');
                  await fetchState();
                  return found;
                }}
                onPreviewTheme={applyTheme}
                uiStyle={uiStyle}
                onChangeUiStyle={handleChangeUiStyle}
                onSaveSettings={async (payload) => {
                  await invoke('save_general_settings', payload);
                  lastThemeRef.current = payload.theme;
                  applyTheme(payload.theme);
                  if (payload.uiStyle) {
                    lastUiStyleRef.current = payload.uiStyle;
                    setUiStyle(payload.uiStyle);
                  }
                  await fetchState();
                }}
                onSaveUpdateSettings={async (payload) => {
                  try {
                    await invoke('save_update_settings', payload);
                    await fetchState();
                  } catch (e) {
                    toast.error(String(e));
                  }
                }}
                onCheckUpdate={handleCheckUpdate}
                onOpenUpdateDialog={() => setUpdateDialogOpen(true)}
                onSyncAndroidOta={async () => {
                  try {
                    await invoke('sync_android_ota_package');
                    toast.success('已同步手机局域网安装包');
                    await fetchState();
                  } catch (e) {
                    toast.error(String(e));
                  }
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

      <FileDropOverlay
        hovering={dragHovering}
        pendingBatch={pendingSendBatch}
        onlineDevices={onlineDevices}
        onCancelBatch={() => setPendingSendBatch(null)}
        onConfirmSend={async (batchId, targetDeviceKeys) => {
          try {
            await invoke('file_transfer_dispatch_batch', { batchId, targetDeviceKeys });
            toast.success(`已发送至 ${targetDeviceKeys.length} 台设备`);
            setPendingSendBatch(null);
            await fetchState();
          } catch (e) {
            toast.error(String(e));
          }
        }}
      />

      <PairRequestDialog
        requests={data?.pendingPairRequests ?? []}
        onRespond={async (requestId, approve) => {
          try {
            await invoke('respond_pair_request', { requestId, approve });
            if (approve) {
              toast.success('已允许设备连接');
            } else {
              toast.info('已拒绝配对请求');
            }
            await fetchState();
          } catch (e) {
            toast.error(String(e));
          }
        }}
      />

      <AppUpdateDialog
        open={updateDialogOpen}
        status={updateStatus}
        autoSyncAndroidOta={data?.config.update?.autoSyncAndroidOta ?? true}
        selfElevated={data?.selfElevated ?? false}
        onOpenChange={setUpdateDialogOpen}
        onStartDownload={async () => {
          try {
            await invoke('start_app_update_download');
          } catch (e) {
            toast.error(String(e));
          }
        }}
        onCancelDownload={async () => {
          const next = await invoke<AppUpdateStatus>('cancel_app_update');
          setUpdateStatus(next);
          toast.info('已取消更新下载');
        }}
        onApplyUpdate={async () => {
          try {
            await invoke('apply_app_update');
          } catch (e) {
            toast.error(String(e));
          }
        }}
        onSkipVersion={async (version) => {
          try {
            const next = await invoke<AppUpdateStatus>('skip_app_update_version', { version });
            setUpdateStatus(next);
            toast.info(`已跳过 V${version}`);
          } catch (e) {
            toast.error(String(e));
          }
        }}
        onExportManual={async () => {
          try {
            const savedPath = await invoke<string>('export_staged_windows_update');
            toast.success(`已导出至 ${savedPath}`);
            setUpdateDialogOpen(false);
          } catch (e) {
            toast.error(String(e));
          }
        }}
        onRelaunchAdmin={async () => {
          try {
            await invoke('desktop_relaunch_admin');
          } catch (e) {
            toast.error(String(e));
          }
        }}
        onRetryCheck={handleCheckUpdate}
      />

      <AppToaster
        side="bottom"
        align="end"
        title="通知"
        aria-label="通知提示"
        labels={{ less: '收起', clear: '清空' }}
      />
    </div>
    </UiStyleProvider>
  );
}
export default App;
