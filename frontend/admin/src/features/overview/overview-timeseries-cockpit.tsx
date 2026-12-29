import { useMemo, useState } from 'react'
import { BarChart3 } from 'lucide-react'
import {
  Area,
  AreaChart,
  Bar,
  BarChart,
  CartesianGrid,
  ComposedChart,
  Line,
  LineChart,
  ResponsiveContainer,
  Tooltip as RechartsTooltip,
  XAxis,
  YAxis,
} from 'recharts'
import { EmptyState } from '@/components/common/empty-state'
import { SegmentedControl } from '@/components/common/segmented-control'
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card'
import { Skeleton } from '@/components/ui/skeleton'
import {
  formatAgentRole,
  formatCompactNumber,
  formatLatencyMs,
  formatPercent,
  formatUsdMicros,
} from '@/lib/formatters/labels'
import type { PlatformOverviewMetrics } from '@/lib/types/admin'

type PerspectiveKey = 'cost' | 'tokens' | 'latency' | 'safety'

const PERSPECTIVE_OPTIONS: Array<{ value: PerspectiveKey; label: string }> = [
  { value: 'cost', label: '成本与流量' },
  { value: 'tokens', label: 'Token 结构' },
  { value: 'latency', label: '响应延迟' },
  { value: 'safety', label: '失败与拦截' },
]

const SOURCE_LABELS: Record<string, string> = {
  chat: '用户对话',
  subagent: '协作子任务',
  compact: '上下文压缩',
  reviewer: '安全审核',
  webhook: '外部触发器',
  cron: '定时计划',
  memory: '记忆提取',
}

function formatBucketAxis(iso: string, range: '24h' | '7d' | '30d'): string {
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return ''
  if (range === '24h') {
    return d.toLocaleTimeString('zh-CN', { hour: '2-digit', minute: '2-digit', hour12: false })
  }
  if (range === '7d') {
    return `${String(d.getMonth() + 1).padStart(2, '0')}/${String(d.getDate()).padStart(2, '0')} ${String(d.getHours()).padStart(2, '0')}:00`
  }
  return `${String(d.getMonth() + 1).padStart(2, '0')}/${String(d.getDate()).padStart(2, '0')}`
}

const TOOLTIP_STYLE = {
  borderRadius: '14px',
  border: 'none',
  boxShadow: 'var(--shadow-popover)',
  backgroundColor: 'var(--popover)',
  color: 'var(--popover-foreground)',
  fontSize: '12px',
}

interface OverviewTimeseriesCockpitProps {
  data: PlatformOverviewMetrics | undefined
  isLoading: boolean
  range: '24h' | '7d' | '30d'
  windowHours: number
}

export function OverviewTimeseriesCockpit({
  data,
  isLoading,
  range,
  windowHours,
}: OverviewTimeseriesCockpitProps) {
  const [perspective, setPerspective] = useState<PerspectiveKey>('cost')

  const chartPoints = useMemo(() => {
    const raw = data?.timeSeries ?? []
    return raw.map((p) => {
      const freshInput = Math.max(0, p.inputTokens - p.cachedTokens)
      return {
        label: formatBucketAxis(p.bucketStart, range),
        bucketStart: p.bucketStart,
        costUsd: Number((p.costMicros / 1_000_000).toFixed(4)),
        requests: p.requestCount,
        failed: p.failedRequests,
        freshInput,
        cachedInput: p.cachedTokens,
        output: p.outputTokens,
        reasoning: p.reasoningTokens,
        ttftP50: Math.round(p.ttftP50Ms),
        ttftP95: Math.round(p.ttftP95Ms),
        durationP95: Math.round(p.durationP95Ms),
        blockedTools: p.blockedToolCalls,
        toolCalls: p.toolCalls,
      }
    })
  }, [data?.timeSeries, range])

  const hasAnyTraffic = chartPoints.some(
    (p) => p.requests > 0 || p.toolCalls > 0 || p.costUsd > 0,
  )

  const roleBreakdowns = data?.roleBreakdowns ?? []
  const totalRoleCost = roleBreakdowns.reduce((acc, r) => acc + Math.max(0, r.costMicros), 0)
  const totalRoleReqs = roleBreakdowns.reduce((acc, r) => acc + r.requestCount, 0)

  const freshInputTotal = Math.max(
    0,
    (data?.totalInputTokens ?? 0) - (data?.totalCachedTokens ?? 0),
  )
  const allTokensTotal =
    (data?.totalInputTokens ?? 0) +
    (data?.totalOutputTokens ?? 0) +
    (data?.totalReasoningTokens ?? 0)

  const projected30dMicros =
    data && windowHours > 0 ? Math.round((data.totalCostMicros / windowHours) * 24 * 30) : 0

  return (
    <Card>
      <CardHeader className="flex flex-col gap-3 pb-3 sm:flex-row sm:items-center sm:justify-between">
        <div>
          <CardTitle className="text-[15px]">时序运行驾驶舱</CardTitle>
          <p className="mt-0.5 text-xs text-muted-foreground">
            {range === '24h'
              ? '按小时聚合 · 观测实时脉冲与延迟抖动'
              : range === '7d'
                ? '按 4 小时聚合 · 观测周内周期波动'
                : '按自然日聚合 · 观测长期成本与容量趋势'}
          </p>
        </div>
        <SegmentedControl
          ariaLabel="切换时序图表视角"
          value={perspective}
          onValueChange={setPerspective}
          options={PERSPECTIVE_OPTIONS}
        />
      </CardHeader>

      <CardContent>
        {isLoading ? (
          <div className="grid gap-5 lg:grid-cols-12">
            <Skeleton className="h-72 rounded-[14px] lg:col-span-8" />
            <Skeleton className="h-72 rounded-[14px] lg:col-span-4" />
          </div>
        ) : !hasAnyTraffic ? (
          <EmptyState
            icon={<BarChart3 className="size-5" />}
            title="当前时间窗口暂无遥测时序数据"
            description="当助手产生模型调用或工具执行后，这里会自动展示分桶趋势与结构归因。"
          />
        ) : (
          <div className="grid gap-6 lg:grid-cols-12">
            <figure className="space-y-2 lg:col-span-8">
              <div className="h-72 w-full">
                <ResponsiveContainer width="100%" height="100%">
                  {perspective === 'cost' ? (
                    <ComposedChart
                      data={chartPoints}
                      margin={{ top: 10, right: 8, left: 0, bottom: 0 }}
                    >
                      <CartesianGrid
                        strokeDasharray="3 3"
                        vertical={false}
                        stroke="var(--separator)"
                      />
                      <XAxis
                        dataKey="label"
                        tickLine={false}
                        axisLine={false}
                        fontSize={11}
                        minTickGap={24}
                        fill="var(--label-2)"
                      />
                      <YAxis
                        yAxisId="cost"
                        tickLine={false}
                        axisLine={false}
                        fontSize={11}
                        tickFormatter={(v: number) => `$${v}`}
                        fill="var(--label-2)"
                      />
                      <YAxis
                        yAxisId="reqs"
                        orientation="right"
                        tickLine={false}
                        axisLine={false}
                        fontSize={11}
                        tickFormatter={(v: number) => formatCompactNumber(v)}
                        fill="var(--label-2)"
                      />
                      <RechartsTooltip
                        contentStyle={TOOLTIP_STYLE}
                        formatter={(value: unknown, name: unknown) => {
                          const key = String(name ?? '')
                          if (key === 'costUsd') return [`$${Number(value ?? 0).toFixed(4)}`, '成本']
                          return [`${formatCompactNumber(Number(value ?? 0))} 次`, '请求量']
                        }}
                      />
                      <Bar
                        yAxisId="cost"
                        dataKey="costUsd"
                        fill="var(--chart-1)"
                        radius={[6, 6, 0, 0]}
                        maxBarSize={28}
                        fillOpacity={0.85}
                      />
                      <Line
                        yAxisId="reqs"
                        type="monotone"
                        dataKey="requests"
                        stroke="var(--chart-3)"
                        strokeWidth={2}
                        dot={false}
                        activeDot={{ r: 4 }}
                      />
                    </ComposedChart>
                  ) : perspective === 'tokens' ? (
                    <AreaChart
                      data={chartPoints}
                      margin={{ top: 10, right: 8, left: 0, bottom: 0 }}
                    >
                      <CartesianGrid
                        strokeDasharray="3 3"
                        vertical={false}
                        stroke="var(--separator)"
                      />
                      <XAxis
                        dataKey="label"
                        tickLine={false}
                        axisLine={false}
                        fontSize={11}
                        minTickGap={24}
                        fill="var(--label-2)"
                      />
                      <YAxis
                        tickLine={false}
                        axisLine={false}
                        fontSize={11}
                        tickFormatter={(v: number) => formatCompactNumber(v)}
                        fill="var(--label-2)"
                      />
                      <RechartsTooltip
                        contentStyle={TOOLTIP_STYLE}
                        formatter={(value: unknown, name: unknown) => {
                          const labels: Record<string, string> = {
                            cachedInput: '缓存命中输入',
                            freshInput: '新增输入',
                            output: '模型输出',
                            reasoning: '深度思考',
                          }
                          const key = String(name ?? '')
                          return [formatCompactNumber(Number(value ?? 0)), labels[key] ?? key]
                        }}
                      />
                      <Area
                        type="monotone"
                        dataKey="cachedInput"
                        stackId="tok"
                        stroke="var(--chart-3)"
                        fill="var(--chart-3)"
                        fillOpacity={0.28}
                        strokeWidth={1.5}
                      />
                      <Area
                        type="monotone"
                        dataKey="freshInput"
                        stackId="tok"
                        stroke="var(--chart-1)"
                        fill="var(--chart-1)"
                        fillOpacity={0.25}
                        strokeWidth={1.5}
                      />
                      <Area
                        type="monotone"
                        dataKey="output"
                        stackId="tok"
                        stroke="var(--chart-4)"
                        fill="var(--chart-4)"
                        fillOpacity={0.28}
                        strokeWidth={1.5}
                      />
                      <Area
                        type="monotone"
                        dataKey="reasoning"
                        stackId="tok"
                        stroke="var(--chart-5)"
                        fill="var(--chart-5)"
                        fillOpacity={0.32}
                        strokeWidth={1.5}
                      />
                    </AreaChart>
                  ) : perspective === 'latency' ? (
                    <LineChart
                      data={chartPoints}
                      margin={{ top: 10, right: 8, left: 0, bottom: 0 }}
                    >
                      <CartesianGrid
                        strokeDasharray="3 3"
                        vertical={false}
                        stroke="var(--separator)"
                      />
                      <XAxis
                        dataKey="label"
                        tickLine={false}
                        axisLine={false}
                        fontSize={11}
                        minTickGap={24}
                        fill="var(--label-2)"
                      />
                      <YAxis
                        tickLine={false}
                        axisLine={false}
                        fontSize={11}
                        tickFormatter={(v: number) => formatLatencyMs(v)}
                        fill="var(--label-2)"
                      />
                      <RechartsTooltip
                        contentStyle={TOOLTIP_STYLE}
                        formatter={(value: unknown, name: unknown) => {
                          const labels: Record<string, string> = {
                            ttftP50: 'TTFT P50',
                            ttftP95: 'TTFT P95',
                            durationP95: '完整耗时 P95',
                          }
                          const key = String(name ?? '')
                          return [formatLatencyMs(Number(value ?? 0)), labels[key] ?? key]
                        }}
                      />
                      <Line
                        type="monotone"
                        dataKey="ttftP50"
                        stroke="var(--chart-3)"
                        strokeWidth={2}
                        dot={false}
                      />
                      <Line
                        type="monotone"
                        dataKey="ttftP95"
                        stroke="var(--chart-1)"
                        strokeWidth={2}
                        dot={false}
                      />
                      <Line
                        type="monotone"
                        dataKey="durationP95"
                        stroke="var(--chart-4)"
                        strokeWidth={2}
                        strokeDasharray="4 3"
                        dot={false}
                      />
                    </LineChart>
                  ) : (
                    <BarChart
                      data={chartPoints}
                      margin={{ top: 10, right: 8, left: 0, bottom: 0 }}
                    >
                      <CartesianGrid
                        strokeDasharray="3 3"
                        vertical={false}
                        stroke="var(--separator)"
                      />
                      <XAxis
                        dataKey="label"
                        tickLine={false}
                        axisLine={false}
                        fontSize={11}
                        minTickGap={24}
                        fill="var(--label-2)"
                      />
                      <YAxis
                        tickLine={false}
                        axisLine={false}
                        fontSize={11}
                        allowDecimals={false}
                        fill="var(--label-2)"
                      />
                      <RechartsTooltip
                        contentStyle={TOOLTIP_STYLE}
                        formatter={(value: unknown, name: unknown) => {
                          const key = String(name ?? '')
                          return [
                            `${formatCompactNumber(Number(value ?? 0))} 次`,
                            key === 'failed' ? '模型失败' : '工具安全拦截',
                          ]
                        }}
                      />
                      <Bar
                        dataKey="failed"
                        fill="var(--red-fill)"
                        radius={[5, 5, 0, 0]}
                        maxBarSize={22}
                      />
                      <Bar
                        dataKey="blockedTools"
                        fill="var(--chart-4)"
                        radius={[5, 5, 0, 0]}
                        maxBarSize={22}
                      />
                    </BarChart>
                  )}
                </ResponsiveContainer>
              </div>
              <figcaption className="flex flex-wrap items-center gap-4 text-xs text-muted-foreground">
                {perspective === 'cost' ? (
                  <>
                    <LegendDot color="var(--chart-1)" label="周期成本（柱）" />
                    <LegendDot color="var(--chart-3)" label="请求次数（线）" />
                  </>
                ) : perspective === 'tokens' ? (
                  <>
                    <LegendDot color="var(--chart-3)" label="缓存命中" />
                    <LegendDot color="var(--chart-1)" label="新增输入" />
                    <LegendDot color="var(--chart-4)" label="模型输出" />
                    <LegendDot color="var(--chart-5)" label="深度思考" />
                  </>
                ) : perspective === 'latency' ? (
                  <>
                    <LegendDot color="var(--chart-3)" label="TTFT P50" />
                    <LegendDot color="var(--chart-1)" label="TTFT P95" />
                    <LegendDot color="var(--chart-4)" label="完整生成 P95（虚线）" />
                  </>
                ) : (
                  <>
                    <LegendDot color="var(--red-fill)" label="模型失败请求" />
                    <LegendDot color="var(--chart-4)" label="安全审核拦截" />
                  </>
                )}
              </figcaption>
            </figure>

            {/* Right Synchronized Analytical Breakdown Panel */}
            <aside className="flex flex-col justify-between gap-4 rounded-[16px] bg-(--bg-grouped) p-4 lg:col-span-4">
              {perspective === 'cost' ? (
                <>
                  <div className="space-y-3">
                    <div className="text-xs font-semibold text-foreground">角色与来源归因</div>
                    {roleBreakdowns.length === 0 ? (
                      <p className="text-xs text-muted-foreground">暂无角色分组数据</p>
                    ) : (
                      <ul className="space-y-2.5">
                        {roleBreakdowns.slice(0, 5).map((item) => {
                          const share =
                            totalRoleCost > 0
                              ? item.costMicros / totalRoleCost
                              : totalRoleReqs > 0
                                ? item.requestCount / totalRoleReqs
                                : 0
                          const srcLabel = SOURCE_LABELS[item.source.toLowerCase()] ?? item.source
                          return (
                            <li key={`${item.agentRole}-${item.source}`} className="space-y-1">
                              <div className="flex items-center justify-between gap-2 text-xs">
                                <span className="truncate font-medium text-foreground">
                                  {formatAgentRole(item.agentRole)} · {srcLabel}
                                </span>
                                <span className="shrink-0 font-mono tabular-nums text-foreground">
                                  {formatUsdMicros(item.costMicros)}
                                </span>
                              </div>
                              <div className="h-1.5 overflow-hidden rounded-full bg-(--fill-2)">
                                <div
                                  className="h-full rounded-full bg-(--chart-1)"
                                  style={{ width: `${Math.max(4, Math.min(100, share * 100))}%` }}
                                />
                              </div>
                              <div className="flex justify-between text-[11px] tabular-nums text-muted-foreground">
                                <span>{formatCompactNumber(item.requestCount)} 次</span>
                                <span>占比 {formatPercent(share)}</span>
                              </div>
                            </li>
                          )
                        })}
                      </ul>
                    )}
                  </div>
                  <div className="flex items-center justify-between rounded-[12px] bg-card px-3.5 py-2.5 text-xs">
                    <span className="text-muted-foreground">按当前速率折算 30 日</span>
                    <span className="font-mono font-semibold tabular-nums text-foreground">
                      {formatUsdMicros(projected30dMicros)}
                    </span>
                  </div>
                </>
              ) : perspective === 'tokens' ? (
                <div className="space-y-3">
                  <div className="text-xs font-semibold text-foreground">Token 组成明细</div>
                  <div className="space-y-2.5">
                    <TokenRow
                      label="缓存命中输入"
                      color="var(--chart-3)"
                      value={data?.totalCachedTokens ?? 0}
                      total={allTokensTotal}
                    />
                    <TokenRow
                      label="新增非缓存输入"
                      color="var(--chart-1)"
                      value={freshInputTotal}
                      total={allTokensTotal}
                    />
                    <TokenRow
                      label="普通输出 Token"
                      color="var(--chart-4)"
                      value={data?.totalOutputTokens ?? 0}
                      total={allTokensTotal}
                    />
                    <TokenRow
                      label="深度思考（Reasoning）"
                      color="var(--chart-5)"
                      value={data?.totalReasoningTokens ?? 0}
                      total={allTokensTotal}
                    />
                  </div>
                  <div className="flex items-center justify-between rounded-[12px] bg-card px-3.5 py-2.5 text-xs">
                    <span className="text-muted-foreground">全量 Token 吞吐</span>
                    <span className="font-mono font-semibold tabular-nums text-foreground">
                      {formatCompactNumber(allTokensTotal)}
                    </span>
                  </div>
                </div>
              ) : perspective === 'latency' ? (
                <div className="space-y-4">
                  <div className="space-y-2">
                    <div className="text-xs font-semibold text-foreground">首字响应延迟（TTFT）</div>
                    <div className="grid grid-cols-3 gap-2">
                      <MiniMetric label="P50" value={formatLatencyMs(data?.ttft.p50Ms ?? 0)} />
                      <MiniMetric label="P95" value={formatLatencyMs(data?.ttft.p95Ms ?? 0)} />
                      <MiniMetric label="P99" value={formatLatencyMs(data?.ttft.p99Ms ?? 0)} />
                    </div>
                  </div>
                  <div className="space-y-2">
                    <div className="text-xs font-semibold text-foreground">完整生成耗时</div>
                    <div className="grid grid-cols-3 gap-2">
                      <MiniMetric label="P50" value={formatLatencyMs(data?.duration.p50Ms ?? 0)} />
                      <MiniMetric label="P95" value={formatLatencyMs(data?.duration.p95Ms ?? 0)} />
                      <MiniMetric label="P99" value={formatLatencyMs(data?.duration.p99Ms ?? 0)} />
                    </div>
                  </div>
                  {data?.previous && data.previous.ttftP95Ms > 0 ? (
                    <div className="flex items-center justify-between rounded-[12px] bg-card px-3.5 py-2.5 text-xs">
                      <span className="text-muted-foreground">上周期 TTFT P95</span>
                      <span className="font-mono font-medium tabular-nums text-foreground">
                        {formatLatencyMs(data.previous.ttftP95Ms)}
                      </span>
                    </div>
                  ) : null}
                </div>
              ) : (
                <div className="space-y-3">
                  <div className="text-xs font-semibold text-foreground">异常与拦截摘要</div>
                  <div className="grid grid-cols-2 gap-2.5">
                    <MiniMetric
                      label="模型失败"
                      value={`${formatCompactNumber(data?.failedRequests ?? 0)} 次`}
                    />
                    <MiniMetric
                      label="工具拦截"
                      value={`${formatCompactNumber(data?.blockedToolCalls ?? 0)} 次`}
                    />
                    <MiniMetric
                      label="升级人工审批"
                      value={`${formatCompactNumber(data?.reviewFunnel?.escalated ?? 0)} 次`}
                    />
                    <MiniMetric
                      label="异常兜底拦截"
                      value={`${formatCompactNumber(data?.reviewFunnel?.failClosed ?? 0)} 次`}
                    />
                  </div>
                </div>
              )}
            </aside>
          </div>
        )}
      </CardContent>
    </Card>
  )
}

function LegendDot({ color, label }: { color: string; label: string }) {
  return (
    <span className="inline-flex items-center gap-1.5">
      <span
        className="size-2 rounded-full"
        style={{ backgroundColor: color }}
        aria-hidden="true"
      />
      <span>{label}</span>
    </span>
  )
}

function TokenRow({
  label,
  color,
  value,
  total,
}: {
  label: string
  color: string
  value: number
  total: number
}) {
  const ratio = total > 0 ? value / total : 0
  return (
    <div className="space-y-1">
      <div className="flex items-center justify-between text-xs">
        <span className="flex items-center gap-1.5 text-foreground">
          <span className="size-2 rounded-full" style={{ backgroundColor: color }} aria-hidden="true" />
          {label}
        </span>
        <span className="font-mono tabular-nums text-foreground">
          {formatCompactNumber(value)}{' '}
          <span className="text-muted-foreground">({formatPercent(ratio)})</span>
        </span>
      </div>
      <div className="h-1.5 overflow-hidden rounded-full bg-(--fill-2)">
        <div
          className="h-full rounded-full"
          style={{ width: `${Math.max(value > 0 ? 3 : 0, ratio * 100)}%`, backgroundColor: color }}
        />
      </div>
    </div>
  )
}

function MiniMetric({ label, value }: { label: string; value: string }) {
  return (
    <div className="rounded-[12px] bg-card px-3 py-2.5">
      <div className="text-[11px] text-muted-foreground">{label}</div>
      <div className="mt-0.5 font-mono text-sm font-semibold tabular-nums text-foreground">
        {value}
      </div>
    </div>
  )
}
