import {
  CalendarClock,
  Globe,
  MessageSquare,
  Moon,
  Plus,
  Puzzle,
  Search,
  Settings,
  ShieldCheck,
  Sun,
  Wallet,
} from 'lucide-react';
import { useEffect, useMemo, useRef, useState } from 'react';
import { useNavigate } from 'react-router';
import { AvatarBadge } from '@/components/ui/avatar-badge.tsx';
import { Dialog, DialogContent, DialogTitle } from '@/components/ui/dialog.tsx';
import { cn } from '@/lib/cn.ts';
import { useChatAssistants } from '@/stores/chat-context.tsx';
import { useAppTranslation } from '@/stores/i18n-context.tsx';
import { useAppTheme } from '@/stores/theme-context.tsx';

interface CommandItem {
  id: string;
  group: string;
  label: string;
  subtitle?: string;
  keywords: string;
  icon: React.ReactNode;
  onSelect: () => void;
}

interface CommandPaletteProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
}

export function CommandPalette({ open, onOpenChange }: CommandPaletteProps) {
  const { t } = useAppTranslation();
  const { mode, setPreference } = useAppTheme();
  const { assistants } = useChatAssistants();
  const navigate = useNavigate();

  const [query, setQuery] = useState('');
  const [selectedIndex, setSelectedIndex] = useState(0);
  const inputRef = useRef<HTMLInputElement>(null);

  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === 'k') {
        e.preventDefault();
        onOpenChange(!open);
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [open, onOpenChange]);

  const handleDialogOpenChange = (nextOpen: boolean) => {
    if (nextOpen) {
      setQuery('');
      setSelectedIndex(0);
    }
    onOpenChange(nextOpen);
  };

  useEffect(() => {
    if (open) {
      requestAnimationFrame(() => inputRef.current?.focus());
    }
  }, [open]);

  const items = useMemo<CommandItem[]>(() => {
    const go = (path: string) => {
      onOpenChange(false);
      navigate(path);
    };

    const assistantItems: CommandItem[] = assistants
      .filter((a) => !a.archived)
      .map((a) => ({
        id: `chat-${a.id}`,
        group: t('tabs.messages'),
        label: a.name,
        subtitle: a.bio || undefined,
        keywords: `${a.name} ${a.bio} chat assistant`,
        icon: <AvatarBadge name={a.name} seed={a.id} assetId={a.avatarAssetId} size={22} />,
        onSelect: () => go(`/chat/${a.id}`),
      }));

    const navItems: CommandItem[] = [
      {
        id: 'new-assistant',
        group: t('profile.features'),
        label: t('assistant.new'),
        keywords: 'new create assistant 新建 助手',
        icon: <Plus className="size-4 text-(--accent-text)" strokeWidth={1.75} />,
        onSelect: () => go('/assistant/new'),
      },
      {
        id: 'nav-schedules',
        group: t('profile.features'),
        label: t('tabs.schedules'),
        keywords: 'schedules reminders cron 日程 定时',
        icon: <CalendarClock className="size-4 text-muted-foreground" strokeWidth={1.75} />,
        onSelect: () => go('/schedules'),
      },
      {
        id: 'nav-credits',
        group: t('profile.features'),
        label: t('credits.title'),
        keywords: 'credits billing usage wallet 额度 账单 用量',
        icon: <Wallet className="size-4 text-muted-foreground" strokeWidth={1.75} />,
        onSelect: () => go('/credits'),
      },
      {
        id: 'nav-mcp',
        group: t('profile.features'),
        label: t('profile.customMcp'),
        keywords: 'mcp tools extensions 扩展 工具',
        icon: <Puzzle className="size-4 text-muted-foreground" strokeWidth={1.75} />,
        onSelect: () => go('/mcp'),
      },
      {
        id: 'nav-settings',
        group: t('profile.features'),
        label: t('tabs.profile'),
        keywords: 'settings profile preferences 设置 个人',
        icon: <Settings className="size-4 text-muted-foreground" strokeWidth={1.75} />,
        onSelect: () => go('/profile'),
      },
      {
        id: 'nav-security',
        group: t('profile.features'),
        label: t('security.title'),
        keywords: 'security password sessions 安全 密码 设备',
        icon: <ShieldCheck className="size-4 text-muted-foreground" strokeWidth={1.75} />,
        onSelect: () => go('/security'),
      },
      {
        id: 'nav-server',
        group: t('profile.features'),
        label: t('auth.serverAddress'),
        keywords: 'server api url host 服务器 地址',
        icon: <Globe className="size-4 text-muted-foreground" strokeWidth={1.75} />,
        onSelect: () => go('/server'),
      },
      {
        id: 'toggle-theme',
        group: t('profile.features'),
        label: mode === 'dark' ? t('profile.light') : t('profile.dark'),
        keywords: 'theme dark light appearance 深色 浅色 主题',
        icon:
          mode === 'dark' ? (
            <Sun className="size-4 text-muted-foreground" strokeWidth={1.75} />
          ) : (
            <Moon className="size-4 text-muted-foreground" strokeWidth={1.75} />
          ),
        onSelect: () => {
          setPreference(mode === 'dark' ? 'light' : 'dark');
          onOpenChange(false);
        },
      },
    ];

    return [...assistantItems, ...navItems];
  }, [assistants, mode, navigate, onOpenChange, setPreference, t]);

  const filtered = useMemo(() => {
    const q = query.trim().toLowerCase();
    if (!q) return items;
    return items.filter(
      (item) =>
        item.label.toLowerCase().includes(q) ||
        item.subtitle?.toLowerCase().includes(q) ||
        item.keywords.toLowerCase().includes(q),
    );
  }, [items, query]);

  const safeIndex = Math.min(selectedIndex, Math.max(0, filtered.length - 1));

  const handleKeyDown = (e: React.KeyboardEvent<HTMLInputElement>) => {
    if (e.key === 'ArrowDown') {
      e.preventDefault();
      setSelectedIndex((prev) => (filtered.length ? (prev + 1) % filtered.length : 0));
    } else if (e.key === 'ArrowUp') {
      e.preventDefault();
      setSelectedIndex((prev) =>
        filtered.length ? (prev - 1 + filtered.length) % filtered.length : 0,
      );
    } else if (e.key === 'Enter' && filtered[safeIndex]) {
      e.preventDefault();
      filtered[safeIndex].onSelect();
    }
  };

  return (
    <Dialog open={open} onOpenChange={handleDialogOpenChange}>
      <DialogContent
        showCloseButton={false}
        className="apple-glass top-[18%] translate-y-0 overflow-hidden p-0 sm:max-w-[520px]"
      >
        <DialogTitle className="sr-only">{t('chats.search')}</DialogTitle>
        <div className="flex items-center gap-2.5 border-b border-(--separator) px-4 py-3">
          <Search className="size-4 shrink-0 text-muted-foreground" strokeWidth={1.75} />
          <input
            ref={inputRef}
            type="text"
            value={query}
            onChange={(e) => {
              setQuery(e.target.value);
              setSelectedIndex(0);
            }}
            onKeyDown={handleKeyDown}
            placeholder={t('chats.search')}
            className="w-full border-0 bg-transparent text-[14px] text-foreground outline-none placeholder:text-(--placeholder)"
          />
          <kbd className="rounded-md bg-(--fill-2) px-1.5 py-0.5 font-mono text-[10.5px] text-muted-foreground">
            ESC
          </kbd>
        </div>

        <div className="max-h-[340px] overflow-y-auto p-2">
          {filtered.length === 0 ? (
            <div className="flex flex-col items-center gap-2 py-10 text-center text-[13px] text-muted-foreground">
              <MessageSquare className="size-5 opacity-60" strokeWidth={1.75} />
              <span>{t('chats.noMatches')}</span>
            </div>
          ) : (
            <div className="space-y-0.5">
              {filtered.map((item, idx) => {
                const active = idx === safeIndex;
                return (
                  <button
                    key={item.id}
                    type="button"
                    onMouseEnter={() => setSelectedIndex(idx)}
                    onClick={item.onSelect}
                    className={cn(
                      'flex w-full items-center gap-2.5 rounded-[10px] border-0 px-3 py-2 text-left text-[13.5px] transition-colors',
                      active
                        ? 'bg-primary text-primary-foreground'
                        : 'bg-transparent text-foreground hover:bg-(--fill-2)',
                    )}
                  >
                    <span className="flex size-5 shrink-0 items-center justify-center">
                      {item.icon}
                    </span>
                    <span className="min-w-0 flex-1 truncate font-medium">{item.label}</span>
                    {item.subtitle ? (
                      <span
                        className={cn(
                          'max-w-[180px] truncate text-[12px]',
                          active ? 'text-white/80' : 'text-muted-foreground',
                        )}
                      >
                        {item.subtitle}
                      </span>
                    ) : null}
                  </button>
                );
              })}
            </div>
          )}
        </div>
      </DialogContent>
    </Dialog>
  );
}
