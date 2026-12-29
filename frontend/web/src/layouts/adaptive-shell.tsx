import { YUKI_LAYOUT } from '@yuki/core';
import { useEffect, useState, type ReactNode } from 'react';
import { useLocation, useNavigate } from 'react-router';
import {
  FloatingIslandDock,
  type MainTabKey,
} from '@/components/glass/floating-island-dock.tsx';
import { useChat } from '@/stores/chat-context.tsx';

export function useIsRegularWidth(): boolean {
  const [isRegular, setIsRegular] = useState<boolean>(() => {
    if (typeof window === 'undefined' || !window.matchMedia) return true;
    return window.matchMedia(`(min-width: ${YUKI_LAYOUT.splitBreakpointPx}px)`).matches;
  });

  useEffect(() => {
    if (typeof window === 'undefined' || !window.matchMedia) return;
    const mq = window.matchMedia(`(min-width: ${YUKI_LAYOUT.splitBreakpointPx}px)`);
    const onChange = (e: MediaQueryListEvent) => setIsRegular(e.matches);
    mq.addEventListener('change', onChange);
    return () => mq.removeEventListener('change', onChange);
  }, []);

  return isRegular;
}

export function resolveActiveTab(pathname: string): MainTabKey {
  if (pathname.startsWith('/schedules') || pathname.startsWith('/schedule/')) return 'schedules';
  if (
    pathname.startsWith('/profile') ||
    pathname.startsWith('/security') ||
    pathname.startsWith('/mcp') ||
    pathname.startsWith('/credits') ||
    pathname.startsWith('/server')
  ) {
    return 'profile';
  }
  return 'chats';
}

export function isRootTabRoute(pathname: string): boolean {
  return pathname === '/' || pathname === '/chats' || pathname === '/schedules' || pathname === '/profile';
}

interface AdaptiveSplitShellProps {
  primaryPane: ReactNode;
  detailPane: ReactNode;
}

/**
 * 1:1 App Tablet-adapted Split View:
 * - Regular (>= 840px): Fixed 360px Primary Pane (exact App Tab screen + FloatingIslandDock)
 *   beside fluid Detail Pane on pure canvasBase with a hairline split divider.
 * - Compact (< 840px): 100% Phone App — Root Tab screen with FloatingIslandDock OR pushed Detail screen.
 */
export function AdaptiveSplitShell({ primaryPane, detailPane }: AdaptiveSplitShellProps) {
  const isRegular = useIsRegularWidth();
  const location = useLocation();
  const navigate = useNavigate();
  const { totalUnread } = useChat();

  const activeTab = resolveActiveTab(location.pathname);
  const atRoot = isRootTabRoute(location.pathname);

  const handleSelectTab = (tab: MainTabKey) => {
    navigate(`/${tab}`);
  };

  if (isRegular) {
    return (
      <div className="flex h-dvh w-full overflow-hidden bg-[var(--canvas-base)]">
        <aside
          className="relative flex h-full shrink-0 flex-col bg-[var(--canvas-base)]"
          style={{
            width: YUKI_LAYOUT.primaryColumnPx,
            borderRight: '0.5px solid var(--split-divider)',
          }}
        >
          <div className="min-h-0 flex-1 overflow-y-auto">{primaryPane}</div>
          <FloatingIslandDock
            activeTab={activeTab}
            totalUnread={totalUnread}
            onSelect={handleSelectTab}
          />
        </aside>
        <main className="relative flex min-w-0 flex-1 flex-col overflow-hidden bg-[var(--canvas-base)]">
          {detailPane}
        </main>
      </div>
    );
  }

  if (atRoot) {
    return (
      <div className="relative flex h-dvh w-full flex-col overflow-hidden bg-[var(--canvas-base)]">
        <main className="min-h-0 flex-1 overflow-y-auto">{primaryPane}</main>
        <FloatingIslandDock
          activeTab={activeTab}
          totalUnread={totalUnread}
          onSelect={handleSelectTab}
        />
      </div>
    );
  }

  return (
    <main className="relative flex h-dvh w-full flex-col overflow-hidden bg-[var(--canvas-base)]">
      {detailPane}
    </main>
  );
}
