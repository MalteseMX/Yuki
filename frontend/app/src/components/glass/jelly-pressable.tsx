import type { ReactNode } from 'react';
import {
  Pressable,
  type GestureResponderEvent,
  type PressableProps,
  type StyleProp,
  type ViewStyle,
} from 'react-native';
import Animated, {
  useAnimatedStyle,
  useReducedMotion,
  useSharedValue,
  withSpring,
  withTiming,
} from 'react-native-reanimated';
import { hapticConfirm, hapticLongPress, hapticTap } from '@/lib/haptics';
import { SPRING_JELLY_PRESS, SPRING_JELLY_SQUISH } from '@/theme/motion';

const AnimatedPressable = Animated.createAnimatedComponent(Pressable);

interface JellyPressableProps
  extends Pick<PressableProps, 'accessibilityLabel' | 'accessibilityRole' | 'accessibilityState'> {
  children: ReactNode;
  onPress?: (event: GestureResponderEvent) => void;
  onLongPress?: (event: GestureResponderEvent) => void;
  disabled?: boolean;
  /** Compact circular buttons use a subtle 0.94 scale; cards/rows use 0.97 uniform press (matches Web .yuki-pressable) */
  compact?: boolean;
  haptic?: 'light' | 'medium' | 'none';
  style?: StyleProp<ViewStyle>;
  hitSlop?: number;
}

export function JellyPressable({
  children,
  onPress,
  onLongPress,
  disabled = false,
  compact = false,
  haptic = 'none',
  style,
  hitSlop,
  accessibilityLabel,
  accessibilityRole,
  accessibilityState,
}: JellyPressableProps) {
  const reducedMotion = useReducedMotion();
  const scale = useSharedValue(1);
  const opacity = useSharedValue(1);

  const animatedStyle = useAnimatedStyle(() => ({
    transform: [{ scale: scale.value }],
    opacity: opacity.value,
  }));

  const triggerHaptic = () => {
    if (haptic === 'none') return;
    if (haptic === 'medium') {
      hapticConfirm();
    } else {
      hapticTap();
    }
  };

  const handlePressIn = () => {
    if (disabled) return;
    opacity.set(withTiming(0.86, { duration: 100 }));
    if (reducedMotion) return;
    scale.set(withSpring(compact ? 0.94 : 0.97, SPRING_JELLY_SQUISH));
  };

  const handlePressOut = () => {
    opacity.set(withTiming(1, { duration: 130 }));
    if (reducedMotion) return;
    scale.set(withSpring(1, SPRING_JELLY_PRESS));
  };

  const handlePress = (event: GestureResponderEvent) => {
    if (disabled) return;
    triggerHaptic();
    onPress?.(event);
  };

  const handleLongPress = (event: GestureResponderEvent) => {
    if (disabled || !onLongPress) return;
    hapticLongPress();
    onLongPress(event);
  };

  return (
    <AnimatedPressable
      accessibilityLabel={accessibilityLabel}
      accessibilityRole={accessibilityRole ?? (onPress || onLongPress ? 'button' : undefined)}
      accessibilityState={accessibilityState}
      disabled={disabled}
      hitSlop={hitSlop}
      onPressIn={handlePressIn}
      onPressOut={handlePressOut}
      onPress={handlePress}
      onLongPress={onLongPress ? handleLongPress : undefined}
      style={[animatedStyle, disabled ? { opacity: 0.48 } : null, style]}
    >
      {children}
    </AnimatedPressable>
  );
}
