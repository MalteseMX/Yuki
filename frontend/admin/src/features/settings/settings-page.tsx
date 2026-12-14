import { useMemo, useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { AlertCircle, RotateCcw, Save } from 'lucide-react'
import { toast } from 'sonner'
import { ConfirmDialog } from '@/components/common/confirm-dialog'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card'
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
import { adminApi } from '@/lib/api/admin'
import { getErrorMessage } from '@/lib/api/error-map'
import { REASONING_EFFORT_OPTIONS, toneBadgeClass } from '@/lib/formatters/labels'
import type { SystemSettingsMap } from '@/lib/types/admin'

interface SettingsDraft {
  defaultModel: string
  defaultReasoningEffort: string
  reviewerModel: string
  reviewerReasoningEffort: string
  curatorModel: string
  curatorReasoningEffort: string
  compactModel: string
  compactReasoningEffort: string
  summaryModel: string
  summaryReasoningEffort: string
  embeddingModel: string
  maxInputTokens: string
  maxOutputTokens: string
  compactPercent: string
  softStepWarn: string
  hardStepGrace: string
  coalesceMs: string
}

function toDraft(s: SystemSettingsMap): SettingsDraft {
  return {
    defaultModel: s.defaultModel,
    defaultReasoningEffort: s.defaultReasoningEffort,
    reviewerModel: s.reviewerModel,
    reviewerReasoningEffort: s.reviewerReasoningEffort,
    curatorModel: s.curatorModel,
    curatorReasoningEffort: s.curatorReasoningEffort,
    compactModel: s.compactModel,
    compactReasoningEffort: s.compactReasoningEffort,
    summaryModel: s.summaryModel,
    summaryReasoningEffort: s.summaryReasoningEffort,
    embeddingModel: s.embeddingModel,
    maxInputTokens: String(s.maxInputTokens),
    maxOutputTokens: String(s.maxOutputTokens),
    compactPercent: String(Math.round((s.compactRatio || 0.8) * 100)),
    softStepWarn: String(s.softStepWarn),
    hardStepGrace: String(s.hardStepGrace),
    coalesceMs: String(s.coalesceMs),
  }
}

export function SettingsPage() {
  const queryClient = useQueryClient()
  const [draft, setDraft] = useState<SettingsDraft | null>(null)
  const [confirmOpen, setConfirmOpen] = useState(false)

  const settingsQuery = useQuery({
    queryKey: ['admin', 'settings'],
    queryFn: () => adminApi.getSettings(),
  })

  const modelsQuery = useQuery({
    queryKey: ['admin', 'models'],
    queryFn: () => adminApi.listModels(),
  })

  const serverDraft = useMemo(
    () => (settingsQuery.data?.settings ? toDraft(settingsQuery.data.settings) : null),
    [settingsQuery.data],
  )

  const form = draft ?? serverDraft
  const isDirty = Boolean(draft && serverDraft && JSON.stringify(draft) !== JSON.stringify(serverDraft))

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
    const ensureValues = form
      ? [form.defaultModel, form.reviewerModel, form.curatorModel, form.compactModel, form.summaryModel]
      : []
    for (const v of ensureValues) {
      if (v && !seen.has(v)) {
        seen.add(v)
        list.push({ value: v, label: `${v}（未在模型目录启用）` })
      }
    }
    return list
  }, [enabledChatModels, form])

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
    if (form?.embeddingModel && !seen.has(form.embeddingModel)) {
      list.push({ value: form.embeddingModel, label: `${form.embeddingModel}（未在模型目录启用）` })
    }
    return list
  }, [enabledEmbeddingModels, form])

  const hasDisabledSelectedModel = useMemo(() => {
    if (!form || modelsQuery.isLoading) return false
    const chatIds = new Set(enabledChatModels.map((m) => m.modelId))
    const embIds = new Set(enabledEmbeddingModels.map((m) => m.modelId))
    const chatValues = [
      form.defaultModel,
      form.reviewerModel,
      form.curatorModel,
      form.compactModel,
      form.summaryModel,
    ]
    return (
      chatValues.some((v) => !v || !chatIds.has(v)) ||
      (enabledEmbeddingModels.length > 0 && (!form.embeddingModel || !embIds.has(form.embeddingModel)))
    )
  }, [form, modelsQuery.isLoading, enabledChatModels, enabledEmbeddingModels])

  const handleApplyEnabledDefaults = () => {
    if (!form) return
    const defaultChat =
      enabledChatModels.find((m) => m.isDefault)?.modelId ?? enabledChatModels[0]?.modelId ?? form.defaultModel
    const defaultEmb =
      enabledEmbeddingModels.find((m) => m.isDefault)?.modelId ??
      enabledEmbeddingModels[0]?.modelId ??
      form.embeddingModel
    patchForm({
      defaultModel: defaultChat,
      reviewerModel: defaultChat,
      curatorModel: defaultChat,
      compactModel: defaultChat,
      summaryModel: defaultChat,
      embeddingModel: defaultEmb,
    })
  }

  const saveMutation = useMutation({
    mutationFn: (payload: Partial<SystemSettingsMap>) => adminApi.updateSettings(payload),
    onSuccess: () => {
      toast.success('系统参数已保存并实时生效')
      setConfirmOpen(false)
      setDraft(null)
      void queryClient.invalidateQueries({ queryKey: ['admin', 'settings'] })
    },
    onError: (err) => toast.error(getErrorMessage(err)),
  })

  const patchForm = (patch: Partial<SettingsDraft>) => {
    if (!form) return
    setDraft({ ...form, ...patch })
  }

  const handleConfirmSave = () => {
    if (!form) return
    const maxInputTokens = Number.parseInt(form.maxInputTokens, 10)
    const maxOutputTokens = Number.parseInt(form.maxOutputTokens, 10)
    const compactPercent = Number.parseInt(form.compactPercent, 10)
    const softStepWarn = Number.parseInt(form.softStepWarn, 10)
    const hardStepGrace = Number.parseInt(form.hardStepGrace, 10)
    const coalesceMs = Number.parseInt(form.coalesceMs, 10)

    if (!Number.isFinite(compactPercent) || compactPercent < 1 || compactPercent > 95) {
      toast.error('自动压缩触发比例须在 1% 至 95% 之间')
      setConfirmOpen(false)
      return
    }
    saveMutation.mutate({
      defaultModel: form.defaultModel.trim(),
      defaultReasoningEffort: form.defaultReasoningEffort,
      reviewerModel: form.reviewerModel.trim(),
      reviewerReasoningEffort: form.reviewerReasoningEffort,
      curatorModel: form.curatorModel.trim(),
      curatorReasoningEffort: form.curatorReasoningEffort,
      compactModel: form.compactModel.trim(),
      compactReasoningEffort: form.compactReasoningEffort,
      summaryModel: form.summaryModel.trim(),
      summaryReasoningEffort: form.summaryReasoningEffort,
      embeddingModel: form.embeddingModel.trim(),
      maxInputTokens: Number.isFinite(maxInputTokens) ? maxInputTokens : 272_000,
      maxOutputTokens: Number.isFinite(maxOutputTokens) ? maxOutputTokens : 128_000,
      compactRatio: Number((compactPercent / 100).toFixed(4)),
      softStepWarn: Number.isFinite(softStepWarn) ? softStepWarn : 500,
      hardStepGrace: Number.isFinite(hardStepGrace) ? hardStepGrace : 50,
      coalesceMs: Number.isFinite(coalesceMs) ? coalesceMs : 800,
    })
  }

  return (
    <div className="mx-auto max-w-5xl space-y-5">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex items-center gap-2.5">
          <h2 className="text-lg font-semibold tracking-tight">系统参数</h2>
          <Badge variant="outline" className={toneBadgeClass(isDirty ? 'warning' : 'success')}>
            {isDirty ? '有未保存修改' : '已实时生效'}
          </Badge>
        </div>

        <div className="flex items-center gap-2">
          {isDirty ? (
            <Button
              type="button"
              variant="outline"
              size="sm"
              disabled={saveMutation.isPending}
              onClick={() => setDraft(null)}
            >
              <RotateCcw className="size-3.5" />
              恢复当前配置
            </Button>
          ) : null}
          <Button
            type="button"
            size="sm"
            disabled={!isDirty || saveMutation.isPending}
            onClick={() => setConfirmOpen(true)}
          >
            <Save className="size-3.5" />
            保存配置
          </Button>
        </div>
      </div>

      {settingsQuery.isError ? (
        <Card className="border-destructive/30">
          <CardContent className="flex items-center justify-between gap-4 py-4">
            <div className="flex items-center gap-2.5 text-sm text-destructive">
              <AlertCircle className="size-4 shrink-0" />
              <span>{getErrorMessage(settingsQuery.error)}</span>
            </div>
            <Button
              type="button"
              variant="outline"
              size="sm"
              onClick={() => void settingsQuery.refetch()}
            >
              重试
            </Button>
          </CardContent>
        </Card>
      ) : null}

      {settingsQuery.isLoading || !form ? (
        <div className="space-y-4">
          <Skeleton className="h-64 w-full rounded-2xl" />
          <Skeleton className="h-36 w-full rounded-2xl" />
        </div>
      ) : (
        <div className="space-y-4">
          <Card>
            <CardHeader className="flex flex-row items-center justify-between gap-3 pb-3">
              <CardTitle className="text-sm font-medium">角色默认模型与思考深度</CardTitle>
              {hasDisabledSelectedModel && enabledChatModels.length > 0 ? (
                <Button
                  type="button"
                  variant="outline"
                  size="sm"
                  onClick={handleApplyEnabledDefaults}
                >
                  全部切换为当前已启用模型
                </Button>
              ) : null}
            </CardHeader>
            <CardContent className="space-y-4">
              {hasDisabledSelectedModel ? (
                <div className="flex items-center gap-2 rounded-xl border border-amber-500/30 bg-amber-500/10 px-3.5 py-2.5 text-xs text-amber-800 dark:text-amber-300">
                  <AlertCircle className="size-4 shrink-0" />
                  <span>
                    {enabledChatModels.length === 0
                      ? '当前尚未启用任何对话模型，请先在「模型与服务」添加并启用模型。'
                      : '部分角色模型尚未在「模型与服务」中启用，请切换为已启用模型后保存生效。'}
                  </span>
                </div>
              ) : null}
              <ModelRoleRow
                modelLabel="默认对话模型"
                effortLabel="默认思考深度"
                modelValue={form.defaultModel}
                effortValue={form.defaultReasoningEffort}
                options={chatModelOptions}
                onModelChange={(v) => patchForm({ defaultModel: v })}
                onEffortChange={(v) => patchForm({ defaultReasoningEffort: v })}
              />
              <ModelRoleRow
                modelLabel="高危操作审核模型"
                effortLabel="审核思考深度"
                modelValue={form.reviewerModel}
                effortValue={form.reviewerReasoningEffort}
                options={chatModelOptions}
                onModelChange={(v) => patchForm({ reviewerModel: v })}
                onEffortChange={(v) => patchForm({ reviewerReasoningEffort: v })}
              />
              <ModelRoleRow
                modelLabel="记忆整理模型"
                effortLabel="记忆整理思考深度"
                modelValue={form.curatorModel}
                effortValue={form.curatorReasoningEffort}
                options={chatModelOptions}
                onModelChange={(v) => patchForm({ curatorModel: v })}
                onEffortChange={(v) => patchForm({ curatorReasoningEffort: v })}
              />
              <ModelRoleRow
                modelLabel="上下文摘要模型"
                effortLabel="摘要思考深度"
                modelValue={form.compactModel}
                effortValue={form.compactReasoningEffort}
                options={chatModelOptions}
                onModelChange={(v) => patchForm({ compactModel: v })}
                onEffortChange={(v) => patchForm({ compactReasoningEffort: v })}
              />
              <ModelRoleRow
                modelLabel="阶段摘要模型"
                effortLabel="阶段摘要思考深度"
                modelValue={form.summaryModel}
                effortValue={form.summaryReasoningEffort}
                options={chatModelOptions}
                onModelChange={(v) => patchForm({ summaryModel: v })}
                onEffortChange={(v) => patchForm({ summaryReasoningEffort: v })}
              />

              <div className="grid gap-4 sm:grid-cols-2">
                <div className="space-y-1.5">
                  <Label>记忆向量检索模型</Label>
                  <Select
                    value={form.embeddingModel}
                    onValueChange={(v) => {
                      if (v) patchForm({ embeddingModel: v })
                    }}
                  >
                    <SelectTrigger className="cursor-pointer">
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
                </div>
              </div>
            </CardContent>
          </Card>

          <Card>
            <CardHeader className="pb-3">
              <CardTitle className="text-sm font-medium">上下文容量与自动压缩</CardTitle>
            </CardHeader>
            <CardContent className="grid gap-4 sm:grid-cols-3">
              <div className="space-y-1.5">
                <Label htmlFor="set-max-in">单次最大输入（Token）</Label>
                <Input
                  id="set-max-in"
                  type="number"
                  min={1}
                  value={form.maxInputTokens}
                  onChange={(e) => patchForm({ maxInputTokens: e.target.value })}
                />
              </div>
              <div className="space-y-1.5">
                <Label htmlFor="set-max-out">单次最大输出（Token）</Label>
                <Input
                  id="set-max-out"
                  type="number"
                  min={1}
                  value={form.maxOutputTokens}
                  onChange={(e) => patchForm({ maxOutputTokens: e.target.value })}
                />
              </div>
              <div className="space-y-1.5">
                <Label htmlFor="set-compact-pct">自动压缩触发比例（%）</Label>
                <Input
                  id="set-compact-pct"
                  type="number"
                  min={1}
                  max={95}
                  value={form.compactPercent}
                  onChange={(e) => patchForm({ compactPercent: e.target.value })}
                />
              </div>
            </CardContent>
          </Card>

          <Card>
            <CardHeader className="pb-3">
              <CardTitle className="text-sm font-medium">长对话运行保护</CardTitle>
            </CardHeader>
            <CardContent className="grid gap-4 sm:grid-cols-3">
              <div className="space-y-1.5">
                <Label htmlFor="set-soft-warn">步数提醒阈值（步）</Label>
                <Input
                  id="set-soft-warn"
                  type="number"
                  min={1}
                  value={form.softStepWarn}
                  onChange={(e) => patchForm({ softStepWarn: e.target.value })}
                />
              </div>
              <div className="space-y-1.5">
                <Label htmlFor="set-hard-grace">超步宽限上限（步）</Label>
                <Input
                  id="set-hard-grace"
                  type="number"
                  min={1}
                  value={form.hardStepGrace}
                  onChange={(e) => patchForm({ hardStepGrace: e.target.value })}
                />
              </div>
              <div className="space-y-1.5">
                <Label htmlFor="set-coalesce">连续消息合并窗口（毫秒）</Label>
                <Input
                  id="set-coalesce"
                  type="number"
                  min={0}
                  value={form.coalesceMs}
                  onChange={(e) => patchForm({ coalesceMs: e.target.value })}
                />
              </div>
            </CardContent>
          </Card>
        </div>
      )}

      <ConfirmDialog
        open={confirmOpen}
        onOpenChange={setConfirmOpen}
        title="确认保存系统参数配置"
        description="保存后将立即热生效，影响新对话与后台任务的默认模型、思考深度及运行保护阈值。"
        confirmLabel="确认保存"
        loading={saveMutation.isPending}
        onConfirm={handleConfirmSave}
      />
    </div>
  )
}

function ModelRoleRow({
  modelLabel,
  effortLabel,
  modelValue,
  effortValue,
  options,
  onModelChange,
  onEffortChange,
}: {
  modelLabel: string
  effortLabel: string
  modelValue: string
  effortValue: string
  options: Array<{ value: string; label: string }>
  onModelChange: (v: string) => void
  onEffortChange: (v: string) => void
}) {
  return (
    <div className="grid gap-4 sm:grid-cols-2">
      <div className="space-y-1.5">
        <Label>{modelLabel}</Label>
        <Select
          value={modelValue}
          onValueChange={(v) => {
            if (v) onModelChange(v)
          }}
        >
          <SelectTrigger className="cursor-pointer">
            <SelectValue />
          </SelectTrigger>
          <SelectContent>
            {options.map((opt) => (
              <SelectItem key={opt.value} value={opt.value}>
                {opt.label}
              </SelectItem>
            ))}
          </SelectContent>
        </Select>
      </div>
      <div className="space-y-1.5">
        <Label>{effortLabel}</Label>
        <Select
          value={effortValue}
          onValueChange={(v) => {
            if (v) onEffortChange(v)
          }}
        >
          <SelectTrigger className="cursor-pointer">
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
      </div>
    </div>
  )
}
