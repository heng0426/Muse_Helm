import { useEffect, useState } from 'react';
import { Send, Smartphone, Upload } from 'lucide-react';
import {
  Button,
  Checkbox,
  Chip,
  Modal,
  ScrollShadow,
  Surface,
} from '@heroui/react';
import type { PairedDevice, PreparedFileSend } from '@/types';

interface HeroFileDropOverlayProps {
  hovering: boolean;
  pendingBatch: PreparedFileSend | null;
  onlineDevices: PairedDevice[];
  onCancelBatch: () => void;
  onConfirmSend: (batchId: string, targetDeviceKeys: string[]) => Promise<void>;
}

function formatBytes(bytes: number): string {
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
  if (bytes < 1024 * 1024 * 1024) return `${(bytes / (1024 * 1024)).toFixed(2)} MB`;
  return `${(bytes / (1024 * 1024 * 1024)).toFixed(2)} GB`;
}

export function HeroFileDropOverlay({
  hovering,
  pendingBatch,
  onlineDevices,
  onCancelBatch,
  onConfirmSend,
}: HeroFileDropOverlayProps) {
  const [selectedKeys, setSelectedKeys] = useState<string[]>([]);
  const [sending, setSending] = useState(false);

  useEffect(() => {
    if (pendingBatch) {
      setSelectedKeys(onlineDevices.map((d) => d.clientKey));
    }
  }, [pendingBatch, onlineDevices]);

  const toggleKey = (key: string) => {
    setSelectedKeys((prev) =>
      prev.includes(key) ? prev.filter((k) => k !== key) : [...prev, key],
    );
  };

  const allSelected =
    onlineDevices.length > 0 && selectedKeys.length === onlineDevices.length;

  const handleConfirm = async () => {
    if (!pendingBatch || selectedKeys.length === 0) return;
    setSending(true);
    try {
      await onConfirmSend(pendingBatch.batchId, selectedKeys);
    } finally {
      setSending(false);
    }
  };

  return (
    <>
      {hovering && !pendingBatch && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/45 p-8 backdrop-blur-sm">
          <Surface
            variant="default"
            className="pointer-events-none flex h-full w-full max-w-2xl flex-col items-center justify-center gap-3 rounded-3xl border-2 border-dashed border-accent p-8 text-center shadow-overlay"
          >
            <div className="flex size-16 items-center justify-center rounded-2xl bg-accent-soft text-accent">
              <Upload className="size-8" />
            </div>
            <div className="text-lg font-semibold text-foreground">松手发送文件到手机</div>
            <div className="text-xs text-muted">
              支持单文件或多选文件；局域网/USB 且未超阈值时手机自动接收保存
            </div>
          </Surface>
        </div>
      )}

      <Modal.Backdrop
        isOpen={Boolean(pendingBatch)}
        onOpenChange={(open) => {
          if (!open && !sending) onCancelBatch();
        }}
        variant="blur"
      >
        <Modal.Container placement="center">
          <Modal.Dialog className="w-[min(28rem,calc(100vw-2rem))] max-w-none">
            <Modal.CloseTrigger />
            <Modal.Header className="gap-2">
              <Modal.Icon className="bg-accent-soft text-accent">
                <Send className="size-5" />
              </Modal.Icon>
              <Modal.Heading>选择接收设备</Modal.Heading>
            </Modal.Header>

            {pendingBatch && (
              <Modal.Body className="space-y-4">
                <Surface variant="secondary" className="space-y-1 rounded-xl p-3 text-xs">
                  <div className="font-medium text-foreground">
                    {pendingBatch.items.length === 1
                      ? pendingBatch.items[0].fileName
                      : `${pendingBatch.items.length} 个文件`}
                    <span className="ml-2 font-mono text-muted">
                      {formatBytes(pendingBatch.batchSizeBytes)}
                    </span>
                  </div>
                  {pendingBatch.items.length > 1 && (
                    <div className="truncate text-muted">
                      {pendingBatch.items
                        .slice(0, 3)
                        .map((i) => i.fileName)
                        .join('、')}
                      {pendingBatch.items.length > 3 ? ' 等' : ''}
                    </div>
                  )}
                  {pendingBatch.skippedFolders > 0 && (
                    <div className="text-warning">
                      暂不支持文件夹，已跳过 {pendingBatch.skippedFolders} 项
                    </div>
                  )}
                </Surface>

                <div className="space-y-2">
                  <div className="flex items-center justify-between text-xs text-muted">
                    <span>在线设备（{onlineDevices.length}）</span>
                    <button
                      type="button"
                      onClick={() =>
                        setSelectedKeys(
                          allSelected ? [] : onlineDevices.map((d) => d.clientKey),
                        )
                      }
                      className="cursor-pointer font-medium text-accent hover:underline"
                    >
                      {allSelected ? '取消全选' : '发给全部'}
                    </button>
                  </div>

                  <ScrollShadow className="max-h-56 space-y-1.5 pr-1">
                    {onlineDevices.map((dev) => {
                      const checked = selectedKeys.includes(dev.clientKey);
                      return (
                        <Surface
                          key={dev.clientKey}
                          variant="secondary"
                          className={`rounded-xl border transition-colors ${
                            checked
                              ? 'border-accent/50 bg-accent-soft/50'
                              : 'border-transparent hover:border-border'
                          }`}
                        >
                          <Checkbox
                            isSelected={checked}
                            onChange={() => toggleKey(dev.clientKey)}
                            className="w-full px-3 py-2.5"
                          >
                            <Checkbox.Content className="w-full justify-between gap-2.5">
                              <div className="flex min-w-0 flex-1 items-center gap-2.5">
                                <Smartphone className="size-4 shrink-0 text-accent" />
                                <span className="truncate text-[13px] font-medium text-foreground">
                                  {dev.name}
                                </span>
                                {dev.transport && (
                                  <Chip size="sm" variant="soft" color="default" className="uppercase">
                                    {dev.transport}
                                  </Chip>
                                )}
                              </div>
                              <Checkbox.Control>
                                <Checkbox.Indicator />
                              </Checkbox.Control>
                            </Checkbox.Content>
                          </Checkbox>
                        </Surface>
                      );
                    })}
                  </ScrollShadow>
                </div>
              </Modal.Body>
            )}

            <Modal.Footer>
              <Button variant="secondary" isDisabled={sending} onPress={onCancelBatch}>
                取消
              </Button>
              <Button
                variant="primary"
                isPending={sending}
                isDisabled={selectedKeys.length === 0}
                onPress={() => void handleConfirm()}
                className="[&_svg]:size-4"
              >
                <Send />
                {sending ? '发送中...' : `发送（${selectedKeys.length}）`}
              </Button>
            </Modal.Footer>
          </Modal.Dialog>
        </Modal.Container>
      </Modal.Backdrop>
    </>
  );
}
