import { useEffect, useMemo } from 'react'
import { Controller, useForm, useWatch } from 'react-hook-form'
import { zodResolver } from '@hookform/resolvers/zod'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { AlertCircle, Loader2, RotateCcw, Save } from 'lucide-react'
import { toast } from 'sonner'
import { z } from 'zod'
import { FormField } from '@/components/common/form-field'
import { PageHeader } from '@/components/common/page-header'
import { QueryErrorCard } from '@/components/common/query-error-card'
import { ReadonlyNotice } from '@/components/common/readonly-notice'
import { StatusBadge } from '@/components/common/status-badge'
import { UnsavedChangesDialog } from '@/components/common/unsaved-changes-dialog'
import { Button } from '@/components/ui/button'
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card'
import { Input } from '@/components/ui/input'
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from '@/components/ui/select'
import { Skeleton } from '@/components/ui/skeleton'
import { useUnsavedGuard } from '@/hooks/use-unsaved-guard'
import { AuthSecurityCard } from '@/features/settings/auth-security-card'
import { SmtpEmailCard } from '@/features/settings/smtp-email-card'
import { adminApi } from '@/lib/api/admin'
import { getErrorMessage } from '@/lib/api/error-map'
import { queryKeys } from '@/lib/api/query-keys'
import { REASONING_EFFORT_OPTIONS } from '@/lib/formatters/labels'
import type { SystemSettingsMap } from '@/lib/types/admin'
import { useAuth } from '@/stores/auth-context'

const settingsSchema = z.object({
  defaultModel: z.string().trim().min(1, '请选择默认对话模型'),
  defaultReasoningEffort: z.string().min(1),
  reviewerModel: z.string().trim().min(1, '请选择高危审核模型'),
  reviewerReasoningEffort: z.string().min(1),
  compactModel: z.string().trim().min(1, '请选择上下文摘要模型'),
  compactReasoningEffort: z.string().min(1),
  embeddingModel: z.string().trim(),
  maxInputTokens: z.coerce.number().int().min(4096, '最大输入须 ≥ 4096').max(4_000_000),
  maxOutputTokens: z.coerce.number().int().min(256, '最大输出须 ≥ 256').max(1_000_000),
  compactPercent: z.coerce.number().int().min(1, '触发比例须在 1% 至 95% 之间').max(95, '触发比例须在 1% 至 95% 之间'),
  softStepWarn: z.coerce.number().int().min(1, '步数提醒阈值须 ≥ 1').max(5000),
  hardStepGrace: z.coerce.number().int().min(1, '宽限步数须 ≥ 1').max(1000),
  coalesceMs: z.coerce.number().int().min(0, '合并窗口不能为负数').max(10_000),
})

type SettingsFormInput = z.input<typeof settingsSchema>
type SettingsFormValues = z.output<typeof settingsSchema>

function toFormDefaults(s: SystemSettingsMap): SettingsFormInput {
  const normEffort = (val: string) => (val === 'off' ? 'none' : val || 'medium')
  return {
    defaultModel: s.defaultModel,
    defaultReasoningEffort: normEffort(s.defaultReasoningEffort),
    reviewerModel: s.reviewerModel,
    reviewerReasoningEffort: normEffort(s.reviewerReasoningEffort),
    compactModel: s.compactModel,
    compactReasoningEffort: normEffort(s.compactReasoningEffort),
    embeddingModel: s.embeddingModel,
    maxInputTokens: s.maxInputTokens,
    maxOutputTokens: s.maxOutputTokens,
    compactPercent: Math.round((s.compactRatio || 0.8) * 100),
    softStepWarn: s.softStepWarn,
    hardStepGrace: s.hardStepGrace,
    coalesceMs: s.coalesceMs,
  }
}

export function SettingsPage() {
  const queryClient = useQueryClient()
  const { canWrite, isReadOnly } = useAuth()

  const settingsQuery = useQuery({
    queryKey: queryKeys.settings.all,
    queryFn: () => adminApi.getSettings(),
  })

  const modelsQuery = useQuery({
    queryKey: queryKeys.catalog.models,
    queryFn: () => adminApi.listModels(),
  })

  const form = useForm<SettingsFormInput, unknown, SettingsFormValues>({
    resolver: zodResolver(settingsSchema),
  })

  const serverSettings = settingsQuery.data?.settings

  useEffect(() => {
    if (serverSettings) {
      form.reset(toFormDefaults(serverSettings))
    }
  }, [serverSettings, form])

  const isDirty = form.formState.isDirty && canWrite
  const blocker = useUnsavedGuard(isDirty)

  const watchedModels = useWatch({
    control: form.control,
    name: ['defaultModel', 'reviewerModel', 'compactModel', 'embeddingModel'],
  })

  const enabledChatModels = useMemo(
    () => (modelsQuery.data?.items ?? []).filter((m) => m.modelType === 'chat' && m.enabled),
    [modelsQuery.data],
  )
  const enabledEmbeddingModels = useMemo(
    () => (modelsQuery.data?.items ?? []).filter((m) => m.modelType === 'embedding' && m.enabled),
    [modelsQuery.data],
  )

  const chatModelOptions = useMemo(() => {
    const seen = new Set<string>()
    const list: Array<{ value: string; label: string }> = []
    for (const m of enabledChatModels) {
      if (seen.has(m.modelId)) continue
      seen.add(m.modelId)
      list.push({
        value: m.modelId,
        label: m.providerName ? `${m.displayName}（${m.providerName}）` : m.displayName,
      })
    }
    for (const v of [watchedModels[0], watchedModels[1], watchedModels[2]]) {
      if (v && !seen.has(v)) {
        seen.add(v)
        list.push({ value: v, label: `${v}（未在模型目录启用）` })
      }
    }
    return list
  }, [enabledChatModels, watchedModels])

  const embeddingModelOptions = useMemo(() => {
    const seen = new Set<string>()
    const list: Array<{ value: string; label: string }> = []
    for (const m of enabledEmbeddingModels) {
      if (seen.has(m.modelId)) continue
      seen.add(m.modelId)
      list.push({
        value: m.modelId,
        label: m.providerName ? `${m.displayName}（${m.providerName}）` : m.displayName,
      })
    }
    const emb = watchedModels[3]
    if (emb && !seen.has(emb)) {
      list.push({ value: emb, label: `${emb}（未在模型目录启用）` })
    }
    return list
  }, [enabledEmbeddingModels, watchedModels])

  const hasDisabledSelectedModel = useMemo(() => {
    if (!serverSettings || modelsQuery.isLoading) return false
    const chatIds = new Set(enabledChatModels.map((m) => m.modelId))
    const embIds = new Set(enabledEmbeddingModels.map((m) => m.modelId))
    return (
      [watchedModels[0], watchedModels[1], watchedModels[2]].some((v) => !v || !chatIds.has(v)) ||
      (enabledEmbeddingModels.length > 0 && (!watchedModels[3] || !embIds.has(watchedModels[3])))
    )
  }, [serverSettings, modelsQuery.isLoading, enabledChatModels, enabledEmbeddingModels, watchedModels])

  const saveMutation = useMutation({
    mutationFn: (values: SettingsFormValues) =>
      adminApi.updateSettings({
        defaultModel: values.defaultModel,
        defaultReasoningEffort: values.defaultReasoningEffort,
        reviewerModel: values.reviewerModel,
        reviewerReasoningEffort: values.reviewerReasoningEffort,
        compactModel: values.compactModel,
        compactReasoningEffort: values.compactReasoningEffort,
        embeddingModel: values.embeddingModel,
        maxInputTokens: values.maxInputTokens,
        maxOutputTokens: values.maxOutputTokens,
        compactRatio: Number((values.compactPercent / 100).toFixed(4)),
        softStepWarn: values.softStepWarn,
        hardStepGrace: values.hardStepGrace,
        coalesceMs: values.coalesceMs,
      }),
    onSuccess: (res) => {
      toast.success('系统参数已保存并实时热生效')
      if (res.settings) {
        form.reset(toFormDefaults(res.settings))
      }
      void queryClient.invalidateQueries({ queryKey: queryKeys.settings.all })
    },
    onError: (err) => toast.error(getErrorMessage(err)),
  })

  const applyEnabledDefaults = () => {
    const defaultChat = enabledChatModels.find((m) => m.isDefault)?.modelId ?? enabledChatModels[0]?.modelId
    const defaultEmb =
      enabledEmbeddingModels.find((m) => m.isDefault)?.modelId ?? enabledEmbeddingModels[0]?.modelId
    if (defaultChat) {
      form.setValue('defaultModel', defaultChat, { shouldDirty: true })
      form.setValue('reviewerModel', defaultChat, { shouldDirty: true })
      form.setValue('compactModel', defaultChat, { shouldDirty: true })
    }
    if (defaultEmb) {
      form.setValue('embeddingModel', defaultEmb, { shouldDirty: true })
    }
  }

  return (
    <div className="mx-auto max-w-5xl space-y-5">
      <PageHeader
        title="系统参数"
        badge={
          <StatusBadge
            label={isDirty ? '有未保存更改' : '已实时生效'}
            tone={isDirty ? 'warning' : 'success'}
          />
        }
        actions={
          canWrite ? (
            <>
              {isDirty && serverSettings ? (
                <Button
                  type="button"
                  variant="outline"
                  size="sm"
                  disabled={saveMutation.isPending}
                  onClick={() => form.reset(toFormDefaults(serverSettings))}
                >
                  <RotateCcw className="size-3.5" strokeWidth={1.75} />
                  放弃更改
                </Button>
              ) : null}
              <Button
                type="submit"
                form="system-settings-form"
                size="sm"
                disabled={!isDirty || saveMutation.isPending}
              >
                {saveMutation.isPending ? (
                  <Loader2 className="size-3.5 animate-spin" />
                ) : (
                  <Save className="size-3.5" strokeWidth={1.75} />
                )}
                保存更改
              </Button>
            </>
          ) : null
        }
      />

      {isReadOnly ? <ReadonlyNotice /> : null}

      {settingsQuery.isError ? (
        <QueryErrorCard error={settingsQuery.error} onRetry={() => void settingsQuery.refetch()} />
      ) : null}

      {settingsQuery.isLoading || !serverSettings ? (
        <div className="space-y-4">
          <Skeleton className="h-64 w-full rounded-[16px]" />
          <Skeleton className="h-36 w-full rounded-[16px]" />
        </div>
      ) : (
        <form
          id="system-settings-form"
          onSubmit={form.handleSubmit((data) => saveMutation.mutate(data))}
          className="space-y-4"
          noValidate
        >
          <Card>
            <CardHeader className="flex flex-row items-center justify-between gap-3 pb-2">
              <CardTitle>角色默认模型与思考深度</CardTitle>
              {canWrite && hasDisabledSelectedModel && enabledChatModels.length > 0 ? (
                <Button type="button" variant="tinted" size="sm" onClick={applyEnabledDefaults}>
                  一键切换为已启用模型
                </Button>
              ) : null}
            </CardHeader>
            <CardContent className="space-y-4">
              {hasDisabledSelectedModel ? (
                <div
                  role="status"
                  className="flex items-center gap-2 rounded-[12px] bg-(--status-warning-bg) px-3.5 py-2.5 text-xs font-medium text-(--status-warning-fg)"
                >
                  <AlertCircle className="size-4 shrink-0" strokeWidth={1.75} aria-hidden="true" />
                  <span>
                    {enabledChatModels.length === 0
                      ? '当前尚未启用任何对话模型，请先在「模型与服务商」添加并启用模型。'
                      : '部分角色模型尚未在「模型与服务商」中启用，请切换为已启用模型后保存。'}
                  </span>
                </div>
              ) : null}

              <div className="grid gap-4 sm:grid-cols-2">
                <FormField htmlFor="set-def-model" label="默认对话模型">
                  <Controller
                    control={form.control}
                    name="defaultModel"
                    render={({ field }) => (
                      <Select value={field.value} onValueChange={field.onChange} disabled={!canWrite}>
                        <SelectTrigger id="set-def-model">
                          <SelectValue />
                        </SelectTrigger>
                        <SelectContent>
                          {chatModelOptions.map((opt) => (
                            <SelectItem key={opt.value} value={opt.value}>
                              {opt.label}
                            </SelectItem>
                          ))}
                        </SelectContent>
                      </Select>
                    )}
                  />
                </FormField>
                <FormField htmlFor="set-def-effort" label="默认思考深度">
                  <Controller
                    control={form.control}
                    name="defaultReasoningEffort"
                    render={({ field }) => (
                      <Select value={field.value} onValueChange={field.onChange} disabled={!canWrite}>
                        <SelectTrigger id="set-def-effort">
                          <SelectValue />
                        </SelectTrigger>
                        <SelectContent>
                          {REASONING_EFFORT_OPTIONS.map((opt) => (
                            <SelectItem key={opt.value} value={opt.value}>
                              {opt.label}
                            </SelectItem>
                          ))}
                        </SelectContent>
                      </Select>
                    )}
                  />
                </FormField>
              </div>

              <div className="grid gap-4 sm:grid-cols-2">
                <FormField htmlFor="set-rev-model" label="高危操作审核模型">
                  <Controller
                    control={form.control}
                    name="reviewerModel"
                    render={({ field }) => (
                      <Select value={field.value} onValueChange={field.onChange} disabled={!canWrite}>
                        <SelectTrigger id="set-rev-model">
                          <SelectValue />
                        </SelectTrigger>
                        <SelectContent>
                          {chatModelOptions.map((opt) => (
                            <SelectItem key={opt.value} value={opt.value}>
                              {opt.label}
                            </SelectItem>
                          ))}
                        </SelectContent>
                      </Select>
                    )}
                  />
                </FormField>
                <FormField htmlFor="set-rev-effort" label="审核思考深度">
                  <Controller
                    control={form.control}
                    name="reviewerReasoningEffort"
                    render={({ field }) => (
                      <Select value={field.value} onValueChange={field.onChange} disabled={!canWrite}>
                        <SelectTrigger id="set-rev-effort">
                          <SelectValue />
                        </SelectTrigger>
                        <SelectContent>
                          {REASONING_EFFORT_OPTIONS.map((opt) => (
                            <SelectItem key={opt.value} value={opt.value}>
                              {opt.label}
                            </SelectItem>
                          ))}
                        </SelectContent>
                      </Select>
                    )}
                  />
                </FormField>
              </div>

              <div className="grid gap-4 sm:grid-cols-2">
                <FormField htmlFor="set-cmp-model" label="上下文摘要模型">
                  <Controller
                    control={form.control}
                    name="compactModel"
                    render={({ field }) => (
                      <Select value={field.value} onValueChange={field.onChange} disabled={!canWrite}>
                        <SelectTrigger id="set-cmp-model">
                          <SelectValue />
                        </SelectTrigger>
                        <SelectContent>
                          {chatModelOptions.map((opt) => (
                            <SelectItem key={opt.value} value={opt.value}>
                              {opt.label}
                            </SelectItem>
                          ))}
                        </SelectContent>
                      </Select>
                    )}
                  />
                </FormField>
                <FormField htmlFor="set-cmp-effort" label="摘要思考深度">
                  <Controller
                    control={form.control}
                    name="compactReasoningEffort"
                    render={({ field }) => (
                      <Select value={field.value} onValueChange={field.onChange} disabled={!canWrite}>
                        <SelectTrigger id="set-cmp-effort">
                          <SelectValue />
                        </SelectTrigger>
                        <SelectContent>
                          {REASONING_EFFORT_OPTIONS.map((opt) => (
                            <SelectItem key={opt.value} value={opt.value}>
                              {opt.label}
                            </SelectItem>
                          ))}
                        </SelectContent>
                      </Select>
                    )}
                  />
                </FormField>
              </div>

              <div className="grid gap-4 sm:grid-cols-2">
                <FormField htmlFor="set-emb-model" label="记忆向量检索模型">
                  <Controller
                    control={form.control}
                    name="embeddingModel"
                    render={({ field }) => (
                      <Select value={field.value} onValueChange={field.onChange} disabled={!canWrite}>
                        <SelectTrigger id="set-emb-model">
                          <SelectValue />
                        </SelectTrigger>
                        <SelectContent>
                          {embeddingModelOptions.map((opt) => (
                            <SelectItem key={opt.value} value={opt.value}>
                              {opt.label}
                            </SelectItem>
                          ))}
                        </SelectContent>
                      </Select>
                    )}
                  />
                </FormField>
              </div>
            </CardContent>
          </Card>

          <Card>
            <CardHeader className="pb-2">
              <CardTitle>上下文容量与自动压缩</CardTitle>
            </CardHeader>
            <CardContent className="grid gap-4 sm:grid-cols-3">
              <FormField
                htmlFor="set-max-in"
                label="单次最大输入（Token）"
                error={form.formState.errors.maxInputTokens?.message}
              >
                <Input
                  id="set-max-in"
                  type="number"
                  disabled={!canWrite}
                  aria-invalid={Boolean(form.formState.errors.maxInputTokens)}
                  {...form.register('maxInputTokens')}
                />
              </FormField>
              <FormField
                htmlFor="set-max-out"
                label="单次最大输出（Token）"
                error={form.formState.errors.maxOutputTokens?.message}
              >
                <Input
                  id="set-max-out"
                  type="number"
                  disabled={!canWrite}
                  aria-invalid={Boolean(form.formState.errors.maxOutputTokens)}
                  {...form.register('maxOutputTokens')}
                />
              </FormField>
              <FormField
                htmlFor="set-compact-pct"
                label="自动压缩触发比例（%）"
                error={form.formState.errors.compactPercent?.message}
              >
                <Input
                  id="set-compact-pct"
                  type="number"
                  min={1}
                  max={95}
                  disabled={!canWrite}
                  aria-invalid={Boolean(form.formState.errors.compactPercent)}
                  {...form.register('compactPercent')}
                />
              </FormField>
            </CardContent>
          </Card>

          <Card>
            <CardHeader className="pb-2">
              <CardTitle>长对话运行保护</CardTitle>
            </CardHeader>
            <CardContent className="grid gap-4 sm:grid-cols-3">
              <FormField
                htmlFor="set-soft-warn"
                label="步数提醒阈值（步）"
                error={form.formState.errors.softStepWarn?.message}
              >
                <Input
                  id="set-soft-warn"
                  type="number"
                  min={1}
                  disabled={!canWrite}
                  aria-invalid={Boolean(form.formState.errors.softStepWarn)}
                  {...form.register('softStepWarn')}
                />
              </FormField>
              <FormField
                htmlFor="set-hard-grace"
                label="超步宽限上限（步）"
                error={form.formState.errors.hardStepGrace?.message}
              >
                <Input
                  id="set-hard-grace"
                  type="number"
                  min={1}
                  disabled={!canWrite}
                  aria-invalid={Boolean(form.formState.errors.hardStepGrace)}
                  {...form.register('hardStepGrace')}
                />
              </FormField>
              <FormField
                htmlFor="set-coalesce"
                label="连续消息合并窗口（毫秒）"
                error={form.formState.errors.coalesceMs?.message}
              >
                <Input
                  id="set-coalesce"
                  type="number"
                  min={0}
                  disabled={!canWrite}
                  aria-invalid={Boolean(form.formState.errors.coalesceMs)}
                  {...form.register('coalesceMs')}
                />
              </FormField>
            </CardContent>
          </Card>
        </form>
      )}

      <AuthSecurityCard />

      <SmtpEmailCard />

      <UnsavedChangesDialog blocker={blocker} />
    </div>
  )
}
