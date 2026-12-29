import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { FileSearch, RefreshCw } from 'lucide-react'
import { DiagnosticSection } from '@/components/common/diagnostic-section'
import { EmptyState } from '@/components/common/empty-state'
import { FilterBar } from '@/components/common/filter-bar'
import { PageHeader } from '@/components/common/page-header'
import { PaginationBar } from '@/components/common/pagination-bar'
import { QueryErrorCard } from '@/components/common/query-error-card'
import { SegmentedControl } from '@/components/common/segmented-control'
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
import { Sheet, SheetContent, SheetHeader, SheetTitle } from '@/components/ui/sheet'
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
  AUDIT_CATEGORY_OPTIONS,
  AUDIT_OUTCOME_OPTIONS,
  AUDIT_SEVERITY_OPTIONS,
  formatActorType,
  formatAuditAction,
  formatCategory,
  formatDateTime,
  formatOutcome,
  formatResourceLabel,
  formatSeverity,
} from '@/lib/formatters/labels'
import type { AuditEventView } from '@/lib/types/admin'

type TimeFilter = 'all' | '24h' | '7d' | '30d'

const TIME_OPTIONS: Array<{ value: TimeFilter; label: string }> = [
  { value: '24h', label: '24 小时' },
  { value: '7d', label: '7 天' },
  { value: '30d', label: '30 天' },
  { value: 'all', label: '全部' },
]

const PAGE_SIZE = 50
const FILTER_DEFAULTS = {
  category: 'all',
  severity: 'all',
  outcome: 'all',
  time: '7d',
  q: '',
  offset: '0',
}

function computeFromIso(filter: TimeFilter): string | undefined {
  if (filter === 'all') return undefined
  const hours = filter === '24h' ? 24 : filter === '7d' ? 24 * 7 : 24 * 30
  return new Date(Date.now() - hours * 3600 * 1000).toISOString()
}

export function AuditLogsPage() {
  const { values, setFilters, resetFilters } = useUrlFilters(FILTER_DEFAULTS)
  const [keywordDraft, setKeywordDraft] = useState(values.q)
  const [selected, setSelected] = useState<AuditEventView | null>(null)

  const timeFilter: TimeFilter =
    values.time === 'all' || values.time === '24h' || values.time === '30d' ? values.time : '7d'
  const offset = Math.max(0, Number.parseInt(values.offset, 10) || 0)

  const query = useQuery({
    queryKey: queryKeys.auditLogs.list({
      category: values.category,
      severity: values.severity,
      outcome: values.outcome,
      timeFilter,
      keyword: values.q,
      offset,
    }),
    queryFn: () =>
      adminApi.searchAuditLogs({
        category: values.category === 'all' ? undefined : values.category,
        severity: values.severity === 'all' ? undefined : values.severity,
        outcome: values.outcome === 'all' ? undefined : values.outcome,
        q: values.q || undefined,
        from: computeFromIso(timeFilter),
        limit: PAGE_SIZE,
        offset,
      }),
  })

  const items = query.data?.items ?? []

  const extractReason = (item: AuditEventView): string => {
    const meta = item.metadata
    if (!meta || typeof meta !== 'object') return ''
    if (typeof meta.reason === 'string' && meta.reason.trim()) return meta.reason.trim()
    if (typeof meta.note === 'string' && meta.note.trim()) return meta.note.trim()
    return ''
  }

  return (
    <div className="mx-auto max-w-7xl space-y-5">
      <PageHeader
        title="安全审计"
        actions={
          <>
            <SegmentedControl
              ariaLabel="选择审计日志时间范围"
              value={timeFilter}
              onValueChange={(next) => setFilters({ time: next, offset: '0' })}
              options={TIME_OPTIONS}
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
          </>
        }
      />

      <FilterBar
        searchValue={keywordDraft}
        onSearchChange={setKeywordDraft}
        onSearchSubmit={() => setFilters({ q: keywordDraft.trim(), offset: '0' })}
        searchPlaceholder="搜索操作内容或原因关键词"
        searchAriaLabel="搜索审计日志"
        hasActiveFilters={Boolean(
          values.q ||
            values.category !== 'all' ||
            values.severity !== 'all' ||
            values.outcome !== 'all' ||
            timeFilter !== '7d',
        )}
        onReset={() => {
          setKeywordDraft('')
          resetFilters()
        }}
      >
        <Select
          value={values.category}
          onValueChange={(v) => {
            if (v) setFilters({ category: v, offset: '0' })
          }}
        >
          <SelectTrigger aria-label="按安全分类筛选" className="w-32 rounded-[12px] bg-card shadow-(--shadow-control)">
            <SelectValue />
          </SelectTrigger>
          <SelectContent>
            {AUDIT_CATEGORY_OPTIONS.map((opt) => (
              <SelectItem key={opt.value} value={opt.value}>
                {opt.label}
              </SelectItem>
            ))}
          </SelectContent>
        </Select>

        <Select
          value={values.severity}
          onValueChange={(v) => {
            if (v) setFilters({ severity: v, offset: '0' })
          }}
        >
          <SelectTrigger aria-label="按安全级别筛选" className="w-28 rounded-[12px] bg-card shadow-(--shadow-control)">
            <SelectValue />
          </SelectTrigger>
          <SelectContent>
            {AUDIT_SEVERITY_OPTIONS.map((opt) => (
              <SelectItem key={opt.value} value={opt.value}>
                {opt.label}
              </SelectItem>
            ))}
          </SelectContent>
        </Select>

        <Select
          value={values.outcome}
          onValueChange={(v) => {
            if (v) setFilters({ outcome: v, offset: '0' })
          }}
        >
          <SelectTrigger aria-label="按执行结果筛选" className="w-28 rounded-[12px] bg-card shadow-(--shadow-control)">
            <SelectValue />
          </SelectTrigger>
          <SelectContent>
            {AUDIT_OUTCOME_OPTIONS.map((opt) => (
              <SelectItem key={opt.value} value={opt.value}>
                {opt.label}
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
              <Skeleton className="h-10 w-full rounded-[10px]" />
              <Skeleton className="h-10 w-full rounded-[10px]" />
              <Skeleton className="h-10 w-full rounded-[10px]" />
            </div>
          ) : items.length === 0 ? (
            <EmptyState
              icon={<FileSearch className="size-5" />}
              title="暂无匹配的审计记录"
              description="尝试放宽时间范围或调整安全分类与结果筛选条件。"
            />
          ) : (
            <Table caption="安全审计日志列表">
              <TableHeader>
                <TableRow>
                  <TableHead className="w-44">时间</TableHead>
                  <TableHead className="w-24">主体</TableHead>
                  <TableHead className="w-28">分类</TableHead>
                  <TableHead>操作内容</TableHead>
                  <TableHead>影响对象</TableHead>
                  <TableHead className="w-24">级别</TableHead>
                  <TableHead className="w-24">结果</TableHead>
                  <TableHead className="w-20 text-right">详情</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {items.map((item) => {
                  const sevMeta = formatSeverity(item.severity)
                  const outMeta = formatOutcome(item.outcome)
                  return (
                    <TableRow
                      key={item.id}
                      selected={selected?.id === item.id}
                      className="cursor-pointer"
                      onClick={() => setSelected(item)}
                    >
                      <TableCell className="text-xs tabular-nums text-muted-foreground">
                        {formatDateTime(item.occurredAt)}
                      </TableCell>
                      <TableCell>{formatActorType(item.actorType)}</TableCell>
                      <TableCell className="text-muted-foreground">
                        {formatCategory(item.category)}
                      </TableCell>
                      <TableCell className="font-medium text-foreground">
                        {formatAuditAction(item.category, item.action)}
                      </TableCell>
                      <TableCell className="max-w-52 truncate text-muted-foreground">
                        {formatResourceLabel(item.resourceType, item.resourceId)}
                      </TableCell>
                      <TableCell>
                        <StatusBadge label={sevMeta.label} tone={sevMeta.tone} />
                      </TableCell>
                      <TableCell>
                        <StatusBadge label={outMeta.label} tone={outMeta.tone} />
                      </TableCell>
                      <TableCell className="text-right">
                        <Button
                          type="button"
                          variant="ghost"
                          size="xs"
                          aria-label={`查看审计事件 ${formatAuditAction(item.category, item.action)} 详情`}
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
        onOffsetChange={(next) => setFilters({ offset: String(next) })}
      />

      <Sheet
        open={Boolean(selected)}
        onOpenChange={(open) => {
          if (!open) setSelected(null)
        }}
      >
        <SheetContent className="flex flex-col sm:max-w-md">
          {selected ? (
            <>
              <SheetHeader>
                <SheetTitle>{formatAuditAction(selected.category, selected.action)}</SheetTitle>
              </SheetHeader>

              <div className="flex-1 space-y-5 overflow-y-auto px-6 py-4">
                <dl className="space-y-3 text-sm">
                  <DetailRow label="发生时间" value={formatDateTime(selected.occurredAt)} tabular />
                  <DetailRow label="操作主体" value={formatActorType(selected.actorType)} />
                  <DetailRow label="安全分类" value={formatCategory(selected.category)} />
                  <DetailRow
                    label="影响对象"
                    value={formatResourceLabel(selected.resourceType, selected.resourceId)}
                  />
                  <div className="flex items-center justify-between gap-4">
                    <dt className="text-muted-foreground">安全级别</dt>
                    <dd>
                      <StatusBadge
                        label={formatSeverity(selected.severity).label}
                        tone={formatSeverity(selected.severity).tone}
                      />
                    </dd>
                  </div>
                  <div className="flex items-center justify-between gap-4">
                    <dt className="text-muted-foreground">执行结果</dt>
                    <dd>
                      <StatusBadge
                        label={formatOutcome(selected.outcome).label}
                        tone={formatOutcome(selected.outcome).tone}
                      />
                    </dd>
                  </div>
                  {extractReason(selected) ? (
                    <div className="space-y-1 pt-1">
                      <dt className="text-muted-foreground">原因与备注</dt>
                      <dd className="rounded-[12px] bg-(--fill-2) px-3 py-2 text-sm text-foreground">
                        {extractReason(selected)}
                      </dd>
                    </div>
                  ) : null}
                </dl>

                <Separator />

                <DiagnosticSection
                  fields={[
                    { label: '事件编号', value: selected.id },
                    { label: '操作人编号', value: selected.actorId },
                    { label: '关联用户编号', value: selected.userId },
                    { label: '原始动作标识', value: `${selected.category}.${selected.action}` },
                    { label: '原始对象标识', value: selected.resourceId },
                  ]}
                  rawJson={selected.metadata}
                />
              </div>
            </>
          ) : null}
        </SheetContent>
      </Sheet>
    </div>
  )
}

function DetailRow({
  label,
  value,
  tabular = false,
}: {
  label: string
  value: string
  tabular?: boolean
}) {
  return (
    <div className="flex items-center justify-between gap-4">
      <dt className="text-muted-foreground">{label}</dt>
      <dd className={`text-right font-medium text-foreground ${tabular ? 'tabular-nums' : ''}`}>
        {value}
      </dd>
    </div>
  )
}
