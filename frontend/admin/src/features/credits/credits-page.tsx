import { useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Loader2, Lock, PlusCircle, Receipt, RefreshCw, Unlock, Wallet } from 'lucide-react'
import { toast } from 'sonner'
import { ConfirmDialog } from '@/components/common/confirm-dialog'
import { DiagnosticSection } from '@/components/common/diagnostic-section'
import { EmptyState } from '@/components/common/empty-state'
import { FilterBar } from '@/components/common/filter-bar'
import { FormField } from '@/components/common/form-field'
import { PageHeader } from '@/components/common/page-header'
import { PaginationBar } from '@/components/common/pagination-bar'
import { QueryErrorCard } from '@/components/common/query-error-card'
import { ReadonlyNotice } from '@/components/common/readonly-notice'
import { SegmentedControl } from '@/components/common/segmented-control'
import { StatusBadge } from '@/components/common/status-badge'
import { Button } from '@/components/ui/button'
import { Card, CardContent } from '@/components/ui/card'
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import { Input } from '@/components/ui/input'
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
import { CreditAdjustDialog } from '@/features/credits/credit-adjust-dialog'
import { useUrlFilters } from '@/hooks/use-url-filters'
import { adminApi } from '@/lib/api/admin'
import { getErrorMessage } from '@/lib/api/error-map'
import { queryKeys } from '@/lib/api/query-keys'
import {
  formatCreditLedgerKind,
  formatCreditSource,
  formatCreditStatus,
  formatDateTime,
  formatSignedUsdMicros,
  formatUsdMicros,
} from '@/lib/formatters/labels'
import type { AdminCreditAccountSummary } from '@/lib/types/admin'
import { useAuth } from '@/stores/auth-context'

const PAGE_SIZE = 50
const FILTER_DEFAULTS = { q: '', status: 'all', offset: '0' }

export function CreditsPage() {
  const queryClient = useQueryClient()
  const { canWrite, isReadOnly } = useAuth()
  const { values, setFilters, resetFilters } = useUrlFilters(FILTER_DEFAULTS)

  const [searchDraft, setSearchDraft] = useState(values.q)
  const [ledgerAccount, setLedgerAccount] = useState<AdminCreditAccountSummary | null>(null)
  const [adjustTarget, setAdjustTarget] = useState<AdminCreditAccountSummary | null>(null)
  const [freezeTarget, setFreezeTarget] = useState<AdminCreditAccountSummary | null>(null)
  const [freezeReason, setFreezeReason] = useState('')
  const [unfreezeTarget, setUnfreezeTarget] = useState<AdminCreditAccountSummary | null>(null)

  const offset = Math.max(0, Number.parseInt(values.offset, 10) || 0)

  const accountsQuery = useQuery({
    queryKey: queryKeys.credits.accounts({ q: values.q, status: values.status, offset }),
    queryFn: () =>
      adminApi.listCreditAccounts({
        q: values.q || undefined,
        status: values.status === 'all' ? undefined : values.status,
        limit: PAGE_SIZE,
        offset,
      }),
    staleTime: 15_000,
  })

  const ledgerQuery = useQuery({
    queryKey: queryKeys.credits.ledger(ledgerAccount?.userId ?? ''),
    queryFn: () => adminApi.listUserCreditLedger(ledgerAccount!.userId, { limit: 100 }),
    enabled: Boolean(ledgerAccount),
  })

  const statusMutation = useMutation({
    mutationFn: (vars: { userId: string; status: 'active' | 'frozen'; frozenReason?: string }) =>
      adminApi.updateCreditAccountStatus(vars.userId, {
        status: vars.status,
        frozenReason: vars.frozenReason,
      }),
    onSuccess: (updated) => {
      void queryClient.invalidateQueries({ queryKey: queryKeys.credits.all })
      void queryClient.invalidateQueries({ queryKey: queryKeys.users.all })
      void queryClient.invalidateQueries({ queryKey: queryKeys.overview.all })
      if (ledgerAccount && ledgerAccount.userId === updated.userId) {
        setLedgerAccount(updated)
      }
      toast.success(updated.status === 'frozen' ? '已冻结该用户额度账户' : '已解冻该用户额度账户')
      setFreezeTarget(null)
      setFreezeReason('')
      setUnfreezeTarget(null)
    },
    onError: (err) => toast.error(getErrorMessage(err)),
  })

  const accounts = accountsQuery.data?.items ?? []
  const ledgers = ledgerQuery.data?.items ?? []

  return (
    <div className="mx-auto max-w-7xl space-y-5">
      <PageHeader
        title="额度与账务"
        actions={
          <>
            <SegmentedControl
              ariaLabel="按账户状态筛选"
              value={values.status}
              onValueChange={(next) => setFilters({ status: next, offset: '0' })}
              options={[
                { value: 'all', label: '全部账户' },
                { value: 'active', label: '正常' },
                { value: 'frozen', label: '已冻结' },
              ]}
            />
            <Button
              type="button"
              variant="outline"
              size="sm"
              disabled={accountsQuery.isFetching}
              onClick={() => void accountsQuery.refetch()}
            >
              <RefreshCw
                className={`size-3.5 ${accountsQuery.isFetching ? 'animate-spin' : ''}`}
                strokeWidth={1.75}
              />
              刷新
            </Button>
          </>
        }
      />

      {isReadOnly ? <ReadonlyNotice /> : null}

      <FilterBar
        searchValue={searchDraft}
        onSearchChange={setSearchDraft}
        onSearchSubmit={() => setFilters({ q: searchDraft.trim(), offset: '0' })}
        searchPlaceholder="搜索用户昵称、用户名或邮箱"
        searchAriaLabel="搜索额度账户"
        hasActiveFilters={Boolean(values.q || values.status !== 'all')}
        onReset={() => {
          setSearchDraft('')
          resetFilters()
        }}
      />

      {accountsQuery.isError ? (
        <QueryErrorCard error={accountsQuery.error} onRetry={() => void accountsQuery.refetch()} />
      ) : null}

      <Card>
        <CardContent className="p-0">
          {accountsQuery.isLoading ? (
            <div className="space-y-2.5 p-5">
              <Skeleton className="h-11 w-full rounded-[10px]" />
              <Skeleton className="h-11 w-full rounded-[10px]" />
              <Skeleton className="h-11 w-full rounded-[10px]" />
            </div>
          ) : accounts.length === 0 ? (
            <EmptyState icon={<Wallet className="size-5" />} title="暂无匹配的额度账户" />
          ) : (
            <Table caption="用户额度账户列表">
              <TableHeader>
                <TableRow>
                  <TableHead>用户</TableHead>
                  <TableHead className="text-right">可用余额</TableHead>
                  <TableHead className="text-right">预扣中</TableHead>
                  <TableHead className="text-right">账面余额</TableHead>
                  <TableHead>账户状态</TableHead>
                  <TableHead>最近变动</TableHead>
                  <TableHead className="text-right">操作</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {accounts.map((acc) => {
                  const statusMeta = formatCreditStatus(acc.status)
                  const isFrozen = acc.status === 'frozen'
                  const label = acc.displayName || acc.username || acc.email
                  return (
                    <TableRow
                      key={acc.userId}
                      selected={ledgerAccount?.userId === acc.userId}
                      className="cursor-pointer"
                      onClick={() => setLedgerAccount(acc)}
                    >
                      <TableCell>
                        <div className="flex flex-col">
                          <span className="font-medium text-foreground">{label}</span>
                          <span className="text-xs text-muted-foreground">
                            {acc.email || `@${acc.username}`}
                          </span>
                        </div>
                      </TableCell>
                      <TableCell className="text-right font-semibold tabular-nums text-foreground">
                        {formatUsdMicros(acc.availableUsdMicros)}
                      </TableCell>
                      <TableCell className="text-right tabular-nums text-muted-foreground">
                        {formatUsdMicros(acc.reservedUsdMicros)}
                      </TableCell>
                      <TableCell className="text-right tabular-nums text-muted-foreground">
                        {formatUsdMicros(acc.balanceUsdMicros)}
                      </TableCell>
                      <TableCell>
                        <div className="flex flex-col gap-0.5">
                          <StatusBadge label={statusMeta.label} tone={statusMeta.tone} />
                          {isFrozen && acc.frozenReason ? (
                            <span className="max-w-36 truncate text-[11px] text-muted-foreground">
                              {acc.frozenReason}
                            </span>
                          ) : null}
                        </div>
                      </TableCell>
                      <TableCell className="text-xs tabular-nums text-muted-foreground">
                        {formatDateTime(acc.updatedAt)}
                      </TableCell>
                      <TableCell className="text-right">
                        <div className="flex items-center justify-end gap-1">
                          <Button
                            type="button"
                            variant="ghost"
                            size="xs"
                            aria-label={`查看 ${label} 账务流水`}
                            onClick={(e) => {
                              e.stopPropagation()
                              setLedgerAccount(acc)
                            }}
                          >
                            <Receipt className="size-3.5" strokeWidth={1.75} />
                            流水
                          </Button>
                          {canWrite ? (
                            <>
                              <Button
                                type="button"
                                variant="ghost"
                                size="xs"
                                aria-label={`调整 ${label} 额度`}
                                onClick={(e) => {
                                  e.stopPropagation()
                                  setAdjustTarget(acc)
                                }}
                              >
                                <PlusCircle className="size-3.5" strokeWidth={1.75} />
                                调账
                              </Button>
                              <Button
                                type="button"
                                variant="ghost"
                                size="xs"
                                className={
                                  isFrozen
                                    ? 'text-(--status-success-fg)'
                                    : 'text-(--status-danger-fg)'
                                }
                                onClick={(e) => {
                                  e.stopPropagation()
                                  if (isFrozen) {
                                    setUnfreezeTarget(acc)
                                  } else {
                                    setFreezeTarget(acc)
                                    setFreezeReason('')
                                  }
                                }}
                              >
                                {isFrozen ? (
                                  <>
                                    <Unlock className="size-3.5" strokeWidth={1.75} />
                                    解冻
                                  </>
                                ) : (
                                  <>
                                    <Lock className="size-3.5" strokeWidth={1.75} />
                                    冻结
                                  </>
                                )}
                              </Button>
                            </>
                          ) : null}
                        </div>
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
        itemCount={accounts.length}
        isFetching={accountsQuery.isFetching}
        onOffsetChange={(next) => setFilters({ offset: String(next) })}
      />

      {/* Ledger Inspector Sheet */}
      <Sheet
        open={Boolean(ledgerAccount)}
        onOpenChange={(open) => {
          if (!open) setLedgerAccount(null)
        }}
      >
        <SheetContent className="flex flex-col sm:max-w-lg">
          {ledgerAccount ? (
            <>
              <SheetHeader>
                <SheetTitle>
                  {ledgerAccount.displayName || ledgerAccount.username} · 额度流水
                </SheetTitle>
                <SheetDescription className="tabular-nums">
                  可用 {formatUsdMicros(ledgerAccount.availableUsdMicros)} · 预扣{' '}
                  {formatUsdMicros(ledgerAccount.reservedUsdMicros)}
                </SheetDescription>
              </SheetHeader>

              <div className="flex-1 space-y-4 overflow-y-auto px-5 py-4">
                {ledgerQuery.isLoading ? (
                  <div className="space-y-2.5">
                    <Skeleton className="h-14 w-full rounded-[12px]" />
                    <Skeleton className="h-14 w-full rounded-[12px]" />
                  </div>
                ) : ledgers.length === 0 ? (
                  <EmptyState icon={<Receipt className="size-5" />} title="暂无额度流水记录" />
                ) : (
                  <ul className="divide-y divide-border/60 overflow-hidden rounded-[14px] border border-border/70">
                    {ledgers.map((item) => {
                      const kindMeta = formatCreditLedgerKind(item.kind)
                      return (
                        <li key={item.id} className="bg-card px-3.5 py-3 text-xs">
                          <div className="flex items-center justify-between gap-2">
                            <div className="flex items-center gap-2">
                              <StatusBadge label={kindMeta.label} tone={kindMeta.tone} />
                              <span className="text-muted-foreground">
                                {formatCreditSource(item.sourceType)}
                              </span>
                            </div>
                            <span
                              className={`font-mono text-[13px] font-semibold tabular-nums ${
                                item.deltaUsdMicros >= 0
                                  ? 'text-(--status-success-fg)'
                                  : 'text-foreground'
                              }`}
                            >
                              {formatSignedUsdMicros(item.deltaUsdMicros)}
                            </span>
                          </div>
                          {item.reason ? (
                            <p className="mt-1.5 text-foreground">{item.reason}</p>
                          ) : null}
                          <div className="mt-1.5 flex items-center justify-between text-[11px] tabular-nums text-muted-foreground">
                            <span>{formatDateTime(item.createdAt)}</span>
                            <span>余额 {formatUsdMicros(item.balanceAfterUsdMicros)}</span>
                          </div>
                        </li>
                      )
                    })}
                  </ul>
                )}

                <DiagnosticSection
                  fields={[
                    { label: '用户编号', value: ledgerAccount.userId },
                    { label: '冻结原因', value: ledgerAccount.frozenReason },
                    { label: '冻结时间', value: formatDateTime(ledgerAccount.frozenAt) },
                  ]}
                />
              </div>
            </>
          ) : null}
        </SheetContent>
      </Sheet>

      <CreditAdjustDialog account={adjustTarget} onClose={() => setAdjustTarget(null)} />

      <Dialog
        open={Boolean(freezeTarget)}
        onOpenChange={(open) => {
          if (!open) setFreezeTarget(null)
        }}
      >
        <DialogContent>
          <DialogHeader>
            <DialogTitle>冻结额度账户</DialogTitle>
            <DialogDescription>
              冻结后「{freezeTarget?.displayName || freezeTarget?.username}」将无法发起任何产生费用的模型调用。
            </DialogDescription>
          </DialogHeader>
          <form
            onSubmit={(e) => {
              e.preventDefault()
              if (!freezeTarget) return
              statusMutation.mutate({
                userId: freezeTarget.userId,
                status: 'frozen',
                frozenReason: freezeReason.trim() || '管理员手动冻结',
              })
            }}
            className="space-y-4"
          >
            <FormField htmlFor="freeze-reason" label="冻结原因">
              <Input
                id="freeze-reason"
                value={freezeReason}
                onChange={(e) => setFreezeReason(e.target.value)}
                placeholder="例如：风控异常核查"
              />
            </FormField>
            <DialogFooter>
              <Button type="button" variant="outline" onClick={() => setFreezeTarget(null)}>
                取消
              </Button>
              <Button type="submit" variant="destructive" disabled={statusMutation.isPending}>
                {statusMutation.isPending ? <Loader2 className="size-4 animate-spin" /> : null}
                确认冻结
              </Button>
            </DialogFooter>
          </form>
        </DialogContent>
      </Dialog>

      <ConfirmDialog
        open={Boolean(unfreezeTarget)}
        onOpenChange={(open) => {
          if (!open) setUnfreezeTarget(null)
        }}
        title={`解冻「${unfreezeTarget?.displayName || unfreezeTarget?.username}」额度账户`}
        description="解冻后该用户将立即恢复正常模型调用与扣费能力。"
        confirmLabel="确认解冻"
        destructive={false}
        loading={statusMutation.isPending}
        onConfirm={() => {
          if (!unfreezeTarget) return
          statusMutation.mutate({ userId: unfreezeTarget.userId, status: 'active' })
        }}
      />
    </div>
  )
}
