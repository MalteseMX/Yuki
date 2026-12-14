import { useState } from 'react'
import type { FormEvent } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import {
  Cpu,
  DollarSign,
  Globe,
  Loader2,
  Pencil,
  Plus,
  RefreshCw,
  Sparkles,
  Trash2,
  Zap,
} from 'lucide-react'
import { toast } from 'sonner'
import { ConfirmDialog } from '@/components/common/confirm-dialog'
import { EmptyState } from '@/components/common/empty-state'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Card, CardContent } from '@/components/ui/card'
import {
  Dialog,
  DialogContent,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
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
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs'
import { adminApi } from '@/lib/api/admin'
import { getErrorMessage } from '@/lib/api/error-map'
import {
  REASONING_EFFORT_OPTIONS,
  formatCompactNumber,
  formatDateTime,
  formatModelType,
  formatProtocol,
  formatReasoningEffort,
  formatUsdPer1M,
  toneBadgeClass,
  translateProbeError,
} from '@/lib/formatters/labels'
import type {
  ProviderCategory,
  ProviderModelType,
  ProviderModelView,
  ProviderView,
} from '@/lib/types/admin'

interface ProviderFormState {
  category: ProviderCategory
  protocol: string
  name: string
  baseUrl: string
  apiKey: string
  clearApiKey: boolean
  weight: string
  priority: string
  rpmLimit: string
  tpmLimit: string
  timeoutSeconds: string
  cacheTtlSeconds: string
  isDefault: boolean
  enabled: boolean
}

function emptyProviderForm(category: ProviderCategory, isFirst: boolean): ProviderFormState {
  return {
    category,
    protocol: category === 'search' ? 'tavily' : 'openai_responses',
    name: '',
    baseUrl: category === 'llm' ? 'https://api.openai.com/v1' : 'https://api.tavily.com',
    apiKey: '',
    clearApiKey: false,
    weight: '100',
    priority: '10',
    rpmLimit: '0',
    tpmLimit: '0',
    timeoutSeconds: category === 'llm' ? '600' : '30',
    cacheTtlSeconds: '600',
    isDefault: isFirst,
    enabled: true,
  }
}

interface ModelFormState {
  providerId: string
  modelId: string
  displayName: string
  modelType: ProviderModelType
  maxInputTokens: string
  maxOutputTokens: string
  embeddingDimensions: string
  supportsReasoning: boolean
  supportsVision: boolean
  defaultReasoningEffort: string
  isDefault: boolean
  enabled: boolean
  sortOrder: string
}

function emptyModelForm(defaultProviderId: string): ModelFormState {
  return {
    providerId: defaultProviderId,
    modelId: '',
    displayName: '',
    modelType: 'chat',
    maxInputTokens: '272000',
    maxOutputTokens: '128000',
    embeddingDimensions: '1536',
    supportsReasoning: true,
    supportsVision: true,
    defaultReasoningEffort: 'medium',
    isDefault: false,
    enabled: true,
    sortOrder: '50',
  }
}

interface PriceFormState {
  modelName: string
  inputUsdPer1M: string
  cachedInputUsdPer1M: string
  outputUsdPer1M: string
}

const INITIAL_PRICE_FORM: PriceFormState = {
  modelName: '',
  inputUsdPer1M: '',
  cachedInputUsdPer1M: '',
  outputUsdPer1M: '',
}

export function ProvidersPage() {
  const queryClient = useQueryClient()
  const [tab, setTab] = useState<'llm' | 'models' | 'search' | 'prices'>('llm')

  const [providerDialogOpen, setProviderDialogOpen] = useState(false)
  const [editingProvider, setEditingProvider] = useState<ProviderView | null>(null)
  const [providerForm, setProviderForm] = useState<ProviderFormState>(() =>
    emptyProviderForm('llm', false),
  )
  const [pendingDisableProvider, setPendingDisableProvider] = useState<ProviderView | null>(null)
  const [deleteProviderTarget, setDeleteProviderTarget] = useState<ProviderView | null>(null)
  const [testingId, setTestingId] = useState<string | null>(null)

  const [modelTypeFilter, setModelTypeFilter] = useState<'all' | ProviderModelType>('all')
  const [modelDialogOpen, setModelDialogOpen] = useState(false)
  const [editingModel, setEditingModel] = useState<ProviderModelView | null>(null)
  const [modelForm, setModelForm] = useState<ModelFormState>(() => emptyModelForm(''))
  const [deleteModelTarget, setDeleteModelTarget] = useState<ProviderModelView | null>(null)

  const [priceDialogOpen, setPriceDialogOpen] = useState(false)
  const [priceForm, setPriceForm] = useState<PriceFormState>(INITIAL_PRICE_FORM)

  const providersQuery = useQuery({
    queryKey: ['admin', 'providers'],
    queryFn: () => adminApi.listProviders(),
  })

  const modelsQuery = useQuery({
    queryKey: ['admin', 'models'],
    queryFn: () => adminApi.listModels(),
  })

  const pricesQuery = useQuery({
    queryKey: ['admin', 'prices'],
    queryFn: () => adminApi.listPrices({ limit: 100 }),
  })

  const allProviders = providersQuery.data?.items ?? []
  const llmProviders = allProviders.filter((p) => p.category !== 'search')
  const searchProviders = allProviders.filter((p) => p.category === 'search')
  const allModels = modelsQuery.data?.items ?? []
  const filteredModels =
    modelTypeFilter === 'all'
      ? allModels
      : allModels.filter((m) => m.modelType === modelTypeFilter)
  const prices = pricesQuery.data?.items ?? []

  const invalidateCatalog = () => {
    void queryClient.invalidateQueries({ queryKey: ['admin', 'providers'] })
    void queryClient.invalidateQueries({ queryKey: ['admin', 'models'] })
  }

  const createProviderMutation = useMutation({
    mutationFn: adminApi.createProvider,
    onSuccess: (created) => {
      toast.success('服务商已添加并实时生效')
      setProviderDialogOpen(false)
      setEditingProvider(null)
      setTab(created.category === 'search' ? 'search' : 'llm')
      invalidateCatalog()
    },
    onError: (err) => toast.error(getErrorMessage(err)),
  })

  const updateProviderMutation = useMutation({
    mutationFn: ({
      id,
      payload,
    }: {
      id: string
      payload: Parameters<typeof adminApi.updateProvider>[1]
    }) => adminApi.updateProvider(id, payload),
    onSuccess: (updated) => {
      toast.success(`已更新「${updated.name}」配置`)
      setProviderDialogOpen(false)
      setEditingProvider(null)
      invalidateCatalog()
    },
    onError: (err) => toast.error(getErrorMessage(err)),
  })

  const deleteProviderMutation = useMutation({
    mutationFn: (id: string) => adminApi.deleteProvider(id),
    onSuccess: () => {
      toast.success('已删除服务商')
      setDeleteProviderTarget(null)
      invalidateCatalog()
    },
    onError: (err) => toast.error(getErrorMessage(err)),
  })

  const toggleProviderMutation = useMutation({
    mutationFn: ({ id, enabled }: { id: string; enabled: boolean }) =>
      adminApi.toggleProviderEnabled(id, enabled),
    onSuccess: (updated) => {
      toast.success(updated.enabled ? `已启用「${updated.name}」` : `已停用「${updated.name}」`)
      setPendingDisableProvider(null)
      invalidateCatalog()
    },
    onError: (err) => toast.error(getErrorMessage(err)),
  })

  const saveModelMutation = useMutation({
    mutationFn: (vars: { id?: string; payload: Parameters<typeof adminApi.createModel>[0] }) =>
      vars.id ? adminApi.updateModel(vars.id, vars.payload) : adminApi.createModel(vars.payload),
    onSuccess: (_, vars) => {
      toast.success(vars.id ? '已更新模型配置' : '已添加可用模型')
      setModelDialogOpen(false)
      setEditingModel(null)
      invalidateCatalog()
    },
    onError: (err) => toast.error(getErrorMessage(err)),
  })

  const toggleModelMutation = useMutation({
    mutationFn: ({ id, enabled }: { id: string; enabled: boolean }) =>
      adminApi.updateModel(id, { enabled }),
    onSuccess: (updated) => {
      toast.success(updated.enabled ? `已启用「${updated.displayName}」` : `已停用「${updated.displayName}」`)
      invalidateCatalog()
    },
    onError: (err) => toast.error(getErrorMessage(err)),
  })

  const deleteModelMutation = useMutation({
    mutationFn: (id: string) => adminApi.deleteModel(id),
    onSuccess: () => {
      toast.success('已删除模型')
      setDeleteModelTarget(null)
      invalidateCatalog()
    },
    onError: (err) => toast.error(getErrorMessage(err)),
  })

  const createPriceMutation = useMutation({
    mutationFn: adminApi.createPrice,
    onSuccess: (created) => {
      toast.success(`模型「${created.modelName}」定价已生效`)
      setPriceDialogOpen(false)
      setPriceForm(INITIAL_PRICE_FORM)
      void queryClient.invalidateQueries({ queryKey: ['admin', 'prices'] })
    },
    onError: (err) => toast.error(getErrorMessage(err)),
  })

  const openCreateProvider = (category: ProviderCategory) => {
    setEditingProvider(null)
    const count = category === 'llm' ? llmProviders.length : searchProviders.length
    setProviderForm(emptyProviderForm(category, count === 0))
    setProviderDialogOpen(true)
  }

  const openEditProvider = (provider: ProviderView) => {
    setEditingProvider(provider)
    const extra = provider.extraConfig ?? {}
    setProviderForm({
      category: provider.category === 'search' ? 'search' : 'llm',
      protocol: provider.protocol || (provider.category === 'search' ? 'tavily' : 'openai_responses'),
      name: provider.name,
      baseUrl: provider.baseUrl,
      apiKey: '',
      clearApiKey: false,
      weight: String(provider.weight),
      priority: String(provider.priority),
      rpmLimit: String(provider.rpmLimit),
      tpmLimit: String(provider.tpmLimit),
      timeoutSeconds: String(
        extra.timeoutSeconds ?? (provider.category === 'search' ? 30 : 600),
      ),
      cacheTtlSeconds: String(extra.cacheTtlSeconds ?? 600),
      isDefault: provider.isDefault,
      enabled: provider.enabled,
    })
    setProviderDialogOpen(true)
  }

  const handleCategoryChange = (nextCategory: ProviderCategory) => {
    setProviderForm((s) => {
      const nextProtocol = nextCategory === 'search' ? 'tavily' : 'openai_responses'
      const isDefaultUrl =
        !s.baseUrl.trim() ||
        s.baseUrl.trim() === 'https://api.openai.com/v1' ||
        s.baseUrl.trim() === 'https://api.tavily.com'
      const nextBaseUrl = isDefaultUrl
        ? nextCategory === 'search'
          ? 'https://api.tavily.com'
          : 'https://api.openai.com/v1'
        : s.baseUrl
      const nextTimeout =
        s.timeoutSeconds === '600' || s.timeoutSeconds === '30' || !s.timeoutSeconds
          ? nextCategory === 'search'
            ? '30'
            : '600'
          : s.timeoutSeconds
      const count = nextCategory === 'llm' ? llmProviders.length : searchProviders.length
      return {
        ...s,
        category: nextCategory,
        protocol: nextProtocol,
        baseUrl: nextBaseUrl,
        timeoutSeconds: nextTimeout,
        isDefault: count === 0,
      }
    })
  }

  const handleSaveProvider = (e: FormEvent<HTMLFormElement>) => {
    e.preventDefault()
    if (!providerForm.name.trim() || !providerForm.baseUrl.trim()) {
      toast.error('请填写服务商名称与接口地址')
      return
    }
    if (providerForm.apiKey.trim() && providerForm.clearApiKey) {
      toast.error('请勿同时填写新密钥并勾选清除密钥')
      return
    }
    const weight = Math.max(1, Number.parseInt(providerForm.weight || '100', 10) || 100)
    const priority = Number.parseInt(providerForm.priority || '10', 10) || 10
    const rpmLimit = Math.max(0, Number.parseInt(providerForm.rpmLimit || '0', 10) || 0)
    const tpmLimit = Math.max(0, Number.parseInt(providerForm.tpmLimit || '0', 10) || 0)
    const timeoutSeconds = Math.max(5, Number.parseInt(providerForm.timeoutSeconds || '30', 10) || 30)
    const cacheTtlSeconds = Math.max(0, Number.parseInt(providerForm.cacheTtlSeconds || '600', 10) || 0)
    const extraConfig =
      providerForm.category === 'search'
        ? { timeoutSeconds, cacheTtlSeconds }
        : { timeoutSeconds }

    if (editingProvider) {
      updateProviderMutation.mutate({
        id: editingProvider.id,
        payload: {
          name: providerForm.name.trim(),
          baseUrl: providerForm.baseUrl.trim(),
          ...(providerForm.apiKey.trim() ? { apiKey: providerForm.apiKey.trim() } : {}),
          clearApiKey: providerForm.clearApiKey,
          weight,
          priority,
          enabled: providerForm.enabled,
          rpmLimit,
          tpmLimit,
          extraConfig,
          isDefault: providerForm.isDefault,
        },
      })
      return
    }

    createProviderMutation.mutate({
      name: providerForm.name.trim(),
      category: providerForm.category,
      protocol: providerForm.protocol || (providerForm.category === 'search' ? 'tavily' : 'openai_responses'),
      baseUrl: providerForm.baseUrl.trim(),
      ...(providerForm.apiKey.trim() ? { apiKey: providerForm.apiKey.trim() } : {}),
      weight,
      priority,
      enabled: providerForm.enabled,
      rpmLimit,
      tpmLimit,
      extraConfig,
      isDefault: providerForm.isDefault,
    })
  }

  const handleTestProvider = async (provider: ProviderView) => {
    setTestingId(provider.id)
    try {
      const res = await adminApi.testProvider(provider.id)
      if (res.ok) {
        const extra =
          provider.category === 'llm' && res.modelsFound > 0
            ? `，发现 ${res.modelsFound} 个可用模型`
            : ''
        toast.success(`连接正常（耗时 ${res.latencyMs} ms${extra}）`)
      } else {
        toast.error(translateProbeError(res.message))
      }
    } catch (err) {
      toast.error(getErrorMessage(err))
    } finally {
      setTestingId(null)
    }
  }

  const openCreateModel = () => {
    const defaultProviderId =
      llmProviders.find((p) => p.isDefault)?.id ?? llmProviders[0]?.id ?? ''
    setEditingModel(null)
    setModelForm(emptyModelForm(defaultProviderId))
    setModelDialogOpen(true)
  }

  const openEditModel = (model: ProviderModelView) => {
    setEditingModel(model)
    setModelForm({
      providerId: model.providerId,
      modelId: model.modelId,
      displayName: model.displayName,
      modelType: model.modelType,
      maxInputTokens: String(model.maxInputTokens),
      maxOutputTokens: String(model.maxOutputTokens),
      embeddingDimensions: String(model.embeddingDimensions || 1536),
      supportsReasoning: model.supportsReasoning,
      supportsVision: model.supportsVision,
      defaultReasoningEffort: model.defaultReasoningEffort || 'medium',
      isDefault: model.isDefault,
      enabled: model.enabled,
      sortOrder: String(model.sortOrder),
    })
    setModelDialogOpen(true)
  }

  const handleSaveModel = (e: FormEvent<HTMLFormElement>) => {
    e.preventDefault()
    if (!modelForm.providerId || !modelForm.modelId.trim()) {
      toast.error('请选择所属服务商并填写模型标识')
      return
    }
    const isEmbed = modelForm.modelType === 'embedding'
    saveModelMutation.mutate({
      id: editingModel?.id,
      payload: {
        providerId: modelForm.providerId,
        modelId: modelForm.modelId.trim(),
        displayName: modelForm.displayName.trim() || modelForm.modelId.trim(),
        modelType: modelForm.modelType,
        maxInputTokens: Math.max(0, Number.parseInt(modelForm.maxInputTokens || '272000', 10) || 0),
        maxOutputTokens: isEmbed
          ? 0
          : Math.max(0, Number.parseInt(modelForm.maxOutputTokens || '128000', 10) || 0),
        embeddingDimensions: isEmbed
          ? Math.max(0, Number.parseInt(modelForm.embeddingDimensions || '1536', 10) || 1536)
          : 0,
        supportsReasoning: !isEmbed && modelForm.supportsReasoning,
        supportsVision: !isEmbed && modelForm.supportsVision,
        defaultReasoningEffort: isEmbed ? 'off' : modelForm.defaultReasoningEffort,
        isDefault: modelForm.isDefault,
        enabled: modelForm.enabled,
        sortOrder: Number.parseInt(modelForm.sortOrder || '50', 10) || 50,
      },
    })
  }

  const handleCreatePrice = (e: FormEvent<HTMLFormElement>) => {
    e.preventDefault()
    const modelName = priceForm.modelName.trim()
    const inputUsd = Number.parseFloat(priceForm.inputUsdPer1M)
    const cachedUsd = Number.parseFloat(priceForm.cachedInputUsdPer1M || '0')
    const outputUsd = Number.parseFloat(priceForm.outputUsdPer1M)

    if (!modelName) {
      toast.error('请输入模型名称')
      return
    }
    if (
      !Number.isFinite(inputUsd) ||
      inputUsd < 0 ||
      !Number.isFinite(cachedUsd) ||
      cachedUsd < 0 ||
      !Number.isFinite(outputUsd) ||
      outputUsd < 0
    ) {
      toast.error('请输入不小于 0 的合法单价')
      return
    }

    createPriceMutation.mutate({
      modelName,
      inputMicrosPer1M: Math.round(inputUsd * 1_000_000),
      cachedInputMicrosPer1M: Math.round(cachedUsd * 1_000_000),
      outputMicrosPer1M: Math.round(outputUsd * 1_000_000),
    })
  }

  const isFetching =
    providersQuery.isFetching || modelsQuery.isFetching || pricesQuery.isFetching
  const savingProvider = createProviderMutation.isPending || updateProviderMutation.isPending

  const renderPrimaryAction = () => {
    if (tab === 'llm') {
      return (
        <Button type="button" size="sm" onClick={() => openCreateProvider('llm')}>
          <Plus className="size-3.5" />
          新增大模型服务商
        </Button>
      )
    }
    if (tab === 'models') {
      return (
        <Button
          type="button"
          size="sm"
          disabled={llmProviders.length === 0}
          onClick={openCreateModel}
        >
          <Plus className="size-3.5" />
          新增模型
        </Button>
      )
    }
    if (tab === 'search') {
      return (
        <Button type="button" size="sm" onClick={() => openCreateProvider('search')}>
          <Plus className="size-3.5" />
          新增搜索服务
        </Button>
      )
    }
    return (
      <Button type="button" size="sm" onClick={() => setPriceDialogOpen(true)}>
        <DollarSign className="size-3.5" />
        新增定价
      </Button>
    )
  }

  return (
    <div className="mx-auto max-w-7xl space-y-5">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <h2 className="text-lg font-semibold tracking-tight">模型与服务商</h2>
        <div className="flex items-center gap-2">
          <Button
            type="button"
            variant="outline"
            size="sm"
            disabled={isFetching}
            onClick={() => {
              void providersQuery.refetch()
              void modelsQuery.refetch()
              void pricesQuery.refetch()
            }}
          >
            <RefreshCw className={`size-3.5 ${isFetching ? 'animate-spin' : ''}`} />
            刷新
          </Button>
          {renderPrimaryAction()}
        </div>
      </div>

      <Tabs
        value={tab}
        onValueChange={(v) => {
          if (v) setTab(v as 'llm' | 'models' | 'search' | 'prices')
        }}
      >
        <TabsList>
          <TabsTrigger value="llm">大模型服务商（{llmProviders.length}）</TabsTrigger>
          <TabsTrigger value="models">可用模型（{allModels.length}）</TabsTrigger>
          <TabsTrigger value="search">联网搜索服务（{searchProviders.length}）</TabsTrigger>
          <TabsTrigger value="prices">模型价格表（{prices.length}）</TabsTrigger>
        </TabsList>

        <TabsContent value="llm" className="mt-4">
          <Card>
            <CardContent className="p-0">
              {providersQuery.isLoading ? (
                <div className="space-y-3 p-6">
                  <Skeleton className="h-10 w-full rounded-xl" />
                  <Skeleton className="h-10 w-full rounded-xl" />
                </div>
              ) : llmProviders.length === 0 ? (
                <div className="p-6">
                  <EmptyState
                    icon={<Cpu className="size-5" />}
                    title="暂无大模型服务商"
                    action={
                      <Button type="button" size="sm" onClick={() => openCreateProvider('llm')}>
                        <Plus className="size-3.5" />
                        新增大模型服务商
                      </Button>
                    }
                  />
                </div>
              ) : (
                <Table>
                  <TableHeader>
                    <TableRow>
                      <TableHead>服务商</TableHead>
                      <TableHead>接口地址</TableHead>
                      <TableHead>密钥状态</TableHead>
                      <TableHead className="text-right">模型数</TableHead>
                      <TableHead className="text-right">优先级 / 权重</TableHead>
                      <TableHead>启用</TableHead>
                      <TableHead className="text-right">操作</TableHead>
                    </TableRow>
                  </TableHeader>
                  <TableBody>
                    {llmProviders.map((p) => (
                      <TableRow key={p.id}>
                        <TableCell>
                          <div className="flex items-center gap-1.5">
                            <span className="font-medium">{p.name}</span>
                            {p.isDefault ? (
                              <Badge variant="outline" className={toneBadgeClass('default')}>
                                默认
                              </Badge>
                            ) : null}
                          </div>
                          <div className="text-xs text-muted-foreground">
                            {formatProtocol(p.protocol)}
                          </div>
                        </TableCell>
                        <TableCell className="max-w-60 truncate font-mono text-xs text-muted-foreground">
                          {p.baseUrl}
                        </TableCell>
                        <TableCell>
                          {p.hasApiKey ? (
                            <div className="flex items-center gap-1.5">
                              <Badge variant="outline" className={toneBadgeClass('success')}>
                                已配置
                              </Badge>
                              {p.apiKeyHint ? (
                                <span className="font-mono text-xs text-muted-foreground">
                                  {p.apiKeyHint}
                                </span>
                              ) : null}
                            </div>
                          ) : (
                            <Badge variant="outline" className={toneBadgeClass('warning')}>
                              未配置
                            </Badge>
                          )}
                        </TableCell>
                        <TableCell className="text-right tabular-nums text-muted-foreground">
                          {p.modelCount} 个
                        </TableCell>
                        <TableCell className="text-right tabular-nums text-xs text-muted-foreground">
                          P{p.priority} · {p.weight}
                        </TableCell>
                        <TableCell>
                          <Switch
                            checked={p.enabled}
                            disabled={toggleProviderMutation.isPending}
                            onCheckedChange={(checked) => {
                              if (!checked) {
                                setPendingDisableProvider(p)
                              } else {
                                toggleProviderMutation.mutate({ id: p.id, enabled: true })
                              }
                            }}
                          />
                        </TableCell>
                        <TableCell className="text-right">
                          <div className="inline-flex items-center gap-1">
                            <Button
                              type="button"
                              variant="ghost"
                              size="xs"
                              disabled={testingId === p.id}
                              onClick={() => void handleTestProvider(p)}
                            >
                              {testingId === p.id ? (
                                <Loader2 className="size-3.5 animate-spin" />
                              ) : (
                                <Zap className="size-3.5" />
                              )}
                              测试
                            </Button>
                            <Button
                              type="button"
                              variant="ghost"
                              size="xs"
                              onClick={() => openEditProvider(p)}
                            >
                              <Pencil className="size-3.5" />
                              编辑
                            </Button>
                            <Button
                              type="button"
                              variant="ghost"
                              size="icon-xs"
                              className="text-destructive hover:text-destructive"
                              onClick={() => setDeleteProviderTarget(p)}
                            >
                              <Trash2 className="size-3.5" />
                            </Button>
                          </div>
                        </TableCell>
                      </TableRow>
                    ))}
                  </TableBody>
                </Table>
              )}
            </CardContent>
          </Card>
        </TabsContent>

        <TabsContent value="models" className="mt-4 space-y-4">
          <div className="flex items-center gap-2">
            <Select
              value={modelTypeFilter}
              onValueChange={(v) => {
                if (v) setModelTypeFilter(v as 'all' | ProviderModelType)
              }}
            >
              <SelectTrigger className="w-40 cursor-pointer">
                <SelectValue />
              </SelectTrigger>
              <SelectContent>
                <SelectItem value="all">全部模型类型</SelectItem>
                <SelectItem value="chat">对话模型</SelectItem>
                <SelectItem value="embedding">向量模型</SelectItem>
              </SelectContent>
            </Select>
          </div>

          <Card>
            <CardContent className="p-0">
              {modelsQuery.isLoading ? (
                <div className="space-y-3 p-6">
                  <Skeleton className="h-10 w-full rounded-xl" />
                  <Skeleton className="h-10 w-full rounded-xl" />
                </div>
              ) : filteredModels.length === 0 ? (
                <div className="p-6">
                  <EmptyState
                    icon={<Sparkles className="size-5" />}
                    title="暂无可用模型"
                    action={
                      <Button
                        type="button"
                        size="sm"
                        disabled={llmProviders.length === 0}
                        onClick={openCreateModel}
                      >
                        <Plus className="size-3.5" />
                        新增模型
                      </Button>
                    }
                  />
                </div>
              ) : (
                <Table>
                  <TableHeader>
                    <TableRow>
                      <TableHead>模型名称</TableHead>
                      <TableHead>模型标识</TableHead>
                      <TableHead>所属服务商</TableHead>
                      <TableHead>类型</TableHead>
                      <TableHead>容量 / 维度</TableHead>
                      <TableHead>默认思考与能力</TableHead>
                      <TableHead>启用</TableHead>
                      <TableHead className="text-right">操作</TableHead>
                    </TableRow>
                  </TableHeader>
                  <TableBody>
                    {filteredModels.map((m) => {
                      const typeMeta = formatModelType(m.modelType)
                      return (
                        <TableRow key={m.id}>
                          <TableCell>
                            <div className="flex items-center gap-1.5">
                              <span className="font-medium">{m.displayName}</span>
                              {m.isDefault ? (
                                <Badge variant="outline" className={toneBadgeClass('default')}>
                                  默认
                                </Badge>
                              ) : null}
                            </div>
                          </TableCell>
                          <TableCell className="font-mono text-xs text-muted-foreground">
                            {m.modelId}
                          </TableCell>
                          <TableCell className="text-xs text-muted-foreground">
                            {m.providerName || '—'}
                          </TableCell>
                          <TableCell>
                            <Badge variant="outline" className={toneBadgeClass(typeMeta.tone)}>
                              {typeMeta.label}
                            </Badge>
                          </TableCell>
                          <TableCell className="text-xs text-muted-foreground tabular-nums">
                            {m.modelType === 'embedding'
                              ? `${formatCompactNumber(m.embeddingDimensions)} 维`
                              : `入 ${formatCompactNumber(m.maxInputTokens)} / 出 ${formatCompactNumber(m.maxOutputTokens)}`}
                          </TableCell>
                          <TableCell className="text-xs">
                            {m.modelType === 'embedding' ? (
                              <span className="text-muted-foreground">—</span>
                            ) : (
                              <div className="flex flex-wrap items-center gap-1">
                                <span className="text-muted-foreground">
                                  {formatReasoningEffort(m.defaultReasoningEffort)}
                                </span>
                                {m.supportsReasoning ? (
                                  <Badge variant="secondary" className="text-[10px]">
                                    深度思考
                                  </Badge>
                                ) : null}
                                {m.supportsVision ? (
                                  <Badge variant="secondary" className="text-[10px]">
                                    识图
                                  </Badge>
                                ) : null}
                              </div>
                            )}
                          </TableCell>
                          <TableCell>
                            <Switch
                              checked={m.enabled}
                              disabled={toggleModelMutation.isPending}
                              onCheckedChange={(checked) =>
                                toggleModelMutation.mutate({ id: m.id, enabled: checked })
                              }
                            />
                          </TableCell>
                          <TableCell className="text-right">
                            <div className="inline-flex items-center gap-1">
                              <Button
                                type="button"
                                variant="ghost"
                                size="xs"
                                onClick={() => openEditModel(m)}
                              >
                                <Pencil className="size-3.5" />
                                编辑
                              </Button>
                              <Button
                                type="button"
                                variant="ghost"
                                size="icon-xs"
                                className="text-destructive hover:text-destructive"
                                onClick={() => setDeleteModelTarget(m)}
                              >
                                <Trash2 className="size-3.5" />
                              </Button>
                            </div>
                          </TableCell>
                        </TableRow>
                      )
                    })}
                  </TableBody>
                </Table>
              )}
            </CardContent>
          </Card>
        </TabsContent>

        <TabsContent value="search" className="mt-4">
          <Card>
            <CardContent className="p-0">
              {providersQuery.isLoading ? (
                <div className="space-y-3 p-6">
                  <Skeleton className="h-10 w-full rounded-xl" />
                </div>
              ) : searchProviders.length === 0 ? (
                <div className="p-6">
                  <EmptyState
                    icon={<Globe className="size-5" />}
                    title="尚未配置联网搜索服务（如 Tavily）"
                    action={
                      <Button type="button" size="sm" onClick={() => openCreateProvider('search')}>
                        <Plus className="size-3.5" />
                        新增搜索服务
                      </Button>
                    }
                  />
                </div>
              ) : (
                <Table>
                  <TableHeader>
                    <TableRow>
                      <TableHead>搜索服务</TableHead>
                      <TableHead>接口地址</TableHead>
                      <TableHead>密钥状态</TableHead>
                      <TableHead className="text-right">结果缓存 / 超时</TableHead>
                      <TableHead>启用</TableHead>
                      <TableHead>更新时间</TableHead>
                      <TableHead className="text-right">操作</TableHead>
                    </TableRow>
                  </TableHeader>
                  <TableBody>
                    {searchProviders.map((p) => (
                      <TableRow key={p.id}>
                        <TableCell>
                          <div className="flex items-center gap-1.5">
                            <span className="font-medium">{p.name}</span>
                            {p.isDefault ? (
                              <Badge variant="outline" className={toneBadgeClass('default')}>
                                默认
                              </Badge>
                            ) : null}
                          </div>
                          <div className="text-xs text-muted-foreground">
                            {formatProtocol(p.protocol)}
                          </div>
                        </TableCell>
                        <TableCell className="max-w-60 truncate font-mono text-xs text-muted-foreground">
                          {p.baseUrl}
                        </TableCell>
                        <TableCell>
                          {p.hasApiKey ? (
                            <div className="flex items-center gap-1.5">
                              <Badge variant="outline" className={toneBadgeClass('success')}>
                                已配置
                              </Badge>
                              {p.apiKeyHint ? (
                                <span className="font-mono text-xs text-muted-foreground">
                                  {p.apiKeyHint}
                                </span>
                              ) : null}
                            </div>
                          ) : (
                            <Badge variant="outline" className={toneBadgeClass('warning')}>
                              未配置
                            </Badge>
                          )}
                        </TableCell>
                        <TableCell className="text-right text-xs text-muted-foreground tabular-nums">
                          缓存 {p.extraConfig?.cacheTtlSeconds ?? 600} 秒 · 超时{' '}
                          {p.extraConfig?.timeoutSeconds ?? 30} 秒
                        </TableCell>
                        <TableCell>
                          <Switch
                            checked={p.enabled}
                            disabled={toggleProviderMutation.isPending}
                            onCheckedChange={(checked) => {
                              if (!checked) {
                                setPendingDisableProvider(p)
                              } else {
                                toggleProviderMutation.mutate({ id: p.id, enabled: true })
                              }
                            }}
                          />
                        </TableCell>
                        <TableCell className="text-xs text-muted-foreground tabular-nums">
                          {formatDateTime(p.updatedAt)}
                        </TableCell>
                        <TableCell className="text-right">
                          <div className="inline-flex items-center gap-1">
                            <Button
                              type="button"
                              variant="ghost"
                              size="xs"
                              disabled={testingId === p.id}
                              onClick={() => void handleTestProvider(p)}
                            >
                              {testingId === p.id ? (
                                <Loader2 className="size-3.5 animate-spin" />
                              ) : (
                                <Zap className="size-3.5" />
                              )}
                              测试
                            </Button>
                            <Button
                              type="button"
                              variant="ghost"
                              size="xs"
                              onClick={() => openEditProvider(p)}
                            >
                              <Pencil className="size-3.5" />
                              编辑
                            </Button>
                            <Button
                              type="button"
                              variant="ghost"
                              size="icon-xs"
                              className="text-destructive hover:text-destructive"
                              onClick={() => setDeleteProviderTarget(p)}
                            >
                              <Trash2 className="size-3.5" />
                            </Button>
                          </div>
                        </TableCell>
                      </TableRow>
                    ))}
                  </TableBody>
                </Table>
              )}
            </CardContent>
          </Card>
        </TabsContent>

        <TabsContent value="prices" className="mt-4">
          <Card>
            <CardContent className="p-0">
              {pricesQuery.isLoading ? (
                <div className="space-y-3 p-6">
                  <Skeleton className="h-10 w-full rounded-xl" />
                </div>
              ) : prices.length === 0 ? (
                <div className="p-6">
                  <EmptyState
                    icon={<DollarSign className="size-5" />}
                    title="尚未配置模型定价记录"
                    action={
                      <Button type="button" size="sm" onClick={() => setPriceDialogOpen(true)}>
                        <Plus className="size-3.5" />
                        新增定价
                      </Button>
                    }
                  />
                </div>
              ) : (
                <Table>
                  <TableHeader>
                    <TableRow>
                      <TableHead>模型名称</TableHead>
                      <TableHead className="text-right">输入单价（/ 百万 Token）</TableHead>
                      <TableHead className="text-right">缓存命中单价（/ 百万 Token）</TableHead>
                      <TableHead className="text-right">输出单价（/ 百万 Token）</TableHead>
                      <TableHead>生效时间</TableHead>
                      <TableHead>录入时间</TableHead>
                    </TableRow>
                  </TableHeader>
                  <TableBody>
                    {prices.map((price) => (
                      <TableRow key={price.id}>
                        <TableCell className="font-medium">{price.modelName}</TableCell>
                        <TableCell className="text-right font-medium tabular-nums">
                          {formatUsdPer1M(price.inputMicrosPer1M)}
                        </TableCell>
                        <TableCell className="text-right text-muted-foreground tabular-nums">
                          {formatUsdPer1M(price.cachedInputMicrosPer1M)}
                        </TableCell>
                        <TableCell className="text-right font-medium tabular-nums">
                          {formatUsdPer1M(price.outputMicrosPer1M)}
                        </TableCell>
                        <TableCell className="text-xs text-muted-foreground tabular-nums">
                          {formatDateTime(price.effectiveFrom)}
                        </TableCell>
                        <TableCell className="text-xs text-muted-foreground tabular-nums">
                          {formatDateTime(price.createdAt)}
                        </TableCell>
                      </TableRow>
                    ))}
                  </TableBody>
                </Table>
              )}
            </CardContent>
          </Card>
        </TabsContent>
      </Tabs>

      <Dialog
        open={providerDialogOpen}
        onOpenChange={(open) => {
          setProviderDialogOpen(open)
          if (!open) setEditingProvider(null)
        }}
      >
        <DialogContent className="sm:max-w-lg">
          <DialogHeader>
            <DialogTitle>
              {editingProvider ? `编辑服务商 · ${editingProvider.name}` : '新增服务商'}
            </DialogTitle>
          </DialogHeader>
          <form onSubmit={handleSaveProvider} className="space-y-4">
            <div className="grid grid-cols-2 gap-3">
              <div className="space-y-1.5">
                <Label>服务商类型</Label>
                <Select
                  value={providerForm.category}
                  disabled={Boolean(editingProvider)}
                  onValueChange={(v) => {
                    if (v) handleCategoryChange(v as ProviderCategory)
                  }}
                >
                  <SelectTrigger className="cursor-pointer">
                    <SelectValue />
                  </SelectTrigger>
                  <SelectContent>
                    <SelectItem value="llm">大模型服务商</SelectItem>
                    <SelectItem value="search">联网搜索服务</SelectItem>
                  </SelectContent>
                </Select>
              </div>
              <div className="space-y-1.5">
                <Label>接入协议</Label>
                <Select
                  value={providerForm.protocol}
                  disabled={Boolean(editingProvider)}
                  onValueChange={(v) => {
                    if (v) setProviderForm((s) => ({ ...s, protocol: v }))
                  }}
                >
                  <SelectTrigger className="cursor-pointer">
                    <SelectValue />
                  </SelectTrigger>
                  <SelectContent>
                    {providerForm.category === 'search' ? (
                      <SelectItem value="tavily">Tavily 联网搜索</SelectItem>
                    ) : (
                      <SelectItem value="openai_responses">OpenAI 兼容接口</SelectItem>
                    )}
                  </SelectContent>
                </Select>
              </div>
            </div>

            <div className="space-y-1.5">
              <Label htmlFor="provider-name">服务名称</Label>
              <Input
                id="provider-name"
                placeholder={providerForm.category === 'search' ? '例如：Tavily 主节点' : '例如：OpenAI 主节点'}
                value={providerForm.name}
                onChange={(e) => setProviderForm((s) => ({ ...s, name: e.target.value }))}
              />
            </div>

            <div className="space-y-1.5">
              <Label htmlFor="provider-url">接口地址</Label>
              <Input
                id="provider-url"
                placeholder={
                  providerForm.category === 'search'
                    ? 'https://api.tavily.com'
                    : 'https://api.openai.com/v1'
                }
                value={providerForm.baseUrl}
                onChange={(e) => setProviderForm((s) => ({ ...s, baseUrl: e.target.value }))}
              />
            </div>

            <div className="space-y-1.5">
              <Label htmlFor="provider-key">
                {editingProvider ? '更新 API 密钥（留空保持当前密钥）' : 'API 密钥'}
              </Label>
              <Input
                id="provider-key"
                type="password"
                placeholder={
                  editingProvider
                    ? editingProvider.hasApiKey
                      ? `已配置（${editingProvider.apiKeyHint || '****'}），留空不变`
                      : '输入密钥以启用该服务'
                    : providerForm.category === 'search'
                      ? 'tvly-...'
                      : 'sk-...'
                }
                value={providerForm.apiKey}
                onChange={(e) =>
                  setProviderForm((s) => ({ ...s, apiKey: e.target.value, clearApiKey: false }))
                }
              />
              {editingProvider?.hasApiKey ? (
                <label className="flex cursor-pointer items-center gap-2 pt-1 text-xs text-muted-foreground">
                  <input
                    type="checkbox"
                    checked={providerForm.clearApiKey}
                    onChange={(e) =>
                      setProviderForm((s) => ({
                        ...s,
                        clearApiKey: e.target.checked,
                        apiKey: e.target.checked ? '' : s.apiKey,
                      }))
                    }
                  />
                  清除已保存的 API 密钥
                </label>
              ) : null}
            </div>

            {providerForm.category === 'search' ? (
              <div className="grid grid-cols-2 gap-3">
                <div className="space-y-1.5">
                  <Label htmlFor="provider-timeout">请求超时（秒）</Label>
                  <Input
                    id="provider-timeout"
                    type="number"
                    min={5}
                    value={providerForm.timeoutSeconds}
                    onChange={(e) =>
                      setProviderForm((s) => ({ ...s, timeoutSeconds: e.target.value }))
                    }
                  />
                </div>
                <div className="space-y-1.5">
                  <Label htmlFor="provider-cache">搜索结果缓存（秒）</Label>
                  <Input
                    id="provider-cache"
                    type="number"
                    min={0}
                    value={providerForm.cacheTtlSeconds}
                    onChange={(e) =>
                      setProviderForm((s) => ({ ...s, cacheTtlSeconds: e.target.value }))
                    }
                  />
                </div>
              </div>
            ) : (
              <>
                <div className="grid grid-cols-3 gap-3">
                  <div className="space-y-1.5">
                    <Label htmlFor="provider-priority">优先级</Label>
                    <Input
                      id="provider-priority"
                      type="number"
                      value={providerForm.priority}
                      onChange={(e) => setProviderForm((s) => ({ ...s, priority: e.target.value }))}
                    />
                  </div>
                  <div className="space-y-1.5">
                    <Label htmlFor="provider-weight">权重</Label>
                    <Input
                      id="provider-weight"
                      type="number"
                      min={1}
                      value={providerForm.weight}
                      onChange={(e) => setProviderForm((s) => ({ ...s, weight: e.target.value }))}
                    />
                  </div>
                  <div className="space-y-1.5">
                    <Label htmlFor="provider-llm-timeout">超时（秒）</Label>
                    <Input
                      id="provider-llm-timeout"
                      type="number"
                      min={10}
                      value={providerForm.timeoutSeconds}
                      onChange={(e) =>
                        setProviderForm((s) => ({ ...s, timeoutSeconds: e.target.value }))
                      }
                    />
                  </div>
                </div>

                <div className="grid grid-cols-2 gap-3">
                  <div className="space-y-1.5">
                    <Label htmlFor="provider-rpm">每分钟请求上限（0 不限）</Label>
                    <Input
                      id="provider-rpm"
                      type="number"
                      min={0}
                      value={providerForm.rpmLimit}
                      onChange={(e) => setProviderForm((s) => ({ ...s, rpmLimit: e.target.value }))}
                    />
                  </div>
                  <div className="space-y-1.5">
                    <Label htmlFor="provider-tpm">每分钟 Token 上限（0 不限）</Label>
                    <Input
                      id="provider-tpm"
                      type="number"
                      min={0}
                      value={providerForm.tpmLimit}
                      onChange={(e) => setProviderForm((s) => ({ ...s, tpmLimit: e.target.value }))}
                    />
                  </div>
                </div>
              </>
            )}

            <div className="grid grid-cols-2 gap-3">
              <div className="flex items-center justify-between rounded-xl bg-muted/40 px-3.5 py-2.5">
                <Label htmlFor="provider-default" className="cursor-pointer">
                  设为默认
                </Label>
                <Switch
                  id="provider-default"
                  checked={providerForm.isDefault}
                  onCheckedChange={(checked) =>
                    setProviderForm((s) => ({ ...s, isDefault: checked }))
                  }
                />
              </div>
              <div className="flex items-center justify-between rounded-xl bg-muted/40 px-3.5 py-2.5">
                <Label htmlFor="provider-enabled" className="cursor-pointer">
                  立即启用
                </Label>
                <Switch
                  id="provider-enabled"
                  checked={providerForm.enabled}
                  onCheckedChange={(checked) => setProviderForm((s) => ({ ...s, enabled: checked }))}
                />
              </div>
            </div>

            <DialogFooter>
              <Button
                type="button"
                variant="outline"
                onClick={() => setProviderDialogOpen(false)}
                disabled={savingProvider}
              >
                取消
              </Button>
              <Button type="submit" disabled={savingProvider}>
                {savingProvider ? (
                  <>
                    <Loader2 className="size-4 animate-spin" />
                    保存中…
                  </>
                ) : (
                  '保存配置'
                )}
              </Button>
            </DialogFooter>
          </form>
        </DialogContent>
      </Dialog>

      <Dialog
        open={modelDialogOpen}
        onOpenChange={(open) => {
          setModelDialogOpen(open)
          if (!open) setEditingModel(null)
        }}
      >
        <DialogContent className="sm:max-w-lg">
          <DialogHeader>
            <DialogTitle>{editingModel ? `编辑模型 · ${editingModel.displayName}` : '新增可用模型'}</DialogTitle>
          </DialogHeader>
          <form onSubmit={handleSaveModel} className="space-y-4">
            <div className="grid grid-cols-2 gap-3">
              <div className="space-y-1.5">
                <Label>所属服务商</Label>
                <Select
                  value={modelForm.providerId}
                  onValueChange={(v) => {
                    if (v) setModelForm((s) => ({ ...s, providerId: v }))
                  }}
                >
                  <SelectTrigger className="cursor-pointer">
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
              </div>
              <div className="space-y-1.5">
                <Label>模型类型</Label>
                <Select
                  value={modelForm.modelType}
                  onValueChange={(v) => {
                    if (v) setModelForm((s) => ({ ...s, modelType: v as ProviderModelType }))
                  }}
                >
                  <SelectTrigger className="cursor-pointer">
                    <SelectValue />
                  </SelectTrigger>
                  <SelectContent>
                    <SelectItem value="chat">对话模型</SelectItem>
                    <SelectItem value="embedding">向量模型</SelectItem>
                  </SelectContent>
                </Select>
              </div>
            </div>

            <div className="grid grid-cols-2 gap-3">
              <div className="space-y-1.5">
                <Label htmlFor="model-id">模型标识</Label>
                <Input
                  id="model-id"
                  placeholder={modelForm.modelType === 'embedding' ? 'text-embedding-3-small' : 'gpt-5.4'}
                  value={modelForm.modelId}
                  onChange={(e) => setModelForm((s) => ({ ...s, modelId: e.target.value }))}
                  required
                />
              </div>
              <div className="space-y-1.5">
                <Label htmlFor="model-display-name">展示名称</Label>
                <Input
                  id="model-display-name"
                  placeholder={modelForm.modelType === 'embedding' ? 'Text Embedding 3 Small' : 'GPT-5.4'}
                  value={modelForm.displayName}
                  onChange={(e) => setModelForm((s) => ({ ...s, displayName: e.target.value }))}
                />
              </div>
            </div>

            {modelForm.modelType === 'embedding' ? (
              <div className="grid grid-cols-2 gap-3">
                <div className="space-y-1.5">
                  <Label htmlFor="model-max-in">最大输入 Token</Label>
                  <Input
                    id="model-max-in"
                    type="number"
                    min={0}
                    value={modelForm.maxInputTokens}
                    onChange={(e) => setModelForm((s) => ({ ...s, maxInputTokens: e.target.value }))}
                  />
                </div>
                <div className="space-y-1.5">
                  <Label htmlFor="model-dims">向量维度</Label>
                  <Input
                    id="model-dims"
                    type="number"
                    min={1}
                    value={modelForm.embeddingDimensions}
                    onChange={(e) =>
                      setModelForm((s) => ({ ...s, embeddingDimensions: e.target.value }))
                    }
                  />
                </div>
              </div>
            ) : (
              <>
                <div className="grid grid-cols-2 gap-3">
                  <div className="space-y-1.5">
                    <Label htmlFor="model-max-in">最大输入 Token</Label>
                    <Input
                      id="model-max-in"
                      type="number"
                      min={0}
                      value={modelForm.maxInputTokens}
                      onChange={(e) =>
                        setModelForm((s) => ({ ...s, maxInputTokens: e.target.value }))
                      }
                    />
                  </div>
                  <div className="space-y-1.5">
                    <Label htmlFor="model-max-out">最大输出 Token</Label>
                    <Input
                      id="model-max-out"
                      type="number"
                      min={0}
                      value={modelForm.maxOutputTokens}
                      onChange={(e) =>
                        setModelForm((s) => ({ ...s, maxOutputTokens: e.target.value }))
                      }
                    />
                  </div>
                </div>

                <div className="grid grid-cols-2 gap-3">
                  <div className="space-y-1.5">
                    <Label>默认思考深度</Label>
                    <Select
                      value={modelForm.defaultReasoningEffort}
                      onValueChange={(v) => {
                        if (v) setModelForm((s) => ({ ...s, defaultReasoningEffort: v }))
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
                  <div className="space-y-1.5">
                    <Label htmlFor="model-sort">排序权重（小靠前）</Label>
                    <Input
                      id="model-sort"
                      type="number"
                      value={modelForm.sortOrder}
                      onChange={(e) => setModelForm((s) => ({ ...s, sortOrder: e.target.value }))}
                    />
                  </div>
                </div>

                <div className="grid grid-cols-2 gap-3">
                  <div className="flex items-center justify-between rounded-xl bg-muted/40 px-3.5 py-2.5">
                    <Label className="cursor-pointer">支持深度思考</Label>
                    <Switch
                      checked={modelForm.supportsReasoning}
                      onCheckedChange={(checked) =>
                        setModelForm((s) => ({ ...s, supportsReasoning: checked }))
                      }
                    />
                  </div>
                  <div className="flex items-center justify-between rounded-xl bg-muted/40 px-3.5 py-2.5">
                    <Label className="cursor-pointer">支持多模态识图</Label>
                    <Switch
                      checked={modelForm.supportsVision}
                      onCheckedChange={(checked) =>
                        setModelForm((s) => ({ ...s, supportsVision: checked }))
                      }
                    />
                  </div>
                </div>
              </>
            )}

            <div className="grid grid-cols-2 gap-3">
              <div className="flex items-center justify-between rounded-xl bg-muted/40 px-3.5 py-2.5">
                <Label className="cursor-pointer">设为该类型默认</Label>
                <Switch
                  checked={modelForm.isDefault}
                  onCheckedChange={(checked) => setModelForm((s) => ({ ...s, isDefault: checked }))}
                />
              </div>
              <div className="flex items-center justify-between rounded-xl bg-muted/40 px-3.5 py-2.5">
                <Label className="cursor-pointer">立即启用</Label>
                <Switch
                  checked={modelForm.enabled}
                  onCheckedChange={(checked) => setModelForm((s) => ({ ...s, enabled: checked }))}
                />
              </div>
            </div>

            <DialogFooter>
              <Button type="button" variant="outline" onClick={() => setModelDialogOpen(false)}>
                取消
              </Button>
              <Button type="submit" disabled={saveModelMutation.isPending}>
                {saveModelMutation.isPending ? (
                  <>
                    <Loader2 className="size-4 animate-spin" />
                    保存中…
                  </>
                ) : (
                  '保存模型'
                )}
              </Button>
            </DialogFooter>
          </form>
        </DialogContent>
      </Dialog>

      <Dialog open={priceDialogOpen} onOpenChange={setPriceDialogOpen}>
        <DialogContent className="sm:max-w-md">
          <DialogHeader>
            <DialogTitle>配置模型定价</DialogTitle>
          </DialogHeader>
          <form onSubmit={handleCreatePrice} className="space-y-4">
            <div className="space-y-1.5">
              <Label htmlFor="price-model">模型名称</Label>
              <Input
                id="price-model"
                placeholder="例如：gpt-5.4"
                value={priceForm.modelName}
                onChange={(e) => setPriceForm((s) => ({ ...s, modelName: e.target.value }))}
              />
            </div>

            <div className="space-y-1.5">
              <Label htmlFor="price-input">输入单价（美元 / 百万 Token）</Label>
              <Input
                id="price-input"
                type="number"
                step="0.0001"
                min={0}
                placeholder="例如：1.25"
                value={priceForm.inputUsdPer1M}
                onChange={(e) => setPriceForm((s) => ({ ...s, inputUsdPer1M: e.target.value }))}
              />
            </div>

            <div className="space-y-1.5">
              <Label htmlFor="price-cached">缓存命中输入单价（美元 / 百万 Token）</Label>
              <Input
                id="price-cached"
                type="number"
                step="0.0001"
                min={0}
                placeholder="例如：0.125"
                value={priceForm.cachedInputUsdPer1M}
                onChange={(e) =>
                  setPriceForm((s) => ({ ...s, cachedInputUsdPer1M: e.target.value }))
                }
              />
            </div>

            <div className="space-y-1.5">
              <Label htmlFor="price-output">输出单价（美元 / 百万 Token）</Label>
              <Input
                id="price-output"
                type="number"
                step="0.0001"
                min={0}
                placeholder="例如：10.00"
                value={priceForm.outputUsdPer1M}
                onChange={(e) => setPriceForm((s) => ({ ...s, outputUsdPer1M: e.target.value }))}
              />
            </div>

            <DialogFooter>
              <Button
                type="button"
                variant="outline"
                onClick={() => setPriceDialogOpen(false)}
                disabled={createPriceMutation.isPending}
              >
                取消
              </Button>
              <Button type="submit" disabled={createPriceMutation.isPending}>
                {createPriceMutation.isPending ? (
                  <>
                    <Loader2 className="size-4 animate-spin" />
                    发布中…
                  </>
                ) : (
                  '生效定价'
                )}
              </Button>
            </DialogFooter>
          </form>
        </DialogContent>
      </Dialog>

      <ConfirmDialog
        open={Boolean(pendingDisableProvider)}
        onOpenChange={(open) => {
          if (!open) setPendingDisableProvider(null)
        }}
        title={`停用服务商 · ${pendingDisableProvider?.name ?? ''}`}
        description={
          pendingDisableProvider?.category === 'search'
            ? '停用后依赖该联网搜索服务的助手将无法获取实时网页内容，可随时重新启用。'
            : '停用后新发起的对话将不再路由至此服务商；若当前无其他可用服务商，可能导致助手无法回复，可随时重新启用。'
        }
        confirmLabel="确认停用"
        loading={toggleProviderMutation.isPending}
        onConfirm={() => {
          if (pendingDisableProvider) {
            toggleProviderMutation.mutate({ id: pendingDisableProvider.id, enabled: false })
          }
        }}
      />

      <ConfirmDialog
        open={Boolean(deleteProviderTarget)}
        onOpenChange={(open) => {
          if (!open) setDeleteProviderTarget(null)
        }}
        title={`删除服务商 · ${deleteProviderTarget?.name ?? ''}`}
        description={
          deleteProviderTarget?.category === 'search'
            ? '删除后该联网搜索服务及其密钥将被永久移除，无法恢复。'
            : '删除后该服务商及其下挂载的全部可用模型配置将被永久移除，无法恢复。'
        }
        confirmLabel="确认删除"
        loading={deleteProviderMutation.isPending}
        onConfirm={() => {
          if (deleteProviderTarget) {
            deleteProviderMutation.mutate(deleteProviderTarget.id)
          }
        }}
      />

      <ConfirmDialog
        open={Boolean(deleteModelTarget)}
        onOpenChange={(open) => {
          if (!open) setDeleteModelTarget(null)
        }}
        title={`删除模型 · ${deleteModelTarget?.displayName ?? ''}`}
        description="删除后该模型将从可用模型目录中移除，且操作不可恢复。"
        confirmLabel="确认删除"
        loading={deleteModelMutation.isPending}
        onConfirm={() => {
          if (deleteModelTarget) {
            deleteModelMutation.mutate(deleteModelTarget.id)
          }
        }}
      />
    </div>
  )
}
