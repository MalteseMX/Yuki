import { useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import {
  AlertCircle,
  Loader2,
  Lock,
  PlusCircle,
  Receipt,
  RefreshCw,
  Search,
  Unlock,
  Wallet,
} from 'lucide-react'
import { toast } from 'sonner'
import { ConfirmDialog } from '@/components/common/confirm-dialog'
import { DiagnosticSection } from '@/components/common/diagnostic-section'
import { EmptyState } from '@/components/common/empty-state'
import { Badge } from '@/components/ui/badge'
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
import { Label } from '@/components/ui/label'
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from '@/components/ui/select'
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
import { Tabs, TabsList, TabsTrigger } from '@/components/ui/tabs'
import { adminApi } from '@/lib/api/admin'
import { getErrorMessage } from '@/lib/api/error-map'
import {
  formatCreditLedgerKind,
  formatCreditSource,
  formatCreditStatus,
  formatDateTime,
  formatSignedUsdMicros,
  formatUsdMicros,
  toneBadgeClass,
} from '@/lib/formatters/labels'
import type { AdminCreditAccountSummary } from '@/lib/types/admin'

const PAGE_SIZE = 50

export function CreditsPage() {
  const queryClient = useQueryClient()
  const [searchInput, setSearchInput] = useState('')
  const [queryText, setQueryText] = useState('')
  const [statusFilter, setStatusFilter] = useState('all')
  const [offset, setOffset] = useState(0)

  const [ledgerAccount, setLedgerAccount] = useState<AdminCreditAccountSummary | null>(null)
  const [adjustTarget, setAdjustTarget] = useState<AdminCreditAccountSummary | null>(null)
  const [adjustDirection, setAdjustDirection] = useState<'grant' | 'deduct'>('grant')
  const [adjustUsd, setAdjustUsd] = useState('')
  const [adjustReason, setAdjustReason] = useState('')

  const [freezeTarget, setFreezeTarget] = useState<AdminCreditAccountSummary | null>(null)
  const [freezeReason, setFreezeReason] = useState('')
  const [unfreezeTarget, setUnfreezeTarget] = useState<AdminCreditAccountSummary | null>(null)

  const { data, isLoading, isFetching, isError, error, refetch } = useQuery({
    queryKey: ['admin', 'credits', queryText, statusFilter, offset],
    queryFn: () =>
      adminApi.listCreditAccounts({
        q: queryText || undefined,
        status: statusFilter === 'all' ? undefined : statusFilter,
        limit: PAGE_SIZE,
        offset,
      }),
    staleTime: 15_000,
  })

  const accounts = data?.items ?? []

  const ledgerQuery = useQuery({
    queryKey: ['admin', 'credits', 'ledger', ledgerAccount?.userId],
    queryFn: () => adminApi.listUserCreditLedger(ledgerAccount!.userId, { limit: 100 }),
    enabled: Boolean(ledgerAccount),
  })

  const adjustMutation = useMutation({
    mutationFn: (vars: { userId: string; deltaUsdMicros: number; reason: string }) =>
      adminApi.adjustUserCredits(vars.userId, {
        idempotencyKey: crypto.randomUUID(),
        deltaUsdMicros: vars.deltaUsdMicros,
        reason: vars.reason,
      }),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: ['admin', 'credits'] })
      void queryClient.invalidateQueries({ queryKey: ['admin', 'users'] })
      void queryClient.invalidateQueries({ queryKey: ['admin', 'overview'] })
      toast.success('额度调整已生效')
      setAdjustTarget(null)
      setAdjustUsd('')
      setAdjustReason('')
    },
    onError: (err) => {
      toast.error(getErrorMessage(err))
    },
  })

  const statusMutation = useMutation({
    mutationFn: (vars: { userId: string; status: 'active' | 'frozen'; frozenReason?: string }) =>
      adminApi.updateCreditAccountStatus(vars.userId, {
        status: vars.status,
        frozenReason: vars.frozenReason,
      }),
    onSuccess: (updated) => {
      void queryClient.invalidateQueries({ queryKey: ['admin', 'credits'] })
      void queryClient.invalidateQueries({ queryKey: ['admin', 'users'] })
      void queryClient.invalidateQueries({ queryKey: ['admin', 'overview'] })
      if (ledgerAccount && ledgerAccount.userId === updated.userId) {
        setLedgerAccount(updated)
      }
      toast.success(updated.status === 'frozen' ? '已冻结该用户额度账户' : '已解冻该用户额度账户')
      setFreezeTarget(null)
      setFreezeReason('')
      setUnfreezeTarget(null)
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

  const openAdjust = (account: AdminCreditAccountSummary) => {
    setAdjustTarget(account)
    setAdjustDirection('grant')
    setAdjustUsd('')
    setAdjustReason('')
  }

  const handleSubmitAdjust = (e: React.FormEvent) => {
    e.preventDefault()
    if (!adjustTarget) return
    const parsed = Number.parseFloat(adjustUsd)
    if (!Number.isFinite(parsed) || parsed <= 0) {
      toast.error('请输入大于 0 的美元金额')
      return
    }
    const reason = adjustReason.trim()
    if (!reason) {
      toast.error('请填写本次调账原因')
      return
    }
    const micros = Math.round(parsed * 1_000_000)
    const signedMicros = adjustDirection === 'grant' ? micros : -micros
    adjustMutation.mutate({
      userId: adjustTarget.userId,
      deltaUsdMicros: signedMicros,
      reason,
    })
  }

  const handleSubmitFreeze = (e: React.FormEvent) => {
    e.preventDefault()
    if (!freezeTarget) return
    statusMutation.mutate({
      userId: freezeTarget.userId,
      status: 'frozen',
      frozenReason: freezeReason.trim() || '管理员手动冻结',
    })
  }

  return (
    <div className="mx-auto max-w-7xl space-y-5">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex items-center gap-2.5">
          <h2 className="text-lg font-semibold tracking-tight">额度管理</h2>
          {!isLoading ? (
            <Badge variant="secondary" className="tabular-nums">
              本页 {accounts.length} 个账户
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
                placeholder="搜索用户昵称、用户名或邮箱"
                className="pl-9"
              />
            </div>

            <Select
              value={statusFilter}
              onValueChange={(v) => {
                if (v) {
                  setStatusFilter(v)
                  setOffset(0)
                }
              }}
            >
              <SelectTrigger className="w-36 cursor-pointer">
                <SelectValue />
              </SelectTrigger>
              <SelectContent>
                <SelectItem value="all">全部状态</SelectItem>
                <SelectItem value="active">正常</SelectItem>
                <SelectItem value="frozen">已冻结</SelectItem>
              </SelectContent>
            </Select>

            <Button type="submit" size="sm">
              查询
            </Button>

            {queryText || statusFilter !== 'all' ? (
              <Button
                type="button"
                variant="ghost"
                size="sm"
                onClick={() => {
                  setSearchInput('')
                  setQueryText('')
                  setStatusFilter('all')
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
          ) : accounts.length === 0 ? (
            <EmptyState icon={<Wallet className="size-5" />} title="暂无额度账户记录" />
          ) : (
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead>用户</TableHead>
                  <TableHead className="text-right">可用余额</TableHead>
                  <TableHead className="text-right">预扣中</TableHead>
                  <TableHead className="text-right">账面总额</TableHead>
                  <TableHead>账户状态</TableHead>
                  <TableHead>最近变动</TableHead>
                  <TableHead className="text-right">操作</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {accounts.map((acc) => {
                  const statusMeta = formatCreditStatus(acc.status)
                  const isFrozen = acc.status === 'frozen'
                  return (
                    <TableRow
                      key={acc.userId}
                      className="cursor-pointer"
                      onClick={() => setLedgerAccount(acc)}
                    >
                      <TableCell>
                        <div className="flex flex-col">
                          <span className="font-medium text-foreground">
                            {acc.displayName || acc.username}
                          </span>
                          <span className="text-xs text-muted-foreground">
                            @{acc.username} · {acc.email}
                          </span>
                        </div>
                      </TableCell>
                      <TableCell className="text-right font-semibold tabular-nums">
                        {formatUsdMicros(acc.availableUsdMicros)}
                      </TableCell>
                      <TableCell className="text-right text-muted-foreground tabular-nums">
                        {formatUsdMicros(acc.reservedUsdMicros)}
                      </TableCell>
                      <TableCell className="text-right text-muted-foreground tabular-nums">
                        {formatUsdMicros(acc.balanceUsdMicros)}
                      </TableCell>
                      <TableCell>
                        <div className="flex flex-col items-start gap-0.5">
                          <Badge variant="outline" className={toneBadgeClass(statusMeta.tone)}>
                            {statusMeta.label}
                          </Badge>
                          {isFrozen && acc.frozenReason ? (
                            <span className="max-w-44 truncate text-[11px] text-muted-foreground">
                              {acc.frozenReason}
                            </span>
                          ) : null}
                        </div>
                      </TableCell>
                      <TableCell className="text-xs text-muted-foreground tabular-nums">
                        {formatDateTime(acc.updatedAt)}
                      </TableCell>
                      <TableCell
                        className="text-right"
                        onClick={(e) => e.stopPropagation()}
                      >
                        <div className="inline-flex items-center gap-1">
                          <Button
                            type="button"
                            variant="outline"
                            size="xs"
                            onClick={() => openAdjust(acc)}
                          >
                            <PlusCircle className="size-3.5" />
                            调账
                          </Button>
                          <Button
                            type="button"
                            variant="ghost"
                            size="xs"
                            onClick={() => setLedgerAccount(acc)}
                          >
                            <Receipt className="size-3.5" />
                            流水
                          </Button>
                          {isFrozen ? (
                            <Button
                              type="button"
                              variant="outline"
                              size="xs"
                              onClick={() => setUnfreezeTarget(acc)}
                            >
                              <Unlock className="size-3.5" />
                              解冻
                            </Button>
                          ) : (
                            <Button
                              type="button"
                              variant="ghost"
                              size="xs"
                              className="text-destructive hover:text-destructive"
                              onClick={() => {
                                setFreezeTarget(acc)
                                setFreezeReason('')
                              }}
                            >
                              <Lock className="size-3.5" />
                              冻结
                            </Button>
                          )}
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

      {offset > 0 || accounts.length === PAGE_SIZE ? (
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
            disabled={accounts.length < PAGE_SIZE}
            onClick={() => setOffset((prev) => prev + PAGE_SIZE)}
          >
            下一页
          </Button>
        </div>
      ) : null}

      <Dialog
        open={Boolean(adjustTarget)}
        onOpenChange={(open) => {
          if (!open) setAdjustTarget(null)
        }}
      >
        <DialogContent className="sm:max-w-md">
          <DialogHeader>
            <DialogTitle>手动调整额度</DialogTitle>
            <DialogDescription>
              对象：{adjustTarget?.displayName || adjustTarget?.username}（当前可用{' '}
              {adjustTarget ? formatUsdMicros(adjustTarget.availableUsdMicros) : '$0.00'}）
            </DialogDescription>
          </DialogHeader>

          <form id="adjust-credit-form" onSubmit={handleSubmitAdjust} className="space-y-4">
            <Tabs
              value={adjustDirection}
              onValueChange={(v) => {
                if (v) setAdjustDirection(v as 'grant' | 'deduct')
              }}
            >
              <TabsList className="grid w-full grid-cols-2">
                <TabsTrigger value="grant">发放额度 (+)</TabsTrigger>
                <TabsTrigger value="deduct">扣减额度 (-)</TabsTrigger>
              </TabsList>
            </Tabs>

            <div className="space-y-1.5">
              <Label htmlFor="adjust-usd">调整金额（美元）</Label>
              <Input
                id="adjust-usd"
                type="number"
                step="0.01"
                min="0.01"
                value={adjustUsd}
                onChange={(e) => setAdjustUsd(e.target.value)}
                placeholder="例如：10.00"
                required
              />
            </div>

            <div className="space-y-1.5">
              <Label htmlFor="adjust-reason">变更原因</Label>
              <Input
                id="adjust-reason"
                value={adjustReason}
                onChange={(e) => setAdjustReason(e.target.value)}
                placeholder="例如：新用户试用赠送 / 异常扣费退回"
                required
              />
            </div>
          </form>

          <DialogFooter>
            <Button type="button" variant="outline" onClick={() => setAdjustTarget(null)}>
              取消
            </Button>
            <Button
              type="submit"
              form="adjust-credit-form"
              variant={adjustDirection === 'deduct' ? 'destructive' : 'default'}
              disabled={adjustMutation.isPending}
            >
              {adjustMutation.isPending ? (
                <>
                  <Loader2 className="size-4 animate-spin" />
                  提交中…
                </>
              ) : adjustDirection === 'grant' ? (
                '确认发放'
              ) : (
                '确认扣减'
              )}
            </Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>

      <Dialog
        open={Boolean(freezeTarget)}
        onOpenChange={(open) => {
          if (!open) setFreezeTarget(null)
        }}
      >
        <DialogContent className="sm:max-w-md">
          <DialogHeader>
            <DialogTitle>
              冻结「{freezeTarget?.displayName || freezeTarget?.username}」额度账户
            </DialogTitle>
            <DialogDescription>
              冻结后该用户将无法发起新的模型对话或定时任务，已预扣的在途任务完成后将正常结算。
            </DialogDescription>
          </DialogHeader>

          <form id="freeze-credit-form" onSubmit={handleSubmitFreeze} className="space-y-3">
            <div className="space-y-1.5">
              <Label htmlFor="freeze-reason">冻结原因</Label>
              <Input
                id="freeze-reason"
                value={freezeReason}
                onChange={(e) => setFreezeReason(e.target.value)}
                placeholder="例如：检测到异常高频调用，临时冻结核查"
              />
            </div>
          </form>

          <DialogFooter>
            <Button type="button" variant="outline" onClick={() => setFreezeTarget(null)}>
              取消
            </Button>
            <Button
              type="submit"
              form="freeze-credit-form"
              variant="destructive"
              disabled={statusMutation.isPending}
            >
              {statusMutation.isPending ? (
                <>
                  <Loader2 className="size-4 animate-spin" />
                  处理中…
                </>
              ) : (
                '确认冻结'
              )}
            </Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>

      <ConfirmDialog
        open={Boolean(unfreezeTarget)}
        onOpenChange={(open) => {
          if (!open) setUnfreezeTarget(null)
        }}
        title={`解冻「${unfreezeTarget?.displayName || unfreezeTarget?.username}」额度账户`}
        description="解冻后该用户将立即恢复模型调用和定时任务消费能力。"
        confirmLabel="确认解冻"
        destructive={false}
        loading={statusMutation.isPending}
        onConfirm={() => {
          if (!unfreezeTarget) return
          statusMutation.mutate({ userId: unfreezeTarget.userId, status: 'active' })
        }}
      />

      <Sheet
        open={Boolean(ledgerAccount)}
        onOpenChange={(open) => {
          if (!open) setLedgerAccount(null)
        }}
      >
        <SheetContent className="flex flex-col sm:max-w-2xl">
          {ledgerAccount ? (
            <>
              <SheetHeader>
                <SheetTitle>
                  {ledgerAccount.displayName || ledgerAccount.username} · 额度流水
                </SheetTitle>
                <SheetDescription>
                  可用 {formatUsdMicros(ledgerAccount.availableUsdMicros)} · 预扣中{' '}
                  {formatUsdMicros(ledgerAccount.reservedUsdMicros)} · 总额{' '}
                  {formatUsdMicros(ledgerAccount.balanceUsdMicros)}
                </SheetDescription>
              </SheetHeader>

              <div className="flex-1 space-y-4 overflow-y-auto px-4 py-2">
                {ledgerQuery.isLoading ? (
                  <div className="space-y-2.5">
                    <Skeleton className="h-10 w-full rounded-xl" />
                    <Skeleton className="h-10 w-full rounded-xl" />
                    <Skeleton className="h-10 w-full rounded-xl" />
                  </div>
                ) : !ledgerQuery.data?.items.length ? (
                  <EmptyState icon={<Receipt className="size-5" />} title="暂无流水明细" />
                ) : (
                  <Table>
                    <TableHeader>
                      <TableRow>
                        <TableHead>时间</TableHead>
                        <TableHead>类型</TableHead>
                        <TableHead>来源</TableHead>
                        <TableHead className="text-right">变动</TableHead>
                        <TableHead className="text-right">结余</TableHead>
                        <TableHead>说明</TableHead>
                      </TableRow>
                    </TableHeader>
                    <TableBody>
                      {ledgerQuery.data.items.map((entry) => {
                        const kindMeta = formatCreditLedgerKind(entry.kind)
                        const positive = entry.deltaUsdMicros >= 0
                        return (
                          <TableRow key={entry.id}>
                            <TableCell className="text-xs text-muted-foreground tabular-nums">
                              {formatDateTime(entry.createdAt)}
                            </TableCell>
                            <TableCell>
                              <Badge variant="outline" className={toneBadgeClass(kindMeta.tone)}>
                                {kindMeta.label}
                              </Badge>
                            </TableCell>
                            <TableCell className="text-xs text-muted-foreground">
                              {formatCreditSource(entry.sourceType)}
                            </TableCell>
                            <TableCell
                              className={`text-right font-medium tabular-nums ${
                                positive
                                  ? 'text-emerald-700 dark:text-emerald-400'
                                  : 'text-foreground'
                              }`}
                            >
                              {formatSignedUsdMicros(entry.deltaUsdMicros)}
                            </TableCell>
                            <TableCell className="text-right text-xs text-muted-foreground tabular-nums">
                              {formatUsdMicros(entry.balanceAfterUsdMicros)}
                            </TableCell>
                            <TableCell className="max-w-44 truncate text-xs text-muted-foreground">
                              {entry.reason || '—'}
                            </TableCell>
                          </TableRow>
                        )
                      })}
                    </TableBody>
                  </Table>
                )}

                <DiagnosticSection
                  fields={[
                    { label: '用户编号', value: ledgerAccount.userId },
                    { label: '冻结时间', value: ledgerAccount.frozenAt },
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
