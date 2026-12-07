import { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  CalendarClock,
  ChevronDown,
  ChevronRight,
  Coins,
  Folder as FolderIcon,
  FolderOpen,
  LogOut,
  Moon,
  MoreHorizontal,
  PanelLeftClose,
  Plus,
  Search,
  Settings,
  SquarePen,
  Sun,
  Trash2,
} from 'lucide-react';
import yukiLogo from '@/assets/logo.svg';
import { Button } from '@/components/ui/button';
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuLabel,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu';
import { Input } from '@/components/ui/input';
import { api } from '@/lib/api';
import type { Conversation } from '@/lib/types';
import { cn } from '@/lib/utils';
import { useAuthStore } from '@/store/authStore';
import { useThemeStore } from '@/store/themeStore';
import { useWorkbenchStore } from '@/store/workbenchStore';

export function ChatGptSidebar() {
  const queryClient = useQueryClient();
  const user = useAuthStore((s) => s.user);
  const credits = useAuthStore((s) => s.credits);
  const refreshCredits = useAuthStore((s) => s.refreshCredits);
  const logout = useAuthStore((s) => s.logout);

  const { theme, toggleTheme } = useThemeStore();

  const {
    sidebarOpen,
    activeConversationId,
    workspaceOpen,
    runningConversations,
    setSidebarOpen,
    startNewChat,
    selectConversation,
    toggleWorkspace,
    setSearchOpen,
    setSchedulesOpen,
    setSettingsOpen,
    openAuthDialog,
  } = useWorkbenchStore();

  const [expandedFolders, setExpandedFolders] = useState<Record<string, boolean>>({});
  const [creatingFolder, setCreatingFolder] = useState(false);
  const [folderDraft, setFolderDraft] = useState('');

  const foldersQuery = useQuery({
    queryKey: ['folders'],
    queryFn: () => api.listFolders(),
    enabled: Boolean(user),
  });

  const conversationsQuery = useQuery({
    queryKey: ['conversations'],
    queryFn: () => api.listConversations({ archived: false, limit: 100 }),
    enabled: Boolean(user),
  });

  const createFolderMut = useMutation({
    mutationFn: (name: string) => api.createFolder(name),
    onSuccess: () => {
      setFolderDraft('');
      setCreatingFolder(false);
      void queryClient.invalidateQueries({ queryKey: ['folders'] });
    },
  });

  const deleteFolderMut = useMutation({
    mutationFn: (id: string) => api.deleteFolder(id),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: ['folders'] });
      void queryClient.invalidateQueries({ queryKey: ['conversations'] });
    },
  });

  const deleteConvMut = useMutation({
    mutationFn: (id: string) => api.deleteConversation(id),
    onSuccess: (_, id) => {
      if (activeConversationId === id) startNewChat();
      void queryClient.invalidateQueries({ queryKey: ['conversations'] });
    },
  });

  if (!sidebarOpen) {
    return null;
  }

  const folders = foldersQuery.data ?? [];
  const conversations = conversationsQuery.data ?? [];
  const unfiled = conversations.filter((c) => !c.folderId);
  const availableUsd = credits ? (credits.availableMicros / 1_000_000).toFixed(4) : '0.0000';

  const renderConvItem = (conv: Conversation, indented = false) => {
    const selected = conv.id === activeConversationId;
    const isRunning = Boolean(runningConversations[conv.id]);
    return (
      <div
        key={conv.id}
        onClick={() => selectConversation(conv.id)}
        className={cn(
          'group flex cursor-pointer items-center gap-2 rounded-lg py-2 pr-1.5 text-[13.5px] transition-colors',
          indented ? 'pl-7' : 'pl-2.5',
          selected
            ? 'bg-sidebar-accent font-medium text-foreground'
            : 'text-sidebar-foreground/85 hover:bg-sidebar-accent/70 hover:text-foreground',
        )}
      >
        <span className="min-w-0 flex-1 truncate">{conv.title}</span>
        {isRunning && <span className="h-1.5 w-1.5 shrink-0 animate-pulse rounded-full bg-primary" />}
        <DropdownMenu>
          <DropdownMenuTrigger asChild>
            <button
              type="button"
              onClick={(e) => e.stopPropagation()}
              className="flex h-6 w-6 items-center justify-center rounded-md text-muted-foreground opacity-0 transition hover:bg-background/80 hover:text-foreground group-hover:opacity-100 data-[state=open]:opacity-100"
            >
              <MoreHorizontal className="h-3.5 w-3.5" />
            </button>
          </DropdownMenuTrigger>
          <DropdownMenuContent align="end" className="w-36">
            <DropdownMenuItem
              onClick={(e) => {
                e.stopPropagation();
                deleteConvMut.mutate(conv.id);
              }}
              className="text-destructive focus:text-destructive"
            >
              <Trash2 className="h-3.5 w-3.5" />
              删除会话
            </DropdownMenuItem>
          </DropdownMenuContent>
        </DropdownMenu>
      </div>
    );
  };

  return (
    <aside className="flex h-full w-[260px] shrink-0 flex-col border-r border-sidebar-border bg-sidebar text-sidebar-foreground">
      {/* Top Brand Header (matches ChatGPT clean left header) */}
      <div className="flex h-14 shrink-0 items-center justify-between px-3">
        <button
          type="button"
          onClick={startNewChat}
          className="flex items-center gap-2 rounded-lg px-1.5 py-1 text-[16px] font-semibold tracking-tight text-foreground transition hover:bg-sidebar-accent"
        >
          <img src={yukiLogo} alt="Yuki" className="h-6 w-6 rounded-md" />
          <span>Yuki</span>
        </button>

        <Button
          variant="ghost"
          size="icon"
          title="收起侧边栏"
          onClick={() => setSidebarOpen(false)}
          className="text-muted-foreground hover:bg-sidebar-accent hover:text-foreground"
        >
          <PanelLeftClose className="h-[18px] w-[18px]" />
        </Button>
      </div>

      {/* Primary Action List */}
      <nav className="shrink-0 space-y-0.5 px-2 pb-2">
        <SidebarNavButton icon={SquarePen} label="新聊天" onClick={startNewChat} />
        <SidebarNavButton
          icon={FolderOpen}
          label="工作区文件"
          active={workspaceOpen}
          onClick={() => {
            if (!user) {
              openAuthDialog('login');
              return;
            }
            toggleWorkspace();
          }}
        />
        <SidebarNavButton
          icon={CalendarClock}
          label="日程"
          onClick={() => setSchedulesOpen(true)}
        />
        <SidebarNavButton
          icon={Search}
          label="搜索聊天"
          shortcut="⌘K"
          onClick={() => setSearchOpen(true)}
        />
        <SidebarNavButton
          icon={Settings}
          label="设置"
          onClick={() => setSettingsOpen(true)}
        />
      </nav>

      {/* Scrollable Folders & Conversation History (when signed in) */}
      <div className="min-h-0 flex-1 overflow-y-auto px-2 py-2">
        {user && (
          <div className="space-y-4">
            {/* Folders */}
            <div>
              <div className="flex items-center justify-between px-2.5 pb-1">
                <span className="text-[11px] font-medium text-muted-foreground">文件夹</span>
                <button
                  type="button"
                  title="新建文件夹"
                  onClick={() => setCreatingFolder((v) => !v)}
                  className="rounded p-0.5 text-muted-foreground transition hover:bg-sidebar-accent hover:text-foreground"
                >
                  <Plus className="h-3.5 w-3.5" />
                </button>
              </div>

              {creatingFolder && (
                <form
                  onSubmit={(e) => {
                    e.preventDefault();
                    if (folderDraft.trim()) createFolderMut.mutate(folderDraft.trim());
                  }}
                  className="mb-1.5 px-1.5"
                >
                  <Input
                    autoFocus
                    value={folderDraft}
                    onChange={(e) => setFolderDraft(e.target.value)}
                    onBlur={() => {
                      if (!folderDraft.trim()) setCreatingFolder(false);
                    }}
                    placeholder="文件夹名称，回车创建"
                    className="h-8 text-xs"
                  />
                </form>
              )}

              {folders.map((folder) => {
                const kids = conversations.filter((c) => c.folderId === folder.id);
                const open = Boolean(expandedFolders[folder.id]);
                return (
                  <div key={folder.id}>
                    <div
                      onClick={() => setExpandedFolders((m) => ({ ...m, [folder.id]: !m[folder.id] }))}
                      className="group flex cursor-pointer items-center gap-2 rounded-lg px-2.5 py-1.5 text-[13px] text-sidebar-foreground/85 transition hover:bg-sidebar-accent"
                    >
                      {open ? (
                        <ChevronDown className="h-3.5 w-3.5 shrink-0 text-muted-foreground" />
                      ) : (
                        <ChevronRight className="h-3.5 w-3.5 shrink-0 text-muted-foreground" />
                      )}
                      <FolderIcon className="h-3.5 w-3.5 shrink-0 text-muted-foreground" />
                      <span className="min-w-0 flex-1 truncate">{folder.name}</span>
                      <button
                        type="button"
                        title="删除文件夹"
                        onClick={(e) => {
                          e.stopPropagation();
                          deleteFolderMut.mutate(folder.id);
                        }}
                        className="rounded p-0.5 text-muted-foreground opacity-0 hover:text-destructive group-hover:opacity-100"
                      >
                        <Trash2 className="h-3 w-3" />
                      </button>
                    </div>
                    {open && kids.map((c) => renderConvItem(c, true))}
                  </div>
                );
              })}
            </div>

            {/* Recent Conversations */}
            {unfiled.length > 0 && (
              <div>
                <div className="px-2.5 pb-1 text-[11px] font-medium text-muted-foreground">最近聊天</div>
                <div className="space-y-0.5">{unfiled.map((c) => renderConvItem(c))}</div>
              </div>
            )}
          </div>
        )}
      </div>

      {/* Bottom Footer: ChatGPT-style Guest Prompt or Signed-in Account Menu */}
      <div className="shrink-0 border-t border-sidebar-border p-3">
        {!user ? (
          <div className="space-y-2.5">
            <div>
              <div className="text-[13px] font-semibold text-foreground">获取为你量身定制的回复</div>
              <p className="mt-1 text-[11.5px] leading-relaxed text-muted-foreground">
                登录即可保存历史对话、启用长期记忆，并读写你的持久化工作区文件。
              </p>
            </div>
            <Button
              variant="secondary"
              className="w-full rounded-full font-medium"
              onClick={() => openAuthDialog('login')}
            >
              登录
            </Button>
          </div>
        ) : (
          <DropdownMenu onOpenChange={(open) => open && void refreshCredits()}>
            <DropdownMenuTrigger asChild>
              <button
                type="button"
                className="flex w-full items-center gap-2.5 rounded-xl px-2 py-1.5 text-left transition hover:bg-sidebar-accent"
              >
                <div className="flex h-8 w-8 shrink-0 items-center justify-center rounded-full bg-primary/15 text-xs font-semibold text-primary">
                  {(user.displayName || user.email).slice(0, 1).toUpperCase()}
                </div>
                <div className="min-w-0 flex-1">
                  <div className="truncate text-xs font-medium text-foreground">{user.displayName}</div>
                  <div className="truncate font-mono text-[11px] text-muted-foreground">
                    余额 ${availableUsd}
                  </div>
                </div>
                <MoreHorizontal className="h-4 w-4 text-muted-foreground" />
              </button>
            </DropdownMenuTrigger>
            <DropdownMenuContent side="top" align="start" className="w-56">
              <DropdownMenuLabel className="font-normal">
                <div className="truncate text-xs font-medium text-foreground">{user.displayName}</div>
                <div className="truncate text-[11px] text-muted-foreground">{user.email}</div>
              </DropdownMenuLabel>
              <DropdownMenuSeparator />
              <DropdownMenuItem onClick={() => setSettingsOpen(true)}>
                <Coins className="h-3.5 w-3.5 text-primary" />
                <span className="flex-1">可用余额</span>
                <span className="font-mono text-primary">${availableUsd}</span>
              </DropdownMenuItem>
              <DropdownMenuItem onClick={toggleTheme}>
                {theme === 'light' ? (
                  <Moon className="h-3.5 w-3.5 text-muted-foreground" />
                ) : (
                  <Sun className="h-3.5 w-3.5 text-muted-foreground" />
                )}
                <span>{theme === 'light' ? '切换深色模式' : '切换浅色模式'}</span>
              </DropdownMenuItem>
              <DropdownMenuItem onClick={() => setSettingsOpen(true)}>
                <Settings className="h-3.5 w-3.5 text-muted-foreground" />
                <span>工作台设置</span>
              </DropdownMenuItem>
              <DropdownMenuSeparator />
              <DropdownMenuItem
                onClick={() => void logout()}
                className="text-destructive focus:text-destructive"
              >
                <LogOut className="h-3.5 w-3.5" />
                <span>退出登录</span>
              </DropdownMenuItem>
            </DropdownMenuContent>
          </DropdownMenu>
        )}
      </div>
    </aside>
  );
}

function SidebarNavButton({
  icon: Icon,
  label,
  shortcut,
  active,
  onClick,
}: {
  icon: typeof SquarePen;
  label: string;
  shortcut?: string;
  active?: boolean;
  onClick: () => void;
}) {
  return (
    <button
      type="button"
      onClick={onClick}
      className={cn(
        'flex w-full items-center gap-3 rounded-lg px-2.5 py-2 text-[13.5px] transition-colors',
        active
          ? 'bg-primary/10 font-medium text-primary'
          : 'text-sidebar-foreground hover:bg-sidebar-accent',
      )}
    >
      <Icon className="h-[17px] w-[17px] shrink-0" />
      <span className="flex-1 text-left">{label}</span>
      {shortcut && <kbd className="text-[11px] text-muted-foreground">{shortcut}</kbd>}
    </button>
  );
}
