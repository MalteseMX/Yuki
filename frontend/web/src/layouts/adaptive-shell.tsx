import { YUKI_LAYOUT } from '@yuki/core';
import { useCallback, useMemo, useState, type ReactNode } from 'react';
import { useLocation, useNavigate } from 'react-router';
import {
  FloatingIslandDock,
  type MainTabKey,
} from '@/components/glass/floating-island-dock.tsx';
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
 * Adaptive Split View:
 * - Regular (>= 840px): Calm macOS/iPadOS two-pane layout with aligned 56px top bars, subtle sidebar surface,
 *   flat segmented navigation, and zero stacked floating islands.
 * - Compact (< 840px): 1:1 mirror of App phone layout — Root Tab screen with bottom FloatingIslandDock
 *   or pushed Detail screen locked to visual viewport height.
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
        <div className="yuki-app-shell flex w-full overflow-hidden bg-[var(--canvas-base)]">
          {!sidebarHidden ? (
            <aside
              className="relative flex h-full shrink-0 flex-col bg-[var(--sidebar-surface)]"
              style={{
                width: `clamp(${YUKI_LAYOUT.primaryColumnMinPx}px, 28vw, ${YUKI_LAYOUT.primaryColumnPx}px)`,
                borderRight: '0.5px solid var(--split-divider)',
              }}
            >
              <FloatingIslandDock
                activeTab={activeTab}
                totalUnread={totalUnread}
                placement="top"
                onSelect={handleSelectTab}
                onToggleSidebar={toggleSidebar}
              />
              <div className="yuki-scroll min-h-0 flex-1 overflow-y-auto">{primaryPane}</div>
            </aside>
          ) : null}
          <main className="relative flex min-w-0 flex-1 flex-col overflow-hidden bg-[var(--canvas-base)]">
            {atRoot && sidebarHidden ? (
              <header className="yuki-desktop-toolbar flex h-[56px] shrink-0 items-center px-4">
                <button
                  type="button"
                  onClick={toggleSidebar}
                  aria-label={t('common.toggleSidebar')}
                  className="yuki-pressable flex size-[34px] items-center justify-center rounded-[10px] border-0 bg-transparent transition-colors hover:bg-[var(--fill-subtle)]"
                >
                  <AppIcon name="sidebar" size={18} color="var(--accent)" />
                </button>
              </header>
            ) : null}
            <div className="relative min-h-0 flex-1">{detailPane}</div>
          </main>
        </div>
      </SplitShellContext.Provider>
    );
  }

  if (atRoot) {
    return (
      <SplitShellContext.Provider value={shellCtx}>
        <div className="yuki-app-shell relative flex w-full flex-col overflow-hidden bg-[var(--canvas-base)]">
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
      <main className="yuki-app-shell relative flex w-full flex-col overflow-hidden bg-[var(--canvas-base)]">
        {detailPane}
      </main>
    </SplitShellContext.Provider>
  );
}
