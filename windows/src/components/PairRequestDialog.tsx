import { useEffect, useState } from 'react';
import { Smartphone, Usb, Wifi } from 'lucide-react';
import {
  GlassDialog,
  GlassDialogContent,
  GlassDialogFooter,
  GlassDialogIcon,
  GlassDialogTitle,
} from '@/components/liquid-glass/glass-dialog';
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
    <GlassDialog alert open={Boolean(current)} onOpenChange={() => {}}>
      <GlassDialogContent>
        {current && (
          <>
            <div className="flex items-center justify-between">
              <GlassDialogIcon className="text-[var(--accent)]">
                <Smartphone />
              </GlassDialogIcon>
              <div className="flex items-center gap-2 text-[12px] font-medium text-[var(--text-muted)]">
                {requests.length > 1 && (
                  <span className="rounded-full bg-current/10 px-2 py-0.5 font-mono text-[11px] tabular-nums">
                    1 / {requests.length}
                  </span>
                )}
                <span className="font-mono tabular-nums">{remainingSec}s</span>
              </div>
            </div>

            <GlassDialogTitle>允许「{current.deviceName}」连接？</GlassDialogTitle>

            <div className="-mt-2 flex items-center gap-2 text-[12.5px] text-[var(--text-secondary)]">
              <span className="inline-flex items-center gap-1 rounded-full bg-sky-500/15 px-2.5 py-0.5 text-[11px] font-semibold text-sky-700 dark:text-sky-300">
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
              </span>
              <span className="font-mono text-[12px]">{current.peerIp}</span>
            </div>

            <div className="rounded-2xl border border-[var(--hairline)] bg-black/5 px-4 py-3 text-center dark:bg-white/6">
              <div className="text-[11px] text-[var(--text-muted)]">核对手机端验证码</div>
              <div className="mt-1 font-mono text-[32px] font-bold tracking-[0.22em] text-[var(--accent)] tabular-nums">
                {spacedCode}
              </div>
            </div>

            <GlassDialogFooter>
              <button
                type="button"
                disabled={busy !== null}
                onClick={() => void handleAction(false)}
                className="inline-flex h-12 cursor-pointer items-center justify-center rounded-full bg-current/10 px-5 text-[15px] font-semibold whitespace-nowrap transition-[background-color,scale] duration-150 select-none hover:bg-current/15 active:scale-[0.97] disabled:cursor-not-allowed disabled:opacity-40"
              >
                {busy === 'reject' ? '已拒绝...' : '拒绝'}
              </button>
              <button
                type="button"
                disabled={busy !== null}
                onClick={() => void handleAction(true)}
                className="inline-flex h-12 cursor-pointer items-center justify-center rounded-full bg-[#0088ff] px-5 text-[15px] font-semibold text-white whitespace-nowrap transition-[filter,scale] duration-150 select-none hover:brightness-95 active:scale-[0.97] disabled:cursor-not-allowed disabled:opacity-40 dark:bg-[#0091ff]"
              >
                {busy === 'approve' ? '正在授权...' : '允许连接'}
              </button>
            </GlassDialogFooter>
          </>
        )}
      </GlassDialogContent>
    </GlassDialog>
  );
}
