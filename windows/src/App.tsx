import { useCallback, useEffect, useLayoutEffect, useRef, useState } from 'react';
import { invoke } from '@tauri-apps/api/core';
import { listen } from '@tauri-apps/api/event';
import { getCurrentWebview } from '@tauri-apps/api/webview';
import { setGlassTempo } from '@/components/liquid-glass/engine';
import { notify, setDocumentUiStyle } from '@/lib/notify';
import { GlassShell } from '@/glass/GlassShell';
import { HeroShell } from '@/hero/HeroShell';
import type { AppShellProps, GeneralSettingsPayload, NavTab } from '@/shell-types';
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
  const uiStyleRef = useRef<UiStyle>(uiStyle);
  uiStyleRef.current = uiStyle;
  const dataRef = useRef<DashboardPayload | null>(null);
  dataRef.current = data;
  const lastRenderKeyRef = useRef<string>('');
  const lastProgressKeyRef = useRef<string>('');
  const hasHydratedProgressRef = useRef(false);
  const lastProgressEventAtRef = useRef(0);
  const fetchSeqRef = useRef(0);

  useLayoutEffect(() => {
    setDocumentUiStyle(uiStyle);
  }, [uiStyle]);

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
      // HeroUI sidebar displays live CPU/MEM meters globally, so keep HUD fresh in HeroUI mode;
      // in Glass mode scope HUD updates to Connect/Layout to avoid periodic WebGL2 texture uploads.
      const payloadForKey = {
        ...payload,
        fileTransfer: { ...payload.fileTransfer, activeTransfers: [] },
      };
      const keepHud =
        uiStyleRef.current === 'heroui' ||
        activeTabRef.current === 'connect' ||
        activeTabRef.current === 'layout';
      const keepMedia =
        activeTabRef.current === 'media' || activeTabRef.current === 'layout';
      const renderKey = JSON.stringify({
        ...payloadForKey,
        hud: keepHud ? payloadForKey.hud : null,
        media: keepMedia ? payloadForKey.media : null,
        volume: keepMedia ? payloadForKey.volume : null,
      });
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
          notify.info(`暂不支持文件夹，已跳过 ${prepared.skippedFolders} 项`);
        }
        const online = (dataRef.current?.devices ?? []).filter((d) => d.online);
        if (online.length === 1) {
          await invoke('file_transfer_dispatch_batch', {
            batchId: prepared.batchId,
            targetDeviceKeys: [online[0].clientKey],
          });
          notify.success(`已向 ${online[0].name} 发送 ${prepared.items.length} 个文件`);
        } else if (online.length === 0) {
          notify.info(`已暂存 ${prepared.items.length} 个文件，手机重连后将自动提醒`);
        } else {
          setPendingSendBatch(prepared);
        }
        setActiveTab('clipboard');
        setTransferSubTab('files');
        await fetchState();
      } catch (e) {
        notify.error(String(e));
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
        if (notice) notify.success(notice);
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

    void listen('layout-updated', () => void fetchState()).then((fn) => {
      unlistenLayout = fn;
    });
    void listen('devices-updated', () => void fetchState()).then((fn) => {
      unlistenDevices = fn;
    });
    void listen('pair-request-updated', () => void fetchState()).then((fn) => {
      unlistenPairRequests = fn;
    });
    void listen('pair-request-incoming', () => void fetchState()).then((fn) => {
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
      if (!document.hidden) void fetchState();
    }).then((fn) => {
      unlistenClipboard = fn;
    });
    void listen('file-transfer-updated', () => {
      if (!document.hidden) void fetchState();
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
      if (evt.payload) setUpdateStatus(evt.payload);
    }).then((fn) => {
      unlistenAppUpdate = fn;
    });
    void listen('file-received', () => {
      notify.success('已收到手机发来的文件');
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
      notify.success(`已向在线手机发送 ${evt.payload.items.length} 个文件`);
      setActiveTab('clipboard');
      setTransferSubTab('files');
      void fetchState();
    }).then((fn) => {
      unlistenSendDispatched = fn;
    });
    void listen<string>('send-files-error', (evt) => {
      notify.error(evt.payload);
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
      if (next.latestWindows || next.phase === 'error') {
        setUpdateDialogOpen(true);
      } else if (next.error) {
        notify.info(next.error);
      } else if (next.androidSyncNeeded && next.latestAndroid) {
        notify.info(
          `电脑端已是最新（V${next.currentVersion}），发现新版手机安装包 V${next.latestAndroid.versionName} 可同步`,
        );
      } else {
        notify.success(`当前已是最新版本（V${next.currentVersion}）`);
      }
    } catch (e) {
      notify.error(String(e));
    }
  }, []);

  const handleChangeUiStyle = useCallback(
    async (next: UiStyle) => {
      lastUiStyleRef.current = next;
      lastRenderKeyRef.current = '';
      setDocumentUiStyle(next);
      setUiStyle(next);
      try {
        await invoke<string>('save_ui_style', { uiStyle: next });
        await fetchState();
        notify.success(
          next === 'heroui' ? '已切换为 HeroUI 现代控制台' : '已切换为液态玻璃（经典版）',
        );
      } catch (e) {
        notify.error(String(e));
      }
    },
    [fetchState],
  );

  const shellProps: AppShellProps = {
    activeTab,
    onTabChange: setActiveTab,
    transferSubTab,
    onTransferSubTabChange: setTransferSubTab,
    uiStyle,
    onChangeUiStyle: handleChangeUiStyle,
    onPreviewTheme: applyTheme,

    data,
    onlineDevices,
    onlineCount,
    pendingFileCount,
    activeTransfers,
    updateStatus,
    updateDialogOpen,
    onUpdateDialogOpenChange: setUpdateDialogOpen,
    hasUpdateBadge,
    dragHovering,
    pendingSendBatch,
    onCancelSendBatch: () => setPendingSendBatch(null),

    onRefreshState: fetchState,

    onRotateCode: async () => {
      await invoke('rotate_pair_code');
      await fetchState();
    },
    onRevokeDevice: async (deviceId) => {
      await invoke('revoke_device', { deviceId });
      await fetchState();
      notify.success('已撤销设备授权');
    },
    onRenameDevice: async (deviceId, customName) => {
      await invoke('rename_paired_device', { deviceId, customName });
      await fetchState();
      notify.success(customName?.trim() ? '已更新设备名称' : '已恢复设备默认名称');
    },
    onEnableAdb: async () => invoke<AdbTunnelResult>('trigger_adb_tunnel'),
    onTestNotify: async () => {
      await invoke('test_notify_phone', {
        title: 'Muse Helm 任务完成提醒',
        body: '来自电脑端的测试唤醒通知，点击确认即可。',
      });
    },
    onRelaunchAdmin: async () => {
      try {
        await invoke('desktop_relaunch_admin');
      } catch (e) {
        notify.error(String(e));
      }
    },

    onSaveClipboardConfig: async (next: ClipboardConfig) => {
      await invoke('save_clipboard_config', { clipboardCfg: next });
      await fetchState();
    },
    onSetClipboardRoute: async (peerKey, patch) => {
      await invoke('clipboard_set_route', {
        peerKey,
        pushTo: patch.pushTo ?? null,
        acceptFrom: patch.acceptFrom ?? null,
      });
      await fetchState();
    },
    onPushCurrentClipboard: async () => {
      await invoke('clipboard_push_current');
      await fetchState();
    },
    onApplyClipboardEntry: async (id) => {
      await invoke('clipboard_apply_entry', { id });
      await fetchState();
    },
    onDeleteClipboardEntry: async (id) => {
      await invoke('clipboard_delete_entry', { id });
      await fetchState();
    },
    onClearClipboardHistory: async () => {
      await invoke('clipboard_clear_history');
      await fetchState();
    },

    onSaveFileTransferConfig: async (next: FileTransferConfig) => {
      await invoke('save_file_transfer_config', { fileTransferCfg: next });
      await fetchState();
    },
    onChooseAndSendFiles: async () => {
      const picked = await invoke<string[]>('file_transfer_choose_files');
      if (picked.length > 0) {
        await initiateFileSendFromPaths(picked);
      }
    },
    onChooseDownloadDir: async () => {
      const dir = await invoke<string | null>('file_transfer_choose_download_dir');
      if (dir && dataRef.current) {
        await invoke('save_file_transfer_config', {
          fileTransferCfg: { ...dataRef.current.fileTransfer.config, downloadDir: dir },
        });
        notify.success('已更新文件接收目录');
        await fetchState();
      }
    },
    onOpenDownloadDir: async () => {
      await invoke('file_transfer_open_download_dir');
    },
    onToggleSendTo: async (install) => {
      await invoke('file_transfer_toggle_sendto', { install });
      await fetchState();
    },
    onResendFileBatch: async (batchId) => {
      if (onlineDevices.length === 1) {
        await invoke('file_transfer_dispatch_batch', {
          batchId,
          targetDeviceKeys: [onlineDevices[0].clientKey],
        });
        notify.success(`已重新推送至 ${onlineDevices[0].name}`);
      } else {
        await invoke('file_transfer_dispatch_batch', {
          batchId,
          targetDeviceKeys: onlineDevices.map((d) => d.clientKey),
        });
        notify.success(`已重新推送至 ${onlineDevices.length} 台在线设备`);
      }
      await fetchState();
    },
    onOpenFileItem: async (id) => {
      await invoke('file_transfer_open_item', { id });
    },
    onRevealFileItem: async (id) => {
      await invoke('file_transfer_reveal_item', { id });
    },
    onDeleteFileItem: async (id) => {
      await invoke('file_transfer_delete_item', { id });
      await fetchState();
    },
    onClearFileHistory: async () => {
      await invoke('file_transfer_clear_history');
      await fetchState();
    },
    onConfirmSendBatch: async (batchId, targetDeviceKeys) => {
      try {
        await invoke('file_transfer_dispatch_batch', { batchId, targetDeviceKeys });
        notify.success(`已发送至 ${targetDeviceKeys.length} 台设备`);
        setPendingSendBatch(null);
        await fetchState();
      } catch (e) {
        notify.error(String(e));
      }
    },

    onSaveAsr: async (next: AsrConfig) => {
      await invoke('save_asr_config', { asrCfg: next });
      await fetchState();
    },
    onInstallLocalModel: async () => {
      await invoke('start_local_model_install');
      await fetchState();
    },

    onSetMasterVolume: async (volume) => {
      await invoke('desktop_set_master_volume', { volume });
      await fetchState();
    },
    onSetAppVolume: async (pid, volume, muted) => {
      await invoke('desktop_set_app_volume', { pid, volume, muted });
      await fetchState();
    },
    onSelectMediaSource: async (sourceId) => {
      await invoke('desktop_media_select', { sourceId });
      await fetchState();
    },
    onMediaControl: async (action, value, sourceId) => {
      try {
        await invoke('desktop_media_control', { action, value, sourceId });
        await fetchState();
      } catch (e) {
        notify.error(String(e));
      }
    },

    onScanSystemProxy: async () => {
      const found = await invoke<string | null>('scan_system_proxy');
      await fetchState();
      return found;
    },
    onSaveSettings: async (payload: GeneralSettingsPayload) => {
      await invoke('save_general_settings', payload);
      lastThemeRef.current = payload.theme;
      applyTheme(payload.theme);
      if (payload.uiStyle) {
        lastUiStyleRef.current = payload.uiStyle;
        setUiStyle(payload.uiStyle);
      }
      await fetchState();
    },
    onSaveUpdateSettings: async (payload) => {
      try {
        await invoke('save_update_settings', payload);
        await fetchState();
      } catch (e) {
        notify.error(String(e));
      }
    },
    onCheckUpdate: handleCheckUpdate,
    onSyncAndroidOta: async () => {
      try {
        await invoke('sync_android_ota_package');
        notify.success('已同步手机局域网安装包');
        await fetchState();
      } catch (e) {
        notify.error(String(e));
      }
    },
    onStartUpdateDownload: async () => {
      try {
        await invoke('start_app_update_download');
      } catch (e) {
        notify.error(String(e));
      }
    },
    onCancelUpdateDownload: async () => {
      const next = await invoke<AppUpdateStatus>('cancel_app_update');
      setUpdateStatus(next);
      notify.info('已取消更新下载');
    },
    onApplyUpdate: async () => {
      try {
        await invoke('apply_app_update');
      } catch (e) {
        notify.error(String(e));
      }
    },
    onSkipUpdateVersion: async (version) => {
      try {
        const next = await invoke<AppUpdateStatus>('skip_app_update_version', { version });
        setUpdateStatus(next);
        notify.info(`已跳过 V${version}`);
      } catch (e) {
        notify.error(String(e));
      }
    },
    onExportManualUpdate: async () => {
      try {
        const savedPath = await invoke<string>('export_staged_windows_update');
        notify.success(`已导出至 ${savedPath}`);
        setUpdateDialogOpen(false);
      } catch (e) {
        notify.error(String(e));
      }
    },
    onRespondPairRequest: async (requestId, approve) => {
      try {
        await invoke('respond_pair_request', { requestId, approve });
        if (approve) notify.success('已允许设备连接');
        else notify.info('已拒绝配对请求');
        await fetchState();
      } catch (e) {
        notify.error(String(e));
      }
    },
  };

  return uiStyle === 'glass' ? <GlassShell {...shellProps} /> : <HeroShell {...shellProps} />;
}

export default App;
