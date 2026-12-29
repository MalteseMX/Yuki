import { concentric, type AppIconName, type TranslationKey } from '@yuki/core';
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

const DOCK_PAD = 5;
const TAB_HEIGHT = 48;
const DOCK_OUTER_RADIUS = TAB_HEIGHT / 2 + DOCK_PAD;
const ACTIVE_PILL_RADIUS = concentric(DOCK_OUTER_RADIUS, DOCK_PAD);

interface FloatingIslandDockProps {
  activeTab: MainTabKey;
  totalUnread?: number;
  placement?: 'bottom' | 'top';
  onSelect: (tab: MainTabKey) => void;
  onToggleSidebar?: () => void;
}

/**
 * Adaptive primary navigation:
 * - Compact (placement="bottom"): 1:1 mirror of App's floating Liquid Glass bottom island dock.
 * - Regular (placement="top"): unified 56px flat macOS/iPadOS sidebar header with inset segmented
 *   tab control and borderless sidebar collapse button (zero floating drop-shadow clutter).
 */
export function FloatingIslandDock({
  activeTab,
  totalUnread = 0,
  placement = 'bottom',
  onSelect,
  onToggleSidebar,
}: FloatingIslandDockProps) {
  const { t } = useAppTranslation();
  const activeIndex = Math.max(
    0,
    TAB_ITEMS.findIndex((item) => item.key === activeTab),
  );
  const count = TAB_ITEMS.length;

  if (placement === 'top') {
    const segPad = 3;
    return (
      <div className="yuki-desktop-sidebar-bar flex h-[56px] shrink-0 items-center gap-2 px-3 select-none">
        <nav
          aria-label="Primary"
          className="relative grid h-[34px] min-w-0 flex-1 rounded-[10px] bg-[var(--fill-subtle)]"
          style={{
            gridTemplateColumns: `repeat(${count}, minmax(0, 1fr))`,
            padding: segPad,
          }}
        >
          <div
            aria-hidden="true"
            className="pointer-events-none absolute rounded-[7.5px] bg-[var(--card-surface)] shadow-[0_1px_2px_rgba(0,0,0,0.08)] transition-transform duration-200 ease-[var(--ease-spring)]"
            style={{
              left: segPad,
              top: segPad,
              bottom: segPad,
              width: `calc((100% - ${segPad * 2}px) / ${count})`,
              transform: `translateX(${activeIndex * 100}%)`,
            }}
          />

          {TAB_ITEMS.map((item) => {
            const isFocused = item.key === activeTab;
            const tint = isFocused ? 'var(--text-primary)' : 'var(--text-secondary)';
            const iconTint = isFocused ? 'var(--accent)' : 'var(--text-secondary)';

            return (
              <button
                key={item.key}
                type="button"
                aria-current={isFocused ? 'page' : undefined}
                onClick={() => onSelect(item.key)}
                className="relative z-10 flex items-center justify-center gap-1.5 border-0 bg-transparent px-1.5 transition-colors"
              >
                <AppIcon name={isFocused ? item.activeIcon : item.icon} size={15} color={iconTint} />
                <span
                  className="truncate text-[12.5px] leading-none"
                  style={{ color: tint, fontWeight: isFocused ? 600 : 500 }}
                >
                  {t(item.label)}
                </span>
                {item.key === 'chats' && totalUnread > 0 ? (
                  <span
                    className="tabular-nums flex h-[15px] min-w-[15px] shrink-0 items-center justify-center rounded-full px-1 text-[9.5px] font-bold text-white"
                    style={{ backgroundColor: 'var(--danger-fill)' }}
                  >
                    {totalUnread > 99 ? '99+' : totalUnread}
                  </span>
                ) : null}
              </button>
            );
          })}
        </nav>

        {onToggleSidebar ? (
          <button
            type="button"
            onClick={onToggleSidebar}
            aria-label={t('common.toggleSidebar')}
            className="yuki-pressable flex size-[34px] shrink-0 items-center justify-center rounded-[10px] border-0 bg-transparent transition-colors hover:bg-[var(--fill-subtle)]"
          >
            <AppIcon name="sidebar" size={18} color="var(--text-secondary)" />
          </button>
        ) : null}
      </div>
    );
  }

  return (
    <div className="yuki-scroll-edge-bottom pointer-events-none absolute inset-x-0 bottom-0 z-30 flex justify-center px-3 pt-6 pb-[max(14px,env(safe-area-inset-bottom,14px))]">
      <nav
        aria-label="Primary"
        className="yuki-glass-island pointer-events-auto relative grid w-full max-w-[292px] select-none"
        style={{
          gridTemplateColumns: `repeat(${count}, minmax(0, 1fr))`,
          borderRadius: DOCK_OUTER_RADIUS,
          padding: DOCK_PAD,
        }}
      >
        <div
          aria-hidden="true"
          className="pointer-events-none absolute transition-transform duration-200 ease-[var(--ease-spring)]"
          style={{
            left: DOCK_PAD,
            top: DOCK_PAD,
            width: `calc((100% - ${DOCK_PAD * 2}px) / ${count})`,
            height: TAB_HEIGHT,
            borderRadius: ACTIVE_PILL_RADIUS,
            backgroundColor: 'var(--accent-soft)',
            transform: `translateX(${activeIndex * 100}%)`,
          }}
        />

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
                'yuki-pressable relative z-10 flex flex-col items-center justify-center gap-0.5 border-0 bg-transparent px-1.5',
              )}
              style={{ minHeight: TAB_HEIGHT }}
            >
              <span className="relative inline-flex shrink-0 items-center justify-center">
                <AppIcon name={isFocused ? item.activeIcon : item.icon} size={20} color={tint} />
                {item.key === 'chats' && totalUnread > 0 ? (
                  <span
                    className="tabular-nums absolute -top-1.5 -right-3 flex h-[17px] min-w-[17px] items-center justify-center rounded-full px-1 text-[10px] font-bold text-white"
                    style={{ backgroundColor: 'var(--danger-fill)' }}
                  >
                    {totalUnread > 99 ? '99+' : totalUnread}
                  </span>
                ) : null}
              </span>
              <span
                className="truncate text-[11px] leading-tight"
                style={{ color: tint, fontWeight: isFocused ? 600 : 500 }}
              >
                {t(item.label)}
              </span>
            </button>
          );
        })}
      </nav>
    </div>
  );
}
