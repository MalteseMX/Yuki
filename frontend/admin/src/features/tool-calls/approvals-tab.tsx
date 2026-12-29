import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { RefreshCw, ShieldCheck } from 'lucide-react'
import { DiagnosticSection } from '@/components/common/diagnostic-section'
import { EmptyState } from '@/components/common/empty-state'
import { PaginationBar } from '@/components/common/pagination-bar'
import { QueryErrorCard } from '@/components/common/query-error-card'
import { SegmentedControl } from '@/components/common/segmented-control'
import { StatusBadge } from '@/components/common/status-badge'
import { Button } from '@/components/ui/button'
import { Card, CardContent } from '@/components/ui/card'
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
  formatApprovalStatus,
  formatDateTime,
  formatSeverity,
  formatToolName,
} from '@/lib/formatters/labels'
import type { AdminApprovalSummary } from '@/lib/types/admin'

const PAGE_SIZE = 50
const FILTER_DEFAULTS = { apStatus: 'all', apOffset: '0' }

export function ApprovalsTab() {
  const { values, setFilters } = useUrlFilters(FILTER_DEFAULTS)
  const [selected, setSelected] = useState<AdminApprovalSummary | null>(null)

  const offset = Math.max(0, Number.parseInt(values.apOffset, 10) || 0)

  const query = useQuery({
    queryKey: queryKeys.approvals.list({ status: values.apStatus, offset }),
    queryFn: () =>
      adminApi.listApprovals({
        status: values.apStatus === 'all' ? undefined : values.apStatus,
        limit: PAGE_SIZE,
        offset,
      }),
    staleTime: 10_000,
  })

  const items = query.data?.items ?? []

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-2.5">
        <SegmentedControl
          ariaLabel="按审批单状态筛选"
          value={values.apStatus}
          onValueChange={(next) => setFilters({ apStatus: next, apOffset: '0' })}
          options={[
            { value: 'all', label: '全部状态' },
            { value: 'pending', label: '待审批' },
            { value: 'approved', label: '已同意' },
            { value: 'rejected', label: '已拒绝' },
            { value: 'expired', label: '已过期' },
          ]}
        />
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

      {query.isError ? <QueryErrorCard error={query.error} onRetry={() => void query.refetch()} /> : null}

      <Card flush>
        <CardContent className="p-0">
          {query.isLoading ? (
            <div className="space-y-2.5 p-5">
              <Skeleton className="h-11 w-full rounded-[10px]" />
              <Skeleton className="h-11 w-full rounded-[10px]" />
            </div>
          ) : items.length === 0 ? (
            <EmptyState icon={<ShieldCheck className="size-5" />} title="暂无用户敏感审批单" />
          ) : (
            <Table caption="用户敏感操作审批单列表">
              <TableHeader>
                <TableRow>
                  <TableHead>涉及工具</TableHead>
                  <TableHead>操作摘要</TableHead>
                  <TableHead>助手与用户</TableHead>
                  <TableHead>风险等级</TableHead>
                  <TableHead>审批状态</TableHead>
                  <TableHead>创建时间</TableHead>
                  <TableHead className="text-right">详情</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {items.map((ap) => {
                  const statusMeta = formatApprovalStatus(ap.status)
                  const riskMeta = formatSeverity(ap.riskLevel)
                  return (
                    <TableRow
                      key={ap.id}
                      selected={selected?.id === ap.id}
                      className="cursor-pointer"
                      onClick={() => setSelected(ap)}
                    >
                      <TableCell className="font-medium text-foreground">
                        {formatToolName(ap.toolName)}
                      </TableCell>
                      <TableCell className="max-w-60 truncate text-muted-foreground">
                        {ap.userSummary || ap.reason || '—'}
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
                      <TableCell>
                        <StatusBadge label={riskMeta.label} tone={riskMeta.tone} />
                      </TableCell>
                      <TableCell>
                        <StatusBadge label={statusMeta.label} tone={statusMeta.tone} />
                      </TableCell>
                      <TableCell className="text-xs tabular-nums text-muted-foreground">
                        {formatDateTime(ap.createdAt)}
                      </TableCell>
                      <TableCell className="text-right">
                        <Button
                          type="button"
                          variant="ghost"
                          size="xs"
                          aria-label={`查看 ${formatToolName(ap.toolName)} 审批单详情`}
                          onClick={(e) => {
                            e.stopPropagation()
                            setSelected(ap)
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
        onOffsetChange={(next) => setFilters({ apOffset: String(next) })}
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
                <SheetTitle>{formatToolName(selected.toolName)} · 敏感审批单</SheetTitle>
                <SheetDescription>
                  {selected.assistantName || '未命名助手'} · {selected.userDisplayName || '未知用户'}
                </SheetDescription>
              </SheetHeader>
              <div className="flex-1 space-y-4 overflow-y-auto px-5 py-4 text-xs">
                <div className="flex flex-wrap items-center gap-2">
                  <StatusBadge
                    label={formatSeverity(selected.riskLevel).label}
                    tone={formatSeverity(selected.riskLevel).tone}
                  />
                  <StatusBadge
                    label={formatApprovalStatus(selected.status).label}
                    tone={formatApprovalStatus(selected.status).tone}
                  />
                </div>
                {selected.userSummary ? (
                  <div className="rounded-[14px] bg-(--bg-grouped) p-3.5 text-sm text-foreground">
                    {selected.userSummary}
                  </div>
                ) : null}
                {selected.reason ? (
                  <p className="text-muted-foreground">风控说明：{selected.reason}</p>
                ) : null}
                {selected.decidedNote ? (
                  <p className="text-muted-foreground">审批备注：{selected.decidedNote}</p>
                ) : null}
                {selected.argumentsJson ? (
                  <div className="space-y-1.5">
                    <div className="font-medium text-muted-foreground">冻结参数快照</div>
                    <pre className="max-h-56 overflow-auto rounded-[14px] bg-(--bg-grouped) p-3.5 font-mono text-[11px] leading-relaxed">
                      {selected.argumentsJson}
                    </pre>
                  </div>
                ) : null}
                <Separator />
                <DiagnosticSection
                  fields={[
                    { label: '审批编号', value: selected.id },
                    { label: '运行编号', value: selected.runId },
                    { label: '工具调用编号', value: selected.toolCallId },
                    { label: '创建时间', value: formatDateTime(selected.createdAt) },
                    { label: '决策时间', value: formatDateTime(selected.decidedAt) },
                    { label: '过期时间', value: formatDateTime(selected.expiresAt) },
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
