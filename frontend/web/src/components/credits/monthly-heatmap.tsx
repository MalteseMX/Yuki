import { formatUsdMicros, type CreditDailyBucket } from '@yuki/core';
import { useMemo } from 'react';
import {
  getDailyMetricValue,
  type HeatmapMetric,
} from '@/components/credits/heatmap-utils.ts';
import { useAppTheme } from '@/stores/theme-context.tsx';

const EMPTY_COLOR: Record<'light' | 'dark', string> = {
  light: '#EFEFF4',
  dark: '#2C2C2E',
};

const METRIC_LEVELS: Record<
  HeatmapMetric,
  Record<'light' | 'dark', readonly [string, string, string, string]>
> = {
  spend: {
    light: ['#FDE68A', '#FBBF24', '#C2410C', '#9A3412'],
    dark: ['#5C3B0B', '#92540A', '#B45309', '#D97706'],
  },
  tokens: {
    light: ['#DBEAFE', '#93C5FD', '#1D4ED8', '#0052AD'],
    dark: ['#12335C', '#1D569E', '#0066D6', '#2563EB'],
  },
  sandbox: {
    light: ['#DCFCE7', '#86EFAC', '#15803D', '#166534'],
    dark: ['#103D27', '#166534', '#15803D', '#16A34A'],
  },
};

function formatCellMetricLabel(bucket: CreditDailyBucket, metric: HeatmapMetric): string {
  switch (metric) {
    case 'spend':
      return `${bucket.date}: ${formatUsdMicros(bucket.spendUsdMicros)}`;
    case 'tokens':
      return `${bucket.date}: ${bucket.totalTokens.toLocaleString()} tokens`;
    case 'sandbox':
      return `${bucket.date}: ${bucket.sandboxSeconds}s`;
  }
}

interface MonthlyHeatmapProps {
  month: string;
  days: CreditDailyBucket[];
  metric: HeatmapMetric;
  selectedDate: string | null;
  onSelectDate: (day: CreditDailyBucket | null) => void;
  legendLowLabel: string;
  legendHighLabel: string;
  weekdayLabels: readonly string[];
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

/**
 * 1:1 Web mirror of frontend/app/src/components/credits/monthly-heatmap.tsx
 * Accessible 34px cells with descriptive aria-label & tooltip so color is never the only cue.
 */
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
  const { palette, mode } = useAppTheme();
  const isDark = mode === 'dark';
  const levelColors = METRIC_LEVELS[metric][mode];
  const emptyBg = EMPTY_COLOR[mode];
  const selectedRing = isDark ? '#FFFFFF' : '#111827';

  const weeks = useMemo(() => {
    const { year, monthIndex } = parseYearMonth(month);
    const daysInMonth = new Date(year, monthIndex + 1, 0).getDate();
    const firstWeekdayMon = (new Date(year, monthIndex, 1).getDay() + 6) % 7;

    const byDate = new Map<string, CreditDailyBucket>();
    for (const d of days) byDate.set(d.date, d);

    let maxVal = 0;
    const dayBuckets: { dayNum: number; bucket: CreditDailyBucket; value: number }[] = [];
    for (let dayNum = 1; dayNum <= daysInMonth; dayNum += 1) {
      const dateStr = `${year}-${String(monthIndex + 1).padStart(2, '0')}-${String(dayNum).padStart(2, '0')}`;
      const bucket: CreditDailyBucket = byDate.get(dateStr) ?? {
        date: dateStr,
        spendUsdMicros: 0,
        totalTokens: 0,
        inputTokens: 0,
        cachedInputTokens: 0,
        outputTokens: 0,
        sandboxSeconds: 0,
        searchCalls: 0,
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
    <div className="flex w-full flex-col gap-[5px]">
      <div className="grid grid-cols-7 gap-[5px]">
        {weekdayLabels.map((label, idx) => (
          <div key={`wd-${idx}`} className="py-px text-center text-[11px] font-semibold text-[var(--text-tertiary)]">
            {label}
          </div>
        ))}
      </div>

      <div className="flex flex-col gap-[5px]">
        {weeks.map((week, rowIdx) => (
          <div key={`w-${rowIdx}`} className="grid grid-cols-7 gap-[5px]">
            {week.map((cell) => {
              if (!cell.bucket || cell.dayNum === null) {
                return <div key={cell.key} className="h-[34px]" />;
              }
              const bg = cell.level === 0 ? emptyBg : levelColors[cell.level - 1];
              const isSelected = selectedDate === cell.bucket.date;
              const isDarkBg = cell.level >= 3 || (isDark && cell.level >= 1);
              const textColor = isDarkBg
                ? '#FFFFFF'
                : cell.level === 0
                  ? palette.textSecondary
                  : '#000000';
              const cellLabel = formatCellMetricLabel(cell.bucket, metric);

              return (
                <button
                  key={cell.key}
                  type="button"
                  title={cellLabel}
                  aria-label={cellLabel}
                  aria-pressed={isSelected}
                  onClick={() => onSelectDate(isSelected ? null : cell.bucket)}
                  className="tabular-nums flex h-[34px] items-center justify-center rounded-[8px] text-[11.5px] font-semibold transition-transform hover:scale-[1.03]"
                  style={{
                    backgroundColor: bg,
                    color: textColor,
                    border: isSelected ? `1.5px solid ${selectedRing}` : 'none',
                  }}
                >
                  {cell.dayNum}
                </button>
              );
            })}
          </div>
        ))}
      </div>

      <div className="mt-1 flex items-center justify-between px-0.5">
        <span className="tabular-nums text-[11.5px] font-semibold text-[var(--text-tertiary)]">
          {month}
        </span>
        <div className="flex items-center gap-1">
          <span className="text-[11.5px] font-medium text-[var(--text-tertiary)]">
            {legendLowLabel}
          </span>
          <span className="size-2.5 rounded-[3px]" style={{ backgroundColor: emptyBg }} />
          {levelColors.map((color, idx) => (
            <span key={idx} className="size-2.5 rounded-[3px]" style={{ backgroundColor: color }} />
          ))}
          <span className="text-[11.5px] font-medium text-[var(--text-tertiary)]">
            {legendHighLabel}
          </span>
        </div>
      </div>
    </div>
  );
}
