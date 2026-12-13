import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { ChevronLeft, ChevronRight, FileSearch, RefreshCw, Search } from 'lucide-react'
import { DiagnosticSection } from '@/components/common/diagnostic-section'
import { EmptyState } from '@/components/common/empty-state'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Card, CardContent } from '@/components/ui/card'
import { Input } from '@/components/ui/input'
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
  toneBadgeClass,
} from '@/lib/formatters/labels'
import type { AuditEventView } from '@/lib/types/admin'

type TimeFilter = 'all' | '24h' | '7d' | '30d'

const TIME_FILTER_OPTIONS: Array<{ value: TimeFilter; label: string }> = [
  { value: 'all', label: '全部时间' },
  { value: '24h', label: '近 24 小时' },
  { value: '7d', label: '近 7 天' },
  { value: '30d', label: '近 30 天' },
]

const PAGE_SIZE = 50

function computeFromIso(filter: TimeFilter): string | undefined {
  if (filter === 'all') {
    return undefined
  }
  const hours = filter === '24h' ? 24 : filter === '7d' ? 24 * 7 : 24 * 30
  return new Date(Date.now() - hours * 3600 * 1000).toISOString()
}

export function AuditLogsPage() {
  const [category, setCategory] = useState('all')
  const [severity, setSeverity] = useState('all')
  const [outcome, setOutcome] = useState('all')
  const [timeFilter, setTimeFilter] = useState<TimeFilter>('7d')
  const [keywordInput, setKeywordInput] = useState('')
  const [keyword, setKeyword] = useState('')
  const [page, setPage] = useState(0)
  const [selected, setSelected] = useState<AuditEventView | null>(null)

  const { data, isLoading, isFetching, refetch } = useQuery({
    queryKey: ['admin', 'audit-logs', category, severity, outcome, timeFilter, keyword, page],
    queryFn: () =>
      adminApi.searchAuditLogs({
        category: category === 'all' ? undefined : category,
        severity: severity === 'all' ? undefined : severity,
        outcome: outcome === 'all' ? undefined : outcome,
        q: keyword || undefined,
        from: computeFromIso(timeFilter),
        limit: PAGE_SIZE,
        offset: page * PAGE_SIZE,
      }),
  })

  const items = data?.items ?? []
  const hasMore = items.length === PAGE_SIZE

  const applyKeyword = () => {
    setPage(0)
    setKeyword(keywordInput.trim())
  }

  const extractReason = (item: AuditEventView): string => {
    const meta = item.metadata
    if (!meta || typeof meta !== 'object') {
      return ''
    }
    if (typeof meta.reason === 'string' && meta.reason.trim()) {
      return meta.reason.trim()
    }
    if (typeof meta.note === 'string' && meta.note.trim()) {
      return meta.note.trim()
    }
    return ''
  }

  return (
    <div className="mx-auto max-w-7xl space-y-5">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <h2 className="text-lg font-semibold tracking-tight">安全审计</h2>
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

      <div className="flex flex-wrap items-center gap-2.5">
        <div className="relative min-w-56 flex-1 sm:max-w-xs">
          <Search className="pointer-events-none absolute top-1/2 left-3 size-4 -translate-y-1/2 text-muted-foreground" />
          <Input
            placeholder="搜索操作内容或原因关键词"
            value={keywordInput}
            onChange={(e) => setKeywordInput(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === 'Enter') {
                applyKeyword()
              }
            }}
            className="pl-9"
          />
        </div>

        <Select
          value={category}
          onValueChange={(v) => {
            if (v) {
              setCategory(v)
              setPage(0)
            }
          }}
        >
          <SelectTrigger className="w-32">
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
          value={severity}
          onValueChange={(v) => {
            if (v) {
              setSeverity(v)
              setPage(0)
            }
          }}
        >
          <SelectTrigger className="w-28">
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
          value={outcome}
          onValueChange={(v) => {
            if (v) {
              setOutcome(v)
              setPage(0)
            }
          }}
        >
          <SelectTrigger className="w-28">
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

        <Select
          value={timeFilter}
          onValueChange={(v) => {
            if (v) {
              setTimeFilter(v as TimeFilter)
              setPage(0)
            }
          }}
        >
          <SelectTrigger className="w-32">
            <SelectValue />
          </SelectTrigger>
          <SelectContent>
            {TIME_FILTER_OPTIONS.map((opt) => (
              <SelectItem key={opt.value} value={opt.value}>
                {opt.label}
              </SelectItem>
            ))}
          </SelectContent>
        </Select>

        <Button type="button" variant="secondary" size="sm" onClick={applyKeyword}>
          查询
        </Button>
      </div>

      <Card>
        <CardContent className="p-0">
          {isLoading ? (
            <div className="space-y-3 p-6">
              <Skeleton className="h-10 w-full rounded-xl" />
              <Skeleton className="h-10 w-full rounded-xl" />
              <Skeleton className="h-10 w-full rounded-xl" />
            </div>
          ) : items.length === 0 ? (
            <div className="p-6">
              <EmptyState icon={<FileSearch className="size-5" />} title="暂无匹配的审计记录" />
            </div>
          ) : (
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead className="w-44">时间</TableHead>
                  <TableHead className="w-24">主体</TableHead>
                  <TableHead className="w-28">分类</TableHead>
                  <TableHead>操作内容</TableHead>
                  <TableHead>影响对象</TableHead>
                  <TableHead className="w-20">级别</TableHead>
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
                      className="cursor-pointer"
                      onClick={() => setSelected(item)}
                    >
                      <TableCell className="text-xs tabular-nums text-muted-foreground">
                        {formatDateTime(item.occurredAt)}
                      </TableCell>
                      <TableCell className="text-sm">{formatActorType(item.actorType)}</TableCell>
                      <TableCell className="text-sm text-muted-foreground">
                        {formatCategory(item.category)}
                      </TableCell>
                      <TableCell className="font-medium">
                        {formatAuditAction(item.category, item.action)}
                      </TableCell>
                      <TableCell className="max-w-52 truncate text-sm text-muted-foreground">
                        {formatResourceLabel(item.resourceType, item.resourceId)}
                      </TableCell>
                      <TableCell>
                        <Badge variant="outline" className={toneBadgeClass(sevMeta.tone)}>
                          {sevMeta.label}
                        </Badge>
                      </TableCell>
                      <TableCell>
                        <Badge variant="outline" className={toneBadgeClass(outMeta.tone)}>
                          {outMeta.label}
                        </Badge>
                      </TableCell>
                      <TableCell className="text-right">
                        <Button
                          type="button"
                          variant="ghost"
                          size="xs"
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

      {items.length > 0 || page > 0 ? (
        <div className="flex items-center justify-end gap-2">
          <span className="text-xs tabular-nums text-muted-foreground">第 {page + 1} 页</span>
          <Button
            type="button"
            variant="outline"
            size="sm"
            disabled={page === 0 || isFetching}
            onClick={() => setPage((p) => Math.max(0, p - 1))}
          >
            <ChevronLeft className="size-4" />
            上一页
          </Button>
          <Button
            type="button"
            variant="outline"
            size="sm"
            disabled={!hasMore || isFetching}
            onClick={() => setPage((p) => p + 1)}
          >
            下一页
            <ChevronRight className="size-4" />
          </Button>
        </div>
      ) : null}

      <Sheet
        open={Boolean(selected)}
        onOpenChange={(open) => {
          if (!open) setSelected(null)
        }}
      >
        <SheetContent className="w-full overflow-y-auto sm:max-w-md">
          {selected ? (
            <>
              <SheetHeader>
                <SheetTitle>{formatAuditAction(selected.category, selected.action)}</SheetTitle>
              </SheetHeader>

              <div className="mt-4 space-y-5 px-4 pb-6">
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
                      <Badge
                        variant="outline"
                        className={toneBadgeClass(formatSeverity(selected.severity).tone)}
                      >
                        {formatSeverity(selected.severity).label}
                      </Badge>
                    </dd>
                  </div>
                  <div className="flex items-center justify-between gap-4">
                    <dt className="text-muted-foreground">执行结果</dt>
                    <dd>
                      <Badge
                        variant="outline"
                        className={toneBadgeClass(formatOutcome(selected.outcome).tone)}
                      >
                        {formatOutcome(selected.outcome).label}
                      </Badge>
                    </dd>
                  </div>
                  {extractReason(selected) ? (
                    <div className="space-y-1 pt-1">
                      <dt className="text-muted-foreground">原因与备注</dt>
                      <dd className="rounded-xl bg-muted/40 px-3 py-2 text-sm text-foreground">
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
