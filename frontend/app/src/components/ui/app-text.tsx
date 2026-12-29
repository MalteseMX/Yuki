import type { ComponentRef, Ref } from 'react';
import {
  Platform,
  StyleSheet,
  Text as RNText,
  TextInput as RNTextInput,
  type StyleProp,
  type TextInputProps,
  type TextProps,
  type TextStyle,
} from 'react-native';

const ANDROID_REGULAR: TextStyle = {
  fontFamily: 'sans-serif',
  fontWeight: 'normal',
  includeFontPadding: false,
};

const ANDROID_MEDIUM: TextStyle = {
  fontFamily: 'sans-serif-medium',
  fontWeight: 'normal',
  includeFontPadding: false,
};

const ANDROID_BOLD: TextStyle = {
  fontFamily: 'sans-serif',
  fontWeight: 'bold',
  includeFontPadding: false,
};

const ANDROID_CUSTOM_FONT_PAD: TextStyle = {
  includeFontPadding: false,
};

function resolveAndroidFontPatch(style: StyleProp<TextStyle>): TextStyle {
  const flat = StyleSheet.flatten(style);
  if (flat?.fontFamily) {
    return ANDROID_CUSTOM_FONT_PAD;
  }
  const w = flat?.fontWeight;
  if (w === '500' || w === '600' || w === 500 || w === 600) {
    return ANDROID_MEDIUM;
  }
  if (
    w === 'bold' ||
    w === '700' ||
    w === '800' ||
    w === '900' ||
    w === 700 ||
    w === 800 ||
    w === 900
  ) {
    return ANDROID_BOLD;
  }
  return ANDROID_REGULAR;
}

const OMITTED_ANDROID_INPUT_KEYS = new Set([
  'lineHeight',
  'padding',
  'paddingHorizontal',
  'paddingVertical',
  'paddingStart',
  'paddingEnd',
]);

function buildAndroidInputStyle(style: StyleProp<TextStyle>): TextStyle {
  const flat: TextStyle = StyleSheet.flatten(style) ?? {};
  const next: Record<string, unknown> = {};
  for (const [key, value] of Object.entries(flat)) {
    if (!OMITTED_ANDROID_INPUT_KEYS.has(key)) {
      next[key] = value;
    }
  }

  const pad = typeof flat.padding === 'number' ? flat.padding : 0;
  const padH = typeof flat.paddingHorizontal === 'number' ? flat.paddingHorizontal : pad;
  const padV = typeof flat.paddingVertical === 'number' ? flat.paddingVertical : pad;

  return {
    ...(next as TextStyle),
    ...resolveAndroidFontPatch(flat),
    paddingTop: flat.paddingTop ?? padV,
    paddingBottom: flat.paddingBottom ?? padV,
    paddingLeft: flat.paddingLeft ?? flat.paddingStart ?? padH,
    paddingRight: flat.paddingRight ?? flat.paddingEnd ?? padH,
  };
}

/**
 * Unified cross-platform text primitive:
 * - Fixes Android HyperOS / MIUI font measurement mismatches via explicit sans-serif typeface mapping.
 * - Preserves full Dynamic Type / accessibility text scaling (no global maxFontSizeMultiplier clamp;
 *   only tight chrome labels pass an explicit cap when necessary).
 */
export function AppText({
  style,
  textBreakStrategy,
  maxFontSizeMultiplier,
  ...rest
}: TextProps) {
  if (Platform.OS === 'android') {
    const patch = resolveAndroidFontPatch(style);
    return (
      <RNText
        {...rest}
        textBreakStrategy={textBreakStrategy ?? 'simple'}
        maxFontSizeMultiplier={maxFontSizeMultiplier}
        style={[style, patch]}
      />
    );
  }

  return (
    <RNText
      {...rest}
      textBreakStrategy={textBreakStrategy}
      maxFontSizeMultiplier={maxFontSizeMultiplier}
      style={style}
    />
  );
}

export type AppTextInputHandle = ComponentRef<typeof RNTextInput>;

export interface AppTextInputProps extends Omit<TextInputProps, 'ref'> {
  ref?: Ref<AppTextInputHandle>;
}

/**
 * Unified cross-platform text input primitive supporting full system Dynamic Type scaling.
 */
export function AppTextInput({
  ref,
  style,
  multiline,
  textAlignVertical,
  textBreakStrategy,
  maxFontSizeMultiplier,
  underlineColorAndroid,
  ...rest
}: AppTextInputProps) {
  if (Platform.OS === 'android') {
    return (
      <RNTextInput
        ref={ref}
        {...rest}
        multiline={multiline}
        underlineColorAndroid={underlineColorAndroid ?? 'transparent'}
        textAlignVertical={textAlignVertical ?? (multiline ? 'top' : 'center')}
        textBreakStrategy={textBreakStrategy ?? 'simple'}
        maxFontSizeMultiplier={maxFontSizeMultiplier}
        style={buildAndroidInputStyle(style)}
      />
    );
  }

  return (
    <RNTextInput
      ref={ref}
      {...rest}
      multiline={multiline}
      textAlignVertical={textAlignVertical}
      textBreakStrategy={textBreakStrategy}
      maxFontSizeMultiplier={maxFontSizeMultiplier}
      style={style}
    />
  );
}

export const ANDROID_INPUT_FONT_STYLE: TextStyle | undefined = Platform.select({
  android: ANDROID_REGULAR,
  default: undefined,
});
