import { useCallback, useEffect, useMemo } from 'react';
import { Pressable, StyleSheet, View } from 'react-native';
import { Gesture, GestureDetector } from 'react-native-gesture-handler';
import Animated, {
  useAnimatedStyle,
  useReducedMotion,
  useSharedValue,
  withSequence,
  withSpring,
  withTiming,
} from 'react-native-reanimated';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { scheduleOnRN } from 'react-native-worklets';
import { LiquidGlassSurface } from '@/components/glass/liquid-glass-surface';
import { AppIcon, type AppIconName } from '@/components/ui/app-icon';
import { AppText as Text } from '@/components/ui/app-text';
import { hapticSegment, hapticTap } from '@/lib/haptics';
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

const ITEM_WIDTH = 94;
const DOCK_PAD = 5;
const TAB_HEIGHT = 50;
const MAX_OFFSET = (TAB_ITEMS.length - 1) * ITEM_WIDTH;
// 同心圆角（无边框）：内胶囊高度 50 -> R_inner = 25；外框均匀内边距 5 -> R_outer = 25 + 5 = 30
const DOCK_OUTER_RADIUS = TAB_HEIGHT / 2 + DOCK_PAD;
const ACTIVE_PILL_RADIUS = concentric(DOCK_OUTER_RADIUS, DOCK_PAD);

interface FloatingIslandDockProps {
  activeTab: MainTabKey;
  totalUnread?: number;
  onSelect: (tab: MainTabKey) => void;
}

export function FloatingIslandDock({
  activeTab,
  totalUnread = 0,
  onSelect,
}: FloatingIslandDockProps) {
  const { t } = useAppTranslation();
  const insets = useSafeAreaInsets();
  const { palette } = useAppTheme();
  const reducedMotion = useReducedMotion();

  const activeIndex = Math.max(
    0,
    TAB_ITEMS.findIndex((item) => item.key === activeTab),
  );

  const translateX = useSharedValue(activeIndex * ITEM_WIDTH);
  const pillScaleX = useSharedValue(1);
  const pillScaleY = useSharedValue(1);
  const dragOriginX = useSharedValue(activeIndex * ITEM_WIDTH);
  const hoveredIndex = useSharedValue(activeIndex);

  useEffect(() => {
    hoveredIndex.set(activeIndex);
    if (reducedMotion) {
      translateX.set(withTiming(activeIndex * ITEM_WIDTH, { duration: 140 }));
      pillScaleX.set(1);
      pillScaleY.set(1);
      return;
    }
    translateX.set(withSpring(activeIndex * ITEM_WIDTH, SPRING_JELLY_PRESS));
    pillScaleX.set(
      withSequence(
        withSpring(1.12, { damping: 14, stiffness: 460, mass: 0.5 }),
        withSpring(1, SPRING_JELLY_PRESS),
      ),
    );
    pillScaleY.set(withSpring(1, SPRING_JELLY_PRESS));
  }, [activeIndex, reducedMotion, hoveredIndex, translateX, pillScaleX, pillScaleY]);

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
      } else {
        hapticTap();
      }
    },
    [activeTab, onSelect],
  );

  // 水平拖拽滑选浮岛胶囊（类 iOS 26 Liquid Glass Tab Bar 触觉滑块）
  const panGesture = useMemo(
    () =>
      Gesture.Pan()
        .activeOffsetX([-8, 8])
        .onStart(() => {
          const currentX = translateX.get();
          dragOriginX.set(currentX);
          hoveredIndex.set(
            Math.max(0, Math.min(TAB_ITEMS.length - 1, Math.round(currentX / ITEM_WIDTH))),
          );
          if (!reducedMotion) {
            pillScaleX.set(withSpring(1.08, { damping: 16, stiffness: 400, mass: 0.5 }));
            pillScaleY.set(withSpring(1.05, { damping: 16, stiffness: 400, mass: 0.5 }));
          }
        })
        .onUpdate((e) => {
          const clampedX = Math.max(0, Math.min(MAX_OFFSET, dragOriginX.get() + e.translationX));
          translateX.set(clampedX);
          const nextIdx = Math.max(
            0,
            Math.min(TAB_ITEMS.length - 1, Math.round(clampedX / ITEM_WIDTH)),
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
              ? withTiming(targetIdx * ITEM_WIDTH, { duration: 140 })
              : withSpring(targetIdx * ITEM_WIDTH, SPRING_JELLY_PRESS),
          );
          pillScaleX.set(reducedMotion ? 1 : withSpring(1, SPRING_JELLY_PRESS));
          pillScaleY.set(reducedMotion ? 1 : withSpring(1, SPRING_JELLY_PRESS));
          scheduleOnRN(commitTabByIndex, targetIdx);
        })
        .onFinalize((_, success) => {
          if (!success) {
            translateX.set(
              reducedMotion
                ? withTiming(activeIndex * ITEM_WIDTH, { duration: 140 })
                : withSpring(activeIndex * ITEM_WIDTH, SPRING_JELLY_PRESS),
            );
            pillScaleX.set(reducedMotion ? 1 : withSpring(1, SPRING_JELLY_PRESS));
            pillScaleY.set(reducedMotion ? 1 : withSpring(1, SPRING_JELLY_PRESS));
          }
        }),
    [
      activeIndex,
      commitTabByIndex,
      dragOriginX,
      fireSelectionHaptic,
      hoveredIndex,
      pillScaleX,
      pillScaleY,
      reducedMotion,
      translateX,
    ],
  );

  const indicatorStyle = useAnimatedStyle(() => ({
    transform: [
      { translateX: translateX.value },
      { scaleX: pillScaleX.value },
      { scaleY: pillScaleY.value },
    ],
  }));

  const bottomOffset = Math.max(insets.bottom, 10) + 10;

  return (
    <View
      pointerEvents="box-none"
      style={[styles.dockWrapper, { bottom: bottomOffset }]}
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
                { backgroundColor: palette.accentSoft },
                indicatorStyle,
              ]}
            />

            {TAB_ITEMS.map((item) => {
              const isFocused = item.key === activeTab;
              const tint = isFocused ? palette.accent : palette.textSecondary;

              return (
                <Pressable
                  key={item.key}
                  accessibilityRole="button"
                  accessibilityState={isFocused ? { selected: true } : {}}
                  onPress={() => {
                    if (!isFocused) {
                      hapticSegment();
                      onSelect(item.key);
                    } else {
                      hapticTap();
                    }
                  }}
                  style={styles.tabItem}
                >
                  <View style={styles.iconBox}>
                    <AppIcon
                      name={isFocused ? item.activeIcon : item.icon}
                      size={21}
                      color={tint}
                    />
                    {item.key === 'index' && totalUnread > 0 ? (
                      <View style={[styles.badge, { backgroundColor: palette.danger }]}>
                        <Text style={styles.badgeText}>
                          {totalUnread > 99 ? '99+' : totalUnread}
                        </Text>
                      </View>
                    ) : null}
                  </View>
                  <Text
                    style={[
                      styles.label,
                      {
                        color: tint,
                        fontWeight: isFocused ? '600' : '500',
                      },
                    ]}
                  >
                    {t(item.label)}
                  </Text>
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
    width: ITEM_WIDTH,
    height: TAB_HEIGHT,
    borderRadius: ACTIVE_PILL_RADIUS,
    overflow: 'hidden',
  },
  tabItem: {
    width: ITEM_WIDTH,
    height: TAB_HEIGHT,
    alignItems: 'center',
    justifyContent: 'center',
    gap: 2,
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
  badgeText: {
    color: '#FFFFFF',
    fontSize: 10,
    fontWeight: '700',
    ...Typography.tabular,
  },
  label: {
    fontSize: 11,
  },
});
