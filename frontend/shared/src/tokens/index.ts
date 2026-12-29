export type ColorMode = 'light' | 'dark';
export type ThemePreference = 'system' | 'light' | 'dark';

export interface AppPalette {
  mode: ColorMode;
  canvasBase: string;
  cardSurface: string;
  fillSubtle: string;
  fillSecondary: string;
  text: string;
  textSecondary: string;
  textTertiary: string;
  textInverse: string;
  /** Semantic foreground / text & icon accents (WCAG AA >= 4.5:1 on cardSurface & canvasBase) */
  accent: string;
  accentSoft: string;
  /** Semantic filled surfaces for white text (buttons, sent bubbles, active pills; white >= 4.5:1) */
  accentFill: string;
  success: string;
  successSoft: string;
  successFill: string;
  warning: string;
  warningSoft: string;
  warningFill: string;
  danger: string;
  dangerSoft: string;
  dangerFill: string;
  purple: string;
  purpleSoft: string;
  purpleFill: string;
  /** Liquid Glass floating overlays (functional layer only) */
  glassIslandTint: string;
  glassSheetTint: string;
  glassRim: string;
  islandShadow: string;
  sheetShadow: string;
  splitDivider: string;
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
    textSecondary: '#555558',
    textTertiary: '#6B6B70',
    textInverse: '#FFFFFF',
    accent: '#0066D6',
    accentSoft: 'rgba(0, 102, 214, 0.12)',
    accentFill: '#0066D6',
    success: '#157F3D',
    successSoft: 'rgba(21, 127, 61, 0.12)',
    successFill: '#157F3D',
    warning: '#B25000',
    warningSoft: 'rgba(178, 80, 0, 0.12)',
    warningFill: '#B25000',
    danger: '#C81E1E',
    dangerSoft: 'rgba(200, 30, 30, 0.11)',
    dangerFill: '#C81E1E',
    purple: '#892CDC',
    purpleSoft: 'rgba(137, 44, 220, 0.12)',
    purpleFill: '#892CDC',
    glassIslandTint: 'rgba(255, 255, 255, 0.84)',
    glassSheetTint: 'rgba(255, 255, 255, 0.96)',
    glassRim: 'rgba(0, 0, 0, 0.06)',
    islandShadow: '0 8px 24px rgba(0, 0, 0, 0.10), 0 1px 4px rgba(0, 0, 0, 0.05)',
    sheetShadow: '0 14px 36px rgba(0, 0, 0, 0.16)',
    splitDivider: 'rgba(60, 60, 67, 0.14)',
    bubbleMineBg: '#0066D6',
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
    accent: '#409CFF',
    accentSoft: 'rgba(64, 156, 255, 0.18)',
    accentFill: '#0066D6',
    success: '#30D158',
    successSoft: 'rgba(48, 209, 88, 0.18)',
    successFill: '#157F3D',
    warning: '#FFB340',
    warningSoft: 'rgba(255, 179, 64, 0.18)',
    warningFill: '#B25000',
    danger: '#FF6961',
    dangerSoft: 'rgba(255, 105, 97, 0.18)',
    dangerFill: '#C81E1E',
    purple: '#DA8FFF',
    purpleSoft: 'rgba(218, 143, 255, 0.18)',
    purpleFill: '#892CDC',
    glassIslandTint: 'rgba(36, 36, 40, 0.86)',
    glassSheetTint: 'rgba(28, 28, 30, 0.96)',
    glassRim: 'rgba(255, 255, 255, 0.12)',
    islandShadow: '0 10px 28px rgba(0, 0, 0, 0.50)',
    sheetShadow: '0 16px 40px rgba(0, 0, 0, 0.64)',
    splitDivider: 'rgba(255, 255, 255, 0.12)',
    bubbleMineBg: '#0066D6',
    bubbleMineText: '#FFFFFF',
    bubblePeerBg: '#1C1C1E',
    bubblePeerText: '#FFFFFF',
  },
};

export const PALETTES_HIGH_CONTRAST: Record<ColorMode, AppPalette> = {
  light: {
    ...PALETTES.light,
    textSecondary: '#3A3A3C',
    textTertiary: '#48484A',
    accent: '#004BA0',
    accentSoft: 'rgba(0, 75, 160, 0.14)',
    accentFill: '#004BA0',
    success: '#0F5C2B',
    successSoft: 'rgba(15, 92, 43, 0.14)',
    successFill: '#0F5C2B',
    warning: '#8C3D00',
    warningSoft: 'rgba(140, 61, 0, 0.14)',
    warningFill: '#8C3D00',
    danger: '#991B1B',
    dangerSoft: 'rgba(153, 27, 27, 0.14)',
    dangerFill: '#991B1B',
    purple: '#6B1FB1',
    purpleSoft: 'rgba(107, 31, 177, 0.14)',
    purpleFill: '#6B1FB1',
    glassIslandTint: '#FFFFFF',
    glassSheetTint: '#FFFFFF',
    glassRim: 'rgba(0, 0, 0, 0.24)',
    splitDivider: 'rgba(0, 0, 0, 0.26)',
    bubbleMineBg: '#004BA0',
  },
  dark: {
    ...PALETTES.dark,
    textSecondary: '#D1D1D6',
    textTertiary: '#AEAEB2',
    accent: '#66B2FF',
    accentSoft: 'rgba(102, 178, 255, 0.22)',
    accentFill: '#0052AD',
    success: '#52E075',
    successSoft: 'rgba(82, 224, 117, 0.22)',
    successFill: '#0F5C2B',
    warning: '#FFC46B',
    warningSoft: 'rgba(255, 196, 107, 0.22)',
    warningFill: '#8C3D00',
    danger: '#FF857D',
    dangerSoft: 'rgba(255, 133, 125, 0.22)',
    dangerFill: '#991B1B',
    purple: '#E4AEFF',
    purpleSoft: 'rgba(228, 174, 255, 0.22)',
    purpleFill: '#6B1FB1',
    glassIslandTint: '#1C1C1E',
    glassSheetTint: '#1C1C1E',
    glassRim: 'rgba(255, 255, 255, 0.28)',
    splitDivider: 'rgba(255, 255, 255, 0.28)',
    bubbleMineBg: '#0052AD',
  },
};

export function resolvePalette(mode: ColorMode, highContrast = false): AppPalette {
  return highContrast ? PALETTES_HIGH_CONTRAST[mode] : PALETTES[mode];
}

export const Radii = {
  card: 24,
  modal: 28,
  island: 24,
  bubble: 20,
  control: 14,
  pill: 9999,
} as const;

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

/** Shared Apple HIG-aligned typography scale across App and Web */
export const TypeScale = {
  largeTitle: { size: 30, lineHeight: 36, weight: 700 },
  title2: { size: 22, lineHeight: 28, weight: 700 },
  headline: { size: 17, lineHeight: 22, weight: 600 },
  body: { size: 15.5, lineHeight: 22, weight: 400 },
  subhead: { size: 14, lineHeight: 20, weight: 400 },
  footnote: { size: 13, lineHeight: 18, weight: 500 },
  caption: { size: 12, lineHeight: 16, weight: 500 },
} as const;

export const YUKI_LAYOUT = {
  splitBreakpointPx: 840,
  primaryColumnMinPx: 300,
  primaryColumnPx: 360,
  detailMaxWidthPx: 780,
} as const;

export const AVATAR_GRADIENTS: readonly (readonly [string, string])[] = [
  ['#2563EB', '#0066D6'],
  ['#7C3AED', '#6D28D9'],
  ['#16A34A', '#157F3D'],
  ['#E11D48', '#BE123C'],
  ['#D97706', '#B25000'],
  ['#0284C7', '#0369A1'],
];

export function pickAvatarGradient(seed: string): readonly [string, string] {
  let hash = 0;
  for (let i = 0; i < seed.length; i += 1) {
    hash = (hash * 31 + seed.charCodeAt(i)) >>> 0;
  }
  return AVATAR_GRADIENTS[hash % AVATAR_GRADIENTS.length];
}
