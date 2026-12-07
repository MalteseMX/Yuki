import { useEffect, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import {
  Bell,
  CalendarClock,
  FileText,
  FolderOpen,
  MessageSquare,
  Moon,
  SquarePen,
  Sun,
} from 'lucide-react';
import { Badge } from '@/components/ui/badge';
import {
  CommandDialog,
  CommandEmpty,
  CommandGroup,
  CommandInput,
  CommandItem,
  CommandList,
} from '@/components/ui/command';
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog';
import { Switch } from '@/components/ui/switch';
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { api } from '@/lib/api';
import { useAuthStore } from '@/store/authStore';
import { useThemeStore } from '@/store/themeStore';
import { useWorkbenchStore } from '@/store/workbenchStore';

export function CommandSearchDialog() {
  const user = useAuthStore((s) => s.user);
  const { theme, toggleTheme } = useThemeStore();
  const {
    searchOpen,
    setSearchOpen,
    startNewChat,
    selectConversation,
    openWorkspaceFile,
    toggleWorkspace,
    openAuthDialog,
  } = useWorkbenchStore();

  const [query, setQuery] = useState('');
  const trimmed = query.trim();

  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === 'k') {
        e.preventDefault();
        setSearchOpen(!useWorkbenchStore.getState().searchOpen);
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [setSearchOpen]);

  const convsQuery = useQuery({
    queryKey: ['search', 'conversations', trimmed],
    queryFn: () => api.listConversations({ q: trimmed || undefined, limit: 10 }),
    enabled: Boolean(user && searchOpen),
  });

  const filesQuery = useQuery({
    queryKey: ['search', 'workspace', trimmed],
    queryFn: () => api.workspaceSearch(trimmed, 12),
    enabled: Boolean(user && searchOpen && trimmed.length > 0),
  });

  return (
    <CommandDialog open={searchOpen} onOpenChange={setSearchOpen}>
      <CommandInput
        value={query}
        onValueChange={setQuery}
        placeholder="搜索聊天、工作区文件或输入命令..."
      />
      <CommandList>
        <CommandEmpty>没有找到匹配结果</CommandEmpty>

        <CommandGroup heading="快捷操作">
          <CommandItem
            onSelect={() => {
              startNewChat();
              setSearchOpen(false);
            }}
          >
            <SquarePen className="h-3.5 w-3.5 text-primary" />
            <span>新建聊天</span>
          </CommandItem>
          <CommandItem
            onSelect={() => {
              if (!user) openAuthDialog('login');
              else toggleWorkspace();
              setSearchOpen(false);
            }}
          >
            <FolderOpen className="h-3.5 w-3.5 text-primary" />
            <span>切换工作区文件面板</span>
          </CommandItem>
          <CommandItem
            onSelect={() => {
              toggleTheme();
              setSearchOpen(false);
            }}
          >
            {theme === 'light' ? <Moon className="h-3.5 w-3.5" /> : <Sun className="h-3.5 w-3.5" />}
            <span>{theme === 'light' ? '切换深色模式' : '切换浅色模式'}</span>
          </CommandItem>
        </CommandGroup>

        {(convsQuery.data ?? []).length > 0 && (
          <CommandGroup heading="历史聊天">
            {(convsQuery.data ?? []).map((conv) => (
              <CommandItem
                key={conv.id}
                value={`conv:${conv.title}`}
                onSelect={() => {
                  selectConversation(conv.id);
                  setSearchOpen(false);
                }}
              >
                <MessageSquare className="h-3.5 w-3.5 text-muted-foreground" />
                <span className="truncate">{conv.title}</span>
              </CommandItem>
            ))}
          </CommandGroup>
        )}

        {(filesQuery.data ?? []).length > 0 && (
          <CommandGroup heading="工作区文件">
            {(filesQuery.data ?? []).map((hit) => (
              <CommandItem
                key={`${hit.node.path}:${hit.lineNumber}`}
                value={`file:${hit.node.path}`}
                onSelect={() => {
                  openWorkspaceFile(hit.node.path);
                  setSearchOpen(false);
                }}
              >
                <FileText className="h-3.5 w-3.5 text-primary" />
                <span className="truncate font-mono">{hit.node.path}</span>
              </CommandItem>
            ))}
          </CommandGroup>
        )}
      </CommandList>
    </CommandDialog>
  );
}

export function SchedulesDialog() {
  const open = useWorkbenchStore((s) => s.schedulesOpen);
  const setOpen = useWorkbenchStore((s) => s.setSchedulesOpen);
  const [items, setItems] = useState([
    { id: '1', day: '明天', title: 'Morning briefing', time: '09:00', desc: '梳理今日重点事项并更新工作区', enabled: true },
    { id: '2', day: '周五', title: 'Weekly reflection', time: '16:00', desc: '复盘本周进度并生成下周计划', enabled: true },
  ]);

  return (
    <Dialog open={open} onOpenChange={setOpen}>
      <DialogContent className="max-w-md">
        <DialogHeader>
          <DialogTitle className="flex items-center gap-2">
            <CalendarClock className="h-4 w-4 text-primary" />
            日程与定时任务
          </DialogTitle>
          <DialogDescription>
            到点自动唤醒 Agent 执行并推送至 Telegram / Discord（Phase 5 接入 Temporal Schedules）
          </DialogDescription>
        </DialogHeader>

        <div className="space-y-2.5 pt-1">
          {items.map((item) => (
            <div
              key={item.id}
              className="flex items-center justify-between gap-3 rounded-xl border border-border bg-muted/40 px-3.5 py-3"
            >
              <div className="min-w-0">
                <div className="flex items-center gap-2 text-xs font-medium text-foreground">
                  <Badge variant="secondary" className="text-[10px]">
                    {item.day}
                  </Badge>
                  <span className="truncate">{item.title}</span>
                  <span className="font-mono text-[11px] text-muted-foreground">{item.time}</span>
                </div>
                <p className="mt-1 truncate text-[11.5px] text-muted-foreground">{item.desc}</p>
              </div>
              <Switch
                checked={item.enabled}
                onCheckedChange={(checked) =>
                  setItems((prev) => prev.map((x) => (x.id === item.id ? { ...x, enabled: checked } : x)))
                }
              />
            </div>
          ))}
        </div>
      </DialogContent>
    </Dialog>
  );
}

export function SettingsDialog() {
  const open = useWorkbenchStore((s) => s.settingsOpen);
  const setOpen = useWorkbenchStore((s) => s.setSettingsOpen);
  const user = useAuthStore((s) => s.user);
  const credits = useAuthStore((s) => s.credits);
  const { theme, setTheme } = useThemeStore();

  return (
    <Dialog open={open} onOpenChange={setOpen}>
      <DialogContent className="max-w-lg">
        <DialogHeader>
          <DialogTitle>设置</DialogTitle>
          <DialogDescription>外观主题、账号余额与外部通知渠道配置</DialogDescription>
        </DialogHeader>

        <Tabs defaultValue="general" className="mt-1">
          <TabsList className="grid w-full grid-cols-3">
            <TabsTrigger value="general">通用</TabsTrigger>
            <TabsTrigger value="account">账号与余额</TabsTrigger>
            <TabsTrigger value="channels">Bot 推送</TabsTrigger>
          </TabsList>

          <TabsContent value="general" className="mt-4 space-y-4">
            <div className="flex items-center justify-between rounded-xl border border-border p-3.5">
              <div>
                <div className="text-xs font-medium text-foreground">深色模式</div>
                <div className="mt-0.5 text-[11px] text-muted-foreground">
                  在清爽亮色与低对比度深色工作台间切换
                </div>
              </div>
              <Switch
                checked={theme === 'dark'}
                onCheckedChange={(checked) => setTheme(checked ? 'dark' : 'light')}
              />
            </div>
          </TabsContent>

          <TabsContent value="account" className="mt-4">
            {user ? (
              <div className="grid grid-cols-2 gap-4 rounded-xl border border-border p-4 text-xs">
                <div>
                  <div className="text-muted-foreground">昵称</div>
                  <div className="mt-1 font-medium text-foreground">{user.displayName}</div>
                </div>
                <div>
                  <div className="text-muted-foreground">邮箱</div>
                  <div className="mt-1 font-medium text-foreground">{user.email}</div>
                </div>
                <div>
                  <div className="text-muted-foreground">时区</div>
                  <div className="mt-1 font-mono text-foreground">{user.timezone}</div>
                </div>
                <div>
                  <div className="text-muted-foreground">可用余额</div>
                  <div className="mt-1 font-mono font-semibold text-primary">
                    ${credits ? (credits.availableMicros / 1_000_000).toFixed(4) : '0.0000'}
                  </div>
                </div>
              </div>
            ) : (
              <div className="rounded-xl border border-border p-6 text-center text-xs text-muted-foreground">
                当前未登录，请点击右上角「登录」以查看账号与额度。
              </div>
            )}
          </TabsContent>

          <TabsContent value="channels" className="mt-4">
            <div className="rounded-xl border border-border p-4 text-xs leading-relaxed text-muted-foreground">
              <div className="mb-1.5 flex items-center gap-1.5 font-medium text-foreground">
                <Bell className="h-3.5 w-3.5 text-primary" />
                Telegram / Discord 外部推送
              </div>
              绑定个人 Bot 后，Yuki 可通过 <code className="font-mono text-primary">send_message</code> 工具将日程简报与工作区产物推送到你的聊天软件（Phase 5 开放后端接入）。
            </div>
          </TabsContent>
        </Tabs>
      </DialogContent>
    </Dialog>
  );
}
