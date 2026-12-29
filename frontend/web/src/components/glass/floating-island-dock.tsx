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
}

/**
 * 1:1 unified Liquid Glass pill navigation shared visually with App:
 * - Compact (placement="bottom"): floats cleanly above bottom edge with scroll-edge fade & fluid width (safe down to 320px).
 * - Regular (placement="top"): sits cleanly at top of the primary sidebar per iPadOS/macOS HIG, never blocking the bottom edge.
 */
export function FloatingIslandDock({
  activeTab,
  totalUnread = 0,
  placement = 'bottom',
  onSelect,
}: FloatingIslandDockProps) {
  const { t } = useAppTranslation();
  const activeIndex = Math.max(
    0,
    TAB_ITEMS.findIndex((item) => item.key === activeTab),
  );
  const count = TAB_ITEMS.length;

  const navContent = (
    <nav
      aria-label="Primary"
      className={cn(
        'yuki-glass-island pointer-events-auto relative grid w-full select-none',
        placement === 'bottom' ? 'max-w-[292px]' : 'max-w-full',
      )}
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
              'yuki-pressable relative z-10 flex items-center justify-center border-0 bg-transparent px-1.5',
              placement === 'top' ? 'flex-row gap-2' : 'flex-col gap-0.5',
            )}
            style={{ minHeight: TAB_HEIGHT }}
          >
            <span className="relative inline-flex shrink-0 items-center justify-center">
              <AppIcon name={isFocused ? item.activeIcon : item.icon} size={20} color={tint} />
              {item.key === 'chats' && totalUnread > 0 && placement === 'bottom' ? (
                <span
                  className="tabular-nums absolute -top-1.5 -right-3 flex h-[17px] min-w-[17px] items-center justify-center rounded-full px-1 text-[10px] font-bold text-white"
                  style={{ backgroundColor: 'var(--danger-fill)' }}
                >
                  {totalUnread > 99 ? '99+' : totalUnread}
                </span>
              ) : null}
            </span>
            <span
              className={cn(
                'truncate leading-tight',
                placement === 'top' ? 'text-[13px]' : 'text-[11px]',
              )}
              style={{ color: tint, fontWeight: isFocused ? 600 : 500 }}
            >
              {t(item.label)}
            </span>
            {item.key === 'chats' && totalUnread > 0 && placement === 'top' ? (
              <span
                className="tabular-nums flex h-[17px] min-w-[17px] shrink-0 items-center justify-center rounded-full px-1 text-[10px] font-bold text-white"
                style={{ backgroundColor: 'var(--danger-fill)' }}
              >
                {totalUnread > 99 ? '99+' : totalUnread}
              </span>
            ) : null}
          </button>
        );
      })}
    </nav>
  );

  if (placement === 'top') {
    return (
      <div className="shrink-0 px-3.5 pt-3 pb-1.5">
        {navContent}
      </div>
    );
  }

  return (
    <div className="yuki-scroll-edge-bottom pointer-events-none absolute inset-x-0 bottom-0 z-30 flex justify-center px-3 pt-6 pb-[max(14px,env(safe-area-inset-bottom,14px))]">
      {navContent}
    </div>
  );
}
