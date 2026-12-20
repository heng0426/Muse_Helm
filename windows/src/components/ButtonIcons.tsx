import {
  ChevronDown,
  ChevronUp,
  Copy,
  Film,
  FolderOpen,
  GitBranch,
  Globe,
  Heart,
  Layers,
  LayoutGrid,
  Lock,
  Maximize2,
  MessageSquare,
  Mic,
  Monitor,
  Play,
  PlusCircle,
  Pointer,
  RefreshCw,
  Save,
  Scissors,
  Search,
  Sparkles,
  Square,
  Terminal,
  Undo2,
  VolumeX,
  Zap,
  type LucideIcon,
} from 'lucide-react';

export interface ButtonIconOption {
  id: string;
  label: string;
  Icon: LucideIcon;
}

/**
 * 1:1 synchronized semantic icon set shared with Android `semanticIcon(name)` in `TactileComponents.kt`.
 */
export const BUTTON_ICON_OPTIONS: ButtonIconOption[] = [
  { id: 'zap', label: '快捷闪电', Icon: Zap },
  { id: 'play', label: '运行/播放', Icon: Play },
  { id: 'square', label: '停止/打断', Icon: Square },
  { id: 'terminal', label: '终端/代码', Icon: Terminal },
  { id: 'sparkles', label: 'AI 灵感', Icon: Sparkles },
  { id: 'git', label: 'Git 分支', Icon: GitBranch },
  { id: 'plus', label: '新建/添加', Icon: PlusCircle },
  { id: 'save', label: '保存', Icon: Save },
  { id: 'folder', label: '文件夹', Icon: FolderOpen },
  { id: 'search', label: '搜索', Icon: Search },
  { id: 'refresh', label: '刷新', Icon: RefreshCw },
  { id: 'copy', label: '复制', Icon: Copy },
  { id: 'undo', label: '撤销', Icon: Undo2 },
  { id: 'scissors', label: '截图/剪切', Icon: Scissors },
  { id: 'globe', label: '浏览器', Icon: Globe },
  { id: 'monitor', label: '桌面/屏幕', Icon: Monitor },
  { id: 'layers', label: '窗口切换', Icon: Layers },
  { id: 'layout', label: '网格面板', Icon: LayoutGrid },
  { id: 'maximize', label: '全屏', Icon: Maximize2 },
  { id: 'message', label: '对话/弹幕', Icon: MessageSquare },
  { id: 'heart', label: '喜欢/点赞', Icon: Heart },
  { id: 'chevron_up', label: '上一条', Icon: ChevronUp },
  { id: 'chevron_down', label: '下一条', Icon: ChevronDown },
  { id: 'volume_x', label: '静音', Icon: VolumeX },
  { id: 'film', label: '影音', Icon: Film },
  { id: 'mic', label: '语音', Icon: Mic },
  { id: 'touch', label: '触控', Icon: Pointer },
  { id: 'lock', label: '锁屏', Icon: Lock },
];

const ICON_MAP: Record<string, LucideIcon> = Object.fromEntries(
  BUTTON_ICON_OPTIONS.map((opt) => [opt.id, opt.Icon]),
);

ICON_MAP.stop = Square;
ICON_MAP.code = Terminal;

export function getSemanticButtonIcon(name?: string): LucideIcon {
  const key = (name || 'zap').trim().toLowerCase();
  return ICON_MAP[key] || Zap;
}

export function SemanticButtonIcon({
  name,
  className = 'h-3.5 w-3.5',
}: {
  name?: string;
  className?: string;
}) {
  const Icon = getSemanticButtonIcon(name);
  return <Icon className={className} />;
}
