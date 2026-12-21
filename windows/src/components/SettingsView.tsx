import { useEffect, useRef, useState } from 'react';
import { open } from '@tauri-apps/plugin-dialog';
import { revealItemInDir } from '@tauri-apps/plugin-opener';
import {
  Ban,
  Copy,
  FolderOpen,
  Globe,
  Monitor,
  Moon,
  RefreshCw,
  Save,
  Shield,
  SlidersHorizontal,
  Sun,
} from 'lucide-react';
import { GlassButton } from '@/components/liquid-glass/glass-button';
import { GlassInput } from '@/components/liquid-glass/glass-input';
import { GlassTabs } from '@/components/liquid-glass/glass-tabs';
import { Switch } from '@/components/liquid-glass/controls/Switch';
import { toast } from '@/components/liquid-glass/glass-toast';
import type { AndroidUpdateManifest, AppConfig, ProxyConfig, ProxyMode } from '@/types';

interface SettingsViewProps {
  config: AppConfig;
  configDir: string;
  appVersion: string;
  androidUpdate: AndroidUpdateManifest | null;
  selfElevated: boolean;
  systemProxy: string | null;
  onScanSystemProxy: () => Promise<string | null>;
  onPreviewTheme: (mode: 'system' | 'light' | 'dark') => void;
  onSaveSettings: (payload: {
    serverName: string;
    port: number;
    theme: 'system' | 'light' | 'dark';
    autostart: boolean;
    minimizeToTray: boolean;
    allowLanWebhook: boolean;
    adbPath: string;
    autoUsbTunnel: boolean;
    remoteUrl: string;
    blockRemotePairing: boolean;
    proxy: ProxyConfig;
  }) => Promise<void>;
  onRelaunchAdmin: () => Promise<void>;
}

export function SettingsView({
  config,
  configDir,
  appVersion,
  androidUpdate,
  selfElevated,
  systemProxy,
  onScanSystemProxy,
  onPreviewTheme,
  onSaveSettings,
  onRelaunchAdmin,
}: SettingsViewProps) {
  const [serverName, setServerName] = useState(config.serverName);
  const [port, setPort] = useState(String(config.port));
  const [theme, setTheme] = useState<'system' | 'light' | 'dark'>(config.theme);
  const [autostart, setAutostart] = useState(config.autostart);
  const [minimizeToTray, setMinimizeToTray] = useState(config.minimizeToTray);
  const [allowLanWebhook, setAllowLanWebhook] = useState(config.allowLanWebhook);
  const [adbPath, setAdbPath] = useState(config.adbPath);
  const [autoUsbTunnel, setAutoUsbTunnel] = useState(config.autoUsbTunnel ?? true);
  const [remoteUrl, setRemoteUrl] = useState(config.remoteUrl ?? '');
  const [blockRemotePairing, setBlockRemotePairing] = useState(
    config.blockRemotePairing ?? true,
  );
  const [proxyMode, setProxyMode] = useState<ProxyMode>(config.proxy?.mode ?? 'system');
  const [proxyUrl, setProxyUrl] = useState(config.proxy?.url ?? '');
  const [detectedProxy, setDetectedProxy] = useState<string | null>(systemProxy);
  const [scanningProxy, setScanningProxy] = useState(false);
  const [saving, setSaving] = useState(false);

  const serverSnapshot = JSON.stringify({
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
    proxyMode: config.proxy?.mode ?? 'system',
    proxyUrl: config.proxy?.url ?? '',
  });
  const lastSyncedRef = useRef(serverSnapshot);

  useEffect(() => {
    setDetectedProxy(systemProxy);
  }, [systemProxy]);

  useEffect(() => {
    if (serverSnapshot === lastSyncedRef.current) return;
    lastSyncedRef.current = serverSnapshot;
    setServerName(config.serverName);
    setPort(String(config.port));
    setTheme(config.theme);
    setAutostart(config.autostart);
    setMinimizeToTray(config.minimizeToTray);
    setAllowLanWebhook(config.allowLanWebhook);
    setAdbPath(config.adbPath);
    setAutoUsbTunnel(config.autoUsbTunnel ?? true);
    setRemoteUrl(config.remoteUrl ?? '');
    setBlockRemotePairing(config.blockRemotePairing ?? true);
    setProxyMode(config.proxy?.mode ?? 'system');
    setProxyUrl(config.proxy?.url ?? '');
  }, [serverSnapshot, config]);

  const webhookCmd = `Invoke-RestMethod -Method Post -Uri "http://127.0.0.1:${config.port}/api/notify" -ContentType "application/json" -Body '{"title":"Agent 已完成","body":"可以回来验收了","level":"success","vibrate":true,"wakeScreen":true}'`;

  const handlePickAdbPath = async () => {
    const selected = await open({
      multiple: false,
      defaultPath: adbPath || undefined,
      title: '选择 adb.exe 可执行文件',
      filters: [{ name: '可执行文件', extensions: ['exe'] }],
    });
    if (typeof selected === 'string' && selected.trim()) {
      setAdbPath(selected);
    }
  };

  const handleScanProxy = async () => {
    setScanningProxy(true);
    try {
      const found = await onScanSystemProxy();
      setDetectedProxy(found);
      if (proxyMode === 'custom') {
        if (found) {
          setProxyUrl(found);
          toast.success(`已填入系统代理：${found}`);
        } else {
          toast.info('当前未检测到系统代理');
        }
      } else if (found) {
        toast.success(`已检测到系统代理：${found}`);
      } else {
        toast.info('当前未检测到系统代理（将直连）');
      }
    } catch (e) {
      toast.error(String(e));
    } finally {
      setScanningProxy(false);
    }
  };

  const handleSave = async () => {
    const parsedPort = Number(port);
    if (!Number.isInteger(parsedPort) || parsedPort < 1024 || parsedPort > 65535) {
      toast.error('端口需在 1024 - 65535 之间');
      return;
    }
    if (proxyMode === 'custom' && !proxyUrl.trim()) {
      toast.error('请输入代理地址，或切换为系统代理 / 直连');
      return;
    }
    const portChanged = parsedPort !== config.port;
    setSaving(true);
    try {
      await onSaveSettings({
        serverName,
        port: parsedPort,
        theme,
        autostart,
        minimizeToTray,
        allowLanWebhook,
        adbPath,
        autoUsbTunnel,
        remoteUrl: remoteUrl.trim(),
        blockRemotePairing,
        proxy: {
          mode: proxyMode,
          url: proxyUrl.trim(),
        },
      });
      toast.success(portChanged ? '设置已保存（修改端口需重启软件生效）' : '设置已保存');
    } catch (e) {
      toast.error(String(e));
    } finally {
      setSaving(false);
    }
  };

  return (
    <div className="space-y-4">
      <div className="space-y-4 rounded-2xl border border-[var(--hairline)] bg-[var(--surface-card)] p-5">
        <div className="flex items-center justify-between">
          <span className="text-[14px] font-semibold">外观与常规设置</span>
          <GlassButton
            size="sm"
            material="tinted"
            disabled={saving}
            onClick={() => void handleSave()}
            icon={<Save />}
            iconPosition="start"
            className="bg-[#007AFF] text-white dark:bg-[#0A84FF]"
          >
            {saving ? '保存中...' : '保存设置'}
          </GlassButton>
        </div>

        <div className="flex items-center justify-between">
          <span className="text-[13px]">主题模式</span>
          <GlassTabs<'system' | 'light' | 'dark'>
            aria-label="主题模式"
            size="sm"
            value={theme}
            onValueChange={(next) => {
              setTheme(next);
              onPreviewTheme(next);
            }}
            highlightClassName="bg-white dark:bg-[#232B3B]"
            options={[
              { value: 'system', label: '跟随系统', icon: <Monitor /> },
              { value: 'light', label: '浅色', icon: <Sun /> },
              { value: 'dark', label: '深色', icon: <Moon /> },
            ]}
          />
        </div>

        <div className="grid grid-cols-2 gap-3">
          <div>
            <div className="mb-1 text-[12px] text-[var(--text-muted)]">主机展示名称</div>
            <GlassInput size="sm" value={serverName} onValueChange={setServerName} />
          </div>
          <div>
            <div className="mb-1 text-[12px] text-[var(--text-muted)]">服务端口</div>
            <GlassInput size="sm" value={port} onValueChange={setPort} />
          </div>
        </div>

        <div>
          <div className="mb-1 text-[12px] text-[var(--text-muted)]">ADB 可执行路径（USB 极速隧道）</div>
          <div className="flex items-center gap-2">
            <GlassInput
              size="sm"
              clearable={false}
              value={adbPath}
              onValueChange={setAdbPath}
              className="w-full min-w-0 flex-1"
            />
            <GlassButton
              size="sm"
              onClick={() => void handlePickAdbPath()}
              icon={<FolderOpen />}
              iconPosition="start"
            >
              选择文件
            </GlassButton>
          </div>
        </div>

        <div className="space-y-2">
          <div className="flex items-center justify-between gap-2">
            <span className="text-[12px] text-[var(--text-muted)]">网络代理</span>
            <GlassTabs<ProxyMode>
              aria-label="网络代理模式"
              size="sm"
              value={proxyMode}
              onValueChange={(next) => {
                setProxyMode(next);
                if (next === 'custom' && !proxyUrl.trim() && detectedProxy) {
                  setProxyUrl(detectedProxy);
                }
              }}
              highlightClassName="bg-white dark:bg-[#232B3B]"
              options={[
                { value: 'system', label: '系统代理', icon: <Globe /> },
                { value: 'custom', label: '自定义', icon: <SlidersHorizontal /> },
                { value: 'direct', label: '直连', icon: <Ban /> },
              ]}
            />
          </div>
          {proxyMode !== 'direct' && (
            <div className="flex items-center gap-2">
              <GlassInput
                size="sm"
                clearable={false}
                value={proxyMode === 'system' ? (detectedProxy ?? '') : proxyUrl}
                onValueChange={(next) => {
                  if (proxyMode === 'system') {
                    setProxyMode('custom');
                  }
                  setProxyUrl(next);
                }}
                placeholder={
                  proxyMode === 'system'
                    ? '未检测到系统代理（可直接输入覆盖）'
                    : 'http://127.0.0.1:7897 或 socks5://127.0.0.1:7897'
                }
                className="w-full min-w-0 flex-1"
                inputClassName="font-mono"
              />
              <GlassButton
                size="sm"
                disabled={scanningProxy}
                onClick={() => void handleScanProxy()}
                icon={<RefreshCw className={scanningProxy ? 'animate-spin' : ''} />}
                iconPosition="start"
              >
                扫描系统代理
              </GlassButton>
            </div>
          )}
        </div>

        <div className="grid grid-cols-3 gap-4 pt-1">
          <Switch
            size="sm"
            color="#007AFF"
            checked={autostart}
            onChange={setAutostart}
            label="开机自动启动"
            description="静默最小化到系统托盘"
          />
          <Switch
            size="sm"
            color="#007AFF"
            checked={minimizeToTray}
            onChange={setMinimizeToTray}
            label="点关闭隐藏至托盘"
            description="保持后台无线连接不断开"
          />
          <Switch
            size="sm"
            color="#10B981"
            checked={autoUsbTunnel}
            onChange={setAutoUsbTunnel}
            label="插线自动 USB 隧道"
            description="自动映射并通知手机切 USB"
          />
        </div>
      </div>

      {/* Remote Direct Access (Tailscale / Custom Remote) Card */}
      <div className="space-y-3 rounded-2xl border border-[var(--hairline)] bg-[var(--surface-card)] p-5">
        <div className="flex items-center justify-between">
          <div className="flex items-center gap-2">
            <Globe className="h-4 w-4 text-emerald-500" />
            <span className="text-[14px] font-semibold">跨网直连访问（Tailscale / 远程）</span>
          </div>
          <span className="font-mono text-[11px] text-[var(--text-muted)]">
            监听端口：{config.port}
          </span>
        </div>

        <div>
          <div className="mb-1 text-[12px] text-[var(--text-muted)]">
            Tailscale IP 或远程地址（可直接填 IP 如 100.116.7.63，扫码配对会自动同步给手机）
          </div>
          <GlassInput
            size="sm"
            value={remoteUrl}
            onValueChange={setRemoteUrl}
            placeholder="100.116.7.63"
            inputClassName="font-mono"
          />
        </div>

        <div className="pt-1">
          <Switch
            size="sm"
            color="#10B981"
            checked={blockRemotePairing}
            onChange={setBlockRemotePairing}
            label="禁止通过反向代理进行首次配对（推荐）"
            description="防止公网反向代理暴露首次配对入口，Tailscale 私有组网或局域网不受影响"
          />
        </div>
      </div>

      {/* Webhook & Privilege Card */}
      <div className="space-y-3 rounded-2xl border border-[var(--hairline)] bg-[var(--surface-card)] p-5">
        <div className="flex items-center justify-between">
          <span className="text-[14px] font-semibold">本地通知回传 Webhook（AI / 构建提醒）</span>
          <GlassButton
            size="sm"
            onClick={() => {
              void navigator.clipboard.writeText(webhookCmd);
              toast.success('已复制 PowerShell 调用示例');
            }}
            icon={<Copy />}
            iconPosition="start"
          >
            复制调用命令
          </GlassButton>
        </div>
        <div className="break-all rounded-xl border border-[var(--hairline)] bg-black/5 p-3 font-mono text-[11px] text-[var(--text-secondary)] dark:bg-white/5">
          {webhookCmd}
        </div>
        <div className="pt-1">
          <Switch
            size="sm"
            color="#5E5CE6"
            checked={allowLanWebhook}
            onChange={setAllowLanWebhook}
            label="允许局域网携带 Bearer Token 调用 Webhook"
            description={`默认仅本机 127.0.0.1 免密调用；Token: ${config.webhookToken}`}
          />
        </div>
      </div>

      {/* Storage, Privilege & Version Footer */}
      <div className="flex flex-wrap items-center justify-between gap-3 rounded-2xl border border-[var(--hairline)] bg-[var(--surface-card)] px-5 py-4">
        <div className="space-y-0.5 text-[12px]">
          <div className="font-semibold">
            Muse Helm <span className="font-mono text-[var(--accent)]">V{appVersion}</span>
            {androidUpdate ? (
              <span className="ml-2 font-mono text-[11px] font-normal text-emerald-600 dark:text-emerald-400">
                · Android OTA V{androidUpdate.versionName} ({(androidUpdate.sizeBytes / 1024 / 1024).toFixed(1)} MB)
              </span>
            ) : (
              <span className="ml-2 text-[11px] font-normal text-[var(--text-muted)]">
                · 未检测到本地 Android OTA 包
              </span>
            )}
          </div>
          <div className="font-mono text-[11px] text-[var(--text-muted)]">
            配置目录：{configDir}
          </div>
        </div>
        <div className="flex items-center gap-2">
          <GlassButton
            size="sm"
            onClick={() => void revealItemInDir(configDir)}
            icon={<FolderOpen />}
            iconPosition="start"
          >
            打开配置目录
          </GlassButton>
          {!selfElevated && (
            <GlassButton
              size="sm"
              onClick={() => void onRelaunchAdmin()}
              icon={<Shield />}
              iconPosition="start"
            >
              以管理员权限重启
            </GlassButton>
          )}
        </div>
      </div>
    </div>
  );
}
