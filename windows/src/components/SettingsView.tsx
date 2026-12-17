import { useEffect, useRef, useState } from 'react';
import { open } from '@tauri-apps/plugin-dialog';
import { revealItemInDir } from '@tauri-apps/plugin-opener';
import { Copy, FolderOpen, Monitor, Moon, Save, Shield, Sun } from 'lucide-react';
import { GlassButton } from '@/components/liquid-glass/glass-button';
import { GlassInput } from '@/components/liquid-glass/glass-input';
import { GlassTabs } from '@/components/liquid-glass/glass-tabs';
import { Switch } from '@/components/liquid-glass/controls/Switch';
import { toast } from '@/components/liquid-glass/glass-toast';
import type { AppConfig } from '@/types';

interface SettingsViewProps {
  config: AppConfig;
  configDir: string;
  appVersion: string;
  selfElevated: boolean;
  onPreviewTheme: (mode: 'system' | 'light' | 'dark') => void;
  onSaveSettings: (payload: {
    serverName: string;
    port: number;
    theme: 'system' | 'light' | 'dark';
    autostart: boolean;
    minimizeToTray: boolean;
    allowLanWebhook: boolean;
    adbPath: string;
  }) => Promise<void>;
  onRelaunchAdmin: () => Promise<void>;
}

export function SettingsView({
  config,
  configDir,
  appVersion,
  selfElevated,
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
  const [saving, setSaving] = useState(false);

  const serverSnapshot = JSON.stringify({
    serverName: config.serverName,
    port: config.port,
    theme: config.theme,
    autostart: config.autostart,
    minimizeToTray: config.minimizeToTray,
    allowLanWebhook: config.allowLanWebhook,
    adbPath: config.adbPath,
  });
  const lastSyncedRef = useRef(serverSnapshot);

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

  const handleSave = async () => {
    const parsedPort = Number(port);
    if (!Number.isInteger(parsedPort) || parsedPort < 1024 || parsedPort > 65535) {
      toast.error('端口需在 1024 - 65535 之间');
      return;
    }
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
      });
      toast.success('设置已保存（修改端口需重启软件生效）');
    } catch (e) {
      toast.error(String(e));
    } finally {
      setSaving(false);
    }
  };

  return (
    <div className="space-y-4">
      <div className="space-y-4 rounded-2xl border border-[var(--hairline)] bg-[var(--surface-card)] p-5 backdrop-blur-md">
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

        <div className="grid grid-cols-2 gap-4 pt-1">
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
        </div>
      </div>

      {/* Webhook & Privilege Card */}
      <div className="space-y-3 rounded-2xl border border-[var(--hairline)] bg-[var(--surface-card)] p-5 backdrop-blur-md">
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
      <div className="flex flex-wrap items-center justify-between gap-3 rounded-2xl border border-[var(--hairline)] bg-[var(--surface-card)] px-5 py-4 backdrop-blur-md">
        <div className="space-y-0.5 text-[12px]">
          <div className="font-semibold">
            Muse_Helm <span className="font-mono text-[var(--accent)]">V{appVersion}</span>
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
