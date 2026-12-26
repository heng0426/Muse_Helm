import { useEffect, useRef, useState } from 'react';
import { open } from '@tauri-apps/plugin-dialog';
import { revealItemInDir } from '@tauri-apps/plugin-opener';
import {
  Ban,
  Copy,
  Download,
  FolderOpen,
  Globe,
  Layers,
  Monitor,
  Moon,
  RefreshCw,
  Save,
  Shield,
  SlidersHorizontal,
  Smartphone,
  Sparkles,
  Sun,
} from 'lucide-react';
import {
  Button,
  Card,
  Chip,
  Description,
  Input,
  Label,
  Radio,
  RadioGroup,
  Separator,
  Surface,
  Switch,
  Tabs,
  TextField,
  Tooltip,
} from '@heroui/react';
import { notify } from '@/lib/notify';
import type { GeneralSettingsPayload } from '@/shell-types';
import type {
  AndroidUpdateManifest,
  AppConfig,
  AppUpdateStatus,
  ProxyMode,
  UiStyle,
} from '@/types';

interface HeroSettingsViewProps {
  config: AppConfig;
  configDir: string;
  appVersion: string;
  androidUpdate: AndroidUpdateManifest | null;
  updateStatus: AppUpdateStatus | null;
  selfElevated: boolean;
  systemProxy: string | null;
  onScanSystemProxy: () => Promise<string | null>;
  onPreviewTheme: (mode: 'system' | 'light' | 'dark') => void;
  uiStyle: UiStyle;
  onChangeUiStyle: (style: UiStyle) => Promise<void>;
  onSaveSettings: (payload: GeneralSettingsPayload) => Promise<void>;
  onSaveUpdateSettings: (payload: {
    autoCheck: boolean;
    autoSyncAndroidOta: boolean;
  }) => Promise<void>;
  onCheckUpdate: () => Promise<void>;
  onOpenUpdateDialog: () => void;
  onSyncAndroidOta: () => Promise<void>;
  onRelaunchAdmin: () => Promise<void>;
}

function SettingSwitchRow({
  label,
  description,
  checked,
  onChange,
}: {
  label: string;
  description: string;
  checked: boolean;
  onChange: (checked: boolean) => void;
}) {
  return (
    <div className="flex items-center justify-between gap-4 py-2.5 first:pt-0 last:pb-0">
      <div className="min-w-0 space-y-0.5">
        <div className="text-[13px] font-medium text-foreground">{label}</div>
        <div className="text-xs text-muted">{description}</div>
      </div>
      <Switch
        size="sm"
        aria-label={label}
        isSelected={checked}
        onChange={onChange}
        className="shrink-0"
      >
        <Switch.Content>
          <Switch.Control>
            <Switch.Thumb />
          </Switch.Control>
        </Switch.Content>
      </Switch>
    </div>
  );
}

export function HeroSettingsView({
  config,
  configDir,
  appVersion,
  androidUpdate,
  updateStatus,
  selfElevated,
  systemProxy,
  onScanSystemProxy,
  onPreviewTheme,
  uiStyle,
  onChangeUiStyle,
  onSaveSettings,
  onSaveUpdateSettings,
  onCheckUpdate,
  onOpenUpdateDialog,
  onSyncAndroidOta,
  onRelaunchAdmin,
}: HeroSettingsViewProps) {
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
  };

  const handleSave = async () => {
    const parsedPort = Number(port);
    if (!Number.isInteger(parsedPort) || parsedPort < 1024 || parsedPort > 65535) {
      notify.error('端口需在 1024 - 65535 之间');
      return;
    }
    if (proxyMode === 'custom' && !proxyUrl.trim()) {
      notify.error('请输入代理地址，或切换为系统代理 / 直连');
      return;
    }
    const portChanged = parsedPort !== config.port;
    setSaving(true);
    try {
      await onSaveSettings({
        serverName,
        port: parsedPort,
        theme,
        uiStyle,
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
      notify.success(portChanged ? '设置已保存（修改端口需重启软件生效）' : '设置已保存');
    } catch (e) {
      notify.error(String(e));
    } finally {
      setSaving(false);
    }
  };

  return (
    <div className="space-y-5">
      {/* Section 1: Appearance & Style */}
      <Card className="p-5">
        <Card.Header className="min-h-8 flex-row items-center justify-between gap-3">
          <Card.Title className="text-[15px]">外观与界面风格</Card.Title>
          <Button
            size="sm"
            variant="primary"
            isPending={saving}
            onPress={() => void handleSave()}
            className="[&_svg]:size-3.5"
          >
            <Save />
            {saving ? '保存中...' : '保存设置'}
          </Button>
        </Card.Header>

        <Card.Content className="space-y-4 pt-2">
          <RadioGroup
            aria-label="界面风格"
            variant="secondary"
            value={uiStyle}
            onChange={(val) => {
              if (val === 'heroui' || val === 'glass') {
                void onChangeUiStyle(val);
              }
            }}
            className="gap-2.5"
          >
            <Label className="text-xs text-muted">界面风格（实时生效）</Label>
            <div className="grid grid-cols-2 gap-3">
              <Radio value="heroui" className="group h-full w-full">
                <Radio.Content className="relative flex h-full w-full cursor-pointer items-start gap-3 rounded-2xl border border-border bg-surface-secondary/70 p-4 transition-all data-[hovered=true]:bg-surface-secondary data-[selected=true]:border-accent data-[selected=true]:bg-accent-soft/65 group-data-[selected=true]:border-accent group-data-[selected=true]:bg-accent-soft/65">
                  <div className="flex size-9 shrink-0 items-center justify-center rounded-xl bg-accent-soft text-accent">
                    <Sparkles className="size-4" />
                  </div>
                  <div className="min-w-0 flex-1 pr-6">
                    <div className="text-[13.5px] font-semibold text-foreground">
                      HeroUI 现代控制台
                    </div>
                    <Description className="mt-0.5 text-xs">
                      左侧边栏导航与清晰 Surface 层级，专注桌面端操控效率
                    </Description>
                  </div>
                  <Radio.Control className="absolute top-3.5 right-3.5">
                    <Radio.Indicator />
                  </Radio.Control>
                </Radio.Content>
              </Radio>

              <Radio value="glass" className="group h-full w-full">
                <Radio.Content className="relative flex h-full w-full cursor-pointer items-start gap-3 rounded-2xl border border-border bg-surface-secondary/70 p-4 transition-all data-[hovered=true]:bg-surface-secondary data-[selected=true]:border-accent data-[selected=true]:bg-accent-soft/65 group-data-[selected=true]:border-accent group-data-[selected=true]:bg-accent-soft/65">
                  <div className="flex size-9 shrink-0 items-center justify-center rounded-xl bg-default text-foreground">
                    <Layers className="size-4" />
                  </div>
                  <div className="min-w-0 flex-1 pr-6">
                    <div className="text-[13.5px] font-semibold text-foreground">
                      液态玻璃（经典版）
                    </div>
                    <Description className="mt-0.5 text-xs">
                      保留原版顶部胶囊导航与 WebGL 液态折射质感
                    </Description>
                  </div>
                  <Radio.Control className="absolute top-3.5 right-3.5">
                    <Radio.Indicator />
                  </Radio.Control>
                </Radio.Content>
              </Radio>
            </div>
          </RadioGroup>

          <Separator />

          <div className="flex flex-wrap items-center justify-between gap-3">
            <span className="text-[13px] font-medium text-foreground">深浅主题模式</span>
            <Tabs
              selectedKey={theme}
              onSelectionChange={(key) => {
                if (key === 'system' || key === 'light' || key === 'dark') {
                  setTheme(key);
                  onPreviewTheme(key);
                }
              }}
              className="w-auto"
            >
              <Tabs.ListContainer>
                <Tabs.List aria-label="深浅主题模式" className="p-0.5">
                  <Tabs.Tab id="system" className="h-8 gap-1.5 px-3 text-xs">
                    <Monitor className="size-3.5" />
                    跟随系统
                    <Tabs.Indicator />
                  </Tabs.Tab>
                  <Tabs.Tab id="light" className="h-8 gap-1.5 px-3 text-xs">
                    <Sun className="size-3.5" />
                    浅色
                    <Tabs.Indicator />
                  </Tabs.Tab>
                  <Tabs.Tab id="dark" className="h-8 gap-1.5 px-3 text-xs">
                    <Moon className="size-3.5" />
                    深色
                    <Tabs.Indicator />
                  </Tabs.Tab>
                </Tabs.List>
              </Tabs.ListContainer>
            </Tabs>
          </div>
        </Card.Content>
      </Card>

      {/* Section 2: General & Network */}
      <Card className="p-5">
        <Card.Header className="min-h-7">
          <Card.Title className="text-[15px]">常规与网络连接</Card.Title>
        </Card.Header>

        <Card.Content className="space-y-4 pt-2">
          <div className="grid grid-cols-12 gap-4">
            <div className="col-span-8">
              <TextField
                fullWidth
                variant="secondary"
                value={serverName}
                onChange={setServerName}
              >
                <Label className="text-xs text-muted">主机展示名称</Label>
                <Input variant="secondary" className="h-9 text-[13px]" />
              </TextField>
            </div>
            <div className="col-span-4">
              <TextField fullWidth variant="secondary" value={port} onChange={setPort}>
                <Label className="text-xs text-muted">服务端口</Label>
                <Input variant="secondary" className="h-9 font-mono text-[13px] tabular-nums" />
              </TextField>
            </div>
          </div>

          <div className="flex items-end gap-2">
            <TextField fullWidth variant="secondary" value={adbPath} onChange={setAdbPath}>
              <Label className="text-xs text-muted">ADB 可执行路径（USB 极速隧道）</Label>
              <Input variant="secondary" className="h-9 font-mono text-[12.5px]" />
            </TextField>
            <Button
              size="sm"
              variant="secondary"
              onPress={() => void handlePickAdbPath()}
              className="h-9 shrink-0 [&_svg]:size-3.5"
            >
              <FolderOpen />
              选择文件
            </Button>
          </div>

          <Separator />

          <div className="space-y-3">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <span className="text-[13px] font-medium text-foreground">网络代理</span>
              <Tabs
                selectedKey={proxyMode}
                onSelectionChange={(key) => {
                  if (key === 'system' || key === 'custom' || key === 'direct') {
                    setProxyMode(key);
                    if (key === 'custom' && !proxyUrl.trim() && detectedProxy) {
                      setProxyUrl(detectedProxy);
                    }
                  }
                }}
                className="w-auto"
              >
                <Tabs.ListContainer>
                  <Tabs.List aria-label="网络代理模式" className="p-0.5">
                    <Tabs.Tab id="system" className="h-8 gap-1.5 px-3 text-xs">
                      <Globe className="size-3.5" />
                      系统代理
                      <Tabs.Indicator />
                    </Tabs.Tab>
                    <Tabs.Tab id="custom" className="h-8 gap-1.5 px-3 text-xs">
                      <SlidersHorizontal className="size-3.5" />
                      自定义
                      <Tabs.Indicator />
                    </Tabs.Tab>
                    <Tabs.Tab id="direct" className="h-8 gap-1.5 px-3 text-xs">
                      <Ban className="size-3.5" />
                      直连
                      <Tabs.Indicator />
                    </Tabs.Tab>
                  </Tabs.List>
                </Tabs.ListContainer>
              </Tabs>
            </div>

            {proxyMode !== 'direct' && (
              <div className="flex items-center gap-2">
                <Input
                  variant="secondary"
                  value={proxyMode === 'system' ? (detectedProxy ?? '') : proxyUrl}
                  onChange={(e) => {
                    if (proxyMode === 'system') setProxyMode('custom');
                    setProxyUrl(e.target.value);
                  }}
                  placeholder={
                    proxyMode === 'system'
                      ? '未检测到系统代理（可直接输入覆盖）'
                      : 'http://127.0.0.1:7897 或 socks5://127.0.0.1:7897'
                  }
                  className="h-9 flex-1 font-mono text-[12.5px]"
                />
                <Button
                  size="sm"
                  variant="secondary"
                  isDisabled={scanningProxy}
                  onPress={() => void handleScanProxy()}
                  className="h-9 shrink-0 [&_svg]:size-3.5"
                >
                  <RefreshCw className={scanningProxy ? 'animate-spin' : undefined} />
                  扫描系统代理
                </Button>
              </div>
            )}
          </div>

          <Separator />

          <div className="divide-y divide-separator">
            <SettingSwitchRow
              label="开机自动启动"
              description="开机后静默最小化到系统托盘运行"
              checked={autostart}
              onChange={setAutostart}
            />
            <SettingSwitchRow
              label="关闭窗口时隐藏至托盘"
              description="保持后台服务与手机无线连接不断开"
              checked={minimizeToTray}
              onChange={setMinimizeToTray}
            />
            <SettingSwitchRow
              label="插线自动开启 USB 隧道"
              description="检测到 USB 调试手机后自动映射端口并通知切换"
              checked={autoUsbTunnel}
              onChange={setAutoUsbTunnel}
            />
          </div>
        </Card.Content>
      </Card>

      {/* Section 3: Remote Access & Webhook */}
      <Card className="p-5">
        <Card.Header className="min-h-7 flex-row items-center justify-between gap-2">
          <Card.Title className="text-[15px]">跨网访问与通知 Webhook</Card.Title>
          <span className="font-mono text-xs text-muted tabular-nums">
            监听端口 :{config.port}
          </span>
        </Card.Header>

        <Card.Content className="space-y-4 pt-2">
          <TextField fullWidth variant="secondary" value={remoteUrl} onChange={setRemoteUrl}>
            <Label className="text-xs text-muted">
              Tailscale IP 或远程地址（扫码配对将自动同步给手机）
            </Label>
            <Input variant="secondary" placeholder="100.116.7.63" className="h-9 font-mono text-[12.5px]" />
          </TextField>

          <SettingSwitchRow
            label="禁止通过反向代理进行首次配对"
            description="避免公网反代暴露配对入口，Tailscale 与局域网不受影响"
            checked={blockRemotePairing}
            onChange={setBlockRemotePairing}
          />

          <Separator />

          <div className="space-y-2.5">
            <div className="flex items-center justify-between gap-2">
              <span className="text-[13px] font-medium text-foreground">
                本地通知回传 Webhook（AI / 构建提醒）
              </span>
              <Button
                size="sm"
                variant="secondary"
                onPress={() => {
                  void navigator.clipboard.writeText(webhookCmd);
                  notify.success('已复制 PowerShell 调用示例');
                }}
                className="[&_svg]:size-3.5"
              >
                <Copy />
                复制命令
              </Button>
            </div>
            <Surface
              variant="secondary"
              className="break-all rounded-xl p-3 font-mono text-[11.5px] leading-relaxed text-foreground/85"
            >
              {webhookCmd}
            </Surface>
          </div>

          <SettingSwitchRow
            label="允许局域网携带 Bearer Token 调用 Webhook"
            description={`默认仅 127.0.0.1 免密调用；Token: ${config.webhookToken}`}
            checked={allowLanWebhook}
            onChange={setAllowLanWebhook}
          />
        </Card.Content>
      </Card>

      {/* Section 4: Version, Updates & System */}
      <Card className="p-5">
        <Card.Header className="min-h-12 flex-row items-center justify-between gap-4">
          <div className="min-w-0 flex-1 space-y-1">
            <div className="flex h-7 items-center gap-2">
              <Card.Title className="shrink-0 text-[15px]">
                Muse Helm{' '}
                <span className="font-mono text-accent">V{appVersion}</span>
              </Card.Title>
              {updateStatus?.latestWindows ? (
                <Chip
                  size="sm"
                  variant="soft"
                  color="accent"
                  className="shrink-0 whitespace-nowrap"
                >
                  {updateStatus.phase === 'downloading'
                    ? `下载中 ${updateStatus.percent}%`
                    : updateStatus.phase === 'verifying'
                      ? '校验中…'
                      : updateStatus.phase === 'ready_to_install'
                        ? `待重启更新 V${updateStatus.latestWindows.version}`
                        : `发现新版 V${updateStatus.latestWindows.version}`}
                </Chip>
              ) : updateStatus?.phase === 'up_to_date' && !updateStatus.error ? (
                <Chip size="sm" variant="soft" color="success" className="shrink-0 whitespace-nowrap">
                  已是最新
                </Chip>
              ) : null}
            </div>

            <div className="flex h-4.5 min-w-0 items-center gap-2 overflow-hidden whitespace-nowrap text-xs text-muted">
              <Tooltip>
                <Tooltip.Trigger className="min-w-0 truncate font-mono">
                  {configDir}
                </Tooltip.Trigger>
                <Tooltip.Content>{configDir}</Tooltip.Content>
              </Tooltip>
              {androidUpdate ? (
                <span className="shrink-0 font-mono text-success">
                  · Android OTA V{androidUpdate.versionName} (
                  {(androidUpdate.sizeBytes / 1024 / 1024).toFixed(1)} MB)
                </span>
              ) : (
                <span className="shrink-0">· 未缓存本地 Android OTA 包</span>
              )}
            </div>

            {updateStatus?.androidSyncMessage && (
              <div className="truncate text-xs text-foreground/80">
                {updateStatus.androidSyncMessage}
              </div>
            )}
          </div>

          <div className="flex shrink-0 items-center gap-2">
            {updateStatus?.androidSyncNeeded && updateStatus.latestAndroid && (
              <Button
                size="sm"
                variant="secondary"
                isDisabled={updateStatus.androidSyncing}
                onPress={() => void onSyncAndroidOta()}
                className="[&_svg]:size-3.5"
              >
                <Smartphone />
                {updateStatus.androidSyncing
                  ? '同步中…'
                  : `同步手机包 V${updateStatus.latestAndroid.versionName}`}
              </Button>
            )}

            {updateStatus?.latestWindows &&
            (!updateStatus.skipped ||
              updateStatus.phase === 'downloading' ||
              updateStatus.phase === 'verifying' ||
              updateStatus.phase === 'ready_to_install') ? (
              <Button
                size="sm"
                variant="primary"
                onPress={onOpenUpdateDialog}
                className="[&_svg]:size-3.5"
              >
                <Download />
                {updateStatus.phase === 'downloading'
                  ? `下载中 ${updateStatus.percent}%`
                  : updateStatus.phase === 'ready_to_install'
                    ? '重启并更新'
                    : `升级至 V${updateStatus.latestWindows.version}`}
              </Button>
            ) : (
              <Button
                size="sm"
                variant="secondary"
                isDisabled={updateStatus?.phase === 'checking'}
                onPress={() => void onCheckUpdate()}
                className="[&_svg]:size-3.5"
              >
                <RefreshCw
                  className={updateStatus?.phase === 'checking' ? 'animate-spin' : undefined}
                />
                {updateStatus?.phase === 'checking' ? '检查中...' : '检查更新'}
              </Button>
            )}

            <Button
              size="sm"
              variant="secondary"
              onPress={() => void revealItemInDir(configDir)}
              className="[&_svg]:size-3.5"
            >
              <FolderOpen />
              配置目录
            </Button>

            {!selfElevated && (
              <Button
                size="sm"
                variant="tertiary"
                onPress={() => void onRelaunchAdmin()}
                className="[&_svg]:size-3.5"
              >
                <Shield />
                管理员重启
              </Button>
            )}
          </div>
        </Card.Header>

        <Separator className="my-3" />

        <Card.Content className="divide-y divide-separator">
          <SettingSwitchRow
            label="启动时自动检查更新"
            description="每 6 小时静默检查 GitHub Release，发现新版仅轻量提示"
            checked={config.update?.autoCheck ?? true}
            onChange={(checked) =>
              void onSaveUpdateSettings({
                autoCheck: checked,
                autoSyncAndroidOta: config.update?.autoSyncAndroidOta ?? true,
              })
            }
          />
          <SettingSwitchRow
            label="同步拉取手机局域网安装包"
            description="更新电脑时顺带缓存同版 APK，手机连上电脑即享局域网秒升"
            checked={config.update?.autoSyncAndroidOta ?? true}
            onChange={(checked) =>
              void onSaveUpdateSettings({
                autoCheck: config.update?.autoCheck ?? true,
                autoSyncAndroidOta: checked,
              })
            }
          />
        </Card.Content>
      </Card>
    </div>
  );
}
