import type { AppIconName } from '@yuki/core';
import {
  ArrowUp,
  Bell,
  Brain,
  Camera,
  Check,
  ChevronDown,
  ChevronLeft,
  ChevronRight,
  ChevronUp,
  Clock,
  Code2,
  Coffee,
  Compass,
  Contrast,
  Copy,
  CreditCard,
  Ellipsis,
  Eye,
  EyeOff,
  FileText,
  Film,
  Flame,
  Gamepad2,
  Globe,
  Hand,
  Image as ImageIcon,
  KeyRound,
  Keyboard,
  Link2,
  Lock,
  LogOut,
  Mail,
  Maximize2,
  MessageCircle,
  Minimize2,
  Moon,
  MousePointer2,
  PanelLeft,
  Paperclip,
  PauseCircle,
  Pencil,
  Pin,
  Plus,
  Puzzle,
  Reply,
  RotateCcw,
  RotateCw,
  Search,
  Share2,
  Smartphone,
  Sparkles,
  Square,
  Sun,
  Trash2,
  TrendingUp,
  User,
  X,
} from 'lucide-react';
import type { CSSProperties } from 'react';

interface AppIconProps {
  name: AppIconName;
  size?: number;
  color?: string;
  className?: string;
  style?: CSSProperties;
}

export function AppIcon({ name, size = 20, color, className, style }: AppIconProps) {
  const filled =
    name === 'chat-filled' ||
    name === 'compass-filled' ||
    name === 'person-filled' ||
    name === 'clock-filled' ||
    name === 'pin-filled' ||
    name === 'stop';

  const iconStyle: CSSProperties = {
    color,
    ...(name === 'pin' || name === 'pin-filled' ? { transform: 'rotate(45deg)' } : {}),
    ...style,
  };

  const props = {
    size,
    strokeWidth: filled ? 2.1 : 1.9,
    className,
    style: iconStyle,
    'aria-hidden': true as const,
  };

  switch (name) {
    case 'chat':
      return <MessageCircle {...props} />;
    case 'chat-filled':
      return <MessageCircle {...props} fill="currentColor" />;
    case 'compass':
      return <Compass {...props} />;
    case 'compass-filled':
      return <Compass {...props} fill="currentColor" />;
    case 'person':
      return <User {...props} />;
    case 'person-filled':
      return <User {...props} fill="currentColor" />;
    case 'plus':
      return <Plus {...props} />;
    case 'search':
      return <Search {...props} />;
    case 'back':
      return <ChevronLeft {...props} />;
    case 'chevron-right':
      return <ChevronRight {...props} />;
    case 'chevron-down':
      return <ChevronDown {...props} />;
    case 'chevron-up':
      return <ChevronUp {...props} />;
    case 'send':
      return <ArrowUp {...props} strokeWidth={2.4} />;
    case 'attach':
      return <Paperclip {...props} />;
    case 'image':
      return <ImageIcon {...props} />;
    case 'camera':
      return <Camera {...props} />;
    case 'document':
      return <FileText {...props} />;
    case 'pin':
      return <Pin {...props} />;
    case 'pin-filled':
      return <Pin {...props} fill="currentColor" />;
    case 'clock':
      return <Clock {...props} />;
    case 'clock-filled':
      return (
        <svg
          width={size}
          height={size}
          viewBox="0 0 24 24"
          fill="none"
          className={className}
          style={iconStyle}
          aria-hidden="true"
        >
          <path
            fillRule="evenodd"
            clipRule="evenodd"
            fill="currentColor"
            d="M12 2C6.477 2 2 6.477 2 12s4.477 10 10 10 10-4.477 10-10S17.523 2 12 2Zm1 5a1 1 0 1 0-2 0v5a1 1 0 0 0 .553.894l3.5 1.75a1 1 0 1 0 .894-1.788L13 11.382V7Z"
          />
        </svg>
      );
    case 'sparkles':
      return <Sparkles {...props} />;
    case 'globe':
    case 'planet':
    case 'browser':
      return <Globe {...props} />;
    case 'extension':
      return <Puzzle {...props} />;
    case 'bell':
      return <Bell {...props} />;
    case 'sun':
      return <Sun {...props} />;
    case 'moon':
      return <Moon {...props} />;
    case 'contrast':
      return <Contrast {...props} />;
    case 'trash':
      return <Trash2 {...props} />;
    case 'edit':
      return <Pencil {...props} />;
    case 'check':
      return <Check {...props} strokeWidth={2.3} />;
    case 'close':
      return <X {...props} />;
    case 'stop':
      return <Square {...props} fill="currentColor" size={Math.max(12, size - 4)} />;
    case 'refresh':
      return <RotateCw {...props} />;
    case 'logout':
      return <LogOut {...props} />;
    case 'lock':
      return <Lock {...props} />;
    case 'mail':
      return <Mail {...props} />;
    case 'key':
      return <KeyRound {...props} />;
    case 'brain':
      return <Brain {...props} />;
    case 'more':
      return <Ellipsis {...props} />;
    case 'link':
      return <Link2 {...props} />;
    case 'reply':
      return <Reply {...props} />;
    case 'copy':
      return <Copy {...props} />;
    case 'code':
      return <Code2 {...props} />;
    case 'phone':
      return <Smartphone {...props} />;
    case 'trending':
      return <TrendingUp {...props} />;
    case 'flame':
      return <Flame {...props} />;
    case 'game':
      return <Gamepad2 {...props} />;
    case 'film':
      return <Film {...props} />;
    case 'cafe':
      return <Coffee {...props} />;
    case 'wallet':
      return <CreditCard {...props} />;
    case 'eye':
      return <Eye {...props} />;
    case 'eye-off':
      return <EyeOff {...props} />;
    case 'share':
      return <Share2 {...props} />;
    case 'keyboard':
      return <Keyboard {...props} />;
    case 'expand':
      return <Maximize2 {...props} />;
    case 'contract':
      return <Minimize2 {...props} />;
    case 'pause':
      return <PauseCircle {...props} />;
    case 'hand':
      return <Hand {...props} />;
    case 'cursor':
      return <MousePointer2 {...props} />;
    case 'rotate':
      return <RotateCcw {...props} />;
    case 'sidebar':
      return <PanelLeft {...props} />;
  }
}
