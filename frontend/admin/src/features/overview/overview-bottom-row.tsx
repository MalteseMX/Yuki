import { Link } from 'react-router'
import {
  Activity,
  AlertTriangle,
  Bot,
  Check,
  CheckCircle2,
  Copy,
  PlayCircle,
  ShieldAlert,
  Users,
  Wallet,
} from 'lucide-react'
import { EmptyState } from '@/components/common/empty-state'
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
import {
  formatAuditAction,
  formatCompactNumber,
  formatDateTime,
  formatPercent,
  formatSeverity,
  formatUsdMicros,
  maskIdentifier,
} from '@/lib/formatters/labels'
import type {
  AdminOperationalStats,
  AssistantCostBreakdown,
  ErrorBreakdown,
  OverviewAlertItem,
} from '@/lib/types/admin'

export function AssistantLeaderboardCard({
  assistants,
  isLoading,
}: {
  assistants: AssistantCostBreakdown[]
  isLoading: boolean
}) {
  const { copiedKey, copy } = useClipboard()
  const maxCost = Math.max(1, ...assistants.map((a) => a.costMicros))

  return (
    <Card className="flex flex-col lg:col-span-7">
      <CardHeader className="flex flex-row items-center justify-between gap-2 pb-2">
        <CardTitle className="flex items-center gap-2 text-[15px]">
          <Bot className="size-4 text-(--accent)" strokeWidth={1.75} aria-hidden="true" />
          助手消耗排行
        </CardTitle>
        <Link to="/runs" className="text-xs font-medium text-(--accent-text) hover:underline">
          运行记录 →
        </Link>
      </CardHeader>

      <CardContent className="flex-1 p-0 pt-1">
        {isLoading ? (
          <div className="space-y-2.5 px-5 pb-5">
            <Skeleton className="h-10 w-full rounded-[10px]" />
            <Skeleton className="h-10 w-full rounded-[10px]" />
            <Skeleton className="h-10 w-full rounded-[10px]" />
          </div>
        ) : assistants.length === 0 ? (
          <EmptyState icon={<Activity className="size-5" />} title="当前时间段暂无助手消耗记录" />
        ) : (
          <Table caption="助手成本消耗排行" responsive="scroll">
            <TableHeader>
              <TableRow>
                <TableHead>助手与所属用户</TableHead>
                <TableHead className="text-right">调用</TableHead>
                <TableHead className="text-right">缓存率</TableHead>
                <TableHead className="text-right">成本</TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {assistants.slice(0, 10).map((item) => {
                const displayTitle = item.assistantName?.trim() || maskIdentifier(item.assistantId)
                const ownerLabel = item.userDisplayName?.trim() || item.userEmail?.trim() || ''
                const cacheRate = item.inputTokens > 0 ? item.cachedTokens / item.inputTokens : 0
                const barWidth = Math.max(4, Math.round((item.costMicros / maxCost) * 100))
                const isCopied = copiedKey === item.assistantId

                return (
                  <TableRow key={item.assistantId}>
                    <TableCell>
                      <div className="flex items-center gap-1.5">
                        <div className="min-w-0">
                          <div className="truncate font-medium text-foreground">{displayTitle}</div>
                          <div className="flex items-center gap-1.5 text-[11px] text-muted-foreground">
                            {ownerLabel ? <span className="truncate">{ownerLabel}</span> : null}
                            <span className="font-mono opacity-75">
                              #{item.assistantId.slice(0, 6).toUpperCase()}
                            </span>
                          </div>
                        </div>
                        <Button
                          type="button"
                          variant="ghost"
                          size="icon-xs"
                          aria-label={`复制 ${displayTitle} 编号`}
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
                    <TableCell className="text-right text-xs tabular-nums text-muted-foreground">
                      {formatPercent(cacheRate)}
                    </TableCell>
                    <TableCell className="text-right">
                      <div className="flex flex-col items-end gap-1">
                        <span className="font-mono text-xs font-semibold tabular-nums text-foreground">
                          {formatUsdMicros(item.costMicros)}
                        </span>
                        <div className="h-1 w-16 overflow-hidden rounded-full bg-(--fill-2)">
                          <div
                            className="h-full rounded-full bg-(--accent)"
                            style={{ width: `${barWidth}%` }}
                          />
                        </div>
                      </div>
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

export function OperationalPulseCard({
  operational,
  errors,
  alerts,
  isLoading,
}: {
  operational: AdminOperationalStats | undefined
  errors: ErrorBreakdown[]
  alerts: OverviewAlertItem[]
  isLoading: boolean
}) {
  return (
    <div className="space-y-4 lg:col-span-5">
      {/* Platform Asset Baseline */}
      <Card>
        <CardHeader className="pb-2">
          <CardTitle className="text-[15px]">平台实时资产与队列</CardTitle>
        </CardHeader>
        <CardContent>
          {isLoading ? (
            <div className="grid grid-cols-2 gap-2.5">
              <Skeleton className="h-16 rounded-[12px]" />
              <Skeleton className="h-16 rounded-[12px]" />
              <Skeleton className="h-16 rounded-[12px]" />
              <Skeleton className="h-16 rounded-[12px]" />
            </div>
          ) : (
            <div className="grid grid-cols-2 gap-2.5">
              <AssetTile
                to="/users"
                icon={<Users className="size-3.5 text-(--accent)" strokeWidth={1.75} />}
                label="注册用户"
                value={`${formatCompactNumber(operational?.totalUsers ?? 0)} 人`}
                meta={`正常 ${operational?.activeUsers ?? 0} · 停用 ${operational?.suspendedUsers ?? 0}`}
              />
              <AssetTile
                to="/templates"
                icon={<Bot className="size-3.5 text-(--accent)" strokeWidth={1.75} />}
                label="已创建助手"
                value={`${formatCompactNumber(operational?.totalAssistants ?? 0)} 个`}
                meta="模板与默认配置"
              />
              <AssetTile
                to="/credits"
                icon={<Wallet className="size-3.5 text-(--accent)" strokeWidth={1.75} />}
                label="平台额度池"
                value={formatUsdMicros(operational?.totalCreditBalanceMicros ?? 0)}
                meta={
                  (operational?.frozenCreditAccounts ?? 0) > 0
                    ? `冻结账户 ${operational?.frozenCreditAccounts} 个`
                    : '全部账户正常'
                }
                warn={(operational?.frozenCreditAccounts ?? 0) > 0}
              />
              <AssetTile
                to={(operational?.pendingApprovals ?? 0) > 0 ? '/tool-calls?tab=approvals' : '/runs'}
                icon={<PlayCircle className="size-3.5 text-(--accent)" strokeWidth={1.75} />}
                label="实时任务"
                value={`${operational?.runningRuns ?? 0} 运行中`}
                meta={`待审批 ${operational?.pendingApprovals ?? 0} · 强停 ${operational?.forceStoppedRuns ?? 0}`}
                warn={
                  (operational?.pendingApprovals ?? 0) > 0 ||
                  (operational?.forceStoppedRuns ?? 0) > 0
                }
              />
            </div>
          )}
        </CardContent>
      </Card>

      {/* Error & High-Severity Audit Pulse */}
      <Card>
        <CardHeader className="flex flex-row items-center justify-between gap-2 pb-2">
          <CardTitle className="flex items-center gap-2 text-[15px]">
            <ShieldAlert className="size-4 text-(--status-warning-fg)" strokeWidth={1.75} aria-hidden="true" />
            上游错误与高危信号
          </CardTitle>
          <Link to="/audit-logs" className="text-xs font-medium text-(--accent-text) hover:underline">
            安全审计 →
          </Link>
        </CardHeader>
        <CardContent className="space-y-4">
          {isLoading ? (
            <Skeleton className="h-28 w-full rounded-[12px]" />
          ) : (
            <>
              <div className="space-y-2">
                <div className="text-xs font-medium text-muted-foreground">上游模型异常聚合</div>
                {errors.length === 0 ? (
                  <div className="flex items-center gap-2 rounded-[12px] bg-(--status-success-bg) px-3.5 py-2.5 text-xs font-medium text-(--status-success-fg)">
                    <CheckCircle2 className="size-4 shrink-0" strokeWidth={1.75} aria-hidden="true" />
                    <span>当前时间窗口零上游模型错误</span>
                  </div>
                ) : (
                  <ul className="divide-y divide-(--separator)/70 overflow-hidden rounded-[12px] bg-(--bg-grouped)">
                    {errors.slice(0, 5).map((err) => (
                      <li
                        key={`${err.statusCode}-${err.errorType}`}
                        className="flex items-center justify-between gap-2 px-3.5 py-2 text-xs"
                      >
                        <span className="flex min-w-0 items-center gap-2">
                          <AlertTriangle
                            className="size-3.5 shrink-0 text-(--status-danger-fg)"
                            strokeWidth={1.75}
                            aria-hidden="true"
                          />
                          <span className="truncate font-mono text-foreground">{err.errorType}</span>
                          {err.statusCode > 0 ? (
                            <span className="shrink-0 font-mono text-[11px] text-muted-foreground">
                              HTTP {err.statusCode}
                            </span>
                          ) : null}
                        </span>
                        <span className="shrink-0 font-mono font-semibold tabular-nums text-(--status-danger-fg)">
                          {formatCompactNumber(err.count)} 次
                        </span>
                      </li>
                    ))}
                  </ul>
                )}
              </div>

              {alerts.length > 0 ? (
                <div className="space-y-2">
                  <div className="text-xs font-medium text-muted-foreground">近期高危安全审计</div>
                  <ul className="divide-y divide-(--separator)/70 overflow-hidden rounded-[12px] bg-(--bg-grouped)">
                    {alerts.slice(0, 4).map((alert) => {
                      const sev = formatSeverity(alert.severity)
                      return (
                        <li
                          key={alert.id}
                          className="flex items-center justify-between gap-2 px-3.5 py-2 text-xs"
                        >
                          <div className="min-w-0">
                            <div className="truncate font-medium text-foreground">
                              {formatAuditAction(alert.category, alert.action)}
                            </div>
                            <div className="truncate text-[11px] tabular-nums text-muted-foreground">
                              {formatDateTime(alert.occurredAt)}
                            </div>
                          </div>
                          <StatusBadge label={sev.label} tone={sev.tone} />
                        </li>
                      )
                    })}
                  </ul>
                </div>
              ) : null}
            </>
          )}
        </CardContent>
      </Card>
    </div>
  )
}

function AssetTile({
  to,
  icon,
  label,
  value,
  meta,
  warn = false,
}: {
  to: string
  icon: React.ReactNode
  label: string
  value: string
  meta: string
  warn?: boolean
}) {
  return (
    <Link
      to={to}
      className="group rounded-[14px] bg-(--bg-grouped) p-3.5 transition-colors hover:bg-(--fill-2)"
    >
      <div className="flex items-center gap-1.5 text-[11px] font-medium text-muted-foreground">
        {icon}
        <span>{label}</span>
      </div>
      <div className="mt-1.5 text-base font-bold tracking-tight tabular-nums text-foreground">
        {value}
      </div>
      <div
        className={`mt-0.5 truncate text-[11px] tabular-nums ${
          warn ? 'font-medium text-(--status-warning-fg)' : 'text-muted-foreground'
        }`}
      >
        {meta}
      </div>
    </Link>
  )
}
