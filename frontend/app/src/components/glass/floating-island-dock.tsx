import { useCallback, useEffect, useMemo } from 'react';
import { Pressable, StyleSheet, useWindowDimensions, View } from 'react-native';
import { Gesture, GestureDetector } from 'react-native-gesture-handler';
import Animated, {
  useAnimatedStyle,
  useReducedMotion,
  useSharedValue,
  withSpring,
  withTiming,
} from 'react-native-reanimated';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { scheduleOnRN } from 'react-native-worklets';
import { LiquidGlassSurface } from '@/components/glass/liquid-glass-surface';
import { AppIcon, type AppIconName } from '@/components/ui/app-icon';
import { AppText as Text } from '@/components/ui/app-text';
import { hapticSegment } from '@/lib/haptics';
import { useAppTranslation } from '@/lib/i18n/provider';
import { SPRING_JELLY_PRESS } from '@/theme/motion';
import { useAppTheme } from '@/theme/theme-provider';
import { concentric, Typography } from '@/theme/tokens';

export type MainTabKey = 'index' | 'schedules' | 'profile';

interface TabItemDef {
  key: MainTabKey;
  label: 'tabs.messages' | 'tabs.schedules' | 'tabs.profile';
  icon: AppIconName;
  activeIcon: AppIconName;
}

const TAB_ITEMS: readonly TabItemDef[] = [
  { key: 'index', label: 'tabs.messages', icon: 'chat', activeIcon: 'chat-filled' },
  { key: 'schedules', label: 'tabs.schedules', icon: 'clock', activeIcon: 'clock-filled' },
  { key: 'profile', label: 'tabs.profile', icon: 'person', activeIcon: 'person-filled' },
];

const MAX_ITEM_WIDTH = 94;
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

export function FloatingIslandDock({
  activeTab,
  totalUnread = 0,
  placement = 'bottom',
  onSelect,
}: FloatingIslandDockProps) {
  const { t } = useAppTranslation();
  const insets = useSafeAreaInsets();
  const { width: windowWidth } = useWindowDimensions();
  const { palette } = useAppTheme();
  const reducedMotion = useReducedMotion();

  // Responsive item width: fits cleanly down to 320pt narrow displays without clipping
  const itemWidth = Math.max(
    72,
    Math.min(
      placement === 'top' ? 116 : MAX_ITEM_WIDTH,
      Math.floor((windowWidth - 32 - DOCK_PAD * 2) / TAB_ITEMS.length),
    ),
  );
  const maxOffset = (TAB_ITEMS.length - 1) * itemWidth;

  const activeIndex = Math.max(
    0,
    TAB_ITEMS.findIndex((item) => item.key === activeTab),
  );

  const translateX = useSharedValue(activeIndex * itemWidth);
  const dragOriginX = useSharedValue(activeIndex * itemWidth);
  const hoveredIndex = useSharedValue(activeIndex);

  useEffect(() => {
    hoveredIndex.set(activeIndex);
    if (reducedMotion) {
      translateX.set(withTiming(activeIndex * itemWidth, { duration: 120 }));
      return;
    }
    translateX.set(withSpring(activeIndex * itemWidth, SPRING_JELLY_PRESS));
  }, [activeIndex, itemWidth, reducedMotion, hoveredIndex, translateX]);

  const fireSelectionHaptic = useCallback(() => {
    hapticSegment();
  }, []);

  const commitTabByIndex = useCallback(
    (idx: number) => {
      const target = TAB_ITEMS[idx];
      if (!target) return;
      if (target.key !== activeTab) {
        hapticSegment();
        onSelect(target.key);
      }
    },
    [activeTab, onSelect],
  );

  const panGesture = useMemo(
    () =>
      Gesture.Pan()
        .activeOffsetX([-8, 8])
        .onStart(() => {
          const currentX = translateX.get();
          dragOriginX.set(currentX);
          hoveredIndex.set(
            Math.max(0, Math.min(TAB_ITEMS.length - 1, Math.round(currentX / itemWidth))),
          );
        })
        .onUpdate((e) => {
          const clampedX = Math.max(0, Math.min(maxOffset, dragOriginX.get() + e.translationX));
          translateX.set(clampedX);
          const nextIdx = Math.max(
            0,
            Math.min(TAB_ITEMS.length - 1, Math.round(clampedX / itemWidth)),
          );
          if (nextIdx !== hoveredIndex.get()) {
            hoveredIndex.set(nextIdx);
            scheduleOnRN(fireSelectionHaptic);
          }
        })
        .onEnd(() => {
          const targetIdx = hoveredIndex.get();
          translateX.set(
            reducedMotion
              ? withTiming(targetIdx * itemWidth, { duration: 120 })
              : withSpring(targetIdx * itemWidth, SPRING_JELLY_PRESS),
          );
          scheduleOnRN(commitTabByIndex, targetIdx);
        })
        .onFinalize((_, success) => {
          if (!success) {
            translateX.set(
              reducedMotion
                ? withTiming(activeIndex * itemWidth, { duration: 120 })
                : withSpring(activeIndex * itemWidth, SPRING_JELLY_PRESS),
            );
          }
        }),
    [
      activeIndex,
      commitTabByIndex,
      dragOriginX,
      fireSelectionHaptic,
      hoveredIndex,
      itemWidth,
      maxOffset,
      reducedMotion,
      translateX,
    ],
  );

  const indicatorStyle = useAnimatedStyle(() => ({
    transform: [{ translateX: translateX.value }],
  }));

  const positionStyle =
    placement === 'top'
      ? { top: Math.max(insets.top, 8) + 8 }
      : { bottom: Math.max(insets.bottom, 10) + 10 };

  return (
    <View
      pointerEvents="box-none"
      accessibilityRole="tablist"
      style={[styles.dockWrapper, positionStyle]}
    >
      <GestureDetector gesture={panGesture}>
        <View collapsable={false}>
          <LiquidGlassSurface
            variant="island"
            radius={DOCK_OUTER_RADIUS}
            floating
            interactive
            contentStyle={styles.dockInner}
          >
            <Animated.View
              pointerEvents="none"
              collapsable={false}
              style={[
                styles.activePill,
                { width: itemWidth, backgroundColor: palette.accentSoft },
                indicatorStyle,
              ]}
            />

            {TAB_ITEMS.map((item) => {
              const isFocused = item.key === activeTab;
              const tint = isFocused ? palette.accent : palette.textSecondary;

              return (
                <Pressable
                  key={item.key}
                  accessibilityRole="tab"
                  accessibilityLabel={t(item.label)}
                  accessibilityState={{ selected: isFocused }}
                  onPress={() => {
                    if (!isFocused) {
                      hapticSegment();
                      onSelect(item.key);
                    }
                  }}
                  style={[
                    styles.tabItem,
                    placement === 'top' ? styles.tabItemHorizontal : null,
                    { width: itemWidth },
                  ]}
                >
                  <View style={styles.iconBox}>
                    <AppIcon
                      name={isFocused ? item.activeIcon : item.icon}
                      size={20}
                      color={tint}
                    />
                    {item.key === 'index' && totalUnread > 0 && placement === 'bottom' ? (
                      <View style={[styles.badge, { backgroundColor: palette.dangerFill }]}>
                        <Text maxFontSizeMultiplier={1.2} style={styles.badgeText}>
                          {totalUnread > 99 ? '99+' : totalUnread}
                        </Text>
                      </View>
                    ) : null}
                  </View>
                  <Text
                    numberOfLines={1}
                    maxFontSizeMultiplier={1.25}
                    style={[
                      placement === 'top' ? styles.labelHorizontal : styles.label,
                      {
                        color: tint,
                        fontWeight: isFocused ? '600' : '500',
                      },
                    ]}
                  >
                    {t(item.label)}
                  </Text>
                  {item.key === 'index' && totalUnread > 0 && placement === 'top' ? (
                    <View style={[styles.inlineBadge, { backgroundColor: palette.dangerFill }]}>
                      <Text maxFontSizeMultiplier={1.2} style={styles.badgeText}>
                        {totalUnread > 99 ? '99+' : totalUnread}
                      </Text>
                    </View>
                  ) : null}
                </Pressable>
              );
            })}
          </LiquidGlassSurface>
        </View>
      </GestureDetector>
    </View>
  );
}

export const DOCK_RESERVED_HEIGHT = 90;

const styles = StyleSheet.create({
  dockWrapper: {
    position: 'absolute',
    left: 0,
    right: 0,
    alignItems: 'center',
    zIndex: 40,
  },
  dockInner: {
    flexDirection: 'row',
    alignItems: 'center',
    padding: DOCK_PAD,
  },
  activePill: {
    position: 'absolute',
    left: DOCK_PAD,
    top: DOCK_PAD,
    height: TAB_HEIGHT,
    borderRadius: ACTIVE_PILL_RADIUS,
    overflow: 'hidden',
  },
  tabItem: {
    minHeight: TAB_HEIGHT,
    alignItems: 'center',
    justifyContent: 'center',
    gap: 2,
    paddingHorizontal: 6,
  },
  tabItemHorizontal: {
    flexDirection: 'row',
    gap: 7,
  },
  iconBox: {
    position: 'relative',
  },
  badge: {
    position: 'absolute',
    top: -4,
    right: -12,
    minWidth: 17,
    height: 17,
    borderRadius: 9,
    paddingHorizontal: 4,
    alignItems: 'center',
    justifyContent: 'center',
  },
  inlineBadge: {
    minWidth: 17,
    height: 17,
    borderRadius: 9,
    paddingHorizontal: 4,
    alignItems: 'center',
    justifyContent: 'center',
  },
  badgeText: {
    color: '#FFFFFF',
    fontSize: 10,
    fontWeight: '700',
    ...Typography.tabular,
  },
  label: {
    fontSize: 11,
  },
  labelHorizontal: {
    fontSize: 13,
  },
});
