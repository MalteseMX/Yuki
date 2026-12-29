import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { RefreshCw, Wrench } from 'lucide-react'
import { DiagnosticSection } from '@/components/common/diagnostic-section'
import { EmptyState } from '@/components/common/empty-state'
import { FilterBar } from '@/components/common/filter-bar'
import { PaginationBar } from '@/components/common/pagination-bar'
import { QueryErrorCard } from '@/components/common/query-error-card'
import { StatusBadge } from '@/components/common/status-badge'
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
import { useUrlFilters } from '@/hooks/use-url-filters'
import { adminApi } from '@/lib/api/admin'
import { queryKeys } from '@/lib/api/query-keys'
import {
  BUILTIN_TOOL_LABELS,
  formatDateTime,
  formatLatencyMs,
  formatReviewDecision,
  formatToolCallStatus,
  formatToolName,
} from '@/lib/formatters/labels'
import type { AdminToolCallSummary } from '@/lib/types/admin'

const PAGE_SIZE = 50
const FILTER_DEFAULTS = { tcStatus: 'all', tcDecision: 'all', tcTool: 'all', tcOffset: '0' }

export function ToolCallsTab() {
  const { values, setFilters, resetFilters } = useUrlFilters(FILTER_DEFAULTS)
  const [selected, setSelected] = useState<AdminToolCallSummary | null>(null)

  const offset = Math.max(0, Number.parseInt(values.tcOffset, 10) || 0)

  const query = useQuery({
    queryKey: queryKeys.toolCalls.list({
      status: values.tcStatus,
      decision: values.tcDecision,
      tool: values.tcTool,
      offset,
    }),
    queryFn: () =>
      adminApi.listToolCalls({
        status: values.tcStatus === 'all' ? undefined : values.tcStatus,
        reviewDecision: values.tcDecision === 'all' ? undefined : values.tcDecision,
        toolName: values.tcTool === 'all' ? undefined : values.tcTool,
        limit: PAGE_SIZE,
        offset,
      }),
    staleTime: 10_000,
  })

  const items = query.data?.items ?? []

  return (
    <div className="space-y-4">
      <div className="flex justify-end">
        <Button
          type="button"
          variant="outline"
          size="sm"
          disabled={query.isFetching}
          onClick={() => void query.refetch()}
        >
          <RefreshCw
            className={`size-3.5 ${query.isFetching ? 'animate-spin' : ''}`}
            strokeWidth={1.75}
          />
          刷新
        </Button>
      </div>

      <FilterBar
        hasActiveFilters={
          values.tcStatus !== 'all' || values.tcDecision !== 'all' || values.tcTool !== 'all'
        }
        onReset={resetFilters}
      >
        <Select
          value={values.tcStatus}
          onValueChange={(v) => {
            if (v) setFilters({ tcStatus: v, tcOffset: '0' })
          }}
        >
          <SelectTrigger aria-label="按执行状态筛选" className="w-36 rounded-[12px] bg-card shadow-(--shadow-control)">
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
          value={values.tcDecision}
          onValueChange={(v) => {
            if (v) setFilters({ tcDecision: v, tcOffset: '0' })
          }}
        >
          <SelectTrigger aria-label="按审核结论筛选" className="w-40 rounded-[12px] bg-card shadow-(--shadow-control)">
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
          value={values.tcTool}
          onValueChange={(v) => {
            if (v) setFilters({ tcTool: v, tcOffset: '0' })
          }}
        >
          <SelectTrigger aria-label="按工具类型筛选" className="w-44 rounded-[12px] bg-card shadow-(--shadow-control)">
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
      </FilterBar>

      {query.isError ? <QueryErrorCard error={query.error} onRetry={() => void query.refetch()} /> : null}

      <Card flush>
        <CardContent className="p-0">
          {query.isLoading ? (
            <div className="space-y-2.5 p-5">
              <Skeleton className="h-11 w-full rounded-[10px]" />
              <Skeleton className="h-11 w-full rounded-[10px]" />
            </div>
          ) : items.length === 0 ? (
            <EmptyState icon={<Wrench className="size-5" />} title="暂无工具调用记录" />
          ) : (
            <Table caption="工具调用与安全审核列表">
              <TableHeader>
                <TableRow>
                  <TableHead>工具能力</TableHead>
                  <TableHead>助手与用户</TableHead>
                  <TableHead>执行状态</TableHead>
                  <TableHead>审核结论</TableHead>
                  <TableHead className="text-right">耗时</TableHead>
                  <TableHead>调用时间</TableHead>
                  <TableHead className="text-right">详情</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {items.map((item) => {
                  const statusMeta = formatToolCallStatus(item.status)
                  const reviewMeta = formatReviewDecision(item.reviewDecision)
                  return (
                    <TableRow
                      key={item.id}
                      selected={selected?.id === item.id}
                      className="cursor-pointer"
                      onClick={() => setSelected(item)}
                    >
                      <TableCell>
                        <div className="flex flex-col">
                          <span className="font-medium text-foreground">
                            {formatToolName(item.toolName)}
                          </span>
                          <span className="font-mono text-[11px] text-muted-foreground">
                            {item.toolName} · S{item.stepNo}
                          </span>
                        </div>
                      </TableCell>
                      <TableCell>
                        <div className="flex flex-col">
                          <span className="font-medium text-foreground">
                            {item.assistantName || '未命名助手'}
                          </span>
                          <span className="text-xs text-muted-foreground">
                            {item.userDisplayName || '未知用户'}
                          </span>
                        </div>
                      </TableCell>
                      <TableCell>
                        <StatusBadge label={statusMeta.label} tone={statusMeta.tone} />
                      </TableCell>
                      <TableCell>
                        <StatusBadge label={reviewMeta.label} tone={reviewMeta.tone} />
                      </TableCell>
                      <TableCell className="text-right text-xs tabular-nums text-muted-foreground">
                        {formatLatencyMs(item.durationMs)}
                      </TableCell>
                      <TableCell className="text-xs tabular-nums text-muted-foreground">
                        {formatDateTime(item.startedAt)}
                      </TableCell>
                      <TableCell className="text-right">
                        <Button
                          type="button"
                          variant="ghost"
                          size="xs"
                          aria-label={`查看 ${formatToolName(item.toolName)} 调用详情`}
                          onClick={(e) => {
                            e.stopPropagation()
                            setSelected(item)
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

      <PaginationBar
        offset={offset}
        pageSize={PAGE_SIZE}
        itemCount={items.length}
        isFetching={query.isFetching}
        onOffsetChange={(next) => setFilters({ tcOffset: String(next) })}
      />

      <Sheet
        open={Boolean(selected)}
        onOpenChange={(open) => {
          if (!open) setSelected(null)
        }}
      >
        <SheetContent className="flex flex-col sm:max-w-lg">
          {selected ? (
            <>
              <SheetHeader>
                <SheetTitle>{formatToolName(selected.toolName)}</SheetTitle>
                <SheetDescription>
                  {selected.assistantName || '未命名助手'} · {selected.userDisplayName || '未知用户'}
                </SheetDescription>
              </SheetHeader>
              <div className="flex-1 space-y-4 overflow-y-auto px-6 py-4">
                <div className="flex flex-wrap items-center gap-2">
                  <StatusBadge
                    label={formatToolCallStatus(selected.status).label}
                    tone={formatToolCallStatus(selected.status).tone}
                  />
                  <StatusBadge
                    label={formatReviewDecision(selected.reviewDecision).label}
                    tone={formatReviewDecision(selected.reviewDecision).tone}
                  />
                </div>
                {selected.reviewReason ? (
                  <div className="rounded-[14px] bg-(--bg-grouped) p-3.5 text-xs text-foreground">
                    <div className="mb-1 font-semibold text-muted-foreground">审核说明</div>
                    <p>{selected.reviewReason}</p>
                  </div>
                ) : null}
                {selected.argumentsJson ? (
                  <div className="space-y-1.5">
                    <div className="text-xs font-medium text-muted-foreground">调用参数</div>
                    <pre className="max-h-48 overflow-auto rounded-[14px] bg-(--bg-grouped) p-3.5 font-mono text-[11px] leading-relaxed">
                      {selected.argumentsJson}
                    </pre>
                  </div>
                ) : null}
                {selected.outputContent ? (
                  <div className="space-y-1.5">
                    <div className="text-xs font-medium text-muted-foreground">执行返回</div>
                    <pre className="max-h-56 overflow-auto rounded-[14px] bg-(--bg-grouped) p-3.5 font-mono text-[11px] leading-relaxed">
                      {selected.outputContent}
                    </pre>
                  </div>
                ) : null}
                <Separator />
                <DiagnosticSection
                  fields={[
                    { label: '调用编号', value: selected.id },
                    { label: '运行编号', value: selected.runId },
                    { label: '原始工具名', value: selected.toolName },
                    { label: '耗时', value: formatLatencyMs(selected.durationMs) },
                    { label: '开始时间', value: formatDateTime(selected.startedAt) },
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
