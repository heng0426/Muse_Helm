import { useEffect, useState } from 'react';
import { Smartphone, Usb, Wifi } from 'lucide-react';
import {
  AppButton,
  AppChip,
  AppDialog,
  AppDialogContent,
  AppDialogFooter,
  AppDialogIcon,
  AppDialogTitle,
} from '@/components/ui';
import type { PendingPairRequest } from '@/types';

interface PairRequestDialogProps {
  requests: PendingPairRequest[];
  onRespond: (requestId: string, approve: boolean) => Promise<void>;
}

export function PairRequestDialog({ requests, onRespond }: PairRequestDialogProps) {
  const current = requests[0] ?? null;
  const [busy, setBusy] = useState<'approve' | 'reject' | null>(null);
  const [nowMs, setNowMs] = useState(() => Date.now());

  useEffect(() => {
    if (!current) return;
    setNowMs(Date.now());
    const id = window.setInterval(() => setNowMs(Date.now()), 500);
    return () => window.clearInterval(id);
  }, [current?.id]);

  const remainingSec = current
    ? Math.max(0, Math.ceil((current.expiresAt - nowMs) / 1000))
    : 0;

  const handleAction = async (approve: boolean) => {
    if (!current || busy) return;
    setBusy(approve ? 'approve' : 'reject');
    try {
      await onRespond(current.id, approve);
    } finally {
      setBusy(null);
    }
  };

  const spacedCode = current ? current.verifyCode.split('').join(' ') : '';

  return (
    <AppDialog alert open={Boolean(current)} onOpenChange={() => {}}>
      <AppDialogContent>
        {current && (
          <>
            <div className="flex items-center justify-between">
              <AppDialogIcon className="text-[var(--accent)]">
                <Smartphone />
              </AppDialogIcon>
              <div className="flex items-center gap-2 text-[12px] font-medium text-[var(--text-muted)]">
                {requests.length > 1 && (
                  <AppChip color="default" className="font-mono text-[11px] tabular-nums">
                    1 / {requests.length}
                  </AppChip>
                )}
                <span className="font-mono tabular-nums">{remainingSec}s</span>
              </div>
            </div>

            <AppDialogTitle>允许「{current.deviceName}」连接？</AppDialogTitle>

            <div className="-mt-2 flex items-center gap-2 text-[12.5px] text-[var(--text-secondary)]">
              <AppChip color="accent">
                {current.transport === 'usb' ? (
                  <>
                    <Usb className="h-3 w-3" />
                    USB 隧道
                  </>
                ) : (
                  <>
                    <Wifi className="h-3 w-3" />
                    局域网
                  </>
                )}
              </AppChip>
              <span className="font-mono text-[12px]">{current.peerIp}</span>
            </div>

            <div className="rounded-2xl border border-[var(--hairline)] bg-black/5 px-4 py-3 text-center dark:bg-white/6">
              <div className="text-[11px] text-[var(--text-muted)]">核对手机端验证码</div>
              <div className="mt-1 font-mono text-[32px] font-bold tracking-[0.22em] text-[var(--accent)] tabular-nums">
                {spacedCode}
              </div>
            </div>

            <AppDialogFooter>
              <AppButton
                size="md"
                material="clear"
                heroVariant="secondary"
                disabled={busy !== null}
                onClick={() => void handleAction(false)}
              >
                {busy === 'reject' ? '已拒绝...' : '拒绝'}
              </AppButton>
              <AppButton
                size="md"
                material="tinted"
                heroVariant="primary"
                disabled={busy !== null}
                onClick={() => void handleAction(true)}
                className="bg-[#0088ff] text-white dark:bg-[#0091ff]"
              >
                {busy === 'approve' ? '正在授权...' : '允许连接'}
              </AppButton>
            </AppDialogFooter>
          </>
        )}
      </AppDialogContent>
    </AppDialog>
  );
}
