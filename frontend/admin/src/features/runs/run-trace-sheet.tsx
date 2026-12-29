import { useQuery } from '@tanstack/react-query'
import { GitBranch, ShieldAlert, Wrench } from 'lucide-react'
import { DiagnosticSection } from '@/components/common/diagnostic-section'
import { QueryErrorCard } from '@/components/common/query-error-card'
import { StatusBadge } from '@/components/common/status-badge'
import { Badge } from '@/components/ui/badge'
import { Separator } from '@/components/ui/separator'
import {
  Sheet,
  SheetContent,
  SheetDescription,
  SheetHeader,
  SheetTitle,
} from '@/components/ui/sheet'
import { Skeleton } from '@/components/ui/skeleton'
import { adminApi } from '@/lib/api/admin'
import { queryKeys } from '@/lib/api/query-keys'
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
  middleTruncate,
} from '@/lib/formatters/labels'

interface RunTraceSheetProps {
  runId: string | null
  onClose: () => void
  onSelectRun: (runId: string) => void
}

/**
 * macOS Console-inspired execution timeline inspector for an agent run.
 */
export function RunTraceSheet({ runId, onClose, onSelectRun }: RunTraceSheetProps) {
  const traceQuery = useQuery({
    queryKey: queryKeys.runs.trace(runId ?? ''),
    queryFn: () => adminApi.getRunTrace(runId!),
    enabled: Boolean(runId),
  })

  const trace = traceQuery.data

  return (
    <Sheet
      open={Boolean(runId)}
      onOpenChange={(open) => {
        if (!open) onClose()
      }}
    >
      <SheetContent className="flex flex-col sm:max-w-xl">
        <SheetHeader>
          <SheetTitle className="flex items-center gap-2">
            <span>运行执行轨迹</span>
            {trace ? (
              <StatusBadge
                label={formatRunStatus(trace.run.status).label}
                tone={formatRunStatus(trace.run.status).tone}
              />
            ) : null}
          </SheetTitle>
          <SheetDescription className="font-mono text-xs">
            {trace
              ? `${trace.run.assistantName || '未命名助手'} · ${middleTruncate(trace.run.id)}`
              : runId
                ? middleTruncate(runId)
                : ''}
          </SheetDescription>
        </SheetHeader>

        <div className="flex-1 space-y-5 overflow-y-auto px-5 py-4">
          {traceQuery.isLoading ? (
            <div className="space-y-3">
              <Skeleton className="h-20 w-full rounded-[12px]" />
              <Skeleton className="h-28 w-full rounded-[12px]" />
            </div>
          ) : traceQuery.isError ? (
            <QueryErrorCard error={traceQuery.error} onRetry={() => void traceQuery.refetch()} />
          ) : trace ? (
            <>
              <div className="grid grid-cols-2 gap-2.5 sm:grid-cols-4">
                <MetricBox label="总步数" value={`${trace.run.stepCount} 步`} />
                <MetricBox
                  label="总耗时"
                  value={formatRunDuration(trace.run.startedAt, trace.run.finishedAt)}
                />
                <MetricBox
                  label="输入 Token"
                  value={formatCompactNumber(trace.run.inputTokens)}
                />
                <MetricBox
                  label="输出 Token"
                  value={formatCompactNumber(trace.run.outputTokens)}
                />
              </div>

              <dl className="grid grid-cols-2 gap-x-4 gap-y-2 rounded-[14px] bg-(--bg-grouped) p-4 text-xs">
                <div>
                  <dt className="text-muted-foreground">触发来源</dt>
                  <dd className="mt-0.5 font-medium text-foreground">
                    {formatRunTrigger(trace.run.triggerType)}
                  </dd>
                </div>
                <div>
                  <dt className="text-muted-foreground">执行角色</dt>
                  <dd className="mt-0.5 font-medium text-foreground">
                    {formatAgentRole(trace.run.agentRole)}
                    {trace.run.depth > 0 ? ` · 深度 L${trace.run.depth}` : ''}
                  </dd>
                </div>
                <div>
                  <dt className="text-muted-foreground">开始时间</dt>
                  <dd className="mt-0.5 font-mono tabular-nums text-foreground">
                    {formatDateTime(trace.run.startedAt)}
                  </dd>
                </div>
                <div>
                  <dt className="text-muted-foreground">结束时间</dt>
                  <dd className="mt-0.5 font-mono tabular-nums text-foreground">
                    {formatDateTime(trace.run.finishedAt)}
                  </dd>
                </div>
              </dl>

              {trace.toolCalls.length > 0 ? (
                <section className="space-y-2.5">
                  <h2 className="flex items-center gap-1.5 text-[13px] font-semibold text-foreground">
                    <Wrench className="size-3.5 text-(--accent)" strokeWidth={1.75} aria-hidden="true" />
                    工具调用时间线（{trace.toolCalls.length}）
                  </h2>
                  <ol className="relative space-y-2.5 border-l border-(--separator) pl-4">
                    {trace.toolCalls.map((tc) => {
                      const statusMeta = formatToolCallStatus(tc.status)
                      const reviewMeta = formatReviewDecision(tc.reviewDecision)
                      return (
                        <li
                          key={tc.id}
                          className="relative rounded-[14px] bg-(--bg-grouped) p-3.5 text-xs"
                        >
                          <span
                            aria-hidden="true"
                            className="absolute top-4 -left-[21px] size-2.5 rounded-full border-2 border-popover bg-(--accent)"
                          />
                          <div className="flex flex-wrap items-center justify-between gap-2">
                            <div className="flex items-center gap-2">
                              <Badge variant="secondary" className="font-mono text-[11px] tabular-nums">
                                S{tc.stepNo}
                              </Badge>
                              <span className="font-semibold text-foreground">
                                {formatToolName(tc.toolName)}
                              </span>
                            </div>
                            <div className="flex items-center gap-1.5">
                              <StatusBadge label={statusMeta.label} tone={statusMeta.tone} />
                              <StatusBadge label={reviewMeta.label} tone={reviewMeta.tone} />
                            </div>
                          </div>
                          {tc.reviewReason ? (
                            <p className="mt-1.5 text-muted-foreground">审核说明：{tc.reviewReason}</p>
                          ) : null}
                          <div className="mt-2 flex items-center justify-between font-mono text-[11px] tabular-nums text-muted-foreground">
                            <span>{tc.toolName}</span>
                            <span>{formatLatencyMs(tc.durationMs)}</span>
                          </div>
                        </li>
                      )
                    })}
                  </ol>
                </section>
              ) : null}

              {trace.approvals.length > 0 ? (
                <section className="space-y-2.5">
                  <h2 className="flex items-center gap-1.5 text-[13px] font-semibold text-foreground">
                    <ShieldAlert
                      className="size-3.5 text-(--status-warning-fg)"
                      strokeWidth={1.75}
                      aria-hidden="true"
                    />
                    用户敏感审批单（{trace.approvals.length}）
                  </h2>
                  <ul className="space-y-2">
                    {trace.approvals.map((ap) => {
                      const st = formatApprovalStatus(ap.status)
                      const risk = formatSeverity(ap.riskLevel)
                      return (
                        <li key={ap.id} className="rounded-[14px] bg-(--bg-grouped) p-3.5 text-xs">
                          <div className="flex items-center justify-between gap-2">
                            <span className="font-semibold text-foreground">
                              {formatToolName(ap.toolName)}
                            </span>
                            <div className="flex items-center gap-1.5">
                              <StatusBadge label={risk.label} tone={risk.tone} />
                              <StatusBadge label={st.label} tone={st.tone} />
                            </div>
                          </div>
                          {ap.userSummary ? (
                            <p className="mt-1 text-foreground">{ap.userSummary}</p>
                          ) : null}
                          {ap.reason ? (
                            <p className="mt-1 text-muted-foreground">原因：{ap.reason}</p>
                          ) : null}
                        </li>
                      )
                    })}
                  </ul>
                </section>
              ) : null}

              {trace.childRuns.length > 0 ? (
                <section className="space-y-2.5">
                  <h2 className="flex items-center gap-1.5 text-[13px] font-semibold text-foreground">
                    <GitBranch className="size-3.5 text-(--accent)" strokeWidth={1.75} aria-hidden="true" />
                    派生协作子任务（{trace.childRuns.length}）
                  </h2>
                  <ul className="space-y-2">
                    {trace.childRuns.map((child) => {
                      const st = formatRunStatus(child.status)
                      return (
                        <li key={child.id}>
                          <button
                            type="button"
                            onClick={() => onSelectRun(child.id)}
                            className="flex w-full items-center justify-between gap-2 rounded-[14px] bg-(--bg-grouped) px-3.5 py-3 text-left text-xs transition-colors hover:bg-(--fill-2)"
                          >
                            <div className="min-w-0">
                              <div className="font-medium text-foreground">
                                {formatAgentRole(child.agentRole)} · 深度 L{child.depth}
                              </div>
                              <div className="font-mono text-[11px] tabular-nums text-muted-foreground">
                                {middleTruncate(child.id)} · {child.stepCount} 步
                              </div>
                            </div>
                            <StatusBadge label={st.label} tone={st.tone} />
                          </button>
                        </li>
                      )
                    })}
                  </ul>
                </section>
              ) : null}

              <Separator />

              <DiagnosticSection
                fields={[
                  { label: '运行编号', value: trace.run.id },
                  { label: '根运行编号', value: trace.run.rootRunId },
                  { label: 'Workflow ID', value: trace.run.workflowId },
                  { label: '助手编号', value: trace.run.assistantId },
                ]}
                rawJson={trace.run.errorJson || undefined}
              />
            </>
          ) : null}
        </div>
      </SheetContent>
    </Sheet>
  )
}

function MetricBox({ label, value }: { label: string; value: string }) {
  return (
    <div className="rounded-[14px] bg-(--bg-grouped) px-3.5 py-3">
      <div className="text-[11px] text-muted-foreground">{label}</div>
      <div className="mt-0.5 text-sm font-semibold tabular-nums text-foreground">{value}</div>
    </div>
  )
}
