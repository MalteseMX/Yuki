import { useMemo, useState } from 'react'
import { Controller, useForm, useWatch } from 'react-hook-form'
import { zodResolver } from '@hookform/resolvers/zod'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import {
  ChevronDown,
  ChevronRight,
  CloudDownload,
  DollarSign,
  Loader2,
  Pencil,
  Plus,
  Route,
  Search,
  Sparkles,
  Trash2,
} from 'lucide-react'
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
import { Textarea } from '@/components/ui/textarea'
import { adminApi } from '@/lib/api/admin'
import { getErrorMessage } from '@/lib/api/error-map'
import { queryKeys } from '@/lib/api/query-keys'
import {
  REASONING_EFFORT_OPTIONS,
  formatCompactNumber,
  formatModelType,
  formatUsdPer1M,
} from '@/lib/formatters/labels'
import type {
  ModelPriceView,
  ProviderModelType,
  ProviderModelView,
  ProviderView,
  UpstreamModelView,
  UpsertModelPayload,
} from '@/lib/types/admin'
import { useAuth } from '@/stores/auth-context'

import {
  buildModelMetadata,
  extractRoutingFields,
  formatRoutingSummary,
  modelSchema,
  type ModelFormInput,
  type ModelFormValues,
} from './model-schema'

interface ModelsSectionProps {
  models: ProviderModelView[]
  llmProviders: ProviderView[]
  prices: ModelPriceView[]
  isLoading: boolean
}

const PROVIDER_SORT_OPTIONS = [
  { value: '', label: '默认智能路由' },
  { value: 'price', label: '价格优先 (price)' },
  { value: 'throughput', label: '吞吐优先 (throughput)' },
  { value: 'latency', label: '延迟优先 (latency)' },
] as const

function microsToInputString(micros: number | undefined): string {
  if (micros === undefined) return ''
  return String(Number((micros / 1_000_000).toFixed(4)))
}

function defaultsFor(
  editing: ProviderModelView | null,
  defaultProviderId: string,
  latestPrice?: ModelPriceView,
): ModelFormInput {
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
      inputUsdPer1M: latestPrice ? microsToInputString(latestPrice.inputMicrosPer1M) : '',
      cachedInputUsdPer1M: latestPrice ? microsToInputString(latestPrice.cachedInputMicrosPer1M) : '',
      outputUsdPer1M: latestPrice ? microsToInputString(latestPrice.outputMicrosPer1M) : '',
      ...extractRoutingFields(editing.metadata),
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
    inputUsdPer1M: '',
    cachedInputUsdPer1M: '',
    outputUsdPer1M: '',
    ...extractRoutingFields(undefined),
  }
}

export function ModelsSection({ models, llmProviders, prices, isLoading }: ModelsSectionProps) {
  const queryClient = useQueryClient()
  const { canWrite } = useAuth()
  const [typeFilter, setTypeFilter] = useState<'all' | ProviderModelType>('all')
  const [dialogOpen, setDialogOpen] = useState(false)
  const [editing, setEditing] = useState<ProviderModelView | null>(null)
  const [deleteTarget, setDeleteTarget] = useState<ProviderModelView | null>(null)
  const [routingOpen, setRoutingOpen] = useState(false)
  const [advancedMetaOpen, setAdvancedMetaOpen] = useState(false)
  const [upstreamModels, setUpstreamModels] = useState<UpstreamModelView[]>([])
  const [upstreamPickerOpen, setUpstreamPickerOpen] = useState(false)
  const [upstreamQuery, setUpstreamQuery] = useState('')
  const [fetchingUpstream, setFetchingUpstream] = useState(false)

  const defaultProviderId = llmProviders[0]?.id ?? ''

  const latestPriceByModel = useMemo(() => {
    const map = new Map<string, ModelPriceView>()
    for (const p of prices) {
      const existing = map.get(p.modelName)
      if (!existing || Date.parse(p.effectiveFrom) > Date.parse(existing.effectiveFrom)) {
        map.set(p.modelName, p)
      }
    }
    return map
  }, [prices])

  const form = useForm<ModelFormInput, unknown, ModelFormValues>({
    resolver: zodResolver(modelSchema),
    defaultValues: defaultsFor(null, defaultProviderId),
  })

  const watchType = useWatch({ control: form.control, name: 'modelType' })
  const watchProviderId = useWatch({ control: form.control, name: 'providerId' })
  const selectedProvider = llmProviders.find((p) => p.id === watchProviderId)
  const isOpenRouterProvider = Boolean(
    selectedProvider &&
      (selectedProvider.name.toLowerCase().includes('openrouter') ||
        selectedProvider.baseUrl.toLowerCase().includes('openrouter.ai')),
  )

  function openModelDialog(target: ProviderModelView | null) {
    const latestPrice = target ? latestPriceByModel.get(target.modelId) : undefined
    const defaults = defaultsFor(target, defaultProviderId, latestPrice)
    const prov = llmProviders.find((p) => p.id === defaults.providerId)
    const provIsOpenRouter = Boolean(
      prov &&
        (prov.name.toLowerCase().includes('openrouter') ||
          prov.baseUrl.toLowerCase().includes('openrouter.ai')),
    )
    const hasRouting = Boolean(
      defaults.providerOnly ||
        defaults.providerOrder ||
        defaults.providerIgnore ||
        defaults.providerSort ||
        defaults.providerQuantizations ||
        defaults.providerAllowFallbacks === false ||
        defaults.providerDenyDataCollection ||
        defaults.providerZdr,
    )
    setEditing(target)
    form.reset(defaults)
    setUpstreamModels([])
    setUpstreamPickerOpen(false)
    setUpstreamQuery('')
    setRoutingOpen(provIsOpenRouter || hasRouting)
    setAdvancedMetaOpen(Boolean(defaults.extraMetadataJson))
    setDialogOpen(true)
  }

  async function handleFetchUpstreamModels() {
    const pid = form.getValues('providerId')
    if (!pid) {
      toast.error('请先选择所属服务商')
      return
    }
    setFetchingUpstream(true)
    try {
      const res = await adminApi.listProviderUpstreamModels(pid)
      const list = res.items ?? []
      setUpstreamModels(list)
      setUpstreamPickerOpen(true)
      setUpstreamQuery('')
      if (list.length === 0) {
        toast.info('该服务商未返回可用模型列表')
      } else {
        toast.success(`已拉取 ${list.length} 个上游模型`)
      }
    } catch (err) {
      toast.error(getErrorMessage(err))
    } finally {
      setFetchingUpstream(false)
    }
  }

  function applyUpstreamModel(m: UpstreamModelView) {
    form.setValue('modelId', m.modelId, { shouldDirty: true })
    form.setValue('displayName', m.displayName || m.modelId, { shouldDirty: true })
    form.setValue('modelType', m.modelType, { shouldDirty: true })
    if (m.modelType === 'chat') {
      if (m.maxInputTokens >= 1024) {
        form.setValue('maxInputTokens', m.maxInputTokens, { shouldDirty: true })
      }
      if (m.maxOutputTokens >= 256) {
        form.setValue('maxOutputTokens', m.maxOutputTokens, { shouldDirty: true })
      }
      form.setValue('supportsVision', m.supportsVision, { shouldDirty: true })
      form.setValue('supportsReasoning', m.supportsReasoning, { shouldDirty: true })
    }
    if (m.inputUsdPer1M !== null) {
      form.setValue('inputUsdPer1M', String(m.inputUsdPer1M), { shouldDirty: true })
    }
    if (m.cachedInputUsdPer1M !== null) {
      form.setValue('cachedInputUsdPer1M', String(m.cachedInputUsdPer1M), { shouldDirty: true })
    }
    if (m.outputUsdPer1M !== null) {
      form.setValue('outputUsdPer1M', String(m.outputUsdPer1M), { shouldDirty: true })
    }
    setUpstreamPickerOpen(false)
  }

  const filteredUpstream = useMemo(() => {
    const q = upstreamQuery.trim().toLowerCase()
    const base = q
      ? upstreamModels.filter(
          (m) =>
            m.modelId.toLowerCase().includes(q) || m.displayName.toLowerCase().includes(q),
        )
      : upstreamModels
    return base.slice(0, 60)
  }, [upstreamModels, upstreamQuery])

  const saveMutation = useMutation({
    mutationFn: async (values: ModelFormValues) => {
      const metadata = buildModelMetadata(values)
      const effectiveDisplayName = values.displayName?.trim() || values.modelId
      const base: UpsertModelPayload = {
        providerId: values.providerId,
        modelId: values.modelId,
        displayName: effectiveDisplayName,
        modelType: values.modelType,
        isDefault: values.isDefault,
        enabled: values.enabled,
        sortOrder: values.sortOrder,
        metadata,
      }
      const payload: UpsertModelPayload =
        values.modelType === 'embedding'
          ? {
              ...base,
              maxInputTokens: values.maxInputTokens > 0 ? values.maxInputTokens : 8191,
              maxOutputTokens: 0,
              embeddingDimensions: values.embeddingDimensions,
              supportsReasoning: false,
              supportsVision: false,
              defaultReasoningEffort: 'none',
            }
          : {
              ...base,
              maxInputTokens: values.maxInputTokens,
              maxOutputTokens: values.maxOutputTokens,
              embeddingDimensions: 0,
              supportsReasoning: values.supportsReasoning,
              supportsVision: values.supportsVision,
              defaultReasoningEffort: values.defaultReasoningEffort,
            }
      const savedModel = editing
        ? await adminApi.updateModel(editing.id, payload)
        : await adminApi.createModel(payload)

      const hasAnyPriceInput =
        Boolean(values.inputUsdPer1M?.trim()) ||
        Boolean(values.cachedInputUsdPer1M?.trim()) ||
        Boolean(values.outputUsdPer1M?.trim())
      if (hasAnyPriceInput) {
        const nextIn = Math.round(Number(values.inputUsdPer1M?.trim() || '0') * 1_000_000)
        const nextCached = Math.round(Number(values.cachedInputUsdPer1M?.trim() || '0') * 1_000_000)
        const nextOut = Math.round(Number(values.outputUsdPer1M?.trim() || '0') * 1_000_000)
        const prev = latestPriceByModel.get(values.modelId)
        const changed =
          !prev ||
          prev.inputMicrosPer1M !== nextIn ||
          prev.cachedInputMicrosPer1M !== nextCached ||
          prev.outputMicrosPer1M !== nextOut
        if (changed) {
          await adminApi.createPrice({
            modelName: values.modelId,
            inputMicrosPer1M: nextIn,
            cachedInputMicrosPer1M: nextCached,
            outputMicrosPer1M: nextOut,
          })
        }
      }
      return savedModel
    },
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: queryKeys.catalog.models })
      void queryClient.invalidateQueries({ queryKey: queryKeys.catalog.providers })
      void queryClient.invalidateQueries({ queryKey: queryKeys.catalog.prices })
      void queryClient.invalidateQueries({ queryKey: queryKeys.settings.all })
      toast.success(editing ? '已更新模型与计费配置' : '已添加模型配置')
      setDialogOpen(false)
    },
    onError: (err) => toast.error(getErrorMessage(err)),
  })

  const toggleMutation = useMutation({
    mutationFn: (vars: { id: string; enabled: boolean }) =>
      adminApi.updateModel(vars.id, { enabled: vars.enabled }),
    onSuccess: (updated) => {
      void queryClient.invalidateQueries({ queryKey: queryKeys.catalog.models })
      toast.success(
        updated.enabled ? `已启用模型「${updated.displayName}」` : `已停用模型「${updated.displayName}」`,
      )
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
            onClick={() => openModelDialog(null)}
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
                  <TableHead>规格与路由</TableHead>
                  <TableHead>计费单价（/1M）</TableHead>
                  <TableHead>状态</TableHead>
                  <TableHead className="text-right">操作</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {filtered.map((m) => {
                  const typeMeta = formatModelType(m.modelType)
                  const routingBadges = formatRoutingSummary(m.metadata)
                  const latestPrice = latestPriceByModel.get(m.modelId)
                  return (
                    <TableRow key={m.id}>
                      <TableCell>
                        <div className="flex flex-col">
                          <span className="flex items-center gap-1.5 font-medium text-foreground">
                            {m.displayName}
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
                        <div className="flex flex-wrap items-center gap-1.5 text-xs">
                          {m.modelType === 'embedding' ? (
                            <span className="font-mono tabular-nums text-muted-foreground">
                              {m.embeddingDimensions} 维
                            </span>
                          ) : (
                            <>
                              <span className="tabular-nums text-muted-foreground">
                                {formatCompactNumber(m.maxInputTokens)} /{' '}
                                {formatCompactNumber(m.maxOutputTokens)}
                              </span>
                              {m.supportsReasoning ? <Badge variant="secondary">思考</Badge> : null}
                              {m.supportsVision ? <Badge variant="secondary">视觉</Badge> : null}
                            </>
                          )}
                          {routingBadges.map((label) => (
                            <Badge key={label} variant="outline" className="font-mono text-[10.5px]">
                              {label}
                            </Badge>
                          ))}
                        </div>
                      </TableCell>
                      <TableCell className="text-xs tabular-nums">
                        {latestPrice ? (
                          <span className="text-foreground">
                            {formatUsdPer1M(latestPrice.inputMicrosPer1M)}
                            {m.modelType === 'chat'
                              ? ` / ${formatUsdPer1M(latestPrice.outputMicrosPer1M)}`
                              : ''}
                          </span>
                        ) : (
                          <StatusBadge label="未定价" tone="outline" />
                        )}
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
                              onClick={() => openModelDialog(m)}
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
            <SheetDescription>配置上游模型标识、上下文容量、默认思考深度与请求分组路由。</SheetDescription>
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

            <div className="space-y-2.5">
              <div className="flex items-center justify-between gap-2">
                <Label htmlFor="model-id" className="text-[13px] font-medium">
                  上游模型 ID <span className="text-(--status-danger-fg)">*</span>
                </Label>
                <Button
                  type="button"
                  size="xs"
                  variant="outline"
                  disabled={!watchProviderId || fetchingUpstream}
                  onClick={() => void handleFetchUpstreamModels()}
                >
                  {fetchingUpstream ? (
                    <Loader2 className="size-3.5 animate-spin" />
                  ) : (
                    <CloudDownload className="size-3.5" strokeWidth={1.75} />
                  )}
                  从服务商拉取并自动回填
                </Button>
              </div>

              {upstreamPickerOpen ? (
                <div className="space-y-2 rounded-[12px] border border-(--separator)/80 bg-(--bg-grouped) p-2.5">
                  <div className="relative">
                    <Search className="pointer-events-none absolute top-1/2 left-2.5 size-3.5 -translate-y-1/2 text-muted-foreground" />
                    <Input
                      value={upstreamQuery}
                      onChange={(e) => setUpstreamQuery(e.target.value)}
                      placeholder="搜索模型 ID 或名称，点击自动填入规格与单价…"
                      className="h-8 pl-8 text-xs"
                    />
                  </div>
                  <div className="max-h-48 space-y-1 overflow-y-auto">
                    {filteredUpstream.length === 0 ? (
                      <p className="py-4 text-center text-xs text-muted-foreground">无匹配模型</p>
                    ) : (
                      filteredUpstream.map((um) => (
                        <button
                          key={um.modelId}
                          type="button"
                          onClick={() => applyUpstreamModel(um)}
                          className="flex w-full items-center justify-between gap-2 rounded-[8px] px-2.5 py-1.5 text-left text-xs transition-colors hover:bg-(--fill-2)"
                        >
                          <div className="min-w-0 flex-1">
                            <p className="truncate font-mono font-medium text-foreground">
                              {um.modelId}
                            </p>
                            {um.displayName !== um.modelId ? (
                              <p className="truncate text-[11px] text-muted-foreground">
                                {um.displayName}
                              </p>
                            ) : null}
                          </div>
                          <div className="flex shrink-0 items-center gap-1.5 text-[11px] text-muted-foreground tabular-nums">
                            {um.maxInputTokens > 0 ? (
                              <span>{formatCompactNumber(um.maxInputTokens)}</span>
                            ) : null}
                            {um.inputUsdPer1M !== null ? (
                              <Badge variant="secondary" className="font-mono text-[10px]">
                                ${um.inputUsdPer1M}
                                {um.outputUsdPer1M !== null ? `/${um.outputUsdPer1M}` : ''}
                              </Badge>
                            ) : null}
                          </div>
                        </button>
                      ))
                    )}
                  </div>
                </div>
              ) : null}

              <div className="grid gap-3 sm:grid-cols-2">
                <FormField
                  htmlFor="model-id"
                  label="模型 ID"
                  error={form.formState.errors.modelId?.message}
                >
                  <Input
                    id="model-id"
                    spellCheck={false}
                    placeholder="例如 anthropic/claude-sonnet-4"
                    className="font-mono"
                    {...form.register('modelId')}
                  />
                </FormField>

                <FormField
                  htmlFor="model-display"
                  label="展示名称（可选）"
                  error={form.formState.errors.displayName?.message}
                >
                  <Input
                    id="model-display"
                    placeholder="留空默认与模型 ID 相同"
                    {...form.register('displayName')}
                  />
                </FormField>
              </div>
            </div>

            <div className="space-y-2.5 rounded-[14px] border border-(--separator)/70 bg-(--bg-grouped)/50 p-3.5">
              <p className="flex items-center gap-1.5 text-xs font-medium text-foreground">
                <DollarSign className="size-3.5 text-(--accent-text)" strokeWidth={1.75} />
                计费价格（每百万 Token / USD，可选，保存时自动同步生效）
              </p>
              <div className="grid grid-cols-3 gap-2.5">
                <FormField
                  htmlFor="model-price-in"
                  label="输入（$/1M）"
                  error={form.formState.errors.inputUsdPer1M?.message}
                >
                  <Input
                    id="model-price-in"
                    type="number"
                    step="0.0001"
                    min={0}
                    placeholder="0"
                    className="font-mono text-xs"
                    {...form.register('inputUsdPer1M')}
                  />
                </FormField>
                <FormField
                  htmlFor="model-price-cached"
                  label="缓存（$/1M）"
                  error={form.formState.errors.cachedInputUsdPer1M?.message}
                >
                  <Input
                    id="model-price-cached"
                    type="number"
                    step="0.0001"
                    min={0}
                    placeholder="0"
                    className="font-mono text-xs"
                    {...form.register('cachedInputUsdPer1M')}
                  />
                </FormField>
                <FormField
                  htmlFor="model-price-out"
                  label="输出（$/1M）"
                  error={form.formState.errors.outputUsdPer1M?.message}
                >
                  <Input
                    id="model-price-out"
                    type="number"
                    step="0.0001"
                    min={0}
                    placeholder="0"
                    className="font-mono text-xs"
                    {...form.register('outputUsdPer1M')}
                  />
                </FormField>
              </div>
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

            {/* OpenRouter Provider Routing & Extensible Metadata */}
            <div className="overflow-hidden rounded-[14px] border border-(--separator)/70 bg-(--bg-grouped)/60">
              <button
                type="button"
                onClick={() => setRoutingOpen((prev) => !prev)}
                className="flex w-full items-center justify-between gap-2 px-3.5 py-2.5 text-left text-[13px] font-medium text-foreground transition-colors hover:bg-(--fill-2)/50"
              >
                <span className="flex items-center gap-2">
                  <Route className="size-4 text-(--accent)" strokeWidth={1.75} />
                  <span>OpenRouter 请求分组与路由</span>
                  {isOpenRouterProvider ? (
                    <Badge variant="secondary" className="text-[10.5px]">
                      OpenRouter
                    </Badge>
                  ) : null}
                </span>
                {routingOpen ? (
                  <ChevronDown className="size-4 text-muted-foreground" />
                ) : (
                  <ChevronRight className="size-4 text-muted-foreground" />
                )}
              </button>

              {routingOpen ? (
                <div className="space-y-3 border-t border-(--separator)/70 p-3.5">
                  <p className="text-[11.5px] leading-relaxed text-muted-foreground">
                    配置会写入模型 <code className="font-mono">metadata.provider</code>，仅对 OpenRouter 等支持{' '}
                    <code className="font-mono">provider</code> 路由对象的服务商生效；多个供应商分组以逗号分隔。
                  </p>

                  <FormField
                    htmlFor="model-provider-only"
                    label="仅限供应商分组 (only)"
                    hint="严格白名单，只路由到指定供应商（例如 google-vertex, anthropic）"
                  >
                    <Input
                      id="model-provider-only"
                      spellCheck={false}
                      placeholder="例如 anthropic, google-vertex"
                      className="font-mono text-xs"
                      {...form.register('providerOnly')}
                    />
                  </FormField>

                  <div className="grid gap-3 sm:grid-cols-2">
                    <FormField
                      htmlFor="model-provider-order"
                      label="优先顺序 (order)"
                    >
                      <Input
                        id="model-provider-order"
                        spellCheck={false}
                        placeholder="例如 anthropic, amazon-bedrock"
                        className="font-mono text-xs"
                        {...form.register('providerOrder')}
                      />
                    </FormField>

                    <FormField
                      htmlFor="model-provider-ignore"
                      label="排除供应商 (ignore)"
                    >
                      <Input
                        id="model-provider-ignore"
                        spellCheck={false}
                        placeholder="例如 deepinfra, fireworks"
                        className="font-mono text-xs"
                        {...form.register('providerIgnore')}
                      />
                    </FormField>
                  </div>

                  <div className="grid gap-3 sm:grid-cols-2">
                    <FormField htmlFor="model-provider-sort" label="排序策略 (sort)">
                      <Controller
                        control={form.control}
                        name="providerSort"
                        render={({ field }) => (
                          <Select value={field.value} onValueChange={field.onChange}>
                            <SelectTrigger id="model-provider-sort">
                              <SelectValue />
                            </SelectTrigger>
                            <SelectContent>
                              {PROVIDER_SORT_OPTIONS.map((opt) => (
                                <SelectItem key={opt.value || 'default'} value={opt.value}>
                                  {opt.label}
                                </SelectItem>
                              ))}
                            </SelectContent>
                          </Select>
                        )}
                      />
                    </FormField>

                    <FormField
                      htmlFor="model-provider-quant"
                      label="量化筛选 (quantizations)"
                    >
                      <Input
                        id="model-provider-quant"
                        spellCheck={false}
                        placeholder="例如 bf16, fp8"
                        className="font-mono text-xs"
                        {...form.register('providerQuantizations')}
                      />
                    </FormField>
                  </div>

                  <div className="divide-y divide-(--separator)/70 overflow-hidden rounded-[12px] bg-(--bg-cell)">
                    <div className="flex items-center justify-between px-3 py-2">
                      <Label htmlFor="model-provider-fallbacks" className="text-[12.5px]">
                        允许回退其他供应商 (allow_fallbacks)
                      </Label>
                      <Controller
                        control={form.control}
                        name="providerAllowFallbacks"
                        render={({ field }) => (
                          <Switch
                            id="model-provider-fallbacks"
                            size="sm"
                            checked={field.value}
                            onCheckedChange={field.onChange}
                          />
                        )}
                      />
                    </div>
                    <div className="flex items-center justify-between px-3 py-2">
                      <Label htmlFor="model-provider-deny-data" className="text-[12.5px]">
                        拒绝训练/留存数据 (data_collection: deny)
                      </Label>
                      <Controller
                        control={form.control}
                        name="providerDenyDataCollection"
                        render={({ field }) => (
                          <Switch
                            id="model-provider-deny-data"
                            size="sm"
                            checked={field.value}
                            onCheckedChange={field.onChange}
                          />
                        )}
                      />
                    </div>
                    <div className="flex items-center justify-between px-3 py-2">
                      <Label htmlFor="model-provider-zdr" className="text-[12.5px]">
                        仅零数据保留端点 (zdr)
                      </Label>
                      <Controller
                        control={form.control}
                        name="providerZdr"
                        render={({ field }) => (
                          <Switch
                            id="model-provider-zdr"
                            size="sm"
                            checked={field.value}
                            onCheckedChange={field.onChange}
                          />
                        )}
                      />
                    </div>
                  </div>
                </div>
              ) : null}
            </div>

            {/* Advanced Extra Metadata JSON */}
            <div className="overflow-hidden rounded-[14px] border border-(--separator)/70 bg-(--bg-grouped)/60">
              <button
                type="button"
                onClick={() => setAdvancedMetaOpen((prev) => !prev)}
                className="flex w-full items-center justify-between gap-2 px-3.5 py-2.5 text-left text-[13px] font-medium text-foreground transition-colors hover:bg-(--fill-2)/50"
              >
                <span>扩展 Metadata（JSON）</span>
                {advancedMetaOpen ? (
                  <ChevronDown className="size-4 text-muted-foreground" />
                ) : (
                  <ChevronRight className="size-4 text-muted-foreground" />
                )}
              </button>

              {advancedMetaOpen ? (
                <div className="border-t border-(--separator)/70 p-3.5">
                  <FormField
                    htmlFor="model-extra-metadata"
                    label="附加 JSON 对象"
                    hint='可存 extraBody（附加透传字段，不能覆盖核心参数）或自定义业务元数据；无需手写 "provider" 键'
                    error={form.formState.errors.extraMetadataJson?.message}
                  >
                    <Textarea
                      id="model-extra-metadata"
                      rows={4}
                      spellCheck={false}
                      placeholder='{"extraBody": {"transforms": ["middle-out"]}}'
                      className="font-mono text-xs"
                      {...form.register('extraMetadataJson')}
                    />
                  </FormField>
                </div>
              ) : null}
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
