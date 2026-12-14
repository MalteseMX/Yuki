import { useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { AlertCircle, RefreshCw, Search, Webhook } from 'lucide-react'
import { toast } from 'sonner'
import { ConfirmDialog } from '@/components/common/confirm-dialog'
import { EmptyState } from '@/components/common/empty-state'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Card, CardContent } from '@/components/ui/card'
import { Input } from '@/components/ui/input'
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
import { adminApi } from '@/lib/api/admin'
import { getErrorMessage } from '@/lib/api/error-map'
import {
  formatCompactNumber,
  formatDateTime,
  formatWebhookLastStatus,
  toneBadgeClass,
} from '@/lib/formatters/labels'
import type { AdminWebhookSummary } from '@/lib/types/admin'

const PAGE_SIZE = 50

export function WebhooksPage() {
  const queryClient = useQueryClient()
  const [searchInput, setSearchInput] = useState('')
  const [queryText, setQueryText] = useState('')
  const [offset, setOffset] = useState(0)
  const [toggleTarget, setToggleTarget] = useState<{
    webhook: AdminWebhookSummary
    nextDisabled: boolean
  } | null>(null)

  const { data, isLoading, isFetching, isError, error, refetch } = useQuery({
    queryKey: ['admin', 'webhooks', queryText, offset],
    queryFn: () =>
      adminApi.listWebhooks({
        q: queryText || undefined,
        limit: PAGE_SIZE,
        offset,
      }),
    staleTime: 15_000,
  })

  const webhooks = data?.items ?? []

  const toggleMutation = useMutation({
    mutationFn: (vars: { id: string; disabledByAdmin: boolean }) =>
      adminApi.updateWebhookAdminDisabled(vars.id, vars.disabledByAdmin),
    onSuccess: (updated) => {
      void queryClient.invalidateQueries({ queryKey: ['admin', 'webhooks'] })
      toast.success(
        updated.disabledByAdmin
          ? `已强制禁用触发器「${updated.name}」`
          : `已解除触发器「${updated.name}」的管理员禁用`,
      )
      setToggleTarget(null)
    },
    onError: (err) => {
      toast.error(getErrorMessage(err))
    },
  })

  const handleSearch = (e: React.FormEvent) => {
    e.preventDefault()
    setOffset(0)
    setQueryText(searchInput.trim())
  }

  return (
    <div className="mx-auto max-w-7xl space-y-5">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex items-center gap-2.5">
          <h2 className="text-lg font-semibold tracking-tight">入站触发器</h2>
          {!isLoading ? (
            <Badge variant="secondary" className="tabular-nums">
              本页 {webhooks.length} 个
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
        <CardContent className="pt-4">
          <form onSubmit={handleSearch} className="flex flex-wrap items-center gap-3">
            <div className="relative min-w-60 flex-1">
              <Search className="pointer-events-none absolute top-1/2 left-3 size-4 -translate-y-1/2 text-muted-foreground" />
              <Input
                value={searchInput}
                onChange={(e) => setSearchInput(e.target.value)}
                placeholder="搜索触发器名称、助手名称或所属用户"
                className="pl-9"
              />
            </div>
            <Button type="submit" size="sm">
              查询
            </Button>
            {queryText ? (
              <Button
                type="button"
                variant="ghost"
                size="sm"
                onClick={() => {
                  setSearchInput('')
                  setQueryText('')
                  setOffset(0)
                }}
              >
                重置
              </Button>
            ) : null}
          </form>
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
          ) : webhooks.length === 0 ? (
            <EmptyState icon={<Webhook className="size-5" />} title="暂无入站触发器记录" />
          ) : (
            <Table>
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
                          <span className="text-xs text-muted-foreground tabular-nums">
                            {formatDateTime(wh.lastTriggeredAt)}
                          </span>
                          <div className="flex items-center gap-1.5">
                            <Badge variant="outline" className={toneBadgeClass(lastMeta.tone)}>
                              {lastMeta.label}
                            </Badge>
                            {wh.lastError ? (
                              <span className="max-w-36 truncate text-[11px] text-destructive">
                                {wh.lastError}
                              </span>
                            ) : null}
                          </div>
                        </div>
                      </TableCell>
                      <TableCell>
                        {wh.disabledByAdmin ? (
                          <Badge variant="outline" className={toneBadgeClass('destructive')}>
                            管理员已禁用
                          </Badge>
                        ) : wh.enabled ? (
                          <Badge variant="outline" className={toneBadgeClass('success')}>
                            正常生效
                          </Badge>
                        ) : (
                          <Badge variant="outline" className={toneBadgeClass('outline')}>
                            用户已暂停
                          </Badge>
                        )}
                      </TableCell>
                      <TableCell className="text-right">
                        <Switch
                          checked={!wh.disabledByAdmin}
                          disabled={toggleMutation.isPending}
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

      {offset > 0 || webhooks.length === PAGE_SIZE ? (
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
            disabled={webhooks.length < PAGE_SIZE}
            onClick={() => setOffset((prev) => prev + PAGE_SIZE)}
          >
            下一页
          </Button>
        </div>
      ) : null}

      <ConfirmDialog
        open={Boolean(toggleTarget)}
        onOpenChange={(open) => {
          if (!open) setToggleTarget(null)
        }}
        title={`强制禁用触发器「${toggleTarget?.webhook.name}」`}
        description="强制禁用后，所有外部发往该触发器的回调请求将被立即拒绝，用户侧无法自行恢复，直到管理员解除禁用。"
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
