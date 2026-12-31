import { useEffect, useState } from 'react'
import { Controller, useForm, useWatch } from 'react-hook-form'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { CheckCircle2, Eye, EyeOff, Loader2, Mail, Save, Send, XCircle } from 'lucide-react'
import { toast } from 'sonner'
import { FormField } from '@/components/common/form-field'
import { StatusBadge } from '@/components/common/status-badge'
import { Button } from '@/components/ui/button'
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from '@/components/ui/select'
import { Skeleton } from '@/components/ui/skeleton'
import { Switch } from '@/components/ui/switch'
import { adminApi } from '@/lib/api/admin'
import { getErrorMessage } from '@/lib/api/error-map'
import { queryKeys } from '@/lib/api/query-keys'
import type { SmtpEncryption, SmtpSettingsView, SmtpTestResult } from '@/lib/types/admin'
import { useAuth } from '@/stores/auth-context'

interface SmtpFormValues {
  emailVerificationRequired: boolean
  smtpHost: string
  smtpPort: string
  smtpEncryption: SmtpEncryption
  smtpUsername: string
  smtpPassword: string
  clearSmtpPassword: boolean
  smtpFromAddress: string
  smtpFromName: string
}

function toDefaults(data?: SmtpSettingsView): SmtpFormValues {
  return {
    emailVerificationRequired: data?.emailVerificationRequired ?? false,
    smtpHost: data?.smtpHost ?? '',
    smtpPort: String(data?.smtpPort ?? 465),
    smtpEncryption: data?.smtpEncryption ?? 'ssl',
    smtpUsername: data?.smtpUsername ?? '',
    smtpPassword: '',
    clearSmtpPassword: false,
    smtpFromAddress: data?.smtpFromAddress ?? '',
    smtpFromName: data?.smtpFromName || 'Yuki',
  }
}

export function SmtpEmailCard() {
  const queryClient = useQueryClient()
  const { canWrite } = useAuth()
  const [showPassword, setShowPassword] = useState(false)
  const [testEmail, setTestEmail] = useState('')
  const [testResult, setTestResult] = useState<SmtpTestResult | null>(null)

  const query = useQuery({
    queryKey: queryKeys.settings.smtp,
    queryFn: () => adminApi.getSmtpSettings(),
  })

  const form = useForm<SmtpFormValues>({
    defaultValues: toDefaults(query.data),
  })

  useEffect(() => {
    if (query.data) {
      form.reset(toDefaults(query.data))
    }
  }, [query.data, form])

  const watchRequired = useWatch({
    control: form.control,
    name: 'emailVerificationRequired',
  })

  const saveMutation = useMutation({
    mutationFn: (values: SmtpFormValues) => {
      const parsedPort = Number.parseInt(values.smtpPort, 10)
      return adminApi.updateSmtpSettings({
        emailVerificationRequired: values.emailVerificationRequired,
        smtpHost: values.smtpHost.trim(),
        smtpPort: Number.isFinite(parsedPort) ? parsedPort : 465,
        smtpEncryption: values.smtpEncryption,
        smtpUsername: values.smtpUsername.trim(),
        smtpPassword: values.smtpPassword || undefined,
        clearSmtpPassword: values.clearSmtpPassword || undefined,
        smtpFromAddress: values.smtpFromAddress.trim(),
        smtpFromName: values.smtpFromName.trim() || 'Yuki',
      })
    },
    onSuccess: (updated) => {
      queryClient.setQueryData(queryKeys.settings.smtp, updated)
      form.reset(toDefaults(updated))
      setTestResult(null)
      toast.success('SMTP 与邮箱验证配置已保存并热生效')
    },
    onError: (err) => toast.error(getErrorMessage(err)),
  })

  const testMutation = useMutation({
    mutationFn: (to: string) => adminApi.testSmtpSettings(to),
    onSuccess: (res) => {
      setTestResult(res)
      if (res.ok) {
        toast.success(`测试邮件发送成功（${res.latencyMs}ms）`)
      } else {
        toast.error(`测试邮件发送失败：${res.message}`)
      }
    },
    onError: (err) => toast.error(getErrorMessage(err)),
  })

  const serverData = query.data

  const handleSendTest = () => {
    const clean = testEmail.trim()
    if (!clean || !clean.includes('@')) {
      toast.error('请输入有效的测试收件人邮箱')
      return
    }
    if (form.formState.isDirty) {
      toast.error('请先点击「保存邮件配置」，再发送测试邮件')
      return
    }
    testMutation.mutate(clean)
  }

  return (
    <Card>
      <CardHeader className="flex flex-row items-start justify-between gap-4 pb-3">
        <div className="space-y-1">
          <CardTitle className="flex items-center gap-2">
            <Mail className="size-4 text-(--accent-text)" strokeWidth={1.75} />
            邮箱验证与 SMTP 发信
            {serverData?.emailVerificationRequired && serverData?.smtpConfigured ? (
              <StatusBadge label="注册邮箱验证已启用" tone="success" />
            ) : serverData?.smtpConfigured ? (
              <StatusBadge label="SMTP 已配置（未开启验证）" tone="outline" />
            ) : (
              <StatusBadge label="未配置 SMTP" tone="outline" />
            )}
          </CardTitle>
          <CardDescription>
            配置 SMTP 发信服务器（密码 AES-GCM 加密存库），开启后新用户注册需先通过 6 位邮箱验证码校验；如同时开启 Turnstile，将在发送验证码前完成人机校验以防邮件轰炸。
          </CardDescription>
        </div>
        {canWrite ? (
          <Button
            type="submit"
            form="smtp-settings-form"
            size="sm"
            disabled={saveMutation.isPending || query.isLoading || !form.formState.isDirty}
          >
            {saveMutation.isPending ? (
              <Loader2 className="size-3.5 animate-spin" />
            ) : (
              <Save className="size-3.5" strokeWidth={1.75} />
            )}
            保存邮件配置
          </Button>
        ) : null}
      </CardHeader>

      <CardContent className="space-y-4">
        {query.isLoading ? (
          <div className="space-y-3">
            <Skeleton className="h-12 w-full rounded-[12px]" />
            <Skeleton className="h-24 w-full rounded-[12px]" />
          </div>
        ) : (
          <>
            <form
              id="smtp-settings-form"
              onSubmit={form.handleSubmit((data) => saveMutation.mutate(data))}
              className="space-y-4"
              noValidate
            >
              <div className="overflow-hidden rounded-[14px] bg-(--bg-grouped)">
                <div className="flex items-center justify-between gap-4 px-4 py-3">
                  <div>
                    <Label htmlFor="smtp-email-verify-req" className="text-[13px] font-medium">
                      注册时强制验证邮箱（6 位验证码）
                    </Label>
                    <p className="text-xs text-muted-foreground">
                      验证码 10 分钟有效、60 秒冷却、最多尝试 5 次，注册成功后自动标记账号邮箱为已验证。
                    </p>
                  </div>
                  <Controller
                    control={form.control}
                    name="emailVerificationRequired"
                    render={({ field }) => (
                      <Switch
                        id="smtp-email-verify-req"
                        checked={field.value}
                        disabled={!canWrite}
                        onCheckedChange={field.onChange}
                      />
                    )}
                  />
                </div>
              </div>

              <div className="grid gap-4 sm:grid-cols-3">
                <div className="sm:col-span-2">
                  <FormField
                    htmlFor="smtp-host"
                    label="SMTP 服务器地址"
                    required={watchRequired}
                    hint="例如 smtp.resend.com、smtp.qq.com、smtp.feishu.cn"
                  >
                    <Input
                      id="smtp-host"
                      spellCheck={false}
                      className="font-mono text-xs"
                      placeholder="smtp.example.com"
                      disabled={!canWrite}
                      {...form.register('smtpHost')}
                    />
                  </FormField>
                </div>

                <FormField htmlFor="smtp-port" label="端口" required={watchRequired}>
                  <Input
                    id="smtp-port"
                    type="number"
                    min={1}
                    max={65535}
                    className="font-mono text-xs"
                    placeholder="465"
                    disabled={!canWrite}
                    {...form.register('smtpPort')}
                  />
                </FormField>
              </div>

              <div className="grid gap-4 sm:grid-cols-3">
                <FormField htmlFor="smtp-encryption" label="加密方式">
                  <Controller
                    control={form.control}
                    name="smtpEncryption"
                    render={({ field }) => (
                      <Select
                        value={field.value}
                        onValueChange={(val) => {
                          field.onChange(val)
                          const curPort = form.getValues('smtpPort')
                          if (val === 'ssl' && (curPort === '587' || curPort === '25')) {
                            form.setValue('smtpPort', '465', { shouldDirty: true })
                          } else if (val === 'starttls' && (curPort === '465' || curPort === '25')) {
                            form.setValue('smtpPort', '587', { shouldDirty: true })
                          }
                        }}
                        disabled={!canWrite}
                      >
                        <SelectTrigger id="smtp-encryption">
                          <SelectValue />
                        </SelectTrigger>
                        <SelectContent>
                          <SelectItem value="ssl">SSL / TLS（推荐 465）</SelectItem>
                          <SelectItem value="starttls">STARTTLS（推荐 587）</SelectItem>
                          <SelectItem value="none">不加密（内网中继）</SelectItem>
                        </SelectContent>
                      </Select>
                    )}
                  />
                </FormField>

                <FormField htmlFor="smtp-username" label="SMTP 用户名">
                  <Input
                    id="smtp-username"
                    spellCheck={false}
                    autoComplete="off"
                    className="font-mono text-xs"
                    placeholder="resend / noreply@example.com"
                    disabled={!canWrite}
                    {...form.register('smtpUsername')}
                  />
                </FormField>

                <FormField
                  htmlFor="smtp-password"
                  label="SMTP 密码 / 授权码"
                  hint={
                    serverData?.hasSmtpPassword
                      ? `已加密保存（${serverData.smtpPasswordHint || '已配置'}），留空不变`
                      : '服务端 AES-GCM 加密存库'
                  }
                >
                  <div className="relative">
                    <Input
                      id="smtp-password"
                      type={showPassword ? 'text' : 'password'}
                      autoComplete="new-password"
                      spellCheck={false}
                      className="pr-9 font-mono text-xs"
                      placeholder={serverData?.hasSmtpPassword ? '输入新密码以替换' : '输入 SMTP 密码或授权码'}
                      disabled={!canWrite}
                      {...form.register('smtpPassword')}
                    />
                    <button
                      type="button"
                      onClick={() => setShowPassword((v) => !v)}
                      aria-label={showPassword ? '隐藏密码' : '显示密码'}
                      className="absolute top-1/2 right-2 flex size-7 -translate-y-1/2 items-center justify-center rounded-md text-muted-foreground hover:text-foreground"
                    >
                      {showPassword ? <EyeOff className="size-3.5" /> : <Eye className="size-3.5" />}
                    </button>
                  </div>
                </FormField>
              </div>

              <div className="grid gap-4 sm:grid-cols-2">
                <FormField
                  htmlFor="smtp-from-address"
                  label="发件人邮箱"
                  required={watchRequired}
                  hint="需与 SMTP 服务商允许的发信域名一致"
                >
                  <Input
                    id="smtp-from-address"
                    type="email"
                    spellCheck={false}
                    className="font-mono text-xs"
                    placeholder="noreply@maltese.app"
                    disabled={!canWrite}
                    {...form.register('smtpFromAddress')}
                  />
                </FormField>

                <FormField htmlFor="smtp-from-name" label="发件人显示名称">
                  <Input
                    id="smtp-from-name"
                    placeholder="Yuki"
                    disabled={!canWrite}
                    {...form.register('smtpFromName')}
                  />
                </FormField>
              </div>

              {serverData?.hasSmtpPassword && canWrite ? (
                <div className="flex items-center justify-between rounded-[12px] bg-(--bg-grouped) px-3.5 py-2.5">
                  <Label htmlFor="smtp-clear-password" className="text-xs text-muted-foreground">
                    清空当前已保存的 SMTP 密码
                  </Label>
                  <Controller
                    control={form.control}
                    name="clearSmtpPassword"
                    render={({ field }) => (
                      <Switch
                        id="smtp-clear-password"
                        size="sm"
                        checked={field.value}
                        onCheckedChange={field.onChange}
                      />
                    )}
                  />
                </div>
              ) : null}
            </form>

            {canWrite ? (
              <div className="space-y-2.5 rounded-[14px] border border-(--separator)/70 bg-(--bg-grouped)/60 p-3.5">
                <div className="flex flex-col gap-2 sm:flex-row sm:items-center">
                  <Input
                    type="email"
                    spellCheck={false}
                    placeholder="输入收件人邮箱，验证当前已保存的 SMTP 发信配置"
                    value={testEmail}
                    onChange={(e) => setTestEmail(e.target.value)}
                    disabled={testMutation.isPending || !serverData?.smtpConfigured}
                    className="h-9 text-xs sm:flex-1"
                  />
                  <Button
                    type="button"
                    variant="outline"
                    size="sm"
                    disabled={testMutation.isPending || !serverData?.smtpConfigured}
                    onClick={handleSendTest}
                  >
                    {testMutation.isPending ? (
                      <Loader2 className="size-3.5 animate-spin" />
                    ) : (
                      <Send className="size-3.5" strokeWidth={1.75} />
                    )}
                    发送测试邮件
                  </Button>
                </div>

                {testResult ? (
                  <div
                    role="status"
                    className={
                      testResult.ok
                        ? 'flex items-center gap-2 rounded-[10px] bg-(--status-success-bg) px-3 py-2 text-xs text-(--status-success-fg)'
                        : 'flex items-center gap-2 rounded-[10px] bg-(--status-danger-bg) px-3 py-2 text-xs text-(--status-danger-fg)'
                    }
                  >
                    {testResult.ok ? (
                      <CheckCircle2 className="size-3.5 shrink-0" />
                    ) : (
                      <XCircle className="size-3.5 shrink-0" />
                    )}
                    <span className="break-all">
                      {testResult.message}（{testResult.latencyMs}ms）
                    </span>
                  </div>
                ) : null}
              </div>
            ) : null}
          </>
        )}
      </CardContent>
    </Card>
  )
}
