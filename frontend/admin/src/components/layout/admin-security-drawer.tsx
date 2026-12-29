import { useState } from 'react'
import type { FormEvent } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import {
  Check,
  Copy,
  Eye,
  EyeOff,
  KeyRound,
  Loader2,
  LogOut,
  RefreshCw,
  ShieldCheck,
} from 'lucide-react'
import { toast } from 'sonner'
import { ConfirmDialog } from '@/components/common/confirm-dialog'
import { FormField } from '@/components/common/form-field'
import { StatusBadge } from '@/components/common/status-badge'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Separator } from '@/components/ui/separator'
import {
  Sheet,
  SheetContent,
  SheetDescription,
  SheetHeader,
  SheetTitle,
} from '@/components/ui/sheet'
import { useClipboard } from '@/hooks/use-clipboard'
import { adminApi } from '@/lib/api/admin'
import { getErrorMessage } from '@/lib/api/error-map'
import { queryKeys } from '@/lib/api/query-keys'
import { formatAdminRole, formatDateTime } from '@/lib/formatters/labels'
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
  const roleMeta = admin ? formatAdminRole(admin.role) : null

  return (
    <Sheet open={open} onOpenChange={onOpenChange}>
      <SheetContent className="flex flex-col sm:max-w-lg">
        <SheetHeader>
          <SheetTitle className="flex items-center gap-2">
            <ShieldCheck className="size-4 text-(--accent-text)" strokeWidth={1.75} aria-hidden="true" />
            账号安全
          </SheetTitle>
          <SheetDescription className="flex flex-wrap items-center gap-2">
            <span>{admin?.email || '当前登录管理员'}</span>
            {roleMeta ? <StatusBadge label={roleMeta.label} tone={roleMeta.tone} /> : null}
          </SheetDescription>
        </SheetHeader>

        <div className="flex-1 space-y-6 overflow-y-auto px-5 py-4">
          <TotpSection admin={admin} onAdminUpdated={onAdminUpdated} />
          <Separator />
          <PasswordSection />
          <Separator />
          <ActiveSessionsSection enabled={open} />
        </div>
      </SheetContent>
    </Sheet>
  )
}

function TotpSection({
  admin,
  onAdminUpdated,
}: {
  admin: AdminAccountView | null
  onAdminUpdated: (patch: Partial<AdminAccountView>) => void
}) {
  const { copiedKey, copy } = useClipboard()
  const [totpSetup, setTotpSetup] = useState<TotpSetupView | null>(null)
  const [totpCode, setTotpCode] = useState('')
  const [recoveryCodes, setRecoveryCodes] = useState<string[] | null>(null)
  const [disablePwd, setDisablePwd] = useState('')
  const [disableCode, setDisableCode] = useState('')

  const setupMutation = useMutation({
    mutationFn: () => adminApi.setupMyTotp(),
    onSuccess: (res) => {
      setTotpSetup(res)
      setTotpCode('')
      setRecoveryCodes(null)
    },
    onError: (err) => toast.error(getErrorMessage(err)),
  })

  const enableMutation = useMutation({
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

  const disableMutation = useMutation({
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

  return (
    <section className="space-y-3" aria-labelledby="security-totp-heading">
      <div className="flex items-center justify-between">
        <h2 id="security-totp-heading" className="text-[14px] font-semibold">
          两步验证（TOTP）
        </h2>
        <StatusBadge
          label={admin?.totpEnabled ? '已开启' : '未开启'}
          tone={admin?.totpEnabled ? 'success' : 'secondary'}
        />
      </div>

      {recoveryCodes ? (
        <div
          role="status"
          className="space-y-2 rounded-[12px] border border-(--status-warning-fg)/25 bg-(--status-warning-bg) p-3.5 text-xs"
        >
          <div className="font-semibold text-(--status-warning-fg)">
            请立即保存备用恢复码（仅展示一次）
          </div>
          <div className="grid grid-cols-2 gap-1.5 font-mono text-foreground">
            {recoveryCodes.map((code) => (
              <span key={code}>{code}</span>
            ))}
          </div>
        </div>
      ) : null}

      {!admin?.totpEnabled ? (
        totpSetup ? (
          <form
            onSubmit={(e) => {
              e.preventDefault()
              if (totpCode.trim()) enableMutation.mutate()
            }}
            className="space-y-3 rounded-[14px] bg-(--fill-2) p-3.5 text-xs"
          >
            <p className="text-muted-foreground">
              在身份验证器（Apple 密码 / 1Password / Google Authenticator）中添加以下密钥：
            </p>
            <div className="flex items-center justify-between gap-2 rounded-[10px] bg-card px-3 py-2 font-mono text-xs">
              <span className="truncate">{totpSetup.secret}</span>
              <Button
                type="button"
                variant="ghost"
                size="icon-xs"
                aria-label="复制两步验证密钥"
                onClick={() =>
                  void copy(totpSetup.secret, { key: 'totp-secret', successMessage: '已复制密钥' })
                }
              >
                {copiedKey === 'totp-secret' ? (
                  <Check className="size-3.5 text-(--status-success-fg)" />
                ) : (
                  <Copy className="size-3.5" />
                )}
              </Button>
            </div>
            <FormField htmlFor="totp-enable-code" label="6 位动态验证码" required>
              <Input
                id="totp-enable-code"
                name="totpCode"
                type="text"
                inputMode="numeric"
                autoComplete="one-time-code"
                spellCheck={false}
                required
                placeholder="输入 6 位动态码"
                value={totpCode}
                onChange={(e) => setTotpCode(e.target.value)}
                className="bg-card font-mono"
              />
            </FormField>
            <div className="flex items-center gap-2">
              <Button type="submit" size="sm" disabled={enableMutation.isPending}>
                {enableMutation.isPending ? <Loader2 className="size-3.5 animate-spin" /> : null}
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
          </form>
        ) : (
          <Button
            type="button"
            variant="tinted"
            size="sm"
            disabled={setupMutation.isPending}
            onClick={() => setupMutation.mutate()}
          >
            {setupMutation.isPending ? (
              <Loader2 className="size-3.5 animate-spin" />
            ) : (
              <KeyRound className="size-3.5" strokeWidth={1.75} />
            )}
            开启两步验证
          </Button>
        )
      ) : (
        <form
          onSubmit={(e) => {
            e.preventDefault()
            if (disablePwd && disableCode.trim()) disableMutation.mutate()
          }}
          className="space-y-3 rounded-[14px] bg-(--fill-2) p-3.5"
        >
          <FormField htmlFor="totp-disable-pwd" label="当前登录密码" required>
            <Input
              id="totp-disable-pwd"
              name="currentPassword"
              type="password"
              autoComplete="current-password"
              required
              placeholder="输入当前登录密码"
              value={disablePwd}
              onChange={(e) => setDisablePwd(e.target.value)}
              className="bg-card"
            />
          </FormField>
          <FormField htmlFor="totp-disable-code" label="动态验证码或恢复码" required>
            <Input
              id="totp-disable-code"
              name="totpDisableCode"
              type="text"
              inputMode="numeric"
              autoComplete="one-time-code"
              spellCheck={false}
              required
              placeholder="6 位动态码或 8 位恢复码"
              value={disableCode}
              onChange={(e) => setDisableCode(e.target.value)}
              className="bg-card font-mono"
            />
          </FormField>
          <Button type="submit" variant="destructive" size="sm" disabled={disableMutation.isPending}>
            {disableMutation.isPending ? <Loader2 className="size-3.5 animate-spin" /> : null}
            关闭两步验证
          </Button>
        </form>
      )}
    </section>
  )
}

function PasswordSection() {
  const queryClient = useQueryClient()
  const [currentPassword, setCurrentPassword] = useState('')
  const [newPassword, setNewPassword] = useState('')
  const [showNewPassword, setShowNewPassword] = useState(false)
  const [fieldError, setFieldError] = useState('')

  const passwordMutation = useMutation({
    mutationFn: () => adminApi.changeMyPassword(currentPassword, newPassword),
    onSuccess: () => {
      toast.success('密码已更新，其他设备会话已自动下线')
      setCurrentPassword('')
      setNewPassword('')
      setFieldError('')
      void queryClient.invalidateQueries({ queryKey: queryKeys.me.sessions })
    },
    onError: (err) => toast.error(getErrorMessage(err)),
  })

  const handleSubmit = (e: FormEvent) => {
    e.preventDefault()
    if (!currentPassword) {
      setFieldError('请输入当前登录密码')
      return
    }
    if (newPassword.length < 8) {
      setFieldError('新密码长度至少为 8 位')
      return
    }
    setFieldError('')
    passwordMutation.mutate()
  }

  return (
    <section className="space-y-3" aria-labelledby="security-password-heading">
      <h2 id="security-password-heading" className="text-[14px] font-semibold">
        修改登录密码
      </h2>
      <form onSubmit={handleSubmit} className="space-y-3" noValidate>
        <FormField htmlFor="admin-cur-pwd" label="当前密码" required>
          <Input
            id="admin-cur-pwd"
            name="currentPassword"
            type="password"
            autoComplete="current-password"
            required
            value={currentPassword}
            onChange={(e) => {
              setCurrentPassword(e.target.value)
              if (fieldError) setFieldError('')
            }}
            placeholder="输入当前密码"
          />
        </FormField>
        <FormField
          htmlFor="admin-new-pwd"
          label="新密码"
          hint="至少 8 位字符，修改后其他设备会话将立即失效"
          error={fieldError || undefined}
          required
        >
          <div className="relative">
            <Input
              id="admin-new-pwd"
              name="newPassword"
              type={showNewPassword ? 'text' : 'password'}
              autoComplete="new-password"
              minLength={8}
              required
              aria-invalid={Boolean(fieldError)}
              value={newPassword}
              onChange={(e) => {
                setNewPassword(e.target.value)
                if (fieldError) setFieldError('')
              }}
              placeholder="输入至少 8 位新密码"
              className="pr-10"
            />
            <button
              type="button"
              aria-pressed={showNewPassword}
              aria-label={showNewPassword ? '隐藏新密码' : '显示新密码'}
              onClick={() => setShowNewPassword((v) => !v)}
              className="absolute top-1/2 right-2.5 flex size-7 -translate-y-1/2 items-center justify-center rounded-md text-muted-foreground hover:text-foreground"
            >
              {showNewPassword ? <EyeOff className="size-4" /> : <Eye className="size-4" />}
            </button>
          </div>
        </FormField>
        <Button type="submit" size="sm" disabled={passwordMutation.isPending}>
          {passwordMutation.isPending ? <Loader2 className="size-3.5 animate-spin" /> : null}
          更新密码
        </Button>
      </form>
    </section>
  )
}

function ActiveSessionsSection({ enabled }: { enabled: boolean }) {
  const queryClient = useQueryClient()
  const [revokeTarget, setRevokeTarget] = useState<AdminSessionView | null>(null)

  const sessionsQuery = useQuery({
    queryKey: queryKeys.me.sessions,
    queryFn: () => adminApi.listMySessions(),
    enabled,
  })

  const revokeMutation = useMutation({
    mutationFn: (sessionId: string) => adminApi.revokeMySession(sessionId),
    onSuccess: () => {
      toast.success('已强制下线该管理会话')
      setRevokeTarget(null)
      void queryClient.invalidateQueries({ queryKey: queryKeys.me.sessions })
    },
    onError: (err) => toast.error(getErrorMessage(err)),
  })

  const sessions = sessionsQuery.data?.items ?? []

  return (
    <section className="space-y-3" aria-labelledby="security-sessions-heading">
      <div className="flex items-center justify-between">
        <h2 id="security-sessions-heading" className="text-[14px] font-semibold">
          活跃登录会话
        </h2>
        <Button
          type="button"
          variant="ghost"
          size="xs"
          disabled={sessionsQuery.isFetching}
          onClick={() => void sessionsQuery.refetch()}
        >
          <RefreshCw className={`size-3.5 ${sessionsQuery.isFetching ? 'animate-spin' : ''}`} />
          刷新
        </Button>
      </div>

      {sessions.length === 0 ? (
        <p className="rounded-[12px] bg-(--fill-2) px-3.5 py-3 text-xs text-muted-foreground">
          暂无可展示的活跃会话记录。
        </p>
      ) : (
        <ul className="divide-y divide-border/60 overflow-hidden rounded-[14px] border border-border/70">
          {sessions.map((session) => (
            <li
              key={session.id}
              className="flex items-center justify-between gap-3 bg-card px-3.5 py-2.5 text-xs"
            >
              <div className="min-w-0 space-y-0.5">
                <div className="flex items-center gap-1.5">
                  <span className="truncate font-medium text-foreground">
                    {session.deviceName || '管理后台浏览器'}
                  </span>
                  {session.isCurrent ? <StatusBadge label="当前会话" tone="default" /> : null}
                </div>
                <div className="text-muted-foreground tabular-nums">
                  {session.ipAddress || '未知 IP'} · 最近活跃 {formatDateTime(session.lastSeenAt)}
                </div>
              </div>
              {!session.isCurrent ? (
                <Button
                  type="button"
                  variant="ghost"
                  size="xs"
                  aria-label={`下线会话 ${session.deviceName || session.ipAddress}`}
                  className="shrink-0 text-(--status-danger-fg) hover:bg-(--status-danger-bg)"
                  onClick={() => setRevokeTarget(session)}
                >
                  <LogOut className="size-3.5" strokeWidth={1.75} />
                  下线
                </Button>
              ) : null}
            </li>
          ))}
        </ul>
      )}

      <ConfirmDialog
        open={Boolean(revokeTarget)}
        onOpenChange={(v) => {
          if (!v) setRevokeTarget(null)
        }}
        title="下线该管理会话"
        description={`确认下线「${revokeTarget?.deviceName || '管理后台浏览器'}」（${revokeTarget?.ipAddress || '未知 IP'}）？该会话所持令牌将立即失效。`}
        confirmLabel="确认下线"
        loading={revokeMutation.isPending}
        onConfirm={() => {
          if (revokeTarget) revokeMutation.mutate(revokeTarget.id)
        }}
      />
    </section>
  )
}
