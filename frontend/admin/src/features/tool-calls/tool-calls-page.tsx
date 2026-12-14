import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { AlertCircle, RefreshCw, ShieldCheck, Wrench } from 'lucide-react'
import { DiagnosticSection } from '@/components/common/diagnostic-section'
import { EmptyState } from '@/components/common/empty-state'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Card, CardContent } from '@/components/ui/card'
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
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs'
import { adminApi } from '@/lib/api/admin'
import { getErrorMessage } from '@/lib/api/error-map'
import {
  BUILTIN_TOOL_LABELS,
  formatApprovalStatus,
  formatDateTime,
  formatLatencyMs,
  formatReviewDecision,
  formatSeverity,
  formatToolCallStatus,
  formatToolName,
  toneBadgeClass,
} from '@/lib/formatters/labels'
import type { AdminApprovalSummary, AdminToolCallSummary } from '@/lib/types/admin'

const PAGE_SIZE = 50

export function ToolCallsPage() {
  const [tab, setTab] = useState<'tool-calls' | 'approvals'>('tool-calls')

  const [tcStatus, setTcStatus] = useState('all')
  const [tcDecision, setTcDecision] = useState('all')
  const [tcTool, setTcTool] = useState('all')
  const [tcOffset, setTcOffset] = useState(0)
  const [selectedToolCall, setSelectedToolCall] = useState<AdminToolCallSummary | null>(null)

  const [apStatus, setApStatus] = useState('all')
  const [apOffset, setApOffset] = useState(0)
  const [selectedApproval, setSelectedApproval] = useState<AdminApprovalSummary | null>(null)

  const toolCallsQuery = useQuery({
    queryKey: ['admin', 'tool-calls', tcStatus, tcDecision, tcTool, tcOffset],
    queryFn: () =>
      adminApi.listToolCalls({
        status: tcStatus === 'all' ? undefined : tcStatus,
        reviewDecision: tcDecision === 'all' ? undefined : tcDecision,
        toolName: tcTool === 'all' ? undefined : tcTool,
        limit: PAGE_SIZE,
        offset: tcOffset,
      }),
    staleTime: 10_000,
  })

  const approvalsQuery = useQuery({
    queryKey: ['admin', 'approvals', apStatus, apOffset],
    queryFn: () =>
      adminApi.listApprovals({
        status: apStatus === 'all' ? undefined : apStatus,
        limit: PAGE_SIZE,
        offset: apOffset,
      }),
    staleTime: 10_000,
  })

  const toolCalls = toolCallsQuery.data?.items ?? []
  const approvals = approvalsQuery.data?.items ?? []
  const pendingCount = approvals.filter((a) => a.status === 'pending').length

  const isFetching = tab === 'tool-calls' ? toolCallsQuery.isFetching : approvalsQuery.isFetching
  const handleRefresh = () => {
    if (tab === 'tool-calls') {
      void toolCallsQuery.refetch()
    } else {
      void approvalsQuery.refetch()
    }
  }

  return (
    <div className="mx-auto max-w-7xl space-y-5">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex items-center gap-2.5">
          <h2 className="text-lg font-semibold tracking-tight">工具审核与审批</h2>
          {pendingCount > 0 ? (
            <Badge variant="outline" className={toneBadgeClass('warning')}>
              {pendingCount} 条待用户审批
            </Badge>
          ) : null}
        </div>

        <Button
          type="button"
          variant="outline"
          size="sm"
          disabled={isFetching}
          onClick={handleRefresh}
        >
          <RefreshCw className={`size-3.5 ${isFetching ? 'animate-spin' : ''}`} />
          刷新
        </Button>
      </div>

      <Tabs
        value={tab}
        onValueChange={(v) => {
          if (v) setTab(v as 'tool-calls' | 'approvals')
        }}
      >
        <TabsList>
          <TabsTrigger value="tool-calls">工具调用审核</TabsTrigger>
          <TabsTrigger value="approvals">用户敏感审批单</TabsTrigger>
        </TabsList>

        <TabsContent value="tool-calls" className="mt-4 space-y-4">
          <Card>
            <CardContent className="flex flex-wrap items-center gap-3 pt-4">
              <Select
                value={tcStatus}
                onValueChange={(v) => {
                  if (v) {
                    setTcStatus(v)
                    setTcOffset(0)
                  }
                }}
              >
                <SelectTrigger className="w-36 cursor-pointer">
                  <SelectValue />
                </SelectTrigger>
                <SelectContent>
                  <SelectItem value="all">全部执行状态</SelectItem>
                  <SelectItem value="succeeded">已成功</SelectItem>
                  <SelectItem value="failed">执行失败</SelectItem>
                  <SelectItem value="blocked">已拦截</SelectItem>
                  <SelectItem value="denied">已拒绝</SelectItem>
                  <SelectItem value="awaiting_approval">待用户审批</SelectItem>
                </SelectContent>
              </Select>

              <Select
                value={tcDecision}
                onValueChange={(v) => {
                  if (v) {
                    setTcDecision(v)
                    setTcOffset(0)
                  }
                }}
              >
                <SelectTrigger className="w-40 cursor-pointer">
                  <SelectValue />
                </SelectTrigger>
                <SelectContent>
                  <SelectItem value="all">全部审核结论</SelectItem>
                  <SelectItem value="allow">审核放行</SelectItem>
                  <SelectItem value="deny">审核拒绝</SelectItem>
                  <SelectItem value="escalate_to_user">升级用户确认</SelectItem>
                  <SelectItem value="fail_closed">异常拦截</SelectItem>
                </SelectContent>
              </Select>

              <Select
                value={tcTool}
                onValueChange={(v) => {
                  if (v) {
                    setTcTool(v)
                    setTcOffset(0)
                  }
                }}
              >
                <SelectTrigger className="w-44 cursor-pointer">
                  <SelectValue />
                </SelectTrigger>
                <SelectContent>
                  <SelectItem value="all">全部工具</SelectItem>
                  {Object.entries(BUILTIN_TOOL_LABELS).map(([key, label]) => (
                    <SelectItem key={key} value={key}>
                      {label}
                    </SelectItem>
                  ))}
                </SelectContent>
              </Select>

              {tcStatus !== 'all' || tcDecision !== 'all' || tcTool !== 'all' ? (
                <Button
                  type="button"
                  variant="ghost"
                  size="sm"
                  onClick={() => {
                    setTcStatus('all')
                    setTcDecision('all')
                    setTcTool('all')
                    setTcOffset(0)
                  }}
                >
                  重置
                </Button>
              ) : null}
            </CardContent>
          </Card>

          {toolCallsQuery.isError ? (
            <Card className="border-destructive/30">
              <CardContent className="flex items-center justify-between gap-4 py-4">
                <div className="flex items-center gap-2.5 text-sm text-destructive">
                  <AlertCircle className="size-4 shrink-0" />
                  <span>{getErrorMessage(toolCallsQuery.error)}</span>
                </div>
                <Button
                  type="button"
                  variant="outline"
                  size="sm"
                  onClick={() => void toolCallsQuery.refetch()}
                >
                  重试
                </Button>
              </CardContent>
            </Card>
          ) : null}

          <Card>
            <CardContent className="p-0">
              {toolCallsQuery.isLoading ? (
                <div className="space-y-3 p-5">
                  <Skeleton className="h-11 w-full rounded-xl" />
                  <Skeleton className="h-11 w-full rounded-xl" />
                  <Skeleton className="h-11 w-full rounded-xl" />
                </div>
              ) : toolCalls.length === 0 ? (
                <EmptyState icon={<Wrench className="size-5" />} title="暂无工具调用记录" />
              ) : (
                <Table>
                  <TableHeader>
                    <TableRow>
                      <TableHead>调用时间</TableHead>
                      <TableHead>助手与用户</TableHead>
                      <TableHead>工具</TableHead>
                      <TableHead>审核结论</TableHead>
                      <TableHead>执行状态</TableHead>
                      <TableHead className="text-right">耗时</TableHead>
                      <TableHead className="text-right">详情</TableHead>
                    </TableRow>
                  </TableHeader>
                  <TableBody>
                    {toolCalls.map((tc) => {
                      const statusMeta = formatToolCallStatus(tc.status)
                      const reviewMeta = formatReviewDecision(tc.reviewDecision)
                      return (
                        <TableRow
                          key={tc.id}
                          className="cursor-pointer"
                          onClick={() => setSelectedToolCall(tc)}
                        >
                          <TableCell className="text-xs text-muted-foreground tabular-nums">
                            {formatDateTime(tc.startedAt)}
                          </TableCell>
                          <TableCell>
                            <div className="flex flex-col">
                              <span className="font-medium text-foreground">
                                {tc.assistantName || '未命名助手'}
                              </span>
                              <span className="text-xs text-muted-foreground">
                                {tc.userDisplayName || '未知用户'}
                              </span>
                            </div>
                          </TableCell>
                          <TableCell>
                            <div className="flex flex-col">
                              <span className="font-medium">{formatToolName(tc.toolName)}</span>
                              {tc.reviewReason ? (
                                <span className="max-w-56 truncate text-xs text-muted-foreground">
                                  {tc.reviewReason}
                                </span>
                              ) : null}
                            </div>
                          </TableCell>
                          <TableCell>
                            <Badge variant="outline" className={toneBadgeClass(reviewMeta.tone)}>
                              {reviewMeta.label}
                            </Badge>
                          </TableCell>
                          <TableCell>
                            <Badge variant="outline" className={toneBadgeClass(statusMeta.tone)}>
                              {statusMeta.label}
                            </Badge>
                          </TableCell>
                          <TableCell className="text-right text-xs text-muted-foreground tabular-nums">
                            {formatLatencyMs(tc.durationMs)}
                          </TableCell>
                          <TableCell className="text-right">
                            <Button
                              type="button"
                              variant="ghost"
                              size="xs"
                              onClick={(e) => {
                                e.stopPropagation()
                                setSelectedToolCall(tc)
                              }}
                            >
                              查看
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

          {tcOffset > 0 || toolCalls.length === PAGE_SIZE ? (
            <div className="flex items-center justify-end gap-2">
              <Button
                type="button"
                variant="outline"
                size="sm"
                disabled={tcOffset === 0}
                onClick={() => setTcOffset((prev) => Math.max(0, prev - PAGE_SIZE))}
              >
                上一页
              </Button>
              <Button
                type="button"
                variant="outline"
                size="sm"
                disabled={toolCalls.length < PAGE_SIZE}
                onClick={() => setTcOffset((prev) => prev + PAGE_SIZE)}
              >
                下一页
              </Button>
            </div>
          ) : null}
        </TabsContent>

        <TabsContent value="approvals" className="mt-4 space-y-4">
          <Card>
            <CardContent className="flex flex-wrap items-center gap-3 pt-4">
              <Select
                value={apStatus}
                onValueChange={(v) => {
                  if (v) {
                    setApStatus(v)
                    setApOffset(0)
                  }
                }}
              >
                <SelectTrigger className="w-40 cursor-pointer">
                  <SelectValue />
                </SelectTrigger>
                <SelectContent>
                  <SelectItem value="all">全部审批状态</SelectItem>
                  <SelectItem value="pending">待审批</SelectItem>
                  <SelectItem value="approved">已同意</SelectItem>
                  <SelectItem value="rejected">已拒绝</SelectItem>
                  <SelectItem value="expired">已过期</SelectItem>
                </SelectContent>
              </Select>
            </CardContent>
          </Card>

          {approvalsQuery.isError ? (
            <Card className="border-destructive/30">
              <CardContent className="flex items-center justify-between gap-4 py-4">
                <div className="flex items-center gap-2.5 text-sm text-destructive">
                  <AlertCircle className="size-4 shrink-0" />
                  <span>{getErrorMessage(approvalsQuery.error)}</span>
                </div>
                <Button
                  type="button"
                  variant="outline"
                  size="sm"
                  onClick={() => void approvalsQuery.refetch()}
                >
                  重试
                </Button>
              </CardContent>
            </Card>
          ) : null}

          <Card>
            <CardContent className="p-0">
              {approvalsQuery.isLoading ? (
                <div className="space-y-3 p-5">
                  <Skeleton className="h-11 w-full rounded-xl" />
                  <Skeleton className="h-11 w-full rounded-xl" />
                  <Skeleton className="h-11 w-full rounded-xl" />
                </div>
              ) : approvals.length === 0 ? (
                <EmptyState icon={<ShieldCheck className="size-5" />} title="暂无用户敏感审批记录" />
              ) : (
                <Table>
                  <TableHeader>
                    <TableRow>
                      <TableHead>发起时间</TableHead>
                      <TableHead>助手与用户</TableHead>
                      <TableHead>涉及工具</TableHead>
                      <TableHead>风险级别</TableHead>
                      <TableHead>审批摘要</TableHead>
                      <TableHead>审批状态</TableHead>
                      <TableHead className="text-right">详情</TableHead>
                    </TableRow>
                  </TableHeader>
                  <TableBody>
                    {approvals.map((ap) => {
                      const statusMeta = formatApprovalStatus(ap.status)
                      const riskMeta = formatSeverity(ap.riskLevel)
                      return (
                        <TableRow
                          key={ap.id}
                          className="cursor-pointer"
                          onClick={() => setSelectedApproval(ap)}
                        >
                          <TableCell className="text-xs text-muted-foreground tabular-nums">
                            {formatDateTime(ap.createdAt)}
                          </TableCell>
                          <TableCell>
                            <div className="flex flex-col">
                              <span className="font-medium text-foreground">
                                {ap.assistantName || '未命名助手'}
                              </span>
                              <span className="text-xs text-muted-foreground">
                                {ap.userDisplayName || '未知用户'}
                              </span>
                            </div>
                          </TableCell>
                          <TableCell className="font-medium">
                            {formatToolName(ap.toolName)}
                          </TableCell>
                          <TableCell>
                            <Badge variant="outline" className={toneBadgeClass(riskMeta.tone)}>
                              {riskMeta.label}
                            </Badge>
                          </TableCell>
                          <TableCell className="max-w-64 truncate text-xs text-muted-foreground">
                            {ap.userSummary || ap.reason || '—'}
                          </TableCell>
                          <TableCell>
                            <Badge variant="outline" className={toneBadgeClass(statusMeta.tone)}>
                              {statusMeta.label}
                            </Badge>
                          </TableCell>
                          <TableCell className="text-right">
                            <Button
                              type="button"
                              variant="ghost"
                              size="xs"
                              onClick={(e) => {
                                e.stopPropagation()
                                setSelectedApproval(ap)
                              }}
                            >
                              查看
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
        </TabsContent>
      </Tabs>

      <Sheet
        open={Boolean(selectedToolCall)}
        onOpenChange={(open) => {
          if (!open) setSelectedToolCall(null)
        }}
      >
        <SheetContent className="flex flex-col sm:max-w-xl">
          {selectedToolCall ? (
            <>
              <SheetHeader>
                <SheetTitle>{formatToolName(selectedToolCall.toolName)}</SheetTitle>
                <SheetDescription>
                  {selectedToolCall.assistantName || '未命名助手'} ·{' '}
                  {selectedToolCall.userDisplayName || '未知用户'} · 第 {selectedToolCall.stepNo} 步
                </SheetDescription>
              </SheetHeader>

              <div className="flex-1 space-y-4 overflow-y-auto px-4 py-2 text-xs">
                <div className="flex flex-wrap items-center gap-2">
                  <Badge
                    variant="outline"
                    className={toneBadgeClass(formatReviewDecision(selectedToolCall.reviewDecision).tone)}
                  >
                    {formatReviewDecision(selectedToolCall.reviewDecision).label}
                  </Badge>
                  <Badge
                    variant="outline"
                    className={toneBadgeClass(formatToolCallStatus(selectedToolCall.status).tone)}
                  >
                    {formatToolCallStatus(selectedToolCall.status).label}
                  </Badge>
                  <span className="text-muted-foreground tabular-nums">
                    耗时 {formatLatencyMs(selectedToolCall.durationMs)}
                  </span>
                </div>

                {selectedToolCall.reviewReason ? (
                  <div className="rounded-xl bg-muted/40 p-3">
                    <div className="text-muted-foreground">审核说明</div>
                    <p className="mt-1 text-foreground">{selectedToolCall.reviewReason}</p>
                  </div>
                ) : null}

                <Separator />

                {selectedToolCall.argumentsJson ? (
                  <div>
                    <div className="mb-1.5 font-medium text-muted-foreground">调用参数</div>
                    <pre className="max-h-48 overflow-auto rounded-xl bg-muted/40 p-3 font-mono text-[11px] whitespace-pre-wrap">
                      {selectedToolCall.argumentsJson}
                    </pre>
                  </div>
                ) : null}

                {selectedToolCall.outputContent ? (
                  <div>
                    <div className="mb-1.5 font-medium text-muted-foreground">执行输出</div>
                    <pre className="max-h-56 overflow-auto rounded-xl bg-muted/40 p-3 font-mono text-[11px] whitespace-pre-wrap">
                      {selectedToolCall.outputContent}
                    </pre>
                  </div>
                ) : null}

                <DiagnosticSection
                  fields={[
                    { label: '调用编号', value: selectedToolCall.id },
                    { label: '运行编号', value: selectedToolCall.runId },
                    { label: '原始工具名', value: selectedToolCall.toolName },
                    { label: '开始时间', value: selectedToolCall.startedAt },
                    { label: '结束时间', value: selectedToolCall.finishedAt },
                  ]}
                />
              </div>
            </>
          ) : null}
        </SheetContent>
      </Sheet>

      <Sheet
        open={Boolean(selectedApproval)}
        onOpenChange={(open) => {
          if (!open) setSelectedApproval(null)
        }}
      >
        <SheetContent className="flex flex-col sm:max-w-xl">
          {selectedApproval ? (
            <>
              <SheetHeader>
                <SheetTitle>{formatToolName(selectedApproval.toolName)} · 敏感审批单</SheetTitle>
                <SheetDescription>
                  {selectedApproval.assistantName || '未命名助手'} ·{' '}
                  {selectedApproval.userDisplayName || '未知用户'}
                </SheetDescription>
              </SheetHeader>

              <div className="flex-1 space-y-4 overflow-y-auto px-4 py-2 text-xs">
                <div className="flex flex-wrap items-center gap-2">
                  <Badge
                    variant="outline"
                    className={toneBadgeClass(formatSeverity(selectedApproval.riskLevel).tone)}
                  >
                    {formatSeverity(selectedApproval.riskLevel).label}
                  </Badge>
                  <Badge
                    variant="outline"
                    className={toneBadgeClass(formatApprovalStatus(selectedApproval.status).tone)}
                  >
                    {formatApprovalStatus(selectedApproval.status).label}
                  </Badge>
                </div>

                {selectedApproval.userSummary ? (
                  <div className="rounded-xl bg-muted/40 p-3">
                    <div className="text-muted-foreground">呈现给用户的摘要</div>
                    <p className="mt-1 text-foreground">{selectedApproval.userSummary}</p>
                  </div>
                ) : null}

                {selectedApproval.reason ? (
                  <div className="rounded-xl bg-muted/40 p-3">
                    <div className="text-muted-foreground">触发审批原因</div>
                    <p className="mt-1 text-foreground">{selectedApproval.reason}</p>
                  </div>
                ) : null}

                {selectedApproval.decidedNote ? (
                  <div className="rounded-xl bg-muted/40 p-3">
                    <div className="text-muted-foreground">用户审批备注</div>
                    <p className="mt-1 text-foreground">{selectedApproval.decidedNote}</p>
                  </div>
                ) : null}

                <div className="space-y-1.5 text-muted-foreground">
                  <div className="flex justify-between">
                    <span>发起时间</span>
                    <span className="text-foreground tabular-nums">
                      {formatDateTime(selectedApproval.createdAt)}
                    </span>
                  </div>
                  <div className="flex justify-between">
                    <span>决策时间</span>
                    <span className="text-foreground tabular-nums">
                      {formatDateTime(selectedApproval.decidedAt)}
                    </span>
                  </div>
                  <div className="flex justify-between">
                    <span>过期时间</span>
                    <span className="text-foreground tabular-nums">
                      {formatDateTime(selectedApproval.expiresAt)}
                    </span>
                  </div>
                </div>

                {selectedApproval.argumentsJson ? (
                  <div>
                    <div className="mb-1.5 font-medium text-muted-foreground">待执行参数</div>
                    <pre className="max-h-48 overflow-auto rounded-xl bg-muted/40 p-3 font-mono text-[11px] whitespace-pre-wrap">
                      {selectedApproval.argumentsJson}
                    </pre>
                  </div>
                ) : null}

                <DiagnosticSection
                  fields={[
                    { label: '审批编号', value: selectedApproval.id },
                    { label: '运行编号', value: selectedApproval.runId },
                    { label: '工具调用编号', value: selectedApproval.toolCallId },
                    { label: '原始工具名', value: selectedApproval.toolName },
                  ]}
                />
              </div>
            </>
          ) : null}
        </SheetContent>
      </Sheet>
    </div>
  )
}
