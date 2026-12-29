import { YUKI_LAYOUT } from '@yuki/core';
import { useCallback, useMemo, useState, type ReactNode } from 'react';
import { useLocation, useNavigate } from 'react-router';
import {
  FloatingIslandDock,
  type MainTabKey,
} from '@/components/glass/floating-island-dock.tsx';
import { FloatingNavCircle } from '@/components/glass/liquid-glass-surface.tsx';
import { AppIcon } from '@/components/ui/app-icon.tsx';
import {
  isRootTabRoute,
  resolveActiveTab,
  SplitShellContext,
  useIsRegularWidth,
} from '@/layouts/shell-utils.ts';
import { useChat } from '@/stores/chat-context.tsx';
import { useAppTranslation } from '@/stores/i18n-context.tsx';

interface AdaptiveSplitShellProps {
  primaryPane: ReactNode;
  detailPane: ReactNode;
}

/**
 * 1:1 Unified Adaptive Split View (matching App's Tablet/Phone Size-Class layout):
 * - Regular (>= 840px): Fluid Primary Column (300–360px, collapsible via SplitShellContext inside
 *   each detail page's FloatingTopBar leading group — zero overlap with Back buttons).
 * - Compact (< 840px): Phone layout — Root Tab screen with bottom FloatingIslandDock OR pushed Detail screen.
 */
export function AdaptiveSplitShell({ primaryPane, detailPane }: AdaptiveSplitShellProps) {
  const isRegular = useIsRegularWidth();
  const location = useLocation();
  const navigate = useNavigate();
  const { totalUnread } = useChat();
  const { t } = useAppTranslation();
  const [sidebarHidden, setSidebarHidden] = useState(false);

  const activeTab = resolveActiveTab(location.pathname);
  const atRoot = isRootTabRoute(location.pathname);

  const handleSelectTab = (tab: MainTabKey) => {
    navigate(`/${tab}`);
  };

  const toggleSidebar = useCallback(() => {
    setSidebarHidden((prev) => !prev);
  }, []);

  const shellCtx = useMemo(
    () => ({ isRegular, sidebarHidden, toggleSidebar }),
    [isRegular, sidebarHidden, toggleSidebar],
  );

  if (isRegular) {
    return (
      <SplitShellContext.Provider value={shellCtx}>
        <div className="flex h-dvh w-full overflow-hidden bg-[var(--canvas-base)]">
          {!sidebarHidden ? (
            <aside
              className="relative flex h-full shrink-0 flex-col bg-[var(--canvas-base)]"
              style={{
                width: `clamp(${YUKI_LAYOUT.primaryColumnMinPx}px, 30vw, ${YUKI_LAYOUT.primaryColumnPx}px)`,
                borderRight: '0.5px solid var(--split-divider)',
              }}
            >
              <FloatingIslandDock
                activeTab={activeTab}
                totalUnread={totalUnread}
                placement="top"
                onSelect={handleSelectTab}
              />
              <div className="yuki-scroll min-h-0 flex-1 overflow-y-auto">{primaryPane}</div>
            </aside>
          ) : null}
          <main className="relative flex min-w-0 flex-1 flex-col overflow-hidden bg-[var(--canvas-base)]">
            {atRoot && sidebarHidden ? (
              <div className="pointer-events-none absolute top-[max(12px,env(safe-area-inset-top,12px))] left-4 z-30">
                <FloatingNavCircle
                  onClick={toggleSidebar}
                  ariaLabel={t('common.toggleSidebar')}
                  size={44}
                  className="pointer-events-auto"
                >
                  <AppIcon name="sidebar" size={18} color="var(--accent)" />
                </FloatingNavCircle>
              </div>
            ) : null}
            {detailPane}
          </main>
        </div>
      </SplitShellContext.Provider>
    );
  }

  if (atRoot) {
    return (
      <SplitShellContext.Provider value={shellCtx}>
        <div className="relative flex h-dvh w-full flex-col overflow-hidden bg-[var(--canvas-base)]">
          <main className="yuki-scroll yuki-scroll-with-dock min-h-0 flex-1 overflow-y-auto">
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
      <main className="relative flex h-dvh w-full flex-col overflow-hidden bg-[var(--canvas-base)]">
        {detailPane}
      </main>
    </SplitShellContext.Provider>
  );
}
