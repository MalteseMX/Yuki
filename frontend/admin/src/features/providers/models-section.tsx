import { useEffect, useState } from 'react'
import { Controller, useForm, useWatch } from 'react-hook-form'
import { zodResolver } from '@hookform/resolvers/zod'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import { Loader2, Pencil, Plus, Sparkles, Trash2 } from 'lucide-react'
import { toast } from 'sonner'
import { ConfirmDialog } from '@/components/common/confirm-dialog'
import { EmptyState } from '@/components/common/empty-state'
import { FormField } from '@/components/common/form-field'
import { SegmentedControl } from '@/components/common/segmented-control'
import { StatusBadge } from '@/components/common/status-badge'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Card, CardContent } from '@/components/ui/card'
import {
  Sheet,
  SheetContent,
  SheetDescription,
  SheetFooter,
  SheetHeader,
  SheetTitle,
} from '@/components/ui/sheet'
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
import { queryKeys } from '@/lib/api/query-keys'
import {
  REASONING_EFFORT_OPTIONS,
  formatCompactNumber,
  formatModelType,
  formatReasoningEffort,
} from '@/lib/formatters/labels'
import type { ProviderModelType, ProviderModelView, ProviderView } from '@/lib/types/admin'
import { useAuth } from '@/stores/auth-context'

import { modelSchema, type ModelFormInput, type ModelFormValues } from './model-schema'

interface ModelsSectionProps {
  models: ProviderModelView[]
  llmProviders: ProviderView[]
  isLoading: boolean
}

function defaultsFor(editing: ProviderModelView | null, defaultProviderId: string): ModelFormInput {
  if (editing) {
    return {
      providerId: editing.providerId,
      modelId: editing.modelId,
      displayName: editing.displayName,
      modelType: editing.modelType,
      maxInputTokens: editing.maxInputTokens,
      maxOutputTokens: editing.maxOutputTokens,
      embeddingDimensions: editing.embeddingDimensions || 1536,
      supportsReasoning: editing.supportsReasoning,
      supportsVision: editing.supportsVision,
      defaultReasoningEffort:
        editing.defaultReasoningEffort === 'off' ? 'none' : editing.defaultReasoningEffort || 'medium',
      isDefault: editing.isDefault,
      enabled: editing.enabled,
      sortOrder: editing.sortOrder,
    }
  }
  return {
    providerId: defaultProviderId,
    modelId: '',
    displayName: '',
    modelType: 'chat',
    maxInputTokens: 272_000,
    maxOutputTokens: 128_000,
    embeddingDimensions: 1536,
    supportsReasoning: true,
    supportsVision: true,
    defaultReasoningEffort: 'medium',
    isDefault: false,
    enabled: true,
    sortOrder: 50,
  }
}

export function ModelsSection({ models, llmProviders, isLoading }: ModelsSectionProps) {
  const queryClient = useQueryClient()
  const { canWrite } = useAuth()
  const [typeFilter, setTypeFilter] = useState<'all' | ProviderModelType>('all')
  const [dialogOpen, setDialogOpen] = useState(false)
  const [editing, setEditing] = useState<ProviderModelView | null>(null)
  const [deleteTarget, setDeleteTarget] = useState<ProviderModelView | null>(null)

  const defaultProviderId = llmProviders[0]?.id ?? ''

  const form = useForm<ModelFormInput, unknown, ModelFormValues>({
    resolver: zodResolver(modelSchema),
    defaultValues: defaultsFor(null, defaultProviderId),
  })

  const watchType = useWatch({ control: form.control, name: 'modelType' })

  useEffect(() => {
    if (dialogOpen) {
      form.reset(defaultsFor(editing, defaultProviderId))
    }
  }, [dialogOpen, editing, defaultProviderId, form])

  const saveMutation = useMutation({
    mutationFn: (values: ModelFormValues) => {
      const payload: ModelFormValues =
        values.modelType === 'embedding'
          ? {
              ...values,
              maxInputTokens: values.maxInputTokens > 0 ? values.maxInputTokens : 8191,
              maxOutputTokens: 0,
              supportsReasoning: false,
              supportsVision: false,
              defaultReasoningEffort: 'none',
            }
          : {
              ...values,
              embeddingDimensions: 0,
            }
      return editing ? adminApi.updateModel(editing.id, payload) : adminApi.createModel(payload)
    },
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: queryKeys.catalog.models })
      void queryClient.invalidateQueries({ queryKey: queryKeys.catalog.providers })
      toast.success(editing ? '已更新模型配置' : '已添加模型')
      setDialogOpen(false)
    },
    onError: (err) => toast.error(getErrorMessage(err)),
  })

  const toggleMutation = useMutation({
    mutationFn: (vars: { id: string; enabled: boolean }) =>
      adminApi.updateModel(vars.id, { enabled: vars.enabled }),
    onSuccess: (updated) => {
      void queryClient.invalidateQueries({ queryKey: queryKeys.catalog.models })
      toast.success(updated.enabled ? `已启用模型「${updated.displayName}」` : `已停用模型「${updated.displayName}」`)
    },
    onError: (err) => toast.error(getErrorMessage(err)),
  })

  const deleteMutation = useMutation({
    mutationFn: (id: string) => adminApi.deleteModel(id),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: queryKeys.catalog.models })
      void queryClient.invalidateQueries({ queryKey: queryKeys.catalog.providers })
      toast.success('已删除模型')
      setDeleteTarget(null)
    },
    onError: (err) => toast.error(getErrorMessage(err)),
  })

  const filtered =
    typeFilter === 'all' ? models : models.filter((m) => m.modelType === typeFilter)

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-2.5">
        <SegmentedControl
          ariaLabel="按模型类型筛选"
          value={typeFilter}
          onValueChange={setTypeFilter}
          options={[
            { value: 'all', label: '全部模型', count: models.length },
            {
              value: 'chat',
              label: '对话模型',
              count: models.filter((m) => m.modelType === 'chat').length,
            },
            {
              value: 'embedding',
              label: '向量模型',
              count: models.filter((m) => m.modelType === 'embedding').length,
            },
          ]}
        />
        {canWrite ? (
          <Button
            type="button"
            size="sm"
            disabled={llmProviders.length === 0}
            onClick={() => {
              setEditing(null)
              setDialogOpen(true)
            }}
          >
            <Plus className="size-4" strokeWidth={1.75} />
            新增模型
          </Button>
        ) : null}
      </div>

      <Card flush>
        <CardContent className="p-0">
          {isLoading ? (
            <div className="space-y-2.5 p-5">
              <Skeleton className="h-12 w-full rounded-[10px]" />
              <Skeleton className="h-12 w-full rounded-[10px]" />
            </div>
          ) : filtered.length === 0 ? (
            <EmptyState icon={<Sparkles className="size-5" />} title="暂无可用模型记录" />
          ) : (
            <Table caption="模型目录列表">
              <TableHeader>
                <TableRow>
                  <TableHead>模型名称</TableHead>
                  <TableHead>所属服务商</TableHead>
                  <TableHead>类型</TableHead>
                  <TableHead>规格与能力</TableHead>
                  <TableHead>默认思考深度</TableHead>
                  <TableHead>状态</TableHead>
                  <TableHead className="text-right">操作</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {filtered.map((m) => {
                  const typeMeta = formatModelType(m.modelType)
                  return (
                    <TableRow key={m.id}>
                      <TableCell>
                        <div className="flex flex-col">
                          <span className="flex items-center gap-1.5 font-medium text-foreground">
                            {m.displayName}
                            {m.isDefault ? <StatusBadge label="默认" tone="default" /> : null}
                          </span>
                          <span className="font-mono text-[11px] text-muted-foreground">
                            {m.modelId}
                          </span>
                        </div>
                      </TableCell>
                      <TableCell className="text-muted-foreground">{m.providerName || '—'}</TableCell>
                      <TableCell>
                        <StatusBadge label={typeMeta.label} tone={typeMeta.tone} />
                      </TableCell>
                      <TableCell>
                        {m.modelType === 'embedding' ? (
                          <span className="font-mono text-xs tabular-nums text-muted-foreground">
                            {m.embeddingDimensions} 维
                          </span>
                        ) : (
                          <div className="flex flex-wrap items-center gap-1.5 text-xs">
                            <span className="tabular-nums text-muted-foreground">
                              {formatCompactNumber(m.maxInputTokens)} /{' '}
                              {formatCompactNumber(m.maxOutputTokens)}
                            </span>
                            {m.supportsReasoning ? <Badge variant="secondary">思考</Badge> : null}
                            {m.supportsVision ? <Badge variant="secondary">视觉</Badge> : null}
                          </div>
                        )}
                      </TableCell>
                      <TableCell className="text-xs text-muted-foreground">
                        {m.modelType === 'chat'
                          ? formatReasoningEffort(m.defaultReasoningEffort)
                          : '—'}
                      </TableCell>
                      <TableCell>
                        <Switch
                          aria-label={`切换模型 ${m.displayName} 启用状态`}
                          checked={m.enabled}
                          disabled={!canWrite || toggleMutation.isPending}
                          onCheckedChange={(checked) =>
                            toggleMutation.mutate({ id: m.id, enabled: checked })
                          }
                        />
                      </TableCell>
                      <TableCell className="text-right">
                        {canWrite ? (
                          <div className="flex items-center justify-end gap-1">
                            <Button
                              type="button"
                              variant="ghost"
                              size="xs"
                              aria-label={`编辑模型 ${m.displayName}`}
                              onClick={() => {
                                setEditing(m)
                                setDialogOpen(true)
                              }}
                            >
                              <Pencil className="size-3.5" strokeWidth={1.75} />
                              编辑
                            </Button>
                            <Button
                              type="button"
                              variant="ghost"
                              size="xs"
                              className="text-(--status-danger-fg)"
                              aria-label={`删除模型 ${m.displayName}`}
                              onClick={() => setDeleteTarget(m)}
                            >
                              <Trash2 className="size-3.5" strokeWidth={1.75} />
                              删除
                            </Button>
                          </div>
                        ) : (
                          <span className="text-xs text-muted-foreground">只读</span>
                        )}
                      </TableCell>
                    </TableRow>
                  )
                })}
              </TableBody>
            </Table>
          )}
        </CardContent>
      </Card>

      <Sheet open={dialogOpen} onOpenChange={setDialogOpen}>
        <SheetContent className="flex flex-col sm:max-w-lg">
          <SheetHeader>
            <SheetTitle>{editing ? '编辑模型配置' : '新增可用模型'}</SheetTitle>
            <SheetDescription>配置上游模型标识、上下文容量与默认思考深度。</SheetDescription>
          </SheetHeader>
          <form
            id="model-editor-form"
            onSubmit={form.handleSubmit(
              (data) => saveMutation.mutate(data),
              (errors) => {
                const firstMsg = Object.values(errors).find((e) => e?.message)?.message
                if (firstMsg) toast.error(String(firstMsg))
              },
            )}
            className="flex-1 space-y-4 overflow-y-auto px-6 py-4"
            noValidate
          >
            <div className="grid gap-3 sm:grid-cols-2">
              <FormField
                htmlFor="model-provider"
                label="所属服务商"
                error={form.formState.errors.providerId?.message}
                required
              >
                <Controller
                  control={form.control}
                  name="providerId"
                  render={({ field }) => (
                    <Select value={field.value} onValueChange={field.onChange}>
                      <SelectTrigger id="model-provider">
                        <SelectValue placeholder="选择服务商" />
                      </SelectTrigger>
                      <SelectContent>
                        {llmProviders.map((p) => (
                          <SelectItem key={p.id} value={p.id}>
                            {p.name}
                          </SelectItem>
                        ))}
                      </SelectContent>
                    </Select>
                  )}
                />
              </FormField>

              <FormField htmlFor="model-type" label="模型类型" required>
                <Controller
                  control={form.control}
                  name="modelType"
                  render={({ field }) => (
                    <Select value={field.value} onValueChange={field.onChange}>
                      <SelectTrigger id="model-type">
                        <SelectValue />
                      </SelectTrigger>
                      <SelectContent>
                        <SelectItem value="chat">对话模型</SelectItem>
                        <SelectItem value="embedding">向量模型</SelectItem>
                      </SelectContent>
                    </Select>
                  )}
                />
              </FormField>
            </div>

            <div className="grid gap-3 sm:grid-cols-2">
              <FormField
                htmlFor="model-id"
                label="上游模型 ID"
                error={form.formState.errors.modelId?.message}
                required
              >
                <Input
                  id="model-id"
                  spellCheck={false}
                  placeholder="例如 gpt-6.3-astra"
                  className="font-mono"
                  {...form.register('modelId')}
                />
              </FormField>

              <FormField
                htmlFor="model-display"
                label="展示名称"
                error={form.formState.errors.displayName?.message}
                required
              >
                <Input id="model-display" placeholder="例如 GPT-5.4" {...form.register('displayName')} />
              </FormField>
            </div>

            {watchType === 'embedding' ? (
              <FormField
                htmlFor="model-dims"
                label="向量维度"
                error={form.formState.errors.embeddingDimensions?.message}
              >
                <Input id="model-dims" type="number" min={64} {...form.register('embeddingDimensions')} />
              </FormField>
            ) : (
              <>
                <div className="grid grid-cols-2 gap-3">
                  <FormField
                    htmlFor="model-max-in"
                    label="最大输入 Token"
                    error={form.formState.errors.maxInputTokens?.message}
                  >
                    <Input id="model-max-in" type="number" min={1024} {...form.register('maxInputTokens')} />
                  </FormField>
                  <FormField
                    htmlFor="model-max-out"
                    label="最大输出 Token"
                    error={form.formState.errors.maxOutputTokens?.message}
                  >
                    <Input id="model-max-out" type="number" min={256} {...form.register('maxOutputTokens')} />
                  </FormField>
                </div>

                <FormField htmlFor="model-effort" label="默认思考深度">
                  <Controller
                    control={form.control}
                    name="defaultReasoningEffort"
                    render={({ field }) => (
                      <Select value={field.value} onValueChange={field.onChange}>
                        <SelectTrigger id="model-effort">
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
              </>
            )}

            <div className="divide-y divide-(--separator)/70 overflow-hidden rounded-[14px] bg-(--bg-grouped)">
              {watchType === 'chat' ? (
                <>
                  <div className="flex items-center justify-between px-3.5 py-2.5">
                    <Label htmlFor="model-reasoning" className="text-[13px]">
                      支持深度思考
                    </Label>
                    <Controller
                      control={form.control}
                      name="supportsReasoning"
                      render={({ field }) => (
                        <Switch
                          id="model-reasoning"
                          size="sm"
                          checked={field.value}
                          onCheckedChange={field.onChange}
                        />
                      )}
                    />
                  </div>
                  <div className="flex items-center justify-between px-3.5 py-2.5">
                    <Label htmlFor="model-vision" className="text-[13px]">
                      支持图像多模态
                    </Label>
                    <Controller
                      control={form.control}
                      name="supportsVision"
                      render={({ field }) => (
                        <Switch
                          id="model-vision"
                          size="sm"
                          checked={field.value}
                          onCheckedChange={field.onChange}
                        />
                      )}
                    />
                  </div>
                </>
              ) : null}
              <div className="flex items-center justify-between px-3.5 py-2.5">
                <Label htmlFor="model-default" className="text-[13px]">
                  设为默认模型
                </Label>
                <Controller
                  control={form.control}
                  name="isDefault"
                  render={({ field }) => (
                    <Switch
                      id="model-default"
                      size="sm"
                      checked={field.value}
                      onCheckedChange={field.onChange}
                    />
                  )}
                />
              </div>
              <div className="flex items-center justify-between px-3.5 py-2.5">
                <Label htmlFor="model-enabled" className="text-[13px]">
                  立即启用
                </Label>
                <Controller
                  control={form.control}
                  name="enabled"
                  render={({ field }) => (
                    <Switch
                      id="model-enabled"
                      size="sm"
                      checked={field.value}
                      onCheckedChange={field.onChange}
                    />
                  )}
                />
              </div>
            </div>

          </form>

          <SheetFooter>
            <Button type="button" variant="outline" onClick={() => setDialogOpen(false)}>
              取消
            </Button>
            <Button type="submit" form="model-editor-form" disabled={saveMutation.isPending}>
              {saveMutation.isPending ? <Loader2 className="size-4 animate-spin" /> : null}
              {editing ? '保存修改' : '添加模型'}
            </Button>
          </SheetFooter>
        </SheetContent>
      </Sheet>

      <ConfirmDialog
        open={Boolean(deleteTarget)}
        onOpenChange={(open) => {
          if (!open) setDeleteTarget(null)
        }}
        title={`删除模型「${deleteTarget?.displayName}」`}
        description="删除后该模型将从可用目录移除，请先确保系统参数或模板不再依赖该模型。"
        confirmLabel="确认删除"
        loading={deleteMutation.isPending}
        onConfirm={() => {
          if (deleteTarget) deleteMutation.mutate(deleteTarget.id)
        }}
      />
    </div>
  )
}
