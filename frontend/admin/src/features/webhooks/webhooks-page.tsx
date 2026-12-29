import { useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { RefreshCw, Webhook } from 'lucide-react'
import { toast } from 'sonner'
import { ConfirmDialog } from '@/components/common/confirm-dialog'
import { EmptyState } from '@/components/common/empty-state'
import { FilterBar } from '@/components/common/filter-bar'
import { PageHeader } from '@/components/common/page-header'
import { PaginationBar } from '@/components/common/pagination-bar'
import { QueryErrorCard } from '@/components/common/query-error-card'
import { ReadonlyNotice } from '@/components/common/readonly-notice'
import { StatusBadge } from '@/components/common/status-badge'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Card, CardContent } from '@/components/ui/card'
import { Skeleton } from '@/components/ui/skeleton'
import { Switch } from '@/components/ui/switch'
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
import { getErrorMessage } from '@/lib/api/error-map'
import { queryKeys } from '@/lib/api/query-keys'
import {
  formatCompactNumber,
  formatDateTime,
  formatWebhookLastStatus,
} from '@/lib/formatters/labels'
import type { AdminWebhookSummary } from '@/lib/types/admin'
import { useAuth } from '@/stores/auth-context'

const PAGE_SIZE = 50
const FILTER_DEFAULTS = { q: '', offset: '0' }

export function WebhooksPage() {
  const queryClient = useQueryClient()
  const { canWrite, isReadOnly } = useAuth()
  const { values, setFilters, resetFilters } = useUrlFilters(FILTER_DEFAULTS)

  const [searchDraft, setSearchDraft] = useState(values.q)
  const [toggleTarget, setToggleTarget] = useState<{
    webhook: AdminWebhookSummary
    nextDisabled: boolean
  } | null>(null)

  const offset = Math.max(0, Number.parseInt(values.offset, 10) || 0)

  const query = useQuery({
    queryKey: queryKeys.webhooks.list({ q: values.q, offset }),
    queryFn: () =>
      adminApi.listWebhooks({
        q: values.q || undefined,
        limit: PAGE_SIZE,
        offset,
      }),
    staleTime: 15_000,
  })

  const toggleMutation = useMutation({
    mutationFn: (vars: { id: string; disabledByAdmin: boolean }) =>
      adminApi.updateWebhookAdminDisabled(vars.id, vars.disabledByAdmin),
    onSuccess: (updated) => {
      void queryClient.invalidateQueries({ queryKey: queryKeys.webhooks.all })
      toast.success(
        updated.disabledByAdmin
          ? `已强制禁用触发器「${updated.name}」`
          : `已解除触发器「${updated.name}」的管理员禁用`,
      )
      setToggleTarget(null)
    },
    onError: (err) => toast.error(getErrorMessage(err)),
  })

  const webhooks = query.data?.items ?? []

  return (
    <div className="mx-auto max-w-7xl space-y-5">
      <PageHeader
        title="入站触发器"
        badge={
          !query.isLoading ? (
            <Badge variant="secondary" className="tabular-nums">
              本页 {webhooks.length} 个
            </Badge>
          ) : null
        }
        actions={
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
        }
      />

      {isReadOnly ? <ReadonlyNotice /> : null}

      <FilterBar
        searchValue={searchDraft}
        onSearchChange={setSearchDraft}
        onSearchSubmit={() => setFilters({ q: searchDraft.trim(), offset: '0' })}
        searchPlaceholder="搜索触发器名称、助手名称或所属用户"
        searchAriaLabel="搜索入站触发器"
        hasActiveFilters={Boolean(values.q)}
        onReset={() => {
          setSearchDraft('')
          resetFilters()
        }}
      />

      {query.isError ? <QueryErrorCard error={query.error} onRetry={() => void query.refetch()} /> : null}

      <Card>
        <CardContent className="p-0">
          {query.isLoading ? (
            <div className="space-y-2.5 p-5">
              <Skeleton className="h-11 w-full rounded-[10px]" />
              <Skeleton className="h-11 w-full rounded-[10px]" />
            </div>
          ) : webhooks.length === 0 ? (
            <EmptyState icon={<Webhook className="size-5" />} title="暂无入站触发器记录" />
          ) : (
            <Table caption="入站触发器列表">
              <TableHeader>
                <TableRow>
                  <TableHead>触发器</TableHead>
                  <TableHead>所属助手与用户</TableHead>
                  <TableHead>凭证前缀</TableHead>
                  <TableHead className="text-right">累计触发</TableHead>
                  <TableHead>最近触发</TableHead>
                  <TableHead>当前状态</TableHead>
                  <TableHead className="text-right">允许触发</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {webhooks.map((wh) => {
                  const lastMeta = formatWebhookLastStatus(wh.lastStatus)
                  return (
                    <TableRow key={wh.id}>
                      <TableCell>
                        <div className="flex flex-col">
                          <span className="font-medium text-foreground">{wh.name}</span>
                          {wh.description ? (
                            <span className="max-w-60 truncate text-xs text-muted-foreground">
                              {wh.description}
                            </span>
                          ) : null}
                        </div>
                      </TableCell>
                      <TableCell>
                        <div className="flex flex-col">
                          <span className="font-medium text-foreground">
                            {wh.assistantName || '未命名助手'}
                          </span>
                          <span className="text-xs text-muted-foreground">
                            {wh.userDisplayName || wh.userEmail || '未知用户'}
                          </span>
                        </div>
                      </TableCell>
                      <TableCell className="font-mono text-xs text-muted-foreground">
                        {wh.tokenPrefix ? `${wh.tokenPrefix}…` : '—'}
                      </TableCell>
                      <TableCell className="text-right font-medium tabular-nums">
                        {formatCompactNumber(wh.triggerCount)} 次
                      </TableCell>
                      <TableCell>
                        <div className="flex flex-col gap-0.5">
                          <span className="text-xs tabular-nums text-muted-foreground">
                            {formatDateTime(wh.lastTriggeredAt)}
                          </span>
                          <div className="flex items-center gap-1.5">
                            <StatusBadge label={lastMeta.label} tone={lastMeta.tone} />
                            {wh.lastError ? (
                              <span className="max-w-36 truncate text-[11px] text-(--status-danger-fg)">
                                {wh.lastError}
                              </span>
                            ) : null}
                          </div>
                        </div>
                      </TableCell>
                      <TableCell>
                        {wh.disabledByAdmin ? (
                          <StatusBadge label="管理员已禁用" tone="destructive" />
                        ) : wh.enabled ? (
                          <StatusBadge label="正常生效" tone="success" />
                        ) : (
                          <StatusBadge label="用户已暂停" tone="outline" />
                        )}
                      </TableCell>
                      <TableCell className="text-right">
                        <Switch
                          aria-label={`切换触发器 ${wh.name} 允许状态`}
                          checked={!wh.disabledByAdmin}
                          disabled={!canWrite || toggleMutation.isPending}
                          onCheckedChange={(checked) => {
                            const nextDisabled = !checked
                            if (nextDisabled) {
                              setToggleTarget({ webhook: wh, nextDisabled: true })
                            } else {
                              toggleMutation.mutate({ id: wh.id, disabledByAdmin: false })
                            }
                          }}
                        />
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
        itemCount={webhooks.length}
        isFetching={query.isFetching}
        onOffsetChange={(next) => setFilters({ offset: String(next) })}
      />

      <ConfirmDialog
        open={Boolean(toggleTarget)}
        onOpenChange={(open) => {
          if (!open) setToggleTarget(null)
        }}
        title={`强制禁用触发器「${toggleTarget?.webhook.name}」`}
        description="强制禁用后，所有外部发往该触发器的回调请求将被立即拒绝，用户侧无法自行恢复。"
        confirmLabel="确认禁用"
        loading={toggleMutation.isPending}
        onConfirm={() => {
          if (!toggleTarget) return
          toggleMutation.mutate({
            id: toggleTarget.webhook.id,
            disabledByAdmin: toggleTarget.nextDisabled,
          })
        }}
      />
    </div>
  )
}
