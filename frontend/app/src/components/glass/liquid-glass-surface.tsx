import { BlurView } from 'expo-blur';
import { GlassView, isLiquidGlassAvailable } from 'expo-glass-effect';
import type { ReactNode } from 'react';
import { Platform, StyleSheet, View, type StyleProp, type ViewStyle } from 'react-native';
import { useAppTheme } from '@/theme/theme-provider';
import { PALETTES, Radii } from '@/theme/tokens';

export type GlassVariant = 'island' | 'bento' | 'chip' | 'sheet';

interface LiquidGlassSurfaceProps {
  variant?: GlassVariant;
  radius?: number;
  interactive?: boolean;
  /** Floating overlay surfaces only; content cards remain opaque borderless Bento surfaces */
  floating?: boolean;
  /** Immersive dark stage (e.g. cloud browser HUD) forces dark glass tone */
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
  const { palette: themePalette, mode: themeMode, reduceTransparency } = useAppTheme();
  const palette = tone === 'dark' ? PALETTES.dark : themePalette;
  const mode = tone === 'dark' ? 'dark' : themeMode;
  const preset = VARIANT_DEFAULTS[variant];
  const borderRadius = radius ?? preset.radius;

  // Content layer: pure opaque borderless card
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
  const rimStyle = {
    borderWidth: StyleSheet.hairlineWidth,
    borderColor: palette.glassRim,
  };

  // Accessibility: Reduce Transparency always gets an opaque, high-legibility surface
  if (reduceTransparency) {
    return (
      <View
        style={[
          {
            borderRadius,
            boxShadow,
            backgroundColor: palette.cardSurface,
          },
          rimStyle,
          style,
        ]}
      >
        <View style={[styles.clipLayer, { borderRadius }, contentStyle]}>{children}</View>
      </View>
    );
  }

  // iOS 26+ floating islands adopt native Liquid Glass automatically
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

  // Android avoids expensive real-time BlurView over scrolling lists per Apple HIG cross-platform notes,
  // using a crisp high-opacity floating pill with subtle rim + diffused shadow matching Web.
  const tintColor =
    Platform.OS === 'android'
      ? variant === 'sheet'
        ? palette.cardSurface
        : mode === 'dark'
          ? 'rgba(36, 36, 40, 0.95)'
          : 'rgba(255, 255, 255, 0.94)'
      : variant === 'sheet'
        ? palette.glassSheetTint
        : palette.glassIslandTint;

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
      <View style={[styles.clipLayer, { borderRadius }, rimStyle]}>
        {Platform.OS === 'ios' && floating ? (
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
