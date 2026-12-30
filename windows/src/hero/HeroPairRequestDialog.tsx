import { useEffect, useState } from 'react';
import { Smartphone, Usb, Wifi } from 'lucide-react';
import { AlertDialog, Button, Chip, Surface } from '@heroui/react';
import type { PendingPairRequest } from '@/types';

interface HeroPairRequestDialogProps {
  requests: PendingPairRequest[];
  onRespond: (requestId: string, approve: boolean) => Promise<void>;
}

export function HeroPairRequestDialog({
  requests,
  onRespond,
}: HeroPairRequestDialogProps) {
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
    <AlertDialog.Backdrop
      isOpen={Boolean(current)}
      onOpenChange={() => {}}
      isDismissable={false}
      isKeyboardDismissDisabled
      variant="blur"
    >
      <AlertDialog.Container placement="center">
        <AlertDialog.Dialog className="w-[min(24rem,calc(100vw-2rem))] max-w-none">
          {current && (
            <>
              <AlertDialog.Header className="gap-3">
                <div className="flex items-center justify-between">
                  <AlertDialog.Icon className="bg-accent-soft text-accent">
                    <Smartphone className="size-5" />
                  </AlertDialog.Icon>
                  <div className="flex items-center gap-2 text-xs text-muted">
                    {requests.length > 1 && (
                      <Chip size="sm" variant="soft" color="default" className="font-mono tabular-nums">
                        1 / {requests.length}
                      </Chip>
                    )}
                    <span className="font-mono tabular-nums">{remainingSec}s</span>
                  </div>
                </div>
                <AlertDialog.Heading>允许「{current.deviceName}」连接？</AlertDialog.Heading>
              </AlertDialog.Header>

              <AlertDialog.Body className="space-y-3">
                <div className="flex items-center gap-2 text-xs text-muted">
                  <Chip size="sm" variant="soft" color="accent" className="gap-1">
                    {current.transport === 'usb' ? (
                      <>
                        <Usb className="size-3" />
                        USB 隧道
                      </>
                    ) : (
                      <>
                        <Wifi className="size-3" />
                        局域网
                      </>
                    )}
                  </Chip>
                  <span className="font-mono">{current.peerIp}</span>
                </div>

                <Surface variant="secondary" className="rounded-2xl px-4 py-4 text-center">
                  <div className="text-xs text-muted">核对手机端验证码</div>
                  <div className="mt-1 font-mono text-[32px] font-bold tracking-[0.22em] text-accent tabular-nums">
                    {spacedCode}
                  </div>
                </Surface>
              </AlertDialog.Body>

              <AlertDialog.Footer>
                <Button
                  variant="secondary"
                  isDisabled={busy !== null}
                  onPress={() => void handleAction(false)}
                >
                  {busy === 'reject' ? '正在拒绝...' : '拒绝'}
                </Button>
                <Button
                  variant="primary"
                  isPending={busy === 'approve'}
                  isDisabled={busy !== null && busy !== 'approve'}
                  onPress={() => void handleAction(true)}
                >
                  {busy === 'approve' ? '正在授权...' : '允许连接'}
                </Button>
              </AlertDialog.Footer>
            </>
          )}
        </AlertDialog.Dialog>
      </AlertDialog.Container>
    </AlertDialog.Backdrop>
  );
}
