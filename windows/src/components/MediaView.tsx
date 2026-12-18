import { useEffect, useRef, useState } from 'react';
import {
  Chrome,
  Pause,
  Play,
  SkipBack,
  SkipForward,
  Volume2,
  VolumeX,
} from 'lucide-react';
import { GlassButton } from '@/components/liquid-glass/glass-button';
import { toast } from '@/components/liquid-glass/glass-toast';
import type { MediaState, VolumeState } from '@/types';

interface MediaViewProps {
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

export function MediaView({
  volume,
  media,
  onSetMasterVolume,
  onSetAppVolume,
  onSelectSource,
  onMediaControl,
}: MediaViewProps) {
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

  // Sync local progress anchor whenever backend sends a fresh timeline snapshot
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
    // Keep optimistic thumb briefly right after a manual seek until backend catches up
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

  // Smooth 1s progression between backend 1Hz SMTC pushes while actively playing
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

  return (
    <div className="space-y-4">
      {/* Multi-source Media Center */}
      <div className="space-y-3 rounded-2xl border border-[var(--hairline)] bg-[var(--surface-card)] p-5">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div className="flex items-center gap-2.5">
            <span className="text-[14px] font-semibold">
              多源媒体切换（抖音 / B站 / 播放器）
            </span>
            <span
              className={`inline-flex items-center gap-1.5 rounded-full px-2.5 py-0.5 text-[11px] font-medium ${
                media.extensionConnected
                  ? 'bg-emerald-500/15 text-emerald-600 dark:text-emerald-400'
                  : 'bg-amber-500/15 text-amber-600 dark:text-amber-400'
              }`}
            >
              <Chrome className="h-3 w-3" />
              {media.extensionConnected ? '浏览器伴生扩展已连接' : '扩展未连接（仅 SMTC）'}
            </span>
          </div>
          {!media.extensionConnected && (
            <GlassButton
              size="sm"
              onClick={() => {
                void navigator.clipboard.writeText(
                  'e:\\Code\\GitHub\\Muse_Helm\\browser-extension',
                );
                toast.info('已复制扩展目录路径，请在 Edge/Chrome 扩展页开启开发者模式并加载已解压扩展');
              }}
            >
              复制扩展目录
            </GlassButton>
          )}
        </div>

        {/* Source Pills */}
        {media.sources.length === 0 ? (
          <div className="rounded-xl border border-dashed border-[var(--hairline)] py-7 text-center text-[13px] text-[var(--text-muted)]">
            当前没有活跃的视频或音乐播放器。打开抖音、B 站或音乐客户端后会自动列出。
          </div>
        ) : (
          <>
            <div className="flex flex-wrap gap-2">
              {media.sources.map((src) => {
                const selected = src.id === activeSource?.id;
                return (
                  <button
                    key={src.id}
                    type="button"
                    onClick={() => void onSelectSource(src.id)}
                    className={`flex items-center gap-2 rounded-full border px-3.5 py-1.5 text-[12px] font-medium transition ${
                      selected
                        ? 'border-[var(--accent)] bg-[var(--accent-soft)] text-[var(--accent)]'
                        : 'border-[var(--hairline)] bg-black/5 hover:border-[var(--accent)]/50 dark:bg-white/5'
                    }`}
                  >
                    <span
                      className={`h-2 w-2 rounded-full ${
                        src.status === 'playing'
                          ? 'bg-emerald-500 shadow-[0_0_6px_rgba(16,185,129,0.65)]'
                          : 'bg-slate-400'
                      }`}
                    />
                    <span>{src.appName}</span>
                    <span className="max-w-[140px] truncate text-[11px] opacity-70">
                      {src.title}
                    </span>
                  </button>
                );
              })}
            </div>

            {activeSource && (
              <div className="space-y-3 rounded-2xl border border-[var(--hairline)] bg-black/5 p-4 dark:bg-white/5">
                <div className="flex items-center justify-between gap-4">
                  <div className="min-w-0">
                    <div className="truncate text-[14px] font-semibold">
                      {activeSource.title}
                    </div>
                    <div className="mt-0.5 text-[12px] text-[var(--text-muted)]">
                      {activeSource.appName}
                      {activeSource.artist ? ` · ${activeSource.artist}` : ''}
                    </div>
                  </div>
                  <div className="flex shrink-0 items-center gap-2">
                    <GlassButton
                      size="sm"
                      disabled={!activeSource.canSkip}
                      onClick={() => void onMediaControl('prev', undefined, activeSource.id)}
                      icon={<SkipBack />}
                      aria-label="上一集"
                    />
                    <GlassButton
                      size="sm"
                      material="tinted"
                      onClick={() =>
                        void onMediaControl('play_pause', undefined, activeSource.id)
                      }
                      icon={activeSource.status === 'playing' ? <Pause /> : <Play />}
                      className="bg-[#007AFF] text-white"
                      aria-label="播放或暂停"
                    />
                    <GlassButton
                      size="sm"
                      disabled={!activeSource.canSkip}
                      onClick={() => void onMediaControl('next', undefined, activeSource.id)}
                      icon={<SkipForward />}
                      aria-label="下一集"
                    />
                  </div>
                </div>

                <div className="flex items-center gap-3 text-[11px] text-[var(--text-muted)]">
                  <span className="w-10 font-mono tabular-nums">
                    {fmtSec(effectivePos)}
                  </span>
                  <input
                    type="range"
                    min={0}
                    max={Math.max(1, Math.round(activeSource.durationSec || 100))}
                    value={Math.round(effectivePos || 0)}
                    disabled={!activeSource.canSeek || !activeSource.durationSec}
                    onPointerDown={() => {
                      draggingRef.current = true;
                    }}
                    onChange={(e) => {
                      const v = Number(e.target.value);
                      if (draggingRef.current) {
                        setDragPos(v);
                      } else {
                        commitSeek(v);
                      }
                    }}
                    onPointerUp={(e) => {
                      if (draggingRef.current) {
                        commitSeek(Number(e.currentTarget.value));
                      }
                    }}
                    onPointerCancel={() => {
                      draggingRef.current = false;
                      setDragPos(null);
                    }}
                    className="h-1.5 flex-1 cursor-pointer accent-[#007AFF]"
                  />
                  <span className="w-10 text-right font-mono tabular-nums">
                    {fmtSec(activeSource.durationSec)}
                  </span>
                </div>
              </div>
            )}
          </>
        )}
      </div>

      {/* WASAPI Master + Per-App Volume Mixer */}
      <div className="space-y-3 rounded-2xl border border-[var(--hairline)] bg-[var(--surface-card)] p-5">
        <div className="text-[14px] font-semibold">系统主音量与分应用独立混音（WASAPI）</div>

        <div className="flex items-center gap-3 rounded-xl border border-[var(--hairline)] bg-black/5 px-3.5 py-2.5 dark:bg-white/5">
          <Volume2 className="h-4 w-4 text-[var(--accent)]" />
          <span className="w-24 text-[13px] font-medium">系统主音量</span>
          <input
            type="range"
            min={0}
            max={100}
            value={Math.round(volume.master * 100)}
            onChange={(e) => void onSetMasterVolume(Number(e.target.value) / 100)}
            className="h-1.5 flex-1 cursor-pointer accent-[#007AFF]"
          />
          <span className="w-11 text-right font-mono text-[12px] tabular-nums">
            {Math.round(volume.master * 100)}%
          </span>
        </div>

        <div className="grid grid-cols-2 gap-2.5">
          {volume.sessions.map((sess) => (
            <div
              key={sess.id}
              className="flex items-center gap-2.5 rounded-xl border border-[var(--hairline)] px-3 py-2"
            >
              <button
                type="button"
                onClick={() => void onSetAppVolume(sess.pid, undefined, !sess.muted)}
                className={`rounded-lg p-1.5 transition ${
                  sess.muted
                    ? 'bg-rose-500/15 text-rose-500'
                    : 'bg-black/5 text-[var(--text-secondary)] dark:bg-white/5'
                }`}
                aria-label="切换应用静音"
              >
                {sess.muted ? (
                  <VolumeX className="h-3.5 w-3.5" />
                ) : (
                  <Volume2 className="h-3.5 w-3.5" />
                )}
              </button>
              <div className="w-28 min-w-0">
                <div className="truncate text-[12px] font-medium">{sess.displayName}</div>
                <div className="truncate text-[10px] text-[var(--text-muted)]">
                  {sess.active ? '发声中' : '空闲'}
                </div>
              </div>
              <input
                type="range"
                min={0}
                max={100}
                value={Math.round(sess.volume * 100)}
                onChange={(e) =>
                  void onSetAppVolume(sess.pid, Number(e.target.value) / 100, false)
                }
                className="h-1.5 flex-1 cursor-pointer accent-[#007AFF]"
              />
              <span className="w-9 text-right font-mono text-[11px] tabular-nums">
                {Math.round(sess.volume * 100)}%
              </span>
            </div>
          ))}
        </div>
      </div>
    </div>
  );
}
