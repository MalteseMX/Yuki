import { createContext, useContext, useEffect, useMemo, type ReactNode } from 'react';
import { Keyboard, Platform, type StyleProp, type ViewStyle } from 'react-native';
import Animated, {
  useAnimatedKeyboard,
  useAnimatedStyle,
  useDerivedValue,
  useSharedValue,
  withTiming,
  type SharedValue,
} from 'react-native-reanimated';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

interface ImeContextValue {
  /** 实时输入法高度（DIP，从屏幕最底边算起，含系统导航栏高度，闭合时为 0） */
  height: SharedValue<number>;
}

const ImeContext = createContext<ImeContextValue | null>(null);

/**
 * 全局输入法高度跟踪器（挂载在 RootLayout，仅订阅一次原生 WindowInsetsAnimationCompat）。
 *
 * 在 Android Edge-to-Edge 模式下，优先通过 Reanimated `useAnimatedKeyboard`
 * 在 UI 线程逐帧跟踪系统 IME 动画（60/120fps 无卡顿），同时保留 RN `Keyboard`
 * 事件兜底以兼容跳过 WindowInsets 动画的第三方输入法。
 */
export function ImeProvider({ children }: { children: ReactNode }) {
  const insets = useSafeAreaInsets();
  const keyboard = useAnimatedKeyboard({
    isStatusBarTranslucentAndroid: true,
    isNavigationBarTranslucentAndroid: true,
  });
  const fallbackHeight = useSharedValue(0);

  useEffect(() => {
    if (Platform.OS === 'web') return;

    const showEvent = Platform.OS === 'ios' ? 'keyboardWillShow' : 'keyboardDidShow';
    const hideEvent = Platform.OS === 'ios' ? 'keyboardWillHide' : 'keyboardDidHide';

    const showSub = Keyboard.addListener(showEvent, (e) => {
      const reported = e.endCoordinates?.height ?? 0;
      if (reported <= 0) return;
      // 若原生 WindowInsetsAnimation 已实时报告高度，则不启用兜底值避免冲突
      if (keyboard.height.get() > 0) {
        fallbackHeight.set(0);
        return;
      }
      // ReactRootView 在 Android 上报的高度已扣除底部系统栏，补回 insets.bottom 以对齐坐标系
      const normalized = Platform.OS === 'android' ? reported + insets.bottom : reported;
      fallbackHeight.set(withTiming(normalized, { duration: 180 }));
    });

    const hideSub = Keyboard.addListener(hideEvent, () => {
      fallbackHeight.set(withTiming(0, { duration: 160 }));
    });

    return () => {
      showSub.remove();
      hideSub.remove();
    };
  }, [fallbackHeight, insets.bottom, keyboard.height]);

  const height = useDerivedValue(() => {
    const live = keyboard.height.get();
    if (live > 0) return live;
    return fallbackHeight.get();
  });

  const value = useMemo<ImeContextValue>(() => ({ height }), [height]);

  return <ImeContext.Provider value={value}>{children}</ImeContext.Provider>;
}

export function useIme(): ImeContextValue {
  const ctx = useContext(ImeContext);
  if (!ctx) {
    throw new Error('useIme must be used inside ImeProvider');
  }
  return ctx;
}

interface ImeAwareViewProps {
  children: ReactNode;
  style?: StyleProp<ViewStyle>;
  /** 键盘展开时在输入法上方额外留出的呼吸距离（默认 0） */
  extraOffset?: number;
}

/**
 * 表单页通用 IME 避让容器：替代在 Android Edge-to-Edge 下失效的 KeyboardAvoidingView。
 * 随输入法逐帧平滑收缩底部内边距，确保焦点输入框与提交按钮始终位于输入法上方。
 */
export function ImeAwareView({ children, style, extraOffset = 0 }: ImeAwareViewProps) {
  const insets = useSafeAreaInsets();
  const { height } = useIme();
  const restBottom = Math.max(insets.bottom, 0);

  const animatedStyle = useAnimatedStyle(() => {
    const kb = height.get();
    if (kb <= 0) {
      return { paddingBottom: 0 };
    }
    return {
      paddingBottom: Math.max(0, kb - restBottom) + extraOffset,
    };
  });

  return <Animated.View style={[style, animatedStyle]}>{children}</Animated.View>;
}
