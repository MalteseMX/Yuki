import { Link } from 'react-router'
import {
  Activity,
  ArrowDownRight,
  ArrowUpRight,
  DollarSign,
  ShieldCheck,
  Zap,
} from 'lucide-react'
import { Area, AreaChart, ResponsiveContainer } from 'recharts'
import { Skeleton } from '@/components/ui/skeleton'
import {
  formatCompactNumber,
  formatPercent,
  formatUsdMicros,
} from '@/lib/formatters/labels'
import type { OverviewTimeSeriesPoint, PlatformOverviewMetrics } from '@/lib/types/admin'

interface OverviewKpiStripProps {
  data: PlatformOverviewMetrics | undefined
  isLoading: boolean
  windowHours: number
}

interface DeltaDisplay {
  text: string
  direction: 'up' | 'down' | 'flat'
  positive: boolean
}

function computeRelativeDelta(
  current: number,
  previous: number,
  higherIsBetter: boolean,
): DeltaDisplay | null {
  if (previous <= 0 && current <= 0) {
    return null
  }
  if (previous <= 0) {
    return { text: '新增', direction: 'up', positive: higherIsBetter }
  }
  const pct = ((current - previous) / previous) * 100
  if (Math.abs(pct) < 0.1) {
    return { text: '持平', direction: 'flat', positive: true }
  }
  const up = pct > 0
  return {
    text: `${up ? '+' : ''}${pct.toFixed(1)}%`,
    direction: up ? 'up' : 'down',
    positive: up ? higherIsBetter : !higherIsBetter,
  }
}

function computePointDelta(
  currentRatio: number,
  previousRatio: number,
  higherIsBetter: boolean,
): DeltaDisplay | null {
  if (currentRatio === 0 && previousRatio === 0) {
    return null
  }
  const pp = (currentRatio - previousRatio) * 100
  if (Math.abs(pp) < 0.1) {
    return { text: '持平', direction: 'flat', positive: true }
  }
  const up = pp > 0
  return {
    text: `${up ? '+' : ''}${pp.toFixed(1)} pp`,
    direction: up ? 'up' : 'down',
    positive: up ? higherIsBetter : !higherIsBetter,
  }
}

export function OverviewKpiStrip({ data, isLoading, windowHours }: OverviewKpiStripProps) {
  const prev = data?.previous
  const series: OverviewTimeSeriesPoint[] = data?.timeSeries ?? []

  const totalReqs = data?.totalRequests ?? 0
  const failedReqs = data?.failedRequests ?? 0
  const successRate = totalReqs > 0 ? (totalReqs - failedReqs) / totalReqs : 1
  const blockRate =
    data && data.totalToolCalls > 0 ? data.blockedToolCalls / data.totalToolCalls : 0
  const burnRatePerHourMicros =
    data && windowHours > 0 ? Math.round(data.totalCostMicros / windowHours) : 0

  const costDelta = data && prev
    ? computeRelativeDelta(data.totalCostMicros, prev.totalCostMicros, false)
    : null
  const reqDelta = data && prev
    ? computeRelativeDelta(data.totalRequests, prev.totalRequests, true)
    : null
  const cacheDelta = data && prev
    ? computePointDelta(data.promptCacheHitRate, prev.promptCacheHitRate, true)
    : null
  const toolDelta = data && prev
    ? computeRelativeDelta(data.totalToolCalls, prev.totalToolCalls, true)
    : null

  const costSpark = series.map((p, idx) => ({ i: idx, v: p.costMicros / 1_000_000 }))
  const reqSpark = series.map((p, idx) => ({ i: idx, v: p.requestCount }))
  const cacheSpark = series.map((p, idx) => ({
    i: idx,
    v: p.inputTokens > 0 ? (p.cachedTokens / p.inputTokens) * 100 : 0,
  }))
  const toolSpark = series.map((p, idx) => ({ i: idx, v: p.toolCalls }))

  return (
    <section aria-label="核心运营北极星指标" className="grid gap-3.5 sm:grid-cols-2 xl:grid-cols-4">
      <KpiCard
        loading={isLoading}
        title="周期累计成本"
        icon={<DollarSign className="size-4 text-(--chart-1)" strokeWidth={1.75} aria-hidden="true" />}
        value={data ? formatUsdMicros(data.totalCostMicros) : '$0.00'}
        delta={costDelta}
        footnote={`燃烧率 ${formatUsdMicros(burnRatePerHourMicros)}/h · 输出 ${formatCompactNumber(data?.totalOutputTokens ?? 0)}`}
        sparkData={costSpark}
        sparkColor="var(--chart-1)"
        sparkId="kpi-cost"
      />

      <KpiCard
        loading={isLoading}
        title="模型调用总量"
        icon={<Activity className="size-4 text-(--chart-2)" strokeWidth={1.75} aria-hidden="true" />}
        value={data ? `${formatCompactNumber(totalReqs)} 次` : '0 次'}
        delta={reqDelta}
        footnote={`成功率 ${formatPercent(successRate)} · 失败 ${formatCompactNumber(failedReqs)} 次`}
        footnoteWarn={failedReqs > 0 && successRate < 0.98}
        sparkData={reqSpark}
        sparkColor="var(--chart-2)"
        sparkId="kpi-reqs"
        to="/runs"
      />

      <KpiCard
        loading={isLoading}
        title="Prompt Cache 命中"
        icon={<Zap className="size-4 text-(--chart-3)" strokeWidth={1.75} aria-hidden="true" />}
        value={data ? formatPercent(data.promptCacheHitRate) : '0.0%'}
        delta={cacheDelta}
        footnote={`命中 ${formatCompactNumber(data?.totalCachedTokens ?? 0)} / 输入 ${formatCompactNumber(data?.totalInputTokens ?? 0)}`}
        sparkData={cacheSpark}
        sparkColor="var(--chart-3)"
        sparkId="kpi-cache"
      />

      <KpiCard
        loading={isLoading}
        title="工具调用与安全拦截"
        icon={<ShieldCheck className="size-4 text-(--chart-4)" strokeWidth={1.75} aria-hidden="true" />}
        value={data ? `${formatCompactNumber(data.totalToolCalls)} 次` : '0 次'}
        delta={toolDelta}
        footnote={`安全拦截 ${formatCompactNumber(data?.blockedToolCalls ?? 0)} 次（${formatPercent(blockRate)}）`}
        footnoteWarn={(data?.blockedToolCalls ?? 0) > 0}
        sparkData={toolSpark}
        sparkColor="var(--chart-4)"
        sparkId="kpi-tools"
        to="/tool-calls"
      />
    </section>
  )
}

function KpiCard({
  loading,
  title,
  icon,
  value,
  delta,
  footnote,
  footnoteWarn = false,
  sparkData,
  sparkColor,
  sparkId,
  to,
}: {
  loading: boolean
  title: string
  icon: React.ReactNode
  value: string
  delta: DeltaDisplay | null
  footnote: string
  footnoteWarn?: boolean
  sparkData: Array<{ i: number; v: number }>
  sparkColor: string
  sparkId: string
  to?: string
}) {
  const hasSparkValues = sparkData.some((p) => p.v > 0)

  const content = (
    <div className="flex h-full flex-col justify-between gap-3">
      <div className="flex items-center justify-between gap-2">
        <span className="flex items-center gap-1.5 text-xs font-medium text-muted-foreground">
          {icon}
          <span>{title}</span>
        </span>
        {delta ? (
          <span
            className={`inline-flex items-center gap-0.5 rounded-full px-2 py-0.5 text-[11px] font-medium tabular-nums ${
              delta.direction === 'flat'
                ? 'bg-(--fill-2) text-muted-foreground'
                : delta.positive
                  ? 'bg-(--status-success-bg) text-(--status-success-fg)'
                  : 'bg-(--status-warning-bg) text-(--status-warning-fg)'
            }`}
          >
            {delta.direction === 'up' ? (
              <ArrowUpRight className="size-3" strokeWidth={2.2} aria-hidden="true" />
            ) : delta.direction === 'down' ? (
              <ArrowDownRight className="size-3" strokeWidth={2.2} aria-hidden="true" />
            ) : null}
            {delta.text}
          </span>
        ) : to ? (
          <ArrowUpRight
            className="size-3.5 text-muted-foreground transition-transform duration-150 group-hover:translate-x-0.5 group-hover:-translate-y-0.5 group-hover:text-(--accent-text)"
            strokeWidth={1.75}
            aria-hidden="true"
          />
        ) : null}
      </div>

      {loading ? (
        <div className="space-y-2.5">
          <Skeleton className="h-8 w-28 rounded-[8px]" />
          <Skeleton className="h-9 w-full rounded-[8px]" />
          <Skeleton className="h-3.5 w-36 rounded-[6px]" />
        </div>
      ) : (
        <>
          <div className="flex items-end justify-between gap-3">
            <div className="text-[26px] leading-none font-bold tracking-[-0.02em] tabular-nums text-foreground">
              {value}
            </div>
            <div className="h-9 w-24 shrink-0" aria-hidden="true">
              {hasSparkValues ? (
                <ResponsiveContainer width="100%" height="100%">
                  <AreaChart data={sparkData} margin={{ top: 2, right: 2, bottom: 2, left: 2 }}>
                    <defs>
                      <linearGradient id={sparkId} x1="0" y1="0" x2="0" y2="1">
                        <stop offset="0%" stopColor={sparkColor} stopOpacity={0.28} />
                        <stop offset="100%" stopColor={sparkColor} stopOpacity={0.0} />
                      </linearGradient>
                    </defs>
                    <Area
                      type="monotone"
                      dataKey="v"
                      stroke={sparkColor}
                      strokeWidth={1.75}
                      fill={`url(#${sparkId})`}
                      isAnimationActive={false}
                    />
                  </AreaChart>
                </ResponsiveContainer>
              ) : (
                <div className="flex h-full items-end">
                  <div className="h-px w-full bg-(--separator)" />
                </div>
              )}
            </div>
          </div>

          <p
            className={`truncate text-xs tabular-nums ${
              footnoteWarn ? 'font-medium text-(--status-warning-fg)' : 'text-muted-foreground'
            }`}
          >
            {footnote}
          </p>
        </>
      )}
    </div>
  )

  if (to) {
    return (
      <Link
        to={to}
        className="apple-surface group block rounded-[18px] p-5 transition-shadow duration-200 hover:shadow-(--shadow-card-hover)"
      >
        {content}
      </Link>
    )
  }

  return <div className="apple-surface rounded-[18px] p-5">{content}</div>
}
