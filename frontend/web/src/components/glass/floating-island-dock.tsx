import type { AppIconName, TranslationKey } from '@yuki/core';
import { DOCK_RESERVED_HEIGHT, type MainTabKey } from '@/components/glass/dock-constants.ts';
import { AppIcon } from '@/components/ui/app-icon.tsx';
import { cn } from '@/lib/cn.ts';
import { useAppTranslation } from '@/stores/i18n-context.tsx';

export { DOCK_RESERVED_HEIGHT, type MainTabKey };

interface TabItemDef {
  key: MainTabKey;
  label: TranslationKey;
  icon: AppIconName;
  activeIcon: AppIconName;
}

const TAB_ITEMS: readonly TabItemDef[] = [
  { key: 'chats', label: 'tabs.messages', icon: 'chat', activeIcon: 'chat-filled' },
  { key: 'schedules', label: 'tabs.schedules', icon: 'clock', activeIcon: 'clock-filled' },
  { key: 'profile', label: 'tabs.profile', icon: 'person', activeIcon: 'person-filled' },
];

interface FloatingIslandDockProps {
  activeTab: MainTabKey;
  totalUnread?: number;
  placement?: 'bottom' | 'rail';
  sidebarHidden?: boolean;
  onSelect: (tab: MainTabKey) => void;
  onToggleSidebar?: () => void;
}

/**
 * Unified primary Navigator:
 * - Regular (>= 840px, placement="rail"): dedicated 68px far-left vertical Navigation Rail
 *   (app logo + vertical primary tabs + middle-column collapse toggle).
 * - Compact (< 840px, placement="bottom"): unified translucent bottom tab bar matching the top bar
 *   material (zero floating orb shadow).
 */
export function FloatingIslandDock({
  activeTab,
  totalUnread = 0,
  placement = 'bottom',
  sidebarHidden = false,
  onSelect,
  onToggleSidebar,
}: FloatingIslandDockProps) {
  const { t } = useAppTranslation();

  if (placement === 'rail') {
    return (
      <aside
        aria-label="Primary"
        className="yuki-desktop-rail flex h-full w-[56px] shrink-0 flex-col items-center bg-[var(--rail-surface)] select-none"
        style={{ borderRight: '0.5px solid var(--split-divider)' }}
      >
        <div
          className="yuki-desktop-rail-head flex h-[48px] w-full shrink-0 items-center justify-center"
          style={{ borderBottom: '0.5px solid var(--split-divider)' }}
        >
          <img
            src="/icon.png"
            alt="Yuki"
            className="yuki-desktop-rail-logo size-[28px] rounded-[8px] object-cover"
          />
        </div>

        <nav
          aria-label="Primary"
          className="flex w-full flex-col items-center gap-1 px-1.5 pt-2.5"
        >
          {TAB_ITEMS.map((item) => {
            const isFocused = item.key === activeTab;
            const tint = isFocused ? 'var(--accent)' : 'var(--text-secondary)';

            return (
              <button
                key={item.key}
                type="button"
                aria-current={isFocused ? 'page' : undefined}
                onClick={() => onSelect(item.key)}
                className={cn(
                  'yuki-pressable flex w-full flex-col items-center justify-center gap-0.5 rounded-[10px] border-0 py-1.5 transition-colors',
                  isFocused
                    ? 'bg-[var(--accent-soft)]'
                    : 'bg-transparent hover:bg-[var(--fill-subtle)]',
                )}
              >
                <span className="relative inline-flex shrink-0 items-center justify-center">
                  <AppIcon name={isFocused ? item.activeIcon : item.icon} size={18} color={tint} />
                  {item.key === 'chats' && totalUnread > 0 ? (
                    <span
                      className="tabular-nums absolute -top-1.5 -right-2.5 flex h-[15px] min-w-[15px] items-center justify-center rounded-full px-1 text-[9.5px] font-bold text-white"
                      style={{ backgroundColor: 'var(--danger-fill)' }}
                    >
                      {totalUnread > 99 ? '99+' : totalUnread}
                    </span>
                  ) : null}
                </span>
                <span
                  className="max-w-full truncate text-[10.5px] leading-tight"
                  style={{ color: tint, fontWeight: isFocused ? 600 : 500 }}
                >
                  {t(item.label)}
                </span>
              </button>
            );
          })}
        </nav>

        {onToggleSidebar ? (
          <div className="mt-auto flex w-full flex-col items-center pb-2.5">
            <button
              type="button"
              onClick={onToggleSidebar}
              aria-label={t('common.toggleSidebar')}
              aria-pressed={sidebarHidden}
              className={cn(
                'yuki-pressable flex size-[34px] items-center justify-center rounded-[9px] border-0 transition-colors',
                sidebarHidden
                  ? 'bg-[var(--accent-soft)]'
                  : 'bg-transparent hover:bg-[var(--fill-subtle)]',
              )}
            >
              <AppIcon
                name="sidebar"
                size={16}
                color={sidebarHidden ? 'var(--accent)' : 'var(--text-secondary)'}
              />
            </button>
          </div>
        ) : null}
      </aside>
    );
  }

  return (
    <nav
      aria-label="Primary"
      className="yuki-bottom-bar z-30 grid w-full shrink-0 select-none"
      style={{
        gridTemplateColumns: `repeat(${TAB_ITEMS.length}, minmax(0, 1fr))`,
        paddingBottom: 'env(safe-area-inset-bottom, 0px)',
      }}
    >
      {TAB_ITEMS.map((item) => {
        const isFocused = item.key === activeTab;
        const tint = isFocused ? 'var(--accent)' : 'var(--text-secondary)';

        return (
          <button
            key={item.key}
            type="button"
            aria-current={isFocused ? 'page' : undefined}
            onClick={() => onSelect(item.key)}
            className="yuki-pressable flex h-[52px] flex-col items-center justify-center gap-0.5 border-0 bg-transparent px-1"
          >
            <span className="relative inline-flex shrink-0 items-center justify-center">
              <AppIcon name={isFocused ? item.activeIcon : item.icon} size={19} color={tint} />
              {item.key === 'chats' && totalUnread > 0 ? (
                <span
                  className="tabular-nums absolute -top-1.5 -right-3 flex h-[16px] min-w-[16px] items-center justify-center rounded-full px-1 text-[9.5px] font-bold text-white"
                  style={{ backgroundColor: 'var(--danger-fill)' }}
                >
                  {totalUnread > 99 ? '99+' : totalUnread}
                </span>
              ) : null}
            </span>
            <span
              className="truncate text-[10.5px] leading-tight"
              style={{ color: tint, fontWeight: isFocused ? 600 : 500 }}
            >
              {t(item.label)}
            </span>
          </button>
        );
      })}
    </nav>
  );
}
