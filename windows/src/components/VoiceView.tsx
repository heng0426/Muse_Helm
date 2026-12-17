import { useEffect, useRef, useState } from 'react';
import { open } from '@tauri-apps/plugin-dialog';
import {
  CheckCircle2,
  Cloud,
  Download,
  FolderOpen,
  HardDrive,
  Plus,
  Save,
  Sparkles,
  Trash2,
} from 'lucide-react';
import { GlassButton } from '@/components/liquid-glass/glass-button';
import { GlassInput } from '@/components/liquid-glass/glass-input';
import { GlassTabs } from '@/components/liquid-glass/glass-tabs';
import { Switch } from '@/components/liquid-glass/controls/Switch';
import { toast } from '@/components/liquid-glass/glass-toast';
import type { AsrConfig, AsrEngineKind, ModelInstallProgress } from '@/types';

interface VoiceViewProps {
  asr: AsrConfig;
  localReady: boolean;
  installProgress: ModelInstallProgress;
  onSaveAsr: (next: AsrConfig) => Promise<void>;
  onInstallLocalModel: () => Promise<void>;
}

const CLOUD_PRESETS = [
  {
    id: 'siliconflow',
    label: 'SiliconFlow (SenseVoice)',
    url: 'https://api.siliconflow.cn/v1/audio/transcriptions',
    model: 'FunAudioLLM/SenseVoiceSmall',
  },
  {
    id: 'openai',
    label: 'OpenAI Whisper',
    url: 'https://api.openai.com/v1/audio/transcriptions',
    model: 'gpt-4o-mini-transcribe',
  },
  {
    id: 'groq',
    label: 'Groq Turbo',
    url: 'https://api.groq.com/openai/v1/audio/transcriptions',
    model: 'whisper-large-v3-turbo',
  },
];

export function VoiceView({
  asr,
  localReady,
  installProgress,
  onSaveAsr,
  onInstallLocalModel,
}: VoiceViewProps) {
  const [form, setForm] = useState<AsrConfig>(asr);
  const [newFrom, setNewFrom] = useState('');
  const [newTo, setNewTo] = useState('');
  const [saving, setSaving] = useState(false);

  const asrSnapshot = JSON.stringify(asr);
  const lastSyncedAsrRef = useRef(asrSnapshot);

  useEffect(() => {
    if (asrSnapshot === lastSyncedAsrRef.current) return;
    lastSyncedAsrRef.current = asrSnapshot;
    setForm(asr);
  }, [asrSnapshot, asr]);

  const handleSave = async () => {
    setSaving(true);
    try {
      await onSaveAsr(form);
      toast.success('语音引擎与热词表已保存');
    } catch (e) {
      toast.error(String(e));
    } finally {
      setSaving(false);
    }
  };

  const handleAddGlossary = () => {
    if (!newFrom.trim() || !newTo.trim()) return;
    setForm({
      ...form,
      glossary: [
        { from: newFrom.trim(), to: newTo.trim(), caseSensitive: false },
        ...form.glossary,
      ],
    });
    setNewFrom('');
    setNewTo('');
  };

  const handleInstall = async () => {
    try {
      await onInstallLocalModel();
      toast.info('已开始下载 SenseVoice 运行时与模型至 D 盘');
    } catch (e) {
      toast.error(String(e));
    }
  };

  const handlePickModelDir = async () => {
    const selected = await open({
      directory: true,
      multiple: false,
      defaultPath: form.modelDir || undefined,
      title: '选择 SenseVoice 模型存储目录',
    });
    if (typeof selected === 'string' && selected.trim()) {
      setForm({ ...form, modelDir: selected });
    }
  };

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-3 rounded-2xl border border-[var(--hairline)] bg-[var(--surface-card)] p-4 backdrop-blur-md">
        <GlassTabs<AsrEngineKind>
          aria-label="语音识别引擎"
          size="sm"
          value={form.engine}
          onValueChange={(engine) => setForm({ ...form, engine })}
          highlightClassName="bg-white dark:bg-[#232B3B]"
          options={[
            { value: 'sensevoice_local', label: '本地离线 SenseVoice', icon: <HardDrive /> },
            { value: 'cloud_openai_compat', label: '云端兼容 API', icon: <Cloud /> },
          ]}
        />
        <GlassButton
          size="sm"
          material="tinted"
          disabled={saving}
          onClick={() => void handleSave()}
          icon={<Save />}
          iconPosition="start"
          className="bg-[#007AFF] text-white dark:bg-[#0A84FF]"
        >
          {saving ? '保存中...' : '保存语音配置'}
        </GlassButton>
      </div>

      {/* Engine Detail Card */}
      {form.engine === 'sensevoice_local' ? (
        <div className="space-y-3 rounded-2xl border border-[var(--hairline)] bg-[var(--surface-card)] p-5 backdrop-blur-md">
          <div className="flex items-center justify-between">
            <div className="flex items-center gap-2">
              <span className="text-[14px] font-semibold">PC 本地离线 SenseVoice-Small (ONNX)</span>
              <span
                className={`inline-flex items-center gap-1 rounded-full px-2.5 py-0.5 text-[11px] font-medium ${
                  localReady
                    ? 'bg-emerald-500/15 text-emerald-600 dark:text-emerald-400'
                    : 'bg-amber-500/15 text-amber-600 dark:text-amber-400'
                }`}
              >
                {localReady && <CheckCircle2 className="h-3 w-3" />}
                {localReady ? '已就绪' : '未下载模型'}
              </span>
            </div>
            <GlassButton
              size="sm"
              material="tinted"
              disabled={installProgress.running}
              onClick={() => void handleInstall()}
              icon={<Download />}
              iconPosition="start"
              className="bg-[#007AFF] text-white"
            >
              {installProgress.running
                ? `安装中 ${installProgress.percent}%`
                : localReady
                  ? '校验 / 重装模型'
                  : '一键下载到 D 盘 (~250 MB)'}
            </GlassButton>
          </div>

          <div className="grid grid-cols-2 gap-3">
            <div>
              <div className="mb-1 text-[12px] text-[var(--text-muted)]">模型存储目录（严格落 D 盘）</div>
              <div className="flex items-center gap-2">
                <GlassInput
                  size="sm"
                  clearable={false}
                  value={form.modelDir}
                  onValueChange={(v) => setForm({ ...form, modelDir: v })}
                  className="w-full min-w-0 flex-1"
                />
                <GlassButton
                  size="sm"
                  onClick={() => void handlePickModelDir()}
                  icon={<FolderOpen />}
                  iconPosition="start"
                >
                  选择目录
                </GlassButton>
              </div>
            </div>
            <div>
              <div className="mb-1 text-[12px] text-[var(--text-muted)]">识别语言</div>
              <select
                value={form.language}
                onChange={(e) => setForm({ ...form, language: e.target.value })}
                className="h-8 w-full rounded-xl border border-[var(--hairline)] bg-[var(--surface-card-solid)] px-2.5 text-[12px]"
              >
                <option value="auto">自动检测（推荐，中英混输）</option>
                <option value="zh">中文优先</option>
                <option value="en">英文优先</option>
              </select>
            </div>
          </div>

          {(installProgress.running || installProgress.error || installProgress.stage) && (
            <div className="space-y-1.5 rounded-xl border border-[var(--hairline)] bg-black/5 p-3 text-[12px] dark:bg-white/5">
              <div className="flex justify-between">
                <span>{installProgress.stage}</span>
                <span className="font-mono tabular-nums">{installProgress.percent}%</span>
              </div>
              <div className="h-1.5 overflow-hidden rounded-full bg-black/10 dark:bg-white/10">
                <div
                  className="h-full rounded-full bg-[#007AFF] transition-all duration-300"
                  style={{ width: `${installProgress.percent}%` }}
                />
              </div>
              {installProgress.error && (
                <div className="text-rose-500">{installProgress.error}</div>
              )}
            </div>
          )}
        </div>
      ) : (
        <div className="space-y-3 rounded-2xl border border-[var(--hairline)] bg-[var(--surface-card)] p-5 backdrop-blur-md">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <span className="text-[14px] font-semibold">云端 OpenAI 兼容语音转写接口</span>
            <div className="flex flex-wrap gap-1.5">
              {CLOUD_PRESETS.map((p) => (
                <button
                  key={p.id}
                  type="button"
                  onClick={() =>
                    setForm({
                      ...form,
                      cloudProvider: p.id,
                      cloudBaseUrl: p.url,
                      cloudModel: p.model,
                    })
                  }
                  className="rounded-full border border-[var(--hairline)] bg-black/5 px-2.5 py-1 text-[11px] hover:border-[var(--accent)] dark:bg-white/5"
                >
                  {p.label}
                </button>
              ))}
            </div>
          </div>

          <div className="grid grid-cols-2 gap-3">
            <div>
              <div className="mb-1 text-[12px] text-[var(--text-muted)]">API Endpoint</div>
              <GlassInput
                size="sm"
                value={form.cloudBaseUrl}
                onValueChange={(v) => setForm({ ...form, cloudBaseUrl: v })}
                placeholder="https://api.siliconflow.cn/v1/audio/transcriptions"
              />
            </div>
            <div>
              <div className="mb-1 text-[12px] text-[var(--text-muted)]">模型名</div>
              <GlassInput
                size="sm"
                value={form.cloudModel}
                onValueChange={(v) => setForm({ ...form, cloudModel: v })}
                placeholder="FunAudioLLM/SenseVoiceSmall"
              />
            </div>
          </div>

          <div>
            <div className="mb-1 text-[12px] text-[var(--text-muted)]">API Key</div>
            <input
              type="password"
              value={form.cloudApiKey}
              onChange={(e) => setForm({ ...form, cloudApiKey: e.target.value })}
              placeholder="sk-..."
              className="h-9 w-full rounded-xl border border-[var(--hairline)] bg-[var(--surface-card-solid)] px-3 font-mono text-[12px]"
            />
          </div>
        </div>
      )}

      {/* Reserved V2 LLM Polish Hook + Coding Glossary */}
      <div className="grid grid-cols-12 gap-4">
        <div className="col-span-7 space-y-3 rounded-2xl border border-[var(--hairline)] bg-[var(--surface-card)] p-5 backdrop-blur-md">
          <div className="text-[14px] font-semibold">
            Vibe Coding 编程术语热词替换表（{form.glossary.length}）
          </div>
          <div className="flex items-center gap-2">
            <GlassInput
              size="sm"
              value={newFrom}
              onValueChange={setNewFrom}
              placeholder="口语误识别词（如：泰瑞）"
              className="flex-1"
            />
            <span className="text-[var(--text-muted)]">→</span>
            <GlassInput
              size="sm"
              value={newTo}
              onValueChange={setNewTo}
              placeholder="标准术语（如：Tauri）"
              className="flex-1"
            />
            <GlassButton size="sm" onClick={handleAddGlossary} icon={<Plus />}>
              添加
            </GlassButton>
          </div>
          <div className="max-h-52 space-y-1.5 overflow-y-auto pr-1">
            {form.glossary.map((item, idx) => (
              <div
                key={`${item.from}-${idx}`}
                className="flex items-center justify-between rounded-xl border border-[var(--hairline)] px-3 py-1.5 text-[12px]"
              >
                <div className="flex items-center gap-2 font-mono">
                  <span className="text-[var(--text-muted)]">{item.from}</span>
                  <span>→</span>
                  <span className="font-semibold text-[var(--accent)]">{item.to}</span>
                </div>
                <button
                  type="button"
                  onClick={() =>
                    setForm({
                      ...form,
                      glossary: form.glossary.filter((_, i) => i !== idx),
                    })
                  }
                  aria-label="删除词条"
                  className="text-rose-500/75 hover:text-rose-500"
                >
                  <Trash2 className="h-3.5 w-3.5" />
                </button>
              </div>
            ))}
          </div>
        </div>

        <div className="col-span-5 space-y-3 rounded-2xl border border-[var(--hairline)] bg-[var(--surface-card)] p-5 backdrop-blur-md">
          <div className="flex items-center gap-2 text-[14px] font-semibold">
            <Sparkles className="h-4 w-4 text-indigo-500" />
            <span>云端 LLM 口语纠偏（扩展入口）</span>
          </div>
          <Switch
            size="sm"
            color="#5E5CE6"
            checked={form.llmPolishEnabled}
            onChange={(checked) => setForm({ ...form, llmPolishEnabled: checked })}
            label="启用 LLM 转写润色"
            description="识别后自动去语气词并修代码大小写"
          />
          {form.llmPolishEnabled && (
            <div className="space-y-2 pt-1">
              <GlassInput
                size="sm"
                value={form.llmBaseUrl}
                onValueChange={(v) => setForm({ ...form, llmBaseUrl: v })}
                placeholder="Chat Completions Endpoint"
              />
              <GlassInput
                size="sm"
                value={form.llmModel}
                onValueChange={(v) => setForm({ ...form, llmModel: v })}
                placeholder="模型名（如 deepseek-chat）"
              />
              <input
                type="password"
                value={form.llmApiKey}
                onChange={(e) => setForm({ ...form, llmApiKey: e.target.value })}
                placeholder="LLM API Key"
                className="h-8 w-full rounded-xl border border-[var(--hairline)] bg-[var(--surface-card-solid)] px-3 font-mono text-[12px]"
              />
            </div>
          )}
        </div>
      </div>
    </div>
  );
}
