import {
  CalendarClock,
  MessageSquare,
  PanelLeftClose,
  PanelLeftOpen,
  Search,
  User,
} from 'lucide-react';
import { useCallback, useEffect, useMemo, useState, type ReactNode } from 'react';
import { useLocation, useNavigate } from 'react-router';
import { Tooltip, TooltipContent, TooltipTrigger } from '@/components/ui/tooltip.tsx';
import { CommandPalette } from '@/layouts/command-palette.tsx';
import {
  isRootTabRoute,
  resolveActiveTab,
  SplitShellContext,
  useIsRegularWidth,
  type MainTabKey,
} from '@/layouts/shell-utils.ts';
import { cn } from '@/lib/cn.ts';
import { useChatAssistants } from '@/stores/chat-context.tsx';
import { useAppTranslation } from '@/stores/i18n-context.tsx';

const SIDEBAR_STORAGE_KEY = 'yuki.web.sidebar.hidden';

function readInitialHidden(): boolean {
  try {
    return window.localStorage.getItem(SIDEBAR_STORAGE_KEY) === '1';
  } catch {
    return false;
  }
}

interface AdaptiveSplitShellProps {
  primaryPane: ReactNode;
  detailPane: ReactNode;
}

/**
 * Three-column IM / desktop layout with minimalist Apple HIG surfaces:
 * - Regular (>= 768px): 56px far-left Navigation Rail + collapsible middle list column
 *   (Chats / Schedules / Profile) + right detail stage.
 * - Compact (< 768px): single-column view with clean bottom tab bar on root routes.
 */
export function AdaptiveSplitShell({ primaryPane, detailPane }: AdaptiveSplitShellProps) {
  const { t } = useAppTranslation();
  const isRegular = useIsRegularWidth();
  const location = useLocation();
  const navigate = useNavigate();
  const { totalUnread } = useChatAssistants();

  const [sidebarHidden, setSidebarHidden] = useState<boolean>(readInitialHidden);
  const [commandOpen, setCommandOpen] = useState(false);

  const activeTab = resolveActiveTab(location.pathname);
  const atRoot = isRootTabRoute(location.pathname);

  const handleSelectTab = (tab: MainTabKey) => {
    if (sidebarHidden && isRegular) {
      setSidebarHidden(false);
    }
    navigate(`/${tab}`);
  };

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

  const openCommandPalette = useCallback(() => setCommandOpen(true), []);

  useEffect(() => {
    void window.yukiDesktop?.setBadgeCount(totalUnread);
  }, [totalUnread]);

  useEffect(() => {
    const handler = () => toggleSidebar();
    window.addEventListener('yuki:toggle-sidebar', handler);
    return () => window.removeEventListener('yuki:toggle-sidebar', handler);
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

  const shellCtx = useMemo(
    () => ({ isRegular, sidebarHidden, toggleSidebar, openCommandPalette }),
    [isRegular, sidebarHidden, toggleSidebar, openCommandPalette],
  );

  const navItems: ReadonlyArray<{
    key: MainTabKey;
    label: string;
    icon: typeof MessageSquare;
  }> = [
    { key: 'chats', label: t('tabs.messages'), icon: MessageSquare },
    { key: 'schedules', label: t('tabs.schedules'), icon: CalendarClock },
    { key: 'profile', label: t('tabs.profile'), icon: User },
  ];

  if (isRegular) {
    return (
      <SplitShellContext.Provider value={shellCtx}>
        <div className="yuki-app-shell flex w-full overflow-hidden bg-(--bg-grouped)">
          {/* Far-left 56px Minimalist Navigation Rail */}
          <nav
            aria-label="Primary navigation"
            className="flex h-full w-14 shrink-0 flex-col items-center justify-between border-r border-(--separator)/70 bg-(--bg-rail) py-2.5 select-none"
          >
            <div className="flex flex-col items-center gap-2">
              <div className="yuki-window-drag flex h-9 w-14 items-center justify-center">
                <button
                  type="button"
                  onClick={() => handleSelectTab('chats')}
                  aria-label="Yuki"
                  className="flex size-8 items-center justify-center rounded-[9px] border-0 bg-transparent p-0 transition-opacity hover:opacity-90"
                >
                  <img
                    src="/icon.png"
                    alt="Yuki"
                    className="size-7 rounded-[8px] object-cover"
                  />
                </button>
              </div>

              <div className="mt-1 flex flex-col items-center gap-1" role="tablist">
                {navItems.map((item) => {
                  const active = activeTab === item.key;
                  const Icon = item.icon;
                  return (
                    <Tooltip key={item.key}>
                      <TooltipTrigger
                        render={
                          <button
                            type="button"
                            role="tab"
                            aria-selected={active}
                            aria-label={item.label}
                            onClick={() => handleSelectTab(item.key)}
                            className={cn(
                              'relative flex size-10 items-center justify-center rounded-[11px] border-0 transition-colors',
                              active
                                ? 'bg-(--bg-cell) text-(--accent) shadow-(--shadow-control)'
                                : 'bg-transparent text-muted-foreground hover:bg-(--fill-2) hover:text-foreground',
                            )}
                          />
                        }
                      >
                        <Icon className="size-[19px]" strokeWidth={active ? 2 : 1.75} />
                        {item.key === 'chats' && totalUnread > 0 ? (
                          <span className="tabular-nums absolute top-1 right-1 flex h-4 min-w-4 items-center justify-center rounded-full bg-(--danger-fill) px-1 text-[9.5px] font-bold text-white">
                            {totalUnread > 99 ? '99+' : totalUnread}
                          </span>
                        ) : null}
                      </TooltipTrigger>
                      <TooltipContent side="right">{item.label}</TooltipContent>
                    </Tooltip>
                  );
                })}
              </div>
            </div>

            <div className="flex flex-col items-center gap-1">
              <Tooltip>
                <TooltipTrigger
                  render={
                    <button
                      type="button"
                      aria-label={t('chats.search')}
                      onClick={openCommandPalette}
                      className="flex size-9 items-center justify-center rounded-[10px] border-0 bg-transparent text-muted-foreground transition-colors hover:bg-(--fill-2) hover:text-foreground"
                    />
                  }
                >
                  <Search className="size-[17px]" strokeWidth={1.75} />
                </TooltipTrigger>
                <TooltipContent side="right">{t('chats.search')} (⌘K)</TooltipContent>
              </Tooltip>

              <Tooltip>
                <TooltipTrigger
                  render={
                    <button
                      type="button"
                      aria-label={t('common.toggleSidebar')}
                      onClick={toggleSidebar}
                      className="flex size-9 items-center justify-center rounded-[10px] border-0 bg-transparent text-muted-foreground transition-colors hover:bg-(--fill-2) hover:text-foreground"
                    />
                  }
                >
                  {sidebarHidden ? (
                    <PanelLeftOpen className="size-[17px]" strokeWidth={1.75} />
                  ) : (
                    <PanelLeftClose className="size-[17px]" strokeWidth={1.75} />
                  )}
                </TooltipTrigger>
                <TooltipContent side="right">{t('common.toggleSidebar')} (⌘\)</TooltipContent>
              </Tooltip>
            </div>
          </nav>

          {/* Collapsible Middle List Column */}
          {!sidebarHidden ? (
            <section
              aria-label="List"
              className="relative flex h-full shrink-0 flex-col overflow-hidden border-r border-(--separator)/70 bg-(--bg-sidebar)"
              style={{ width: 'clamp(248px, 27vw, 288px)' }}
            >
              {primaryPane}
            </section>
          ) : null}

          {/* Right Main Detail Stage */}
          <main className="relative flex min-w-0 flex-1 flex-col overflow-hidden bg-(--bg-grouped)">
            {detailPane}
          </main>
        </div>

        <CommandPalette open={commandOpen} onOpenChange={setCommandOpen} />
      </SplitShellContext.Provider>
    );
  }

  if (atRoot) {
    return (
      <SplitShellContext.Provider value={shellCtx}>
        <div className="yuki-app-shell relative flex w-full flex-col overflow-hidden bg-(--bg-grouped)">
          <main className="relative flex min-h-0 flex-1 flex-col overflow-hidden">
            {primaryPane}
          </main>
          <nav
            aria-label="Primary navigation"
            className="flex h-14 shrink-0 items-center justify-around border-t border-(--separator)/70 bg-(--sidebar-topbar-bg) px-2 backdrop-blur-xl select-none"
            style={{ paddingBottom: 'env(safe-area-inset-bottom, 0px)' }}
          >
            {navItems.map((item) => {
              const active = activeTab === item.key;
              const Icon = item.icon;
              return (
                <button
                  key={item.key}
                  type="button"
                  role="tab"
                  aria-selected={active}
                  onClick={() => handleSelectTab(item.key)}
                  className={cn(
                    'relative flex flex-1 flex-col items-center justify-center gap-0.5 border-0 bg-transparent py-1.5 text-[11px] font-medium transition-colors',
                    active ? 'text-(--accent)' : 'text-muted-foreground',
                  )}
                >
                  <span className="relative">
                    <Icon className="size-5" strokeWidth={active ? 2 : 1.75} />
                    {item.key === 'chats' && totalUnread > 0 ? (
                      <span className="tabular-nums absolute -top-1 -right-2.5 flex h-4 min-w-4 items-center justify-center rounded-full bg-(--danger-fill) px-1 text-[9.5px] font-bold text-white">
                        {totalUnread > 99 ? '99+' : totalUnread}
                      </span>
                    ) : null}
                  </span>
                  <span>{item.label}</span>
                </button>
              );
            })}
          </nav>
        </div>

        <CommandPalette open={commandOpen} onOpenChange={setCommandOpen} />
      </SplitShellContext.Provider>
    );
  }

  return (
    <SplitShellContext.Provider value={shellCtx}>
      <main className="yuki-app-shell relative flex w-full flex-col overflow-hidden bg-(--bg-grouped)">
        {detailPane}
      </main>
      <CommandPalette open={commandOpen} onOpenChange={setCommandOpen} />
    </SplitShellContext.Provider>
  );
}
