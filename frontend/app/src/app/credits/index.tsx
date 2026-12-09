import { useRouter } from 'expo-router';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  ActivityIndicator,
  FlatList,
  RefreshControl,
  ScrollView,
  StyleSheet,
  View,
} from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import {
  getDailyMetricValue,
  METRIC_ACCENT,
  MonthlyHeatmap,
  type HeatmapMetric,
} from '@/components/credits/monthly-heatmap';
import { BentoCard } from '@/components/glass/bento-card';
import { GlassModal, MODAL_INNER_RADIUS } from '@/components/glass/glass-modal';
import { GlassStage } from '@/components/glass/glass-stage';
import { JellyPressable } from '@/components/glass/jelly-pressable';
import { LiquidGlassSurface } from '@/components/glass/liquid-glass-surface';
import { showAppToast } from '@/components/glass/toast-host';
import { AppIcon, type AppIconName } from '@/components/ui/app-icon';
import { AppText as Text } from '@/components/ui/app-text';
import { ApiError } from '@/lib/api/client';
import { yukiApi } from '@/lib/api/yuki';
import {
  formatUsdMicros,
  formatWeekday,
  WEEKDAYS_MONDAY_FIRST,
} from '@/lib/formatters/chat';
import { hapticSegment, hapticTap } from '@/lib/haptics';
import { useAppTranslation } from '@/lib/i18n/provider';
import type {
  CreditDailyBucket,
  CreditLedgerCategory,
  CreditLedgerEntry,
  CreditMonthlySummary,
  CreditUsageLine,
} from '@/lib/types/api';
import { useAppTheme } from '@/theme/theme-provider';
import { concentric, Radii, Typography } from '@/theme/tokens';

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
  if (locale.startsWith('zh') || locale.startsWith('ja')) {
    return `${year}年${month}月`;
  }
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
  if (locale.startsWith('zh') || locale.startsWith('ja')) {
    return `${m}月${d}日`;
  }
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

function formatFullTimestamp(iso: string, locale: string): string {
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return iso;
  try {
    return new Intl.DateTimeFormat(locale, {
      year: 'numeric',
      month: '2-digit',
      day: '2-digit',
      hour: '2-digit',
      minute: '2-digit',
      second: '2-digit',
      hour12: false,
    }).format(d);
  } catch {
    return iso;
  }
}

function formatSignedUsdMicros(deltaMicros: number): string {
  const sign = deltaMicros > 0 ? '+' : deltaMicros < 0 ? '-' : '';
  return `${sign}${formatUsdMicros(Math.abs(deltaMicros))}`;
}

export default function CreditsLedgerScreen() {
  const { t, locale } = useAppTranslation();
  const { palette } = useAppTheme();
  const isDark = palette.mode === 'dark';
  const insets = useSafeAreaInsets();
  const router = useRouter();

  const currentMonth = useMemo(() => getCurrentYearMonth(), []);
  const tzOffsetMinutes = useMemo(() => -new Date().getTimezoneOffset(), []);

  const [month, setMonth] = useState(currentMonth);
  const [metric, setMetric] = useState<HeatmapMetric>('tokens');
  const [selectedDay, setSelectedDay] = useState<CreditDailyBucket | null>(null);
  const [category, setCategory] = useState<CreditLedgerCategory>('');

  const [summary, setSummary] = useState<CreditMonthlySummary | null>(null);
  const [loadedSummaryMonth, setLoadedSummaryMonth] = useState<string | null>(null);

  const [entries, setEntries] = useState<CreditLedgerEntry[]>([]);
  const [loadedLedgerKey, setLoadedLedgerKey] = useState<string | null>(null);
  const [refreshing, setRefreshing] = useState(false);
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
      if (s === 0) return t('credits.durationSeconds', { count: 0 });
      if (s < 60) return t('credits.durationSeconds', { count: s });
      const totalMin = Math.floor(s / 60);
      if (totalMin < 60) return t('credits.durationMinutes', { count: totalMin });
      const hours = Math.floor(totalMin / 60);
      const minutes = totalMin % 60;
      return t('credits.durationHoursMinutes', { hours, minutes });
    },
    [t],
  );

  const weekdayLabels = useMemo(
    () => WEEKDAYS_MONDAY_FIRST.map((day) => formatWeekday(day, true, locale)),
    [locale],
  );

  const fetchMonthData = useCallback(
    async (
      targetMonth: string,
      targetCategory: CreditLedgerCategory,
      opts: { skipSummary?: boolean } = {},
    ) => {
      const seq = ++requestSeqRef.current;
      try {
        const [sumRes, ledRes] = await Promise.all([
          opts.skipSummary
            ? Promise.resolve(null)
            : yukiApi.getCreditSummary(targetMonth, tzOffsetMinutes),
          yukiApi.listCreditLedger({
            month: targetMonth,
            tz_offset: tzOffsetMinutes,
            category: targetCategory,
            limit: PAGE_SIZE,
            offset: 0,
          }),
        ]);
        if (seq !== requestSeqRef.current) return;
        if (sumRes) {
          setSummary(sumRes);
          setLoadedSummaryMonth(targetMonth);
        }
        const items = ledRes.items ?? [];
        setEntries(items);
        setLoadedLedgerKey(`${targetMonth}|${targetCategory}`);
        setHasMore(items.length >= PAGE_SIZE);
      } catch (err) {
        if (seq !== requestSeqRef.current) return;
        setLoadedSummaryMonth(targetMonth);
        setLoadedLedgerKey(`${targetMonth}|${targetCategory}`);
        showAppToast(
          err instanceof ApiError ? err.message : t('credits.loadFailed'),
          'error',
        );
      } finally {
        if (seq === requestSeqRef.current) {
          setRefreshing(false);
        }
      }
    },
    [t, tzOffsetMinutes],
  );

  const handleRefresh = useCallback(() => {
    setRefreshing(true);
    void fetchMonthData(month, category);
  }, [fetchMonthData, month, category]);

  useEffect(() => {
    let active = true;
    const seq = ++requestSeqRef.current;
    Promise.all([
      yukiApi.getCreditSummary(month, tzOffsetMinutes),
      yukiApi.listCreditLedger({
        month,
        tz_offset: tzOffsetMinutes,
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
        showAppToast(
          err instanceof ApiError ? err.message : t('credits.loadFailed'),
          'error',
        );
      });
    return () => {
      active = false;
    };
  }, [month, category, tzOffsetMinutes, t]);

  const handleLoadMore = useCallback(async () => {
    if (loadingMore || ledgerLoading || !hasMore) return;
    setLoadingMore(true);
    try {
      const res = await yukiApi.listCreditLedger({
        month,
        tz_offset: tzOffsetMinutes,
        category,
        limit: PAGE_SIZE,
        offset: entries.length,
      });
      const next = res.items ?? [];
      setEntries((prev) => {
        const seen = new Set(prev.map((item) => item.id));
        const merged = [...prev];
        for (const item of next) {
          if (!seen.has(item.id)) merged.push(item);
        }
        return merged;
      });
      setHasMore(next.length >= PAGE_SIZE);
    } catch {
      // Keep existing entries intact on transient load-more failure.
    } finally {
      setLoadingMore(false);
    }
  }, [loadingMore, ledgerLoading, hasMore, month, tzOffsetMinutes, category, entries.length]);

  const canGoNextMonth = month < currentMonth;

  const handlePrevMonth = () => {
    hapticSegment();
    setSelectedDay(null);
    setMonth((prev) => shiftYearMonth(prev, -1));
  };

  const handleNextMonth = () => {
    if (!canGoNextMonth) return;
    hapticSegment();
    setSelectedDay(null);
    setMonth((prev) => shiftYearMonth(prev, 1));
  };

  const handleJumpCurrentMonth = () => {
    if (month === currentMonth) return;
    hapticTap();
    setSelectedDay(null);
    setMonth(currentMonth);
  };

  const handleSelectMetric = (next: HeatmapMetric) => {
    hapticSegment();
    setMetric(next);
  };

  const handleSelectCategory = (next: CreditLedgerCategory) => {
    if (next === category) return;
    hapticSegment();
    setCategory(next);
  };

  const activeAccent = METRIC_ACCENT[metric][isDark ? 'dark' : 'light'];

  const activeDaysCount = useMemo(() => {
    if (!summary?.days) return 0;
    return summary.days.filter((d) => getDailyMetricValue(d, metric) > 0).length;
  }, [summary, metric]);

  const formatMetricValue = useCallback(
    (day: CreditDailyBucket, m: HeatmapMetric): string => {
      switch (m) {
        case 'spend':
          return formatUsdMicros(day.spend_usd_micros);
        case 'tokens':
          return `${formatCompactTokens(day.total_tokens)} tokens`;
        case 'sandbox':
          return formatDuration(day.sandbox_seconds);
      }
    },
    [formatDuration],
  );

  const heatmapTitle = useMemo(() => {
    switch (metric) {
      case 'spend':
        return t('credits.heatmapTitleSpend');
      case 'tokens':
        return t('credits.heatmapTitleTokens');
      case 'sandbox':
        return t('credits.heatmapTitleSandbox');
    }
  }, [metric, t]);

  const resolveEntryMeta = useCallback(
    (entry: CreditLedgerEntry): { title: string; icon: AppIconName; color: string } => {
      if (entry.kind === 'grant') {
        return { title: t('credits.kindGrant'), icon: 'sparkles', color: palette.success };
      }
      if (entry.kind === 'reversal') {
        return { title: t('credits.kindReversal'), icon: 'refresh', color: palette.success };
      }
      if (entry.kind === 'adjustment') {
        return {
          title: t('credits.kindAdjustment'),
          icon: 'wallet',
          color: entry.delta_usd_micros >= 0 ? palette.success : palette.warning,
        };
      }
      switch (entry.source_type) {
        case 'llm':
          return { title: t('credits.kindUsageLlm'), icon: 'chat', color: palette.accent };
        case 'sandbox':
          return { title: t('credits.kindUsageSandbox'), icon: 'desktop', color: palette.success };
        case 'search':
          return { title: t('credits.kindUsageSearch'), icon: 'globe', color: palette.purple };
        default:
          return { title: t('credits.kindUsageOther'), icon: 'wallet', color: palette.warning };
      }
    },
    [palette, t],
  );

  const formatUsageLineLabel = useCallback(
    (line: CreditUsageLine): { label: string; quantityText: string } => {
      const modelId = line.dimensions?.model_id;
      switch (line.meter) {
        case 'input_tokens':
          return {
            label: modelId ? `${t('credits.meterInputTokens')} (${modelId})` : t('credits.meterInputTokens'),
            quantityText: formatExactInt(line.quantity, locale),
          };
        case 'cached_input_tokens':
          return {
            label: modelId ? `${t('credits.meterCachedTokens')} (${modelId})` : t('credits.meterCachedTokens'),
            quantityText: formatExactInt(line.quantity, locale),
          };
        case 'output_tokens':
          return {
            label: modelId ? `${t('credits.meterOutputTokens')} (${modelId})` : t('credits.meterOutputTokens'),
            quantityText: formatExactInt(line.quantity, locale),
          };
        case 'seconds':
          return {
            label: t('credits.meterSeconds'),
            quantityText: formatDuration(line.quantity),
          };
        case 'calls':
          return {
            label: t('credits.meterCalls'),
            quantityText: formatExactInt(line.quantity, locale),
          };
        default:
          return {
            label: line.meter,
            quantityText: formatExactInt(line.quantity, locale),
          };
      }
    },
    [formatDuration, locale, t],
  );

  const account = summary?.account;
  const isFrozen = account?.status === 'frozen';
  const remainingDisplay = !account
    ? '—'
    : isFrozen
      ? t('profile.creditsFrozen')
      : formatUsdMicros(account.available_usd_micros);

  const filterOptions: { key: CreditLedgerCategory; label: string }[] = [
    { key: '', label: t('credits.filterAll') },
    { key: 'llm', label: t('credits.filterLlm') },
    { key: 'sandbox', label: t('credits.filterSandbox') },
    { key: 'adjustment', label: t('credits.filterAdjustment') },
  ];

  const renderLedgerItem = ({ item }: { item: CreditLedgerEntry }) => {
    const meta = resolveEntryMeta(item);
    const isPositive = item.delta_usd_micros > 0;
    const primaryTitle = item.assistant_name
      ? `${meta.title} · ${item.assistant_name}`
      : meta.title;

    return (
      <JellyPressable
        onPress={() => {
          hapticTap();
          setDetailEntry(item);
        }}
        style={styles.ledgerRowWrap}
      >
        <View style={[styles.ledgerRow, { backgroundColor: palette.cardSurface }]}>
          <View style={[styles.ledgerIconBadge, { backgroundColor: meta.color }]}>
            <AppIcon name={meta.icon} size={16} color="#FFFFFF" />
          </View>
          <View style={styles.ledgerMid}>
            <Text numberOfLines={1} style={[styles.ledgerTitle, { color: palette.text }]}>
              {primaryTitle}
            </Text>
            <Text
              numberOfLines={1}
              style={[styles.ledgerSub, Typography.tabular, { color: palette.textSecondary }]}
            >
              {`${formatLedgerTimestamp(item.created_at, locale)} · ${t('credits.balanceShort', {
                amount: formatUsdMicros(item.balance_after_usd_micros),
              })}`}
            </Text>
          </View>
          <View style={styles.ledgerRight}>
            <Text
              numberOfLines={1}
              style={[
                styles.ledgerAmount,
                Typography.tabular,
                { color: isPositive ? palette.success : palette.text },
              ]}
            >
              {formatSignedUsdMicros(item.delta_usd_micros)}
            </Text>
          </View>
        </View>
      </JellyPressable>
    );
  };

  return (
    <GlassStage>
      <View style={styles.root}>
        {/* 顶部固定区域（导航 + 月份切换 + 4 项指标卡 + 3D 月度热力图） */}
        <View style={[styles.fixedTop, { paddingTop: insets.top + 8 }]}>
          <View style={styles.topBar}>
            <View style={styles.topBarLeft}>
              <JellyPressable compact onPress={() => router.back()}>
                <LiquidGlassSurface
                  variant="island"
                  radius={20}
                  style={styles.backBtn}
                  contentStyle={styles.backBtnInner}
                >
                  <AppIcon name="back" size={20} color={palette.text} />
                </LiquidGlassSurface>
              </JellyPressable>
              <Text numberOfLines={1} style={[styles.screenTitle, { color: palette.text }]}>
                {t('credits.title')}
              </Text>
            </View>

            <LiquidGlassSurface
              variant="island"
              radius={19}
              style={styles.monthSwitcher}
              contentStyle={styles.monthSwitcherInner}
            >
              <JellyPressable compact onPress={handlePrevMonth} style={styles.monthArrowBtn}>
                <AppIcon name="back" size={16} color={palette.text} />
              </JellyPressable>
              <JellyPressable compact onPress={handleJumpCurrentMonth} style={styles.monthLabelBtn}>
                <Text
                  numberOfLines={1}
                  style={[styles.monthLabelText, Typography.tabular, { color: palette.text }]}
                >
                  {formatMonthLabel(month, locale)}
                </Text>
              </JellyPressable>
              <JellyPressable
                compact
                disabled={!canGoNextMonth}
                onPress={handleNextMonth}
                style={[styles.monthArrowBtn, !canGoNextMonth && styles.monthArrowDisabled]}
              >
                <AppIcon
                  name="chevron-right"
                  size={16}
                  color={canGoNextMonth ? palette.text : palette.textTertiary}
                />
              </JellyPressable>
            </LiquidGlassSurface>
          </View>

          {/* 4 项核心指标（2x2 紧凑 Bento 磁贴：前三项切换 3D 热力图，第四项点击弹「联系管理员变更」） */}
          <View style={styles.kpiGrid}>
            <View style={styles.kpiRow}>
              <KpiTile
                label={t('credits.monthlySpend')}
                value={summary ? formatUsdMicros(summary.totals.spend_usd_micros) : '—'}
                active={metric === 'spend'}
                accent={METRIC_ACCENT.spend[isDark ? 'dark' : 'light']}
                onPress={() => handleSelectMetric('spend')}
              />
              <KpiTile
                label={t('credits.monthlyTokens')}
                value={summary ? formatCompactTokens(summary.totals.total_tokens) : '—'}
                active={metric === 'tokens'}
                accent={METRIC_ACCENT.tokens[isDark ? 'dark' : 'light']}
                onPress={() => handleSelectMetric('tokens')}
              />
            </View>
            <View style={styles.kpiRow}>
              <KpiTile
                label={t('credits.sandboxDuration')}
                value={summary ? formatDuration(summary.totals.sandbox_seconds) : '—'}
                active={metric === 'sandbox'}
                accent={METRIC_ACCENT.sandbox[isDark ? 'dark' : 'light']}
                onPress={() => handleSelectMetric('sandbox')}
              />
              <KpiTile
                label={t('credits.remainingBalance')}
                value={remainingDisplay}
                active={false}
                accent={isFrozen ? palette.danger : palette.success}
                valueColor={
                  isFrozen || (account && account.available_usd_micros <= 0)
                    ? palette.danger
                    : palette.text
                }
                onPress={() => {
                  hapticTap();
                  setBalanceModalOpen(true);
                }}
              />
            </View>
          </View>

          {/* 月度 3D 等轴测热力图卡片 */}
          <BentoCard padding={12} radius={HEATMAP_RADIUS} style={styles.heatmapCard}>
            <View style={styles.heatmapHeader}>
              <View style={styles.heatmapTitleGroup}>
                <View style={[styles.heatmapDot, { backgroundColor: activeAccent }]} />
                <Text numberOfLines={1} style={[styles.heatmapTitle, { color: palette.text }]}>
                  {heatmapTitle}
                </Text>
              </View>

              {selectedDay ? (
                <JellyPressable
                  compact
                  onPress={() => {
                    hapticTap();
                    setSelectedDay(null);
                  }}
                >
                  <View
                    style={[
                      styles.dayCalloutPill,
                      {
                        backgroundColor: palette.fillSubtle,
                        borderRadius: concentric(HEATMAP_RADIUS, 12),
                      },
                    ]}
                  >
                    <Text
                      numberOfLines={1}
                      style={[
                        styles.dayCalloutText,
                        Typography.tabular,
                        { color: activeAccent },
                      ]}
                    >
                      {`${formatDayShort(selectedDay.date, locale)} · ${formatMetricValue(selectedDay, metric)}`}
                    </Text>
                  </View>
                </JellyPressable>
              ) : (
                <Text
                  numberOfLines={1}
                  style={[styles.activeDaysText, Typography.tabular, { color: palette.textSecondary }]}
                >
                  {summaryLoading ? '…' : t('credits.activeDays', { count: activeDaysCount })}
                </Text>
              )}
            </View>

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

          {/* 流水列表区标题与轻筛选胶囊 */}
          <View style={styles.ledgerHeaderRow}>
            <Text style={[styles.ledgerSectionTitle, { color: palette.textSecondary }]}>
              {t('credits.ledgerTitle')}
            </Text>
            <ScrollView
              horizontal
              showsHorizontalScrollIndicator={false}
              contentContainerStyle={styles.filterPillsRow}
            >
              {filterOptions.map((opt) => {
                const selected = category === opt.key;
                return (
                  <JellyPressable
                    key={opt.key || 'all'}
                    compact
                    onPress={() => handleSelectCategory(opt.key)}
                  >
                    <View
                      style={[
                        styles.filterPill,
                        {
                          backgroundColor: selected ? palette.accent : palette.fillSubtle,
                        },
                      ]}
                    >
                      <Text
                        style={[
                          styles.filterPillText,
                          { color: selected ? palette.textInverse : palette.textSecondary },
                        ]}
                      >
                        {opt.label}
                      </Text>
                    </View>
                  </JellyPressable>
                );
              })}
            </ScrollView>
          </View>
        </View>

        {/* 下半区独立滚动流水详情列表 */}
        <FlatList
          style={styles.listFlex}
          data={entries}
          keyExtractor={(item) => String(item.id)}
          renderItem={renderLedgerItem}
          contentContainerStyle={[
            styles.listContent,
            { paddingBottom: Math.max(insets.bottom, 16) + 12 },
          ]}
          showsVerticalScrollIndicator={false}
          refreshControl={
            <RefreshControl
              refreshing={refreshing}
              onRefresh={handleRefresh}
              tintColor={palette.accent}
            />
          }
          onEndReached={() => void handleLoadMore()}
          onEndReachedThreshold={0.35}
          ListEmptyComponent={
            ledgerLoading ? (
              <View style={styles.emptyWrap}>
                <ActivityIndicator color={palette.accent} />
              </View>
            ) : (
              <View style={styles.emptyWrap}>
                <AppIcon name="wallet" size={30} color={palette.textTertiary} />
                <Text style={[styles.emptyText, { color: palette.textSecondary }]}>
                  {t('credits.emptyLedger')}
                </Text>
              </View>
            )
          }
          ListFooterComponent={
            loadingMore ? (
              <View style={styles.footerLoader}>
                <ActivityIndicator size="small" color={palette.accent} />
              </View>
            ) : undefined
          }
        />

        {/* 剩余额度弹窗：「联系管理员变更」 */}
        <GlassModal visible={balanceModalOpen} onClose={() => setBalanceModalOpen(false)}>
          <View style={styles.modalBody}>
            <View style={[styles.modalIconCircle, { backgroundColor: palette.successSoft }]}>
              <AppIcon name="wallet" size={24} color={palette.success} />
            </View>
            <Text style={[styles.modalTitle, { color: palette.text }]}>
              {t('credits.remainingBalance')}
            </Text>
            <Text style={[styles.modalMessage, { color: palette.textSecondary }]}>
              {t('credits.contactAdminChange')}
            </Text>

            {account ? (
              <View style={styles.modalStatsList}>
                <View style={styles.detailKvRow}>
                  <Text style={[styles.detailKvLabel, { color: palette.textSecondary }]}>
                    {t('credits.availableAmount')}
                  </Text>
                  <Text
                    style={[
                      styles.detailKvValue,
                      Typography.tabular,
                      { color: isFrozen ? palette.danger : palette.text },
                    ]}
                  >
                    {remainingDisplay}
                  </Text>
                </View>
                {account.reserved_usd_micros > 0 ? (
                  <View style={styles.detailKvRow}>
                    <Text style={[styles.detailKvLabel, { color: palette.textSecondary }]}>
                      {t('credits.reservedAmount')}
                    </Text>
                    <Text
                      style={[
                        styles.detailKvValue,
                        Typography.tabular,
                        { color: palette.warning },
                      ]}
                    >
                      {formatUsdMicros(account.reserved_usd_micros)}
                    </Text>
                  </View>
                ) : null}
              </View>
            ) : null}

            <JellyPressable
              onPress={() => setBalanceModalOpen(false)}
              style={[
                styles.modalPrimaryBtn,
                { backgroundColor: palette.accent, borderRadius: MODAL_INNER_RADIUS },
              ]}
            >
              <Text style={[styles.modalPrimaryBtnText, { color: palette.textInverse }]}>
                {t('credits.gotIt')}
              </Text>
            </JellyPressable>
          </View>
        </GlassModal>

        {/* 流水详情弹窗 */}
        <GlassModal
          visible={detailEntry !== null}
          onClose={() => setDetailEntry(null)}
          position="bottom"
        >
          {detailEntry ? (
            <View style={styles.detailModalBody}>
              <View style={styles.detailHeader}>
                <Text
                  style={[
                    styles.detailBigAmount,
                    Typography.tabular,
                    {
                      color:
                        detailEntry.delta_usd_micros > 0 ? palette.success : palette.text,
                    },
                  ]}
                >
                  {formatSignedUsdMicros(detailEntry.delta_usd_micros)}
                </Text>
                <Text style={[styles.detailTypeSubtitle, { color: palette.textSecondary }]}>
                  {resolveEntryMeta(detailEntry).title}
                </Text>
              </View>

              <View style={styles.detailKvSection}>
                <View style={styles.detailKvRow}>
                  <Text style={[styles.detailKvLabel, { color: palette.textSecondary }]}>
                    {t('credits.balanceAfter')}
                  </Text>
                  <Text
                    style={[styles.detailKvValue, Typography.tabular, { color: palette.text }]}
                  >
                    {formatUsdMicros(detailEntry.balance_after_usd_micros)}
                  </Text>
                </View>

                <View style={styles.detailKvRow}>
                  <Text style={[styles.detailKvLabel, { color: palette.textSecondary }]}>
                    {t('credits.detailTime')}
                  </Text>
                  <Text
                    style={[styles.detailKvValue, Typography.tabular, { color: palette.text }]}
                  >
                    {formatFullTimestamp(detailEntry.created_at, locale)}
                  </Text>
                </View>

                {detailEntry.assistant_name ? (
                  <View style={styles.detailKvRow}>
                    <Text style={[styles.detailKvLabel, { color: palette.textSecondary }]}>
                      {t('credits.detailAssistant')}
                    </Text>
                    <Text style={[styles.detailKvValue, { color: palette.text }]}>
                      {detailEntry.assistant_name}
                    </Text>
                  </View>
                ) : null}

                {detailEntry.reason ? (
                  <View style={styles.detailKvRow}>
                    <Text style={[styles.detailKvLabel, { color: palette.textSecondary }]}>
                      {t('credits.detailReason')}
                    </Text>
                    <Text
                      numberOfLines={3}
                      style={[styles.detailKvValue, styles.detailReasonVal, { color: palette.text }]}
                    >
                      {detailEntry.reason}
                    </Text>
                  </View>
                ) : null}
              </View>

              {detailEntry.usage_lines && detailEntry.usage_lines.length > 0 ? (
                <View style={styles.breakdownSection}>
                  <Text style={[styles.breakdownHeading, { color: palette.textSecondary }]}>
                    {t('credits.detailBreakdown')}
                  </Text>
                  {detailEntry.usage_lines.map((line, idx) => {
                    const info = formatUsageLineLabel(line);
                    return (
                      <View key={`${line.meter}-${idx}`} style={styles.breakdownRow}>
                        <View style={styles.breakdownLeft}>
                          <Text
                            numberOfLines={1}
                            style={[styles.breakdownLabel, { color: palette.text }]}
                          >
                            {info.label}
                          </Text>
                          <Text
                            style={[
                              styles.breakdownQty,
                              Typography.tabular,
                              { color: palette.textSecondary },
                            ]}
                          >
                            {info.quantityText}
                          </Text>
                        </View>
                        <Text
                          style={[
                            styles.breakdownCost,
                            Typography.tabular,
                            { color: palette.text },
                          ]}
                        >
                          {formatUsdMicros(line.usd_micros)}
                        </Text>
                      </View>
                    );
                  })}
                </View>
              ) : null}

              <JellyPressable
                onPress={() => setDetailEntry(null)}
                style={[
                  styles.modalPrimaryBtn,
                  { backgroundColor: palette.fillSubtle, borderRadius: MODAL_INNER_RADIUS },
                ]}
              >
                <Text style={[styles.modalPrimaryBtnText, { color: palette.text }]}>
                  {t('credits.gotIt')}
                </Text>
              </JellyPressable>
            </View>
          ) : null}
        </GlassModal>
      </View>
    </GlassStage>
  );
}

interface KpiTileProps {
  label: string;
  value: string;
  active: boolean;
  accent: string;
  valueColor?: string;
  onPress: () => void;
}

function KpiTile({
  label,
  value,
  active,
  accent,
  valueColor,
  onPress,
}: KpiTileProps) {
  const { palette } = useAppTheme();

  return (
    <JellyPressable onPress={onPress} style={styles.kpiTileWrap}>
      <View
        style={[
          styles.kpiTile,
          {
            backgroundColor: palette.cardSurface,
          },
        ]}
      >
        <View style={styles.kpiLabelRow}>
          <View
            style={[
              styles.kpiIndicator,
              { backgroundColor: active ? accent : palette.fillSubtle },
            ]}
          />
          <Text
            numberOfLines={1}
            style={[
              styles.kpiLabel,
              { color: active ? accent : palette.textSecondary },
            ]}
          >
            {label}
          </Text>
        </View>
        <Text
          numberOfLines={1}
          adjustsFontSizeToFit
          minimumFontScale={0.78}
          style={[
            styles.kpiValue,
            Typography.tabular,
            { color: valueColor ?? palette.text },
          ]}
        >
          {value}
        </Text>
      </View>
    </JellyPressable>
  );
}

const styles = StyleSheet.create({
  root: {
    flex: 1,
  },
  fixedTop: {
    paddingHorizontal: 16,
    gap: 10,
  },
  topBar: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    gap: 8,
  },
  topBarLeft: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 10,
    flexShrink: 1,
  },
  backBtn: {
    width: 40,
    height: 40,
  },
  backBtnInner: {
    width: 40,
    height: 40,
    alignItems: 'center',
    justifyContent: 'center',
  },
  screenTitle: {
    fontSize: 19,
    fontWeight: '700',
    letterSpacing: -0.3,
  },
  monthSwitcher: {
    height: 38,
  },
  monthSwitcherInner: {
    flexDirection: 'row',
    alignItems: 'center',
    height: 38,
    paddingHorizontal: 4,
  },
  monthArrowBtn: {
    width: 28,
    height: 28,
    alignItems: 'center',
    justifyContent: 'center',
  },
  monthArrowDisabled: {
    opacity: 0.4,
  },
  monthLabelBtn: {
    paddingHorizontal: 6,
    height: 28,
    alignItems: 'center',
    justifyContent: 'center',
  },
  monthLabelText: {
    fontSize: 13,
    fontWeight: '600',
  },
  kpiGrid: {
    gap: 8,
  },
  kpiRow: {
    flexDirection: 'row',
    gap: 8,
  },
  kpiTileWrap: {
    flex: 1,
  },
  kpiTile: {
    borderRadius: KPI_RADIUS,
    paddingHorizontal: 13,
    paddingVertical: 11,
    gap: 5,
  },
  kpiLabelRow: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 6,
  },
  kpiIndicator: {
    width: 7,
    height: 7,
    borderRadius: 4,
  },
  kpiLabel: {
    flex: 1,
    fontSize: 12,
    fontWeight: '600',
  },
  kpiValue: {
    fontSize: 18,
    fontWeight: '700',
    letterSpacing: -0.3,
  },
  heatmapCard: {
    width: '100%',
  },
  heatmapHeader: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    gap: 8,
    marginBottom: 4,
  },
  heatmapTitleGroup: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 7,
    flexShrink: 1,
  },
  heatmapDot: {
    width: 8,
    height: 8,
    borderRadius: 4,
  },
  heatmapTitle: {
    fontSize: 13,
    fontWeight: '700',
  },
  activeDaysText: {
    fontSize: 12,
    fontWeight: '500',
  },
  dayCalloutPill: {
    paddingHorizontal: 9,
    paddingVertical: 3,
  },
  dayCalloutText: {
    fontSize: 12,
    fontWeight: '600',
  },
  ledgerHeaderRow: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    gap: 10,
    paddingTop: 2,
    paddingBottom: 4,
  },
  ledgerSectionTitle: {
    fontSize: 13,
    fontWeight: '600',
  },
  filterPillsRow: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 6,
  },
  filterPill: {
    borderRadius: Radii.pill,
    paddingHorizontal: 10,
    paddingVertical: 5,
  },
  filterPillText: {
    fontSize: 12,
    fontWeight: '600',
  },
  listFlex: {
    flex: 1,
  },
  listContent: {
    paddingHorizontal: 16,
    paddingTop: 4,
    gap: 8,
  },
  ledgerRowWrap: {
    width: '100%',
  },
  ledgerRow: {
    borderRadius: 16,
    paddingHorizontal: 13,
    paddingVertical: 11,
    flexDirection: 'row',
    alignItems: 'center',
    gap: 11,
  },
  ledgerIconBadge: {
    width: 34,
    height: 34,
    borderRadius: 10,
    alignItems: 'center',
    justifyContent: 'center',
  },
  ledgerMid: {
    flex: 1,
    gap: 2,
  },
  ledgerTitle: {
    fontSize: 14,
    fontWeight: '600',
  },
  ledgerSub: {
    fontSize: 12,
  },
  ledgerRight: {
    alignItems: 'flex-end',
  },
  ledgerAmount: {
    fontSize: 14,
    fontWeight: '700',
  },
  emptyWrap: {
    alignItems: 'center',
    justifyContent: 'center',
    paddingVertical: 44,
    gap: 10,
  },
  emptyText: {
    fontSize: 14,
    fontWeight: '500',
  },
  footerLoader: {
    paddingVertical: 16,
    alignItems: 'center',
  },
  modalBody: {
    alignItems: 'center',
    gap: 12,
  },
  modalIconCircle: {
    width: 48,
    height: 48,
    borderRadius: 24,
    alignItems: 'center',
    justifyContent: 'center',
  },
  modalTitle: {
    fontSize: 18,
    fontWeight: '700',
  },
  modalMessage: {
    fontSize: 15,
    fontWeight: '500',
    textAlign: 'center',
    lineHeight: 21,
  },
  modalStatsList: {
    width: '100%',
    gap: 8,
    paddingVertical: 6,
  },
  modalPrimaryBtn: {
    width: '100%',
    height: 46,
    alignItems: 'center',
    justifyContent: 'center',
    marginTop: 4,
  },
  modalPrimaryBtnText: {
    fontSize: 15,
    fontWeight: '600',
  },
  detailModalBody: {
    gap: 16,
  },
  detailHeader: {
    alignItems: 'center',
    gap: 4,
    paddingTop: 4,
  },
  detailBigAmount: {
    fontSize: 28,
    fontWeight: '700',
    letterSpacing: -0.5,
  },
  detailTypeSubtitle: {
    fontSize: 13,
    fontWeight: '600',
  },
  detailKvSection: {
    gap: 10,
  },
  detailKvRow: {
    flexDirection: 'row',
    alignItems: 'flex-start',
    justifyContent: 'space-between',
    gap: 12,
  },
  detailKvLabel: {
    fontSize: 13,
    fontWeight: '500',
  },
  detailKvValue: {
    fontSize: 13,
    fontWeight: '600',
    textAlign: 'right',
    flexShrink: 1,
  },
  detailReasonVal: {
    maxWidth: '68%',
  },
  breakdownSection: {
    gap: 10,
    paddingTop: 4,
  },
  breakdownHeading: {
    fontSize: 12,
    fontWeight: '600',
  },
  breakdownRow: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    gap: 10,
  },
  breakdownLeft: {
    flex: 1,
    gap: 2,
  },
  breakdownLabel: {
    fontSize: 13,
    fontWeight: '600',
  },
  breakdownQty: {
    fontSize: 12,
  },
  breakdownCost: {
    fontSize: 13,
    fontWeight: '600',
  },
});
