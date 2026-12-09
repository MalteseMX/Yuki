import { useMemo } from 'react';
import { Pressable, StyleSheet, View } from 'react-native';
import { AppText as Text } from '@/components/ui/app-text';
import { hapticTap } from '@/lib/haptics';
import type { CreditDailyBucket } from '@/lib/types/api';
import { useAppTheme } from '@/theme/theme-provider';
import { Typography } from '@/theme/tokens';

export type HeatmapMetric = 'spend' | 'tokens' | 'sandbox';

const EMPTY_COLOR: Record<'light' | 'dark', string> = {
  light: '#EFEFF4',
  dark: '#2C2C2E',
};

const METRIC_LEVELS: Record<
  HeatmapMetric,
  Record<'light' | 'dark', readonly [string, string, string, string]>
> = {
  spend: {
    light: ['#FDE68A', '#FBBF24', '#F97316', '#EA580C'],
    dark: ['#5C3B0B', '#92540A', '#D97706', '#FF9F0A'],
  },
  tokens: {
    light: ['#BFDBFE', '#60A5FA', '#2563EB', '#007AFF'],
    dark: ['#12335C', '#1D569E', '#0A74EB', '#389BFF'],
  },
  sandbox: {
    light: ['#BBF7D0', '#4ADE80', '#10B981', '#059669'],
    dark: ['#103D27', '#176640', '#1FA862', '#30D158'],
  },
};

export const METRIC_ACCENT: Record<HeatmapMetric, { light: string; dark: string }> = {
  spend: { light: '#EA580C', dark: '#FF9F0A' },
  tokens: { light: '#007AFF', dark: '#0A84FF' },
  sandbox: { light: '#10B981', dark: '#30D158' },
};

export function getDailyMetricValue(day: CreditDailyBucket, metric: HeatmapMetric): number {
  switch (metric) {
    case 'spend':
      return day.spend_usd_micros;
    case 'tokens':
      return day.total_tokens;
    case 'sandbox':
      return day.sandbox_seconds;
  }
}

interface MonthlyHeatmapProps {
  month: string; // YYYY-MM
  days: CreditDailyBucket[];
  metric: HeatmapMetric;
  selectedDate: string | null;
  onSelectDate: (day: CreditDailyBucket | null) => void;
  legendLowLabel: string;
  legendHighLabel: string;
  weekdayLabels: readonly string[]; // 7 compact labels starting Monday
}

interface CalendarCell {
  key: string;
  dayNum: number | null;
  bucket: CreditDailyBucket | null;
  level: 0 | 1 | 2 | 3 | 4;
}

function parseYearMonth(month: string): { year: number; monthIndex: number } {
  const parts = month.split('-');
  const y = Number(parts[0]);
  const m = Number(parts[1]);
  if (!Number.isFinite(y) || !Number.isFinite(m) || m < 1 || m > 12) {
    const now = new Date();
    return { year: now.getFullYear(), monthIndex: now.getMonth() };
  }
  return { year: y, monthIndex: m - 1 };
}

export function MonthlyHeatmap({
  month,
  days,
  metric,
  selectedDate,
  onSelectDate,
  legendLowLabel,
  legendHighLabel,
  weekdayLabels,
}: MonthlyHeatmapProps) {
  const { palette } = useAppTheme();
  const mode = palette.mode;
  const isDark = mode === 'dark';
  const levelColors = METRIC_LEVELS[metric][mode];
  const emptyBg = EMPTY_COLOR[mode];
  const selectedRing = isDark ? '#FFFFFF' : '#111827';

  const weeks = useMemo(() => {
    const { year, monthIndex } = parseYearMonth(month);
    const daysInMonth = new Date(year, monthIndex + 1, 0).getDate();
    const firstWeekdayMon = (new Date(year, monthIndex, 1).getDay() + 6) % 7;

    const byDate = new Map<string, CreditDailyBucket>();
    for (const d of days) {
      byDate.set(d.date, d);
    }

    let maxVal = 0;
    const dayBuckets: { dayNum: number; bucket: CreditDailyBucket; value: number }[] = [];
    for (let dayNum = 1; dayNum <= daysInMonth; dayNum += 1) {
      const dateStr = `${year}-${String(monthIndex + 1).padStart(2, '0')}-${String(dayNum).padStart(2, '0')}`;
      const bucket: CreditDailyBucket = byDate.get(dateStr) ?? {
        date: dateStr,
        spend_usd_micros: 0,
        total_tokens: 0,
        input_tokens: 0,
        cached_input_tokens: 0,
        output_tokens: 0,
        sandbox_seconds: 0,
        search_calls: 0,
      };
      const value = Math.max(0, getDailyMetricValue(bucket, metric));
      if (value > maxVal) maxVal = value;
      dayBuckets.push({ dayNum, bucket, value });
    }

    const totalSlots = Math.ceil((firstWeekdayMon + daysInMonth) / 7) * 7;
    const rows: CalendarCell[][] = [];
    let currentRow: CalendarCell[] = [];

    for (let slot = 0; slot < totalSlots; slot += 1) {
      const idx = slot - firstWeekdayMon;
      if (idx < 0 || idx >= daysInMonth) {
        currentRow.push({ key: `pad-${slot}`, dayNum: null, bucket: null, level: 0 });
      } else {
        const entry = dayBuckets[idx];
        let level: 0 | 1 | 2 | 3 | 4 = 0;
        if (entry.value > 0 && maxVal > 0) {
          const ratio = entry.value / maxVal;
          if (ratio >= 0.72) level = 4;
          else if (ratio >= 0.42) level = 3;
          else if (ratio >= 0.16) level = 2;
          else level = 1;
        }
        currentRow.push({
          key: entry.bucket.date,
          dayNum: entry.dayNum,
          bucket: entry.bucket,
          level,
        });
      }
      if (currentRow.length === 7) {
        rows.push(currentRow);
        currentRow = [];
      }
    }
    return rows;
  }, [days, metric, month]);

  return (
    <View style={styles.container}>
      <View style={styles.weekdayRow}>
        {weekdayLabels.map((label, idx) => (
          <View key={`wd-${idx}`} style={styles.weekdayCell}>
            <Text style={[styles.weekdayText, { color: palette.textTertiary }]}>{label}</Text>
          </View>
        ))}
      </View>

      <View style={styles.grid}>
        {weeks.map((week, rowIdx) => (
          <View key={`w-${rowIdx}`} style={styles.weekRow}>
            {week.map((cell) => {
              if (!cell.bucket || cell.dayNum === null) {
                return <View key={cell.key} style={styles.cellPlaceholder} />;
              }
              const bg = cell.level === 0 ? emptyBg : levelColors[cell.level - 1];
              const isSelected = selectedDate === cell.bucket.date;
              const isHighContrast = cell.level >= 3 || (isDark && cell.level >= 2);
              const textColor = isHighContrast
                ? '#FFFFFF'
                : cell.level === 0
                  ? palette.textTertiary
                  : palette.text;

              return (
                <Pressable
                  key={cell.key}
                  onPress={() => {
                    hapticTap();
                    onSelectDate(isSelected ? null : cell.bucket);
                  }}
                  style={[
                    styles.dayCell,
                    { backgroundColor: bg },
                    isSelected && {
                      borderWidth: 1.5,
                      borderColor: selectedRing,
                    },
                  ]}
                >
                  <Text style={[styles.dayText, Typography.tabular, { color: textColor }]}>
                    {cell.dayNum}
                  </Text>
                </Pressable>
              );
            })}
          </View>
        ))}
      </View>

      <View style={styles.legendRow}>
        <Text style={[styles.legendHint, Typography.tabular, { color: palette.textTertiary }]}>
          {month}
        </Text>
        <View style={styles.legendScale}>
          <Text style={[styles.legendText, { color: palette.textTertiary }]}>{legendLowLabel}</Text>
          <View style={[styles.legendSwatch, { backgroundColor: emptyBg }]} />
          {levelColors.map((color, idx) => (
            <View key={idx} style={[styles.legendSwatch, { backgroundColor: color }]} />
          ))}
          <Text style={[styles.legendText, { color: palette.textTertiary }]}>{legendHighLabel}</Text>
        </View>
      </View>
    </View>
  );
}

const styles = StyleSheet.create({
  container: {
    width: '100%',
    gap: 5,
  },
  weekdayRow: {
    flexDirection: 'row',
    gap: 5,
  },
  weekdayCell: {
    flex: 1,
    alignItems: 'center',
    paddingVertical: 1,
  },
  weekdayText: {
    fontSize: 11,
    fontWeight: '600',
  },
  grid: {
    gap: 5,
  },
  weekRow: {
    flexDirection: 'row',
    gap: 5,
  },
  cellPlaceholder: {
    flex: 1,
    height: 24,
  },
  dayCell: {
    flex: 1,
    height: 24,
    borderRadius: 7,
    alignItems: 'center',
    justifyContent: 'center',
  },
  dayText: {
    fontSize: 11,
    fontWeight: '600',
  },
  legendRow: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    marginTop: 4,
    paddingHorizontal: 2,
  },
  legendHint: {
    fontSize: 11,
    fontWeight: '600',
  },
  legendScale: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 4,
  },
  legendText: {
    fontSize: 11,
    fontWeight: '500',
  },
  legendSwatch: {
    width: 10,
    height: 10,
    borderRadius: 3,
  },
});
