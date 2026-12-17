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

  return (
    <div className="space-y-4">
      {/* Multi-source Media Center */}
      <div className="space-y-3 rounded-2xl border border-[var(--hairline)] bg-[var(--surface-card)] p-5 backdrop-blur-md">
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
                          ? 'bg-emerald-500 animate-pulse'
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
                    {fmtSec(activeSource.positionSec)}
                  </span>
                  <input
                    type="range"
                    min={0}
                    max={Math.max(1, Math.round(activeSource.durationSec || 100))}
                    value={Math.round(activeSource.positionSec || 0)}
                    disabled={!activeSource.canSeek || !activeSource.durationSec}
                    onChange={(e) =>
                      void onMediaControl('seek_to', Number(e.target.value), activeSource.id)
                    }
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
      <div className="space-y-3 rounded-2xl border border-[var(--hairline)] bg-[var(--surface-card)] p-5 backdrop-blur-md">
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
