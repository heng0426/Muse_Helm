import { useState } from 'react';
import {
  BellRing,
  Check,
  Copy,
  Globe,
  Monitor,
  Network,
  Pencil,
  QrCode,
  RefreshCw,
  Smartphone,
  Trash2,
  Usb,
  Wifi,
  X,
} from 'lucide-react';
import {
  Alert,
  Button,
  Card,
  Chip,
  Input,
  Meter,
  Separator,
  Surface,
  Tabs,
  Tooltip,
} from '@heroui/react';
import { notify } from '@/lib/notify';
import type {
  AdbTunnelResult,
  ConnectionTransport,
  DashboardPayload,
  DevicePlatform,
} from '@/types';

interface HeroConnectViewProps {
  data: DashboardPayload;
  onRotateCode: () => Promise<void>;
  onRevokeDevice: (deviceId: string) => Promise<void>;
  onRenameDevice: (deviceId: string, customName: string | null) => Promise<void>;
  onEnableAdb: () => Promise<AdbTunnelResult>;
  onTestNotify: () => Promise<void>;
  onRelaunchAdmin: () => Promise<void>;
}

function renderTransportChip(
  transport: ConnectionTransport | null | undefined,
  platform: DevicePlatform,
) {
  if (!transport) return null;
  switch (transport) {
    case 'tailscale':
      return (
        <Chip size="sm" color="success" variant="soft" className="shrink-0 gap-1 whitespace-nowrap">
          <Network className="size-3" />
          Tailscale
        </Chip>
      );
    case 'lan':
      return (
        <Chip size="sm" color="accent" variant="soft" className="shrink-0 gap-1 whitespace-nowrap">
          <Wifi className="size-3" />
          局域网
        </Chip>
      );
    case 'usb':
      return (
        <Chip size="sm" color="accent" variant="soft" className="shrink-0 gap-1 whitespace-nowrap">
          <Usb className="size-3" />
          {platform === 'web' ? '本机' : 'USB 隧道'}
        </Chip>
      );
    case 'remote':
      return (
        <Chip size="sm" color="warning" variant="soft" className="shrink-0 gap-1 whitespace-nowrap">
          <Globe className="size-3" />
          远程反代
        </Chip>
      );
  }
}

function meterColor(val: number): 'accent' | 'warning' | 'danger' {
  if (val >= 85) return 'danger';
  if (val >= 65) return 'warning';
  return 'accent';
}

export function HeroConnectView({
  data,
  onRotateCode,
  onRevokeDevice,
  onRenameDevice,
  onEnableAdb,
  onTestNotify,
  onRelaunchAdmin,
}: HeroConnectViewProps) {
  const [pairTab, setPairTab] = useState<'android' | 'web'>('android');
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
      notify.error(String(e));
    } finally {
      setRenaming(false);
    }
  };

  const handleRotate = async () => {
    setRotating(true);
    try {
      await onRotateCode();
      notify.success('已刷新配对二维码');
    } catch (e) {
      notify.error(String(e));
    } finally {
      setRotating(false);
    }
  };

  const handleAdb = async () => {
    setAdbBusy(true);
    try {
      const res = await onEnableAdb();
      if (res.ok) notify.success(res.message);
      else notify.error(res.message);
    } catch (e) {
      notify.error(String(e));
    } finally {
      setAdbBusy(false);
    }
  };

  const handleNotify = async () => {
    setNotifyBusy(true);
    try {
      await onTestNotify();
      notify.info('已向在线手机发送唤醒提醒');
    } catch (e) {
      notify.error(String(e));
    } finally {
      setNotifyBusy(false);
    }
  };

  const lanAddress = `${data.endpoints.primaryIp}:${data.endpoints.port}`;
  const cpuPct = Math.round(data.hud.cpuPercent);
  const memPct = Math.round(data.hud.memoryPercent);

  return (
    <div className="space-y-5">
      {data.hud.elevatedWarning && !data.selfElevated && (
        <Alert status="warning">
          <Alert.Indicator />
          <Alert.Content>
            <Alert.Title>当前前台为管理员权限窗口</Alert.Title>
            <Alert.Description>
              普通权限下无法向「{data.hud.foregroundApp || '未知程序'}」注入文字或光标控制。
            </Alert.Description>
          </Alert.Content>
          <Button
            size="sm"
            variant="primary"
            className="shrink-0"
            onPress={() => void onRelaunchAdmin()}
          >
            提权重启
          </Button>
        </Alert>
      )}

      <div className="grid grid-cols-12 items-start gap-5">
        {/* Left Primary Column: Authorized Devices + Host Endpoints & Telemetry */}
        <div className="col-span-7 space-y-5">
          {/* Authorized Devices Card */}
          <Card className="p-5">
            <Card.Header className="min-h-8 flex-row items-center justify-between gap-3">
              <div className="flex min-w-0 items-center gap-2">
                <Card.Title className="truncate text-[15px]">已授权设备</Card.Title>
                <Chip size="sm" variant="soft" color="default" className="shrink-0 font-mono tabular-nums">
                  {data.devices.length}
                </Chip>
              </div>
              <div className="flex shrink-0 items-center gap-2">
                <Button
                  size="sm"
                  variant="secondary"
                  isDisabled={adbBusy}
                  onPress={() => void handleAdb()}
                  className="[&_svg]:size-3.5"
                >
                  <Usb />
                  {adbBusy ? '映射中...' : 'USB 隧道'}
                </Button>
                <Button
                  size="sm"
                  variant="tertiary"
                  isDisabled={notifyBusy}
                  onPress={() => void handleNotify()}
                  className="[&_svg]:size-3.5"
                >
                  <BellRing />
                  测试唤醒
                </Button>
              </div>
            </Card.Header>

            <Card.Content className="pt-1">
              {data.devices.length === 0 ? (
                <Surface
                  variant="secondary"
                  className="flex flex-col items-center justify-center gap-2 rounded-2xl border border-dashed border-border py-10 text-center"
                >
                  <div className="flex size-10 items-center justify-center rounded-xl bg-default text-muted">
                    <QrCode className="size-5" />
                  </div>
                  <p className="text-[13px] font-medium text-foreground">暂无已配对设备</p>
                  <p className="text-xs text-muted">使用右侧二维码完成 Android 或浏览器绑定</p>
                </Surface>
              ) : (
                <div className="divide-y divide-separator">
                  {data.devices.map((dev) => {
                    const isEditing = editingId === dev.id;
                    return (
                      <div
                        key={dev.id}
                        className="flex items-center justify-between gap-3 py-3 first:pt-1 last:pb-0"
                      >
                        <div className="flex min-w-0 flex-1 items-center gap-3">
                          <div className="relative flex size-9 shrink-0 items-center justify-center rounded-xl bg-surface-secondary text-foreground">
                            {dev.platform === 'android' ? (
                              <Smartphone className="size-4" />
                            ) : (
                              <Globe className="size-4" />
                            )}
                            <span
                              className={`absolute -right-0.5 -bottom-0.5 size-2.5 rounded-full ring-2 ring-surface ${
                                dev.online ? 'bg-success' : 'bg-muted/50'
                              }`}
                            />
                          </div>

                          <div className="min-w-0 flex-1">
                            {isEditing ? (
                              <div className="flex h-7 items-center gap-1.5">
                                <Input
                                  variant="secondary"
                                  autoFocus
                                  value={draftName}
                                  placeholder={dev.modelName || dev.name}
                                  onChange={(e) => setDraftName(e.target.value)}
                                  onKeyDown={(e) => {
                                    if (e.key === 'Enter') void commitRename(dev.id);
                                    if (e.key === 'Escape') {
                                      setEditingId(null);
                                      setDraftName('');
                                    }
                                  }}
                                  className="h-7 w-48 text-[13px]"
                                />
                                <Button
                                  isIconOnly
                                  size="sm"
                                  variant="primary"
                                  isDisabled={renaming}
                                  aria-label="保存设备名称"
                                  onPress={() => void commitRename(dev.id)}
                                  className="size-7 min-w-7 [&_svg]:size-3.5"
                                >
                                  <Check />
                                </Button>
                                <Button
                                  isIconOnly
                                  size="sm"
                                  variant="ghost"
                                  isDisabled={renaming}
                                  aria-label="取消改名"
                                  onPress={() => {
                                    setEditingId(null);
                                    setDraftName('');
                                  }}
                                  className="size-7 min-w-7 [&_svg]:size-3.5"
                                >
                                  <X />
                                </Button>
                              </div>
                            ) : (
                              <div className="flex h-7 min-w-0 flex-nowrap items-center gap-1.5">
                                <span className="min-w-0 truncate text-[13.5px] font-medium text-foreground">
                                  {dev.name}
                                </span>
                                <Chip size="sm" variant="soft" color="default" className="shrink-0 whitespace-nowrap">
                                  {dev.platform === 'android' ? 'Android' : 'Web'}
                                </Chip>
                                {dev.online && renderTransportChip(dev.transport, dev.platform)}
                              </div>
                            )}

                            <div className="mt-0.5 flex h-4.5 min-w-0 flex-nowrap items-center gap-2 overflow-hidden whitespace-nowrap text-[11.5px] text-muted">
                              {dev.customName && dev.modelName && dev.modelName !== dev.name && (
                                <span className="min-w-0 truncate">{dev.modelName}</span>
                              )}
                              {dev.online && dev.peerIp && (
                                <span className="shrink-0 font-mono text-foreground/75">{dev.peerIp}</span>
                              )}
                              <span className="min-w-0 truncate">
                                活跃于 {new Date(dev.lastSeenAt).toLocaleString()}
                              </span>
                            </div>
                          </div>
                        </div>

                        <div className="flex shrink-0 items-center gap-1">
                          {!isEditing && (
                            <Tooltip>
                              <Button
                                isIconOnly
                                size="sm"
                                variant="ghost"
                                aria-label="重命名设备"
                                onPress={() => {
                                  setEditingId(dev.id);
                                  setDraftName(dev.customName ?? dev.name);
                                }}
                                className="text-muted hover:text-foreground [&_svg]:size-3.5"
                              >
                                <Pencil />
                              </Button>
                              <Tooltip.Content>重命名</Tooltip.Content>
                            </Tooltip>
                          )}
                          <Tooltip>
                            <Button
                              isIconOnly
                              size="sm"
                              variant="danger-soft"
                              aria-label="移除设备授权"
                              onPress={() => void onRevokeDevice(dev.id)}
                              className="[&_svg]:size-3.5"
                            >
                              <Trash2 />
                            </Button>
                            <Tooltip.Content>撤销授权</Tooltip.Content>
                          </Tooltip>
                        </div>
                      </div>
                    );
                  })}
                </div>
              )}
            </Card.Content>
          </Card>

          {/* Host Service & Live Telemetry Card */}
          <Card className="p-5">
            <Card.Header className="min-h-7">
              <Card.Title className="text-[15px]">本机节点状态</Card.Title>
            </Card.Header>
            <Card.Content className="grid grid-cols-12 gap-4 pt-1">
              <Surface
                variant="secondary"
                className="col-span-6 flex min-h-[118px] flex-col justify-between gap-2 rounded-xl p-3.5"
              >
                <div className="flex items-center justify-between gap-2">
                  <span className="flex items-center gap-1.5 text-xs text-muted">
                    <Wifi className="size-3.5 text-accent" />
                    无线监听地址
                  </span>
                  <Tooltip>
                    <Button
                      isIconOnly
                      size="sm"
                      variant="ghost"
                      aria-label="复制监听地址"
                      onPress={() => {
                        void navigator.clipboard.writeText(lanAddress);
                        notify.success('已复制监听地址');
                      }}
                      className="size-6 min-w-6 text-muted hover:text-foreground [&_svg]:size-3"
                    >
                      <Copy />
                    </Button>
                    <Tooltip.Content>复制地址</Tooltip.Content>
                  </Tooltip>
                </div>

                <div className="truncate font-mono text-[15px] font-semibold tracking-tight text-foreground tabular-nums">
                  {lanAddress}
                </div>

                <div className="h-4 min-w-0 text-[11px] leading-4">
                  {data.endpoints.remoteUrl ? (
                    <Tooltip>
                      <Tooltip.Trigger className="block max-w-full truncate font-mono text-success">
                        {/^https?:\/\/(100\.(6[4-9]|[7-9]\d|1[0-1]\d|12[0-7])\.|[^/]+\.ts\.net)/i.test(
                          data.endpoints.remoteUrl,
                        )
                          ? `Tailscale: ${data.endpoints.remoteUrl.replace(/^https?:\/\//i, '')}`
                          : `远程: ${data.endpoints.remoteUrl}`}
                      </Tooltip.Trigger>
                      <Tooltip.Content>{data.endpoints.remoteUrl}</Tooltip.Content>
                    </Tooltip>
                  ) : data.endpoints.tailscaleIp ? (
                    <div className="truncate font-mono text-muted">
                      Tailscale: {data.endpoints.tailscaleIp}:{data.endpoints.port}
                    </div>
                  ) : (
                    <div className="truncate text-muted/75">仅局域网监听</div>
                  )}
                </div>
              </Surface>

              <Surface
                variant="secondary"
                className="col-span-6 flex min-h-[118px] flex-col justify-between gap-2.5 rounded-xl p-3.5"
              >
                <div className="flex items-center justify-between gap-2 text-xs text-muted">
                  <span className="flex min-w-0 items-center gap-1.5 truncate">
                    <Monitor className="size-3.5 shrink-0 text-accent" />
                    <span className="truncate">前台：{data.hud.foregroundApp || '桌面'}</span>
                  </span>
                </div>

                <div className="space-y-2">
                  <div className="space-y-1">
                    <div className="flex items-center justify-between text-[11.5px]">
                      <span className="text-muted">CPU</span>
                      <span className="font-mono font-medium text-foreground tabular-nums">
                        {cpuPct}%
                      </span>
                    </div>
                    <Meter aria-label="CPU 负载" size="sm" color={meterColor(cpuPct)} value={cpuPct} className="block w-full">
                      <Meter.Track className="h-1.5 bg-border/80">
                        <Meter.Fill />
                      </Meter.Track>
                    </Meter>
                  </div>

                  <div className="space-y-1">
                    <div className="flex items-center justify-between text-[11.5px]">
                      <span className="text-muted">内存</span>
                      <span className="font-mono font-medium text-foreground tabular-nums">
                        {memPct}%
                      </span>
                    </div>
                    <Meter aria-label="内存负载" size="sm" color={meterColor(memPct)} value={memPct} className="block w-full">
                      <Meter.Track className="h-1.5 bg-border/80">
                        <Meter.Fill />
                      </Meter.Track>
                    </Meter>
                  </div>
                </div>
              </Surface>
            </Card.Content>
          </Card>
        </div>

        {/* Right Secondary Column: Unified Pairing & Web Access Station */}
        <Card className="col-span-5 p-5">
          <Card.Header className="gap-3">
            <div className="flex h-8 items-center justify-between gap-2">
              <Card.Title className="text-[15px]">快速连接</Card.Title>
              {pairTab === 'android' ? (
                <Button
                  size="sm"
                  variant="tertiary"
                  isDisabled={rotating}
                  onPress={() => void handleRotate()}
                  className="shrink-0 [&_svg]:size-3.5"
                >
                  <RefreshCw className={rotating ? 'animate-spin' : undefined} />
                  刷新码
                </Button>
              ) : (
                <Button
                  size="sm"
                  variant="primary"
                  onPress={() => {
                    void navigator.clipboard.writeText(data.endpoints.webUrl);
                    notify.success('已复制 Web 控制台地址');
                  }}
                  className="shrink-0 [&_svg]:size-3.5"
                >
                  <Copy />
                  复制链接
                </Button>
              )}
            </div>

            <Tabs
              selectedKey={pairTab}
              onSelectionChange={(key) => {
                if (key === 'android' || key === 'web') setPairTab(key);
              }}
              className="w-full"
            >
              <Tabs.ListContainer>
                <Tabs.List aria-label="连接方式切换" className="w-full p-0.5">
                  <Tabs.Tab id="android" className="h-8 flex-1 gap-1.5 text-[12.5px]">
                    <Smartphone className="size-3.5" />
                    <span>Android 扫码</span>
                    <Tabs.Indicator />
                  </Tabs.Tab>
                  <Tabs.Tab id="web" className="h-8 flex-1 gap-1.5 text-[12.5px]">
                    <Globe className="size-3.5" />
                    <span>Web 控制台</span>
                    <Tabs.Indicator />
                  </Tabs.Tab>
                </Tabs.List>
              </Tabs.ListContainer>
            </Tabs>
          </Card.Header>

          <Card.Content className="pt-2">
            {pairTab === 'android' ? (
              <div className="space-y-4">
                <div className="flex justify-center py-1">
                  <div
                    className="size-48 overflow-hidden rounded-2xl bg-white p-2.5 ring-1 ring-border [&>svg]:size-full"
                    dangerouslySetInnerHTML={{ __html: data.endpoints.pairQrSvg }}
                  />
                </div>

                <Surface
                  variant="secondary"
                  className="flex h-[60px] items-center justify-between gap-3 rounded-xl px-4"
                >
                  <span className="shrink-0 text-xs text-muted">一次性配对码</span>
                  <span className="font-mono text-[24px] font-bold tracking-[0.2em] text-accent tabular-nums">
                    {data.endpoints.pairCode}
                  </span>
                </Surface>

                <Separator />

                <p className="min-h-[38px] text-xs leading-relaxed text-muted">
                  局域网内可在手机端直接点选本机并在电脑弹窗确认；跨网直接扫码配对。
                </p>
              </div>
            ) : (
              <div className="space-y-4">
                <div className="flex justify-center py-1">
                  <div
                    className="size-48 overflow-hidden rounded-2xl bg-white p-2.5 ring-1 ring-border [&>svg]:size-full"
                    dangerouslySetInnerHTML={{ __html: data.endpoints.webQrSvg }}
                  />
                </div>

                <Surface
                  variant="secondary"
                  className="flex h-[60px] flex-col justify-center gap-0.5 rounded-xl px-4"
                >
                  <span className="text-[11px] text-muted">浏览器访问地址</span>
                  <Tooltip>
                    <Tooltip.Trigger
                      onClick={() => {
                        void navigator.clipboard.writeText(data.endpoints.webUrl);
                        notify.success('已复制 Web 控制台地址');
                      }}
                      className="block max-w-full cursor-pointer truncate text-left font-mono text-[12px] font-medium text-foreground transition-colors hover:text-accent"
                    >
                      {data.endpoints.webUrl}
                    </Tooltip.Trigger>
                    <Tooltip.Content>{data.endpoints.webUrl}</Tooltip.Content>
                  </Tooltip>
                </Surface>

                <Separator />

                <p className="min-h-[38px] text-xs leading-relaxed text-muted">
                  任意手机或平板浏览器扫码免装即用，支持文字输入、光标滑板、宏按键与媒体切换。
                </p>
              </div>
            )}
          </Card.Content>
        </Card>
      </div>
    </div>
  );
}
