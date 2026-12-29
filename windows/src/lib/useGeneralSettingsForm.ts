import { useCallback, useEffect, useRef, useState } from 'react';
import { open } from '@tauri-apps/plugin-dialog';
import { notify } from '@/lib/notify';
import type { GeneralSettingsPayload } from '@/shell-types';
import type { AppConfig, ProxyConfig, ProxyMode } from '@/types';

const TEXT_SAVE_DEBOUNCE_MS = 450;

export type SettingsDraft = {
  serverName: string;
  port: string;
  theme: 'system' | 'light' | 'dark';
  autostart: boolean;
  minimizeToTray: boolean;
  allowLanWebhook: boolean;
  adbPath: string;
  autoUsbTunnel: boolean;
  remoteUrl: string;
  blockRemotePairing: boolean;
  proxyMode: ProxyMode;
  proxyUrl: string;
};

export type SettingsTextField =
  | 'serverName'
  | 'port'
  | 'adbPath'
  | 'remoteUrl'
  | 'proxyUrl';

function draftFromConfig(config: AppConfig): SettingsDraft {
  return {
    serverName: config.serverName,
    port: String(config.port),
    theme: config.theme,
    autostart: config.autostart,
    minimizeToTray: config.minimizeToTray,
    allowLanWebhook: config.allowLanWebhook,
    adbPath: config.adbPath,
    autoUsbTunnel: config.autoUsbTunnel ?? true,
    remoteUrl: config.remoteUrl ?? '',
    blockRemotePairing: config.blockRemotePairing ?? true,
    proxyMode: config.proxy?.mode ?? 'system',
    proxyUrl: config.proxy?.url ?? '',
  };
}

function payloadFromConfig(config: AppConfig): GeneralSettingsPayload {
  return {
    serverName: config.serverName,
    port: config.port,
    theme: config.theme,
    autostart: config.autostart,
    minimizeToTray: config.minimizeToTray,
    allowLanWebhook: config.allowLanWebhook,
    adbPath: config.adbPath,
    autoUsbTunnel: config.autoUsbTunnel ?? true,
    remoteUrl: config.remoteUrl ?? '',
    blockRemotePairing: config.blockRemotePairing ?? true,
    proxy: {
      mode: config.proxy?.mode ?? 'system',
      url: config.proxy?.url ?? '',
    },
  };
}

function parseValidPort(raw: string): number | null {
  const trimmed = raw.trim();
  if (!/^\d+$/.test(trimmed)) return null;
  const parsed = Number(trimmed);
  if (!Number.isInteger(parsed) || parsed < 1024 || parsed > 65535) return null;
  return parsed;
}

function isPlausibleRemoteUrl(raw: string): boolean {
  const trimmed = raw.trim().replace(/\/+$/, '');
  if (!trimmed) return true;
  if (/\s/.test(trimmed) || trimmed.includes('?') || trimmed.includes('#')) return false;
  if (trimmed.endsWith('://') || trimmed.endsWith('.') || trimmed.endsWith(':')) return false;

  const lower = trimmed.toLowerCase();
  let rest = trimmed;
  if (lower.includes('://')) {
    const idx = trimmed.indexOf('://');
    const scheme = lower.slice(0, idx);
    if (scheme !== 'http' && scheme !== 'https') return false;
    rest = trimmed.slice(idx + 3);
  }

  const slashIdx = rest.indexOf('/');
  const authority = slashIdx >= 0 ? rest.slice(0, slashIdx) : rest;
  if (!authority) return false;

  if (authority.startsWith('[')) {
    const close = authority.indexOf(']');
    if (close <= 1) return false;
    const after = authority.slice(close + 1);
    if (!after) return true;
    if (!after.startsWith(':')) return false;
    const p = Number(after.slice(1));
    return /^\d+$/.test(after.slice(1)) && p >= 1 && p <= 65535;
  }

  const colonCount = (authority.match(/:/g) ?? []).length;
  if (colonCount > 1) {
    return /^[0-9a-fA-F:]+$/.test(authority) && !authority.endsWith(':');
  }

  const [host, portPart] = authority.split(':');
  if (!host) return false;
  if (portPart !== undefined) {
    if (!/^\d+$/.test(portPart)) return false;
    const p = Number(portPart);
    if (p < 1 || p > 65535) return false;
  }

  const isIpv4 =
    /^(\d{1,3}\.){3}\d{1,3}$/.test(host) &&
    host.split('.').every((octet) => Number(octet) <= 255);
  if (isIpv4) return true;
  if (host.toLowerCase() === 'localhost') return true;
  if (host.includes('.') && !host.startsWith('.') && !host.endsWith('.') && !host.includes('..')) {
    // Skip incomplete numeric IPv4 prefixes like "100.116" or "100.116.7"
    if (/^[\d.]+$/.test(host)) return false;
    return true;
  }
  return false;
}

function isPlausibleProxyUrl(raw: string): boolean {
  const trimmed = raw.trim();
  if (!trimmed || /\s/.test(trimmed)) return false;
  if (trimmed.endsWith('://') || trimmed.endsWith('.') || trimmed.endsWith(':')) return false;

  let rest = trimmed;
  if (trimmed.includes('://')) {
    const idx = trimmed.indexOf('://');
    const scheme = trimmed.slice(0, idx).toLowerCase();
    if (!['http', 'https', 'socks', 'socks5', 'socks5h'].includes(scheme)) return false;
    rest = trimmed.slice(idx + 3);
  }
  if (!rest) return false;

  const afterAuth = rest.includes('@') ? rest.slice(rest.lastIndexOf('@') + 1) : rest;
  const hostPort = afterAuth.split('/')[0];
  if (!hostPort || hostPort.endsWith(':')) return false;

  if (hostPort.startsWith('[')) {
    const close = hostPort.indexOf(']');
    if (close <= 1) return false;
    const after = hostPort.slice(close + 1);
    if (!after) return true;
    if (!after.startsWith(':')) return false;
    const p = Number(after.slice(1));
    return /^\d+$/.test(after.slice(1)) && p >= 1 && p <= 65535;
  }

  const colonIdx = hostPort.lastIndexOf(':');
  if (colonIdx >= 0 && hostPort.indexOf(':') === colonIdx) {
    const portStr = hostPort.slice(colonIdx + 1);
    if (!/^\d+$/.test(portStr)) return false;
    const p = Number(portStr);
    if (p < 1 || p > 65535) return false;
  }
  return true;
}

function buildValidPayload(
  draft: SettingsDraft,
  fallback: GeneralSettingsPayload,
): GeneralSettingsPayload {
  const proxy: ProxyConfig =
    draft.proxyMode === 'custom'
      ? isPlausibleProxyUrl(draft.proxyUrl)
        ? { mode: 'custom', url: draft.proxyUrl.trim() }
        : fallback.proxy
      : { mode: draft.proxyMode, url: draft.proxyUrl.trim() };

  return {
    serverName: draft.serverName.trim() ? draft.serverName.trim() : fallback.serverName,
    port: parseValidPort(draft.port) ?? fallback.port,
    theme: draft.theme,
    autostart: draft.autostart,
    minimizeToTray: draft.minimizeToTray,
    allowLanWebhook: draft.allowLanWebhook,
    adbPath: draft.adbPath.trim(),
    autoUsbTunnel: draft.autoUsbTunnel,
    remoteUrl: isPlausibleRemoteUrl(draft.remoteUrl)
      ? draft.remoteUrl.trim()
      : fallback.remoteUrl,
    blockRemotePairing: draft.blockRemotePairing,
    proxy,
  };
}

function fieldMatchesPayload(
  field: keyof SettingsDraft,
  draft: SettingsDraft,
  payload: GeneralSettingsPayload,
): boolean {
  switch (field) {
    case 'serverName':
      return draft.serverName.trim() === payload.serverName;
    case 'port':
      return parseValidPort(draft.port) === payload.port;
    case 'theme':
      return draft.theme === payload.theme;
    case 'autostart':
      return draft.autostart === payload.autostart;
    case 'minimizeToTray':
      return draft.minimizeToTray === payload.minimizeToTray;
    case 'allowLanWebhook':
      return draft.allowLanWebhook === payload.allowLanWebhook;
    case 'adbPath':
      return draft.adbPath.trim() === payload.adbPath;
    case 'autoUsbTunnel':
      return draft.autoUsbTunnel === payload.autoUsbTunnel;
    case 'remoteUrl':
      return draft.remoteUrl.trim() === payload.remoteUrl;
    case 'blockRemotePairing':
      return draft.blockRemotePairing === payload.blockRemotePairing;
    case 'proxyMode':
      return draft.proxyMode === payload.proxy.mode;
    case 'proxyUrl':
      return draft.proxyUrl.trim() === payload.proxy.url;
  }
}

const DRAFT_KEYS: Array<keyof SettingsDraft> = [
  'serverName',
  'port',
  'theme',
  'autostart',
  'minimizeToTray',
  'allowLanWebhook',
  'adbPath',
  'autoUsbTunnel',
  'remoteUrl',
  'blockRemotePairing',
  'proxyMode',
  'proxyUrl',
];

interface UseGeneralSettingsFormOptions {
  config: AppConfig;
  systemProxy: string | null;
  onScanSystemProxy: () => Promise<string | null>;
  onPreviewTheme: (mode: 'system' | 'light' | 'dark') => void;
  onSaveSettings: (payload: GeneralSettingsPayload) => Promise<void>;
}

export function useGeneralSettingsForm({
  config,
  systemProxy,
  onScanSystemProxy,
  onPreviewTheme,
  onSaveSettings,
}: UseGeneralSettingsFormOptions) {
  const [draft, setDraft] = useState<SettingsDraft>(() => draftFromConfig(config));
  const [detectedProxy, setDetectedProxy] = useState<string | null>(systemProxy);
  const [scanningProxy, setScanningProxy] = useState(false);

  const initialPayload = payloadFromConfig(config);
  const draftRef = useRef<SettingsDraft>(draft);
  const lastServerDraftRef = useRef<SettingsDraft>(draftFromConfig(config));
  const lastValidRef = useRef<GeneralSettingsPayload>(initialPayload);
  const lastSubmittedJsonRef = useRef<string>(JSON.stringify(initialPayload));
  const dirtyFieldsRef = useRef<Set<keyof SettingsDraft>>(new Set());
  const focusedFieldRef = useRef<SettingsTextField | null>(null);
  const debounceTimerRef = useRef<number | null>(null);
  const inFlightRef = useRef(false);
  const queuedSaveRef = useRef(false);
  const onSaveSettingsRef = useRef(onSaveSettings);
  onSaveSettingsRef.current = onSaveSettings;

  useEffect(() => {
    setDetectedProxy(systemProxy);
  }, [systemProxy]);

  const serverDraft = draftFromConfig(config);
  const serverSnapshot = JSON.stringify(serverDraft);
  const lastServerSnapshotRef = useRef(serverSnapshot);

  useEffect(() => {
    if (serverSnapshot === lastServerSnapshotRef.current) return;
    const prevServer = lastServerDraftRef.current;
    lastServerSnapshotRef.current = serverSnapshot;
    lastServerDraftRef.current = serverDraft;

    const nextValid = payloadFromConfig(config);
    const mergedValid: GeneralSettingsPayload = {
      ...nextValid,
      proxy: { ...nextValid.proxy },
    };

    const patch: Partial<SettingsDraft> = {};
    for (const key of DRAFT_KEYS) {
      const serverChanged = serverDraft[key] !== prevServer[key];
      const isDirty = dirtyFieldsRef.current.has(key);
      const isFocused = focusedFieldRef.current === key;

      if (isDirty) {
        // Keep last acknowledged value for still-dirty fields while saving other settings.
        if (key === 'serverName') mergedValid.serverName = lastValidRef.current.serverName;
        else if (key === 'port') mergedValid.port = lastValidRef.current.port;
        else if (key === 'remoteUrl') mergedValid.remoteUrl = lastValidRef.current.remoteUrl;
        else if (key === 'proxyMode' || key === 'proxyUrl') {
          mergedValid.proxy = lastValidRef.current.proxy;
        }
        continue;
      }

      if (serverChanged && !isFocused) {
        (patch as Record<string, unknown>)[key] = serverDraft[key];
      }
    }

    lastValidRef.current = mergedValid;
    if (Object.keys(patch).length > 0) {
      const updated = { ...draftRef.current, ...patch };
      draftRef.current = updated;
      setDraft(updated);
    }
  }, [serverSnapshot, config]);

  const runSave = useCallback(async () => {
    if (inFlightRef.current) {
      queuedSaveRef.current = true;
      return;
    }

    const prevValid = lastValidRef.current;
    const prevJson = lastSubmittedJsonRef.current;
    const payload = buildValidPayload(draftRef.current, prevValid);
    const payloadJson = JSON.stringify(payload);
    if (payloadJson === prevJson) {
      return;
    }

    inFlightRef.current = true;
    lastValidRef.current = payload;
    lastSubmittedJsonRef.current = payloadJson;

    try {
      await onSaveSettingsRef.current(payload);
      for (const key of Array.from(dirtyFieldsRef.current)) {
        if (fieldMatchesPayload(key, draftRef.current, payload)) {
          dirtyFieldsRef.current.delete(key);
        }
      }
    } catch (e) {
      lastValidRef.current = prevValid;
      lastSubmittedJsonRef.current = prevJson;
      notify.error(String(e));
    } finally {
      inFlightRef.current = false;
      if (queuedSaveRef.current) {
        queuedSaveRef.current = false;
        void runSave();
      }
    }
  }, []);

  const clearDebounce = useCallback(() => {
    if (debounceTimerRef.current !== null) {
      window.clearTimeout(debounceTimerRef.current);
      debounceTimerRef.current = null;
    }
  }, []);

  const scheduleSave = useCallback(() => {
    clearDebounce();
    debounceTimerRef.current = window.setTimeout(() => {
      debounceTimerRef.current = null;
      void runSave();
    }, TEXT_SAVE_DEBOUNCE_MS);
  }, [clearDebounce, runSave]);

  const flushSave = useCallback(() => {
    clearDebounce();
    void runSave();
  }, [clearDebounce, runSave]);

  useEffect(() => {
    return () => {
      if (debounceTimerRef.current !== null) {
        window.clearTimeout(debounceTimerRef.current);
        debounceTimerRef.current = null;
        void runSave();
      }
    };
  }, [runSave]);

  const applyPatch = useCallback(
    (patch: Partial<SettingsDraft>, immediate: boolean) => {
      for (const key of Object.keys(patch) as Array<keyof SettingsDraft>) {
        dirtyFieldsRef.current.add(key);
      }
      const next = { ...draftRef.current, ...patch };
      draftRef.current = next;
      setDraft(next);
      if (immediate) {
        flushSave();
      } else {
        scheduleSave();
      }
    },
    [flushSave, scheduleSave],
  );

  const handleThemeChange = useCallback(
    (next: 'system' | 'light' | 'dark') => {
      onPreviewTheme(next);
      applyPatch({ theme: next }, true);
    },
    [applyPatch, onPreviewTheme],
  );

  const handleProxyModeChange = useCallback(
    (next: ProxyMode) => {
      if (next === 'custom' && !draftRef.current.proxyUrl.trim() && detectedProxy) {
        applyPatch({ proxyMode: next, proxyUrl: detectedProxy }, true);
        return;
      }
      applyPatch({ proxyMode: next }, true);
    },
    [applyPatch, detectedProxy],
  );

  const handleProxyUrlChange = useCallback(
    (next: string) => {
      if (draftRef.current.proxyMode === 'system') {
        applyPatch({ proxyMode: 'custom', proxyUrl: next }, false);
      } else {
        applyPatch({ proxyUrl: next }, false);
      }
    },
    [applyPatch],
  );

  const handleFieldFocus = useCallback((field: SettingsTextField) => {
    focusedFieldRef.current = field;
  }, []);

  const handleFieldBlur = useCallback(
    (field: SettingsTextField) => {
      if (focusedFieldRef.current === field) {
        focusedFieldRef.current = null;
      }
      flushSave();
    },
    [flushSave],
  );

  const handlePickAdbPath = useCallback(async () => {
    const selected = await open({
      multiple: false,
      defaultPath: draftRef.current.adbPath || undefined,
      title: '选择 adb.exe 可执行文件',
      filters: [{ name: '可执行文件', extensions: ['exe'] }],
    });
    if (typeof selected === 'string' && selected.trim()) {
      applyPatch({ adbPath: selected }, true);
    }
  }, [applyPatch]);

  const handleScanProxy = useCallback(async () => {
    setScanningProxy(true);
    try {
      const found = await onScanSystemProxy();
      setDetectedProxy(found);
      if (draftRef.current.proxyMode === 'custom') {
        if (found) {
          applyPatch({ proxyUrl: found }, true);
          notify.success(`已填入系统代理：${found}`);
        } else {
          notify.info('当前未检测到系统代理');
        }
      } else if (found) {
        notify.success(`已检测到系统代理：${found}`);
      } else {
        notify.info('当前未检测到系统代理（将直连）');
      }
    } catch (e) {
      notify.error(String(e));
    } finally {
      setScanningProxy(false);
    }
  }, [applyPatch, onScanSystemProxy]);

  return {
    draft,
    detectedProxy,
    scanningProxy,
    updateText: (field: SettingsTextField, value: string) =>
      applyPatch({ [field]: value } as Partial<SettingsDraft>, false),
    updateToggle: (
      field:
        | 'autostart'
        | 'minimizeToTray'
        | 'allowLanWebhook'
        | 'autoUsbTunnel'
        | 'blockRemotePairing',
      value: boolean,
    ) => applyPatch({ [field]: value } as Partial<SettingsDraft>, true),
    handleThemeChange,
    handleProxyModeChange,
    handleProxyUrlChange,
    handleFieldFocus,
    handleFieldBlur,
    handlePickAdbPath,
    handleScanProxy,
  };
}
