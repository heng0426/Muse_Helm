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
  Shield,
  SlidersHorizontal,
  Smartphone,
  Sparkles,
  Sun,
} from 'lucide-react';
import { GlassButton } from '@/components/liquid-glass/glass-button';
import { GlassInput } from '@/components/liquid-glass/glass-input';
import { GlassTabs } from '@/components/liquid-glass/glass-tabs';
import { Switch } from '@/components/liquid-glass/controls/Switch';
import { toast } from '@/components/liquid-glass/glass-toast';
import { useGeneralSettingsForm } from '@/lib/useGeneralSettingsForm';
import type { GeneralSettingsPayload } from '@/shell-types';
import type {
  AndroidUpdateManifest,
  AppConfig,
  AppUpdateStatus,
  ProxyMode,
  UiStyle,
} from '@/types';

interface SettingsViewProps {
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

export function SettingsView({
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
}: SettingsViewProps) {
  const {
    draft,
    detectedProxy,
    scanningProxy,
    updateText,
    updateToggle,
    handleThemeChange,
    handleProxyModeChange,
    handleProxyUrlChange,
    handleFieldFocus,
    handleFieldBlur,
    handlePickAdbPath,
    handleScanProxy,
  } = useGeneralSettingsForm({
    config,
    systemProxy,
    onScanSystemProxy,
    onPreviewTheme,
    onSaveSettings,
  });

  const webhookCmd = `Invoke-RestMethod -Method Post -Uri "http://127.0.0.1:${config.port}/api/notify" -ContentType "application/json" -Body '{"title":"Agent 已完成","body":"可以回来验收了","level":"success","vibrate":true,"wakeScreen":true}'`;

  return (
    <div className="space-y-4">
      <div className="space-y-4 rounded-2xl border border-[var(--hairline)] bg-[var(--surface-card)] p-5">
        <div className="text-[14px] font-semibold">外观与常规设置</div>

        <div className="flex items-center justify-between">
          <span className="text-[13px]">界面风格</span>
          <GlassTabs<UiStyle>
            aria-label="界面风格"
            size="sm"
            value={uiStyle}
            onValueChange={(next) => void onChangeUiStyle(next)}
            highlightClassName="bg-white dark:bg-[#232B3B]"
            options={[
              { value: 'heroui', label: 'HeroUI', icon: <Sparkles /> },
              { value: 'glass', label: '液态玻璃', icon: <Layers /> },
            ]}
          />
        </div>

        <div className="flex items-center justify-between">
          <span className="text-[13px]">主题模式</span>
          <GlassTabs<'system' | 'light' | 'dark'>
            aria-label="主题模式"
            size="sm"
            value={draft.theme}
            onValueChange={handleThemeChange}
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
            <GlassInput
              size="sm"
              value={draft.serverName}
              onValueChange={(v) => updateText('serverName', v)}
              onFocus={() => handleFieldFocus('serverName')}
              onBlur={() => handleFieldBlur('serverName')}
            />
          </div>
          <div>
            <div className="mb-1 text-[12px] text-[var(--text-muted)]">服务端口</div>
            <GlassInput
              size="sm"
              value={draft.port}
              onValueChange={(v) => updateText('port', v)}
              onFocus={() => handleFieldFocus('port')}
              onBlur={() => handleFieldBlur('port')}
            />
          </div>
        </div>

        <div>
          <div className="mb-1 text-[12px] text-[var(--text-muted)]">ADB 可执行路径（USB 极速隧道）</div>
          <div className="flex items-center gap-2">
            <GlassInput
              size="sm"
              clearable={false}
              value={draft.adbPath}
              onValueChange={(v) => updateText('adbPath', v)}
              onFocus={() => handleFieldFocus('adbPath')}
              onBlur={() => handleFieldBlur('adbPath')}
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
              value={draft.proxyMode}
              onValueChange={handleProxyModeChange}
              highlightClassName="bg-white dark:bg-[#232B3B]"
              options={[
                { value: 'system', label: '系统代理', icon: <Globe /> },
                { value: 'custom', label: '自定义', icon: <SlidersHorizontal /> },
                { value: 'direct', label: '直连', icon: <Ban /> },
              ]}
            />
          </div>
          {draft.proxyMode !== 'direct' && (
            <div className="flex items-center gap-2">
              <GlassInput
                size="sm"
                clearable={false}
                value={draft.proxyMode === 'system' ? (detectedProxy ?? '') : draft.proxyUrl}
                onValueChange={handleProxyUrlChange}
                onFocus={() => handleFieldFocus('proxyUrl')}
                onBlur={() => handleFieldBlur('proxyUrl')}
                placeholder={
                  draft.proxyMode === 'system'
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
            checked={draft.autostart}
            onChange={(checked) => updateToggle('autostart', checked)}
            label="开机自动启动"
            description="静默最小化到系统托盘"
          />
          <Switch
            size="sm"
            color="#007AFF"
            checked={draft.minimizeToTray}
            onChange={(checked) => updateToggle('minimizeToTray', checked)}
            label="点关闭隐藏至托盘"
            description="保持后台无线连接不断开"
          />
          <Switch
            size="sm"
            color="#10B981"
            checked={draft.autoUsbTunnel}
            onChange={(checked) => updateToggle('autoUsbTunnel', checked)}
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
            value={draft.remoteUrl}
            onValueChange={(v) => updateText('remoteUrl', v)}
            onFocus={() => handleFieldFocus('remoteUrl')}
            onBlur={() => handleFieldBlur('remoteUrl')}
            placeholder="100.116.7.63"
            inputClassName="font-mono"
          />
        </div>

        <div className="pt-1">
          <Switch
            size="sm"
            color="#10B981"
            checked={draft.blockRemotePairing}
            onChange={(checked) => updateToggle('blockRemotePairing', checked)}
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
            checked={draft.allowLanWebhook}
            onChange={(checked) => updateToggle('allowLanWebhook', checked)}
            label="允许局域网携带 Bearer Token 调用 Webhook"
            description={`默认仅本机 127.0.0.1 免密调用；Token: ${config.webhookToken}`}
          />
        </div>
      </div>

      {/* Storage, Privilege & Version Update Footer */}
      <div className="space-y-3 rounded-2xl border border-[var(--hairline)] bg-[var(--surface-card)] px-5 py-4">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="space-y-1 text-[12px]">
            <div className="flex flex-wrap items-center gap-2 font-semibold">
              <span>
                Muse Helm <span className="font-mono text-[var(--accent)]">V{appVersion}</span>
              </span>
              {updateStatus?.latestWindows ? (
                <button
                  type="button"
                  onClick={onOpenUpdateDialog}
                  className="inline-flex cursor-pointer items-center gap-1 rounded-full bg-[#007AFF]/14 px-2 py-0.5 font-mono text-[11px] font-semibold text-[#007AFF] transition-colors hover:bg-[#007AFF]/22 dark:bg-[#0A84FF]/20 dark:text-[#60A5FA]"
                >
                  {updateStatus.phase === 'downloading'
                    ? `下载中 ${updateStatus.percent}%`
                    : updateStatus.phase === 'verifying'
                      ? '校验中…'
                      : updateStatus.phase === 'ready_to_install'
                        ? `待重启更新 V${updateStatus.latestWindows.version}`
                        : `发现新版 V${updateStatus.latestWindows.version}`}
                </button>
              ) : updateStatus?.phase === 'up_to_date' && !updateStatus.error ? (
                <span className="rounded-full bg-emerald-500/12 px-2 py-0.5 text-[11px] font-medium text-emerald-600 dark:text-emerald-400">
                  已是最新
                </span>
              ) : null}

              {androidUpdate ? (
                <span className="font-mono text-[11px] font-normal text-emerald-600 dark:text-emerald-400">
                  · Android OTA V{androidUpdate.versionName} (
                  {(androidUpdate.sizeBytes / 1024 / 1024).toFixed(1)} MB)
                </span>
              ) : (
                <span className="text-[11px] font-normal text-[var(--text-muted)]">
                  · 未检测到本地 Android OTA 包
                </span>
              )}

              {updateStatus?.androidSyncNeeded && updateStatus.latestAndroid && (
                <button
                  type="button"
                  disabled={updateStatus.androidSyncing}
                  onClick={() => void onSyncAndroidOta()}
                  className="inline-flex cursor-pointer items-center gap-1 rounded-full bg-emerald-500/14 px-2 py-0.5 text-[11px] font-medium text-emerald-700 transition-colors hover:bg-emerald-500/22 disabled:opacity-50 dark:text-emerald-300"
                >
                  <Smartphone className="h-3 w-3" />
                  {updateStatus.androidSyncing
                    ? '同步手机包中…'
                    : `同步手机包 V${updateStatus.latestAndroid.versionName}`}
                </button>
              )}
            </div>
            <div className="font-mono text-[11px] text-[var(--text-muted)]">
              配置目录：{configDir}
            </div>
            {updateStatus?.androidSyncMessage && (
              <div className="text-[11px] text-[var(--text-secondary)]">
                {updateStatus.androidSyncMessage}
              </div>
            )}
          </div>
          <div className="flex flex-wrap items-center gap-2">
            {updateStatus?.latestWindows &&
            (!updateStatus.skipped ||
              updateStatus.phase === 'downloading' ||
              updateStatus.phase === 'verifying' ||
              updateStatus.phase === 'ready_to_install') ? (
              <GlassButton
                size="sm"
                material="tinted"
                onClick={onOpenUpdateDialog}
                icon={<Download />}
                iconPosition="start"
                className="bg-[#007AFF] text-white dark:bg-[#0A84FF]"
              >
                {updateStatus.phase === 'downloading'
                  ? `下载中 ${updateStatus.percent}%`
                  : updateStatus.phase === 'ready_to_install'
                    ? '重启并更新'
                    : `升级至 V${updateStatus.latestWindows.version}`}
              </GlassButton>
            ) : (
              <GlassButton
                size="sm"
                disabled={updateStatus?.phase === 'checking'}
                onClick={() => void onCheckUpdate()}
                icon={
                  <RefreshCw
                    className={updateStatus?.phase === 'checking' ? 'animate-spin' : ''}
                  />
                }
                iconPosition="start"
              >
                {updateStatus?.phase === 'checking' ? '检查中...' : '检查更新'}
              </GlassButton>
            )}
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

        <div className="grid grid-cols-2 gap-4 border-t border-[var(--hairline)] pt-3">
          <Switch
            size="sm"
            color="#007AFF"
            checked={config.update?.autoCheck ?? true}
            onChange={(checked) =>
              void onSaveUpdateSettings({
                autoCheck: checked,
                autoSyncAndroidOta: config.update?.autoSyncAndroidOta ?? true,
              })
            }
            label="启动时自动检查更新"
            description="每 6 小时静默检查 GitHub Release，仅红点轻提示"
          />
          <Switch
            size="sm"
            color="#10B981"
            checked={config.update?.autoSyncAndroidOta ?? true}
            onChange={(checked) =>
              void onSaveUpdateSettings({
                autoCheck: config.update?.autoCheck ?? true,
                autoSyncAndroidOta: checked,
              })
            }
            label="同步拉取手机局域网安装包"
            description="更新电脑时顺带缓存同版 APK，手机连上电脑即享局域网秒升"
          />
        </div>
      </div>
    </div>
  );
}
