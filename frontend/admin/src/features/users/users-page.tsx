import { useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import {
  AlertCircle,
  Loader2,
  RefreshCw,
  Search,
  ShieldCheck,
  UserCheck,
  UserX,
  Users,
} from 'lucide-react'
import { toast } from 'sonner'
import { ConfirmDialog } from '@/components/common/confirm-dialog'
import { DiagnosticSection } from '@/components/common/diagnostic-section'
import { EmptyState } from '@/components/common/empty-state'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Card, CardContent } from '@/components/ui/card'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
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
  SheetFooter,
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
import { getErrorMessage } from '@/lib/api/error-map'
import {
  formatCompactNumber,
  formatCreditStatus,
  formatDateTime,
  formatUsdMicros,
  formatUserStatus,
  toneBadgeClass,
} from '@/lib/formatters/labels'
import type { AdminUserSummary } from '@/lib/types/admin'

const PAGE_SIZE = 50

export function UsersPage() {
  const queryClient = useQueryClient()
  const [searchInput, setSearchInput] = useState('')
  const [queryText, setQueryText] = useState('')
  const [statusFilter, setStatusFilter] = useState('all')
  const [offset, setOffset] = useState(0)

  const [selectedUser, setSelectedUser] = useState<AdminUserSummary | null>(null)
  const [editDisplayName, setEditDisplayName] = useState('')
  const [statusTarget, setStatusTarget] = useState<{
    user: AdminUserSummary
    nextStatus: 'active' | 'suspended'
  } | null>(null)

  const { data, isLoading, isFetching, isError, error, refetch } = useQuery({
    queryKey: ['admin', 'users', queryText, statusFilter, offset],
    queryFn: () =>
      adminApi.listUsers({
        q: queryText || undefined,
        status: statusFilter === 'all' ? undefined : statusFilter,
        limit: PAGE_SIZE,
        offset,
      }),
    staleTime: 15_000,
  })

  const users = data?.items ?? []

  const updateMutation = useMutation({
    mutationFn: (vars: {
      userId: string
      status?: 'active' | 'suspended'
      displayName?: string
    }) => adminApi.updateUser(vars.userId, { status: vars.status, displayName: vars.displayName }),
    onSuccess: (updated, vars) => {
      void queryClient.invalidateQueries({ queryKey: ['admin', 'users'] })
      void queryClient.invalidateQueries({ queryKey: ['admin', 'overview'] })
      if (selectedUser && selectedUser.id === updated.id) {
        setSelectedUser(updated)
        setEditDisplayName(updated.displayName)
      }
      if (vars.status === 'suspended') {
        toast.success(`已停用账号「${updated.displayName || updated.username}」并强制下线`)
      } else if (vars.status === 'active') {
        toast.success(`已恢复账号「${updated.displayName || updated.username}」正常使用`)
      } else {
        toast.success('已保存用户资料')
      }
      setStatusTarget(null)
    },
    onError: (err) => {
      toast.error(getErrorMessage(err))
    },
  })

  const openDetail = (user: AdminUserSummary) => {
    setSelectedUser(user)
    setEditDisplayName(user.displayName)
  }

  const handleSearch = (e: React.FormEvent) => {
    e.preventDefault()
    setOffset(0)
    setQueryText(searchInput.trim())
  }

  const handleSaveDisplayName = (e: React.FormEvent) => {
    e.preventDefault()
    if (!selectedUser) return
    const trimmed = editDisplayName.trim()
    if (!trimmed) {
      toast.error('昵称不能为空')
      return
    }
    updateMutation.mutate({ userId: selectedUser.id, displayName: trimmed })
  }

  return (
    <div className="mx-auto max-w-7xl space-y-5">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex items-center gap-2.5">
          <h2 className="text-lg font-semibold tracking-tight">用户管理</h2>
          {!isLoading ? (
            <Badge variant="secondary" className="tabular-nums">
              本页 {users.length} 位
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
                placeholder="搜索昵称、用户名或邮箱"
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
                <SelectItem value="suspended">已停用</SelectItem>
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
          ) : users.length === 0 ? (
            <EmptyState icon={<Users className="size-5" />} title="暂无符合条件的用户" />
          ) : (
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead>用户</TableHead>
                  <TableHead className="text-right">助手数</TableHead>
                  <TableHead className="text-right">可用余额</TableHead>
                  <TableHead>双重验证</TableHead>
                  <TableHead>账号状态</TableHead>
                  <TableHead>注册时间</TableHead>
                  <TableHead className="text-right">操作</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {users.map((user) => {
                  const statusMeta = formatUserStatus(user.status)
                  const creditMeta = formatCreditStatus(user.creditStatus)
                  const isSuspended = user.status === 'suspended'
                  return (
                    <TableRow
                      key={user.id}
                      className="cursor-pointer"
                      onClick={() => openDetail(user)}
                    >
                      <TableCell>
                        <div className="flex flex-col">
                          <span className="font-medium text-foreground">
                            {user.displayName || user.username}
                          </span>
                          <span className="text-xs text-muted-foreground">
                            @{user.username} · {user.email}
                          </span>
                        </div>
                      </TableCell>
                      <TableCell className="text-right tabular-nums">
                        {formatCompactNumber(user.assistantCount)}
                      </TableCell>
                      <TableCell className="text-right">
                        <div className="flex flex-col items-end">
                          <span className="font-medium tabular-nums">
                            {formatUsdMicros(user.availableUsdMicros)}
                          </span>
                          {user.creditStatus === 'frozen' ? (
                            <Badge
                              variant="outline"
                              className={`mt-0.5 text-[10px] ${toneBadgeClass(creditMeta.tone)}`}
                            >
                              额度已冻结
                            </Badge>
                          ) : null}
                        </div>
                      </TableCell>
                      <TableCell>
                        {user.totpEnabled ? (
                          <span className="inline-flex items-center gap-1 text-xs text-emerald-700 dark:text-emerald-400">
                            <ShieldCheck className="size-3.5" />
                            已开启
                          </span>
                        ) : (
                          <span className="text-xs text-muted-foreground">未开启</span>
                        )}
                      </TableCell>
                      <TableCell>
                        <Badge variant="outline" className={toneBadgeClass(statusMeta.tone)}>
                          {statusMeta.label}
                        </Badge>
                      </TableCell>
                      <TableCell className="text-xs text-muted-foreground tabular-nums">
                        {formatDateTime(user.createdAt)}
                      </TableCell>
                      <TableCell
                        className="text-right"
                        onClick={(e) => e.stopPropagation()}
                      >
                        <div className="inline-flex items-center gap-1">
                          <Button
                            type="button"
                            variant="ghost"
                            size="xs"
                            onClick={() => openDetail(user)}
                          >
                            详情
                          </Button>
                          {isSuspended ? (
                            <Button
                              type="button"
                              variant="outline"
                              size="xs"
                              onClick={() =>
                                setStatusTarget({ user, nextStatus: 'active' })
                              }
                            >
                              <UserCheck className="size-3.5" />
                              恢复
                            </Button>
                          ) : (
                            <Button
                              type="button"
                              variant="ghost"
                              size="xs"
                              className="text-destructive hover:text-destructive"
                              onClick={() =>
                                setStatusTarget({ user, nextStatus: 'suspended' })
                              }
                            >
                              <UserX className="size-3.5" />
                              停用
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

      {offset > 0 || users.length === PAGE_SIZE ? (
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
            disabled={users.length < PAGE_SIZE}
            onClick={() => setOffset((prev) => prev + PAGE_SIZE)}
          >
            下一页
          </Button>
        </div>
      ) : null}

      <Sheet
        open={Boolean(selectedUser)}
        onOpenChange={(open) => {
          if (!open) setSelectedUser(null)
        }}
      >
        <SheetContent className="flex flex-col sm:max-w-lg">
          {selectedUser ? (
            <>
              <SheetHeader>
                <SheetTitle>{selectedUser.displayName || selectedUser.username}</SheetTitle>
                <SheetDescription>
                  @{selectedUser.username} · {selectedUser.email}
                </SheetDescription>
              </SheetHeader>

              <div className="flex-1 space-y-5 overflow-y-auto px-4 py-2">
                <div className="grid grid-cols-2 gap-3">
                  <div className="rounded-xl bg-muted/40 p-3">
                    <div className="text-xs text-muted-foreground">账号状态</div>
                    <div className="mt-1.5">
                      <Badge
                        variant="outline"
                        className={toneBadgeClass(formatUserStatus(selectedUser.status).tone)}
                      >
                        {formatUserStatus(selectedUser.status).label}
                      </Badge>
                    </div>
                  </div>
                  <div className="rounded-xl bg-muted/40 p-3">
                    <div className="text-xs text-muted-foreground">已创建助手</div>
                    <div className="mt-1 text-lg font-semibold tabular-nums">
                      {formatCompactNumber(selectedUser.assistantCount)} 个
                    </div>
                  </div>
                  <div className="rounded-xl bg-muted/40 p-3">
                    <div className="text-xs text-muted-foreground">可用额度</div>
                    <div className="mt-1 text-lg font-semibold tabular-nums">
                      {formatUsdMicros(selectedUser.availableUsdMicros)}
                    </div>
                  </div>
                  <div className="rounded-xl bg-muted/40 p-3">
                    <div className="text-xs text-muted-foreground">预扣中 / 账面总额</div>
                    <div className="mt-1 text-sm font-medium tabular-nums">
                      {formatUsdMicros(selectedUser.reservedUsdMicros)} /{' '}
                      {formatUsdMicros(selectedUser.balanceUsdMicros)}
                    </div>
                  </div>
                </div>

                <Separator />

                <form id="edit-user-form" onSubmit={handleSaveDisplayName} className="space-y-3">
                  <div className="space-y-1.5">
                    <Label htmlFor="user-display-name">显示昵称</Label>
                    <Input
                      id="user-display-name"
                      value={editDisplayName}
                      onChange={(e) => setEditDisplayName(e.target.value)}
                      placeholder="输入用户显示昵称"
                    />
                  </div>
                </form>

                <div className="space-y-2 text-xs text-muted-foreground">
                  <div className="flex items-center justify-between">
                    <span>双重验证</span>
                    <span className="text-foreground">
                      {selectedUser.totpEnabled ? '已开启' : '未开启'}
                    </span>
                  </div>
                  <div className="flex items-center justify-between">
                    <span>注册时间</span>
                    <span className="text-foreground tabular-nums">
                      {formatDateTime(selectedUser.createdAt)}
                    </span>
                  </div>
                  <div className="flex items-center justify-between">
                    <span>最近更新</span>
                    <span className="text-foreground tabular-nums">
                      {formatDateTime(selectedUser.updatedAt)}
                    </span>
                  </div>
                </div>

                <DiagnosticSection
                  fields={[
                    { label: '用户编号', value: selectedUser.id },
                    { label: '额度状态', value: selectedUser.creditStatus },
                  ]}
                />
              </div>

              <SheetFooter className="flex-row justify-between gap-2 border-t pt-4">
                {selectedUser.status === 'suspended' ? (
                  <Button
                    type="button"
                    variant="outline"
                    onClick={() =>
                      setStatusTarget({ user: selectedUser, nextStatus: 'active' })
                    }
                  >
                    <UserCheck className="size-4" />
                    恢复账号
                  </Button>
                ) : (
                  <Button
                    type="button"
                    variant="destructive"
                    onClick={() =>
                      setStatusTarget({ user: selectedUser, nextStatus: 'suspended' })
                    }
                  >
                    <UserX className="size-4" />
                    停用账号
                  </Button>
                )}

                <Button
                  type="submit"
                  form="edit-user-form"
                  disabled={
                    updateMutation.isPending ||
                    editDisplayName.trim() === selectedUser.displayName
                  }
                >
                  {updateMutation.isPending ? (
                    <>
                      <Loader2 className="size-4 animate-spin" />
                      保存中…
                    </>
                  ) : (
                    '保存昵称'
                  )}
                </Button>
              </SheetFooter>
            </>
          ) : null}
        </SheetContent>
      </Sheet>

      <ConfirmDialog
        open={Boolean(statusTarget)}
        onOpenChange={(open) => {
          if (!open) setStatusTarget(null)
        }}
        title={
          statusTarget?.nextStatus === 'suspended'
            ? `停用用户「${statusTarget.user.displayName || statusTarget.user.username}」`
            : `恢复用户「${statusTarget?.user.displayName || statusTarget?.user.username}」`
        }
        description={
          statusTarget?.nextStatus === 'suspended'
            ? '停用后该用户的所有已登录会话将立即失效并被强制登出，期间无法登录或触发任何助手任务。'
            : '恢复后该用户可重新登录并正常使用名下助手与剩余额度。'
        }
        confirmLabel={statusTarget?.nextStatus === 'suspended' ? '确认停用' : '确认恢复'}
        destructive={statusTarget?.nextStatus === 'suspended'}
        loading={updateMutation.isPending}
        onConfirm={() => {
          if (!statusTarget) return
          updateMutation.mutate({
            userId: statusTarget.user.id,
            status: statusTarget.nextStatus,
          })
        }}
      />
    </div>
  )
}
