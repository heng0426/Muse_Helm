import { useState } from 'react';
import {
  BellRing,
  Check,
  Cpu,
  Globe,
  Network,
  Pencil,
  RefreshCw,
  ShieldAlert,
  Smartphone,
  Trash2,
  Usb,
  Wifi,
  X,
} from 'lucide-react';
import { GlassButton } from '@/components/liquid-glass/glass-button';
import { GlassInput } from '@/components/liquid-glass/glass-input';
import { toast } from '@/components/liquid-glass/glass-toast';
import type {
  AdbTunnelResult,
  ConnectionTransport,
  DashboardPayload,
  DevicePlatform,
} from '@/types';

function renderTransportBadge(
  transport: ConnectionTransport | null | undefined,
  platform: DevicePlatform,
) {
  if (!transport) return null;
  switch (transport) {
    case 'tailscale':
      return (
        <span className="inline-flex items-center gap-1 rounded-full bg-emerald-500/15 px-2 py-0.5 text-[10px] font-semibold text-emerald-700 dark:text-emerald-300">
          <Network className="h-3 w-3" />
          Tailscale
        </span>
      );
    case 'lan':
      return (
        <span className="inline-flex items-center gap-1 rounded-full bg-sky-500/15 px-2 py-0.5 text-[10px] font-semibold text-sky-700 dark:text-sky-300">
          <Wifi className="h-3 w-3" />
          局域网
        </span>
      );
    case 'usb':
      return (
        <span className="inline-flex items-center gap-1 rounded-full bg-indigo-500/15 px-2 py-0.5 text-[10px] font-semibold text-indigo-700 dark:text-indigo-300">
          <Usb className="h-3 w-3" />
          {platform === 'web' ? '本机' : 'USB 隧道'}
        </span>
      );
    case 'remote':
      return (
        <span className="inline-flex items-center gap-1 rounded-full bg-amber-500/15 px-2 py-0.5 text-[10px] font-semibold text-amber-700 dark:text-amber-300">
          <Globe className="h-3 w-3" />
          远程反代
        </span>
      );
  }
}

interface ConnectViewProps {
  data: DashboardPayload;
  onRotateCode: () => Promise<void>;
  onRevokeDevice: (deviceId: string) => Promise<void>;
  onRenameDevice: (deviceId: string, customName: string | null) => Promise<void>;
  onEnableAdb: () => Promise<AdbTunnelResult>;
  onTestNotify: () => Promise<void>;
  onRelaunchAdmin: () => Promise<void>;
}

export function ConnectView({
  data,
  onRotateCode,
  onRevokeDevice,
  onRenameDevice,
  onEnableAdb,
  onTestNotify,
  onRelaunchAdmin,
}: ConnectViewProps) {
  const [rotating, setRotating] = useState(false);
  const [adbBusy, setAdbBusy] = useState(false);
  const [notifyBusy, setNotifyBusy] = useState(false);
  const [editingId, setEditingId] = useState<string | null>(null);
  const [draftName, setDraftName] = useState('');
  const [renaming, setRenaming] = useState(false);

  const commitRename = async (deviceId: string) => {
    setRenaming(true);
    try {
      const trimmed = draftName.trim();
      await onRenameDevice(deviceId, trimmed.length > 0 ? trimmed : null);
      setEditingId(null);
      setDraftName('');
    } catch (e) {
      toast.error(String(e));
    } finally {
      setRenaming(false);
    }
  };

  const handleRotate = async () => {
    setRotating(true);
    try {
      await onRotateCode();
      toast.success('已刷新配对二维码');
    } catch (e) {
      toast.error(String(e));
    } finally {
      setRotating(false);
    }
  };

  const handleAdb = async () => {
    setAdbBusy(true);
    try {
      const res = await onEnableAdb();
      if (res.ok) toast.success(res.message);
      else toast.error(res.message);
    } catch (e) {
      toast.error(String(e));
    } finally {
      setAdbBusy(false);
    }
  };

  const handleNotify = async () => {
    setNotifyBusy(true);
    try {
      await onTestNotify();
      toast.info('已向在线手机发送唤醒提醒');
    } catch (e) {
      toast.error(String(e));
    } finally {
      setNotifyBusy(false);
    }
  };

  return (
    <div className="space-y-4">
      {data.hud.elevatedWarning && !data.selfElevated && (
        <div className="flex items-center justify-between gap-4 rounded-2xl border border-amber-500/30 bg-amber-500/12 px-4 py-3">
          <div className="flex items-center gap-2.5 text-[13px] text-amber-800 dark:text-amber-200">
            <ShieldAlert className="h-4 w-4 shrink-0" />
            <span>
              当前检测到管理员权限窗口（{data.hud.foregroundApp || '未知'}），普通权限下无法向该窗口注入文字或光标。
            </span>
          </div>
          <GlassButton
            size="sm"
            material="tinted"
            onClick={() => void onRelaunchAdmin()}
            className="shrink-0 bg-amber-500 text-white"
          >
            提权重启
          </GlassButton>
        </div>
      )}

      {/* Live Status Strip */}
      <div className="grid grid-cols-3 gap-3">
        <div className="rounded-2xl border border-[var(--hairline)] bg-[var(--surface-card)] p-4">
          <div className="flex items-center gap-2 text-[12px] text-[var(--text-muted)]">
            <Wifi className="h-3.5 w-3.5 text-[var(--accent)]" />
            <span>无线监听地址</span>
          </div>
          <div className="mt-1.5 font-mono text-[15px] font-semibold tabular-nums">
            {data.endpoints.primaryIp}:{data.endpoints.port}
          </div>
          {data.endpoints.tailscaleIp &&
            data.endpoints.remoteUrl.replace(/^https?:\/\//i, '') !==
              `${data.endpoints.tailscaleIp}:${data.endpoints.port}` && (
              <div className="mt-1 font-mono text-[11px] text-[var(--text-muted)]">
                Tailscale: {data.endpoints.tailscaleIp}:{data.endpoints.port}
              </div>
            )}
          {data.endpoints.remoteUrl && (
            <div className="mt-1 truncate font-mono text-[11px] text-emerald-600 dark:text-emerald-400">
              {/^https?:\/\/(100\.(6[4-9]|[7-9]\d|1[0-1]\d|12[0-7])\.|[^/]+\.ts\.net)/i.test(
                data.endpoints.remoteUrl,
              )
                ? `Tailscale: ${data.endpoints.remoteUrl.replace(/^https?:\/\//i, '')}`
                : `远程: ${data.endpoints.remoteUrl}`}
            </div>
          )}
        </div>

        <div className="rounded-2xl border border-[var(--hairline)] bg-[var(--surface-card)] p-4">
          <div className="flex items-center gap-2 text-[12px] text-[var(--text-muted)]">
            <Cpu className="h-3.5 w-3.5 text-indigo-500" />
            <span>本机状态 HUD</span>
          </div>
          <div className="mt-1.5 flex items-baseline gap-3 font-mono text-[15px] font-semibold tabular-nums">
            <span>CPU {Math.round(data.hud.cpuPercent)}%</span>
            <span className="text-[13px] text-[var(--text-secondary)]">
              内存 {Math.round(data.hud.memoryPercent)}%
            </span>
          </div>
          <div className="mt-1 truncate text-[11px] text-[var(--text-muted)]">
            前台：{data.hud.foregroundApp || '桌面'}
          </div>
        </div>

        <div className="rounded-2xl border border-[var(--hairline)] bg-[var(--surface-card)] p-4">
          <div className="flex items-center gap-2 text-[12px] text-[var(--text-muted)]">
            <Smartphone className="h-3.5 w-3.5 text-emerald-500" />
            <span>快捷通道</span>
          </div>
          <div className="mt-2 flex flex-wrap items-center gap-2">
            <GlassButton
              size="sm"
              onClick={handleAdb}
              disabled={adbBusy}
              icon={<Usb />}
              iconPosition="start"
            >
              {adbBusy ? '映射中...' : 'USB 极速隧道'}
            </GlassButton>
            <GlassButton
              size="sm"
              onClick={handleNotify}
              disabled={notifyBusy}
              icon={<BellRing />}
              iconPosition="start"
            >
              唤醒提醒测试
            </GlassButton>
          </div>
        </div>
      </div>

      {/* Pairing QR Cards */}
      <div className="grid grid-cols-2 gap-4">
        <div className="rounded-2xl border border-[var(--hairline)] bg-[var(--surface-card)] p-5">
          <div className="flex items-center justify-between">
            <div className="flex items-center gap-2">
              <Smartphone className="h-4 w-4 text-[var(--accent)]" />
              <span className="text-[14px] font-semibold">Android 端扫码配对</span>
            </div>
            <GlassButton
              size="sm"
              onClick={handleRotate}
              disabled={rotating}
              icon={<RefreshCw className={rotating ? 'animate-spin' : undefined} />}
              iconPosition="start"
            >
              刷新
            </GlassButton>
          </div>

          <div className="mt-4 flex items-center gap-5">
            <div
              className="h-44 w-44 shrink-0 overflow-hidden rounded-2xl border border-[var(--hairline)] bg-white p-2 shadow-sm [&>svg]:h-full [&>svg]:w-full"
              dangerouslySetInnerHTML={{ __html: data.endpoints.pairQrSvg }}
            />
            <div className="min-w-0 space-y-2.5">
              <div>
                <div className="text-[11px] text-[var(--text-muted)]">6 位一次性配对码</div>
                <div className="mt-0.5 font-mono text-[26px] font-bold tracking-[0.18em] text-[var(--accent)] tabular-nums">
                  {data.endpoints.pairCode}
                </div>
              </div>
              <div className="text-[12px] leading-relaxed text-[var(--text-secondary)]">
                在手机打开 Muse Helm App 扫码或自动发现局域网主机，配对后自动保持长连。
              </div>
            </div>
          </div>
        </div>

        <div className="rounded-2xl border border-[var(--hairline)] bg-[var(--surface-card)] p-5">
          <div className="flex items-center justify-between">
            <div className="flex items-center gap-2">
              <Globe className="h-4 w-4 text-indigo-500" />
              <span className="text-[14px] font-semibold">Web 伴生控制台</span>
            </div>
            <GlassButton
              size="sm"
              onClick={() => {
                void navigator.clipboard.writeText(data.endpoints.webUrl);
                toast.success('已复制 Web 控制台地址');
              }}
            >
              复制链接
            </GlassButton>
          </div>

          <div className="mt-4 flex items-center gap-5">
            <div
              className="h-44 w-44 shrink-0 overflow-hidden rounded-2xl border border-[var(--hairline)] bg-white p-2 shadow-sm [&>svg]:h-full [&>svg]:w-full"
              dangerouslySetInnerHTML={{ __html: data.endpoints.webQrSvg }}
            />
            <div className="min-w-0 space-y-2">
              <div className="break-all rounded-xl border border-[var(--hairline)] bg-black/5 px-2.5 py-1.5 font-mono text-[11px] dark:bg-white/5">
                {data.endpoints.webUrl}
              </div>
              <div className="text-[12px] leading-relaxed text-[var(--text-secondary)]">
                任意手机/平板浏览器扫码免装即用（支持输入法上屏、光标滑板、场景宏与多源媒体切换）。
              </div>
            </div>
          </div>
        </div>
      </div>

      {/* Paired Devices */}
      <div className="rounded-2xl border border-[var(--hairline)] bg-[var(--surface-card)] p-5">
        <div className="flex items-center justify-between">
          <span className="text-[14px] font-semibold">
            已授权设备（{data.devices.length}）
          </span>
        </div>

        {data.devices.length === 0 ? (
          <div className="py-8 text-center text-[13px] text-[var(--text-muted)]">
            暂无已配对设备，请使用上方二维码完成首次绑定。
          </div>
        ) : (
          <div className="mt-3 divide-y divide-[var(--hairline)]">
            {data.devices.map((dev) => {
              const isEditing = editingId === dev.id;
              return (
                <div key={dev.id} className="flex items-center justify-between gap-3 py-2.5">
                  <div className="flex min-w-0 flex-1 items-center gap-3">
                    <span
                      className={`h-2.5 w-2.5 shrink-0 rounded-full ${
                        dev.online ? 'bg-emerald-500' : 'bg-slate-400'
                      }`}
                    />
                    <div className="min-w-0 flex-1">
                      {isEditing ? (
                        <div className="flex flex-wrap items-center gap-1.5">
                          <div className="w-52 max-w-full">
                            <GlassInput
                              size="sm"
                              autoFocus
                              value={draftName}
                              onValueChange={setDraftName}
                              placeholder={dev.modelName || dev.name}
                              onKeyDown={(e) => {
                                if (e.key === 'Enter') void commitRename(dev.id);
                                if (e.key === 'Escape') {
                                  setEditingId(null);
                                  setDraftName('');
                                }
                              }}
                            />
                          </div>
                          <GlassButton
                            size="sm"
                            disabled={renaming}
                            aria-label="保存名称"
                            onClick={() => void commitRename(dev.id)}
                            icon={<Check className="text-emerald-500" />}
                          />
                          <GlassButton
                            size="sm"
                            disabled={renaming}
                            aria-label="取消改名"
                            onClick={() => {
                              setEditingId(null);
                              setDraftName('');
                            }}
                            icon={<X />}
                          />
                        </div>
                      ) : (
                        <div className="flex flex-wrap items-center gap-1.5 text-[13px] font-medium">
                          <span>{dev.name}</span>
                          <span className="rounded-full bg-[var(--accent-soft)] px-2 py-0.5 text-[10px] font-semibold text-[var(--accent)]">
                            {dev.platform === 'android' ? 'Android' : 'Web'}
                          </span>
                          {dev.online && renderTransportBadge(dev.transport, dev.platform)}
                        </div>
                      )}
                      <div className="mt-0.5 text-[11px] text-[var(--text-muted)]">
                        {dev.customName && dev.modelName && dev.modelName !== dev.name ? (
                          <>
                            <span>{dev.modelName}</span>
                            <span className="mx-1.5 opacity-50">·</span>
                          </>
                        ) : null}
                        {dev.online && dev.peerIp ? (
                          <>
                            <span className="font-mono text-[var(--text-secondary)]">
                              {dev.peerIp}
                            </span>
                            <span className="mx-1.5 opacity-50">·</span>
                          </>
                        ) : null}
                        最近活跃：{new Date(dev.lastSeenAt).toLocaleString()}
                      </div>
                    </div>
                  </div>
                  <div className="flex shrink-0 items-center gap-1.5">
                    {!isEditing && (
                      <GlassButton
                        size="sm"
                        aria-label="修改设备名称"
                        onClick={() => {
                          setEditingId(dev.id);
                          setDraftName(dev.customName ?? dev.name);
                        }}
                        icon={<Pencil />}
                      />
                    )}
                    <GlassButton
                      size="sm"
                      onClick={() => void onRevokeDevice(dev.id)}
                      icon={<Trash2 className="text-rose-500" />}
                      iconPosition="start"
                    >
                      移除
                    </GlassButton>
                  </div>
                </div>
              );
            })}
          </div>
        )}
      </div>
    </div>
  );
}
