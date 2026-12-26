import { useEffect, useRef, useState } from 'react';
import { open } from '@tauri-apps/plugin-dialog';
import {
  ArrowRight,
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
import {
  Alert,
  Button,
  Card,
  Chip,
  Description,
  Input,
  Label,
  ProgressBar,
  ScrollShadow,
  Separator,
  Surface,
  Switch,
  Tabs,
  TextField,
  Tooltip,
} from '@heroui/react';
import { notify } from '@/lib/notify';
import { HeroSelect } from './HeroSelect';
import type { AsrConfig, AsrEngineKind, ModelInstallProgress } from '@/types';

interface HeroVoiceViewProps {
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

export function HeroVoiceView({
  asr,
  localReady,
  installProgress,
  onSaveAsr,
  onInstallLocalModel,
}: HeroVoiceViewProps) {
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
      notify.success('语音引擎与热词表已保存');
    } catch (e) {
      notify.error(String(e));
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
      notify.info('已开始下载 SenseVoice 运行时与模型至 D 盘');
    } catch (e) {
      notify.error(String(e));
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
    <div className="space-y-5">
      {/* ASR Engine Configuration Card */}
      <Card className="p-5">
        <Card.Header className="min-h-9 flex-row items-center justify-between gap-3">
          <Tabs
            selectedKey={form.engine}
            onSelectionChange={(key) => {
              if (key === 'sensevoice_local' || key === 'cloud_openai_compat') {
                setForm({ ...form, engine: key as AsrEngineKind });
              }
            }}
            className="w-auto"
          >
            <Tabs.ListContainer>
              <Tabs.List aria-label="语音识别引擎" className="p-0.5">
                <Tabs.Tab id="sensevoice_local" className="h-8 gap-1.5 px-3.5 text-[12.5px]">
                  <HardDrive className="size-3.5" />
                  <span>本地离线 SenseVoice</span>
                  <Tabs.Indicator />
                </Tabs.Tab>
                <Tabs.Tab id="cloud_openai_compat" className="h-8 gap-1.5 px-3.5 text-[12.5px]">
                  <Cloud className="size-3.5" />
                  <span>云端兼容 API</span>
                  <Tabs.Indicator />
                </Tabs.Tab>
              </Tabs.List>
            </Tabs.ListContainer>
          </Tabs>

          <Button
            size="sm"
            variant="primary"
            isPending={saving}
            onPress={() => void handleSave()}
            className="[&_svg]:size-3.5"
          >
            <Save />
            {saving ? '保存中...' : '保存配置'}
          </Button>
        </Card.Header>

        <Separator className="my-3" />

        <Card.Content className="space-y-4">
          {form.engine === 'sensevoice_local' ? (
            <>
              <div className="flex min-h-8 items-center justify-between gap-3">
                <div className="flex min-w-0 items-center gap-2.5">
                  <span className="truncate text-[14px] font-semibold text-foreground">
                    SenseVoice-Small (ONNX)
                  </span>
                  <Chip
                    size="sm"
                    variant="soft"
                    color={localReady ? 'success' : 'warning'}
                    className="shrink-0 gap-1 whitespace-nowrap"
                  >
                    {localReady && <CheckCircle2 className="size-3" />}
                    {localReady ? '已就绪' : '未下载模型'}
                  </Chip>
                </div>

                <Button
                  size="sm"
                  variant={localReady ? 'secondary' : 'primary'}
                  isDisabled={installProgress.running}
                  onPress={() => void handleInstall()}
                  className="shrink-0 [&_svg]:size-3.5"
                >
                  <Download />
                  {installProgress.running
                    ? `安装中 ${installProgress.percent}%`
                    : localReady
                      ? '校验 / 重装模型'
                      : '一键下载到 D 盘 (~250 MB)'}
                </Button>
              </div>

              <div className="grid grid-cols-12 items-end gap-4">
                <div className="col-span-8 flex items-end gap-2">
                  <TextField
                    fullWidth
                    variant="secondary"
                    value={form.modelDir}
                    onChange={(modelDir) => setForm({ ...form, modelDir })}
                  >
                    <Label className="text-xs text-muted">模型存储目录（落盘 D 盘）</Label>
                    <Input variant="secondary" className="h-9 font-mono text-[12.5px]" />
                  </TextField>
                  <Button
                    size="sm"
                    variant="secondary"
                    onPress={() => void handlePickModelDir()}
                    className="h-9 shrink-0 [&_svg]:size-3.5"
                  >
                    <FolderOpen />
                    选择目录
                  </Button>
                </div>

                <div className="col-span-4 space-y-1.5">
                  <Label className="block text-xs text-muted">识别语言</Label>
                  <HeroSelect
                    aria-label="识别语言"
                    value={form.language}
                    onValueChange={(language) => setForm({ ...form, language })}
                    options={[
                      { value: 'auto', label: '自动检测（中英混输）' },
                      { value: 'zh', label: '中文优先' },
                      { value: 'en', label: '英文优先' },
                    ]}
                  />
                </div>
              </div>

              {(installProgress.running || installProgress.stage) && (
                <Surface variant="secondary" className="space-y-2 rounded-xl p-3.5">
                  <div className="flex items-center justify-between text-xs">
                    <span className="text-foreground">{installProgress.stage}</span>
                    <span className="font-mono font-medium text-foreground tabular-nums">
                      {installProgress.percent}%
                    </span>
                  </div>
                  <ProgressBar
                    aria-label="语音模型下载进度"
                    value={installProgress.percent}
                    color="accent"
                    size="sm"
                    className="w-full"
                  >
                    <ProgressBar.Track>
                      <ProgressBar.Fill />
                    </ProgressBar.Track>
                  </ProgressBar>
                </Surface>
              )}

              {installProgress.error && (
                <Alert status="danger">
                  <Alert.Indicator />
                  <Alert.Content>
                    <Alert.Description>{installProgress.error}</Alert.Description>
                  </Alert.Content>
                </Alert>
              )}
            </>
          ) : (
            <>
              <div className="flex min-h-8 flex-wrap items-center justify-between gap-2">
                <span className="text-[14px] font-semibold text-foreground">
                  OpenAI 兼容转写接口
                </span>
                <div className="flex flex-wrap items-center gap-1.5">
                  {CLOUD_PRESETS.map((p) => {
                    const active = form.cloudProvider === p.id;
                    return (
                      <Button
                        key={p.id}
                        size="sm"
                        variant={active ? 'primary' : 'secondary'}
                        onPress={() =>
                          setForm({
                            ...form,
                            cloudProvider: p.id,
                            cloudBaseUrl: p.url,
                            cloudModel: p.model,
                          })
                        }
                      >
                        {p.label}
                      </Button>
                    );
                  })}
                </div>
              </div>

              <div className="grid grid-cols-2 gap-4">
                <TextField
                  fullWidth
                  variant="secondary"
                  value={form.cloudBaseUrl}
                  onChange={(cloudBaseUrl) => setForm({ ...form, cloudBaseUrl })}
                >
                  <Label className="text-xs text-muted">API Endpoint</Label>
                  <Input
                    variant="secondary"
                    placeholder="https://api.siliconflow.cn/v1/audio/transcriptions"
                    className="h-9 font-mono text-[12.5px]"
                  />
                </TextField>

                <TextField
                  fullWidth
                  variant="secondary"
                  value={form.cloudModel}
                  onChange={(cloudModel) => setForm({ ...form, cloudModel })}
                >
                  <Label className="text-xs text-muted">模型名称</Label>
                  <Input
                    variant="secondary"
                    placeholder="FunAudioLLM/SenseVoiceSmall"
                    className="h-9 font-mono text-[12.5px]"
                  />
                </TextField>
              </div>

              <TextField
                fullWidth
                type="password"
                variant="secondary"
                value={form.cloudApiKey}
                onChange={(cloudApiKey) => setForm({ ...form, cloudApiKey })}
              >
                <Label className="text-xs text-muted">API Key</Label>
                <Input variant="secondary" placeholder="sk-..." className="h-9 font-mono text-[12.5px]" />
              </TextField>
            </>
          )}
        </Card.Content>
      </Card>

      {/* Bottom Split: Glossary & LLM Polish */}
      <div className="grid grid-cols-12 items-start gap-5">
        {/* Coding Glossary Card */}
        <Card className="col-span-7 p-5">
          <Card.Header className="min-h-7 flex-row items-center justify-between gap-2">
            <Card.Title className="text-[15px]">编程术语热词替换表</Card.Title>
            <Chip size="sm" variant="soft" color="default" className="font-mono tabular-nums">
              {form.glossary.length}
            </Chip>
          </Card.Header>

          <Card.Content className="space-y-3 pt-2">
            <div className="flex items-center gap-2">
              <Input
                variant="secondary"
                value={newFrom}
                onChange={(e) => setNewFrom(e.target.value)}
                onKeyDown={(e) => {
                  if (e.key === 'Enter') handleAddGlossary();
                }}
                placeholder="误识别词（如：泰瑞）"
                className="h-8.5 flex-1 text-[12.5px]"
              />
              <ArrowRight className="size-3.5 shrink-0 text-muted" />
              <Input
                variant="secondary"
                value={newTo}
                onChange={(e) => setNewTo(e.target.value)}
                onKeyDown={(e) => {
                  if (e.key === 'Enter') handleAddGlossary();
                }}
                placeholder="标准术语（如：Tauri）"
                className="h-8.5 flex-1 text-[12.5px]"
              />
              <Button
                size="sm"
                variant="primary"
                isDisabled={!newFrom.trim() || !newTo.trim()}
                onPress={handleAddGlossary}
                className="h-8.5 shrink-0 [&_svg]:size-3.5"
              >
                <Plus />
                添加
              </Button>
            </div>

            {form.glossary.length === 0 ? (
              <Surface
                variant="secondary"
                className="rounded-xl py-8 text-center text-xs text-muted"
              >
                暂无替换规则，添加常用代码术语以提升语音识别准确率
              </Surface>
            ) : (
              <ScrollShadow className="max-h-60 space-y-1.5 pr-1">
                {form.glossary.map((item, idx) => (
                  <Surface
                    key={`${item.from}-${idx}`}
                    variant="secondary"
                    className="flex items-center justify-between gap-2 rounded-xl px-3 py-2"
                  >
                    <div className="flex min-w-0 items-center gap-2 font-mono text-xs">
                      <span className="truncate text-muted">{item.from}</span>
                      <ArrowRight className="size-3 shrink-0 text-muted/70" />
                      <span className="truncate font-semibold text-accent">{item.to}</span>
                    </div>
                    <Tooltip>
                      <Button
                        isIconOnly
                        size="sm"
                        variant="ghost"
                        aria-label="删除词条"
                        onPress={() =>
                          setForm({
                            ...form,
                            glossary: form.glossary.filter((_, i) => i !== idx),
                          })
                        }
                        className="size-6 min-w-6 text-muted hover:text-danger [&_svg]:size-3.5"
                      >
                        <Trash2 />
                      </Button>
                      <Tooltip.Content>删除</Tooltip.Content>
                    </Tooltip>
                  </Surface>
                ))}
              </ScrollShadow>
            )}
          </Card.Content>
        </Card>

        {/* Cloud LLM Post-Polish Card */}
        <Card className="col-span-5 p-5">
          <Card.Header className="flex-row items-start justify-between gap-3">
            <div className="space-y-0.5">
              <Card.Title className="flex items-center gap-1.5 text-[15px]">
                <Sparkles className="size-4 text-accent" />
                <span>LLM 口语纠偏</span>
              </Card.Title>
              <Card.Description className="text-xs">
                自动去除语气词并规范代码大小写
              </Card.Description>
            </div>
            <Switch
              size="sm"
              aria-label="启用 LLM 转写润色"
              isSelected={form.llmPolishEnabled}
              onChange={(checked) => setForm({ ...form, llmPolishEnabled: checked })}
            >
              <Switch.Content>
                <Switch.Control>
                  <Switch.Thumb />
                </Switch.Control>
              </Switch.Content>
            </Switch>
          </Card.Header>

          {form.llmPolishEnabled && (
            <>
              <Separator className="my-3" />
              <Card.Content className="space-y-3">
                <TextField
                  fullWidth
                  variant="secondary"
                  value={form.llmBaseUrl}
                  onChange={(llmBaseUrl) => setForm({ ...form, llmBaseUrl })}
                >
                  <Label className="text-xs text-muted">Chat Completions Endpoint</Label>
                  <Input
                    variant="secondary"
                    placeholder="https://api.deepseek.com/v1/chat/completions"
                    className="h-8.5 font-mono text-xs"
                  />
                </TextField>

                <TextField
                  fullWidth
                  variant="secondary"
                  value={form.llmModel}
                  onChange={(llmModel) => setForm({ ...form, llmModel })}
                >
                  <Label className="text-xs text-muted">模型名称</Label>
                  <Input
                    variant="secondary"
                    placeholder="deepseek-chat"
                    className="h-8.5 font-mono text-xs"
                  />
                </TextField>

                <TextField
                  fullWidth
                  type="password"
                  variant="secondary"
                  value={form.llmApiKey}
                  onChange={(llmApiKey) => setForm({ ...form, llmApiKey })}
                >
                  <Label className="text-xs text-muted">API Key</Label>
                  <Input variant="secondary" placeholder="sk-..." className="h-8.5 font-mono text-xs" />
                  <Description className="text-[11px]">仅在本地加密配置中存储</Description>
                </TextField>
              </Card.Content>
            </>
          )}
        </Card>
      </div>
    </div>
  );
}
