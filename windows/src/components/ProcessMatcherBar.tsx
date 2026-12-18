import { useEffect, useMemo, useRef, useState } from 'react';
import { invoke } from '@tauri-apps/api/core';
import { open as openFileDialog } from '@tauri-apps/plugin-dialog';
import { AppWindow, Check, FolderOpen, Plus, RefreshCw, Search, X } from 'lucide-react';
import { GlassButton } from '@/components/liquid-glass/glass-button';
import { toast } from '@/components/liquid-glass/glass-toast';
import type { RunningAppInfo } from '@/types';

interface ProcessMatcherBarProps {
  processes: string[];
  onChange: (next: string[]) => void;
  compact?: boolean;
}

function normalizeProcName(raw: string): string {
  const trimmed = raw.trim().replace(/^["']|["']$/g, '');
  if (!trimmed) return '';
  const parts = trimmed.split(/[\\/]/);
  return (parts[parts.length - 1] || trimmed).trim();
}

export function ProcessMatcherBar({
  processes,
  onChange,
  compact = false,
}: ProcessMatcherBarProps) {
  const [draft, setDraft] = useState('');
  const [pickerOpen, setPickerOpen] = useState(false);
  const [loadingApps, setLoadingApps] = useState(false);
  const [runningApps, setRunningApps] = useState<RunningAppInfo[]>([]);
  const [filter, setFilter] = useState('');
  const containerRef = useRef<HTMLDivElement>(null);

  const lowerSet = useMemo(
    () => new Set(processes.map((p) => p.trim().toLowerCase())),
    [processes],
  );

  const loadRunningApps = async () => {
    setLoadingApps(true);
    try {
      const list = await invoke<RunningAppInfo[]>('list_running_apps');
      setRunningApps(list);
    } catch (e) {
      toast.error(`获取运行程序失败: ${String(e)}`);
    } finally {
      setLoadingApps(false);
    }
  };

  useEffect(() => {
    if (!pickerOpen) return;
    void loadRunningApps();
    const onPointerDown = (e: PointerEvent) => {
      if (containerRef.current && !containerRef.current.contains(e.target as Node)) {
        setPickerOpen(false);
      }
    };
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        e.preventDefault();
        e.stopPropagation();
        setPickerOpen(false);
      }
    };
    document.addEventListener('pointerdown', onPointerDown, true);
    window.addEventListener('keydown', onKeyDown, true);
    return () => {
      document.removeEventListener('pointerdown', onPointerDown, true);
      window.removeEventListener('keydown', onKeyDown, true);
    };
  }, [pickerOpen]);

  const addProcess = (raw: string) => {
    const tokens = raw
      .split(/[,，;；]+/)
      .map(normalizeProcName)
      .filter(Boolean);
    if (tokens.length === 0) return;
    const next = [...processes];
    const seen = new Set(next.map((p) => p.toLowerCase()));
    let added = false;
    for (const tok of tokens) {
      if (!seen.has(tok.toLowerCase())) {
        seen.add(tok.toLowerCase());
        next.push(tok);
        added = true;
      }
    }
    if (added) {
      onChange(next);
    }
  };

  const toggleProcess = (procName: string) => {
    const clean = normalizeProcName(procName);
    if (!clean) return;
    const low = clean.toLowerCase();
    if (lowerSet.has(low)) {
      onChange(processes.filter((p) => p.toLowerCase() !== low));
    } else {
      onChange([...processes, clean]);
    }
  };

  const removeProcess = (procName: string) => {
    const low = procName.toLowerCase();
    onChange(processes.filter((p) => p.toLowerCase() !== low));
  };

  const handleBrowseExe = async () => {
    try {
      const selected = await openFileDialog({
        multiple: false,
        title: '选择要自动匹配的程序 (.exe)',
        filters: [{ name: '应用程序', extensions: ['exe'] }],
      });
      if (typeof selected === 'string' && selected.trim()) {
        const exeName = normalizeProcName(selected);
        if (exeName) {
          addProcess(exeName);
          toast.success(`已添加匹配程序 ${exeName}`);
          setPickerOpen(false);
        }
      }
    } catch (e) {
      toast.error(`选择程序失败: ${String(e)}`);
    }
  };

  const filteredApps = useMemo(() => {
    const q = filter.trim().toLowerCase();
    if (!q) return runningApps;
    return runningApps.filter(
      (a) =>
        a.processName.toLowerCase().includes(q) || a.windowTitle.toLowerCase().includes(q),
    );
  }, [runningApps, filter]);

  const commitDraft = () => {
    if (!draft.trim()) return;
    addProcess(draft);
    setDraft('');
  };

  return (
    <div ref={containerRef} className="relative flex min-w-0 flex-1 items-center gap-2">
      <div
        className={`flex min-h-8 min-w-0 flex-1 flex-wrap items-center gap-1.5 rounded-2xl border border-black/10 bg-white/70 px-2.5 py-1 shadow-[inset_0_1px_0_rgba(255,255,255,0.6)] backdrop-blur-md transition focus-within:border-[var(--accent)]/45 dark:border-white/12 dark:bg-white/6 ${
          compact ? 'min-h-9' : ''
        }`}
      >
        {processes.map((proc) => (
          <span
            key={proc}
            className="inline-flex max-w-[170px] items-center gap-1 rounded-full border border-black/8 bg-black/[0.045] py-0.5 pr-1 pl-2 font-mono text-[11px] font-medium text-[var(--text-primary)] dark:border-white/12 dark:bg-white/10"
          >
            <span className="truncate">{proc}</span>
            <button
              type="button"
              onClick={() => removeProcess(proc)}
              aria-label={`移除 ${proc}`}
              className="flex h-3.5 w-3.5 shrink-0 cursor-pointer items-center justify-center rounded-full text-[var(--text-muted)] transition hover:bg-rose-500/20 hover:text-rose-500"
            >
              <X className="h-2.5 w-2.5" />
            </button>
          </span>
        ))}
        <input
          value={draft}
          onChange={(e) => setDraft(e.target.value)}
          onKeyDown={(e) => {
            if (e.key === 'Enter' || e.key === ',') {
              e.preventDefault();
              commitDraft();
            } else if (e.key === 'Backspace' && !draft && processes.length > 0) {
              removeProcess(processes[processes.length - 1]);
            }
          }}
          onBlur={commitDraft}
          placeholder={
            processes.length === 0
              ? '输入进程名（如 Code.exe）回车，或点右侧选择程序'
              : '添加进程...'
          }
          aria-label="自动切换匹配进程"
          className="h-6 min-w-[96px] flex-1 bg-transparent px-1 font-mono text-[11.5px] text-[var(--text-primary)] placeholder:font-sans placeholder:text-[var(--text-muted)]/75"
        />
      </div>

      <GlassButton
        size="sm"
        onClick={() => {
          setFilter('');
          setPickerOpen((prev) => !prev);
        }}
        icon={<Plus />}
        iconPosition="start"
      >
        选择程序
      </GlassButton>

      {pickerOpen && (
        <div className="absolute top-full right-0 z-50 mt-2 w-80 overflow-hidden rounded-2xl border border-black/10 bg-white/95 shadow-[0_20px_52px_rgba(15,23,42,0.18),0_4px_12px_rgba(15,23,42,0.06)] backdrop-blur-2xl dark:border-white/15 dark:bg-[#192132]/96 dark:shadow-[0_22px_58px_rgba(0,0,0,0.55)]">
          <div className="flex items-center justify-between border-b border-[var(--hairline)] px-3 py-2">
            <div className="flex items-center gap-1.5 text-[12px] font-semibold">
              <AppWindow className="h-3.5 w-3.5 text-[var(--accent)]" />
              <span>从运行中的窗口添加</span>
            </div>
            <button
              type="button"
              onClick={() => void loadRunningApps()}
              aria-label="刷新窗口列表"
              className="flex h-6 w-6 cursor-pointer items-center justify-center rounded-full text-[var(--text-muted)] transition hover:bg-black/6 hover:text-[var(--text-primary)] dark:hover:bg-white/10"
            >
              <RefreshCw className={`h-3.5 w-3.5 ${loadingApps ? 'animate-spin' : ''}`} />
            </button>
          </div>

          <div className="border-b border-[var(--hairline)] px-2.5 py-2">
            <div className="flex items-center gap-1.5 rounded-full border border-black/8 bg-black/[0.035] px-2.5 py-1 dark:border-white/10 dark:bg-white/6">
              <Search className="h-3 w-3 shrink-0 text-[var(--text-muted)]" />
              <input
                value={filter}
                onChange={(e) => setFilter(e.target.value)}
                placeholder="筛选窗口标题或进程名..."
                className="w-full bg-transparent text-[12px] text-[var(--text-primary)] placeholder:text-[var(--text-muted)]/75"
              />
            </div>
          </div>

          <div className="max-h-56 space-y-0.5 overflow-y-auto p-1.5">
            {loadingApps && runningApps.length === 0 ? (
              <div className="py-6 text-center text-[12px] text-[var(--text-muted)]">
                正在读取当前窗口...
              </div>
            ) : filteredApps.length === 0 ? (
              <div className="py-6 text-center text-[12px] text-[var(--text-muted)]">
                未找到匹配的运行程序
              </div>
            ) : (
              filteredApps.map((app) => {
                const selected = lowerSet.has(app.processName.toLowerCase());
                return (
                  <button
                    key={app.processName}
                    type="button"
                    onClick={() => toggleProcess(app.processName)}
                    className={`flex w-full cursor-pointer items-center justify-between gap-2 rounded-xl px-2.5 py-1.5 text-left transition ${
                      selected
                        ? 'bg-[var(--accent-soft)] text-[var(--accent)]'
                        : 'hover:bg-black/5 dark:hover:bg-white/8'
                    }`}
                  >
                    <div className="min-w-0 flex-1">
                      <div className="truncate text-[12px] font-medium">
                        {app.windowTitle}
                      </div>
                      <div className="truncate font-mono text-[10.5px] opacity-70">
                        {app.processName}
                      </div>
                    </div>
                    {selected ? (
                      <Check className="h-3.5 w-3.5 shrink-0 text-[var(--accent)]" />
                    ) : (
                      <Plus className="h-3.5 w-3.5 shrink-0 opacity-45" />
                    )}
                  </button>
                );
              })
            )}
          </div>

          <div className="border-t border-[var(--hairline)] p-1.5">
            <button
              type="button"
              onClick={() => void handleBrowseExe()}
              className="flex w-full cursor-pointer items-center justify-center gap-1.5 rounded-xl px-3 py-2 text-[12px] font-medium text-[var(--accent)] transition hover:bg-[var(--accent-soft)]"
            >
              <FolderOpen className="h-3.5 w-3.5" />
              <span>从磁盘选择 .exe 程序...</span>
            </button>
          </div>
        </div>
      )}
    </div>
  );
}
