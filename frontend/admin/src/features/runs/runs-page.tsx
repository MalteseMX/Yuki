import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import {
  AlertCircle,
  ChevronRight,
  GitBranch,
  PlayCircle,
  RefreshCw,
  ShieldAlert,
  Wrench,
} from 'lucide-react'
import { DiagnosticSection } from '@/components/common/diagnostic-section'
import { EmptyState } from '@/components/common/empty-state'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Card, CardContent } from '@/components/ui/card'
import {
  Collapsible,
  CollapsibleContent,
  CollapsibleTrigger,
} from '@/components/ui/collapsible'
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from '@/components/ui/select'
import { Separator } from '@/components/ui/separator'
import {
  Sheet,
  SheetContent,
  SheetDescription,
  SheetHeader,
  SheetTitle,
} from '@/components/ui/sheet'
import { Skeleton } from '@/components/ui/skeleton'
import {
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from '@/components/ui/table'
import { adminApi } from '@/lib/api/admin'
import { getErrorMessage } from '@/lib/api/error-map'
import {
  formatAgentRole,
  formatApprovalStatus,
  formatCompactNumber,
  formatDateTime,
  formatLatencyMs,
  formatReviewDecision,
  formatRunDuration,
  formatRunStatus,
  formatRunTrigger,
  formatSeverity,
  formatToolCallStatus,
  formatToolName,
  toneBadgeClass,
} from '@/lib/formatters/labels'
import type { AdminRunSummary, AdminToolCallSummary } from '@/lib/types/admin'

const PAGE_SIZE = 50

export function RunsPage() {
  const [statusFilter, setStatusFilter] = useState('all')
  const [minStepsFilter, setMinStepsFilter] = useState('all')
  const [offset, setOffset] = useState(0)
  const [selectedRunId, setSelectedRunId] = useState<string | null>(null)

  const { data, isLoading, isFetching, isError, error, refetch } = useQuery({
    queryKey: ['admin', 'runs', statusFilter, minStepsFilter, offset],
    queryFn: () =>
      adminApi.listRuns({
        status: statusFilter === 'all' ? undefined : statusFilter,
        minSteps: minStepsFilter === 'all' ? undefined : Number.parseInt(minStepsFilter, 10),
        limit: PAGE_SIZE,
        offset,
      }),
    staleTime: 10_000,
  })

  const runs = data?.items ?? []

  const traceQuery = useQuery({
    queryKey: ['admin', 'runs', 'trace', selectedRunId],
    queryFn: () => adminApi.getRunTrace(selectedRunId!),
    enabled: Boolean(selectedRunId),
  })

  const trace = traceQuery.data

  return (
    <div className="mx-auto max-w-7xl space-y-5">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex items-center gap-2.5">
          <h2 className="text-lg font-semibold tracking-tight">运行记录</h2>
          {!isLoading ? (
            <Badge variant="secondary" className="tabular-nums">
              本页 {runs.length} 条
            </Badge>
          ) : null}
        </div>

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

      <Card>
        <CardContent className="flex flex-wrap items-center gap-3 pt-4">
          <Select
            value={statusFilter}
            onValueChange={(v) => {
              if (v) {
                setStatusFilter(v)
                setOffset(0)
              }
            }}
          >
            <SelectTrigger className="w-40 cursor-pointer">
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              <SelectItem value="all">全部运行状态</SelectItem>
              <SelectItem value="running">执行中</SelectItem>
              <SelectItem value="waiting_approval">待用户审批</SelectItem>
              <SelectItem value="completed">已完成</SelectItem>
              <SelectItem value="failed">执行失败</SelectItem>
              <SelectItem value="force_stopped">超步强停</SelectItem>
              <SelectItem value="cancelled">已取消</SelectItem>
            </SelectContent>
          </Select>

          <Select
            value={minStepsFilter}
            onValueChange={(v) => {
              if (v) {
                setMinStepsFilter(v)
                setOffset(0)
              }
            }}
          >
            <SelectTrigger className="w-40 cursor-pointer">
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              <SelectItem value="all">全部步数</SelectItem>
              <SelectItem value="5">5 步以上</SelectItem>
              <SelectItem value="15">15 步以上</SelectItem>
              <SelectItem value="30">30 步以上（长链路）</SelectItem>
            </SelectContent>
          </Select>

          {statusFilter !== 'all' || minStepsFilter !== 'all' ? (
            <Button
              type="button"
              variant="ghost"
              size="sm"
              onClick={() => {
                setStatusFilter('all')
                setMinStepsFilter('all')
                setOffset(0)
              }}
            >
              重置筛选
            </Button>
          ) : null}
        </CardContent>
      </Card>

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

      <Card>
        <CardContent className="p-0">
          {isLoading ? (
            <div className="space-y-3 p-5">
              <Skeleton className="h-11 w-full rounded-xl" />
              <Skeleton className="h-11 w-full rounded-xl" />
              <Skeleton className="h-11 w-full rounded-xl" />
            </div>
          ) : runs.length === 0 ? (
            <EmptyState icon={<PlayCircle className="size-5" />} title="暂无符合条件的运行记录" />
          ) : (
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead>助手与用户</TableHead>
                  <TableHead>来源与角色</TableHead>
                  <TableHead>状态</TableHead>
                  <TableHead className="text-right">步数</TableHead>
                  <TableHead className="text-right">输入 / 输出 Token</TableHead>
                  <TableHead className="text-right">耗时</TableHead>
                  <TableHead>开始时间</TableHead>
                  <TableHead className="text-right">轨迹</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {runs.map((run) => {
                  const statusMeta = formatRunStatus(run.status)
                  return (
                    <TableRow
                      key={run.id}
                      className="cursor-pointer"
                      onClick={() => setSelectedRunId(run.id)}
                    >
                      <TableCell>
                        <div className="flex flex-col">
                          <span className="font-medium text-foreground">
                            {run.assistantName || '未命名助手'}
                          </span>
                          <span className="text-xs text-muted-foreground">
                            {run.userDisplayName || run.userEmail || '未知用户'}
                          </span>
                        </div>
                      </TableCell>
                      <TableCell>
                        <div className="flex items-center gap-1.5">
                          <span className="text-xs text-foreground">
                            {formatRunTrigger(run.triggerType)}
                          </span>
                          <Badge variant="outline" className="text-[11px]">
                            {formatAgentRole(run.agentRole)}
                            {run.depth > 0 ? ` · L${run.depth}` : ''}
                          </Badge>
                        </div>
                      </TableCell>
                      <TableCell>
                        <Badge variant="outline" className={toneBadgeClass(statusMeta.tone)}>
                          {statusMeta.label}
                        </Badge>
                      </TableCell>
                      <TableCell className="text-right font-medium tabular-nums">
                        {run.stepCount} 步
                      </TableCell>
                      <TableCell className="text-right text-xs text-muted-foreground tabular-nums">
                        {formatCompactNumber(run.inputTokens)} /{' '}
                        {formatCompactNumber(run.outputTokens)}
                      </TableCell>
                      <TableCell className="text-right text-xs text-muted-foreground tabular-nums">
                        {formatRunDuration(run.startedAt, run.finishedAt)}
                      </TableCell>
                      <TableCell className="text-xs text-muted-foreground tabular-nums">
                        {formatDateTime(run.startedAt)}
                      </TableCell>
                      <TableCell className="text-right">
                        <Button
                          type="button"
                          variant="ghost"
                          size="xs"
                          onClick={(e) => {
                            e.stopPropagation()
                            setSelectedRunId(run.id)
                          }}
                        >
                          查看轨迹
                        </Button>
                      </TableCell>
                    </TableRow>
                  )
                })}
              </TableBody>
            </Table>
          )}
        </CardContent>
      </Card>

      {offset > 0 || runs.length === PAGE_SIZE ? (
        <div className="flex items-center justify-end gap-2">
          <Button
            type="button"
            variant="outline"
            size="sm"
            disabled={offset === 0}
            onClick={() => setOffset((prev) => Math.max(0, prev - PAGE_SIZE))}
          >
            上一页
          </Button>
          <Button
            type="button"
            variant="outline"
            size="sm"
            disabled={runs.length < PAGE_SIZE}
            onClick={() => setOffset((prev) => prev + PAGE_SIZE)}
          >
            下一页
          </Button>
        </div>
      ) : null}

      <Sheet
        open={Boolean(selectedRunId)}
        onOpenChange={(open) => {
          if (!open) setSelectedRunId(null)
        }}
      >
        <SheetContent className="flex flex-col sm:max-w-2xl">
          <SheetHeader>
            <SheetTitle>
              {trace ? `${trace.run.assistantName || '未命名助手'} · 执行轨迹` : '执行轨迹'}
            </SheetTitle>
            <SheetDescription>
              {trace
                ? `${trace.run.userDisplayName || trace.run.userEmail} · ${formatRunTrigger(
                    trace.run.triggerType,
                  )} · ${formatAgentRole(trace.run.agentRole)}`
                : '正在加载任务执行明细…'}
            </SheetDescription>
          </SheetHeader>

          <div className="flex-1 space-y-5 overflow-y-auto px-4 py-2">
            {traceQuery.isLoading ? (
              <div className="space-y-3">
                <Skeleton className="h-20 w-full rounded-xl" />
                <Skeleton className="h-24 w-full rounded-xl" />
                <Skeleton className="h-24 w-full rounded-xl" />
              </div>
            ) : traceQuery.isError ? (
              <div className="flex items-center gap-2 rounded-xl border border-destructive/30 p-3 text-sm text-destructive">
                <AlertCircle className="size-4 shrink-0" />
                <span>{getErrorMessage(traceQuery.error)}</span>
              </div>
            ) : trace ? (
              <>
                <RunSummaryHeader run={trace.run} />

                {trace.run.errorJson && trace.run.errorJson !== '{}' ? (
                  <div className="rounded-xl border border-destructive/30 bg-destructive/5 p-3 text-xs">
                    <div className="font-medium text-destructive">异常终止详情</div>
                    <pre className="mt-1.5 max-h-36 overflow-auto whitespace-pre-wrap font-mono text-[11px] text-foreground">
                      {trace.run.errorJson}
                    </pre>
                  </div>
                ) : null}

                <Separator />

                <section className="space-y-2.5">
                  <div className="flex items-center justify-between">
                    <h3 className="flex items-center gap-1.5 text-sm font-medium">
                      <Wrench className="size-4 text-muted-foreground" />
                      工具调用时间线
                    </h3>
                    <span className="text-xs text-muted-foreground tabular-nums">
                      共 {trace.toolCalls.length} 次
                    </span>
                  </div>

                  {trace.toolCalls.length === 0 ? (
                    <p className="rounded-xl bg-muted/40 px-3.5 py-3 text-xs text-muted-foreground">
                      本次运行未触发工具调用。
                    </p>
                  ) : (
                    <div className="space-y-2">
                      {trace.toolCalls.map((tc) => (
                        <ToolCallTimelineItem key={tc.id} tc={tc} />
                      ))}
                    </div>
                  )}
                </section>

                {trace.approvals.length > 0 ? (
                  <section className="space-y-2.5">
                    <h3 className="flex items-center gap-1.5 text-sm font-medium">
                      <ShieldAlert className="size-4 text-muted-foreground" />
                      用户审批记录（{trace.approvals.length}）
                    </h3>
                    <div className="space-y-2">
                      {trace.approvals.map((ap) => {
                        const statusMeta = formatApprovalStatus(ap.status)
                        const riskMeta = formatSeverity(ap.riskLevel)
                        return (
                          <div
                            key={ap.id}
                            className="rounded-xl border border-border/70 p-3 text-xs space-y-1.5"
                          >
                            <div className="flex flex-wrap items-center justify-between gap-2">
                              <span className="font-medium text-foreground">
                                {formatToolName(ap.toolName)}
                              </span>
                              <div className="flex items-center gap-1.5">
                                <Badge variant="outline" className={toneBadgeClass(riskMeta.tone)}>
                                  {riskMeta.label}
                                </Badge>
                                <Badge variant="outline" className={toneBadgeClass(statusMeta.tone)}>
                                  {statusMeta.label}
                                </Badge>
                              </div>
                            </div>
                            {ap.userSummary || ap.reason ? (
                              <p className="text-muted-foreground">
                                {ap.userSummary || ap.reason}
                              </p>
                            ) : null}
                            {ap.decidedNote ? (
                              <p className="text-foreground">审批备注：{ap.decidedNote}</p>
                            ) : null}
                          </div>
                        )
                      })}
                    </div>
                  </section>
                ) : null}

                {trace.childRuns.length > 0 ? (
                  <section className="space-y-2.5">
                    <h3 className="flex items-center gap-1.5 text-sm font-medium">
                      <GitBranch className="size-4 text-muted-foreground" />
                      派生协作子任务（{trace.childRuns.length}）
                    </h3>
                    <div className="space-y-2">
                      {trace.childRuns.map((child) => {
                        const childStatus = formatRunStatus(child.status)
                        return (
                          <button
                            key={child.id}
                            type="button"
                            onClick={() => setSelectedRunId(child.id)}
                            className="flex w-full cursor-pointer items-center justify-between rounded-xl border border-border/70 px-3.5 py-2.5 text-left text-xs transition-colors hover:bg-muted/40"
                          >
                            <div className="space-y-0.5">
                              <div className="flex items-center gap-2">
                                <span className="font-medium text-foreground">
                                  {formatAgentRole(child.agentRole)} · L{child.depth}
                                </span>
                                <Badge
                                  variant="outline"
                                  className={toneBadgeClass(childStatus.tone)}
                                >
                                  {childStatus.label}
                                </Badge>
                              </div>
                              <div className="text-muted-foreground tabular-nums">
                                {child.stepCount} 步 · {formatRunDuration(child.startedAt, child.finishedAt)}
                              </div>
                            </div>
                            <ChevronRight className="size-4 text-muted-foreground" />
                          </button>
                        )
                      })}
                    </div>
                  </section>
                ) : null}

                <DiagnosticSection
                  fields={[
                    { label: '运行编号', value: trace.run.id },
                    { label: '根运行编号', value: trace.run.rootRunId },
                    { label: '父运行编号', value: trace.run.parentRunId },
                    { label: '助手编号', value: trace.run.assistantId },
                    { label: '用户编号', value: trace.run.userId },
                    { label: '调度标识', value: trace.run.workflowId },
                  ]}
                />
              </>
            ) : null}
          </div>
        </SheetContent>
      </Sheet>
    </div>
  )
}

function RunSummaryHeader({ run }: { run: AdminRunSummary }) {
  const statusMeta = formatRunStatus(run.status)
  return (
    <div className="grid grid-cols-2 gap-3 sm:grid-cols-4">
      <div className="rounded-xl bg-muted/40 p-3">
        <div className="text-xs text-muted-foreground">状态</div>
        <div className="mt-1.5">
          <Badge variant="outline" className={toneBadgeClass(statusMeta.tone)}>
            {statusMeta.label}
          </Badge>
        </div>
      </div>
      <div className="rounded-xl bg-muted/40 p-3">
        <div className="text-xs text-muted-foreground">执行步数</div>
        <div className="mt-1 text-base font-semibold tabular-nums">{run.stepCount} 步</div>
      </div>
      <div className="rounded-xl bg-muted/40 p-3">
        <div className="text-xs text-muted-foreground">总耗时</div>
        <div className="mt-1 text-base font-semibold tabular-nums">
          {formatRunDuration(run.startedAt, run.finishedAt)}
        </div>
      </div>
      <div className="rounded-xl bg-muted/40 p-3">
        <div className="text-xs text-muted-foreground">Token（入 / 缓 / 出）</div>
        <div className="mt-1 text-xs font-medium tabular-nums">
          {formatCompactNumber(run.inputTokens)} / {formatCompactNumber(run.cachedTokens)} /{' '}
          {formatCompactNumber(run.outputTokens)}
        </div>
      </div>
    </div>
  )
}

function ToolCallTimelineItem({ tc }: { tc: AdminToolCallSummary }) {
  const [open, setOpen] = useState(false)
  const statusMeta = formatToolCallStatus(tc.status)
  const reviewMeta = formatReviewDecision(tc.reviewDecision)

  return (
    <Collapsible
      open={open}
      onOpenChange={setOpen}
      className="rounded-xl border border-border/70 bg-card"
    >
      <CollapsibleTrigger className="flex w-full cursor-pointer items-center justify-between gap-2 px-3.5 py-2.5 text-left">
        <div className="min-w-0 space-y-0.5">
          <div className="flex flex-wrap items-center gap-1.5">
            <span className="text-xs font-medium text-muted-foreground tabular-nums">
              第 {tc.stepNo} 步
            </span>
            <span className="text-xs font-semibold text-foreground">
              {formatToolName(tc.toolName)}
            </span>
            <Badge variant="outline" className={toneBadgeClass(statusMeta.tone)}>
              {statusMeta.label}
            </Badge>
            <Badge variant="outline" className={toneBadgeClass(reviewMeta.tone)}>
              {reviewMeta.label}
            </Badge>
          </div>
          {tc.reviewReason ? (
            <p className="truncate text-xs text-muted-foreground">{tc.reviewReason}</p>
          ) : null}
        </div>
        <span className="shrink-0 text-xs text-muted-foreground tabular-nums">
          {formatLatencyMs(tc.durationMs)}
        </span>
      </CollapsibleTrigger>

      <CollapsibleContent className="space-y-2.5 border-t border-border/60 px-3.5 py-3 text-xs">
        {tc.argumentsJson ? (
          <div>
            <div className="mb-1 text-muted-foreground">调用参数</div>
            <pre className="max-h-40 overflow-auto rounded-lg bg-muted/40 p-2 font-mono text-[11px] whitespace-pre-wrap">
              {tc.argumentsJson}
            </pre>
          </div>
        ) : null}
        {tc.outputContent ? (
          <div>
            <div className="mb-1 text-muted-foreground">返回结果</div>
            <pre className="max-h-44 overflow-auto rounded-lg bg-muted/40 p-2 font-mono text-[11px] whitespace-pre-wrap">
              {tc.outputContent}
            </pre>
          </div>
        ) : null}
      </CollapsibleContent>
    </Collapsible>
  )
}
