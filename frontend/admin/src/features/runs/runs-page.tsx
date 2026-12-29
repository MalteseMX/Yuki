import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { PlayCircle, RefreshCw } from 'lucide-react'
import { EmptyState } from '@/components/common/empty-state'
import { FilterBar } from '@/components/common/filter-bar'
import { PageHeader } from '@/components/common/page-header'
import { PaginationBar } from '@/components/common/pagination-bar'
import { QueryErrorCard } from '@/components/common/query-error-card'
import { StatusBadge } from '@/components/common/status-badge'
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
import { Skeleton } from '@/components/ui/skeleton'
import {
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from '@/components/ui/table'
import { RunTraceSheet } from '@/features/runs/run-trace-sheet'
import { useUrlFilters } from '@/hooks/use-url-filters'
import { adminApi } from '@/lib/api/admin'
import { queryKeys } from '@/lib/api/query-keys'
import {
  formatAgentRole,
  formatCompactNumber,
  formatDateTime,
  formatRunDuration,
  formatRunStatus,
  formatRunTrigger,
} from '@/lib/formatters/labels'

const PAGE_SIZE = 50
const RUN_FILTER_DEFAULTS = { status: 'all', minSteps: 'all', offset: '0' }

export function RunsPage() {
  const { values, setFilters, resetFilters } = useUrlFilters(RUN_FILTER_DEFAULTS)
  const [selectedRunId, setSelectedRunId] = useState<string | null>(null)

  const offset = Math.max(0, Number.parseInt(values.offset, 10) || 0)

  const runsQuery = useQuery({
    queryKey: queryKeys.runs.list({
      status: values.status,
      minSteps: values.minSteps,
      offset,
    }),
    queryFn: () =>
      adminApi.listRuns({
        status: values.status === 'all' ? undefined : values.status,
        minSteps: values.minSteps === 'all' ? undefined : Number.parseInt(values.minSteps, 10),
        limit: PAGE_SIZE,
        offset,
      }),
    staleTime: 10_000,
  })

  const runs = runsQuery.data?.items ?? []

  return (
    <div className="mx-auto max-w-7xl space-y-5">
      <PageHeader
        title="运行记录"
        badge={
          !runsQuery.isLoading ? (
            <Badge variant="secondary" className="tabular-nums">
              本页 {runs.length} 条
            </Badge>
          ) : null
        }
        actions={
          <Button
            type="button"
            variant="outline"
            size="sm"
            disabled={runsQuery.isFetching}
            onClick={() => void runsQuery.refetch()}
          >
            <RefreshCw
              className={`size-3.5 ${runsQuery.isFetching ? 'animate-spin' : ''}`}
              strokeWidth={1.75}
            />
            刷新
          </Button>
        }
      />

      <FilterBar
        hasActiveFilters={values.status !== 'all' || values.minSteps !== 'all'}
        onReset={resetFilters}
      >
        <Select
          value={values.status}
          onValueChange={(v) => {
            if (v) setFilters({ status: v, offset: '0' })
          }}
        >
          <SelectTrigger aria-label="按运行状态筛选" className="w-40">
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
          value={values.minSteps}
          onValueChange={(v) => {
            if (v) setFilters({ minSteps: v, offset: '0' })
          }}
        >
          <SelectTrigger aria-label="按最小步数筛选" className="w-40">
            <SelectValue />
          </SelectTrigger>
          <SelectContent>
            <SelectItem value="all">全部步数</SelectItem>
            <SelectItem value="5">5 步以上</SelectItem>
            <SelectItem value="15">15 步以上</SelectItem>
            <SelectItem value="30">30 步以上（长链路）</SelectItem>
          </SelectContent>
        </Select>
      </FilterBar>

      {runsQuery.isError ? (
        <QueryErrorCard error={runsQuery.error} onRetry={() => void runsQuery.refetch()} />
      ) : null}

      <Card>
        <CardContent className="p-0">
          {runsQuery.isLoading ? (
            <div className="space-y-2.5 p-5">
              <Skeleton className="h-11 w-full rounded-[10px]" />
              <Skeleton className="h-11 w-full rounded-[10px]" />
              <Skeleton className="h-11 w-full rounded-[10px]" />
            </div>
          ) : runs.length === 0 ? (
            <EmptyState icon={<PlayCircle className="size-5" />} title="暂无符合条件的运行记录" />
          ) : (
            <Table caption="助手执行运行记录列表">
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
                      selected={selectedRunId === run.id}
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
                        <StatusBadge label={statusMeta.label} tone={statusMeta.tone} />
                      </TableCell>
                      <TableCell className="text-right font-medium tabular-nums">
                        {run.stepCount}
                      </TableCell>
                      <TableCell className="text-right text-xs tabular-nums text-muted-foreground">
                        {formatCompactNumber(run.inputTokens)} /{' '}
                        {formatCompactNumber(run.outputTokens)}
                      </TableCell>
                      <TableCell className="text-right text-xs tabular-nums text-muted-foreground">
                        {formatRunDuration(run.startedAt, run.finishedAt)}
                      </TableCell>
                      <TableCell className="text-xs tabular-nums text-muted-foreground">
                        {formatDateTime(run.startedAt)}
                      </TableCell>
                      <TableCell className="text-right">
                        <Button
                          type="button"
                          variant="ghost"
                          size="xs"
                          aria-label={`查看运行 ${run.assistantName || run.id} 执行轨迹`}
                          onClick={(e) => {
                            e.stopPropagation()
                            setSelectedRunId(run.id)
                          }}
                        >
                          检查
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
        itemCount={runs.length}
        isFetching={runsQuery.isFetching}
        onOffsetChange={(next) => setFilters({ offset: String(next) })}
      />

      <RunTraceSheet
        runId={selectedRunId}
        onClose={() => setSelectedRunId(null)}
        onSelectRun={(id) => setSelectedRunId(id)}
      />
    </div>
  )
}
