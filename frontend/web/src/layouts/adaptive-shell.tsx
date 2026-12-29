import { YUKI_LAYOUT } from '@yuki/core';
import { useCallback, useEffect, useMemo, useState, type ReactNode } from 'react';
import { useLocation, useNavigate } from 'react-router';
import {
  FloatingIslandDock,
  type MainTabKey,
} from '@/components/glass/floating-island-dock.tsx';
import {
  isRootTabRoute,
  resolveActiveTab,
  SplitShellContext,
  useIsRegularWidth,
} from '@/layouts/shell-utils.ts';
import { useChat } from '@/stores/chat-context.tsx';

interface AdaptiveSplitShellProps {
  primaryPane: ReactNode;
  detailPane: ReactNode;
}

/**
 * Unified Adaptive Shell (one consistent UI across wide & narrow):
 * - Regular (>= 840px): 3-column layout — dedicated 68px far-left Navigation Rail + collapsible
 *   middle list column + right detail pane, all sharing the exact same 56px top bar & list UI.
 * - Compact (< 840px): single-column view with the exact same list/detail UI and unified bottom tab bar.
 */
export function AdaptiveSplitShell({ primaryPane, detailPane }: AdaptiveSplitShellProps) {
  const isRegular = useIsRegularWidth();
  const location = useLocation();
  const navigate = useNavigate();
  const { totalUnread } = useChat();
  const [sidebarHidden, setSidebarHidden] = useState(false);

  const activeTab = resolveActiveTab(location.pathname);
  const atRoot = isRootTabRoute(location.pathname);

  const handleSelectTab = (tab: MainTabKey) => {
    navigate(`/${tab}`);
  };

  const toggleSidebar = useCallback(() => {
    setSidebarHidden((prev) => !prev);
  }, []);

  useEffect(() => {
    void window.yukiDesktop?.setBadgeCount(totalUnread);
  }, [totalUnread]);

  useEffect(() => {
    const handler = () => toggleSidebar();
    window.addEventListener('yuki:toggle-sidebar', handler);
    return () => window.removeEventListener('yuki:toggle-sidebar', handler);
  }, [toggleSidebar]);

  const shellCtx = useMemo(
    () => ({ isRegular, sidebarHidden, toggleSidebar }),
    [isRegular, sidebarHidden, toggleSidebar],
  );

  if (isRegular) {
    return (
      <SplitShellContext.Provider value={shellCtx}>
        <div className="yuki-app-shell flex w-full overflow-hidden bg-[var(--canvas-base)]">
          <FloatingIslandDock
            activeTab={activeTab}
            totalUnread={totalUnread}
            placement="rail"
            sidebarHidden={sidebarHidden}
            onSelect={handleSelectTab}
            onToggleSidebar={toggleSidebar}
          />
          {!sidebarHidden ? (
            <section
              aria-label="List"
              className="relative flex h-full shrink-0 flex-col overflow-hidden bg-[var(--sidebar-surface)]"
              style={{
                width: `clamp(${YUKI_LAYOUT.primaryColumnMinPx}px, 27vw, 340px)`,
                borderRight: '0.5px solid var(--split-divider)',
              }}
            >
              {primaryPane}
            </section>
          ) : null}
          <main className="relative flex min-w-0 flex-1 flex-col overflow-hidden bg-[var(--canvas-base)]">
            {detailPane}
          </main>
        </div>
      </SplitShellContext.Provider>
    );
  }

  if (atRoot) {
    return (
      <SplitShellContext.Provider value={shellCtx}>
        <div className="yuki-app-shell relative flex w-full flex-col overflow-hidden bg-[var(--canvas-base)]">
          <main className="relative flex min-h-0 flex-1 flex-col overflow-hidden">
            {primaryPane}
          </main>
          <FloatingIslandDock
            activeTab={activeTab}
            totalUnread={totalUnread}
            placement="bottom"
            onSelect={handleSelectTab}
          />
        </div>
      </SplitShellContext.Provider>
    );
  }

  return (
    <SplitShellContext.Provider value={shellCtx}>
      <main className="yuki-app-shell relative flex w-full flex-col overflow-hidden bg-[var(--canvas-base)]">
        {detailPane}
      </main>
    </SplitShellContext.Provider>
  );
}
