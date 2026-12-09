import { useCallback, useEffect, useMemo, useState } from 'react';
import { Pressable, StyleSheet, View } from 'react-native';
import { Gesture, GestureDetector } from 'react-native-gesture-handler';
import Animated, {
  useAnimatedStyle,
  useReducedMotion,
  useSharedValue,
  withSpring,
  withTiming,
} from 'react-native-reanimated';
import { scheduleOnRN } from 'react-native-worklets';
import { JellyPressable } from '@/components/glass/jelly-pressable';
import { AppText as Text } from '@/components/ui/app-text';
import { hapticSegment, hapticWheelTick } from '@/lib/haptics';
import { SPRING_WHEEL } from '@/theme/motion';
import { useAppTheme } from '@/theme/theme-provider';
import { concentric, Radii, Typography } from '@/theme/tokens';
import { useAppTranslation } from '@/lib/i18n/provider';

const ITEM_HEIGHT = 42;
const VISIBLE_ROWS = 5;
const VIEWPORT_HEIGHT = ITEM_HEIGHT * VISIBLE_ROWS;
const CENTER_PAD = ITEM_HEIGHT * 2;
const HIGHLIGHT_RADIUS = concentric(Radii.card, 14);

const HOURS = Array.from({ length: 24 }, (_, i) => i);
const MINUTES = Array.from({ length: 60 }, (_, i) => i);

const QUICK_TIMES: readonly { label: string; hour: number; minute: number }[] = [
  { label: '08:00', hour: 8, minute: 0 },
  { label: '09:00', hour: 9, minute: 0 },
  { label: '12:00', hour: 12, minute: 0 },
  { label: '18:00', hour: 18, minute: 0 },
  { label: '21:00', hour: 21, minute: 0 },
];

interface WheelColumnProps {
  values: readonly number[];
  value: number;
  unitLabel: string;
  onChange: (next: number) => void;
}

function WheelColumn({ values, value, unitLabel, onChange }: WheelColumnProps) {
  const { palette } = useAppTheme();
  const reducedMotion = useReducedMotion();
  const maxIndex = values.length - 1;
  const maxOffset = maxIndex * ITEM_HEIGHT;

  const [draggingIndex, setDraggingIndex] = useState<number | null>(null);
  const offsetY = useSharedValue(value * ITEM_HEIGHT);
  const startOffsetY = useSharedValue(value * ITEM_HEIGHT);
  const lastTick = useSharedValue(value);

  useEffect(() => {
    offsetY.set(
      reducedMotion
        ? withTiming(value * ITEM_HEIGHT, { duration: 120 })
        : withSpring(value * ITEM_HEIGHT, SPRING_WHEEL),
    );
    lastTick.set(value);
  }, [value, reducedMotion, offsetY, lastTick]);

  const handleTick = useCallback((idx: number) => {
    setDraggingIndex(idx);
    hapticWheelTick();
  }, []);

  const commitIndex = useCallback(
    (idx: number) => {
      setDraggingIndex(null);
      onChange(idx);
    },
    [onChange],
  );

  const clearDragging = useCallback(() => {
    setDraggingIndex(null);
  }, []);

  // 原生手势接管纵向滑动，杜绝 Android 外层 ScrollView 抢事件，支持甩动惯性与磁吸刻度
  const panGesture = useMemo(
    () =>
      Gesture.Pan()
        .activeOffsetY([-4, 4])
        .onStart(() => {
          startOffsetY.set(offsetY.get());
        })
        .onUpdate((e) => {
          const raw = startOffsetY.get() - e.translationY;
          const clamped = Math.max(0, Math.min(maxOffset, raw));
          offsetY.set(clamped);
          const idx = Math.max(0, Math.min(maxIndex, Math.round(clamped / ITEM_HEIGHT)));
          if (idx !== lastTick.get()) {
            lastTick.set(idx);
            scheduleOnRN(handleTick, idx);
          }
        })
        .onEnd((e) => {
          const projected = offsetY.get() - e.velocityY * 0.14;
          const clamped = Math.max(0, Math.min(maxOffset, projected));
          const targetIdx = Math.max(0, Math.min(maxIndex, Math.round(clamped / ITEM_HEIGHT)));
          offsetY.set(
            reducedMotion
              ? withTiming(targetIdx * ITEM_HEIGHT, { duration: 120 })
              : withSpring(targetIdx * ITEM_HEIGHT, SPRING_WHEEL),
          );
          if (targetIdx !== lastTick.get()) {
            lastTick.set(targetIdx);
            scheduleOnRN(handleTick, targetIdx);
          }
          scheduleOnRN(commitIndex, targetIdx);
        })
        .onFinalize((_, success) => {
          if (!success) {
            const snapIdx = Math.max(
              0,
              Math.min(maxIndex, Math.round(offsetY.get() / ITEM_HEIGHT)),
            );
            offsetY.set(
              reducedMotion
                ? withTiming(snapIdx * ITEM_HEIGHT, { duration: 120 })
                : withSpring(snapIdx * ITEM_HEIGHT, SPRING_WHEEL),
            );
            scheduleOnRN(clearDragging);
          }
        }),
    [clearDragging, commitIndex, handleTick, lastTick, maxIndex, maxOffset, offsetY, reducedMotion, startOffsetY],
  );

  const trackStyle = useAnimatedStyle(() => ({
    transform: [{ translateY: CENTER_PAD - offsetY.get() }],
  }));

  const activeIdx = draggingIndex ?? value;

  return (
    <View style={styles.columnWrap}>
      <Text style={[styles.columnUnit, { color: palette.textTertiary }]}>{unitLabel}</Text>
      <GestureDetector gesture={panGesture}>
        <View collapsable={false} style={styles.columnViewport}>
          <Animated.View style={trackStyle}>
            {values.map((item) => {
              const dist = Math.abs(item - activeIdx);
              const isSelected = dist === 0;
              const opacity = dist === 0 ? 1 : dist === 1 ? 0.48 : 0.2;
              return (
                <Pressable
                  key={item}
                  onPress={() => {
                    offsetY.set(
                      reducedMotion
                        ? withTiming(item * ITEM_HEIGHT, { duration: 120 })
                        : withSpring(item * ITEM_HEIGHT, SPRING_WHEEL),
                    );
                    lastTick.set(item);
                    hapticSegment();
                    setDraggingIndex(null);
                    onChange(item);
                  }}
                  style={styles.wheelRow}
                >
                  <Text
                    style={[
                      styles.wheelDigit,
                      {
                        color: isSelected ? palette.text : palette.textSecondary,
                        fontSize: isSelected ? 26 : dist === 1 ? 20 : 16,
                        fontWeight: isSelected ? '700' : '500',
                        opacity,
                      },
                    ]}
                  >
                    {String(item).padStart(2, '0')}
                  </Text>
                </Pressable>
              );
            })}
          </Animated.View>
        </View>
      </GestureDetector>
    </View>
  );
}

interface WheelTimePickerProps {
  hour: number;
  minute: number;
  onChange: (nextHour: number, nextMinute: number) => void;
}

export function WheelTimePicker({ hour, minute, onChange }: WheelTimePickerProps) {
  const { t } = useAppTranslation();
  const { palette } = useAppTheme();

  return (
    <View style={styles.wrapper}>
      <View style={styles.drumsStage}>
        {/* 居中高亮指示条 */}
        <View
          pointerEvents="none"
          style={[styles.centerHighlight, { backgroundColor: palette.fillSecondary }]}
        />

        <WheelColumn
          values={HOURS}
          value={hour}
          unitLabel={t('calendar.hour')}
          onChange={(nextH) => onChange(nextH, minute)}
        />

        <View style={styles.colonWrap}>
          <Text style={[styles.colon, { color: palette.text }]}>:</Text>
        </View>

        <WheelColumn
          values={MINUTES}
          value={minute}
          unitLabel={t('calendar.minute')}
          onChange={(nextM) => onChange(hour, nextM)}
        />
      </View>

      {/* 常用整点快捷跳转 */}
      <View style={styles.quickRow}>
        {QUICK_TIMES.map((qt) => {
          const active = hour === qt.hour && minute === qt.minute;
          return (
            <JellyPressable
              key={qt.label}
              compact
              onPress={() => onChange(qt.hour, qt.minute)}
            >
              <View
                key={active ? 'on' : 'off'}
                style={[
                  styles.quickChip,
                  {
                    backgroundColor: active ? palette.accentSoft : palette.fillSecondary,
                  },
                ]}
              >
                <Text
                  style={[
                    styles.quickChipText,
                    { color: active ? palette.accent : palette.textSecondary },
                  ]}
                >
                  {qt.label}
                </Text>
              </View>
            </JellyPressable>
          );
        })}
      </View>
    </View>
  );
}

const styles = StyleSheet.create({
  wrapper: {
    gap: 12,
  },
  drumsStage: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'center',
    position: 'relative',
    paddingTop: 18,
  },
  centerHighlight: {
    position: 'absolute',
    left: 0,
    right: 0,
    top: 18 + CENTER_PAD,
    height: ITEM_HEIGHT,
    borderRadius: HIGHLIGHT_RADIUS,
  },
  columnWrap: {
    flex: 1,
    alignItems: 'center',
  },
  columnUnit: {
    fontSize: 11.5,
    fontWeight: '600',
    marginBottom: 4,
    position: 'absolute',
    top: -18,
  },
  columnViewport: {
    width: '100%',
    height: VIEWPORT_HEIGHT,
    overflow: 'hidden',
  },
  wheelRow: {
    height: ITEM_HEIGHT,
    alignItems: 'center',
    justifyContent: 'center',
  },
  wheelDigit: {
    ...Typography.tabular,
  },
  colonWrap: {
    width: 24,
    height: VIEWPORT_HEIGHT,
    alignItems: 'center',
    justifyContent: 'center',
  },
  colon: {
    fontSize: 24,
    fontWeight: '700',
    marginBottom: 2,
  },
  quickRow: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    gap: 6,
  },
  quickChip: {
    paddingHorizontal: 11,
    paddingVertical: 6,
    borderRadius: 10,
    overflow: 'hidden',
  },
  quickChipText: {
    fontSize: 12,
    fontWeight: '600',
    ...Typography.tabular,
  },
});
