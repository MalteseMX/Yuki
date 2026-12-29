import type { CreditDailyBucket } from '@yuki/core';

export type HeatmapMetric = 'spend' | 'tokens' | 'sandbox';

export const METRIC_ACCENT: Record<HeatmapMetric, { light: string; dark: string }> = {
  spend: { light: '#B25000', dark: '#FFB340' },
  tokens: { light: '#0066D6', dark: '#409CFF' },
  sandbox: { light: '#157F3D', dark: '#30D158' },
};

export function getDailyMetricValue(day: CreditDailyBucket, metric: HeatmapMetric): number {
  switch (metric) {
    case 'spend':
      return day.spendUsdMicros;
    case 'tokens':
      return day.totalTokens;
    case 'sandbox':
      return day.sandboxSeconds;
  }
}
