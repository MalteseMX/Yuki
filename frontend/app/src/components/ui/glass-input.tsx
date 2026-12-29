import { useEffect, useState, type ReactNode, type Ref } from 'react';
import {
  StyleSheet,
  View,
  type LayoutChangeEvent,
} from 'react-native';
import Animated, {
  useAnimatedStyle,
  useReducedMotion,
  useSharedValue,
  withSpring,
  withTiming,
} from 'react-native-reanimated';
import { JellyPressable } from '@/components/glass/jelly-pressable';
import { AppIcon, type AppIconName } from '@/components/ui/app-icon';
import {
  AppText as Text,
  AppTextInput,
  type AppTextInputHandle,
  type AppTextInputProps,
} from '@/components/ui/app-text';
import { hapticSegment } from '@/lib/haptics';
import { SPRING_JELLY_PRESS } from '@/theme/motion';
import { useAppTheme } from '@/theme/theme-provider';
import { concentric, Radii } from '@/theme/tokens';

const DEFAULT_MODAL_FIELD_RADIUS = concentric(Radii.modal, 16);
const DEFAULT_SEGMENT_OUTER_RADIUS = concentric(Radii.card, 14);
const SEGMENT_PAD = 3;
const SEGMENT_GAP = 3;
const SEGMENT_HEIGHT = 34;

interface GroupedInputRowProps extends AppTextInputProps {
  label?: string;
  icon?: AppIconName;
  isLast?: boolean;
  inputRef?: Ref<AppTextInputHandle>;
  rightAccessory?: ReactNode;
}

/**
 * 苹果风扁平表单行：
 * 放置在单层 BentoCard(padding={0}) 内，不画生硬分割线，也不套嵌套卡片，
 * 依靠清晰的标签/输入排版层级与舒适纵向留白自然分隔。
 */
export function GroupedInputRow({
  label,
  icon,
  isLast = false,
  inputRef,
  rightAccessory,
  style,
  multiline,
  ...rest
}: GroupedInputRowProps) {
  const { palette } = useAppTheme();

  return (
    <View style={styles.groupedWrap}>
      <View
        style={[
          styles.groupedRow,
          multiline ? styles.groupedRowMultiline : null,
          isLast ? styles.groupedRowLast : null,
        ]}
      >
        {label ? (
          <Text style={[styles.groupedLabel, { color: palette.textSecondary }]}>{label}</Text>
        ) : null}
        <View style={[styles.groupedFieldLine, multiline ? styles.groupedFieldTop : null]}>
          {icon ? (
            <View style={multiline ? styles.iconTop : undefined}>
              <AppIcon name={icon} size={18} color={palette.textTertiary} />
            </View>
          ) : null}
          <AppTextInput
            ref={inputRef}
            placeholderTextColor={palette.textTertiary}
            multiline={multiline}
            textAlignVertical={multiline ? 'top' : 'center'}
            style={[
              styles.input,
              multiline ? styles.inputMultiline : styles.groupedInputSingle,
              { color: palette.text },
              style,
            ]}
            {...rest}
          />
          {rightAccessory}
        </View>
      </View>
    </View>
  );
}

interface GlassInputProps extends AppTextInputProps {
  label?: string;
  icon?: AppIconName;
  /** 同心圆角：位于 GlassModal(R=28, pad=16) 中时默认为 12 */
  radius?: number;
}

/**
 * 弹窗/独立场景使用的无描边轻量输入框（杜绝“框中套框”）。
 */
export function GlassInput({
  label,
  icon,
  radius = DEFAULT_MODAL_FIELD_RADIUS,
  style,
  multiline,
  ...rest
}: GlassInputProps) {
  const { palette } = useAppTheme();

  return (
    <View style={styles.fieldWrap}>
      {label ? (
        <Text style={[styles.label, { color: palette.textSecondary }]}>{label}</Text>
      ) : null}
      <View
        style={[
          styles.inputBox,
          multiline ? styles.inputBoxMultiline : null,
          {
            backgroundColor: palette.fillSecondary,
            borderRadius: radius,
          },
        ]}
      >
        {icon ? <AppIcon name={icon} size={18} color={palette.textTertiary} /> : null}
        <AppTextInput
          placeholderTextColor={palette.textTertiary}
          multiline={multiline}
          textAlignVertical={multiline ? 'top' : 'center'}
          style={[
            styles.input,
            multiline ? styles.inputMultiline : styles.glassInputSingle,
            { color: palette.text },
            style,
          ]}
          {...rest}
        />
      </View>
    </View>
  );
}

interface SegmentedOption<T extends string> {
  value: T;
  label: string;
}

interface SegmentedPillsProps<T extends string> {
  options: readonly SegmentedOption<T>[];
  value: T;
  onChange: (next: T) => void;
  /** 外槽圆角，应严格由外层容器 concentric(R_outer, pad) 传入，默认 10 */
  outerRadius?: number;
}

export function SegmentedPills<T extends string>({
  options,
  value,
  onChange,
  outerRadius = DEFAULT_SEGMENT_OUTER_RADIUS,
}: SegmentedPillsProps<T>) {
  const { palette } = useAppTheme();
  const reducedMotion = useReducedMotion();
  const innerRadius = concentric(outerRadius, SEGMENT_PAD);

  const [trackWidth, setTrackWidth] = useState(0);
  const activeIndex = Math.max(
    0,
    options.findIndex((o) => o.value === value),
  );

  const count = Math.max(1, options.length);
  const itemWidth =
    trackWidth > 0
      ? (trackWidth - SEGMENT_PAD * 2 - SEGMENT_GAP * (count - 1)) / count
      : 0;

  const translateX = useSharedValue(0);
  const initialized = useSharedValue(false);

  useEffect(() => {
    if (itemWidth <= 0) return;
    const targetX = activeIndex * (itemWidth + SEGMENT_GAP);
    if (!initialized.get()) {
      translateX.set(targetX);
      initialized.set(true);
    } else if (reducedMotion) {
      translateX.set(withTiming(targetX, { duration: 120 }));
    } else {
      translateX.set(withSpring(targetX, SPRING_JELLY_PRESS));
    }
  }, [activeIndex, itemWidth, initialized, reducedMotion, translateX]);

  const thumbStyle = useAnimatedStyle(() => ({
    transform: [{ translateX: translateX.get() }],
  }));

  const handleLayout = (e: LayoutChangeEvent) => {
    const w = e.nativeEvent.layout.width;
    if (w > 0 && Math.abs(w - trackWidth) > 0.5) {
      setTrackWidth(w);
    }
  };

  return (
    <View
      onLayout={handleLayout}
      style={[
        styles.segmentWrap,
        {
          backgroundColor: palette.fillSubtle,
          borderRadius: outerRadius,
        },
      ]}
    >
      {/* 持久单滑块（始终持有圆角与背景色，彻底杜绝 Android Fabric 动态切换背景色变方形 Bug） */}
      {itemWidth > 0 ? (
        <Animated.View
          pointerEvents="none"
          collapsable={false}
          style={[
            styles.segmentThumb,
            {
              width: itemWidth,
              borderRadius: innerRadius,
              backgroundColor: palette.cardSurface,
            },
            thumbStyle,
          ]}
        />
      ) : null}

      {options.map((opt) => {
        const active = opt.value === value;
        return (
          <JellyPressable
            key={opt.value}
            haptic="none"
            onPress={() => {
              if (!active) {
                hapticSegment();
                onChange(opt.value);
              }
            }}
            style={styles.segmentFlex}
          >
            <View style={styles.segmentItem}>
              <Text
                style={[
                  styles.segmentText,
                  {
                    color: active ? palette.text : palette.textSecondary,
                    fontWeight: active ? '600' : '500',
                  },
                ]}
              >
                {opt.label}
              </Text>
            </View>
          </JellyPressable>
        );
      })}
    </View>
  );
}

const styles = StyleSheet.create({
  groupedWrap: {
    width: '100%',
  },
  groupedRow: {
    paddingHorizontal: 16,
    paddingTop: 14,
    paddingBottom: 12,
    gap: 5,
  },
  groupedRowMultiline: {
    paddingTop: 14,
    paddingBottom: 14,
  },
  groupedRowLast: {
    paddingBottom: 16,
  },
  groupedLabel: {
    fontSize: 12,
    fontWeight: '600',
  },
  groupedFieldLine: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 10,
    minHeight: 32,
  },
  groupedFieldTop: {
    alignItems: 'flex-start',
  },
  iconTop: {
    marginTop: 2,
  },
  fieldWrap: {
    gap: 6,
  },
  label: {
    fontSize: 13,
    fontWeight: '600',
    marginLeft: 2,
  },
  inputBox: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 10,
    minHeight: 46,
    paddingHorizontal: 14,
    overflow: 'hidden',
  },
  inputBoxMultiline: {
    alignItems: 'flex-start',
    paddingVertical: 12,
  },
  input: {
    flex: 1,
    fontSize: 15.5,
    paddingVertical: 0,
    paddingHorizontal: 0,
  },
  groupedInputSingle: {
    minHeight: 32,
  },
  glassInputSingle: {
    minHeight: 46,
  },
  inputMultiline: {
    minHeight: 84,
    lineHeight: 22,
  },
  segmentWrap: {
    flexDirection: 'row',
    padding: SEGMENT_PAD,
    gap: SEGMENT_GAP,
    overflow: 'hidden',
    position: 'relative',
  },
  segmentThumb: {
    position: 'absolute',
    left: SEGMENT_PAD,
    top: SEGMENT_PAD,
    height: SEGMENT_HEIGHT,
    overflow: 'hidden',
  },
  segmentFlex: {
    flex: 1,
  },
  segmentItem: {
    minHeight: SEGMENT_HEIGHT,
    alignItems: 'center',
    justifyContent: 'center',
    paddingHorizontal: 4,
    paddingVertical: 4,
  },
  segmentText: {
    fontSize: 12.5,
  },
});
