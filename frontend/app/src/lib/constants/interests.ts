import type { AppIconName } from '@/components/ui/app-icon';
import type { translate, TranslationKey } from '@/lib/i18n';
import type { InterestTopic } from '@/lib/types/api';
import type { AppPalette } from '@/theme/tokens';

export interface InterestCardItem {
  id: string;
  label: string;
  subtitle: string;
  icon: AppIconName;
  tone: 'accent' | 'purple' | 'success' | 'warning' | 'danger';
}

const VALID_ICONS: ReadonlySet<string> = new Set<AppIconName>([
  'sparkles',
  'code',
  'phone',
  'trending',
  'flame',
  'game',
  'film',
  'planet',
  'cafe',
]);

const BUILT_IN_INTERESTS: readonly (InterestCardItem & {
  label: TranslationKey;
  subtitle: TranslationKey;
})[] = [
  {
    id: 'tech_ai',
    label: 'interest.techAi',
    subtitle: 'interest.techAiDetail',
    icon: 'sparkles',
    tone: 'accent',
  },
  {
    id: 'dev_code',
    label: 'interest.devCode',
    subtitle: 'interest.devCodeDetail',
    icon: 'code',
    tone: 'purple',
  },
  {
    id: 'digital',
    label: 'interest.digital',
    subtitle: 'interest.digitalDetail',
    icon: 'phone',
    tone: 'accent',
  },
  {
    id: 'finance',
    label: 'interest.finance',
    subtitle: 'interest.financeDetail',
    icon: 'trending',
    tone: 'warning',
  },
  {
    id: 'social',
    label: 'interest.social',
    subtitle: 'interest.socialDetail',
    icon: 'flame',
    tone: 'danger',
  },
  {
    id: 'acg_gaming',
    label: 'interest.games',
    subtitle: 'interest.gamesDetail',
    icon: 'game',
    tone: 'purple',
  },
  {
    id: 'movies_culture',
    label: 'interest.culture',
    subtitle: 'interest.cultureDetail',
    icon: 'film',
    tone: 'warning',
  },
  {
    id: 'science',
    label: 'interest.science',
    subtitle: 'interest.scienceDetail',
    icon: 'planet',
    tone: 'success',
  },
  {
    id: 'lifestyle',
    label: 'interest.lifestyle',
    subtitle: 'interest.lifestyleDetail',
    icon: 'cafe',
    tone: 'success',
  },
];

export function getInterestCards(
  remote: readonly InterestTopic[],
  t: typeof translate,
): InterestCardItem[] {
  if (remote.length === 0) {
    return BUILT_IN_INTERESTS.map((item) => ({
      ...item,
      label: t(item.label),
      subtitle: t(item.subtitle),
    }));
  }
  return remote.map((item) => {
    const builtIn = BUILT_IN_INTERESTS.find(({ id }) => id === item.id);
    return {
      id: item.id,
      label: builtIn ? t(builtIn.label) : item.label,
      subtitle: builtIn ? t(builtIn.subtitle) : item.subtitle,
      icon: VALID_ICONS.has(item.icon) ? (item.icon as AppIconName) : 'sparkles',
      tone: builtIn?.tone ?? 'accent',
    };
  });
}

export function resolveInterestColors(
  palette: AppPalette,
  tone: InterestCardItem['tone'],
): { solid: string; soft: string } {
  switch (tone) {
    case 'purple':
      return { solid: palette.purple, soft: palette.purpleSoft };
    case 'success':
      return { solid: palette.success, soft: palette.successSoft };
    case 'warning':
      return { solid: palette.warning, soft: palette.warningSoft };
    case 'danger':
      return { solid: palette.danger, soft: palette.dangerSoft };
    default:
      return { solid: palette.accent, soft: palette.accentSoft };
  }
}
