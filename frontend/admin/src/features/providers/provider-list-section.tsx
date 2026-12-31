import { useState } from 'react'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import { Box, Cpu, Globe, Hammer, Loader2, Pencil, Plus, Trash2, Zap } from 'lucide-react'
import { toast } from 'sonner'
import { ConfirmDialog } from '@/components/common/confirm-dialog'
import { EmptyState } from '@/components/common/empty-state'
import { StatusBadge } from '@/components/common/status-badge'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Card, CardContent } from '@/components/ui/card'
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
import { ProviderEditorDialog } from '@/features/providers/provider-editor-dialog'
import { SandboxTemplateSheet } from '@/features/providers/sandbox-template-sheet'
import { adminApi } from '@/lib/api/admin'
import { getErrorMessage } from '@/lib/api/error-map'
import { queryKeys } from '@/lib/api/query-keys'
import {
  formatCompactNumber,
  formatProtocol,
  translateProbeError,
} from '@/lib/formatters/labels'
import type { ProviderCategory, ProviderView } from '@/lib/types/admin'
import { useAuth } from '@/stores/auth-context'

interface ProviderListSectionProps {
  category: ProviderCategory
  providers: ProviderView[]
  isLoading: boolean
}

export function ProviderListSection({
  category,
  providers,
  isLoading,
}: ProviderListSectionProps) {
  const queryClient = useQueryClient()
  const { canWrite } = useAuth()

  const [dialogOpen, setDialogOpen] = useState(false)
  const [editing, setEditing] = useState<ProviderView | null>(null)
  const [disableTarget, setDisableTarget] = useState<ProviderView | null>(null)
  const [deleteTarget, setDeleteTarget] = useState<ProviderView | null>(null)
  const [testingId, setTestingId] = useState<string | null>(null)
  const [templateSheetProvider, setTemplateSheetProvider] = useState<ProviderView | null>(null)
  const [templateAutoBuild, setTemplateAutoBuild] = useState(false)

  const toggleMutation = useMutation({
    mutationFn: (vars: { id: string; enabled: boolean }) =>
      adminApi.toggleProviderEnabled(vars.id, vars.enabled),
    onSuccess: (updated) => {
      void queryClient.invalidateQueries({ queryKey: queryKeys.catalog.providers })
      toast.success(updated.enabled ? `已启用「${updated.name}」` : `已停用「${updated.name}」`)
      setDisableTarget(null)
    },
    onError: (err) => toast.error(getErrorMessage(err)),
  })

  const deleteMutation = useMutation({
    mutationFn: (id: string) => adminApi.deleteProvider(id),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: queryKeys.catalog.providers })
      void queryClient.invalidateQueries({ queryKey: queryKeys.catalog.models })
      toast.success('已删除服务商')
      setDeleteTarget(null)
    },
    onError: (err) => toast.error(getErrorMessage(err)),
  })

  const testMutation = useMutation({
    mutationFn: (id: string) => adminApi.testProvider(id),
    onMutate: (id) => setTestingId(id),
    onSuccess: (res) => {
      if (res.ok) {
        const extra = res.modelsFound > 0 ? `，发现 ${res.modelsFound} 个模型` : ''
        toast.success(`连接正常（${res.latencyMs} ms${extra}）`)
      } else {
        toast.error(translateProbeError(res.message))
      }
    },
    onError: (err) => toast.error(getErrorMessage(err)),
    onSettled: () => setTestingId(null),
  })

  const isLlm = category === 'llm'
  const isSandbox = category === 'sandbox'
  const categoryLabel = isLlm ? '模型' : isSandbox ? '沙箱' : '搜索'

  const openCreate = () => {
    setEditing(null)
    setDialogOpen(true)
  }

  const openEdit = (provider: ProviderView) => {
    setEditing(provider)
    setDialogOpen(true)
  }

  const openTemplateSheet = (provider: ProviderView, autoBuild: boolean) => {
    setTemplateAutoBuild(autoBuild)
    setTemplateSheetProvider(provider)
  }

  return (
    <div className="space-y-4">
      {canWrite ? (
        <div className="flex justify-end">
          <Button type="button" size="sm" onClick={openCreate}>
            <Plus className="size-4" strokeWidth={1.75} />
            新增{categoryLabel}服务商
          </Button>
        </div>
      ) : null}

      <Card flush>
        <CardContent className="p-0">
          {isLoading ? (
            <div className="space-y-2.5 p-5">
              <Skeleton className="h-12 w-full rounded-[10px]" />
              <Skeleton className="h-12 w-full rounded-[10px]" />
            </div>
          ) : providers.length === 0 ? (
            <EmptyState
              icon={
                isLlm ? (
                  <Cpu className="size-5" />
                ) : isSandbox ? (
                  <Box className="size-5" />
                ) : (
                  <Globe className="size-5" />
                )
              }
              title={`尚未配置${isLlm ? '模型' : isSandbox ? '浏览器沙箱' : '联网搜索'}服务商`}
              action={
                canWrite ? (
                  <Button type="button" size="sm" onClick={openCreate}>
                    <Plus className="size-4" strokeWidth={1.75} />
                    新增服务商
                  </Button>
                ) : undefined
              }
            />
          ) : (
            <Table
              caption={
                isLlm
                  ? '大语言模型服务商列表'
                  : isSandbox
                    ? '浏览器沙箱服务商列表'
                    : '联网搜索服务商列表'
              }
            >
              <TableHeader>
                <TableRow>
                  <TableHead>服务商</TableHead>
                  <TableHead>协议与密钥</TableHead>
                  {isSandbox ? <TableHead>沙箱模板与规格</TableHead> : null}
                  {!isSandbox ? <TableHead className="text-right">优先级 / 权重</TableHead> : null}
                  {isLlm ? <TableHead className="text-right">限流（RPM / TPM）</TableHead> : null}
                  {isLlm ? <TableHead className="text-right">关联模型</TableHead> : null}
                  <TableHead>启用状态</TableHead>
                  <TableHead className="text-right">操作</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {providers.map((p) => (
                  <TableRow key={p.id}>
                    <TableCell>
                      <div className="flex flex-col">
                        <span className="flex items-center gap-1.5 font-medium text-foreground">
                          {p.name}
                          {p.isDefault ? <StatusBadge label="默认" tone="default" /> : null}
                        </span>
                        <span className="max-w-52 truncate font-mono text-[11px] text-muted-foreground">
                          {p.baseUrl}
                        </span>
                      </div>
                    </TableCell>
                    <TableCell>
                      <div className="flex flex-col gap-0.5">
                        <span className="text-xs text-foreground">{formatProtocol(p.protocol)}</span>
                        <span className="font-mono text-[11px] text-muted-foreground">
                          {p.hasApiKey ? p.apiKeyHint || '已配置密钥' : '未配置密钥'}
                        </span>
                      </div>
                    </TableCell>
                    {isSandbox ? (
                      <TableCell>
                        <div className="flex flex-col gap-0.5">
                          <span className="font-mono text-xs text-foreground">
                            {typeof p.extraConfig?.templateId === 'string' && p.extraConfig.templateId
                              ? p.extraConfig.templateId
                              : 'yuki-browser-v1'}
                          </span>
                          <span className="text-[11px] tabular-nums text-muted-foreground">
                            {typeof p.extraConfig?.cpuCount === 'number' ? p.extraConfig.cpuCount : 2}{' '}
                            vCPU ·{' '}
                            {typeof p.extraConfig?.memoryMB === 'number'
                              ? p.extraConfig.memoryMB
                              : 2048}{' '}
                            MB
                          </span>
                        </div>
                      </TableCell>
                    ) : (
                      <TableCell className="text-right text-xs tabular-nums text-muted-foreground">
                        P{p.priority} · W{p.weight}
                      </TableCell>
                    )}
                    {isLlm ? (
                      <TableCell className="text-right text-xs tabular-nums text-muted-foreground">
                        {p.rpmLimit > 0 ? formatCompactNumber(p.rpmLimit) : '不限'} /{' '}
                        {p.tpmLimit > 0 ? formatCompactNumber(p.tpmLimit) : '不限'}
                      </TableCell>
                    ) : null}
                    {isLlm ? (
                      <TableCell className="text-right">
                        <Badge variant="secondary" className="tabular-nums">
                          {p.modelCount}
                        </Badge>
                      </TableCell>
                    ) : null}
                    <TableCell>
                      <Switch
                        aria-label={`切换服务商 ${p.name} 启用状态`}
                        checked={p.enabled}
                        disabled={!canWrite || toggleMutation.isPending}
                        onCheckedChange={(checked) => {
                          if (!checked) {
                            setDisableTarget(p)
                          } else {
                            toggleMutation.mutate({ id: p.id, enabled: true })
                          }
                        }}
                      />
                    </TableCell>
                    <TableCell className="text-right">
                      <div className="flex flex-wrap items-center justify-end gap-1">
                        {canWrite ? (
                          <>
                            {isSandbox ? (
                              <Button
                                type="button"
                                variant="ghost"
                                size="xs"
                                disabled={!p.hasApiKey}
                                aria-label={`检测或构建 ${p.name} 沙箱模板`}
                                onClick={() => openTemplateSheet(p, false)}
                              >
                                <Hammer className="size-3.5" strokeWidth={1.75} />
                                检测与构建
                              </Button>
                            ) : null}
                            <Button
                              type="button"
                              variant="ghost"
                              size="xs"
                              disabled={testingId === p.id}
                              aria-label={`测试服务商 ${p.name} 连通性`}
                              onClick={() => testMutation.mutate(p.id)}
                            >
                              {testingId === p.id ? (
                                <Loader2 className="size-3.5 animate-spin" />
                              ) : (
                                <Zap className="size-3.5" strokeWidth={1.75} />
                              )}
                              测试
                            </Button>
                            <Button
                              type="button"
                              variant="ghost"
                              size="xs"
                              aria-label={`编辑服务商 ${p.name}`}
                              onClick={() => openEdit(p)}
                            >
                              <Pencil className="size-3.5" strokeWidth={1.75} />
                              编辑
                            </Button>
                            <Button
                              type="button"
                              variant="ghost"
                              size="xs"
                              className="text-(--status-danger-fg)"
                              aria-label={`删除服务商 ${p.name}`}
                              onClick={() => setDeleteTarget(p)}
                            >
                              <Trash2 className="size-3.5" strokeWidth={1.75} />
                              删除
                            </Button>
                          </>
                        ) : (
                          <span className="text-xs text-muted-foreground">只读</span>
                        )}
                      </div>
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          )}
        </CardContent>
      </Card>

      <ProviderEditorDialog
        open={dialogOpen}
        category={category}
        editing={editing}
        isFirstInCategory={providers.length === 0}
        onOpenChange={setDialogOpen}
        onSavedSandbox={(saved, autoBuild) => openTemplateSheet(saved, autoBuild)}
      />

      <SandboxTemplateSheet
        open={Boolean(templateSheetProvider)}
        provider={templateSheetProvider}
        autoBuildIfMissing={templateAutoBuild}
        onOpenChange={(open) => {
          if (!open) setTemplateSheetProvider(null)
        }}
      />

      <ConfirmDialog
        open={Boolean(disableTarget)}
        onOpenChange={(open) => {
          if (!open) setDisableTarget(null)
        }}
        title={`停用服务商「${disableTarget?.name}」`}
        description="停用后流量将不再路由至该线路，请确认已有其他可用线路兜底。"
        confirmLabel="确认停用"
        loading={toggleMutation.isPending}
        onConfirm={() => {
          if (disableTarget) {
            toggleMutation.mutate({ id: disableTarget.id, enabled: false })
          }
        }}
      />

      <ConfirmDialog
        open={Boolean(deleteTarget)}
        onOpenChange={(open) => {
          if (!open) setDeleteTarget(null)
        }}
        title={`删除服务商「${deleteTarget?.name}」`}
        description="删除后该服务商及其加密密钥将被永久移除，此操作不可恢复。"
        confirmLabel="确认删除"
        loading={deleteMutation.isPending}
        onConfirm={() => {
          if (deleteTarget) {
            deleteMutation.mutate(deleteTarget.id)
          }
        }}
      />
    </div>
  )
}
