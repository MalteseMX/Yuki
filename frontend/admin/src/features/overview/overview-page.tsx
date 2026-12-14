import { useMemo, useState } from 'react'
import type { ReactNode } from 'react'
import { useNavigate } from 'react-router'
import { useQuery } from '@tanstack/react-query'
import {
  Activity,
  AlertCircle,
  ArrowUpRight,
  BarChart3,
  Bot,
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
import { toast } from 'sonner'
import { EmptyState } from '@/components/common/empty-state'
import { Badge } from '@/components/ui/badge'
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
import { Tabs, TabsList, TabsTrigger } from '@/components/ui/tabs'
import { adminApi } from '@/lib/api/admin'
import { getErrorMessage } from '@/lib/api/error-map'
import {
  formatCompactNumber,
  formatLatencyMs,
  formatPercent,
  formatUsdMicros,
  maskIdentifier,
  toneBadgeClass,
} from '@/lib/formatters/labels'

type TimeRangeKey = '24h' | '7d' | '30d'

const RANGE_HOURS: Record<TimeRangeKey, number> = {
  '24h': 24,
  '7d': 24 * 7,
  '30d': 24 * 30,
}

export function OverviewPage() {
  const navigate = useNavigate()
  const [range, setRange] = useState<TimeRangeKey>('24h')

  const { data, isLoading, isFetching, isError, error, refetch } = useQuery({
    queryKey: ['admin', 'overview', range],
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

  const copyId = async (value: string) => {
    try {
      await navigator.clipboard.writeText(value)
      toast.success('已复制助手编号')
    } catch {
      toast.error('复制失败')
    }
  }

  return (
    <div className="mx-auto max-w-7xl space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex items-center gap-2.5">
          <h2 className="text-lg font-semibold tracking-tight">运营总览</h2>
          {data && data.analyticsSource === 'disabled' ? (
            <Badge variant="outline" className={toneBadgeClass('warning')}>
              用量统计未开启
            </Badge>
          ) : null}
          {data && data.analyticsSource === 'degraded' ? (
            <Badge variant="outline" className={toneBadgeClass('destructive')}>
              用量统计暂不可用
            </Badge>
          ) : null}
        </div>

        <div className="flex items-center gap-2">
          <Tabs
            value={range}
            onValueChange={(v) => {
              if (v) setRange(v as TimeRangeKey)
            }}
          >
            <TabsList>
              <TabsTrigger value="24h">近 24 小时</TabsTrigger>
              <TabsTrigger value="7d">近 7 天</TabsTrigger>
              <TabsTrigger value="30d">近 30 天</TabsTrigger>
            </TabsList>
          </Tabs>

          <Button
            type="button"
            variant="outline"
            size="sm"
            disabled={isFetching}
            onClick={() => void refetch()}
          >
            <RefreshCw className={`size-3.5 ${isFetching ? 'animate-spin' : ''}`} />
            刷新
          </Button>
        </div>
      </div>

      {isError ? (
        <Card className="border-destructive/30">
          <CardContent className="flex items-center justify-between gap-4 py-4">
            <div className="flex items-center gap-2.5 text-sm text-destructive">
              <AlertCircle className="size-4 shrink-0" />
              <span>{getErrorMessage(error)}</span>
            </div>
            <Button type="button" variant="outline" size="sm" onClick={() => void refetch()}>
              重试
            </Button>
          </CardContent>
        </Card>
      ) : null}

      <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
        <StatCard
          loading={isLoading}
          title="注册用户"
          icon={<Users className="size-4 text-primary" />}
          value={op ? `${formatCompactNumber(op.totalUsers)} 人` : '0 人'}
          meta={
            op
              ? `正常 ${formatCompactNumber(op.activeUsers)} · 已停用 ${formatCompactNumber(op.suspendedUsers)}`
              : '—'
          }
          onClick={() => navigate('/users')}
        />
        <StatCard
          loading={isLoading}
          title="已创建助手"
          icon={<Bot className="size-4 text-primary" />}
          value={op ? `${formatCompactNumber(op.totalAssistants)} 个` : '0 个'}
          meta="前往助手模板管理默认配置"
          onClick={() => navigate('/templates')}
        />
        <StatCard
          loading={isLoading}
          title="平台额度池余额"
          icon={<Wallet className="size-4 text-primary" />}
          value={op ? formatUsdMicros(op.totalCreditBalanceMicros) : '$0.00'}
          meta={
            op
              ? op.frozenCreditAccounts > 0
                ? `冻结账户 ${op.frozenCreditAccounts} 个`
                : '全部额度账户状态正常'
              : '—'
          }
          highlight={Boolean(op && op.frozenCreditAccounts > 0)}
          onClick={() => navigate('/credits')}
        />
        <StatCard
          loading={isLoading}
          title="实时任务与待审批"
          icon={<PlayCircle className="size-4 text-primary" />}
          value={op ? `${formatCompactNumber(op.runningRuns)} 运行中` : '0 运行中'}
          meta={
            op
              ? `待用户审批 ${op.pendingApprovals} · 超步强停 ${op.forceStoppedRuns}`
              : '—'
          }
          highlight={Boolean(op && (op.pendingApprovals > 0 || op.forceStoppedRuns > 0))}
          onClick={() => navigate(op && op.pendingApprovals > 0 ? '/tool-calls' : '/runs')}
        />
      </div>

      <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
        <StatCard
          loading={isLoading}
          title="模型调用总量"
          icon={<Activity className="size-4 text-muted-foreground" />}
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
          icon={<Zap className="size-4 text-muted-foreground" />}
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
          icon={<DollarSign className="size-4 text-muted-foreground" />}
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
          icon={<ShieldCheck className="size-4 text-muted-foreground" />}
          value={data ? `${formatCompactNumber(data.totalToolCalls)} 次` : '0 次'}
          meta={
            data
              ? `安全拦截 ${formatCompactNumber(data.blockedToolCalls)} 次`
              : '—'
          }
          onClick={() => navigate('/tool-calls')}
        />
      </div>

      <div className="grid gap-4 lg:grid-cols-2">
        <Card>
          <CardHeader className="flex flex-row items-center justify-between pb-3">
            <CardTitle className="flex items-center gap-2 text-sm font-medium">
              <Clock className="size-4 text-muted-foreground" />
              首字响应延迟分布
            </CardTitle>
          </CardHeader>
          <CardContent>
            {isLoading ? (
              <div className="grid grid-cols-3 gap-3">
                <Skeleton className="h-16 rounded-xl" />
                <Skeleton className="h-16 rounded-xl" />
                <Skeleton className="h-16 rounded-xl" />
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
          <CardHeader className="flex flex-row items-center justify-between pb-3">
            <CardTitle className="flex items-center gap-2 text-sm font-medium">
              <Clock className="size-4 text-muted-foreground" />
              完整生成耗时分布
            </CardTitle>
          </CardHeader>
          <CardContent>
            {isLoading ? (
              <div className="grid grid-cols-3 gap-3">
                <Skeleton className="h-16 rounded-xl" />
                <Skeleton className="h-16 rounded-xl" />
                <Skeleton className="h-16 rounded-xl" />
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
      </div>

      <div className="grid gap-4 lg:grid-cols-5">
        <Card className="lg:col-span-3">
          <CardHeader className="pb-3">
            <CardTitle className="text-sm font-medium">模型成本归因</CardTitle>
          </CardHeader>
          <CardContent>
            {isLoading ? (
              <Skeleton className="h-64 w-full rounded-xl" />
            ) : modelChartData.length === 0 ? (
              <EmptyState icon={<BarChart3 className="size-5" />} title="当前时间段暂无模型调用记录" />
            ) : (
              <div className="space-y-4">
                <div className="h-56 w-full">
                  <ResponsiveContainer width="100%" height="100%">
                    <BarChart data={modelChartData} margin={{ top: 8, right: 8, left: 0, bottom: 0 }}>
                      <CartesianGrid strokeDasharray="3 3" vertical={false} className="stroke-border" />
                      <XAxis
                        dataKey="model"
                        tickLine={false}
                        axisLine={false}
                        fontSize={12}
                        className="fill-muted-foreground"
                      />
                      <YAxis
                        tickLine={false}
                        axisLine={false}
                        fontSize={12}
                        tickFormatter={(v: number) => `$${v}`}
                        className="fill-muted-foreground"
                      />
                      <RechartsTooltip
                        formatter={(value: unknown) => [`$${Number(value ?? 0).toFixed(4)}`, '累计成本']}
                        contentStyle={{
                          borderRadius: '12px',
                          borderColor: 'var(--border)',
                          backgroundColor: 'var(--popover)',
                          color: 'var(--popover-foreground)',
                          fontSize: '12px',
                        }}
                      />
                      <Bar dataKey="costUsd" fill="var(--chart-2)" radius={[8, 8, 0, 0]} maxBarSize={44} />
                    </BarChart>
                  </ResponsiveContainer>
                </div>

                <Table>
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
                        <TableCell className="font-medium">{item.model}</TableCell>
                        <TableCell className="text-right tabular-nums">
                          {formatCompactNumber(item.requestCount)}
                        </TableCell>
                        <TableCell className="text-right tabular-nums text-muted-foreground">
                          {formatCompactNumber(item.inputTokens)} / {formatCompactNumber(item.cachedTokens)}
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
          <CardHeader className="pb-3">
            <CardTitle className="text-sm font-medium">助手消耗排行</CardTitle>
          </CardHeader>
          <CardContent>
            {isLoading ? (
              <div className="space-y-3">
                <Skeleton className="h-10 w-full rounded-xl" />
                <Skeleton className="h-10 w-full rounded-xl" />
                <Skeleton className="h-10 w-full rounded-xl" />
              </div>
            ) : !data?.assistantBreakdowns.length ? (
              <EmptyState icon={<Activity className="size-5" />} title="暂无助手消耗记录" />
            ) : (
              <Table>
                <TableHeader>
                  <TableRow>
                    <TableHead>助手</TableHead>
                    <TableHead className="text-right">调用</TableHead>
                    <TableHead className="text-right">成本</TableHead>
                  </TableRow>
                </TableHeader>
                <TableBody>
                  {data.assistantBreakdowns.map((item) => (
                    <TableRow key={item.assistantId}>
                      <TableCell>
                        <div className="flex items-center gap-1.5">
                          <span className="font-medium">{maskIdentifier(item.assistantId)}</span>
                          <Button
                            type="button"
                            variant="ghost"
                            size="icon-xs"
                            aria-label="复制助手编号"
                            onClick={() => void copyId(item.assistantId)}
                          >
                            <Copy className="size-3 text-muted-foreground" />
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
                  ))}
                </TableBody>
              </Table>
            )}
          </CardContent>
        </Card>
      </div>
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
  onClick,
}: {
  loading: boolean
  title: string
  icon: ReactNode
  value: string
  meta: string
  highlight?: boolean
  onClick?: () => void
}) {
  return (
    <Card
      onClick={onClick}
      className={
        onClick
          ? 'group cursor-pointer transition-colors hover:border-primary/40 hover:bg-muted/20'
          : undefined
      }
    >
      <CardHeader className="flex flex-row items-center justify-between space-y-0 pb-2">
        <CardTitle className="text-xs font-medium text-muted-foreground">{title}</CardTitle>
        <div className="flex items-center gap-1">
          {icon}
          {onClick ? (
            <ArrowUpRight className="size-3.5 text-muted-foreground/60 transition-transform group-hover:translate-x-0.5 group-hover:-translate-y-0.5 group-hover:text-primary" />
          ) : null}
        </div>
      </CardHeader>
      <CardContent>
        {loading ? (
          <div className="space-y-2">
            <Skeleton className="h-7 w-24" />
            <Skeleton className="h-4 w-32" />
          </div>
        ) : (
          <>
            <div className="text-2xl font-semibold tracking-tight tabular-nums">{value}</div>
            <p
              className={`mt-1 truncate text-xs tabular-nums ${
                highlight ? 'font-medium text-amber-600 dark:text-amber-400' : 'text-muted-foreground'
              }`}
            >
              {meta}
            </p>
          </>
        )}
      </CardContent>
    </Card>
  )
}

function PercentileTile({ label, value }: { label: string; value: string }) {
  return (
    <div className="rounded-xl bg-muted/40 px-3.5 py-3">
      <div className="text-xs font-medium text-muted-foreground">{label}</div>
      <div className="mt-1 text-lg font-semibold tabular-nums">{value}</div>
    </div>
  )
}
