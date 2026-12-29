import {
  ApiError,
  concentric,
  formatUsdMicros,
  formatWeekday,
  Radii,
  WEEKDAYS_MONDAY_FIRST,
  type AppIconName,
  type CreditDailyBucket,
  type CreditLedgerCategory,
  type CreditLedgerEntry,
  type CreditMonthlySummary,
  type CreditUsageLine,
} from '@yuki/core';
import { Loader2 } from 'lucide-react';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { useNavigate } from 'react-router';
import { toast } from 'sonner';
import { yukiApi } from '@/adapters/api.ts';
import {
  getDailyMetricValue,
  METRIC_ACCENT,
  type HeatmapMetric,
} from '@/components/credits/heatmap-utils.ts';
import { MonthlyHeatmap } from '@/components/credits/monthly-heatmap.tsx';
import { GlassModal, MODAL_INNER_RADIUS } from '@/components/glass/glass-modal.tsx';
import {
  BentoCard,
  FloatingNavCircle,
  FloatingTopBar,
  LiquidGlassSurface,
} from '@/components/glass/liquid-glass-surface.tsx';
import { AppIcon } from '@/components/ui/app-icon.tsx';
import { useIsRegularWidth } from '@/layouts/shell-utils.ts';
import { useAppTranslation } from '@/stores/i18n-context.tsx';
import { useAppTheme } from '@/stores/theme-context.tsx';

const PAGE_SIZE = 30;
const KPI_RADIUS = 18;
const HEATMAP_RADIUS = 22;

function getCurrentYearMonth(): string {
  const now = new Date();
  return `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}`;
}

function shiftYearMonth(ym: string, deltaMonths: number): string {
  const [yStr, mStr] = ym.split('-');
  const d = new Date(Number(yStr), Number(mStr) - 1 + deltaMonths, 1);
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}`;
}

function formatMonthLabel(ym: string, locale: string): string {
  const [yStr, mStr] = ym.split('-');
  const year = Number(yStr);
  const month = Number(mStr);
  if (!Number.isFinite(year) || !Number.isFinite(month)) return ym;
  if (locale.startsWith('zh') || locale.startsWith('ja')) return `${year}年${month}月`;
  try {
    return new Intl.DateTimeFormat(locale, { year: 'numeric', month: 'short' }).format(
      new Date(year, month - 1, 1),
    );
  } catch {
    return ym;
  }
}

function formatDayShort(dateStr: string, locale: string): string {
  const [yStr, mStr, dStr] = dateStr.split('-');
  const y = Number(yStr);
  const m = Number(mStr);
  const d = Number(dStr);
  if (!Number.isFinite(y) || !Number.isFinite(m) || !Number.isFinite(d)) return dateStr;
  if (locale.startsWith('zh') || locale.startsWith('ja')) return `${m}月${d}日`;
  try {
    return new Intl.DateTimeFormat(locale, { month: 'short', day: 'numeric' }).format(
      new Date(y, m - 1, d),
    );
  } catch {
    return dateStr;
  }
}

function formatCompactTokens(tokens: number): string {
  if (!Number.isFinite(tokens) || tokens <= 0) return '0';
  if (tokens >= 1_000_000_000) return `${(tokens / 1_000_000_000).toFixed(2)}B`;
  if (tokens >= 1_000_000) return `${(tokens / 1_000_000).toFixed(2)}M`;
  if (tokens >= 1_000) return `${(tokens / 1_000).toFixed(1)}K`;
  return String(Math.round(tokens));
}

function formatExactInt(n: number, locale: string): string {
  try {
    return new Intl.NumberFormat(locale).format(Math.round(n));
  } catch {
    return String(Math.round(n));
  }
}

function formatLedgerTimestamp(iso: string, locale: string): string {
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return '';
  try {
    return new Intl.DateTimeFormat(locale, {
      month: 'numeric',
      day: 'numeric',
      hour: '2-digit',
      minute: '2-digit',
      hour12: false,
    }).format(d);
  } catch {
    return iso.slice(5, 16).replace('T', ' ');
  }
}

function formatSignedUsdMicros(deltaMicros: number): string {
  const sign = deltaMicros > 0 ? '+' : deltaMicros < 0 ? '-' : '';
  return `${sign}${formatUsdMicros(Math.abs(deltaMicros))}`;
}

function KpiTile({
  label,
  value,
  active,
  accent,
  valueColor,
  onClick,
}: {
  label: string;
  value: string;
  active: boolean;
  accent: string;
  valueColor?: string;
  onClick: () => void;
}) {
  return (
    <button
      type="button"
      aria-pressed={active}
      onClick={onClick}
      className="yuki-pressable flex flex-1 flex-col gap-1 border-0 px-3.5 py-3 text-left transition-colors"
      style={{
        borderRadius: KPI_RADIUS,
        backgroundColor: active
          ? `color-mix(in srgb, ${accent} 9%, var(--card-surface))`
          : 'var(--card-surface)',
      }}
    >
      <div className="flex items-center gap-1.5">
        <span
          className="size-2 shrink-0 rounded-full transition-colors"
          style={{ backgroundColor: active ? accent : 'var(--fill-subtle)' }}
        />
        <span
          className="truncate text-[12px] font-semibold transition-colors"
          style={{ color: active ? accent : 'var(--text-secondary)' }}
        >
          {label}
        </span>
      </div>
      <span
        className="tabular-nums truncate text-[20px] font-bold"
        style={{ color: valueColor ?? 'var(--text-primary)' }}
      >
        {value}
      </span>
    </button>
  );
}

/**
 * 1:1 Web mirror of frontend/app/src/app/credits/index.tsx
 */
export function CreditsPage() {
  const { t, locale } = useAppTranslation();
  const { palette, mode } = useAppTheme();
  const isDark = mode === 'dark';
  const isRegular = useIsRegularWidth();
  const navigate = useNavigate();

  const [currentMonth] = useState(() => getCurrentYearMonth());
  const [tzOffsetMinutes] = useState(() => -new Date().getTimezoneOffset());

  const [month, setMonth] = useState(currentMonth);
  const [metric, setMetric] = useState<HeatmapMetric>('tokens');
  const [selectedDay, setSelectedDay] = useState<CreditDailyBucket | null>(null);
  const [category, setCategory] = useState<CreditLedgerCategory>('');

  const [summary, setSummary] = useState<CreditMonthlySummary | null>(null);
  const [loadedSummaryMonth, setLoadedSummaryMonth] = useState<string | null>(null);
  const [entries, setEntries] = useState<CreditLedgerEntry[]>([]);
  const [loadedLedgerKey, setLoadedLedgerKey] = useState<string | null>(null);
  const [loadingMore, setLoadingMore] = useState(false);
  const [hasMore, setHasMore] = useState(true);

  const [balanceModalOpen, setBalanceModalOpen] = useState(false);
  const [detailEntry, setDetailEntry] = useState<CreditLedgerEntry | null>(null);

  const requestSeqRef = useRef(0);
  const currentLedgerKey = `${month}|${category}`;
  const summaryLoading = loadedSummaryMonth !== month;
  const ledgerLoading = loadedLedgerKey !== currentLedgerKey;

  const formatDuration = useCallback(
    (seconds: number): string => {
      const s = Math.max(0, Math.round(seconds));
      if (s < 60) return t('credits.durationSeconds', { count: s });
      const totalMin = Math.floor(s / 60);
      if (totalMin < 60) return t('credits.durationMinutes', { count: totalMin });
      return t('credits.durationHoursMinutes', {
        hours: Math.floor(totalMin / 60),
        minutes: totalMin % 60,
      });
    },
    [t],
  );

  const weekdayLabels = useMemo(
    () => WEEKDAYS_MONDAY_FIRST.map((day) => formatWeekday(day, true, locale)),
    [locale],
  );

  useEffect(() => {
    let active = true;
    const seq = ++requestSeqRef.current;
    Promise.all([
      yukiApi.getCreditSummary(month, tzOffsetMinutes),
      yukiApi.listCreditLedger({
        month,
        tzOffset: tzOffsetMinutes,
        category,
        limit: PAGE_SIZE,
        offset: 0,
      }),
    ])
      .then(([sumRes, ledRes]) => {
        if (!active || seq !== requestSeqRef.current) return;
        setSummary(sumRes);
        setLoadedSummaryMonth(month);
        const items = ledRes.items ?? [];
        setEntries(items);
        setLoadedLedgerKey(`${month}|${category}`);
        setHasMore(items.length >= PAGE_SIZE);
      })
      .catch((err) => {
        if (!active || seq !== requestSeqRef.current) return;
        setLoadedSummaryMonth(month);
        setLoadedLedgerKey(`${month}|${category}`);
        toast.error(err instanceof ApiError ? err.message : t('credits.loadFailed'));
      });
    return () => {
      active = false;
    };
  }, [month, category, tzOffsetMinutes, t]);

  const handleLoadMore = async () => {
    if (loadingMore || ledgerLoading || !hasMore) return;
    setLoadingMore(true);
    try {
      const res = await yukiApi.listCreditLedger({
        month,
        tzOffset: tzOffsetMinutes,
        category,
        limit: PAGE_SIZE,
        offset: entries.length,
      });
      const next = res.items ?? [];
      setEntries((prev) => {
        const seen = new Set(prev.map((x) => x.id));
        return [...prev, ...next.filter((x) => !seen.has(x.id))];
      });
      setHasMore(next.length >= PAGE_SIZE);
    } finally {
      setLoadingMore(false);
    }
  };

  const canGoNextMonth = month < currentMonth;
  const activeAccent = METRIC_ACCENT[metric][isDark ? 'dark' : 'light'];

  const activeDaysCount = useMemo(() => {
    if (!summary?.days) return 0;
    return summary.days.filter((d) => getDailyMetricValue(d, metric) > 0).length;
  }, [summary, metric]);

  const formatMetricValue = (day: CreditDailyBucket, m: HeatmapMetric): string => {
    switch (m) {
      case 'spend':
        return formatUsdMicros(day.spendUsdMicros);
      case 'tokens':
        return `${formatCompactTokens(day.totalTokens)} tokens`;
      case 'sandbox':
        return formatDuration(day.sandboxSeconds);
    }
  };

  const heatmapTitle =
    metric === 'spend'
      ? t('credits.heatmapTitleSpend')
      : metric === 'tokens'
        ? t('credits.heatmapTitleTokens')
        : t('credits.heatmapTitleSandbox');

  const resolveEntryMeta = (entry: CreditLedgerEntry): { title: string; icon: AppIconName; color: string } => {
    if (entry.kind === 'grant') return { title: t('credits.kindGrant'), icon: 'sparkles', color: palette.success };
    if (entry.kind === 'reversal') return { title: t('credits.kindReversal'), icon: 'refresh', color: palette.success };
    if (entry.kind === 'adjustment') {
      return {
        title: t('credits.kindAdjustment'),
        icon: 'wallet',
        color: entry.deltaUsdMicros >= 0 ? palette.success : palette.warning,
      };
    }
    switch (entry.sourceType) {
      case 'llm':
        return { title: t('credits.kindUsageLlm'), icon: 'chat', color: palette.accent };
      case 'sandbox':
        return { title: t('credits.kindUsageSandbox'), icon: 'browser', color: palette.success };
      case 'search':
        return { title: t('credits.kindUsageSearch'), icon: 'globe', color: palette.purple };
      default:
        return { title: t('credits.kindUsageOther'), icon: 'wallet', color: palette.warning };
    }
  };

  const formatUsageLine = (line: CreditUsageLine): { label: string; qty: string } => {
    const modelId = line.dimensions?.modelId;
    switch (line.meter) {
      case 'input_tokens':
        return {
          label: modelId ? `${t('credits.meterInputTokens')} (${modelId})` : t('credits.meterInputTokens'),
          qty: formatExactInt(line.quantity, locale),
        };
      case 'cached_input_tokens':
        return {
          label: modelId ? `${t('credits.meterCachedTokens')} (${modelId})` : t('credits.meterCachedTokens'),
          qty: formatExactInt(line.quantity, locale),
        };
      case 'output_tokens':
        return {
          label: modelId ? `${t('credits.meterOutputTokens')} (${modelId})` : t('credits.meterOutputTokens'),
          qty: formatExactInt(line.quantity, locale),
        };
      case 'seconds':
        return { label: t('credits.meterSeconds'), qty: formatDuration(line.quantity) };
      case 'calls':
        return { label: t('credits.meterCalls'), qty: formatExactInt(line.quantity, locale) };
      default:
        return { label: line.meter, qty: formatExactInt(line.quantity, locale) };
    }
  };

  const account = summary?.account;
  const isFrozen = account?.status === 'frozen';
  const remainingDisplay = !account
    ? '—'
    : isFrozen
      ? t('profile.creditsFrozen')
      : formatUsdMicros(account.availableUsdMicros);

  const filterOptions: readonly { key: CreditLedgerCategory; label: string }[] = [
    { key: '', label: t('credits.filterAll') },
    { key: 'llm', label: t('credits.filterLlm') },
    { key: 'sandbox', label: t('credits.filterSandbox') },
    { key: 'adjustment', label: t('credits.filterAdjustment') },
  ];

  return (
    <div className="relative flex h-full flex-col bg-[var(--canvas-base)]">
      <FloatingTopBar
        left={
          <FloatingNavCircle onClick={() => navigate(-1)} ariaLabel={t('common.back')} size={44}>
            <AppIcon name="back" size={20} color="var(--text-primary)" />
          </FloatingNavCircle>
        }
        center={t('credits.title')}
        right={
          isRegular ? (
            <div className="flex h-[34px] shrink-0 items-center rounded-[10px] bg-[var(--fill-secondary)] px-1">
              <button
                type="button"
                aria-label={t('calendar.previousMonth')}
                onClick={() => {
                  setSelectedDay(null);
                  setMonth((prev) => shiftYearMonth(prev, -1));
                }}
                className="yuki-pressable flex size-7 items-center justify-center rounded-[7px] border-0 bg-transparent transition-colors hover:bg-[var(--fill-subtle)]"
              >
                <AppIcon name="back" size={15} color="var(--text-primary)" />
              </button>
              <button
                type="button"
                aria-label={t('credits.backToCurrentMonth')}
                onClick={() => {
                  setSelectedDay(null);
                  setMonth(currentMonth);
                }}
                className="tabular-nums border-0 bg-transparent px-2 text-[13px] font-semibold text-[var(--text-primary)]"
              >
                {formatMonthLabel(month, locale)}
              </button>
              <button
                type="button"
                disabled={!canGoNextMonth}
                aria-label={t('calendar.nextMonth')}
                onClick={() => {
                  if (!canGoNextMonth) return;
                  setSelectedDay(null);
                  setMonth((prev) => shiftYearMonth(prev, 1));
                }}
                className="yuki-pressable flex size-7 items-center justify-center rounded-[7px] border-0 bg-transparent transition-colors hover:bg-[var(--fill-subtle)] disabled:opacity-40"
              >
                <AppIcon
                  name="chevron-right"
                  size={15}
                  color={canGoNextMonth ? 'var(--text-primary)' : 'var(--text-tertiary)'}
                />
              </button>
            </div>
          ) : (
            <LiquidGlassSurface
              variant="island"
              radius={22}
              floating
              className="flex h-[44px] shrink-0 items-center px-1"
            >
              <button
                type="button"
                aria-label={t('calendar.previousMonth')}
                onClick={() => {
                  setSelectedDay(null);
                  setMonth((prev) => shiftYearMonth(prev, -1));
                }}
                className="yuki-pressable yuki-touch-target flex size-8 items-center justify-center rounded-full border-0 bg-transparent"
              >
                <AppIcon name="back" size={16} color="var(--text-primary)" />
              </button>
              <button
                type="button"
                aria-label={t('credits.backToCurrentMonth')}
                onClick={() => {
                  setSelectedDay(null);
                  setMonth(currentMonth);
                }}
                className="tabular-nums border-0 bg-transparent px-1.5 text-[13px] font-semibold text-[var(--text-primary)]"
              >
                {formatMonthLabel(month, locale)}
              </button>
              <button
                type="button"
                disabled={!canGoNextMonth}
                aria-label={t('calendar.nextMonth')}
                onClick={() => {
                  if (!canGoNextMonth) return;
                  setSelectedDay(null);
                  setMonth((prev) => shiftYearMonth(prev, 1));
                }}
                className="yuki-pressable yuki-touch-target flex size-8 items-center justify-center rounded-full border-0 bg-transparent disabled:opacity-40"
              >
                <AppIcon
                  name="chevron-right"
                  size={16}
                  color={canGoNextMonth ? 'var(--text-primary)' : 'var(--text-tertiary)'}
                />
              </button>
            </LiquidGlassSurface>
          )
        }
      />

      <div className="yuki-scroll yuki-scroll-with-topbar min-h-0 flex-1 overflow-y-auto px-4 pt-[calc(72px+env(safe-area-inset-top,0px))] pb-8">
        <div className="mx-auto flex w-full max-w-[600px] flex-col gap-3">

        {/* 2x2 KPI Bento Grid */}
        <div className="grid grid-cols-2 gap-2.5">
          <KpiTile
            label={t('credits.monthlySpend')}
            value={summary ? formatUsdMicros(summary.totals.spendUsdMicros) : '—'}
            active={metric === 'spend'}
            accent={METRIC_ACCENT.spend[isDark ? 'dark' : 'light']}
            onClick={() => setMetric('spend')}
          />
          <KpiTile
            label={t('credits.monthlyTokens')}
            value={summary ? formatCompactTokens(summary.totals.totalTokens) : '—'}
            active={metric === 'tokens'}
            accent={METRIC_ACCENT.tokens[isDark ? 'dark' : 'light']}
            onClick={() => setMetric('tokens')}
          />
          <KpiTile
            label={t('credits.sandboxDuration')}
            value={summary ? formatDuration(summary.totals.sandboxSeconds) : '—'}
            active={metric === 'sandbox'}
            accent={METRIC_ACCENT.sandbox[isDark ? 'dark' : 'light']}
            onClick={() => setMetric('sandbox')}
          />
          <KpiTile
            label={t('credits.remainingBalance')}
            value={remainingDisplay}
            active={false}
            accent={isFrozen ? palette.danger : palette.success}
            valueColor={
              isFrozen || (account && account.availableUsdMicros <= 0)
                ? palette.danger
                : palette.text
            }
            onClick={() => setBalanceModalOpen(true)}
          />
        </div>

        {/* Monthly Heatmap Card */}
        <BentoCard padding={12} radius={HEATMAP_RADIUS} contentClassName="flex flex-col gap-2.5">
          <div className="flex items-center justify-between gap-2">
            <div className="flex min-w-0 items-center gap-2">
              <span className="size-2 shrink-0 rounded-full" style={{ backgroundColor: activeAccent }} />
              <span className="truncate text-[14px] font-bold text-[var(--text-primary)]">
                {heatmapTitle}
              </span>
            </div>

            {selectedDay ? (
              <button
                type="button"
                onClick={() => setSelectedDay(null)}
                className="yuki-pressable tabular-nums shrink-0 border-0 px-2.5 py-1 text-[12px] font-semibold"
                style={{
                  backgroundColor: 'var(--fill-subtle)',
                  borderRadius: concentric(HEATMAP_RADIUS, 12),
                  color: activeAccent,
                }}
              >
                {`${formatDayShort(selectedDay.date, locale)} · ${formatMetricValue(selectedDay, metric)}`}
              </button>
            ) : (
              <span className="tabular-nums shrink-0 text-[12px] font-medium text-[var(--text-secondary)]">
                {summaryLoading ? '…' : t('credits.activeDays', { count: activeDaysCount })}
              </span>
            )}
          </div>

          <MonthlyHeatmap
            month={month}
            days={summary?.days ?? []}
            metric={metric}
            selectedDate={selectedDay?.date ?? null}
            onSelectDate={setSelectedDay}
            legendLowLabel={t('credits.legendLow')}
            legendHighLabel={t('credits.legendHigh')}
            weekdayLabels={weekdayLabels}
          />
        </BentoCard>

        {/* Ledger Section Header + Filter Pills */}
        <div className="flex items-center justify-between gap-2 pt-1">
          <span className="ml-1 text-[13px] font-semibold text-[var(--text-secondary)]">
            {t('credits.ledgerTitle')}
          </span>
          <div className="yuki-snap-x flex gap-1.5 overflow-x-auto">
            {filterOptions.map((opt) => {
              const selected = category === opt.key;
              return (
                <button
                  key={opt.key || 'all'}
                  type="button"
                  aria-pressed={selected}
                  onClick={() => setCategory(opt.key)}
                  className="yuki-pressable yuki-touch-target min-h-[32px] shrink-0 rounded-full border-0 px-3 text-[12px] font-semibold"
                  style={{
                    backgroundColor: selected ? 'var(--accent-fill)' : 'var(--fill-subtle)',
                    color: selected ? '#FFFFFF' : 'var(--text-secondary)',
                  }}
                >
                  {opt.label}
                </button>
              );
            })}
          </div>
        </div>

        {/* Ledger Entries */}
        {ledgerLoading ? (
          <div className="flex justify-center py-12">
            <Loader2 className="size-6 animate-spin text-[var(--accent)]" />
          </div>
        ) : entries.length === 0 ? (
          <div className="flex flex-col items-center gap-2.5 py-12">
            <AppIcon name="wallet" size={30} color="var(--text-tertiary)" />
            <p className="text-[14px] text-[var(--text-secondary)]">{t('credits.emptyLedger')}</p>
          </div>
        ) : (
          <div className="flex flex-col gap-2">
            {entries.map((item) => {
              const meta = resolveEntryMeta(item);
              const isPositive = item.deltaUsdMicros > 0;
              const primaryTitle = item.assistantName
                ? `${meta.title} · ${item.assistantName}`
                : meta.title;
              return (
                <button
                  key={item.id}
                  type="button"
                  onClick={() => setDetailEntry(item)}
                  className="yuki-pressable flex w-full items-center gap-3 border-0 bg-[var(--card-surface)] px-3.5 py-3 text-left"
                  style={{ borderRadius: 18 }}
                >
                  <div
                    className="flex size-[34px] shrink-0 items-center justify-center rounded-[10px]"
                    style={{ backgroundColor: meta.color }}
                  >
                    <AppIcon name={meta.icon} size={16} color="#FFFFFF" />
                  </div>
                  <div className="min-w-0 flex-1">
                    <p className="truncate text-[14.5px] font-semibold text-[var(--text-primary)]">
                      {primaryTitle}
                    </p>
                    <p className="tabular-nums truncate text-[12px] text-[var(--text-secondary)]">
                      {`${formatLedgerTimestamp(item.createdAt, locale)} · ${t('credits.balanceShort', {
                        amount: formatUsdMicros(item.balanceAfterUsdMicros),
                      })}`}
                    </p>
                  </div>
                  <span
                    className="tabular-nums shrink-0 text-[15px] font-bold"
                    style={{ color: isPositive ? 'var(--success)' : 'var(--text-primary)' }}
                  >
                    {formatSignedUsdMicros(item.deltaUsdMicros)}
                  </span>
                </button>
              );
            })}

            {hasMore ? (
              <button
                type="button"
                disabled={loadingMore}
                onClick={() => void handleLoadMore()}
                className="yuki-pressable mt-1 flex h-[42px] w-full items-center justify-center border-0 bg-[var(--card-surface)] text-[14px] font-semibold text-[var(--accent)]"
                style={{ borderRadius: Radii.control }}
              >
                {loadingMore ? (
                  <Loader2 className="size-4 animate-spin text-[var(--accent)]" aria-hidden="true" />
                ) : (
                  t('common.loadMore')
                )}
              </button>
            ) : null}
          </div>
        )}
        </div>
      </div>

      {/* Balance Modal */}
      <GlassModal
        visible={balanceModalOpen}
        onClose={() => setBalanceModalOpen(false)}
        position="center"
        ariaLabel={t('credits.remainingBalance')}
      >
        <div className="flex flex-col items-center gap-3 text-center">
          <div
            className="flex size-12 items-center justify-center rounded-full"
            style={{ backgroundColor: 'var(--success-soft)' }}
          >
            <AppIcon name="wallet" size={24} color="var(--success)" />
          </div>
          <h2 className="text-[18px] font-bold text-[var(--text-primary)]">
            {t('credits.remainingBalance')}
          </h2>
          <p className="text-[14px] leading-[20px] text-[var(--text-secondary)]">
            {t('credits.contactAdminChange')}
          </p>
          {account ? (
            <div className="w-full space-y-2 py-1 text-left">
              <div className="flex justify-between text-[14px]">
                <span className="text-[var(--text-secondary)]">{t('credits.availableAmount')}</span>
                <span
                  className="tabular-nums font-bold"
                  style={{ color: isFrozen ? 'var(--danger)' : 'var(--text-primary)' }}
                >
                  {remainingDisplay}
                </span>
              </div>
              {account.reservedUsdMicros > 0 ? (
                <div className="flex justify-between text-[14px]">
                  <span className="text-[var(--text-secondary)]">
                    {t('credits.reservedAmount')}
                  </span>
                  <span className="tabular-nums font-semibold text-[var(--warning)]">
                    {formatUsdMicros(account.reservedUsdMicros)}
                  </span>
                </div>
              ) : null}
            </div>
          ) : null}
          <button
            type="button"
            onClick={() => setBalanceModalOpen(false)}
            className="yuki-pressable flex h-[46px] w-full items-center justify-center border-0 text-[15px] font-semibold text-white"
            style={{ borderRadius: MODAL_INNER_RADIUS, backgroundColor: 'var(--accent-fill)' }}
          >
            {t('common.done')}
          </button>
        </div>
      </GlassModal>

      {/* Ledger Entry Detail Modal */}
      <GlassModal
        visible={detailEntry !== null}
        onClose={() => setDetailEntry(null)}
        position="bottom"
        ariaLabel={t('credits.detailTitle')}
      >
        {detailEntry ? (
          <div className="flex flex-col gap-3">
            <h2 className="text-center text-[17px] font-bold text-[var(--text-primary)]">
              {resolveEntryMeta(detailEntry).title}
            </h2>
            <p className="tabular-nums text-center text-[26px] font-bold text-[var(--text-primary)]">
              {formatSignedUsdMicros(detailEntry.deltaUsdMicros)}
            </p>
            <div className="flex flex-col gap-2 text-[13.5px]">
              {detailEntry.assistantName ? (
                <div className="flex justify-between gap-2">
                  <span className="text-[var(--text-secondary)]">{t('chat.assistant')}</span>
                  <span className="font-semibold text-[var(--text-primary)]">
                    {detailEntry.assistantName}
                  </span>
                </div>
              ) : null}
              <div className="flex justify-between gap-2">
                <span className="text-[var(--text-secondary)]">{t('credits.balanceAfter')}</span>
                <span className="tabular-nums font-semibold text-[var(--text-primary)]">
                  {formatUsdMicros(detailEntry.balanceAfterUsdMicros)}
                </span>
              </div>
              {detailEntry.reason ? (
                <div className="flex justify-between gap-2">
                  <span className="text-[var(--text-secondary)]">{t('credits.detailReason')}</span>
                  <span className="text-right text-[var(--text-primary)]">{detailEntry.reason}</span>
                </div>
              ) : null}
              {detailEntry.usageLines?.length ? (
                <div className="mt-1 flex flex-col gap-1.5 rounded-[12px] bg-[var(--fill-secondary)] p-3">
                  {detailEntry.usageLines.map((line, i) => {
                    const formatted = formatUsageLine(line);
                    return (
                      <div key={i} className="flex justify-between gap-2 text-[12.5px]">
                        <span className="truncate text-[var(--text-secondary)]">
                          {formatted.label}
                        </span>
                        <span className="tabular-nums shrink-0 font-semibold text-[var(--text-primary)]">
                          {formatted.qty} · {formatUsdMicros(line.usdMicros)}
                        </span>
                      </div>
                    );
                  })}
                </div>
              ) : null}
            </div>
            <button
              type="button"
              onClick={() => setDetailEntry(null)}
              className="yuki-pressable mt-1 flex h-[46px] w-full items-center justify-center border-0 text-[15px] font-semibold text-[var(--text-primary)]"
              style={{ borderRadius: MODAL_INNER_RADIUS, backgroundColor: 'var(--fill-subtle)' }}
            >
              {t('credits.gotIt')}
            </button>
          </div>
        ) : null}
      </GlassModal>
    </div>
  );
}
