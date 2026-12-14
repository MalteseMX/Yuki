import { useState } from 'react'
import type { FormEvent } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Check, Copy, KeyRound, Loader2, LogOut, RefreshCw, ShieldCheck } from 'lucide-react'
import { toast } from 'sonner'
import { ConfirmDialog } from '@/components/common/confirm-dialog'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { Separator } from '@/components/ui/separator'
import {
  Sheet,
  SheetContent,
  SheetDescription,
  SheetHeader,
  SheetTitle,
} from '@/components/ui/sheet'
import { adminApi } from '@/lib/api/admin'
import { getErrorMessage } from '@/lib/api/error-map'
import { formatAdminRole, formatDateTime, toneBadgeClass } from '@/lib/formatters/labels'
import type { AdminAccountView, AdminSessionView, TotpSetupView } from '@/lib/types/admin'

interface AdminSecurityDrawerProps {
  open: boolean
  onOpenChange: (open: boolean) => void
  admin: AdminAccountView | null
  onAdminUpdated: (patch: Partial<AdminAccountView>) => void
}

export function AdminSecurityDrawer({
  open,
  onOpenChange,
  admin,
  onAdminUpdated,
}: AdminSecurityDrawerProps) {
  const queryClient = useQueryClient()

  const [currentPassword, setCurrentPassword] = useState('')
  const [newPassword, setNewPassword] = useState('')

  const [totpSetup, setTotpSetup] = useState<TotpSetupView | null>(null)
  const [totpCode, setTotpCode] = useState('')
  const [recoveryCodes, setRecoveryCodes] = useState<string[] | null>(null)
  const [disablePwd, setDisablePwd] = useState('')
  const [disableCode, setDisableCode] = useState('')
  const [copiedSecret, setCopiedSecret] = useState(false)

  const [revokeTarget, setRevokeTarget] = useState<AdminSessionView | null>(null)

  const sessionsQuery = useQuery({
    queryKey: ['admin', 'me', 'sessions'],
    queryFn: () => adminApi.listMySessions(),
    enabled: open,
  })

  const passwordMutation = useMutation({
    mutationFn: () => adminApi.changeMyPassword(currentPassword, newPassword),
    onSuccess: () => {
      toast.success('密码已更新，其他设备管理会话已自动下线')
      setCurrentPassword('')
      setNewPassword('')
      void queryClient.invalidateQueries({ queryKey: ['admin', 'me', 'sessions'] })
    },
    onError: (err) => toast.error(getErrorMessage(err)),
  })

  const setupTotpMutation = useMutation({
    mutationFn: () => adminApi.setupMyTotp(),
    onSuccess: (res) => {
      setTotpSetup(res)
      setTotpCode('')
      setRecoveryCodes(null)
    },
    onError: (err) => toast.error(getErrorMessage(err)),
  })

  const enableTotpMutation = useMutation({
    mutationFn: () => adminApi.enableMyTotp(totpCode.trim()),
    onSuccess: (res) => {
      setRecoveryCodes(res.recoveryCodes ?? [])
      setTotpSetup(null)
      setTotpCode('')
      onAdminUpdated({ totpEnabled: true })
      toast.success('已开启两步验证，请立即妥善保存备用恢复码')
    },
    onError: (err) => toast.error(getErrorMessage(err)),
  })

  const disableTotpMutation = useMutation({
    mutationFn: () => adminApi.disableMyTotp(disablePwd, disableCode.trim()),
    onSuccess: () => {
      setDisablePwd('')
      setDisableCode('')
      setRecoveryCodes(null)
      onAdminUpdated({ totpEnabled: false })
      toast.success('已关闭两步验证')
    },
    onError: (err) => toast.error(getErrorMessage(err)),
  })

  const revokeSessionMutation = useMutation({
    mutationFn: (sessionId: string) => adminApi.revokeMySession(sessionId),
    onSuccess: () => {
      toast.success('已强制下线该管理会话')
      setRevokeTarget(null)
      void queryClient.invalidateQueries({ queryKey: ['admin', 'me', 'sessions'] })
    },
    onError: (err) => toast.error(getErrorMessage(err)),
  })

  const handlePasswordSubmit = (e: FormEvent) => {
    e.preventDefault()
    if (!currentPassword || newPassword.length < 8) {
      toast.error('请输入当前密码与至少 8 位的新密码')
      return
    }
    passwordMutation.mutate()
  }

  const copySecret = async (text: string) => {
    try {
      await navigator.clipboard.writeText(text)
      setCopiedSecret(true)
      toast.success('已复制密钥')
      window.setTimeout(() => setCopiedSecret(false), 1500)
    } catch {
      toast.error('复制失败')
    }
  }

  const sessions = sessionsQuery.data?.items ?? []
  const roleMeta = admin ? formatAdminRole(admin.role) : null

  return (
    <>
      <Sheet open={open} onOpenChange={onOpenChange}>
        <SheetContent className="flex flex-col sm:max-w-lg">
          <SheetHeader>
            <SheetTitle className="flex items-center gap-2">
              <ShieldCheck className="size-4 text-primary" />
              管理员账号安全
            </SheetTitle>
            <SheetDescription className="flex items-center gap-2">
              <span>{admin?.email || '当前登录管理员'}</span>
              {roleMeta ? (
                <Badge variant="outline" className={toneBadgeClass(roleMeta.tone)}>
                  {roleMeta.label}
                </Badge>
              ) : null}
            </SheetDescription>
          </SheetHeader>

          <div className="flex-1 space-y-6 overflow-y-auto px-4 py-2">
            <section className="space-y-3">
              <div className="flex items-center justify-between">
                <span className="text-sm font-medium">两步验证（TOTP）</span>
                <Badge
                  variant="outline"
                  className={toneBadgeClass(admin?.totpEnabled ? 'success' : 'secondary')}
                >
                  {admin?.totpEnabled ? '已开启' : '未开启'}
                </Badge>
              </div>

              {recoveryCodes ? (
                <div className="space-y-2 rounded-xl border border-amber-500/30 bg-amber-500/10 p-3 text-xs">
                  <div className="font-medium text-amber-700 dark:text-amber-400">
                    请立即保存备用恢复码（仅展示一次）
                  </div>
                  <div className="grid grid-cols-2 gap-1.5 font-mono text-foreground">
                    {recoveryCodes.map((c) => (
                      <span key={c}>{c}</span>
                    ))}
                  </div>
                </div>
              ) : null}

              {!admin?.totpEnabled ? (
                totpSetup ? (
                  <div className="space-y-3 rounded-xl bg-muted/40 p-3.5 text-xs">
                    <div className="text-muted-foreground">
                      在身份验证器（Google Authenticator / 1Password）中手动添加以下密钥：
                    </div>
                    <div className="flex items-center justify-between gap-2 rounded-lg bg-background px-3 py-2 font-mono text-xs">
                      <span className="truncate">{totpSetup.secret}</span>
                      <Button
                        type="button"
                        variant="ghost"
                        size="icon-xs"
                        onClick={() => void copySecret(totpSetup.secret)}
                      >
                        {copiedSecret ? (
                          <Check className="size-3.5 text-emerald-600" />
                        ) : (
                          <Copy className="size-3.5" />
                        )}
                      </Button>
                    </div>
                    <Input
                      placeholder="输入 6 位动态验证码完成绑定"
                      value={totpCode}
                      onChange={(e) => setTotpCode(e.target.value)}
                      className="font-mono"
                    />
                    <div className="flex items-center gap-2">
                      <Button
                        type="button"
                        size="sm"
                        disabled={enableTotpMutation.isPending || !totpCode.trim()}
                        onClick={() => enableTotpMutation.mutate()}
                      >
                        {enableTotpMutation.isPending ? (
                          <Loader2 className="size-3.5 animate-spin" />
                        ) : null}
                        确认开启
                      </Button>
                      <Button
                        type="button"
                        variant="outline"
                        size="sm"
                        onClick={() => setTotpSetup(null)}
                      >
                        取消
                      </Button>
                    </div>
                  </div>
                ) : (
                  <Button
                    type="button"
                    variant="outline"
                    size="sm"
                    disabled={setupTotpMutation.isPending}
                    onClick={() => setupTotpMutation.mutate()}
                  >
                    {setupTotpMutation.isPending ? (
                      <Loader2 className="size-3.5 animate-spin" />
                    ) : (
                      <KeyRound className="size-3.5" />
                    )}
                    开启两步验证
                  </Button>
                )
              ) : (
                <div className="space-y-2.5 rounded-xl bg-muted/40 p-3.5">
                  <Input
                    type="password"
                    placeholder="输入当前登录密码"
                    value={disablePwd}
                    onChange={(e) => setDisablePwd(e.target.value)}
                  />
                  <Input
                    placeholder="输入 6 位动态码或 8 位恢复码"
                    value={disableCode}
                    onChange={(e) => setDisableCode(e.target.value)}
                    className="font-mono"
                  />
                  <Button
                    type="button"
                    variant="destructive"
                    size="sm"
                    disabled={disableTotpMutation.isPending || !disablePwd || !disableCode.trim()}
                    onClick={() => disableTotpMutation.mutate()}
                  >
                    {disableTotpMutation.isPending ? (
                      <Loader2 className="size-3.5 animate-spin" />
                    ) : null}
                    关闭两步验证
                  </Button>
                </div>
              )}
            </section>

            <Separator />

            <section className="space-y-3">
              <div className="text-sm font-medium">修改登录密码</div>
              <form onSubmit={handlePasswordSubmit} className="space-y-3">
                <div className="space-y-1.5">
                  <Label htmlFor="admin-cur-pwd">当前密码</Label>
                  <Input
                    id="admin-cur-pwd"
                    type="password"
                    value={currentPassword}
                    onChange={(e) => setCurrentPassword(e.target.value)}
                    placeholder="输入当前密码"
                  />
                </div>
                <div className="space-y-1.5">
                  <Label htmlFor="admin-new-pwd">新密码（至少 8 位）</Label>
                  <Input
                    id="admin-new-pwd"
                    type="password"
                    value={newPassword}
                    onChange={(e) => setNewPassword(e.target.value)}
                    placeholder="输入新密码"
                  />
                </div>
                <Button type="submit" size="sm" disabled={passwordMutation.isPending}>
                  {passwordMutation.isPending ? (
                    <Loader2 className="size-3.5 animate-spin" />
                  ) : null}
                  更新密码
                </Button>
              </form>
            </section>

            <Separator />

            <section className="space-y-3">
              <div className="flex items-center justify-between">
                <span className="text-sm font-medium">活跃登录会话</span>
                <Button
                  type="button"
                  variant="ghost"
                  size="xs"
                  disabled={sessionsQuery.isFetching}
                  onClick={() => void sessionsQuery.refetch()}
                >
                  <RefreshCw
                    className={`size-3.5 ${sessionsQuery.isFetching ? 'animate-spin' : ''}`}
                  />
                  刷新
                </Button>
              </div>

              {sessions.length === 0 ? (
                <p className="rounded-xl bg-muted/40 px-3.5 py-3 text-xs text-muted-foreground">
                  暂无可展示的活跃会话记录。
                </p>
              ) : (
                <div className="space-y-2">
                  {sessions.map((s) => (
                    <div
                      key={s.id}
                      className="flex items-center justify-between gap-3 rounded-xl border border-border/70 px-3.5 py-2.5 text-xs"
                    >
                      <div className="min-w-0 space-y-0.5">
                        <div className="flex items-center gap-1.5">
                          <span className="truncate font-medium text-foreground">
                            {s.deviceName || '管理后台浏览器'}
                          </span>
                          {s.isCurrent ? (
                            <Badge variant="outline" className={toneBadgeClass('default')}>
                              当前会话
                            </Badge>
                          ) : null}
                        </div>
                        <div className="text-muted-foreground tabular-nums">
                          {s.ipAddress || '未知 IP'} · 最近活跃 {formatDateTime(s.lastSeenAt)}
                        </div>
                      </div>
                      {!s.isCurrent ? (
                        <Button
                          type="button"
                          variant="ghost"
                          size="xs"
                          className="shrink-0 text-destructive hover:text-destructive"
                          onClick={() => setRevokeTarget(s)}
                        >
                          <LogOut className="size-3.5" />
                          下线
                        </Button>
                      ) : null}
                    </div>
                  ))}
                </div>
              )}
            </section>
          </div>
        </SheetContent>
      </Sheet>

      <ConfirmDialog
        open={Boolean(revokeTarget)}
        onOpenChange={(v) => {
          if (!v) setRevokeTarget(null)
        }}
        title="下线该管理会话"
        description={`确认下线「${revokeTarget?.deviceName || '管理后台浏览器'}」（${revokeTarget?.ipAddress || '未知 IP'}）？该会话所持令牌将立即失效。`}
        confirmLabel="确认下线"
        loading={revokeSessionMutation.isPending}
        onConfirm={() => {
          if (revokeTarget) {
            revokeSessionMutation.mutate(revokeTarget.id)
          }
        }}
      />
    </>
  )
}
