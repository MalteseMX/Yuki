import { Platform } from 'react-native';

export type ColorMode = 'light' | 'dark';
export type ThemePreference = 'system' | 'light' | 'dark';

export interface AppPalette {
  mode: ColorMode;
  // 纯净苹果系统画布与无边框单层实体卡片
  canvasBase: string;
  cardSurface: string;
  fillSubtle: string;
  fillSecondary: string;
  // 文本层级
  text: string;
  textSecondary: string;
  textTertiary: string;
  textInverse: string;
  // 苹果核心语义强调色（实心克制，无廉价渐变）
  accent: string;
  accentSoft: string;
  success: string;
  successSoft: string;
  warning: string;
  warningSoft: string;
  danger: string;
  dangerSoft: string;
  purple: string;
  purpleSoft: string;
  // 悬浮岛屿与弹窗的无边框液态玻璃层（仅用于 floating 悬浮层，靠模糊与柔和阴影悬浮）
  glassIslandTint: string;
  glassSheetTint: string;
  islandShadow: string;
  sheetShadow: string;
  // 聊天气泡（无边框）
  bubbleMineBg: string;
  bubbleMineText: string;
  bubblePeerBg: string;
  bubblePeerText: string;
}

export const PALETTES: Record<ColorMode, AppPalette> = {
  light: {
    mode: 'light',
    canvasBase: '#F2F2F7',
    cardSurface: '#FFFFFF',
    fillSubtle: 'rgba(118, 118, 128, 0.12)',
    fillSecondary: 'rgba(118, 118, 128, 0.08)',
    text: '#000000',
    textSecondary: '#636366',
    textTertiary: '#8E8E93',
    textInverse: '#FFFFFF',
    accent: '#007AFF',
    accentSoft: 'rgba(0, 122, 255, 0.12)',
    success: '#34C759',
    successSoft: 'rgba(52, 199, 89, 0.14)',
    warning: '#FF9500',
    warningSoft: 'rgba(255, 149, 0, 0.14)',
    danger: '#FF3B30',
    dangerSoft: 'rgba(255, 59, 48, 0.12)',
    purple: '#AF52DE',
    purpleSoft: 'rgba(175, 82, 222, 0.13)',
    glassIslandTint: 'rgba(255, 255, 255, 0.84)',
    glassSheetTint: 'rgba(255, 255, 255, 0.98)',
    islandShadow: '0 8px 24px rgba(0, 0, 0, 0.09), 0 1px 4px rgba(0, 0, 0, 0.04)',
    sheetShadow: '0 14px 36px rgba(0, 0, 0, 0.14)',
    bubbleMineBg: '#007AFF',
    bubbleMineText: '#FFFFFF',
    bubblePeerBg: '#FFFFFF',
    bubblePeerText: '#000000',
  },
  dark: {
    mode: 'dark',
    canvasBase: '#000000',
    cardSurface: '#1C1C1E',
    fillSubtle: 'rgba(118, 118, 128, 0.24)',
    fillSecondary: 'rgba(118, 118, 128, 0.16)',
    text: '#FFFFFF',
    textSecondary: '#AEAEB2',
    textTertiary: '#8E8E93',
    textInverse: '#FFFFFF',
    accent: '#0A84FF',
    accentSoft: 'rgba(10, 132, 255, 0.20)',
    success: '#30D158',
    successSoft: 'rgba(48, 209, 88, 0.18)',
    warning: '#FF9F0A',
    warningSoft: 'rgba(255, 159, 10, 0.18)',
    danger: '#FF453A',
    dangerSoft: 'rgba(255, 69, 58, 0.18)',
    purple: '#BF5AF2',
    purpleSoft: 'rgba(191, 90, 242, 0.20)',
    glassIslandTint: 'rgba(36, 36, 40, 0.86)',
    glassSheetTint: 'rgba(28, 28, 30, 0.98)',
    islandShadow: '0 10px 28px rgba(0, 0, 0, 0.48)',
    sheetShadow: '0 16px 40px rgba(0, 0, 0, 0.62)',
    bubbleMineBg: '#0A84FF',
    bubbleMineText: '#FFFFFF',
    bubblePeerBg: '#1C1C1E',
    bubblePeerText: '#FFFFFF',
  },
};

export const Radii = {
  card: 24,
  modal: 28,
  island: 24,
  bubble: 20,
  control: 14,
  pill: 9999,
} as const;

/**
 * 苹果同心圆角定律：R_inner = max(R_outer - inset, 4)
 * 凡是嵌套在圆角容器内的子元素，必须使用此函数严格推导圆角。
 */
export function concentric(outerRadius: number, inset: number): number {
  return Math.max(outerRadius - inset, 4);
}

export const Space = {
  xs: 4,
  sm: 8,
  md: 12,
  lg: 16,
  xl: 20,
  xxl: 28,
} as const;

export const Typography = {
  fontSans: Platform.select({ ios: 'system-ui', default: undefined }),
  fontRounded: Platform.select({ ios: 'ui-rounded', default: undefined }),
  tabular: { fontVariant: ['tabular-nums'] as ['tabular-nums'] },
} as const;

export const AVATAR_GRADIENTS: readonly (readonly [string, string])[] = [
  ['#3B82F6', '#007AFF'],
  ['#8B5CF6', '#6D28D9'],
  ['#34C759', '#16A34A'],
  ['#FB7185', '#E11D48'],
  ['#F59E0B', '#D97706'],
  ['#06B6D4', '#0284C7'],
];

export function pickAvatarGradient(seed: string): readonly [string, string] {
  let hash = 0;
  for (let i = 0; i < seed.length; i += 1) {
    hash = (hash * 31 + seed.charCodeAt(i)) >>> 0;
  }
  return AVATAR_GRADIENTS[hash % AVATAR_GRADIENTS.length];
}
