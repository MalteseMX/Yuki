import { concentric, type AppIconName, type TranslationKey } from '@yuki/core';
import { AppIcon } from '@/components/ui/app-icon.tsx';
import { useAppTranslation } from '@/stores/i18n-context.tsx';

export type MainTabKey = 'chats' | 'schedules' | 'profile';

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

const ITEM_WIDTH = 94;
const DOCK_PAD = 5;
const TAB_HEIGHT = 50;
const DOCK_OUTER_RADIUS = TAB_HEIGHT / 2 + DOCK_PAD;
const ACTIVE_PILL_RADIUS = concentric(DOCK_OUTER_RADIUS, DOCK_PAD);

export const DOCK_RESERVED_HEIGHT = 90;

interface FloatingIslandDockProps {
  activeTab: MainTabKey;
  totalUnread?: number;
  onSelect: (tab: MainTabKey) => void;
}

/**
 * 1:1 Web mirror of App's FloatingIslandDock:
 * Floating Liquid Glass pill with concentric sliding active capsule and unread badge.
 */
export function FloatingIslandDock({
  activeTab,
  totalUnread = 0,
  onSelect,
}: FloatingIslandDockProps) {
  const { t } = useAppTranslation();
  const activeIndex = Math.max(
    0,
    TAB_ITEMS.findIndex((item) => item.key === activeTab),
  );

  return (
    <div className="pointer-events-none absolute inset-x-0 bottom-[14px] z-30 flex justify-center px-3">
      <nav
        aria-label="Primary"
        className="yuki-glass-island pointer-events-auto relative flex items-center select-none"
        style={{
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
            width: ITEM_WIDTH,
            height: TAB_HEIGHT,
            borderRadius: ACTIVE_PILL_RADIUS,
            backgroundColor: 'var(--accent-soft)',
            transform: `translateX(${activeIndex * ITEM_WIDTH}px)`,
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
              className="yuki-pressable relative z-10 flex flex-col items-center justify-center gap-0.5 bg-transparent border-0"
              style={{ width: ITEM_WIDTH, height: TAB_HEIGHT }}
            >
              <span className="relative inline-flex items-center justify-center">
                <AppIcon name={isFocused ? item.activeIcon : item.icon} size={21} color={tint} />
                {item.key === 'chats' && totalUnread > 0 ? (
                  <span
                    className="tabular-nums absolute -top-1 -right-3 flex h-[17px] min-w-[17px] items-center justify-center rounded-full px-1 text-[10px] font-bold text-white"
                    style={{ backgroundColor: 'var(--danger)' }}
                  >
                    {totalUnread > 99 ? '99+' : totalUnread}
                  </span>
                ) : null}
              </span>
              <span
                className="text-[11px] leading-tight"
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
