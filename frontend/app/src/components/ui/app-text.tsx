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

/**
 * 为 Android TextInput 构建标准化样式：
 * 1. 显式写入四向 padding，彻底阻止 Fabric `AndroidTextInputComponentDescriptor` 注入原生主题 9-patch 隐形内边距；
 * 2. 剥离 `lineHeight`：RN Android `ReactEditText.setLineHeight` 不调用 `super.setLineHeight()`，仅通过
 *    `CustomLineHeightSpan` 作用在已提交的 Spannable 上，会与 `hint` 及中文 IME 组合态产生行高落差（在 HyperOS MiSans 下
 *    还会触发负 leading 挤压基线导致文字上下偏移）；省略 `lineHeight` 后由原生字体度量统一渲染占位、输入与光标；
 * 3. 结合原生 `styles.xml`（关闭 `elegantTextHeight` / `useLocalePreferredLineHeightForMinimum` / `fallbackLineSpacing`），
 *    保证 `TextLayoutManager` 与 `ReactEditText` 的真实行高严格一致。
 */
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
 * 统一跨平台文本原语（彻底规避小米 HyperOS / MIUI 等国产 ROM 的字体测量异常）：
 *
 * 1. **统一测量与渲染字体族**：RN 0.88 Fabric 在未指定 `fontFamily` 时使用 `Typeface.DEFAULT`
 *    及动态可变字重测量，而 HyperOS / MIUI 绘制阶段应用 MiSans 可变字形与全局字重，导致测得宽度偏窄、
 *    尾部字符被截断或异常换行；显式映射 `sans-serif` / `sans-serif-medium` + `normal`/`bold`，
 *    确保 `TextLayoutManager` 与 `ReactTextView` 通过 `ReactFontManager` 使用完全一致的缓存 `Typeface`。
 * 2. **消除 ROM 纵向留白偏差**：统一 `includeFontPadding: false`，使圆按钮、日历数字与胶囊严格居中。
 * 3. **贪心换行策略**：默认 `textBreakStrategy="simple"`，避免 `highQuality` 与 CJK 可变字宽冲突。
 * 4. **系统字号上限保护**：默认 `maxFontSizeMultiplier={1.2}`，防止系统大字体挤破固定高度胶囊。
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
        maxFontSizeMultiplier={maxFontSizeMultiplier ?? 1.2}
        style={[style, patch]}
      />
    );
  }

  return (
    <RNText
      {...rest}
      textBreakStrategy={textBreakStrategy}
      maxFontSizeMultiplier={maxFontSizeMultiplier ?? 1.25}
      style={style}
    />
  );
}

export type AppTextInputHandle = ComponentRef<typeof RNTextInput>;

export interface AppTextInputProps extends Omit<TextInputProps, 'ref'> {
  ref?: Ref<AppTextInputHandle>;
}

/**
 * 统一跨平台输入框原语（彻底修复 Android 15/16 & HyperOS 输入框字体高度偏差与文字偏移）。
 * 全站所有输入框必须通过 `<AppTextInput>` 渲染，禁止裸用 React Native `<TextInput>`。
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
        maxFontSizeMultiplier={maxFontSizeMultiplier ?? 1.2}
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
      maxFontSizeMultiplier={maxFontSizeMultiplier ?? 1.25}
      style={style}
    />
  );
}

/**
 * 供历史调用或特殊场景复用的 Android HyperOS 字体标准化样式。
 */
export const ANDROID_INPUT_FONT_STYLE: TextStyle | undefined = Platform.select({
  android: ANDROID_REGULAR,
  default: undefined,
});
