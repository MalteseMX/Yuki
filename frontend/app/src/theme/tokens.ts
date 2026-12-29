import { Platform } from 'react-native';

export {
  AVATAR_GRADIENTS,
  concentric,
  PALETTES,
  PALETTES_HIGH_CONTRAST,
  pickAvatarGradient,
  Radii,
  resolvePalette,
  Space,
  TypeScale,
  YUKI_LAYOUT,
  type AppPalette,
  type ColorMode,
  type ThemePreference,
} from '@yuki/core/tokens';

export const Typography = {
  fontSans: Platform.select({ ios: 'system-ui', default: undefined }),
  fontRounded: Platform.select({ ios: 'ui-rounded', default: undefined }),
  tabular: { fontVariant: ['tabular-nums'] as ['tabular-nums'] },
} as const;
