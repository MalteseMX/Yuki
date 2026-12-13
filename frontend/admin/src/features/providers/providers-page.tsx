import { useState } from 'react'
import type { FormEvent } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Cpu, DollarSign, Loader2, Plus, RefreshCw } from 'lucide-react'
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
import { adminApi } from '@/lib/api/admin'
import { getErrorMessage } from '@/lib/api/error-map'
import {
  formatCompactNumber,
  formatDateTime,
  formatProtocol,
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
  const [providerDialogOpen, setProviderDialogOpen] = useState(false)
  const [priceDialogOpen, setPriceDialogOpen] = useState(false)
  const [providerForm, setProviderForm] = useState<ProviderFormState>(INITIAL_PROVIDER_FORM)
  const [priceForm, setPriceForm] = useState<PriceFormState>(INITIAL_PRICE_FORM)
  const [pendingDisable, setPendingDisable] = useState<ProviderView | null>(null)

  const { data, isLoading, isFetching, refetch } = useQuery({
    queryKey: ['admin', 'providers'],
    queryFn: () => adminApi.listProviders(),
  })

  const createProviderMutation = useMutation({
    mutationFn: adminApi.createProvider,
    onSuccess: () => {
      toast.success('模型服务商已新增并实时生效')
      setProviderDialogOpen(false)
      setProviderForm(INITIAL_PROVIDER_FORM)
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
    },
    onError: (err) => toast.error(getErrorMessage(err)),
  })

  const handleCreateProvider = (e: FormEvent<HTMLFormElement>) => {
    e.preventDefault()
    if (!providerForm.name.trim() || !providerForm.baseUrl.trim() || !providerForm.apiKey.trim()) {
      toast.error('请填写服务商名称、接口地址与访问密钥')
      return
    }
    const weight = Math.max(1, Number.parseInt(providerForm.weight || '100', 10) || 100)
    const priority = Number.parseInt(providerForm.priority || '1', 10) || 1
    const rpmLimit = Math.max(0, Number.parseInt(providerForm.rpmLimit || '0', 10) || 0)
    const tpmLimit = Math.max(0, Number.parseInt(providerForm.tpmLimit || '0', 10) || 0)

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

  const providers = data?.items ?? []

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
            onClick={() => void refetch()}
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
            配置模型定价
          </Button>
          <Button type="button" size="sm" onClick={() => setProviderDialogOpen(true)}>
            <Plus className="size-3.5" />
            新增服务商
          </Button>
        </div>
      </div>

      <Card>
        <CardContent className="p-0">
          {isLoading ? (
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
                  <Button type="button" size="sm" onClick={() => setProviderDialogOpen(true)}>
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
                  <TableHead className="text-right">启停</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {providers.map((p) => (
                  <TableRow key={p.id}>
                    <TableCell className="font-medium">{p.name}</TableCell>
                    <TableCell className="max-w-64 truncate font-mono text-xs text-muted-foreground">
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
                      <Switch
                        checked={p.enabled}
                        disabled={toggleMutation.isPending}
                        onCheckedChange={(checked) => handleSwitchToggle(p, checked)}
                        aria-label={`切换${p.name}启用状态`}
                      />
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          )}
        </CardContent>
      </Card>

      <Dialog open={providerDialogOpen} onOpenChange={setProviderDialogOpen}>
        <DialogContent className="sm:max-w-lg">
          <DialogHeader>
            <DialogTitle>新增模型服务商</DialogTitle>
          </DialogHeader>
          <form onSubmit={handleCreateProvider} className="space-y-4">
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
              <Label htmlFor="provider-key">访问密钥</Label>
              <Input
                id="provider-key"
                type="password"
                placeholder="sk-..."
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
                disabled={createProviderMutation.isPending}
              >
                取消
              </Button>
              <Button type="submit" disabled={createProviderMutation.isPending}>
                {createProviderMutation.isPending ? (
                  <>
                    <Loader2 className="size-4 animate-spin" />
                    保存中…
                  </>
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
                placeholder="例如：gpt-5"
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
    </div>
  )
}
