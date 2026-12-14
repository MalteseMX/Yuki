import { useState } from 'react'
import type { FormEvent } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import {
  Cpu,
  DollarSign,
  Loader2,
  Pencil,
  Plus,
  RefreshCw,
  Trash2,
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
  formatCompactNumber,
  formatDateTime,
  formatProtocol,
  formatUsdPer1M,
  toneBadgeClass,
} from '@/lib/formatters/labels'
import type { ProviderView } from '@/lib/types/admin'

interface ProviderFormState {
  name: string
  baseUrl: string
  apiKey: string
  weight: string
  priority: string
  rpmLimit: string
  tpmLimit: string
  enabled: boolean
}

const INITIAL_PROVIDER_FORM: ProviderFormState = {
  name: '',
  baseUrl: 'https://api.openai.com/v1',
  apiKey: '',
  weight: '100',
  priority: '1',
  rpmLimit: '0',
  tpmLimit: '0',
  enabled: true,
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
  const [tab, setTab] = useState<'providers' | 'prices'>('providers')
  const [providerDialogOpen, setProviderDialogOpen] = useState(false)
  const [editingProvider, setEditingProvider] = useState<ProviderView | null>(null)
  const [priceDialogOpen, setPriceDialogOpen] = useState(false)
  const [providerForm, setProviderForm] = useState<ProviderFormState>(INITIAL_PROVIDER_FORM)
  const [priceForm, setPriceForm] = useState<PriceFormState>(INITIAL_PRICE_FORM)
  const [pendingDisable, setPendingDisable] = useState<ProviderView | null>(null)
  const [deleteTarget, setDeleteTarget] = useState<ProviderView | null>(null)

  const providersQuery = useQuery({
    queryKey: ['admin', 'providers'],
    queryFn: () => adminApi.listProviders(),
  })

  const pricesQuery = useQuery({
    queryKey: ['admin', 'prices'],
    queryFn: () => adminApi.listPrices({ limit: 100 }),
  })

  const createProviderMutation = useMutation({
    mutationFn: adminApi.createProvider,
    onSuccess: () => {
      toast.success('模型服务商已新增并实时生效')
      setProviderDialogOpen(false)
      setEditingProvider(null)
      setProviderForm(INITIAL_PROVIDER_FORM)
      void queryClient.invalidateQueries({ queryKey: ['admin', 'providers'] })
    },
    onError: (err) => toast.error(getErrorMessage(err)),
  })

  const updateProviderMutation = useMutation({
    mutationFn: ({ id, payload }: { id: string; payload: Parameters<typeof adminApi.updateProvider>[1] }) =>
      adminApi.updateProvider(id, payload),
    onSuccess: (updated) => {
      toast.success(`已更新服务商「${updated.name}」`)
      setProviderDialogOpen(false)
      setEditingProvider(null)
      setProviderForm(INITIAL_PROVIDER_FORM)
      void queryClient.invalidateQueries({ queryKey: ['admin', 'providers'] })
    },
    onError: (err) => toast.error(getErrorMessage(err)),
  })

  const deleteProviderMutation = useMutation({
    mutationFn: (id: string) => adminApi.deleteProvider(id),
    onSuccess: () => {
      toast.success('已删除模型服务商')
      setDeleteTarget(null)
      void queryClient.invalidateQueries({ queryKey: ['admin', 'providers'] })
    },
    onError: (err) => toast.error(getErrorMessage(err)),
  })

  const toggleMutation = useMutation({
    mutationFn: ({ id, enabled }: { id: string; enabled: boolean }) =>
      adminApi.toggleProviderEnabled(id, enabled),
    onSuccess: (updated) => {
      toast.success(updated.enabled ? `已启用「${updated.name}」` : `已停用「${updated.name}」`)
      setPendingDisable(null)
      void queryClient.invalidateQueries({ queryKey: ['admin', 'providers'] })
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

  const openCreateProvider = () => {
    setEditingProvider(null)
    setProviderForm(INITIAL_PROVIDER_FORM)
    setProviderDialogOpen(true)
  }

  const openEditProvider = (provider: ProviderView) => {
    setEditingProvider(provider)
    setProviderForm({
      name: provider.name,
      baseUrl: provider.baseUrl,
      apiKey: '',
      weight: String(provider.weight),
      priority: String(provider.priority),
      rpmLimit: String(provider.rpmLimit),
      tpmLimit: String(provider.tpmLimit),
      enabled: provider.enabled,
    })
    setProviderDialogOpen(true)
  }

  const handleSaveProvider = (e: FormEvent<HTMLFormElement>) => {
    e.preventDefault()
    if (!providerForm.name.trim() || !providerForm.baseUrl.trim()) {
      toast.error('请填写服务商名称与接口地址')
      return
    }
    if (!editingProvider && !providerForm.apiKey.trim()) {
      toast.error('请填写访问密钥')
      return
    }
    const weight = Math.max(1, Number.parseInt(providerForm.weight || '100', 10) || 100)
    const priority = Number.parseInt(providerForm.priority || '1', 10) || 1
    const rpmLimit = Math.max(0, Number.parseInt(providerForm.rpmLimit || '0', 10) || 0)
    const tpmLimit = Math.max(0, Number.parseInt(providerForm.tpmLimit || '0', 10) || 0)

    if (editingProvider) {
      updateProviderMutation.mutate({
        id: editingProvider.id,
        payload: {
          name: providerForm.name.trim(),
          baseUrl: providerForm.baseUrl.trim(),
          ...(providerForm.apiKey.trim() ? { apiKey: providerForm.apiKey.trim() } : {}),
          weight,
          priority,
          enabled: providerForm.enabled,
          rpmLimit,
          tpmLimit,
        },
      })
      return
    }

    createProviderMutation.mutate({
      name: providerForm.name.trim(),
      baseUrl: providerForm.baseUrl.trim(),
      apiKey: providerForm.apiKey.trim(),
      weight,
      priority,
      enabled: providerForm.enabled,
      rpmLimit,
      tpmLimit,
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

  const handleSwitchToggle = (provider: ProviderView, nextEnabled: boolean) => {
    if (!nextEnabled) {
      setPendingDisable(provider)
      return
    }
    toggleMutation.mutate({ id: provider.id, enabled: true })
  }

  const providers = providersQuery.data?.items ?? []
  const prices = pricesQuery.data?.items ?? []
  const isFetching = tab === 'providers' ? providersQuery.isFetching : pricesQuery.isFetching
  const savingProvider = createProviderMutation.isPending || updateProviderMutation.isPending

  return (
    <div className="mx-auto max-w-7xl space-y-5">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <h2 className="text-lg font-semibold tracking-tight">模型与定价</h2>
        <div className="flex items-center gap-2">
          <Button
            type="button"
            variant="outline"
            size="sm"
            disabled={isFetching}
            onClick={() =>
              void (tab === 'providers' ? providersQuery.refetch() : pricesQuery.refetch())
            }
          >
            <RefreshCw className={`size-3.5 ${isFetching ? 'animate-spin' : ''}`} />
            刷新
          </Button>
          <Button
            type="button"
            variant="outline"
            size="sm"
            onClick={() => setPriceDialogOpen(true)}
          >
            <DollarSign className="size-3.5" />
            新增定价
          </Button>
          <Button type="button" size="sm" onClick={openCreateProvider}>
            <Plus className="size-3.5" />
            新增服务商
          </Button>
        </div>
      </div>

      <Tabs
        value={tab}
        onValueChange={(v) => {
          if (v) setTab(v as 'providers' | 'prices')
        }}
      >
        <TabsList>
          <TabsTrigger value="providers">模型服务商（{providers.length}）</TabsTrigger>
          <TabsTrigger value="prices">模型价格表（{prices.length}）</TabsTrigger>
        </TabsList>

        <TabsContent value="providers" className="mt-4">
          <Card>
            <CardContent className="p-0">
              {providersQuery.isLoading ? (
                <div className="space-y-3 p-6">
                  <Skeleton className="h-10 w-full rounded-xl" />
                  <Skeleton className="h-10 w-full rounded-xl" />
                  <Skeleton className="h-10 w-full rounded-xl" />
                </div>
              ) : providers.length === 0 ? (
                <div className="p-6">
                  <EmptyState
                    icon={<Cpu className="size-5" />}
                    title="暂无已接入的模型服务商"
                    action={
                      <Button type="button" size="sm" onClick={openCreateProvider}>
                        <Plus className="size-3.5" />
                        新增服务商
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
                      <TableHead>协议</TableHead>
                      <TableHead className="text-right">优先级 / 权重</TableHead>
                      <TableHead className="text-right">速率限制</TableHead>
                      <TableHead>状态</TableHead>
                      <TableHead>更新时间</TableHead>
                      <TableHead className="text-right">启停与操作</TableHead>
                    </TableRow>
                  </TableHeader>
                  <TableBody>
                    {providers.map((p) => (
                      <TableRow key={p.id}>
                        <TableCell className="font-medium">{p.name}</TableCell>
                        <TableCell className="max-w-60 truncate font-mono text-xs text-muted-foreground">
                          {p.baseUrl}
                        </TableCell>
                        <TableCell className="text-sm text-muted-foreground">
                          {formatProtocol(p.protocol)}
                        </TableCell>
                        <TableCell className="text-right tabular-nums text-muted-foreground">
                          P{p.priority} · {p.weight}
                        </TableCell>
                        <TableCell className="text-right tabular-nums text-xs text-muted-foreground">
                          {p.rpmLimit > 0 ? `${formatCompactNumber(p.rpmLimit)} 次/分` : '请求不限'}
                          {' · '}
                          {p.tpmLimit > 0 ? `${formatCompactNumber(p.tpmLimit)} /分` : '用量不限'}
                        </TableCell>
                        <TableCell>
                          <Badge
                            variant="outline"
                            className={toneBadgeClass(p.enabled ? 'success' : 'secondary')}
                          >
                            {p.enabled ? '启用中' : '已停用'}
                          </Badge>
                        </TableCell>
                        <TableCell className="text-xs tabular-nums text-muted-foreground">
                          {formatDateTime(p.updatedAt)}
                        </TableCell>
                        <TableCell className="text-right">
                          <div className="inline-flex items-center gap-2">
                            <Switch
                              checked={p.enabled}
                              disabled={toggleMutation.isPending}
                              onCheckedChange={(checked) => handleSwitchToggle(p, checked)}
                              aria-label={`切换${p.name}启用状态`}
                            />
                            <Button
                              type="button"
                              variant="ghost"
                              size="icon-xs"
                              aria-label={`编辑${p.name}`}
                              onClick={() => openEditProvider(p)}
                            >
                              <Pencil className="size-3.5" />
                            </Button>
                            <Button
                              type="button"
                              variant="ghost"
                              size="icon-xs"
                              aria-label={`删除${p.name}`}
                              className="text-destructive hover:text-destructive"
                              onClick={() => setDeleteTarget(p)}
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
                  <Skeleton className="h-10 w-full rounded-xl" />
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
              {editingProvider ? `编辑服务商 · ${editingProvider.name}` : '新增模型服务商'}
            </DialogTitle>
          </DialogHeader>
          <form onSubmit={handleSaveProvider} className="space-y-4">
            <div className="space-y-1.5">
              <Label htmlFor="provider-name">服务商名称</Label>
              <Input
                id="provider-name"
                placeholder="例如：OpenAI 主节点"
                value={providerForm.name}
                onChange={(e) => setProviderForm((s) => ({ ...s, name: e.target.value }))}
              />
            </div>

            <div className="space-y-1.5">
              <Label htmlFor="provider-url">接口地址</Label>
              <Input
                id="provider-url"
                placeholder="https://api.openai.com/v1"
                value={providerForm.baseUrl}
                onChange={(e) => setProviderForm((s) => ({ ...s, baseUrl: e.target.value }))}
              />
            </div>

            <div className="space-y-1.5">
              <Label htmlFor="provider-key">
                {editingProvider ? '轮换访问密钥（留空则保持原密钥不变）' : '访问密钥'}
              </Label>
              <Input
                id="provider-key"
                type="password"
                placeholder={editingProvider ? '留空不修改' : 'sk-...'}
                value={providerForm.apiKey}
                onChange={(e) => setProviderForm((s) => ({ ...s, apiKey: e.target.value }))}
              />
            </div>

            <div className="grid grid-cols-2 gap-3">
              <div className="space-y-1.5">
                <Label htmlFor="provider-priority">优先级（数值越小越优先）</Label>
                <Input
                  id="provider-priority"
                  type="number"
                  value={providerForm.priority}
                  onChange={(e) => setProviderForm((s) => ({ ...s, priority: e.target.value }))}
                />
              </div>
              <div className="space-y-1.5">
                <Label htmlFor="provider-weight">分配权重</Label>
                <Input
                  id="provider-weight"
                  type="number"
                  min={1}
                  value={providerForm.weight}
                  onChange={(e) => setProviderForm((s) => ({ ...s, weight: e.target.value }))}
                />
              </div>
            </div>

            <div className="grid grid-cols-2 gap-3">
              <div className="space-y-1.5">
                <Label htmlFor="provider-rpm">每分钟请求上限（次）</Label>
                <Input
                  id="provider-rpm"
                  type="number"
                  min={0}
                  placeholder="0 表示不限"
                  value={providerForm.rpmLimit}
                  onChange={(e) => setProviderForm((s) => ({ ...s, rpmLimit: e.target.value }))}
                />
              </div>
              <div className="space-y-1.5">
                <Label htmlFor="provider-tpm">每分钟用量上限（Token）</Label>
                <Input
                  id="provider-tpm"
                  type="number"
                  min={0}
                  placeholder="0 表示不限"
                  value={providerForm.tpmLimit}
                  onChange={(e) => setProviderForm((s) => ({ ...s, tpmLimit: e.target.value }))}
                />
              </div>
            </div>

            <div className="flex items-center justify-between rounded-xl bg-muted/40 px-3.5 py-2.5">
              <Label htmlFor="provider-enabled" className="cursor-pointer">
                保存后立即启用
              </Label>
              <Switch
                id="provider-enabled"
                checked={providerForm.enabled}
                onCheckedChange={(checked) => setProviderForm((s) => ({ ...s, enabled: checked }))}
              />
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
                ) : editingProvider ? (
                  '保存修改'
                ) : (
                  '保存服务商'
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
        open={Boolean(pendingDisable)}
        onOpenChange={(open) => {
          if (!open) setPendingDisable(null)
        }}
        title={`停用服务商 · ${pendingDisable?.name ?? ''}`}
        description="停用后新发起的对话将不再路由至此服务商；若当前无其他可用服务商，可能导致助手无法回复，可随时重新启用。"
        confirmLabel="确认停用"
        loading={toggleMutation.isPending}
        onConfirm={() => {
          if (pendingDisable) {
            toggleMutation.mutate({ id: pendingDisable.id, enabled: false })
          }
        }}
      />

      <ConfirmDialog
        open={Boolean(deleteTarget)}
        onOpenChange={(open) => {
          if (!open) setDeleteTarget(null)
        }}
        title={`删除服务商 · ${deleteTarget?.name ?? ''}`}
        description="删除后该服务商及其密钥配置将被永久移除，无法恢复。若只需临时下线，请使用停用开关。"
        confirmLabel="确认删除"
        loading={deleteProviderMutation.isPending}
        onConfirm={() => {
          if (deleteTarget) {
            deleteProviderMutation.mutate(deleteTarget.id)
          }
        }}
      />
    </div>
  )
}
