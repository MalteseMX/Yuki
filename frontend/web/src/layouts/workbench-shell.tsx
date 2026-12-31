import {
  ApiError,
  formatAssistantLiveStatus,
  formatMessagePreview,
  formatRelativeTime,
  type Assistant,
  type MessageSearchHit,
} from '@yuki/core';
import {
  CalendarClock,
  Check,
  ChevronDown,
  Globe,
  LogOut,
  Monitor,
  Moon,
  MoreHorizontal,
  PanelLeftClose,
  Pencil,
  Pin,
  PinOff,
  Plus,
  Search,
  Settings,
  Sun,
  Trash2,
  Wallet,
  X,
} from 'lucide-react';
import { useCallback, useEffect, useMemo, useState, type ReactNode } from 'react';
import { useLocation, useNavigate } from 'react-router';
import { toast } from 'sonner';
import { yukiApi } from '@/adapters/api.ts';
import { ConfirmDialog } from '@/components/common/confirm-dialog.tsx';
import { AvatarBadge } from '@/components/ui/avatar-badge.tsx';
import { Button } from '@/components/ui/button.tsx';
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuGroup,
  DropdownMenuItem,
  DropdownMenuLabel,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu.tsx';
import { Sheet, SheetContent, SheetHeader, SheetTitle } from '@/components/ui/sheet.tsx';
import { Skeleton } from '@/components/ui/skeleton.tsx';
import { Tooltip, TooltipContent, TooltipTrigger } from '@/components/ui/tooltip.tsx';
import { CommandPalette } from '@/layouts/command-palette.tsx';
import {
  resolveActiveNav,
  SplitShellContext,
  useIsRegularWidth,
} from '@/layouts/shell-utils.ts';
import { cn } from '@/lib/cn.ts';
import { useAuth } from '@/stores/auth-context.tsx';
import {
  useChatActions,
  useChatAssistants,
  useChatDrafts,
  useChatTimeline,
} from '@/stores/chat-context.tsx';
import { useAppTranslation } from '@/stores/i18n-context.tsx';
import { useAppTheme } from '@/stores/theme-context.tsx';

const SIDEBAR_STORAGE_KEY = 'yuki.web.sidebar.hidden';

function readInitialHidden(): boolean {
  try {
    return window.localStorage.getItem(SIDEBAR_STORAGE_KEY) === '1';
  } catch {
    return false;
  }
}

interface WorkbenchShellProps {
  children: ReactNode;
}

export function WorkbenchShell({ children }: WorkbenchShellProps) {
  const { t, locale } = useAppTranslation();
  const { preference, setPreference } = useAppTheme();
  const { user, logout } = useAuth();
  const isRegular = useIsRegularWidth();
  const location = useLocation();
  const navigate = useNavigate();

  const { assistants, bootstrapping, totalUnread, wsState } = useChatAssistants();
  const { activeRuns } = useChatTimeline();
  const { draftsByAssistant } = useChatDrafts();
  const { searchMessages, upsertAssistantLocal, removeAssistantLocal } = useChatActions();

  const [sidebarHidden, setSidebarHidden] = useState<boolean>(readInitialHidden);
  const [mobileOpen, setMobileOpen] = useState(false);
  const [commandOpen, setCommandOpen] = useState(false);
  const [query, setQuery] = useState('');
  const [messageHits, setMessageHits] = useState<MessageSearchHit[]>([]);
  const [deleteTarget, setDeleteTarget] = useState<Assistant | null>(null);
  const [deleting, setDeleting] = useState(false);
  const [logoutOpen, setLogoutOpen] = useState(false);
  const [loggingOut, setLoggingOut] = useState(false);

  const activeNav = resolveActiveNav(location.pathname);
  const selectedChatId = location.pathname.startsWith('/chat/')
    ? location.pathname.slice('/chat/'.length).split('/')[0]
    : location.pathname.startsWith('/assistant/') && location.pathname !== '/assistant/new'
      ? location.pathname.slice('/assistant/'.length).split('/')[0]
      : null;

  const toggleSidebar = useCallback(() => {
    setSidebarHidden((prev) => {
      const next = !prev;
      try {
        window.localStorage.setItem(SIDEBAR_STORAGE_KEY, next ? '1' : '0');
      } catch {
        // ignore
      }
      return next;
    });
  }, []);

  const openMobileSidebar = useCallback(() => setMobileOpen(true), []);
  const openCommandPalette = useCallback(() => setCommandOpen(true), []);

  useEffect(() => {
    void window.yukiDesktop?.setBadgeCount(totalUnread);
  }, [totalUnread]);

  useEffect(() => {
    const onToggle = () => toggleSidebar();
    window.addEventListener('yuki:toggle-sidebar', onToggle);
    return () => window.removeEventListener('yuki:toggle-sidebar', onToggle);
  }, [toggleSidebar]);

  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      if ((e.metaKey || e.ctrlKey) && e.key === '\\') {
        e.preventDefault();
        toggleSidebar();
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [toggleSidebar]);

  const trimmedQuery = query.trim();
  useEffect(() => {
    if (!trimmedQuery) return;
    let active = true;
    const timer = setTimeout(() => {
      searchMessages(trimmedQuery, undefined, 25)
        .then((hits) => {
          if (active) setMessageHits(hits);
        })
        .catch(() => {
          if (active) setMessageHits([]);
        });
    }, 180);
    return () => {
      active = false;
      clearTimeout(timer);
    };
  }, [trimmedQuery, searchMessages]);

  const displayedHits = trimmedQuery ? messageHits : [];
  const assistantById = useMemo(
    () => new Map(assistants.map((a) => [a.id, a])),
    [assistants],
  );

  const visibleAssistants = useMemo(() => {
    const q = trimmedQuery.toLowerCase();
    return assistants
      .filter((a) => {
        if (a.archived) return false;
        if (!q) return true;
        const draftText = draftsByAssistant[a.id]?.text ?? '';
        return (
          a.name.toLowerCase().includes(q) ||
          a.bio.toLowerCase().includes(q) ||
          draftText.toLowerCase().includes(q) ||
          formatMessagePreview(a.lastMessage, t).toLowerCase().includes(q)
        );
      })
      .sort((a, b) => {
        if (a.pinned !== b.pinned) return a.pinned ? -1 : 1;
        const at = a.lastMessageAt ? Date.parse(a.lastMessageAt) : 0;
        const bt = b.lastMessageAt ? Date.parse(b.lastMessageAt) : 0;
        return bt - at;
      });
  }, [assistants, draftsByAssistant, trimmedQuery, t]);

  const handleTogglePin = async (assistant: Assistant) => {
    const nextPinned = !assistant.pinned;
    upsertAssistantLocal({ ...assistant, pinned: nextPinned });
    try {
      const updated = await yukiApi.updateAssistant(assistant.id, { pinned: nextPinned });
      upsertAssistantLocal(updated);
    } catch {
      upsertAssistantLocal(assistant);
    }
  };

  const handleConfirmDelete = async () => {
    if (!deleteTarget) return;
    setDeleting(true);
    try {
      await yukiApi.deleteAssistant(deleteTarget.id);
      removeAssistantLocal(deleteTarget.id);
      if (selectedChatId === deleteTarget.id) {
        navigate('/chats', { replace: true });
      }
      setDeleteTarget(null);
      toast.success(t('common.done'));
    } catch (err) {
      toast.error(err instanceof ApiError ? err.message : t('common.deleteFailed'));
    } finally {
      setDeleting(false);
    }
  };

  const handleLogout = async () => {
    setLoggingOut(true);
    try {
      await logout();
      navigate('/login', { replace: true });
    } finally {
      setLoggingOut(false);
      setLogoutOpen(false);
    }
  };

  const userTitle = user?.displayName || user?.username || t('profile.defaultUser');

  const navigateAndClose = (path: string) => {
    navigate(path);
    setMobileOpen(false);
  };

  const sidebarContent = (isSheet: boolean) => (
    <div className="flex h-full flex-col bg-(--bg-sidebar) select-none">
      {/* Sidebar Header */}
      <div
        className={cn(
          'yuki-window-drag flex h-13 shrink-0 items-center justify-between gap-2 px-3.5',
          !isSheet && 'yuki-macos-traffic-lights',
        )}
      >
        <button
          type="button"
          onClick={() => navigateAndClose('/chats')}
          className="flex min-w-0 items-center gap-2 border-0 bg-transparent p-0 text-left"
        >
          <img src="/icon.png" alt="Yuki" className="size-6 shrink-0 rounded-[7px] object-cover" />
          <span className="truncate text-[14.5px] font-semibold tracking-[-0.015em] text-foreground">
            Yuki
          </span>
          {wsState === 'reconnecting' ? (
            <span className="rounded-full bg-(--status-warning-bg) px-1.5 py-0.5 text-[10px] font-medium text-(--status-warning-fg)">
              {t('chats.reconnecting')}
            </span>
          ) : null}
        </button>

        <div className="flex items-center gap-0.5">
          <Tooltip>
            <TooltipTrigger
              render={
                <Button
                  type="button"
                  variant="ghost"
                  size="icon-sm"
                  aria-label={t('assistant.new')}
                  onClick={() => navigateAndClose('/assistant/new')}
                  className="text-muted-foreground hover:text-foreground"
                />
              }
            >
              <Plus className="size-4" strokeWidth={1.75} aria-hidden="true" />
            </TooltipTrigger>
            <TooltipContent>{t('assistant.new')}</TooltipContent>
          </Tooltip>

          {!isSheet ? (
            <Tooltip>
              <TooltipTrigger
                render={
                  <Button
                    type="button"
                    variant="ghost"
                    size="icon-sm"
                    aria-label={t('common.toggleSidebar')}
                    onClick={toggleSidebar}
                    className="text-muted-foreground hover:text-foreground"
                  />
                }
              >
                <PanelLeftClose className="size-4" strokeWidth={1.75} aria-hidden="true" />
              </TooltipTrigger>
              <TooltipContent>{t('common.toggleSidebar')} (⌘\)</TooltipContent>
            </Tooltip>
          ) : null}
        </div>
      </div>

      {/* Inline Search Input */}
      <div className="px-3 pb-2.5">
        <div className="relative flex items-center">
          <Search
            className="pointer-events-none absolute left-2.5 size-3.5 text-muted-foreground"
            strokeWidth={1.75}
            aria-hidden="true"
          />
          <input
            type="search"
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            placeholder={t('chats.search')}
            aria-label={t('chats.search')}
            className="h-8 w-full rounded-[9px] border-0 bg-(--fill-2) pr-12 pl-8 text-[12.5px] text-foreground outline-none transition-shadow placeholder:text-(--placeholder) focus-visible:ring-2 focus-visible:ring-ring/40"
          />
          {query ? (
            <button
              type="button"
              onClick={() => setQuery('')}
              aria-label={t('common.close')}
              className="absolute right-2 flex size-4 items-center justify-center rounded-full border-0 bg-(--fill) text-muted-foreground hover:text-foreground"
            >
              <X className="size-2.5" strokeWidth={2.2} aria-hidden="true" />
            </button>
          ) : (
            <button
              type="button"
              onClick={openCommandPalette}
              title="⌘K"
              className="absolute right-1.5 rounded-md border-0 bg-(--bg-cell)/80 px-1.5 py-0.5 font-mono text-[10px] text-muted-foreground hover:text-foreground"
            >
              ⌘K
            </button>
          )}
        </div>
      </div>

      {/* Assistant List */}
      <div className="min-h-0 flex-1 overflow-y-auto px-2.5 pb-3">
        <div className="mb-1 flex items-center justify-between px-2 pt-0.5">
          <span className="text-[11px] font-semibold tracking-wider text-muted-foreground/80 uppercase">
            {t('tabs.messages')}
          </span>
          {totalUnread > 0 ? (
            <span className="tabular-nums rounded-full bg-(--status-info-bg) px-1.5 py-0.2 text-[10.5px] font-semibold text-(--status-info-fg)">
              {totalUnread > 99 ? '99+' : totalUnread}
            </span>
          ) : null}
        </div>

        {bootstrapping && assistants.length === 0 ? (
          <div className="space-y-1.5 px-1 pt-1">
            <Skeleton className="h-12 w-full rounded-[10px]" />
            <Skeleton className="h-12 w-full rounded-[10px]" />
            <Skeleton className="h-12 w-full rounded-[10px]" />
          </div>
        ) : visibleAssistants.length === 0 ? (
          <div className="px-2 py-8 text-center">
            <p className="text-[12.5px] text-muted-foreground">
              {trimmedQuery ? t('chats.noMatches') : t('chats.empty')}
            </p>
            {!trimmedQuery ? (
              <Button
                type="button"
                variant="secondary"
                size="sm"
                onClick={() => navigateAndClose('/assistant/new')}
                className="mt-3"
              >
                <Plus className="size-3.5" strokeWidth={1.75} aria-hidden="true" />
                {t('chats.createFirst')}
              </Button>
            ) : null}
          </div>
        ) : (
          <ul className="space-y-0.5" role="list">
            {visibleAssistants.map((a) => {
              const selected = selectedChatId === a.id && activeNav === 'chats';
              const run = activeRuns[a.id];
              const liveStatus = run ? formatAssistantLiveStatus(a.status, run.toolName, t) : '';
              const draftText = draftsByAssistant[a.id]?.text?.trim() ?? '';
              const preview = liveStatus
                ? liveStatus
                : draftText
                  ? `${t('chats.draftPrefix')}${draftText}`
                  : formatMessagePreview(a.lastMessage, t);
              const timeLabel = a.lastMessageAt
                ? formatRelativeTime(a.lastMessageAt, t, locale)
                : '';

              return (
                <li key={a.id} className="group relative">
                  <button
                    type="button"
                    onClick={() => navigateAndClose(`/chat/${a.id}`)}
                    className={cn(
                      'flex w-full items-center gap-2.5 rounded-[10px] border-0 px-2.5 py-2 text-left transition-colors',
                      selected
                        ? 'bg-(--bg-cell) text-foreground shadow-(--shadow-control)'
                        : 'bg-transparent text-foreground hover:bg-(--fill-2)',
                    )}
                  >
                    <div className="relative shrink-0">
                      <AvatarBadge name={a.name} seed={a.id} assetId={a.avatarAssetId} size={34} />
                      {run ? (
                        <span
                          className="yuki-live-dot absolute -right-0.5 -bottom-0.5 size-2.5 rounded-full bg-(--accent) ring-2 ring-(--bg-sidebar)"
                          aria-hidden="true"
                        />
                      ) : null}
                    </div>

                    <div className="min-w-0 flex-1">
                      <div className="flex items-center justify-between gap-1.5">
                        <span className="flex min-w-0 items-center gap-1 truncate text-[13.5px] font-medium text-foreground">
                          <span className="truncate">{a.name}</span>
                          {a.pinned ? (
                            <Pin
                              className="size-3 shrink-0 text-muted-foreground/75"
                              strokeWidth={1.75}
                              aria-hidden="true"
                            />
                          ) : null}
                        </span>
                        {timeLabel ? (
                          <span className="tabular-nums shrink-0 text-[11px] text-muted-foreground group-hover:opacity-0">
                            {timeLabel}
                          </span>
                        ) : null}
                      </div>

                      <div className="mt-0.5 flex items-center justify-between gap-2">
                        <span
                          className={cn(
                            'truncate text-[12px]',
                            liveStatus
                              ? 'font-medium text-(--accent-text)'
                              : draftText
                                ? 'text-(--status-danger-fg)'
                                : 'text-muted-foreground',
                          )}
                        >
                          {preview}
                        </span>
                        {a.unreadCount > 0 ? (
                          <span className="tabular-nums flex h-[17px] min-w-[17px] shrink-0 items-center justify-center rounded-full bg-primary px-1 text-[10.5px] font-semibold text-primary-foreground">
                            {a.unreadCount > 99 ? '99+' : a.unreadCount}
                          </span>
                        ) : null}
                      </div>
                    </div>
                  </button>

                  {/* Hover context menu trigger */}
                  <div className="yuki-hover-reveal absolute top-1.5 right-1.5">
                    <DropdownMenu>
                      <DropdownMenuTrigger
                        render={
                          <Button
                            type="button"
                            variant="ghost"
                            size="icon-xs"
                            aria-label={t('chat.moreActions')}
                            onClick={(e) => e.stopPropagation()}
                            className="bg-(--bg-sidebar)/90 text-muted-foreground hover:text-foreground"
                          />
                        }
                      >
                        <MoreHorizontal className="size-3.5" strokeWidth={1.75} />
                      </DropdownMenuTrigger>
                      <DropdownMenuContent align="end" sideOffset={4}>
                        <DropdownMenuItem onClick={() => void handleTogglePin(a)}>
                          {a.pinned ? (
                            <PinOff className="size-3.5" strokeWidth={1.75} />
                          ) : (
                            <Pin className="size-3.5" strokeWidth={1.75} />
                          )}
                          {a.pinned ? t('chats.unpin') : t('chats.pin')}
                        </DropdownMenuItem>
                        <DropdownMenuItem onClick={() => navigateAndClose(`/assistant/${a.id}/edit`)}>
                          <Pencil className="size-3.5" strokeWidth={1.75} />
                          {t('assistant.edit')}
                        </DropdownMenuItem>
                        <DropdownMenuSeparator />
                        <DropdownMenuItem
                          variant="destructive"
                          onClick={() => setDeleteTarget(a)}
                        >
                          <Trash2 className="size-3.5" strokeWidth={1.75} />
                          {t('common.delete')}
                        </DropdownMenuItem>
                      </DropdownMenuContent>
                    </DropdownMenu>
                  </div>
                </li>
              );
            })}
          </ul>
        )}

        {/* Message Search Hits */}
        {displayedHits.length > 0 ? (
          <div className="mt-4">
            <div className="mb-1 px-2 text-[11px] font-semibold tracking-wider text-muted-foreground/80 uppercase">
              {t('chats.searchHistoryTitle', { count: displayedHits.length })}
            </div>
            <ul className="space-y-0.5" role="list">
              {displayedHits.map((hit) => {
                const targetAssistant = assistantById.get(hit.assistantId);
                return (
                  <li key={`${hit.assistantId}:${hit.seq}`}>
                    <button
                      type="button"
                      onClick={() =>
                        navigateAndClose(`/chat/${hit.assistantId}?jumpSeq=${hit.seq}`)
                      }
                      className="flex w-full flex-col gap-0.5 rounded-[9px] border-0 bg-transparent px-2.5 py-2 text-left transition-colors hover:bg-(--fill-2)"
                    >
                      <span className="truncate text-[12px] font-medium text-foreground">
                        {targetAssistant?.name ?? hit.assistantId}
                      </span>
                      <span className="line-clamp-2 text-[11.5px] text-muted-foreground">
                        {hit.snippet}
                      </span>
                    </button>
                  </li>
                );
              })}
            </ul>
          </div>
        ) : null}
      </div>

      {/* Bottom Workspace Nav & Account Footer */}
      <div className="shrink-0 space-y-1 border-t border-(--separator)/70 px-2.5 py-2.5">
        <nav aria-label="Workspace" className="grid grid-cols-3 gap-1">
          {(
            [
              {
                key: 'schedules',
                label: t('tabs.schedules'),
                path: '/schedules',
                icon: CalendarClock,
              },
              {
                key: 'credits',
                label: t('credits.title'),
                path: '/credits',
                icon: Wallet,
              },
              {
                key: 'settings',
                label: t('tabs.profile'),
                path: '/profile',
                icon: Settings,
              },
            ] as const
          ).map((item) => {
            const active = activeNav === item.key;
            const Icon = item.icon;
            return (
              <button
                key={item.key}
                type="button"
                onClick={() => navigateAndClose(item.path)}
                className={cn(
                  'flex items-center justify-center gap-1.5 rounded-[9px] border-0 px-2 py-1.5 text-[12px] font-medium transition-colors',
                  active
                    ? 'bg-(--bg-cell) text-foreground shadow-(--shadow-control)'
                    : 'bg-transparent text-muted-foreground hover:bg-(--fill-2) hover:text-foreground',
                )}
              >
                <Icon className="size-3.5 shrink-0" strokeWidth={1.75} aria-hidden="true" />
                <span className="truncate">{item.label}</span>
              </button>
            );
          })}
        </nav>

        <DropdownMenu>
          <DropdownMenuTrigger
            render={
              <button
                type="button"
                className="flex w-full items-center gap-2.5 rounded-[10px] border-0 bg-transparent px-2 py-1.5 text-left transition-colors hover:bg-(--fill-2)"
              />
            }
          >
            <AvatarBadge
              name={userTitle}
              seed={user?.id || 'me'}
              assetId={user?.avatarAssetId}
              size={26}
            />
            <div className="min-w-0 flex-1">
              <p className="truncate text-[12.5px] font-medium text-foreground">{userTitle}</p>
            </div>
            <ChevronDown className="size-3.5 shrink-0 text-muted-foreground" strokeWidth={1.75} />
          </DropdownMenuTrigger>
          <DropdownMenuContent align="start" side="top" sideOffset={8} className="w-56">
            <DropdownMenuGroup>
              <DropdownMenuLabel>{user?.email || userTitle}</DropdownMenuLabel>
              <DropdownMenuItem onClick={() => navigateAndClose('/profile')}>
                <Settings className="size-4" strokeWidth={1.75} />
                {t('tabs.profile')}
              </DropdownMenuItem>
              <DropdownMenuItem onClick={() => navigateAndClose('/server')}>
                <Globe className="size-4" strokeWidth={1.75} />
                {t('auth.serverAddress')}
              </DropdownMenuItem>
            </DropdownMenuGroup>
            <DropdownMenuSeparator />
            <DropdownMenuGroup>
              <DropdownMenuLabel>{t('profile.appearance')}</DropdownMenuLabel>
              {(
                [
                  { value: 'system', label: t('common.system'), icon: Monitor },
                  { value: 'light', label: t('profile.light'), icon: Sun },
                  { value: 'dark', label: t('profile.dark'), icon: Moon },
                ] as const
              ).map((opt) => {
                const Icon = opt.icon;
                return (
                  <DropdownMenuItem key={opt.value} onClick={() => setPreference(opt.value)}>
                    <Icon className="size-4" strokeWidth={1.75} />
                    <span className="flex-1">{opt.label}</span>
                    {preference === opt.value ? (
                      <Check className="size-3.5 text-(--accent-text)" strokeWidth={2} />
                    ) : null}
                  </DropdownMenuItem>
                );
              })}
            </DropdownMenuGroup>
            <DropdownMenuSeparator />
            <DropdownMenuItem variant="destructive" onClick={() => setLogoutOpen(true)}>
              <LogOut className="size-4" strokeWidth={1.75} />
              {t('profile.logout')}
            </DropdownMenuItem>
          </DropdownMenuContent>
        </DropdownMenu>
      </div>
    </div>
  );

  const shellCtx = useMemo(
    () => ({
      isRegular,
      sidebarHidden,
      toggleSidebar,
      openMobileSidebar,
      openCommandPalette,
    }),
    [isRegular, sidebarHidden, toggleSidebar, openMobileSidebar, openCommandPalette],
  );

  return (
    <SplitShellContext.Provider value={shellCtx}>
      <div className="yuki-app-shell flex w-full overflow-hidden bg-(--bg)">
        {isRegular && !sidebarHidden ? (
          <aside
            aria-label="Sidebar"
            className="h-full w-[272px] shrink-0 overflow-hidden border-r border-(--separator)/70"
          >
            {sidebarContent(false)}
          </aside>
        ) : null}

        <main className="relative flex min-w-0 flex-1 flex-col overflow-hidden bg-(--bg)">
          {children}
        </main>
      </div>

      {/* Narrow-viewport navigation drawer */}
      {!isRegular ? (
        <Sheet open={mobileOpen} onOpenChange={setMobileOpen}>
          <SheetContent
            side="left"
            showCloseButton={false}
            className="w-[292px] max-w-[85vw] p-0"
          >
            <SheetHeader className="sr-only">
              <SheetTitle>Yuki</SheetTitle>
            </SheetHeader>
            {sidebarContent(true)}
          </SheetContent>
        </Sheet>
      ) : null}

      <CommandPalette open={commandOpen} onOpenChange={setCommandOpen} />

      <ConfirmDialog
        open={deleteTarget !== null}
        onOpenChange={(open) => {
          if (!open) setDeleteTarget(null);
        }}
        title={
          deleteTarget
            ? t('common.deleteNamed', { name: deleteTarget.name })
            : t('assistant.delete')
        }
        description={t('assistant.deleteMessage')}
        confirmLabel={t('common.delete')}
        cancelLabel={t('common.cancel')}
        loading={deleting}
        onConfirm={handleConfirmDelete}
      />

      <ConfirmDialog
        open={logoutOpen}
        onOpenChange={setLogoutOpen}
        title={t('profile.logout')}
        description={t('profile.logoutConfirm')}
        confirmLabel={t('profile.logout')}
        cancelLabel={t('common.cancel')}
        loading={loggingOut}
        onConfirm={handleLogout}
      />
    </SplitShellContext.Provider>
  );
}
