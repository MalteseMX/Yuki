import { useMemo, useState } from 'react'
import { Link } from 'react-router'
import { Cpu, ShieldAlert, Wrench } from 'lucide-react'
import { EmptyState } from '@/components/common/empty-state'
import { SegmentedControl } from '@/components/common/segmented-control'
import { StatusBadge } from '@/components/common/status-badge'
import { Badge } from '@/components/ui/badge'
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
import {
  formatCompactNumber,
  formatLatencyMs,
  formatPercent,
  formatToolName,
  formatUsdMicros,
} from '@/lib/formatters/labels'
import type {
  ModelCostBreakdown,
  ReviewFunnelSummary,
  ToolUsageBreakdown,
} from '@/lib/types/admin'

type ModelSortKey = 'cost' | 'requests' | 'latency'

export function ModelEfficiencyCard({
  models,
  isLoading,
}: {
  models: ModelCostBreakdown[]
  isLoading: boolean
}) {
  const [sortBy, setSortBy] = useState<ModelSortKey>('cost')

  const sorted = useMemo(() => {
    const copy = [...models]
    if (sortBy === 'requests') {
      copy.sort((a, b) => b.requestCount - a.requestCount)
    } else if (sortBy === 'latency') {
      copy.sort((a, b) => (b.p95DurationMs ?? 0) - (a.p95DurationMs ?? 0))
    } else {
      copy.sort((a, b) => b.costMicros - a.costMicros)
    }
    return copy
  }, [models, sortBy])

  const maxCost = Math.max(1, ...sorted.map((m) => m.costMicros))

  return (
    <Card className="flex flex-col">
      <CardHeader className="flex flex-row flex-wrap items-center justify-between gap-2 pb-2">
        <CardTitle className="flex items-center gap-2 text-[15px]">
          <Cpu className="size-4 text-(--chart-1)" strokeWidth={1.75} aria-hidden="true" />
          模型效能与成本矩阵
        </CardTitle>
        <SegmentedControl
          ariaLabel="排序模型矩阵"
          value={sortBy}
          onValueChange={setSortBy}
          options={[
            { value: 'cost', label: '按成本' },
            { value: 'requests', label: '按调用' },
            { value: 'latency', label: '按延迟' },
          ]}
        />
      </CardHeader>
      <CardContent className="flex-1 p-0 pt-1">
        {isLoading ? (
          <div className="space-y-2.5 px-5 pb-5">
            <Skeleton className="h-10 w-full rounded-[10px]" />
            <Skeleton className="h-10 w-full rounded-[10px]" />
            <Skeleton className="h-10 w-full rounded-[10px]" />
          </div>
        ) : sorted.length === 0 ? (
          <EmptyState icon={<Cpu className="size-5" />} title="暂无模型调用记录" />
        ) : (
          <Table caption="模型调用效能与成本矩阵" responsive="scroll">
            <TableHeader>
              <TableRow>
                <TableHead>模型</TableHead>
                <TableHead className="text-right">调用 / 失败</TableHead>
                <TableHead className="text-right">缓存率</TableHead>
                <TableHead className="text-right">TTFT / P95</TableHead>
                <TableHead className="text-right">成本</TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {sorted.map((m) => {
                const failed = m.failedRequests ?? 0
                const failRate = m.requestCount > 0 ? failed / m.requestCount : 0
                const cacheRate = m.inputTokens > 0 ? m.cachedTokens / m.inputTokens : 0
                const barWidth = Math.max(4, Math.round((m.costMicros / maxCost) * 100))
                return (
                  <TableRow key={m.model}>
                    <TableCell>
                      <div className="space-y-1">
                        <div className="font-mono text-xs font-medium text-foreground">
                          {m.model}
                        </div>
                        <div className="h-1 w-24 overflow-hidden rounded-full bg-(--fill-2)">
                          <div
                            className="h-full rounded-full bg-(--chart-1)"
                            style={{ width: `${barWidth}%` }}
                          />
                        </div>
                      </div>
                    </TableCell>
                    <TableCell className="text-right tabular-nums">
                      <div className="text-xs font-medium text-foreground">
                        {formatCompactNumber(m.requestCount)}
                      </div>
                      {failed > 0 ? (
                        <div className="text-[11px] font-medium text-(--status-danger-fg)">
                          失败 {failed} ({formatPercent(failRate)})
                        </div>
                      ) : (
                        <div className="text-[11px] text-muted-foreground">0 失败</div>
                      )}
                    </TableCell>
                    <TableCell className="text-right text-xs tabular-nums text-muted-foreground">
                      {formatPercent(cacheRate)}
                    </TableCell>
                    <TableCell className="text-right text-xs tabular-nums text-muted-foreground">
                      <div>{formatLatencyMs(m.avgTtftMs ?? 0)}</div>
                      <div className="text-[11px]">P95 {formatLatencyMs(m.p95DurationMs ?? 0)}</div>
                    </TableCell>
                    <TableCell className="text-right font-mono text-xs font-semibold tabular-nums text-foreground">
                      {formatUsdMicros(m.costMicros)}
                    </TableCell>
                  </TableRow>
                )
              })}
            </TableBody>
          </Table>
        )}
      </CardContent>
    </Card>
  )
}

export function ToolSecurityCard({
  tools,
  funnel,
  isLoading,
}: {
  tools: ToolUsageBreakdown[]
  funnel: ReviewFunnelSummary | undefined
  isLoading: boolean
}) {
  const f = funnel ?? {
    allowed: 0,
    denied: 0,
    escalated: 0,
    failClosed: 0,
    skipped: 0,
    topAvcRules: [],
  }
  const funnelTotal = f.skipped + f.allowed + f.escalated + f.denied + f.failClosed

  const segments = [
    { key: 'skipped', label: '免审直通', count: f.skipped, color: 'var(--gray)' },
    { key: 'allowed', label: '审核放行', count: f.allowed, color: 'var(--chart-3)' },
    { key: 'escalated', label: '升级确认', count: f.escalated, color: 'var(--chart-4)' },
    {
      key: 'blocked',
      label: '拦截/拒绝',
      count: f.denied + f.failClosed,
      color: 'var(--red-fill)',
    },
  ]

  return (
    <Card className="flex flex-col">
      <CardHeader className="flex flex-row items-center justify-between gap-2 pb-2">
        <CardTitle className="flex items-center gap-2 text-[15px]">
          <Wrench className="size-4 text-(--chart-4)" strokeWidth={1.75} aria-hidden="true" />
          工具热点与安全审核漏斗
        </CardTitle>
        <Link
          to="/tool-calls"
          className="text-xs font-medium text-(--accent-text) hover:underline"
        >
          全部调用 →
        </Link>
      </CardHeader>

      <CardContent className="flex-1 space-y-4">
        {isLoading ? (
          <div className="space-y-3">
            <Skeleton className="h-12 w-full rounded-[12px]" />
            <Skeleton className="h-44 w-full rounded-[12px]" />
          </div>
        ) : tools.length === 0 && funnelTotal === 0 ? (
          <EmptyState icon={<Wrench className="size-5" />} title="当前时间段暂无工具调用" />
        ) : (
          <>
            {/* Review Decision Funnel Stacked Bar */}
            {funnelTotal > 0 ? (
              <div className="space-y-2 rounded-[14px] bg-(--bg-grouped) p-3.5">
                <div className="flex h-2.5 w-full overflow-hidden rounded-full bg-(--fill-2)">
                  {segments.map((seg) =>
                    seg.count > 0 ? (
                      <div
                        key={seg.key}
                        title={`${seg.label}: ${seg.count}`}
                        style={{
                          width: `${(seg.count / funnelTotal) * 100}%`,
                          backgroundColor: seg.color,
                        }}
                      />
                    ) : null,
                  )}
                </div>
                <div className="flex flex-wrap items-center justify-between gap-2 text-[11px] tabular-nums">
                  {segments.map((seg) => (
                    <span key={seg.key} className="inline-flex items-center gap-1.5 text-muted-foreground">
                      <span
                        className="size-2 rounded-full"
                        style={{ backgroundColor: seg.color }}
                        aria-hidden="true"
                      />
                      <span>{seg.label}</span>
                      <span className="font-semibold text-foreground">
                        {formatCompactNumber(seg.count)}
                      </span>
                    </span>
                  ))}
                </div>

                {f.topAvcRules.length > 0 ? (
                  <div className="flex flex-wrap items-center gap-1.5 pt-1">
                    <span className="inline-flex items-center gap-1 text-[11px] text-muted-foreground">
                      <ShieldAlert className="size-3" strokeWidth={1.75} aria-hidden="true" />
                      高频风控规则：
                    </span>
                    {f.topAvcRules.slice(0, 4).map((hit) => (
                      <Link key={hit.rule} to="/risk-policies">
                        <Badge variant="secondary" className="font-mono text-[11px] hover:bg-(--fill)">
                          {hit.rule} · {hit.count}
                        </Badge>
                      </Link>
                    ))}
                  </div>
                ) : null}
              </div>
            ) : null}

            {/* Top Tools Dense Table */}
            <div className="-mx-5">
              <Table caption="热点工具调用频次与耗时" responsive="scroll">
                <TableHeader>
                  <TableRow>
                    <TableHead>工具能力</TableHead>
                    <TableHead className="text-right">调用</TableHead>
                    <TableHead className="text-right">均耗 / P95</TableHead>
                    <TableHead className="text-right">异常 / 拦截</TableHead>
                  </TableRow>
                </TableHeader>
                <TableBody>
                  {tools.slice(0, 8).map((tool) => (
                    <TableRow key={tool.toolName}>
                      <TableCell>
                        <Link
                          to={`/tool-calls?tcTool=${encodeURIComponent(tool.toolName)}`}
                          className="group flex flex-col"
                        >
                          <span className="font-medium text-foreground group-hover:text-(--accent-text)">
                            {formatToolName(tool.toolName)}
                          </span>
                          <span className="font-mono text-[11px] text-muted-foreground">
                            {tool.toolName}
                          </span>
                        </Link>
                      </TableCell>
                      <TableCell className="text-right font-medium tabular-nums">
                        {formatCompactNumber(tool.callCount)}
                      </TableCell>
                      <TableCell className="text-right text-xs tabular-nums text-muted-foreground">
                        <div>{formatLatencyMs(tool.avgDurationMs)}</div>
                        <div className="text-[11px]">P95 {formatLatencyMs(tool.p95DurationMs)}</div>
                      </TableCell>
                      <TableCell className="text-right">
                        <div className="flex items-center justify-end gap-1">
                          {tool.blockedCount > 0 ? (
                            <StatusBadge label={`拦截 ${tool.blockedCount}`} tone="destructive" />
                          ) : null}
                          {tool.failedCount > 0 ? (
                            <StatusBadge label={`失败 ${tool.failedCount}`} tone="warning" />
                          ) : null}
                          {tool.blockedCount === 0 && tool.failedCount === 0 ? (
                            <span className="text-xs text-muted-foreground">正常</span>
                          ) : null}
                        </div>
                      </TableCell>
                    </TableRow>
                  ))}
                </TableBody>
              </Table>
            </div>
          </>
        )}
      </CardContent>
    </Card>
  )
}
