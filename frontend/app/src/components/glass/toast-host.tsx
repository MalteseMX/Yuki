import { useEffect, useRef, useState } from 'react';
import { StyleSheet, View } from 'react-native';
import Animated, { FadeInUp, FadeOutUp, useReducedMotion } from 'react-native-reanimated';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { LiquidGlassSurface } from '@/components/glass/liquid-glass-surface';
import { AppText as Text } from '@/components/ui/app-text';
import { useAppTheme } from '@/theme/theme-provider';
import { Radii } from '@/theme/tokens';

export type ToastTone = 'default' | 'error' | 'success';

interface ToastPayload {
  id: number;
  message: string;
  tone: ToastTone;
  durationMs: number;
}

type ToastListener = (payload: ToastPayload) => void;

const listeners = new Set<ToastListener>();
let nextToastId = 1;

export function showAppToast(message: string, tone: ToastTone = 'default', durationMs = 2600): void {
  const trimmed = message.trim();
  if (!trimmed) return;
  const payload: ToastPayload = {
    id: nextToastId++,
    message: trimmed,
    tone,
    durationMs,
  };
  for (const listener of listeners) {
    listener(payload);
  }
}

export function ToastHost() {
  const { palette } = useAppTheme();
  const insets = useSafeAreaInsets();
  const reducedMotion = useReducedMotion();
  const [toast, setToast] = useState<ToastPayload | null>(null);
  const timerRef = useRef<ReturnType<typeof setTimeout> | null>(null);

  useEffect(() => {
    const onToast: ToastListener = (payload) => {
      setToast(payload);
      if (timerRef.current) clearTimeout(timerRef.current);
      timerRef.current = setTimeout(() => {
        setToast((cur) => (cur?.id === payload.id ? null : cur));
      }, payload.durationMs);
    };
    listeners.add(onToast);
    return () => {
      listeners.delete(onToast);
      if (timerRef.current) clearTimeout(timerRef.current);
    };
  }, []);

  if (!toast) return null;

  const textColor =
    toast.tone === 'error'
      ? palette.danger
      : toast.tone === 'success'
        ? palette.success
        : palette.text;

  return (
    <View
      pointerEvents="none"
      style={[styles.container, { top: Math.max(insets.top + 12, 24) }]}
    >
      <Animated.View
        key={toast.id}
        entering={reducedMotion ? undefined : FadeInUp.duration(180)}
        exiting={reducedMotion ? undefined : FadeOutUp.duration(150)}
      >
        <LiquidGlassSurface
          variant="chip"
          radius={Radii.pill}
          floating
          contentStyle={styles.pill}
        >
          <Text numberOfLines={3} style={[styles.text, { color: textColor }]}>
            {toast.message}
          </Text>
        </LiquidGlassSurface>
      </Animated.View>
    </View>
  );
}

const styles = StyleSheet.create({
  container: {
    position: 'absolute',
    left: 20,
    right: 20,
    alignItems: 'center',
    zIndex: 1100,
    elevation: 1100,
  },
  pill: {
    paddingHorizontal: 16,
    paddingVertical: 10,
    maxWidth: 360,
  },
  text: {
    fontSize: 13.5,
    fontWeight: '600',
    textAlign: 'center',
    lineHeight: 19,
  },
});
