import { useEffect, useRef, useState } from 'react';
import {
  Chrome,
  Copy,
  Disc3,
  Pause,
  Play,
  SkipBack,
  SkipForward,
  Volume2,
  VolumeX,
} from 'lucide-react';
import {
  Button,
  Card,
  Chip,
  ScrollShadow,
  Separator,
  Slider,
  Surface,
  Tooltip,
} from '@heroui/react';
import { notify } from '@/lib/notify';
import type { MediaState, VolumeState } from '@/types';

interface HeroMediaViewProps {
  volume: VolumeState;
  media: MediaState;
  onSetMasterVolume: (vol: number) => Promise<void>;
  onSetAppVolume: (pid: number, vol?: number, muted?: boolean) => Promise<void>;
  onSelectSource: (sourceId: string) => Promise<void>;
  onMediaControl: (action: string, value?: number, sourceId?: string) => Promise<void>;
}

function fmtSec(sec: number | null): string {
  if (sec === null || !Number.isFinite(sec)) return '--:--';
  const s = Math.max(0, Math.floor(sec));
  const m = Math.floor(s / 60);
  return `${String(m).padStart(2, '0')}:${String(s % 60).padStart(2, '0')}`;
}

export function HeroMediaView({
  volume,
  media,
  onSetMasterVolume,
  onSetAppVolume,
  onSelectSource,
  onMediaControl,
}: HeroMediaViewProps) {
  const activeSource =
    media.sources.find((s) => s.id === media.activeSourceId) || media.sources[0];

  const [displayPos, setDisplayPos] = useState<number | null>(
    activeSource?.positionSec ?? null,
  );
  const [dragPos, setDragPos] = useState<number | null>(null);
  const draggingRef = useRef(false);
  const pendingSeekUntilRef = useRef(0);
  const anchorRef = useRef<{
    id: string;
    basePos: number;
    atMs: number;
    duration: number | null;
  } | null>(null);

  useEffect(() => {
    if (!activeSource) {
      anchorRef.current = null;
      setDisplayPos(null);
      setDragPos(null);
      draggingRef.current = false;
      return;
    }
    if (activeSource.positionSec === null) {
      anchorRef.current = null;
      if (!draggingRef.current) setDisplayPos(null);
      return;
    }
    if (Date.now() < pendingSeekUntilRef.current && anchorRef.current?.id === activeSource.id) {
      if (Math.abs(activeSource.positionSec - (displayPos ?? 0)) > 2.5) {
        return;
      }
      pendingSeekUntilRef.current = 0;
    }
    anchorRef.current = {
      id: activeSource.id,
      basePos: activeSource.positionSec,
      atMs: Date.now(),
      duration: activeSource.durationSec,
    };
    if (!draggingRef.current) {
      setDisplayPos(activeSource.positionSec);
    }
  }, [
    activeSource?.id,
    activeSource?.positionSec,
    activeSource?.durationSec,
    activeSource?.status,
  ]);

  useEffect(() => {
    if (
      !activeSource ||
      activeSource.status !== 'playing' ||
      activeSource.positionSec === null
    ) {
      return;
    }
    const timer = window.setInterval(() => {
      if (draggingRef.current) return;
      const anchor = anchorRef.current;
      if (!anchor || anchor.id !== activeSource.id) return;
      const elapsed = Math.max(0, (Date.now() - anchor.atMs) / 1000);
      const next =
        anchor.duration && anchor.duration > 0
          ? Math.min(anchor.duration, anchor.basePos + elapsed)
          : anchor.basePos + elapsed;
      setDisplayPos(next);
    }, 250);
    return () => window.clearInterval(timer);
  }, [activeSource?.id, activeSource?.status, activeSource?.positionSec]);

  const effectivePos = dragPos ?? displayPos ?? activeSource?.positionSec ?? null;

  const commitSeek = (sec: number) => {
    if (!activeSource) return;
    draggingRef.current = false;
    pendingSeekUntilRef.current = Date.now() + 900;
    anchorRef.current = {
      id: activeSource.id,
      basePos: sec,
      atMs: Date.now(),
      duration: activeSource.durationSec,
    };
    setDisplayPos(sec);
    setDragPos(null);
    void onMediaControl('seek_to', sec, activeSource.id);
  };

  const masterPercent = Math.round(volume.master * 100);

  return (
    <div className="space-y-5">
      {/* Multi-Source Media Deck */}
      <Card className="p-5">
        <Card.Header className="min-h-8 flex-row items-center justify-between gap-2">
          <div className="flex min-w-0 items-center gap-2.5">
            <Card.Title className="shrink-0 text-[15px]">多源媒体控制</Card.Title>
            <Chip
              size="sm"
              variant="soft"
              color={media.extensionConnected ? 'success' : 'warning'}
              className="shrink-0 gap-1 whitespace-nowrap"
            >
              <Chrome className="size-3" />
              {media.extensionConnected ? '浏览器扩展已连接' : '仅系统 SMTC'}
            </Chip>
          </div>

          {!media.extensionConnected && (
            <Button
              size="sm"
              variant="secondary"
              onPress={() => {
                void navigator.clipboard.writeText(
                  'e:\\Code\\GitHub\\Muse_Helm\\browser-extension',
                );
                notify.info('已复制扩展目录路径，请在浏览器扩展页加载已解压扩展');
              }}
              className="shrink-0 [&_svg]:size-3.5"
            >
              <Copy />
              复制扩展路径
            </Button>
          )}
        </Card.Header>

        <Card.Content className="pt-2">
          {media.sources.length === 0 ? (
            <Surface
              variant="secondary"
              className="flex flex-col items-center justify-center gap-2 rounded-2xl border border-dashed border-border py-10 text-center"
            >
              <div className="flex size-10 items-center justify-center rounded-xl bg-default text-muted">
                <Disc3 className="size-5" />
              </div>
              <p className="text-[13px] font-medium text-foreground">暂无活跃媒体会话</p>
              <p className="text-xs text-muted">打开抖音、B 站或本地音乐播放器后将自动接入</p>
            </Surface>
          ) : (
            <div className="grid grid-cols-12 items-stretch gap-5">
              {/* Now Playing Deck */}
              {activeSource && (
                <Surface
                  variant="secondary"
                  className="col-span-7 flex flex-col justify-between gap-5 rounded-2xl p-4"
                >
                  <div className="flex items-start justify-between gap-3">
                    <div className="min-w-0 flex-1 space-y-1">
                      <div className="flex h-6 min-w-0 items-center gap-2">
                        <Chip
                          size="sm"
                          variant="soft"
                          color={activeSource.status === 'playing' ? 'success' : 'default'}
                          className="shrink-0 whitespace-nowrap"
                        >
                          {activeSource.status === 'playing' ? '播放中' : '已暂停'}
                        </Chip>
                        <span className="min-w-0 truncate text-xs text-muted">
                          {activeSource.appName}
                          {activeSource.artist ? ` · ${activeSource.artist}` : ''}
                        </span>
                      </div>
                      <div className="truncate text-[16px] font-semibold text-foreground">
                        {activeSource.title}
                      </div>
                    </div>

                    <div className="flex shrink-0 items-center gap-1.5">
                      <Tooltip>
                        <Button
                          isIconOnly
                          size="sm"
                          variant="tertiary"
                          isDisabled={!activeSource.canSkip}
                          aria-label="上一首"
                          onPress={() =>
                            void onMediaControl('prev', undefined, activeSource.id)
                          }
                          className="[&_svg]:size-4"
                        >
                          <SkipBack />
                        </Button>
                        <Tooltip.Content>上一首</Tooltip.Content>
                      </Tooltip>

                      <Tooltip>
                        <Button
                          isIconOnly
                          size="md"
                          variant="primary"
                          aria-label={activeSource.status === 'playing' ? '暂停' : '播放'}
                          onPress={() =>
                            void onMediaControl('play_pause', undefined, activeSource.id)
                          }
                          className="[&_svg]:size-4"
                        >
                          {activeSource.status === 'playing' ? <Pause /> : <Play />}
                        </Button>
                        <Tooltip.Content>
                          {activeSource.status === 'playing' ? '暂停' : '播放'}
                        </Tooltip.Content>
                      </Tooltip>

                      <Tooltip>
                        <Button
                          isIconOnly
                          size="sm"
                          variant="tertiary"
                          isDisabled={!activeSource.canSkip}
                          aria-label="下一首"
                          onPress={() =>
                            void onMediaControl('next', undefined, activeSource.id)
                          }
                          className="[&_svg]:size-4"
                        >
                          <SkipForward />
                        </Button>
                        <Tooltip.Content>下一首</Tooltip.Content>
                      </Tooltip>
                    </div>
                  </div>

                  {/* Timeline Scrubber */}
                  <div className="flex items-center gap-3">
                    <span className="w-10 font-mono text-[11.5px] text-muted tabular-nums">
                      {fmtSec(effectivePos)}
                    </span>
                    <Slider
                      aria-label="播放进度"
                      minValue={0}
                      maxValue={Math.max(1, Math.round(activeSource.durationSec || 100))}
                      value={Math.round(effectivePos || 0)}
                      isDisabled={!activeSource.canSeek || !activeSource.durationSec}
                      onChange={(next) => {
                        const v = Array.isArray(next) ? next[0] : next;
                        draggingRef.current = true;
                        setDragPos(v);
                      }}
                      onChangeEnd={(next) => {
                        const v = Array.isArray(next) ? next[0] : next;
                        commitSeek(v);
                      }}
                      className="block flex-1"
                    >
                      <Slider.Track>
                        <Slider.Fill />
                        <Slider.Thumb />
                      </Slider.Track>
                    </Slider>
                    <span className="w-10 text-right font-mono text-[11.5px] text-muted tabular-nums">
                      {fmtSec(activeSource.durationSec)}
                    </span>
                  </div>
                </Surface>
              )}

              {/* Source Switcher List */}
              <div className="col-span-5 flex flex-col gap-2">
                <div className="flex items-center justify-between text-xs text-muted">
                  <span>媒体来源</span>
                  <span className="font-mono tabular-nums">{media.sources.length}</span>
                </div>
                <ScrollShadow className="h-[144px] space-y-1.5 pr-1">
                  {media.sources.map((src) => {
                    const selected = src.id === activeSource?.id;
                    return (
                      <button
                        key={src.id}
                        type="button"
                        onClick={() => void onSelectSource(src.id)}
                        className={`flex w-full cursor-pointer items-center gap-2.5 rounded-xl px-3 py-2 text-left transition-colors ${
                          selected
                            ? 'bg-accent-soft text-accent'
                            : 'bg-surface-secondary/70 text-foreground hover:bg-surface-secondary'
                        }`}
                      >
                        <span
                          className={`size-2 shrink-0 rounded-full ${
                            src.status === 'playing' ? 'bg-success' : 'bg-muted/45'
                          }`}
                        />
                        <div className="min-w-0 flex-1">
                          <div className="truncate text-[12.5px] font-medium">{src.appName}</div>
                          <div
                            className={`truncate text-[11px] ${
                              selected ? 'text-accent/80' : 'text-muted'
                            }`}
                          >
                            {src.title}
                          </div>
                        </div>
                      </button>
                    );
                  })}
                </ScrollShadow>
              </div>
            </div>
          )}
        </Card.Content>
      </Card>

      {/* WASAPI Mixer Console */}
      <Card className="p-5">
        <Card.Header className="min-h-7 flex-row items-center justify-between gap-2">
          <Card.Title className="text-[15px]">音量混音台（WASAPI）</Card.Title>
          <span className="font-mono text-xs text-muted tabular-nums">
            {volume.sessions.length} 个音频会话
          </span>
        </Card.Header>

        <Card.Content className="space-y-4 pt-2">
          {/* Master Output Strip */}
          <Surface
            variant="secondary"
            className="flex items-center gap-4 rounded-xl px-4 py-3"
          >
            <div className="flex size-8 shrink-0 items-center justify-center rounded-lg bg-accent-soft text-accent">
              <Volume2 className="size-4" />
            </div>
            <span className="w-24 shrink-0 text-[13px] font-semibold text-foreground">
              系统主音量
            </span>
            <Slider
              aria-label="系统主音量"
              minValue={0}
              maxValue={100}
              value={masterPercent}
              onChange={(next) => {
                const v = Array.isArray(next) ? next[0] : next;
                void onSetMasterVolume(v / 100);
              }}
              className="block flex-1"
            >
              <Slider.Track>
                <Slider.Fill />
                <Slider.Thumb />
              </Slider.Track>
            </Slider>
            <span className="w-11 shrink-0 text-right font-mono text-[13px] font-semibold text-foreground tabular-nums">
              {masterPercent}%
            </span>
          </Surface>

          {volume.sessions.length > 0 && (
            <>
              <Separator />
              <div className="grid grid-cols-2 gap-3">
                {volume.sessions.map((sess) => {
                  const pct = Math.round(sess.volume * 100);
                  return (
                    <Surface
                      key={sess.id}
                      variant="secondary"
                      className="flex items-center gap-3 rounded-xl px-3.5 py-2.5"
                    >
                      <Tooltip>
                        <Button
                          isIconOnly
                          size="sm"
                          variant={sess.muted ? 'danger-soft' : 'tertiary'}
                          aria-label={sess.muted ? '取消静音' : '静音'}
                          onPress={() =>
                            void onSetAppVolume(sess.pid, undefined, !sess.muted)
                          }
                          className="shrink-0 [&_svg]:size-3.5"
                        >
                          {sess.muted ? <VolumeX /> : <Volume2 />}
                        </Button>
                        <Tooltip.Content>
                          {sess.muted ? '取消静音' : '静音'}
                        </Tooltip.Content>
                      </Tooltip>

                      <div className="w-28 min-w-0 shrink-0">
                        <div className="truncate text-[12.5px] font-medium text-foreground">
                          {sess.displayName}
                        </div>
                        <div className="flex items-center gap-1.5 text-[10.5px] text-muted">
                          <span
                            className={`size-1.5 rounded-full ${
                              sess.active ? 'bg-success' : 'bg-muted/45'
                            }`}
                          />
                          <span>{sess.active ? '发声中' : '空闲'}</span>
                        </div>
                      </div>

                      <Slider
                        aria-label={`${sess.displayName} 音量`}
                        minValue={0}
                        maxValue={100}
                        value={pct}
                        onChange={(next) => {
                          const v = Array.isArray(next) ? next[0] : next;
                          void onSetAppVolume(sess.pid, v / 100, false);
                        }}
                        className="block flex-1"
                      >
                        <Slider.Track>
                          <Slider.Fill />
                          <Slider.Thumb />
                        </Slider.Track>
                      </Slider>

                      <span className="w-10 shrink-0 text-right font-mono text-[11.5px] text-muted tabular-nums">
                        {pct}%
                      </span>
                    </Surface>
                  );
                })}
              </div>
            </>
          )}
        </Card.Content>
      </Card>
    </div>
  );
}
