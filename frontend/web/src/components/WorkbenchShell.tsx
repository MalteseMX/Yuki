import { useEffect, useRef, useState, type ReactNode } from 'react';
import {
  Calendar,
  ChevronDown,
  ChevronLeft,
  ChevronRight,
  Coins,
  FileText,
  Files,
  LayoutGrid,
  LogOut,
  MessageCircle,
  PanelLeft,
  Plus,
  Search,
  Settings,
  X,
} from 'lucide-react';
import yukiLogo from '@/assets/logo.svg';
import { useGlobalEventStream } from '@/hooks/useGlobalEventStream';
import { useAuthStore } from '@/store/authStore';
import { useWorkbenchStore, type SidebarView, type WorkbenchTab } from '@/store/workbenchStore';

interface WorkbenchShellProps {
  renderSidebar: (view: SidebarView) => ReactNode;
  renderTab: (tab: WorkbenchTab) => ReactNode;
}

const NAV_ITEMS: Array<{ view: SidebarView; label: string; icon: typeof MessageCircle }> = [
  { view: 'chat', label: '对话', icon: MessageCircle },
  { view: 'files', label: '文件', icon: Files },
  { view: 'schedules', label: '日程', icon: Calendar },
  { view: 'extensions', label: '扩展', icon: LayoutGrid },
  { view: 'search', label: '搜索', icon: Search },
];

export function WorkbenchShell({ renderSidebar, renderTab }: WorkbenchShellProps) {
  const user = useAuthStore((s) => s.user);
  const credits = useAuthStore((s) => s.credits);
  const refreshCredits = useAuthStore((s) => s.refreshCredits);
  const logout = useAuthStore((s) => s.logout);

  const {
    sidebarView,
    sidebarCollapsed,
    tabs,
    activeTabId,
    historyIndex,
    history,
    setSidebarView,
    toggleSidebar,
    openDraftChatTab,
    openSettingsTab,
    activateTab,
    closeTab,
    goBack,
    goForward,
  } = useWorkbenchStore();

  useGlobalEventStream(Boolean(user));

  const [menuOpen, setMenuOpen] = useState(false);
  const menuRef = useRef<HTMLDivElement | null>(null);

  useEffect(() => {
    if (!menuOpen) return;
    const onDocClick = (e: MouseEvent) => {
      if (menuRef.current && !menuRef.current.contains(e.target as Node)) {
        setMenuOpen(false);
      }
    };
    document.addEventListener('mousedown', onDocClick);
    return () => document.removeEventListener('mousedown', onDocClick);
  }, [menuOpen]);

  const activeTab = tabs.find((t) => t.id === activeTabId) ?? tabs[0];
  const canGoBack = historyIndex > 0;
  const canGoForward = historyIndex < history.length - 1;
  const availableUsd = credits ? (credits.availableMicros / 1_000_000).toFixed(4) : '0.0000';

  return (
    <div className="flex h-screen w-screen overflow-hidden bg-[#0b0c0e] text-[#eceef2]">
      {/* Left Sidebar */}
      {!sidebarCollapsed && (
        <aside className="flex h-full w-[264px] shrink-0 flex-col border-r border-white/[0.07] bg-[#111215]">
          {/* Workspace Brand Dropdown (keeps top chrome ultra-clean) */}
          <div className="relative flex h-11 shrink-0 items-center px-3" ref={menuRef}>
            <button
              type="button"
              onClick={() => {
                setMenuOpen((o) => !o);
                if (!menuOpen) void refreshCredits();
              }}
              className="flex items-center gap-2 rounded-lg px-2 py-1 text-sm font-medium text-zinc-100 transition hover:bg-white/[0.06]"
            >
              <img src={yukiLogo} alt="Yuki" className="h-5 w-5 rounded-md" />
              <span className="tracking-tight">Yuki</span>
              <ChevronDown className="h-3.5 w-3.5 text-zinc-400" />
            </button>

            {menuOpen && (
              <div className="absolute left-3 top-11 z-50 w-60 rounded-xl border border-white/[0.1] bg-[#17191e] p-1.5 shadow-2xl shadow-black/70">
                <div className="border-b border-white/[0.07] px-2.5 py-2">
                  <div className="truncate text-xs font-medium text-zinc-100">
                    {user?.displayName || 'Yuki User'}
                  </div>
                  <div className="truncate text-[11px] text-zinc-400">{user?.email}</div>
                </div>

                <div className="flex items-center justify-between px-2.5 py-2 text-xs text-zinc-300">
                  <span className="flex items-center gap-1.5 text-zinc-400">
                    <Coins className="h-3.5 w-3.5 text-sky-400" />
                    可用余额
                  </span>
                  <span className="font-mono text-sky-300">${availableUsd}</span>
                </div>

                <button
                  type="button"
                  onClick={() => {
                    setMenuOpen(false);
                    openSettingsTab();
                  }}
                  className="flex w-full items-center gap-2 rounded-lg px-2.5 py-1.5 text-xs text-zinc-200 transition hover:bg-white/[0.06]"
                >
                  <Settings className="h-3.5 w-3.5 text-zinc-400" />
                  工作台与账号设置
                </button>

                <button
                  type="button"
                  onClick={() => {
                    setMenuOpen(false);
                    void logout();
                  }}
                  className="flex w-full items-center gap-2 rounded-lg px-2.5 py-1.5 text-xs text-rose-300 transition hover:bg-rose-500/10"
                >
                  <LogOut className="h-3.5 w-3.5" />
                  退出登录
                </button>
              </div>
            )}
          </div>

          {/* 5-View Icon Switcher Pill Bar */}
          <div className="flex shrink-0 items-center justify-between gap-1 px-2.5 pb-2.5 pt-0.5">
            {NAV_ITEMS.map(({ view, label, icon: Icon }) => {
              const active = sidebarView === view;
              return (
                <button
                  key={view}
                  type="button"
                  title={label}
                  onClick={() => setSidebarView(view)}
                  className={
                    active
                      ? 'flex items-center gap-1.5 rounded-full bg-sky-500/15 px-3 py-1.5 text-xs font-medium text-sky-300 ring-1 ring-sky-400/25 transition'
                      : 'flex h-8 w-8 items-center justify-center rounded-full text-zinc-400 transition hover:bg-white/[0.06] hover:text-zinc-200'
                  }
                >
                  <Icon className="h-4 w-4 shrink-0" />
                  {active && <span className="whitespace-nowrap">{label}</span>}
                </button>
              );
            })}
          </div>

          {/* Dynamic Sidebar Panel Content */}
          <div className="min-h-0 flex-1 overflow-y-auto px-2 pb-3">{renderSidebar(sidebarView)}</div>
        </aside>
      )}

      {/* Main Content Area with Browser-Style Multi-Tab Bar */}
      <div className="flex min-w-0 flex-1 flex-col bg-[#0b0c0e]">
        <header className="flex h-11 shrink-0 items-end border-b border-white/[0.07] bg-[#111215] px-2">
          <div className="flex h-11 shrink-0 items-center gap-0.5 pr-2">
            <button
              type="button"
              title={sidebarCollapsed ? '展开侧边栏' : '收起侧边栏'}
              onClick={toggleSidebar}
              className="flex h-7 w-7 items-center justify-center rounded-md text-zinc-400 transition hover:bg-white/[0.06] hover:text-zinc-100"
            >
              <PanelLeft className="h-4 w-4" />
            </button>
            <button
              type="button"
              title="后退"
              disabled={!canGoBack}
              onClick={goBack}
              className="flex h-7 w-7 items-center justify-center rounded-md text-zinc-400 transition hover:bg-white/[0.06] hover:text-zinc-100 disabled:opacity-30"
            >
              <ChevronLeft className="h-4 w-4" />
            </button>
            <button
              type="button"
              title="前进"
              disabled={!canGoForward}
              onClick={goForward}
              className="flex h-7 w-7 items-center justify-center rounded-md text-zinc-400 transition hover:bg-white/[0.06] hover:text-zinc-100 disabled:opacity-30"
            >
              <ChevronRight className="h-4 w-4" />
            </button>
          </div>

          {/* Browser Tabs */}
          <div className="flex min-w-0 flex-1 items-end gap-1 overflow-x-auto">
            {tabs.map((tab) => {
              const isActive = activeTab?.id === tab.id;
              return (
                <div
                  key={tab.id}
                  onClick={() => activateTab(tab.id)}
                  role="tab"
                  aria-selected={isActive}
                  className={
                    isActive
                      ? 'group flex h-9 max-w-[210px] min-w-[116px] cursor-pointer items-center gap-1.5 rounded-t-lg border border-b-0 border-white/[0.09] bg-[#0b0c0e] px-3 text-xs font-medium text-zinc-100'
                      : 'group flex h-8 max-w-[190px] min-w-[100px] cursor-pointer items-center gap-1.5 rounded-t-lg px-2.5 text-xs text-zinc-400 transition hover:bg-white/[0.04] hover:text-zinc-200'
                  }
                >
                  {tab.kind === 'file' ? (
                    <FileText className="h-3.5 w-3.5 shrink-0 text-sky-400" />
                  ) : tab.kind === 'settings' ? (
                    <Settings className="h-3.5 w-3.5 shrink-0 text-sky-400" />
                  ) : null}
                  <span className="min-w-0 flex-1 truncate">{tab.title}</span>
                  {tab.dirty && <span className="h-1.5 w-1.5 shrink-0 rounded-full bg-sky-400" />}
                  <button
                    type="button"
                    aria-label="关闭标签页"
                    onClick={(e) => {
                      e.stopPropagation();
                      closeTab(tab.id);
                    }}
                    className="rounded p-0.5 text-zinc-500 opacity-60 transition hover:bg-white/[0.08] hover:text-zinc-100 group-hover:opacity-100"
                  >
                    <X className="h-3 w-3" />
                  </button>
                </div>
              );
            })}

            <button
              type="button"
              title="新建对话标签页"
              onClick={openDraftChatTab}
              className="mb-1.5 ml-1 flex h-7 w-7 shrink-0 items-center justify-center rounded-md text-zinc-400 transition hover:bg-white/[0.06] hover:text-sky-300"
            >
              <Plus className="h-4 w-4" />
            </button>
          </div>
        </header>

        {/* Active Tab Viewport */}
        <main className="min-h-0 flex-1 overflow-hidden">
          {activeTab ? renderTab(activeTab) : null}
        </main>
      </div>
    </div>
  );
}
