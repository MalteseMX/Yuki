import { useState } from 'react'
import { useForm, Controller } from 'react-hook-form'
import { zodResolver } from '@hookform/resolvers/zod'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Loader2, Plus, RefreshCw, Shield, ShieldCheck, UserCheck, UserX } from 'lucide-react'
import { toast } from 'sonner'
import { z } from 'zod'
import { ConfirmDialog } from '@/components/common/confirm-dialog'
import { EmptyState } from '@/components/common/empty-state'
import { FilterBar } from '@/components/common/filter-bar'
import { FormField } from '@/components/common/form-field'
import { QueryErrorCard } from '@/components/common/query-error-card'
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
import { useUrlFilters } from '@/hooks/use-url-filters'
import { adminApi } from '@/lib/api/admin'
import { getErrorMessage } from '@/lib/api/error-map'
import { queryKeys } from '@/lib/api/query-keys'
import { formatAdminRole, formatDateTime, formatUserStatus } from '@/lib/formatters/labels'
import type { AdminAccountView, AdminRole } from '@/lib/types/admin'
import { useAuth } from '@/stores/auth-context'

const ADMIN_FILTER_DEFAULTS = { adminQ: '' }

const createAdminSchema = z.object({
  email: z.string().trim().email('请输入有效的管理员邮箱地址'),
  displayName: z.string().trim().max(64, '显示名称不能超过 64 个字符'),
  password: z.string().min(8, '初始密码长度至少为 8 位'),
  role: z.enum(['super_admin', 'admin', 'auditor']),
})

type CreateAdminValues = z.infer<typeof createAdminSchema>

export function AdminsTab() {
  const queryClient = useQueryClient()
  const { admin: currentAdmin, isSuperAdmin } = useAuth()
  const { values, setFilters, resetFilters } = useUrlFilters(ADMIN_FILTER_DEFAULTS)

  const [searchDraft, setSearchDraft] = useState(values.adminQ)
  const [createOpen, setCreateOpen] = useState(false)
  const [statusTarget, setStatusTarget] = useState<{
    account: AdminAccountView
    nextStatus: 'active' | 'suspended'
  } | null>(null)

  const form = useForm<CreateAdminValues>({
    resolver: zodResolver(createAdminSchema),
    defaultValues: { email: '', displayName: '', password: '', role: 'admin' },
  })

  const adminsQuery = useQuery({
    queryKey: queryKeys.admins.list({ q: values.adminQ }),
    queryFn: () => adminApi.listAdmins({ q: values.adminQ || undefined, limit: 100 }),
    staleTime: 15_000,
  })

  const createMutation = useMutation({
    mutationFn: (payload: CreateAdminValues) =>
      adminApi.createAdmin({
        email: payload.email,
        password: payload.password,
        displayName: payload.displayName || undefined,
        role: payload.role,
      }),
    onSuccess: (created) => {
      toast.success(`已新增管理员「${created.displayName || created.email}」`)
      setCreateOpen(false)
      form.reset()
      void queryClient.invalidateQueries({ queryKey: queryKeys.admins.all })
    },
    onError: (err) => toast.error(getErrorMessage(err)),
  })

  const updateMutation = useMutation({
    mutationFn: (vars: { id: string; role?: AdminRole; status?: 'active' | 'suspended' }) =>
      adminApi.updateAdmin(vars.id, { role: vars.role, status: vars.status }),
    onSuccess: (updated, vars) => {
      void queryClient.invalidateQueries({ queryKey: queryKeys.admins.all })
      if (vars.status === 'suspended') {
        toast.success(`已停用管理员「${updated.displayName || updated.email}」并吊销会话`)
      } else if (vars.status === 'active') {
        toast.success(`已恢复管理员「${updated.displayName || updated.email}」`)
      } else {
        toast.success(`已更新「${updated.displayName || updated.email}」角色`)
      }
      setStatusTarget(null)
    },
    onError: (err) => toast.error(getErrorMessage(err)),
  })

  const admins = adminsQuery.data?.items ?? []

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-2.5">
        <p className="text-[13px] text-muted-foreground">
          {isSuperAdmin
            ? '超级管理员可新增后台账号、调整角色与停用高危账号。'
            : '仅超级管理员可修改后台账号权限，当前仅支持查看成员清单。'}
        </p>
        <div className="flex items-center gap-2">
          <Button
            type="button"
            variant="outline"
            size="sm"
            disabled={adminsQuery.isFetching}
            onClick={() => void adminsQuery.refetch()}
          >
            <RefreshCw
              className={`size-3.5 ${adminsQuery.isFetching ? 'animate-spin' : ''}`}
              strokeWidth={1.75}
            />
            刷新
          </Button>
          {isSuperAdmin ? (
            <Button type="button" size="sm" onClick={() => setCreateOpen(true)}>
              <Plus className="size-4" strokeWidth={1.75} />
              新增管理员
            </Button>
          ) : null}
        </div>
      </div>

      <FilterBar
        searchValue={searchDraft}
        onSearchChange={setSearchDraft}
        onSearchSubmit={() => setFilters({ adminQ: searchDraft.trim() })}
        searchPlaceholder="搜索管理员邮箱或姓名"
        searchAriaLabel="搜索管理员"
        hasActiveFilters={Boolean(values.adminQ)}
        onReset={() => {
          setSearchDraft('')
          resetFilters()
        }}
      />

      {adminsQuery.isError ? (
        <QueryErrorCard error={adminsQuery.error} onRetry={() => void adminsQuery.refetch()} />
      ) : null}

      <Card flush>
        <CardContent className="p-0">
          {adminsQuery.isLoading ? (
            <div className="space-y-2.5 p-5">
              <Skeleton className="h-11 w-full rounded-[10px]" />
              <Skeleton className="h-11 w-full rounded-[10px]" />
            </div>
          ) : admins.length === 0 ? (
            <EmptyState icon={<Shield className="size-5" />} title="暂无匹配的管理员账号" />
          ) : (
            <Table caption="后台管理员权限列表">
              <TableHeader>
                <TableRow>
                  <TableHead>管理员</TableHead>
                  <TableHead>角色权限</TableHead>
                  <TableHead>状态</TableHead>
                  <TableHead>两步验证</TableHead>
                  <TableHead>创建时间</TableHead>
                  {isSuperAdmin ? <TableHead className="text-right">操作</TableHead> : null}
                </TableRow>
              </TableHeader>
              <TableBody>
                {admins.map((account) => {
                  const roleMeta = formatAdminRole(account.role)
                  const statusMeta = formatUserStatus(account.status)
                  const isSelf = currentAdmin?.id === account.id
                  const isSuspended = account.status === 'suspended'
                  return (
                    <TableRow key={account.id}>
                      <TableCell>
                        <div className="flex flex-col">
                          <span className="flex items-center gap-1.5 font-medium text-foreground">
                            {account.displayName || account.email}
                            {isSelf ? <StatusBadge label="当前账号" tone="default" /> : null}
                          </span>
                          <span className="text-xs text-muted-foreground">{account.email}</span>
                        </div>
                      </TableCell>
                      <TableCell>
                        {isSuperAdmin && !isSelf ? (
                          <Select
                            value={account.role}
                            onValueChange={(next) => {
                              if (next && next !== account.role) {
                                updateMutation.mutate({ id: account.id, role: next as AdminRole })
                              }
                            }}
                          >
                            <SelectTrigger
                              aria-label={`修改 ${account.email} 的角色`}
                              className="h-7 w-32 text-xs"
                            >
                              <SelectValue />
                            </SelectTrigger>
                            <SelectContent>
                              <SelectItem value="super_admin">超级管理员</SelectItem>
                              <SelectItem value="admin">管理员</SelectItem>
                              <SelectItem value="auditor">审计员（只读）</SelectItem>
                            </SelectContent>
                          </Select>
                        ) : (
                          <StatusBadge label={roleMeta.label} tone={roleMeta.tone} />
                        )}
                      </TableCell>
                      <TableCell>
                        <StatusBadge label={statusMeta.label} tone={statusMeta.tone} />
                      </TableCell>
                      <TableCell>
                        {account.totpEnabled ? (
                          <span className="inline-flex items-center gap-1 text-xs font-medium text-(--status-success-fg)">
                            <ShieldCheck className="size-3.5" strokeWidth={1.75} aria-hidden="true" />
                            已开启
                          </span>
                        ) : (
                          <span className="text-xs text-muted-foreground">未开启</span>
                        )}
                      </TableCell>
                      <TableCell className="text-xs tabular-nums text-muted-foreground">
                        {formatDateTime(account.createdAt)}
                      </TableCell>
                      {isSuperAdmin ? (
                        <TableCell className="text-right">
                          {isSelf ? (
                            <span className="text-xs text-muted-foreground">—</span>
                          ) : (
                            <Button
                              type="button"
                              variant="ghost"
                              size="xs"
                              className={
                                isSuspended
                                  ? 'text-(--status-success-fg)'
                                  : 'text-(--status-danger-fg)'
                              }
                              onClick={() =>
                                setStatusTarget({
                                  account,
                                  nextStatus: isSuspended ? 'active' : 'suspended',
                                })
                              }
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
                          )}
                        </TableCell>
                      ) : null}
                    </TableRow>
                  )
                })}
              </TableBody>
            </Table>
          )}
        </CardContent>
      </Card>

      <Dialog
        open={createOpen}
        onOpenChange={(open) => {
          setCreateOpen(open)
          if (!open) form.reset()
        }}
      >
        <DialogContent>
          <DialogHeader>
            <DialogTitle>新增后台管理员</DialogTitle>
            <DialogDescription>创建新的管理员账号并分配角色，建议首次登录后开启两步验证。</DialogDescription>
          </DialogHeader>
          <form
            onSubmit={form.handleSubmit((data) => createMutation.mutate(data))}
            className="space-y-4"
            noValidate
          >
            <FormField
              htmlFor="new-admin-email"
              label="管理员邮箱"
              error={form.formState.errors.email?.message}
              required
            >
              <Input
                id="new-admin-email"
                type="email"
                autoComplete="off"
                spellCheck={false}
                placeholder="ops@example.com"
                aria-invalid={Boolean(form.formState.errors.email)}
                {...form.register('email')}
              />
            </FormField>

            <FormField
              htmlFor="new-admin-name"
              label="显示名称"
              error={form.formState.errors.displayName?.message}
            >
              <Input
                id="new-admin-name"
                autoComplete="off"
                placeholder="如：运营负责人"
                {...form.register('displayName')}
              />
            </FormField>

            <FormField
              htmlFor="new-admin-pwd"
              label="初始登录密码"
              hint="至少 8 位字符，请通过安全渠道交付给对应成员"
              error={form.formState.errors.password?.message}
              required
            >
              <Input
                id="new-admin-pwd"
                type="password"
                autoComplete="off"
                placeholder="请设置强密码"
                aria-invalid={Boolean(form.formState.errors.password)}
                {...form.register('password')}
              />
            </FormField>

            <FormField htmlFor="new-admin-role" label="分配角色" required>
              <Controller
                control={form.control}
                name="role"
                render={({ field }) => (
                  <Select value={field.value} onValueChange={field.onChange}>
                    <SelectTrigger id="new-admin-role">
                      <SelectValue />
                    </SelectTrigger>
                    <SelectContent>
                      <SelectItem value="admin">管理员（全业务读写）</SelectItem>
                      <SelectItem value="auditor">审计员（仅只读查看与排障）</SelectItem>
                      <SelectItem value="super_admin">超级管理员（含权限分配）</SelectItem>
                    </SelectContent>
                  </Select>
                )}
              />
            </FormField>

            <DialogFooter>
              <Button type="button" variant="outline" onClick={() => setCreateOpen(false)}>
                取消
              </Button>
              <Button type="submit" disabled={createMutation.isPending}>
                {createMutation.isPending ? <Loader2 className="size-4 animate-spin" /> : null}
                创建管理员
              </Button>
            </DialogFooter>
          </form>
        </DialogContent>
      </Dialog>

      <ConfirmDialog
        open={Boolean(statusTarget)}
        onOpenChange={(open) => {
          if (!open) setStatusTarget(null)
        }}
        title={
          statusTarget?.nextStatus === 'suspended'
            ? `停用管理员「${statusTarget.account.displayName || statusTarget.account.email}」`
            : `恢复管理员「${statusTarget?.account.displayName || statusTarget?.account.email}」`
        }
        description={
          statusTarget?.nextStatus === 'suspended'
            ? '停用后该管理员所有活跃后台会话将被立即吊销。'
            : '恢复后该管理员可重新登录管理后台。'
        }
        confirmLabel={statusTarget?.nextStatus === 'suspended' ? '确认停用' : '确认恢复'}
        destructive={statusTarget?.nextStatus === 'suspended'}
        loading={updateMutation.isPending}
        onConfirm={() => {
          if (!statusTarget) return
          updateMutation.mutate({
            id: statusTarget.account.id,
            status: statusTarget.nextStatus,
          })
        }}
      />
    </div>
  )
}
