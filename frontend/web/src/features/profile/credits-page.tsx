import {
  ApiError,
  formatUsdMicros,
  formatWeekday,
  WEEKDAYS_MONDAY_FIRST,
  type AppIconName,
  type CreditDailyBucket,
  type CreditLedgerCategory,
  type CreditLedgerEntry,
  type CreditMonthlySummary,
  type CreditUsageLine,
} from '@yuki/core';
import { ChevronLeft, ChevronRight, Loader2, Wallet } from 'lucide-react';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { toast } from 'sonner';
import { yukiApi } from '@/adapters/api.ts';
import { EmptyState } from '@/components/common/empty-state.tsx';
import { SegmentedControl } from '@/components/common/segmented-control.tsx';
import {
  getDailyMetricValue,
  METRIC_ACCENT,
  type HeatmapMetric,
} from '@/components/credits/heatmap-utils.ts';
import { MonthlyHeatmap } from '@/components/credits/monthly-heatmap.tsx';
import { AppIcon } from '@/components/ui/app-icon.tsx';
import { Button } from '@/components/ui/button.tsx';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card.tsx';
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog.tsx';
import {
  Sheet,
  SheetContent,
  SheetDescription,
  SheetHeader,
  SheetTitle,
} from '@/components/ui/sheet.tsx';
import { WorkspaceTopBar } from '@/layouts/workspace-topbar.tsx';
import { cn } from '@/lib/cn.ts';
import { useAppTranslation } from '@/stores/i18n-context.tsx';
import { useAppTheme } from '@/stores/theme-context.tsx';

const PAGE_SIZE = 30;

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

function KpiCard({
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
      className={cn(
        'flex flex-col gap-1.5 rounded-2xl border-0 p-4 text-left transition-colors',
        active ? 'ring-1 ring-(--border-subtle)' : 'hover:bg-(--fill-1)',
      )}
      style={{
        backgroundColor: active
          ? `color-mix(in srgb, ${accent} 8%, var(--bg-cell))`
          : 'var(--bg-cell)',
      }}
    >
      <div className="flex items-center gap-1.5">
        <span
          className="size-2 shrink-0 rounded-full"
          style={{ backgroundColor: active ? accent : 'var(--fill-3)' }}
        />
        <span
          className="truncate text-[12px] font-medium"
          style={{ color: active ? accent : 'var(--label-2)' }}
        >
          {label}
        </span>
      </div>
      <span
        className="tabular-nums truncate text-[22px] leading-tight font-bold tracking-[-0.02em]"
        style={{ color: valueColor ?? 'var(--label)' }}
      >
        {value}
      </span>
    </button>
  );
}

export function CreditsPage() {
  const { t, locale } = useAppTranslation();
  const { palette, mode } = useAppTheme();
  const isDark = mode === 'dark';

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

  const resolveEntryMeta = (
    entry: CreditLedgerEntry,
  ): { title: string; icon: AppIconName; color: string } => {
    if (entry.kind === 'grant')
      return { title: t('credits.kindGrant'), icon: 'sparkles', color: palette.success };
    if (entry.kind === 'reversal')
      return { title: t('credits.kindReversal'), icon: 'refresh', color: palette.success };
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
          label: modelId
            ? `${t('credits.meterInputTokens')} (${modelId})`
            : t('credits.meterInputTokens'),
          qty: formatExactInt(line.quantity, locale),
        };
      case 'cached_input_tokens':
        return {
          label: modelId
            ? `${t('credits.meterCachedTokens')} (${modelId})`
            : t('credits.meterCachedTokens'),
          qty: formatExactInt(line.quantity, locale),
        };
      case 'output_tokens':
        return {
          label: modelId
            ? `${t('credits.meterOutputTokens')} (${modelId})`
            : t('credits.meterOutputTokens'),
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

  const filterOptions: Array<{ value: CreditLedgerCategory; label: string }> = [
    { value: '', label: t('credits.filterAll') },
    { value: 'llm', label: t('credits.filterLlm') },
    { value: 'sandbox', label: t('credits.filterSandbox') },
    { value: 'adjustment', label: t('credits.filterAdjustment') },
  ];

  return (
    <div className="flex h-full flex-col bg-(--bg-grouped)">
      <WorkspaceTopBar
        title={t('credits.title')}
        actions={
          <div className="flex h-8 items-center rounded-lg bg-(--fill-2) px-1">
            <Button
              type="button"
              variant="ghost"
              size="icon-xs"
              aria-label={t('calendar.previousMonth')}
              onClick={() => {
                setSelectedDay(null);
                setMonth((prev) => shiftYearMonth(prev, -1));
              }}
            >
              <ChevronLeft className="size-4" />
            </Button>
            <button
              type="button"
              aria-label={t('credits.backToCurrentMonth')}
              onClick={() => {
                setSelectedDay(null);
                setMonth(currentMonth);
              }}
              className="tabular-nums border-0 bg-transparent px-2 text-[12.5px] font-medium text-foreground"
            >
              {formatMonthLabel(month, locale)}
            </button>
            <Button
              type="button"
              variant="ghost"
              size="icon-xs"
              disabled={!canGoNextMonth}
              aria-label={t('calendar.nextMonth')}
              onClick={() => {
                if (!canGoNextMonth) return;
                setSelectedDay(null);
                setMonth((prev) => shiftYearMonth(prev, 1));
              }}
            >
              <ChevronRight className="size-4" />
            </Button>
          </div>
        }
      />

      <div className="yuki-scroll min-h-0 flex-1 overflow-y-auto px-6 py-6">
        <div className="mx-auto flex w-full max-w-5xl flex-col gap-5">
          {/* 4 KPI Cards */}
          <div className="grid grid-cols-2 gap-3 lg:grid-cols-4">
            <KpiCard
              label={t('credits.monthlySpend')}
              value={summary ? formatUsdMicros(summary.totals.spendUsdMicros) : '—'}
              active={metric === 'spend'}
              accent={METRIC_ACCENT.spend[isDark ? 'dark' : 'light']}
              onClick={() => setMetric('spend')}
            />
            <KpiCard
              label={t('credits.monthlyTokens')}
              value={summary ? formatCompactTokens(summary.totals.totalTokens) : '—'}
              active={metric === 'tokens'}
              accent={METRIC_ACCENT.tokens[isDark ? 'dark' : 'light']}
              onClick={() => setMetric('tokens')}
            />
            <KpiCard
              label={t('credits.sandboxDuration')}
              value={summary ? formatDuration(summary.totals.sandboxSeconds) : '—'}
              active={metric === 'sandbox'}
              accent={METRIC_ACCENT.sandbox[isDark ? 'dark' : 'light']}
              onClick={() => setMetric('sandbox')}
            />
            <KpiCard
              label={t('credits.remainingBalance')}
              value={remainingDisplay}
              active={false}
              accent={isFrozen ? palette.danger : palette.success}
              valueColor={
                isFrozen || (account && account.availableUsdMicros <= 0)
                  ? 'var(--status-danger-fg)'
                  : undefined
              }
              onClick={() => setBalanceModalOpen(true)}
            />
          </div>

          {/* 2-Column Main Area: Heatmap + Ledger */}
          <div className="grid grid-cols-1 items-start gap-5 lg:grid-cols-[360px_1fr]">
            <Card>
              <CardHeader className="flex flex-row items-center justify-between gap-2 pb-3">
                <div className="flex min-w-0 items-center gap-2">
                  <span
                    className="size-2 shrink-0 rounded-full"
                    style={{ backgroundColor: activeAccent }}
                  />
                  <CardTitle className="truncate">{heatmapTitle}</CardTitle>
                </div>

                {selectedDay ? (
                  <button
                    type="button"
                    onClick={() => setSelectedDay(null)}
                    className="tabular-nums shrink-0 rounded-full border-0 bg-(--fill-2) px-2.5 py-0.5 text-[11.5px] font-medium"
                    style={{ color: activeAccent }}
                  >
                    {`${formatDayShort(selectedDay.date, locale)} · ${formatMetricValue(selectedDay, metric)}`}
                  </button>
                ) : (
                  <span className="tabular-nums shrink-0 text-[12px] text-muted-foreground">
                    {summaryLoading ? '…' : t('credits.activeDays', { count: activeDaysCount })}
                  </span>
                )}
              </CardHeader>
              <CardContent>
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
              </CardContent>
            </Card>

            <Card>
              <CardHeader className="flex flex-wrap items-center justify-between gap-3 pb-3">
                <CardTitle>{t('credits.ledgerTitle')}</CardTitle>
                <SegmentedControl
                  value={category}
                  onValueChange={setCategory}
                  options={filterOptions}
                  ariaLabel={t('credits.ledgerTitle')}
                />
              </CardHeader>
              <CardContent className="p-0">
                {ledgerLoading ? (
                  <div className="flex justify-center py-14">
                    <Loader2 className="size-6 animate-spin text-(--accent)" />
                  </div>
                ) : entries.length === 0 ? (
                  <EmptyState
                    icon={<Wallet className="size-5" />}
                    title={t('credits.emptyLedger')}
                  />
                ) : (
                  <div className="divide-y divide-(--border-subtle)">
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
                          className="flex w-full items-center gap-3 border-0 bg-transparent px-5 py-3 text-left transition-colors hover:bg-(--fill-1)"
                        >
                          <div
                            className="flex size-8 shrink-0 items-center justify-center rounded-lg"
                            style={{ backgroundColor: meta.color }}
                          >
                            <AppIcon name={meta.icon} size={15} color="#FFFFFF" />
                          </div>
                          <div className="min-w-0 flex-1">
                            <p className="truncate text-[13.5px] font-medium text-foreground">
                              {primaryTitle}
                            </p>
                            <p className="tabular-nums truncate text-[11.5px] text-muted-foreground">
                              {`${formatLedgerTimestamp(item.createdAt, locale)} · ${t('credits.balanceShort', {
                                amount: formatUsdMicros(item.balanceAfterUsdMicros),
                              })}`}
                            </p>
                          </div>
                          <span
                            className={cn(
                              'tabular-nums shrink-0 text-[13.5px] font-semibold',
                              isPositive ? 'text-(--status-success-fg)' : 'text-foreground',
                            )}
                          >
                            {formatSignedUsdMicros(item.deltaUsdMicros)}
                          </span>
                        </button>
                      );
                    })}

                    {hasMore ? (
                      <div className="p-3 text-center">
                        <Button
                          type="button"
                          variant="ghost"
                          size="sm"
                          disabled={loadingMore}
                          onClick={() => void handleLoadMore()}
                        >
                          {loadingMore ? (
                            <Loader2 className="size-4 animate-spin" aria-hidden="true" />
                          ) : (
                            t('common.loadMore')
                          )}
                        </Button>
                      </div>
                    ) : null}
                  </div>
                )}
              </CardContent>
            </Card>
          </div>
        </div>
      </div>

      {/* Balance Dialog */}
      <Dialog open={balanceModalOpen} onOpenChange={setBalanceModalOpen}>
        <DialogContent className="max-w-sm">
          <DialogHeader>
            <DialogTitle>{t('credits.remainingBalance')}</DialogTitle>
            <DialogDescription>{t('credits.contactAdminChange')}</DialogDescription>
          </DialogHeader>
          {account ? (
            <div className="space-y-2.5 rounded-xl bg-(--bg-grouped) p-4 text-[13px]">
              <div className="flex justify-between">
                <span className="text-muted-foreground">{t('credits.availableAmount')}</span>
                <span
                  className={cn(
                    'tabular-nums font-semibold',
                    isFrozen ? 'text-(--status-danger-fg)' : 'text-foreground',
                  )}
                >
                  {remainingDisplay}
                </span>
              </div>
              {account.reservedUsdMicros > 0 ? (
                <div className="flex justify-between">
                  <span className="text-muted-foreground">{t('credits.reservedAmount')}</span>
                  <span className="tabular-nums font-semibold text-(--status-warning-fg)">
                    {formatUsdMicros(account.reservedUsdMicros)}
                  </span>
                </div>
              ) : null}
            </div>
          ) : null}
          <DialogFooter>
            <Button type="button" onClick={() => setBalanceModalOpen(false)}>
              {t('common.done')}
            </Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>

      {/* Ledger Entry Detail Sheet */}
      <Sheet
        open={detailEntry !== null}
        onOpenChange={(open) => {
          if (!open) setDetailEntry(null);
        }}
      >
        <SheetContent side="right" className="w-[380px] max-w-[92vw]">
          {detailEntry ? (
            <>
              <SheetHeader>
                <SheetTitle>{resolveEntryMeta(detailEntry).title}</SheetTitle>
                <SheetDescription className="tabular-nums text-[22px] font-bold text-foreground">
                  {formatSignedUsdMicros(detailEntry.deltaUsdMicros)}
                </SheetDescription>
              </SheetHeader>

              <div className="mt-4 space-y-4 px-5 pb-6 text-[13px]">
                <div className="space-y-2.5 rounded-xl bg-(--bg-grouped) p-4">
                  {detailEntry.assistantName ? (
                    <div className="flex justify-between gap-2">
                      <span className="text-muted-foreground">{t('chat.assistant')}</span>
                      <span className="font-medium text-foreground">
                        {detailEntry.assistantName}
                      </span>
                    </div>
                  ) : null}
                  <div className="flex justify-between gap-2">
                    <span className="text-muted-foreground">{t('credits.balanceAfter')}</span>
                    <span className="tabular-nums font-medium text-foreground">
                      {formatUsdMicros(detailEntry.balanceAfterUsdMicros)}
                    </span>
                  </div>
                  {detailEntry.reason ? (
                    <div className="flex justify-between gap-2">
                      <span className="text-muted-foreground">{t('credits.detailReason')}</span>
                      <span className="text-right text-foreground">{detailEntry.reason}</span>
                    </div>
                  ) : null}
                </div>

                {detailEntry.usageLines?.length ? (
                  <div className="space-y-2 rounded-xl bg-(--bg-grouped) p-4">
                    {detailEntry.usageLines.map((line, i) => {
                      const formatted = formatUsageLine(line);
                      return (
                        <div key={i} className="flex justify-between gap-2 text-[12px]">
                          <span className="truncate text-muted-foreground">{formatted.label}</span>
                          <span className="tabular-nums shrink-0 font-medium text-foreground">
                            {formatted.qty} · {formatUsdMicros(line.usdMicros)}
                          </span>
                        </div>
                      );
                    })}
                  </div>
                ) : null}
              </div>
            </>
          ) : null}
        </SheetContent>
      </Sheet>
    </div>
  );
}
