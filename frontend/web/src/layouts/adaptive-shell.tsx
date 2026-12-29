import { YUKI_LAYOUT } from '@yuki/core';
import { useState, type ReactNode } from 'react';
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
 * - Regular (>= 840px): Fluid Primary Column (300–360px, collapsible) with top Liquid Glass pill dock
 *   beside fluid Detail Pane separated by a 0.5px hairline divider.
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

  if (isRegular) {
    return (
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
          {!atRoot ? (
            <div className="pointer-events-none absolute top-3 left-3.5 z-30">
              <FloatingNavCircle
                onClick={() => setSidebarHidden((v) => !v)}
                ariaLabel={t('common.toggleSidebar')}
                size={40}
                className="pointer-events-auto"
              >
                <AppIcon
                  name={sidebarHidden ? 'chevron-right' : 'back'}
                  size={18}
                  color="var(--text-primary)"
                />
              </FloatingNavCircle>
            </div>
          ) : sidebarHidden ? (
            <div className="pointer-events-none absolute top-3 left-3.5 z-30">
              <FloatingNavCircle
                onClick={() => setSidebarHidden(false)}
                ariaLabel={t('common.toggleSidebar')}
                size={40}
                className="pointer-events-auto"
              >
                <AppIcon name="chevron-right" size={18} color="var(--text-primary)" />
              </FloatingNavCircle>
            </div>
          ) : null}
          {detailPane}
        </main>
      </div>
    );
  }

  if (atRoot) {
    return (
      <div className="relative flex h-dvh w-full flex-col overflow-hidden bg-[var(--canvas-base)]">
        <main className="yuki-scroll min-h-0 flex-1 overflow-y-auto">{primaryPane}</main>
        <FloatingIslandDock
          activeTab={activeTab}
          totalUnread={totalUnread}
          placement="bottom"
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
