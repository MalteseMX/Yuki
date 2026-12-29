import { useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Loader2, RefreshCw, ShieldCheck, UserCheck, UserX, Users } from 'lucide-react'
import { toast } from 'sonner'
import { ConfirmDialog } from '@/components/common/confirm-dialog'
import { DiagnosticSection } from '@/components/common/diagnostic-section'
import { EmptyState } from '@/components/common/empty-state'
import { FilterBar } from '@/components/common/filter-bar'
import { FormField } from '@/components/common/form-field'
import { PaginationBar } from '@/components/common/pagination-bar'
import { QueryErrorCard } from '@/components/common/query-error-card'
import { SegmentedControl } from '@/components/common/segmented-control'
import { StatusBadge } from '@/components/common/status-badge'
import { Button } from '@/components/ui/button'
import { Card, CardContent } from '@/components/ui/card'
import { Input } from '@/components/ui/input'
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
import { useUrlFilters } from '@/hooks/use-url-filters'
import { adminApi } from '@/lib/api/admin'
import { getErrorMessage } from '@/lib/api/error-map'
import { queryKeys } from '@/lib/api/query-keys'
import {
  formatCompactNumber,
  formatCreditStatus,
  formatDateTime,
  formatUsdMicros,
  formatUserStatus,
} from '@/lib/formatters/labels'
import type { AdminUserSummary } from '@/lib/types/admin'
import { useAuth } from '@/stores/auth-context'

const PAGE_SIZE = 50
const USER_FILTER_DEFAULTS = { q: '', status: 'all', offset: '0' }

export function UsersTab() {
  const queryClient = useQueryClient()
  const { canWrite } = useAuth()
  const { values, setFilters, resetFilters } = useUrlFilters(USER_FILTER_DEFAULTS)

  const [searchDraft, setSearchDraft] = useState(values.q)
  const [selectedUser, setSelectedUser] = useState<AdminUserSummary | null>(null)
  const [editDisplayName, setEditDisplayName] = useState('')
  const [statusTarget, setStatusTarget] = useState<{
    user: AdminUserSummary
    nextStatus: 'active' | 'suspended'
  } | null>(null)

  const offset = Math.max(0, Number.parseInt(values.offset, 10) || 0)

  const usersQuery = useQuery({
    queryKey: queryKeys.users.list({ q: values.q, status: values.status, offset }),
    queryFn: () =>
      adminApi.listUsers({
        q: values.q || undefined,
        status: values.status === 'all' ? undefined : values.status,
        limit: PAGE_SIZE,
        offset,
      }),
    staleTime: 15_000,
  })

  const updateMutation = useMutation({
    mutationFn: (vars: { userId: string; status?: 'active' | 'suspended'; displayName?: string }) =>
      adminApi.updateUser(vars.userId, { status: vars.status, displayName: vars.displayName }),
    onSuccess: (updated, vars) => {
      void queryClient.invalidateQueries({ queryKey: queryKeys.users.all })
      void queryClient.invalidateQueries({ queryKey: queryKeys.overview.all })
      if (selectedUser && selectedUser.id === updated.id) {
        setSelectedUser(updated)
        setEditDisplayName(updated.displayName)
      }
      if (vars.status === 'suspended') {
        toast.success(`已停用账号「${updated.displayName || updated.username}」并吊销会话`)
      } else if (vars.status === 'active') {
        toast.success(`已恢复账号「${updated.displayName || updated.username}」`)
      } else {
        toast.success('已保存用户资料')
      }
      setStatusTarget(null)
    },
    onError: (err) => toast.error(getErrorMessage(err)),
  })

  const users = usersQuery.data?.items ?? []

  const openDetail = (user: AdminUserSummary) => {
    setSelectedUser(user)
    setEditDisplayName(user.displayName)
  }

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-2.5">
        <SegmentedControl
          ariaLabel="按账号状态筛选"
          value={values.status}
          onValueChange={(next) => setFilters({ status: next, offset: '0' })}
          options={[
            { value: 'all', label: '全部状态' },
            { value: 'active', label: '正常' },
            { value: 'suspended', label: '已停用' },
          ]}
        />
        <Button
          type="button"
          variant="outline"
          size="sm"
          disabled={usersQuery.isFetching}
          onClick={() => void usersQuery.refetch()}
        >
          <RefreshCw
            className={`size-3.5 ${usersQuery.isFetching ? 'animate-spin' : ''}`}
            strokeWidth={1.75}
          />
          刷新
        </Button>
      </div>

      <FilterBar
        searchValue={searchDraft}
        onSearchChange={setSearchDraft}
        onSearchSubmit={() => setFilters({ q: searchDraft.trim(), offset: '0' })}
        searchPlaceholder="搜索用户昵称、用户名或邮箱"
        searchAriaLabel="搜索用户"
        hasActiveFilters={Boolean(values.q || values.status !== 'all')}
        onReset={() => {
          setSearchDraft('')
          resetFilters()
        }}
      />

      {usersQuery.isError ? (
        <QueryErrorCard error={usersQuery.error} onRetry={() => void usersQuery.refetch()} />
      ) : null}

      <Card flush>
        <CardContent className="p-0">
          {usersQuery.isLoading ? (
            <div className="space-y-2.5 p-5">
              <Skeleton className="h-11 w-full rounded-[10px]" />
              <Skeleton className="h-11 w-full rounded-[10px]" />
              <Skeleton className="h-11 w-full rounded-[10px]" />
            </div>
          ) : users.length === 0 ? (
            <EmptyState icon={<Users className="size-5" />} title="未找到匹配的用户账号" />
          ) : (
            <Table caption="平台注册用户列表">
              <TableHeader>
                <TableRow>
                  <TableHead>用户</TableHead>
                  <TableHead>账号状态</TableHead>
                  <TableHead>两步验证</TableHead>
                  <TableHead className="text-right">助手数</TableHead>
                  <TableHead className="text-right">可用余额</TableHead>
                  <TableHead>注册时间</TableHead>
                  <TableHead className="text-right">操作</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {users.map((user) => {
                  const statusMeta = formatUserStatus(user.status)
                  const creditMeta = formatCreditStatus(user.creditStatus)
                  const isSuspended = user.status === 'suspended'
                  const label = user.displayName || user.username || user.email
                  return (
                    <TableRow
                      key={user.id}
                      selected={selectedUser?.id === user.id}
                      className="cursor-pointer"
                      onClick={() => openDetail(user)}
                    >
                      <TableCell>
                        <div className="flex flex-col">
                          <span className="font-medium text-foreground">{label}</span>
                          <span className="text-xs text-muted-foreground">
                            {user.email || `@${user.username}`}
                          </span>
                        </div>
                      </TableCell>
                      <TableCell>
                        <StatusBadge label={statusMeta.label} tone={statusMeta.tone} />
                      </TableCell>
                      <TableCell>
                        {user.totpEnabled ? (
                          <span className="inline-flex items-center gap-1 text-xs font-medium text-(--status-success-fg)">
                            <ShieldCheck className="size-3.5" strokeWidth={1.75} aria-hidden="true" />
                            已开启
                          </span>
                        ) : (
                          <span className="text-xs text-muted-foreground">未开启</span>
                        )}
                      </TableCell>
                      <TableCell className="text-right tabular-nums">
                        {formatCompactNumber(user.assistantCount)}
                      </TableCell>
                      <TableCell className="text-right tabular-nums">
                        <div className="flex flex-col items-end">
                          <span className="font-medium text-foreground">
                            {formatUsdMicros(user.availableUsdMicros)}
                          </span>
                          {user.creditStatus === 'frozen' ? (
                            <span className="text-[11px] font-medium text-(--status-danger-fg)">
                              {creditMeta.label}
                            </span>
                          ) : null}
                        </div>
                      </TableCell>
                      <TableCell className="text-xs tabular-nums text-muted-foreground">
                        {formatDateTime(user.createdAt)}
                      </TableCell>
                      <TableCell className="text-right">
                        <div className="flex items-center justify-end gap-1">
                          <Button
                            type="button"
                            variant="ghost"
                            size="xs"
                            aria-label={`查看用户 ${label} 详情`}
                            onClick={(e) => {
                              e.stopPropagation()
                              openDetail(user)
                            }}
                          >
                            详情
                          </Button>
                          {canWrite ? (
                            <Button
                              type="button"
                              variant="ghost"
                              size="xs"
                              className={
                                isSuspended
                                  ? 'text-(--status-success-fg)'
                                  : 'text-(--status-danger-fg)'
                              }
                              aria-label={isSuspended ? `恢复用户 ${label}` : `停用用户 ${label}`}
                              onClick={(e) => {
                                e.stopPropagation()
                                setStatusTarget({
                                  user,
                                  nextStatus: isSuspended ? 'active' : 'suspended',
                                })
                              }}
                            >
                              {isSuspended ? (
                                <>
                                  <UserCheck className="size-3.5" strokeWidth={1.75} />
                                  恢复
                                </>
                              ) : (
                                <>
                                  <UserX className="size-3.5" strokeWidth={1.75} />
                                  停用
                                </>
                              )}
                            </Button>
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
        itemCount={users.length}
        isFetching={usersQuery.isFetching}
        onOffsetChange={(next) => setFilters({ offset: String(next) })}
      />

      <Sheet
        open={Boolean(selectedUser)}
        onOpenChange={(open) => {
          if (!open) setSelectedUser(null)
        }}
      >
        <SheetContent className="flex flex-col sm:max-w-md">
          {selectedUser ? (
            <>
              <SheetHeader>
                <SheetTitle>{selectedUser.displayName || selectedUser.username}</SheetTitle>
                <SheetDescription>{selectedUser.email || `@${selectedUser.username}`}</SheetDescription>
              </SheetHeader>

              <div className="flex-1 space-y-5 overflow-y-auto px-5 py-4">
                <div className="grid grid-cols-2 gap-3">
                  <div className="rounded-[14px] bg-(--bg-grouped) p-3.5">
                    <div className="text-xs text-muted-foreground">可用余额</div>
                    <div className="mt-1 text-base font-semibold tabular-nums">
                      {formatUsdMicros(selectedUser.availableUsdMicros)}
                    </div>
                  </div>
                  <div className="rounded-[14px] bg-(--bg-grouped) p-3.5">
                    <div className="text-xs text-muted-foreground">冻结中额度</div>
                    <div className="mt-1 text-base font-semibold tabular-nums">
                      {formatUsdMicros(selectedUser.reservedUsdMicros)}
                    </div>
                  </div>
                </div>

                {canWrite ? (
                  <form
                    onSubmit={(e) => {
                      e.preventDefault()
                      if (!editDisplayName.trim()) {
                        toast.error('请填写用户显示昵称')
                        return
                      }
                      updateMutation.mutate({
                        userId: selectedUser.id,
                        displayName: editDisplayName.trim(),
                      })
                    }}
                    className="space-y-3"
                  >
                    <FormField htmlFor="edit-user-name" label="显示昵称" required>
                      <Input
                        id="edit-user-name"
                        value={editDisplayName}
                        onChange={(e) => setEditDisplayName(e.target.value)}
                      />
                    </FormField>
                    <Button type="submit" size="sm" disabled={updateMutation.isPending}>
                      {updateMutation.isPending ? <Loader2 className="size-3.5 animate-spin" /> : null}
                      保存资料
                    </Button>
                  </form>
                ) : null}

                <Separator />

                <DiagnosticSection
                  fields={[
                    { label: '用户编号', value: selectedUser.id },
                    { label: '用户名', value: selectedUser.username },
                    { label: '注册时间', value: formatDateTime(selectedUser.createdAt) },
                    { label: '最近更新', value: formatDateTime(selectedUser.updatedAt) },
                  ]}
                />
              </div>

              {canWrite ? (
                <SheetFooter>
                  <Button
                    type="button"
                    variant={selectedUser.status === 'suspended' ? 'default' : 'destructive'}
                    size="sm"
                    onClick={() =>
                      setStatusTarget({
                        user: selectedUser,
                        nextStatus: selectedUser.status === 'suspended' ? 'active' : 'suspended',
                      })
                    }
                  >
                    {selectedUser.status === 'suspended' ? '恢复正常使用' : '停用此账号'}
                  </Button>
                </SheetFooter>
              ) : null}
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
            ? '停用后该用户将被立即强制下线，且无法登录或发起新对话。'
            : '恢复后该用户可重新登录并正常使用助手服务。'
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
