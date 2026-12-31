import { useEffect, useState } from 'react'
import { Controller, useForm, useWatch } from 'react-hook-form'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Eye, EyeOff, Loader2, Save, ShieldCheck } from 'lucide-react'
import { toast } from 'sonner'
import { FormField } from '@/components/common/form-field'
import { StatusBadge } from '@/components/common/status-badge'
import { Button } from '@/components/ui/button'
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { Skeleton } from '@/components/ui/skeleton'
import { Switch } from '@/components/ui/switch'
import { adminApi } from '@/lib/api/admin'
import { getErrorMessage } from '@/lib/api/error-map'
import { queryKeys } from '@/lib/api/query-keys'
import type { AuthSecuritySettingsView } from '@/lib/types/admin'
import { useAuth } from '@/stores/auth-context'

interface AuthSecurityFormValues {
  registrationEnabled: boolean
  blockDisposableEmails: boolean
  turnstileEnabled: boolean
  turnstileSiteKey: string
  turnstileSecretKey: string
  clearTurnstileSecretKey: boolean
  turnstileAllowedHostnames: string
}

function toDefaults(data?: AuthSecuritySettingsView): AuthSecurityFormValues {
  return {
    registrationEnabled: data?.registrationEnabled ?? true,
    blockDisposableEmails: data?.blockDisposableEmails ?? true,
    turnstileEnabled: data?.turnstileEnabled ?? false,
    turnstileSiteKey: data?.turnstileSiteKey ?? '',
    turnstileSecretKey: '',
    clearTurnstileSecretKey: false,
    turnstileAllowedHostnames: (data?.turnstileAllowedHostnames ?? []).join(', '),
  }
}

export function AuthSecurityCard() {
  const queryClient = useQueryClient()
  const { canWrite } = useAuth()
  const [showSecret, setShowSecret] = useState(false)

  const query = useQuery({
    queryKey: queryKeys.settings.authSecurity,
    queryFn: () => adminApi.getAuthSecuritySettings(),
  })

  const form = useForm<AuthSecurityFormValues>({
    defaultValues: toDefaults(query.data),
  })

  useEffect(() => {
    if (query.data) {
      form.reset(toDefaults(query.data))
    }
  }, [query.data, form])

  const watchTurnstileEnabled = useWatch({
    control: form.control,
    name: 'turnstileEnabled',
  })

  const saveMutation = useMutation({
    mutationFn: (values: AuthSecurityFormValues) => {
      const hostnames = values.turnstileAllowedHostnames
        .split(/[,\s]+/)
        .map((s) => s.trim())
        .filter(Boolean)
      return adminApi.updateAuthSecuritySettings({
        registrationEnabled: values.registrationEnabled,
        blockDisposableEmails: values.blockDisposableEmails,
        turnstileEnabled: values.turnstileEnabled,
        turnstileSiteKey: values.turnstileSiteKey.trim(),
        turnstileSecretKey: values.turnstileSecretKey.trim() || undefined,
        clearTurnstileSecretKey: values.clearTurnstileSecretKey || undefined,
        turnstileAllowedHostnames: hostnames,
      })
    },
    onSuccess: (updated) => {
      queryClient.setQueryData(queryKeys.settings.authSecurity, updated)
      form.reset(toDefaults(updated))
      toast.success('注册防刷与 Turnstile 配置已保存并热生效')
    },
    onError: (err) => toast.error(getErrorMessage(err)),
  })

  const serverData = query.data

  return (
    <Card>
      <CardHeader className="flex flex-row items-start justify-between gap-4 pb-3">
        <div className="space-y-1">
          <CardTitle className="flex items-center gap-2">
            <ShieldCheck className="size-4 text-(--accent-text)" strokeWidth={1.75} />
            注册安全与防刷（Cloudflare Turnstile）
            {serverData?.turnstileEnabled ? (
              <StatusBadge label="Turnstile 已启用" tone="success" />
            ) : (
              <StatusBadge label="未启用人机校验" tone="outline" />
            )}
          </CardTitle>
          <CardDescription>
            配置公开注册开关、一次性邮箱拦截与 Cloudflare Turnstile 密钥（AES-GCM 加密存库，Web / 桌面端 / App 四端实时热生效）。
          </CardDescription>
        </div>
        {canWrite ? (
          <Button
            type="submit"
            form="auth-security-form"
            size="sm"
            disabled={saveMutation.isPending || query.isLoading || !form.formState.isDirty}
          >
            {saveMutation.isPending ? (
              <Loader2 className="size-3.5 animate-spin" />
            ) : (
              <Save className="size-3.5" strokeWidth={1.75} />
            )}
            保存防刷配置
          </Button>
        ) : null}
      </CardHeader>

      <CardContent>
        {query.isLoading ? (
          <div className="space-y-3">
            <Skeleton className="h-12 w-full rounded-[12px]" />
            <Skeleton className="h-12 w-full rounded-[12px]" />
          </div>
        ) : (
          <form
            id="auth-security-form"
            onSubmit={form.handleSubmit((data) => saveMutation.mutate(data))}
            className="space-y-4"
            noValidate
          >
            <div className="divide-y divide-(--separator)/70 overflow-hidden rounded-[14px] bg-(--bg-grouped)">
              <div className="flex items-center justify-between gap-4 px-4 py-3">
                <div>
                  <Label htmlFor="auth-reg-enabled" className="text-[13px] font-medium">
                    开放公开注册
                  </Label>
                  <p className="text-xs text-muted-foreground">
                    关闭后新用户将无法自助注册，已有用户登录不受影响。
                  </p>
                </div>
                <Controller
                  control={form.control}
                  name="registrationEnabled"
                  render={({ field }) => (
                    <Switch
                      id="auth-reg-enabled"
                      checked={field.value}
                      disabled={!canWrite}
                      onCheckedChange={field.onChange}
                    />
                  )}
                />
              </div>

              <div className="flex items-center justify-between gap-4 px-4 py-3">
                <div>
                  <Label htmlFor="auth-block-disposable" className="text-[13px] font-medium">
                    拦截一次性临时邮箱
                  </Label>
                  <p className="text-xs text-muted-foreground">
                    自动拒绝常见临时邮箱域名，并结合 IP 分/时/天、网段与邮箱别名归一化限流防刷。
                  </p>
                </div>
                <Controller
                  control={form.control}
                  name="blockDisposableEmails"
                  render={({ field }) => (
                    <Switch
                      id="auth-block-disposable"
                      checked={field.value}
                      disabled={!canWrite}
                      onCheckedChange={field.onChange}
                    />
                  )}
                />
              </div>

              <div className="flex items-center justify-between gap-4 px-4 py-3">
                <div>
                  <Label htmlFor="auth-turnstile-enabled" className="text-[13px] font-medium">
                    启用 Cloudflare Turnstile 人机校验
                  </Label>
                  <p className="text-xs text-muted-foreground">
                    Web 原生内嵌 Widget，桌面端与 App 通过托管验证页在系统 WebView 中完成校验。
                  </p>
                </div>
                <Controller
                  control={form.control}
                  name="turnstileEnabled"
                  render={({ field }) => (
                    <Switch
                      id="auth-turnstile-enabled"
                      checked={field.value}
                      disabled={!canWrite}
                      onCheckedChange={field.onChange}
                    />
                  )}
                />
              </div>
            </div>

            {watchTurnstileEnabled || serverData?.turnstileSiteKey || serverData?.hasTurnstileSecretKey ? (
              <div className="grid gap-4 sm:grid-cols-2">
                <FormField
                  htmlFor="auth-turnstile-site-key"
                  label="Turnstile Site Key"
                  hint="公开站点密钥，在 Cloudflare Turnstile 控制台获取"
                  required={watchTurnstileEnabled}
                >
                  <Input
                    id="auth-turnstile-site-key"
                    spellCheck={false}
                    className="font-mono text-xs"
                    placeholder="0x4AAAAAAA..."
                    disabled={!canWrite}
                    {...form.register('turnstileSiteKey')}
                  />
                </FormField>

                <FormField
                  htmlFor="auth-turnstile-secret-key"
                  label="Turnstile Secret Key"
                  hint={
                    serverData?.hasTurnstileSecretKey
                      ? `已加密保存（${serverData.turnstileSecretKeyHint || '已配置'}），留空保持不变`
                      : '服务端 AES-GCM 加密保存，不回显明文'
                  }
                  required={watchTurnstileEnabled && !serverData?.hasTurnstileSecretKey}
                >
                  <div className="relative">
                    <Input
                      id="auth-turnstile-secret-key"
                      type={showSecret ? 'text' : 'password'}
                      autoComplete="off"
                      spellCheck={false}
                      className="pr-9 font-mono text-xs"
                      placeholder={serverData?.hasTurnstileSecretKey ? '输入新密钥以替换' : '0x4AAAAAAA...'}
                      disabled={!canWrite}
                      {...form.register('turnstileSecretKey')}
                    />
                    <button
                      type="button"
                      onClick={() => setShowSecret((v) => !v)}
                      aria-label={showSecret ? '隐藏密钥' : '显示密钥'}
                      className="absolute top-1/2 right-2 flex size-7 -translate-y-1/2 items-center justify-center rounded-md text-muted-foreground hover:text-foreground"
                    >
                      {showSecret ? <EyeOff className="size-3.5" /> : <Eye className="size-3.5" />}
                    </button>
                  </div>
                </FormField>

                <div className="sm:col-span-2">
                  <FormField
                    htmlFor="auth-turnstile-hostnames"
                    label="允许的验证域名白名单（可选，逗号分隔）"
                    hint="例如 yuki.maltese.app；留空则接受 Cloudflare 返回的任意合法域名"
                  >
                    <Input
                      id="auth-turnstile-hostnames"
                      spellCheck={false}
                      className="font-mono text-xs"
                      placeholder="yuki.maltese.app"
                      disabled={!canWrite}
                      {...form.register('turnstileAllowedHostnames')}
                    />
                  </FormField>
                </div>

                {serverData?.hasTurnstileSecretKey && canWrite ? (
                  <div className="flex items-center justify-between rounded-[12px] bg-(--bg-grouped) px-3.5 py-2.5 sm:col-span-2">
                    <Label htmlFor="auth-turnstile-clear-secret" className="text-xs text-muted-foreground">
                      清空当前已保存的 Turnstile Secret Key
                    </Label>
                    <Controller
                      control={form.control}
                      name="clearTurnstileSecretKey"
                      render={({ field }) => (
                        <Switch
                          id="auth-turnstile-clear-secret"
                          size="sm"
                          checked={field.value}
                          onCheckedChange={field.onChange}
                        />
                      )}
                    />
                  </div>
                ) : null}
              </div>
            ) : null}
          </form>
        )}
      </CardContent>
    </Card>
  )
}
