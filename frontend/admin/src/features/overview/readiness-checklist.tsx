import { Link } from 'react-router'
import { useQuery } from '@tanstack/react-query'
import { ArrowRight, CheckCircle2, Circle, Rocket } from 'lucide-react'
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card'
import { adminApi } from '@/lib/api/admin'
import { queryKeys } from '@/lib/api/query-keys'

interface CheckItem {
  id: string
  label: string
  hint: string
  done: boolean
  required: boolean
  to: string
}

export function ReadinessChecklist() {
  const providersQuery = useQuery({
    queryKey: queryKeys.catalog.providers,
    queryFn: () => adminApi.listProviders(),
    staleTime: 30_000,
  })
  const modelsQuery = useQuery({
    queryKey: queryKeys.catalog.models,
    queryFn: () => adminApi.listModels(),
    staleTime: 30_000,
  })
  const settingsQuery = useQuery({
    queryKey: queryKeys.settings.all,
    queryFn: () => adminApi.getSettings(),
    staleTime: 30_000,
  })
  const authSecQuery = useQuery({
    queryKey: queryKeys.settings.authSecurity,
    queryFn: () => adminApi.getAuthSecuritySettings(),
    staleTime: 30_000,
  })
  const smtpQuery = useQuery({
    queryKey: queryKeys.settings.smtp,
    queryFn: () => adminApi.getSmtpSettings(),
    staleTime: 30_000,
  })

  if (
    providersQuery.isLoading ||
    modelsQuery.isLoading ||
    settingsQuery.isLoading ||
    !settingsQuery.data?.settings
  ) {
    return null
  }

  const providers = providersQuery.data?.items ?? []
  const models = modelsQuery.data?.items ?? []
  const settings = settingsQuery.data.settings

  const enabledChatIds = new Set(
    models.filter((m) => m.modelType === 'chat' && m.enabled).map((m) => m.modelId),
  )
  const enabledEmbIds = new Set(
    models.filter((m) => m.modelType === 'embedding' && m.enabled).map((m) => m.modelId),
  )
  const hasSearch = providers.some((p) => p.category === 'search' && p.enabled && p.hasApiKey)
  const hasSecurity = Boolean(authSecQuery.data?.turnstileEnabled || smtpQuery.data?.smtpConfigured)

  const items: CheckItem[] = [
    {
      id: 'chat-model',
      label: '配置并启用对话模型',
      hint: '添加 LLM 服务商与对话模型（自动绑定默认角色槽位）',
      done: Boolean(settings.defaultModel && enabledChatIds.has(settings.defaultModel)),
      required: true,
      to: '/providers?tab=models',
    },
    {
      id: 'embedding-model',
      label: '配置记忆向量模型',
      hint: '用于长期记忆语义召回与归档检索',
      done: Boolean(settings.embeddingModel && enabledEmbIds.has(settings.embeddingModel)),
      required: true,
      to: '/providers?tab=models',
    },
    {
      id: 'search',
      label: '配置联网搜索（Tavily）',
      hint: '可选：启用后助手可检索实时网页信息',
      done: hasSearch,
      required: false,
      to: '/providers?tab=search',
    },
    {
      id: 'auth-guard',
      label: '配置注册防刷或 SMTP 发信',
      hint: '可选：开启 Cloudflare Turnstile 与邮箱验证 / 找回密码',
      done: hasSecurity,
      required: false,
      to: '/settings',
    },
  ]

  const allDone = items.every((i) => i.done)
  if (allDone) return null

  const doneCount = items.filter((i) => i.done).length

  return (
    <Card>
      <CardHeader className="flex flex-row items-center justify-between gap-2 pb-3">
        <CardTitle className="flex items-center gap-2 text-[14px]">
          <Rocket className="size-4 text-(--accent-text)" strokeWidth={1.75} />
          开箱就绪检查
          <span className="rounded-full bg-(--fill-2) px-2 py-0.5 text-[11px] font-medium tabular-nums text-muted-foreground">
            {doneCount} / {items.length}
          </span>
        </CardTitle>
      </CardHeader>
      <CardContent>
        <div className="grid gap-2.5 sm:grid-cols-2 lg:grid-cols-4">
          {items.map((item) => (
            <Link
              key={item.id}
              to={item.to}
              className="group flex items-start gap-2.5 rounded-[12px] bg-(--bg-grouped) px-3.5 py-3 transition-colors hover:bg-(--fill-2)"
            >
              {item.done ? (
                <CheckCircle2
                  className="mt-0.5 size-4 shrink-0 text-(--status-success-fg)"
                  strokeWidth={2}
                />
              ) : (
                <Circle
                  className="mt-0.5 size-4 shrink-0 text-muted-foreground/70"
                  strokeWidth={1.75}
                />
              )}
              <div className="min-w-0 flex-1 space-y-0.5">
                <p className="flex items-center justify-between gap-1 text-xs font-medium text-foreground">
                  <span className="truncate">{item.label}</span>
                  {!item.done ? (
                    <ArrowRight className="size-3 shrink-0 text-muted-foreground transition-transform group-hover:translate-x-0.5" />
                  ) : null}
                </p>
                <p className="line-clamp-2 text-[11px] leading-snug text-muted-foreground">
                  {item.hint}
                </p>
              </div>
            </Link>
          ))}
        </div>
      </CardContent>
    </Card>
  )
}
