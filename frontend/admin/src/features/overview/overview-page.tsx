import { useMemo } from 'react'
import type { ReactNode } from 'react'
import { Link } from 'react-router'
import { useQuery } from '@tanstack/react-query'
import {
  Activity,
  ArrowUpRight,
  BarChart3,
  Bot,
  Check,
  Clock,
  Copy,
  DollarSign,
  PlayCircle,
  RefreshCw,
  ShieldCheck,
  Users,
  Wallet,
  Zap,
} from 'lucide-react'
import {
  Bar,
  BarChart,
  CartesianGrid,
  ResponsiveContainer,
  Tooltip as RechartsTooltip,
  XAxis,
  YAxis,
} from 'recharts'
import { EmptyState } from '@/components/common/empty-state'
import { PageHeader } from '@/components/common/page-header'
import { QueryErrorCard } from '@/components/common/query-error-card'
import { SegmentedControl } from '@/components/common/segmented-control'
import { StatusBadge } from '@/components/common/status-badge'
import { Button } from '@/components/ui/button'
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card'
import { Skeleton } from '@/components/ui/skeleton'
import {
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from '@/components/ui/table'
import { useClipboard } from '@/hooks/use-clipboard'
import { useUrlFilters } from '@/hooks/use-url-filters'
import { adminApi } from '@/lib/api/admin'
import { queryKeys } from '@/lib/api/query-keys'
import {
  formatCompactNumber,
  formatLatencyMs,
  formatPercent,
  formatUsdMicros,
  maskIdentifier,
} from '@/lib/formatters/labels'

type TimeRangeKey = '24h' | '7d' | '30d'

const RANGE_HOURS: Record<TimeRangeKey, number> = {
  '24h': 24,
  '7d': 24 * 7,
  '30d': 24 * 30,
}

const RANGE_OPTIONS: Array<{ value: TimeRangeKey; label: string }> = [
  { value: '24h', label: '近 24 小时' },
  { value: '7d', label: '近 7 天' },
  { value: '30d', label: '近 30 天' },
]

const OVERVIEW_DEFAULTS = { range: '24h' }

export function OverviewPage() {
  const { values, setFilters } = useUrlFilters(OVERVIEW_DEFAULTS)
  const range: TimeRangeKey =
    values.range === '7d' || values.range === '30d' ? values.range : '24h'
  const { copiedKey, copy } = useClipboard()

  const { data, isLoading, isFetching, isError, error, refetch } = useQuery({
    queryKey: queryKeys.overview.byRange(range),
    queryFn: () => {
      const now = new Date()
      const from = new Date(now.getTime() - RANGE_HOURS[range] * 3600 * 1000)
      return adminApi.getOverview({ from: from.toISOString(), to: now.toISOString() })
    },
    staleTime: 30_000,
  })

  const op = data?.operational

  const successRate =
    data && data.totalRequests > 0
      ? (data.totalRequests - data.failedRequests) / data.totalRequests
      : 1

  const modelChartData = useMemo(() => {
    if (!data?.modelBreakdowns) {
      return []
    }
    return data.modelBreakdowns.slice(0, 8).map((item) => ({
      model: item.model,
      costUsd: Number((item.costMicros / 1_000_000).toFixed(4)),
      requests: item.requestCount,
    }))
  }, [data])

  return (
    <div className="mx-auto max-w-7xl space-y-5">
      <PageHeader
        title="运营总览"
        badge={
          data?.analyticsSource === 'disabled' ? (
            <StatusBadge label="用量统计未开启" tone="warning" />
          ) : data?.analyticsSource === 'degraded' ? (
            <StatusBadge label="用量统计降级" tone="destructive" />
          ) : null
        }
        actions={
          <>
            <SegmentedControl
              ariaLabel="选择统计时间范围"
              value={range}
              onValueChange={(next) => setFilters({ range: next })}
              options={RANGE_OPTIONS}
            />
            <Button
              type="button"
              variant="outline"
              size="sm"
              disabled={isFetching}
              onClick={() => void refetch()}
            >
              <RefreshCw
                className={`size-3.5 ${isFetching ? 'animate-spin' : ''}`}
                strokeWidth={1.75}
              />
              刷新
            </Button>
          </>
        }
      />

      {isError ? <QueryErrorCard error={error} onRetry={() => void refetch()} /> : null}

      <section aria-label="平台运行概览" className="grid gap-3.5 sm:grid-cols-2 lg:grid-cols-4">
        <StatCard
          loading={isLoading}
          title="注册用户"
          icon={<Users className="size-4 text-(--accent)" strokeWidth={1.75} aria-hidden="true" />}
          value={op ? `${formatCompactNumber(op.totalUsers)} 人` : '0 人'}
          meta={
            op
              ? `正常 ${formatCompactNumber(op.activeUsers)} · 停用 ${formatCompactNumber(op.suspendedUsers)}`
              : '—'
          }
          to="/users"
        />
        <StatCard
          loading={isLoading}
          title="已创建助手"
          icon={<Bot className="size-4 text-(--accent)" strokeWidth={1.75} aria-hidden="true" />}
          value={op ? `${formatCompactNumber(op.totalAssistants)} 个` : '0 个'}
          meta="前往助手模板管理默认配置"
          to="/templates"
        />
        <StatCard
          loading={isLoading}
          title="平台额度池余额"
          icon={<Wallet className="size-4 text-(--accent)" strokeWidth={1.75} aria-hidden="true" />}
          value={op ? formatUsdMicros(op.totalCreditBalanceMicros) : '$0.00'}
          meta={
            op
              ? op.frozenCreditAccounts > 0
                ? `冻结账户 ${op.frozenCreditAccounts} 个`
                : '全部额度账户状态正常'
              : '—'
          }
          highlight={Boolean(op && op.frozenCreditAccounts > 0)}
          to="/credits"
        />
        <StatCard
          loading={isLoading}
          title="实时任务与待审批"
          icon={
            <PlayCircle className="size-4 text-(--accent)" strokeWidth={1.75} aria-hidden="true" />
          }
          value={op ? `${formatCompactNumber(op.runningRuns)} 运行中` : '0 运行中'}
          meta={
            op
              ? `待审批 ${op.pendingApprovals} · 超步强停 ${op.forceStoppedRuns}`
              : '—'
          }
          highlight={Boolean(op && (op.pendingApprovals > 0 || op.forceStoppedRuns > 0))}
          to={op && op.pendingApprovals > 0 ? '/tool-calls?tab=approvals' : '/runs'}
        />
      </section>

      <section aria-label="模型与工具遥测指标" className="grid gap-3.5 sm:grid-cols-2 lg:grid-cols-4">
        <StatCard
          loading={isLoading}
          title="模型调用总量"
          icon={
            <Activity className="size-4 text-muted-foreground" strokeWidth={1.75} aria-hidden="true" />
          }
          value={data ? `${formatCompactNumber(data.totalRequests)} 次` : '0 次'}
          meta={
            data
              ? `成功率 ${formatPercent(successRate)} · 失败 ${formatCompactNumber(data.failedRequests)} 次`
              : '—'
          }
        />
        <StatCard
          loading={isLoading}
          title="缓存命中率"
          icon={<Zap className="size-4 text-muted-foreground" strokeWidth={1.75} aria-hidden="true" />}
          value={data ? formatPercent(data.promptCacheHitRate) : '0.0%'}
          meta={
            data
              ? `命中 ${formatCompactNumber(data.totalCachedTokens)} / 输入 ${formatCompactNumber(data.totalInputTokens)}`
              : '—'
          }
        />
        <StatCard
          loading={isLoading}
          title="周期累计成本"
          icon={
            <DollarSign className="size-4 text-muted-foreground" strokeWidth={1.75} aria-hidden="true" />
          }
          value={data ? formatUsdMicros(data.totalCostMicros) : '$0.00'}
          meta={
            data
              ? `输出 ${formatCompactNumber(data.totalOutputTokens)} · 思考 ${formatCompactNumber(data.totalReasoningTokens)}`
              : '—'
          }
        />
        <StatCard
          loading={isLoading}
          title="工具调用与拦截"
          icon={
            <ShieldCheck
              className="size-4 text-muted-foreground"
              strokeWidth={1.75}
              aria-hidden="true"
            />
          }
          value={data ? `${formatCompactNumber(data.totalToolCalls)} 次` : '0 次'}
          meta={data ? `安全拦截 ${formatCompactNumber(data.blockedToolCalls)} 次` : '—'}
          to="/tool-calls"
        />
      </section>

      <section aria-label="响应延迟分布" className="grid gap-3.5 lg:grid-cols-2">
        <Card>
          <CardHeader className="pb-2">
            <CardTitle className="flex items-center gap-2 text-[14px]">
              <Clock className="size-4 text-muted-foreground" strokeWidth={1.75} aria-hidden="true" />
              首字响应延迟（TTFT）
            </CardTitle>
          </CardHeader>
          <CardContent>
            {isLoading ? (
              <div className="grid grid-cols-3 gap-3">
                <Skeleton className="h-16 rounded-[12px]" />
                <Skeleton className="h-16 rounded-[12px]" />
                <Skeleton className="h-16 rounded-[12px]" />
              </div>
            ) : (
              <div className="grid grid-cols-3 gap-3">
                <PercentileTile label="P50" value={formatLatencyMs(data?.ttft.p50Ms ?? 0)} />
                <PercentileTile label="P95" value={formatLatencyMs(data?.ttft.p95Ms ?? 0)} />
                <PercentileTile label="P99" value={formatLatencyMs(data?.ttft.p99Ms ?? 0)} />
              </div>
            )}
          </CardContent>
        </Card>

        <Card>
          <CardHeader className="pb-2">
            <CardTitle className="flex items-center gap-2 text-[14px]">
              <Clock className="size-4 text-muted-foreground" strokeWidth={1.75} aria-hidden="true" />
              完整生成耗时
            </CardTitle>
          </CardHeader>
          <CardContent>
            {isLoading ? (
              <div className="grid grid-cols-3 gap-3">
                <Skeleton className="h-16 rounded-[12px]" />
                <Skeleton className="h-16 rounded-[12px]" />
                <Skeleton className="h-16 rounded-[12px]" />
              </div>
            ) : (
              <div className="grid grid-cols-3 gap-3">
                <PercentileTile label="P50" value={formatLatencyMs(data?.duration.p50Ms ?? 0)} />
                <PercentileTile label="P95" value={formatLatencyMs(data?.duration.p95Ms ?? 0)} />
                <PercentileTile label="P99" value={formatLatencyMs(data?.duration.p99Ms ?? 0)} />
              </div>
            )}
          </CardContent>
        </Card>
      </section>

      <section aria-label="成本归因与消耗排行" className="grid gap-3.5 lg:grid-cols-5">
        <Card className="lg:col-span-3">
          <CardHeader className="pb-2">
            <CardTitle className="text-[14px]">模型成本归因</CardTitle>
          </CardHeader>
          <CardContent>
            {isLoading ? (
              <Skeleton className="h-64 w-full rounded-[12px]" />
            ) : modelChartData.length === 0 ? (
              <EmptyState icon={<BarChart3 className="size-5" />} title="当前时间段暂无模型调用记录" />
            ) : (
              <div className="space-y-4">
                <figure className="space-y-1.5">
                  <div className="h-56 w-full">
                    <ResponsiveContainer width="100%" height="100%">
                      <BarChart data={modelChartData} margin={{ top: 8, right: 8, left: 0, bottom: 0 }}>
                        <CartesianGrid strokeDasharray="3 3" vertical={false} stroke="var(--separator)" />
                        <XAxis
                          dataKey="model"
                          tickLine={false}
                          axisLine={false}
                          fontSize={12}
                          fill="var(--label-2)"
                        />
                        <YAxis
                          tickLine={false}
                          axisLine={false}
                          fontSize={12}
                          tickFormatter={(v: number) => `$${v}`}
                          fill="var(--label-2)"
                        />
                        <RechartsTooltip
                          formatter={(value: unknown) => [`$${Number(value ?? 0).toFixed(4)}`, '累计成本']}
                          contentStyle={{
                            borderRadius: '14px',
                            border: 'none',
                            boxShadow: 'var(--shadow-popover)',
                            backgroundColor: 'var(--popover)',
                            color: 'var(--popover-foreground)',
                            fontSize: '12px',
                          }}
                        />
                        <Bar dataKey="costUsd" fill="var(--chart-1)" radius={[8, 8, 0, 0]} maxBarSize={42} />
                      </BarChart>
                    </ResponsiveContainer>
                  </div>
                  <figcaption className="text-xs text-muted-foreground">
                    按模型统计的前 {modelChartData.length} 项周期成本（美元），下方表格提供完整精确明细。
                  </figcaption>
                </figure>

                <Table caption="各模型调用次数与成本明细">
                  <TableHeader>
                    <TableRow>
                      <TableHead>模型</TableHead>
                      <TableHead className="text-right">调用次数</TableHead>
                      <TableHead className="text-right">输入 / 缓存</TableHead>
                      <TableHead className="text-right">输出</TableHead>
                      <TableHead className="text-right">成本</TableHead>
                    </TableRow>
                  </TableHeader>
                  <TableBody>
                    {data?.modelBreakdowns.map((item) => (
                      <TableRow key={item.model}>
                        <TableCell className="font-mono text-xs font-medium">{item.model}</TableCell>
                        <TableCell className="text-right tabular-nums">
                          {formatCompactNumber(item.requestCount)}
                        </TableCell>
                        <TableCell className="text-right tabular-nums text-muted-foreground">
                          {formatCompactNumber(item.inputTokens)} /{' '}
                          {formatCompactNumber(item.cachedTokens)}
                        </TableCell>
                        <TableCell className="text-right tabular-nums text-muted-foreground">
                          {formatCompactNumber(item.outputTokens)}
                        </TableCell>
                        <TableCell className="text-right font-medium tabular-nums">
                          {formatUsdMicros(item.costMicros)}
                        </TableCell>
                      </TableRow>
                    ))}
                  </TableBody>
                </Table>
              </div>
            )}
          </CardContent>
        </Card>

        <Card className="lg:col-span-2">
          <CardHeader className="pb-2">
            <CardTitle className="text-[14px]">助手消耗排行</CardTitle>
          </CardHeader>
          <CardContent>
            {isLoading ? (
              <div className="space-y-2.5">
                <Skeleton className="h-10 w-full rounded-[10px]" />
                <Skeleton className="h-10 w-full rounded-[10px]" />
                <Skeleton className="h-10 w-full rounded-[10px]" />
              </div>
            ) : !data?.assistantBreakdowns.length ? (
              <EmptyState icon={<Activity className="size-5" />} title="暂无助手消耗记录" />
            ) : (
              <Table caption="助手成本消耗排行">
                <TableHeader>
                  <TableRow>
                    <TableHead>助手</TableHead>
                    <TableHead className="text-right">调用</TableHead>
                    <TableHead className="text-right">成本</TableHead>
                  </TableRow>
                </TableHeader>
                <TableBody>
                  {data.assistantBreakdowns.map((item) => {
                    const label = maskIdentifier(item.assistantId)
                    const isCopied = copiedKey === item.assistantId
                    return (
                      <TableRow key={item.assistantId}>
                        <TableCell>
                          <div className="flex items-center gap-1.5">
                            <span className="font-mono text-xs font-medium">{label}</span>
                            <Button
                              type="button"
                              variant="ghost"
                              size="icon-xs"
                              aria-label={`复制 ${label} 完整编号`}
                              onClick={() =>
                                void copy(item.assistantId, {
                                  key: item.assistantId,
                                  successMessage: '已复制助手编号',
                                })
                              }
                            >
                              {isCopied ? (
                                <Check className="size-3 text-(--status-success-fg)" />
                              ) : (
                                <Copy className="size-3 text-muted-foreground" />
                              )}
                            </Button>
                          </div>
                        </TableCell>
                        <TableCell className="text-right tabular-nums text-muted-foreground">
                          {formatCompactNumber(item.requestCount)}
                        </TableCell>
                        <TableCell className="text-right font-medium tabular-nums">
                          {formatUsdMicros(item.costMicros)}
                        </TableCell>
                      </TableRow>
                    )
                  })}
                </TableBody>
              </Table>
            )}
          </CardContent>
        </Card>
      </section>
    </div>
  )
}

function StatCard({
  loading,
  title,
  icon,
  value,
  meta,
  highlight = false,
  to,
}: {
  loading: boolean
  title: string
  icon: ReactNode
  value: string
  meta: string
  highlight?: boolean
  to?: string
}) {
  const inner = (
    <>
      <div className="flex items-center justify-between gap-2">
        <span className="text-xs font-medium text-muted-foreground">{title}</span>
        <span className="flex items-center gap-1">
          {icon}
          {to ? (
            <ArrowUpRight
              className="size-3.5 text-muted-foreground transition-transform duration-150 group-hover:translate-x-0.5 group-hover:-translate-y-0.5 group-hover:text-(--accent-text)"
              strokeWidth={1.75}
              aria-hidden="true"
            />
          ) : null}
        </span>
      </div>
      {loading ? (
        <div className="mt-3 space-y-2">
          <Skeleton className="h-7 w-24 rounded-[8px]" />
          <Skeleton className="h-4 w-32 rounded-[6px]" />
        </div>
      ) : (
        <div className="mt-2.5">
          <div className="text-[22px] leading-tight font-semibold tracking-tight tabular-nums text-foreground">
            {value}
          </div>
          <p
            className={`mt-1 truncate text-xs tabular-nums ${
              highlight ? 'font-medium text-(--status-warning-fg)' : 'text-muted-foreground'
            }`}
          >
            {meta}
          </p>
        </div>
      )}
    </>
  )

  if (to) {
    return (
      <Link
        to={to}
        className="apple-surface group block rounded-[18px] p-5 transition-shadow duration-200 hover:shadow-(--shadow-card-hover)"
      >
        {inner}
      </Link>
    )
  }

  return <div className="apple-surface rounded-[18px] p-5">{inner}</div>
}

function PercentileTile({ label, value }: { label: string; value: string }) {
  return (
    <div className="rounded-[14px] bg-(--bg-grouped) px-4 py-3.5">
      <div className="text-xs font-medium text-muted-foreground">{label}</div>
      <div className="mt-1 text-lg font-semibold tabular-nums text-foreground">{value}</div>
    </div>
  )
}
