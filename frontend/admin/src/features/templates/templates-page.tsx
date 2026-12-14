import { useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import {
  AlertCircle,
  Bot,
  Globe,
  Loader2,
  Pencil,
  Plus,
  RefreshCw,
  Trash2,
} from 'lucide-react'
import { toast } from 'sonner'
import { ConfirmDialog } from '@/components/common/confirm-dialog'
import { DiagnosticSection } from '@/components/common/diagnostic-section'
import { EmptyState } from '@/components/common/empty-state'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Card, CardContent } from '@/components/ui/card'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from '@/components/ui/select'
import { Separator } from '@/components/ui/separator'
import {
  Sheet,
  SheetContent,
  SheetDescription,
  SheetFooter,
  SheetHeader,
  SheetTitle,
} from '@/components/ui/sheet'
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
import {
  REASONING_EFFORT_OPTIONS,
  REVIEW_POLICY_OPTIONS,
  formatDateTime,
  formatReasoningEffort,
  formatReviewPolicy,
} from '@/lib/formatters/labels'
import type { AssistantTemplateView, UpsertTemplatePayload } from '@/lib/types/admin'

interface TemplateFormState {
  name: string
  avatarUrl: string
  bio: string
  systemPrompt: string
  defaultModelName: string
  reasoningEffort: string
  webSearchEnabled: boolean
  reviewPolicy: string
  sortOrder: string
  enabled: boolean
}

const SYSTEM_DEFAULT_MODEL = '__system_default__'

const EMPTY_FORM: TemplateFormState = {
  name: '',
  avatarUrl: '',
  bio: '',
  systemPrompt: '',
  defaultModelName: SYSTEM_DEFAULT_MODEL,
  reasoningEffort: 'medium',
  webSearchEnabled: true,
  reviewPolicy: 'auto',
  sortOrder: '0',
  enabled: true,
}

function formFromTemplate(t: AssistantTemplateView): TemplateFormState {
  const modelCfg = t.defaultModelConfig ?? {}
  const toolCfg = t.defaultToolConfig ?? {}
  return {
    name: t.name,
    avatarUrl: t.avatarUrl ?? '',
    bio: t.bio ?? '',
    systemPrompt: t.systemPrompt ?? '',
    defaultModelName: t.defaultModelName?.trim() ? t.defaultModelName.trim() : SYSTEM_DEFAULT_MODEL,
    reasoningEffort:
      typeof modelCfg.reasoningEffort === 'string' && modelCfg.reasoningEffort
        ? modelCfg.reasoningEffort
        : 'medium',
    webSearchEnabled: modelCfg.webSearchEnabled !== false,
    reviewPolicy:
      typeof toolCfg.reviewPolicy === 'string' && toolCfg.reviewPolicy
        ? toolCfg.reviewPolicy
        : 'auto',
    sortOrder: String(t.sortOrder ?? 0),
    enabled: t.enabled,
  }
}

export function TemplatesPage() {
  const queryClient = useQueryClient()
  const [drawerOpen, setDrawerOpen] = useState(false)
  const [editing, setEditing] = useState<AssistantTemplateView | null>(null)
  const [form, setForm] = useState<TemplateFormState>(EMPTY_FORM)
  const [deleteTarget, setDeleteTarget] = useState<AssistantTemplateView | null>(null)

  const { data, isLoading, isFetching, isError, error, refetch } = useQuery({
    queryKey: ['admin', 'templates'],
    queryFn: () => adminApi.listTemplates(),
    staleTime: 30_000,
  })

  const modelsQuery = useQuery({
    queryKey: ['admin', 'models', 'chat'],
    queryFn: () => adminApi.listModels({ modelType: 'chat' }),
    staleTime: 60_000,
  })

  const templates = data?.items ?? []
  const chatModelOptions = (() => {
    const enabled = (modelsQuery.data?.items ?? []).filter((m) => m.enabled)
    const seen = new Set<string>()
    const list: Array<{ value: string; label: string }> = [
      { value: SYSTEM_DEFAULT_MODEL, label: '跟随系统默认模型' },
    ]
    for (const m of enabled) {
      if (seen.has(m.modelId)) continue
      seen.add(m.modelId)
      list.push({
        value: m.modelId,
        label: m.providerName ? `${m.displayName}（${m.providerName}）` : m.displayName,
      })
    }
    if (
      form.defaultModelName &&
      form.defaultModelName !== SYSTEM_DEFAULT_MODEL &&
      !seen.has(form.defaultModelName)
    ) {
      list.push({
        value: form.defaultModelName,
        label: `${form.defaultModelName}（未启用）`,
      })
    }
    return list
  })()

  const saveMutation = useMutation({
    mutationFn: (vars: { id?: string; payload: UpsertTemplatePayload }) =>
      vars.id
        ? adminApi.updateTemplate(vars.id, vars.payload)
        : adminApi.createTemplate(vars.payload),
    onSuccess: (_, vars) => {
      void queryClient.invalidateQueries({ queryKey: ['admin', 'templates'] })
      toast.success(vars.id ? '已更新助手模板' : '已创建助手模板')
      setDrawerOpen(false)
      setEditing(null)
    },
    onError: (err) => {
      toast.error(getErrorMessage(err))
    },
  })

  const toggleMutation = useMutation({
    mutationFn: (vars: { id: string; enabled: boolean }) =>
      adminApi.updateTemplate(vars.id, { enabled: vars.enabled }),
    onSuccess: (updated) => {
      void queryClient.invalidateQueries({ queryKey: ['admin', 'templates'] })
      toast.success(updated.enabled ? `已启用模板「${updated.name}」` : `已停用模板「${updated.name}」`)
    },
    onError: (err) => {
      toast.error(getErrorMessage(err))
    },
  })

  const deleteMutation = useMutation({
    mutationFn: (id: string) => adminApi.deleteTemplate(id),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: ['admin', 'templates'] })
      toast.success('已删除助手模板')
      setDeleteTarget(null)
    },
    onError: (err) => {
      toast.error(getErrorMessage(err))
    },
  })

  const openCreate = () => {
    setEditing(null)
    setForm(EMPTY_FORM)
    setDrawerOpen(true)
  }

  const openEdit = (tpl: AssistantTemplateView) => {
    setEditing(tpl)
    setForm(formFromTemplate(tpl))
    setDrawerOpen(true)
  }

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault()
    const name = form.name.trim()
    if (!name) {
      toast.error('请填写模板名称')
      return
    }
    const sortOrder = Number.parseInt(form.sortOrder, 10)
    const payload: UpsertTemplatePayload = {
      name,
      avatarUrl: form.avatarUrl.trim(),
      bio: form.bio.trim(),
      systemPrompt: form.systemPrompt.trim(),
      defaultModelName:
        form.defaultModelName === SYSTEM_DEFAULT_MODEL ? '' : form.defaultModelName.trim(),
      defaultModelConfig: {
        ...(editing?.defaultModelConfig ?? {}),
        reasoningEffort: form.reasoningEffort,
        webSearchEnabled: form.webSearchEnabled,
      },
      defaultToolConfig: {
        ...(editing?.defaultToolConfig ?? {}),
        reviewPolicy: form.reviewPolicy,
      },
      sortOrder: Number.isFinite(sortOrder) ? sortOrder : 0,
      enabled: form.enabled,
    }
    saveMutation.mutate({ id: editing?.id, payload })
  }

  return (
    <div className="mx-auto max-w-7xl space-y-5">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex items-center gap-2.5">
          <h2 className="text-lg font-semibold tracking-tight">助手模板</h2>
          {!isLoading ? (
            <Badge variant="secondary" className="tabular-nums">
              共 {templates.length} 个
            </Badge>
          ) : null}
        </div>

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
          <Button type="button" size="sm" onClick={openCreate}>
            <Plus className="size-4" />
            新建模板
          </Button>
        </div>
      </div>

      {isError ? (
        <Card className="border-destructive/30">
          <CardContent className="flex items-center justify-between gap-4 py-4">
            <div className="flex items-center gap-2.5 text-sm text-destructive">
              <AlertCircle className="size-4 shrink-0" />
              <span>{getErrorMessage(error)}</span>
            </div>
            <Button type="button" variant="outline" size="sm" onClick={() => void refetch()}>
              重试
            </Button>
          </CardContent>
        </Card>
      ) : null}

      <Card>
        <CardContent className="p-0">
          {isLoading ? (
            <div className="space-y-3 p-5">
              <Skeleton className="h-12 w-full rounded-xl" />
              <Skeleton className="h-12 w-full rounded-xl" />
              <Skeleton className="h-12 w-full rounded-xl" />
            </div>
          ) : templates.length === 0 ? (
            <EmptyState
              icon={<Bot className="size-5" />}
              title="尚未配置官方助手模板"
              action={
                <Button type="button" size="sm" onClick={openCreate}>
                  <Plus className="size-4" />
                  新建模板
                </Button>
              }
            />
          ) : (
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead>模板</TableHead>
                  <TableHead>默认模型</TableHead>
                  <TableHead>思考深度</TableHead>
                  <TableHead>审核策略</TableHead>
                  <TableHead className="text-right">排序</TableHead>
                  <TableHead>启用</TableHead>
                  <TableHead>更新时间</TableHead>
                  <TableHead className="text-right">操作</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {templates.map((tpl) => {
                  const effort = tpl.defaultModelConfig?.reasoningEffort
                  const webSearch = tpl.defaultModelConfig?.webSearchEnabled !== false
                  const reviewPolicy = tpl.defaultToolConfig?.reviewPolicy
                  return (
                    <TableRow
                      key={tpl.id}
                      className="cursor-pointer"
                      onClick={() => openEdit(tpl)}
                    >
                      <TableCell>
                        <div className="flex items-center gap-2.5">
                          <div className="flex size-8 shrink-0 items-center justify-center rounded-xl bg-primary/10 text-primary">
                            <Bot className="size-4" />
                          </div>
                          <div className="min-w-0">
                            <div className="flex items-center gap-1.5">
                              <span className="font-medium text-foreground">{tpl.name}</span>
                              {webSearch ? (
                                <Globe
                                  className="size-3.5 text-muted-foreground"
                                  aria-label="已开启联网"
                                />
                              ) : null}
                            </div>
                            {tpl.bio ? (
                              <p className="max-w-72 truncate text-xs text-muted-foreground">
                                {tpl.bio}
                              </p>
                            ) : null}
                          </div>
                        </div>
                      </TableCell>
                      <TableCell className="text-xs font-medium">
                        {tpl.defaultModelName || '跟随系统默认'}
                      </TableCell>
                      <TableCell className="text-xs text-muted-foreground">
                        {formatReasoningEffort(typeof effort === 'string' ? effort : undefined)}
                      </TableCell>
                      <TableCell className="text-xs text-muted-foreground">
                        {formatReviewPolicy(typeof reviewPolicy === 'string' ? reviewPolicy : undefined)}
                      </TableCell>
                      <TableCell className="text-right text-xs text-muted-foreground tabular-nums">
                        {tpl.sortOrder}
                      </TableCell>
                      <TableCell onClick={(e) => e.stopPropagation()}>
                        <Switch
                          checked={tpl.enabled}
                          disabled={toggleMutation.isPending}
                          onCheckedChange={(checked) =>
                            toggleMutation.mutate({ id: tpl.id, enabled: checked })
                          }
                        />
                      </TableCell>
                      <TableCell className="text-xs text-muted-foreground tabular-nums">
                        {formatDateTime(tpl.updatedAt)}
                      </TableCell>
                      <TableCell
                        className="text-right"
                        onClick={(e) => e.stopPropagation()}
                      >
                        <div className="inline-flex items-center gap-1">
                          <Button
                            type="button"
                            variant="ghost"
                            size="xs"
                            onClick={() => openEdit(tpl)}
                          >
                            <Pencil className="size-3.5" />
                            编辑
                          </Button>
                          <Button
                            type="button"
                            variant="ghost"
                            size="xs"
                            className="text-destructive hover:text-destructive"
                            onClick={() => setDeleteTarget(tpl)}
                          >
                            <Trash2 className="size-3.5" />
                            删除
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

      <Sheet
        open={drawerOpen}
        onOpenChange={(open) => {
          setDrawerOpen(open)
          if (!open) setEditing(null)
        }}
      >
        <SheetContent className="flex flex-col sm:max-w-xl">
          <SheetHeader>
            <SheetTitle>{editing ? `编辑模板 · ${editing.name}` : '新建助手模板'}</SheetTitle>
            <SheetDescription>
              用户创建新助手时将继承模板的提示词、默认模型与安全偏好。
            </SheetDescription>
          </SheetHeader>

          <form
            id="template-form"
            onSubmit={handleSubmit}
            className="flex-1 space-y-4 overflow-y-auto px-4 py-2"
          >
            <div className="grid gap-4 sm:grid-cols-2">
              <div className="space-y-1.5">
                <Label htmlFor="tpl-name">模板名称</Label>
                <Input
                  id="tpl-name"
                  value={form.name}
                  onChange={(e) => setForm((f) => ({ ...f, name: e.target.value }))}
                  placeholder="例如：深度研究助手"
                  required
                />
              </div>

              <div className="space-y-1.5">
                <Label>默认模型</Label>
                <Select
                  value={form.defaultModelName}
                  onValueChange={(v) => {
                    if (v) setForm((f) => ({ ...f, defaultModelName: v }))
                  }}
                >
                  <SelectTrigger className="cursor-pointer">
                    <SelectValue placeholder="选择默认对话模型" />
                  </SelectTrigger>
                  <SelectContent>
                    {chatModelOptions.map((opt) => (
                      <SelectItem key={opt.value} value={opt.value}>
                        {opt.label}
                      </SelectItem>
                    ))}
                  </SelectContent>
                </Select>
              </div>
            </div>

            <div className="space-y-1.5">
              <Label htmlFor="tpl-bio">模板简介</Label>
              <Input
                id="tpl-bio"
                value={form.bio}
                onChange={(e) => setForm((f) => ({ ...f, bio: e.target.value }))}
                placeholder="一句话介绍该助手的擅长方向"
              />
            </div>

            <div className="space-y-1.5">
              <Label htmlFor="tpl-avatar">头像地址（可选）</Label>
              <Input
                id="tpl-avatar"
                value={form.avatarUrl}
                onChange={(e) => setForm((f) => ({ ...f, avatarUrl: e.target.value }))}
                placeholder="https://…"
              />
            </div>

            <div className="space-y-1.5">
              <Label htmlFor="tpl-prompt">系统提示词</Label>
              <Textarea
                id="tpl-prompt"
                rows={6}
                value={form.systemPrompt}
                onChange={(e) => setForm((f) => ({ ...f, systemPrompt: e.target.value }))}
                placeholder="设定该助手的角色定位、语气和工作原则…"
              />
            </div>

            <Separator />

            <div className="grid gap-4 sm:grid-cols-2">
              <div className="space-y-1.5">
                <Label>默认思考深度</Label>
                <Select
                  value={form.reasoningEffort}
                  onValueChange={(v) => {
                    if (v) setForm((f) => ({ ...f, reasoningEffort: v }))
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
                <Label>工具安全审核策略</Label>
                <Select
                  value={form.reviewPolicy}
                  onValueChange={(v) => {
                    if (v) setForm((f) => ({ ...f, reviewPolicy: v }))
                  }}
                >
                  <SelectTrigger className="cursor-pointer">
                    <SelectValue />
                  </SelectTrigger>
                  <SelectContent>
                    {REVIEW_POLICY_OPTIONS.map((opt) => (
                      <SelectItem key={opt.value} value={opt.value}>
                        {opt.label}
                      </SelectItem>
                    ))}
                  </SelectContent>
                </Select>
              </div>
            </div>

            <div className="grid gap-4 sm:grid-cols-2">
              <div className="flex items-center justify-between rounded-xl border border-border/70 px-3.5 py-2.5">
                <span className="text-sm font-medium">默认允许联网检索</span>
                <Switch
                  checked={form.webSearchEnabled}
                  onCheckedChange={(checked) =>
                    setForm((f) => ({ ...f, webSearchEnabled: checked }))
                  }
                />
              </div>

              <div className="flex items-center justify-between rounded-xl border border-border/70 px-3.5 py-2.5">
                <span className="text-sm font-medium">上架对外展示</span>
                <Switch
                  checked={form.enabled}
                  onCheckedChange={(checked) => setForm((f) => ({ ...f, enabled: checked }))}
                />
              </div>
            </div>

            <div className="space-y-1.5">
              <Label htmlFor="tpl-sort">展示排序（数值越小越靠前）</Label>
              <Input
                id="tpl-sort"
                type="number"
                value={form.sortOrder}
                onChange={(e) => setForm((f) => ({ ...f, sortOrder: e.target.value }))}
              />
            </div>

            {editing ? (
              <DiagnosticSection
                fields={[
                  { label: '模板编号', value: editing.id },
                  { label: '创建时间', value: editing.createdAt },
                ]}
              />
            ) : null}
          </form>

          <SheetFooter className="border-t pt-4">
            <Button type="button" variant="outline" onClick={() => setDrawerOpen(false)}>
              取消
            </Button>
            <Button type="submit" form="template-form" disabled={saveMutation.isPending}>
              {saveMutation.isPending ? (
                <>
                  <Loader2 className="size-4 animate-spin" />
                  保存中…
                </>
              ) : editing ? (
                '保存修改'
              ) : (
                '创建模板'
              )}
            </Button>
          </SheetFooter>
        </SheetContent>
      </Sheet>

      <ConfirmDialog
        open={Boolean(deleteTarget)}
        onOpenChange={(open) => {
          if (!open) setDeleteTarget(null)
        }}
        title={`删除助手模板「${deleteTarget?.name}」`}
        description="删除后该模板将不再出现在用户新建助手时的推荐列表中，用户已创建的助手不会受到影响。"
        confirmLabel="确认删除"
        loading={deleteMutation.isPending}
        onConfirm={() => {
          if (!deleteTarget) return
          deleteMutation.mutate(deleteTarget.id)
        }}
      />
    </div>
  )
}
