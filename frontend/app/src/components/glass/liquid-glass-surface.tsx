import { BlurView } from 'expo-blur';
import { GlassView, isLiquidGlassAvailable } from 'expo-glass-effect';
import type { ReactNode } from 'react';
import { Platform, StyleSheet, View, type StyleProp, type ViewStyle } from 'react-native';
import { useGlassTarget } from '@/components/glass/glass-stage';
import { useAppTheme } from '@/theme/theme-provider';
import { PALETTES, Radii } from '@/theme/tokens';

export type GlassVariant = 'island' | 'bento' | 'chip' | 'sheet';

interface LiquidGlassSurfaceProps {
  variant?: GlassVariant;
  radius?: number;
  interactive?: boolean;
  /** 仅悬浮于 BlurTargetView 之上（即 overlay 层）时开启实时背景模糊；普通内容卡走无边框纯净实体卡 */
  floating?: boolean;
  /** 沉浸式深色舞台（如云桌面 HUD）强制使用深色液态玻璃 */
  tone?: 'auto' | 'dark';
  style?: StyleProp<ViewStyle>;
  contentStyle?: StyleProp<ViewStyle>;
  children: ReactNode;
}

const VARIANT_DEFAULTS: Record<GlassVariant, { radius: number; intensity: number }> = {
  island: { radius: Radii.island, intensity: 46 },
  bento: { radius: Radii.card, intensity: 0 },
  chip: { radius: Radii.pill, intensity: 36 },
  sheet: { radius: Radii.modal, intensity: 52 },
};

export function LiquidGlassSurface({
  variant = 'bento',
  radius,
  interactive = false,
  floating = false,
  tone = 'auto',
  style,
  contentStyle,
  children,
}: LiquidGlassSurfaceProps) {
  const { palette: themePalette, mode: themeMode } = useAppTheme();
  const palette = tone === 'dark' ? PALETTES.dark : themePalette;
  const mode = tone === 'dark' ? 'dark' : themeMode;
  const blurTarget = useGlassTarget();
  const preset = VARIANT_DEFAULTS[variant];
  const borderRadius = radius ?? preset.radius;

  // 非悬浮的普通 Bento 卡片：无边框纯净苹果实体卡片层（靠画布与卡片色阶差建立层级）
  if (!floating && variant === 'bento') {
    return (
      <View
        style={[
          styles.solidCard,
          {
            borderRadius,
            backgroundColor: palette.cardSurface,
          },
          style,
          contentStyle,
        ]}
      >
        {children}
      </View>
    );
  }

  const boxShadow = variant === 'sheet' ? palette.sheetShadow : palette.islandShadow;

  // iOS 26+ 悬浮岛屿自动升级为原生 Liquid Glass（无边框）
  if (Platform.OS === 'ios' && floating && isLiquidGlassAvailable()) {
    return (
      <GlassView
        glassEffectStyle="regular"
        isInteractive={interactive}
        style={[
          {
            borderRadius,
            boxShadow,
          },
          style,
        ]}
      >
        <View style={[styles.clipLayer, { borderRadius }, contentStyle]}>{children}</View>
      </GlassView>
    );
  }

  const tintColor =
    variant === 'sheet' ? palette.glassSheetTint : palette.glassIslandTint;

  const canAndroidBlur = Platform.OS === 'android' && floating && blurTarget != null;

  // 无边框悬浮岛屿：外层承载柔和弥散阴影，内层负责圆角裁切与实时毛玻璃折射
  return (
    <View
      style={[
        {
          borderRadius,
          boxShadow,
        },
        style,
      ]}
    >
      <View style={[styles.clipLayer, { borderRadius }]}>
        {canAndroidBlur ? (
          <BlurView
            blurTarget={blurTarget}
            blurMethod="dimezisBlurViewSdk31Plus"
            intensity={preset.intensity}
            blurReductionFactor={4}
            tint={mode === 'dark' ? 'dark' : 'light'}
            style={StyleSheet.absoluteFill}
          />
        ) : Platform.OS === 'ios' && floating ? (
          <BlurView
            intensity={preset.intensity}
            tint={mode === 'dark' ? 'systemChromeMaterialDark' : 'systemChromeMaterialLight'}
            style={StyleSheet.absoluteFill}
          />
        ) : null}

        <View
          pointerEvents="none"
          style={[StyleSheet.absoluteFill, { backgroundColor: tintColor }]}
        />

        <View style={[styles.contentLayer, contentStyle]}>{children}</View>
      </View>
    </View>
  );
}

const styles = StyleSheet.create({
  solidCard: {
    overflow: 'hidden',
  },
  clipLayer: {
    overflow: 'hidden',
  },
  contentLayer: {
    position: 'relative',
  },
});
