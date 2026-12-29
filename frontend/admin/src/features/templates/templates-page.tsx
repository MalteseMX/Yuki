import { useEffect, useMemo, useState } from 'react'
import { Controller, useForm } from 'react-hook-form'
import { zodResolver } from '@hookform/resolvers/zod'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Bot, Globe, Loader2, Pencil, Plus, RefreshCw, Trash2 } from 'lucide-react'
import { toast } from 'sonner'
import { z } from 'zod'
import { ConfirmDialog } from '@/components/common/confirm-dialog'
import { DiagnosticSection } from '@/components/common/diagnostic-section'
import { EmptyState } from '@/components/common/empty-state'
import { FormField } from '@/components/common/form-field'
import { PageHeader } from '@/components/common/page-header'
import { QueryErrorCard } from '@/components/common/query-error-card'
import { ReadonlyNotice } from '@/components/common/readonly-notice'
import { StatusBadge } from '@/components/common/status-badge'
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
import { queryKeys } from '@/lib/api/query-keys'
import {
  REASONING_EFFORT_OPTIONS,
  REVIEW_POLICY_OPTIONS,
  formatDateTime,
  formatReasoningEffort,
  formatReviewPolicy,
} from '@/lib/formatters/labels'
import type { AssistantTemplateView, UpsertTemplatePayload } from '@/lib/types/admin'
import { useAuth } from '@/stores/auth-context'

const SYSTEM_DEFAULT_MODEL = '__system_default__'

const templateSchema = z.object({
  name: z.string().trim().min(1, '请填写模板名称').max(80, '模板名称不能超过 80 字'),
  avatarUrl: z.string().trim(),
  bio: z.string().trim().max(300, '简介不能超过 300 字'),
  systemPrompt: z.string().trim(),
  defaultModelName: z.string(),
  reasoningEffort: z.string(),
  tavilyEnabled: z.boolean(),
  reviewPolicy: z.string(),
  sortOrder: z.coerce.number().int(),
  enabled: z.boolean(),
})

type TemplateFormInput = z.input<typeof templateSchema>
type TemplateFormValues = z.output<typeof templateSchema>

const EMPTY_DEFAULTS: TemplateFormInput = {
  name: '',
  avatarUrl: '',
  bio: '',
  systemPrompt: '',
  defaultModelName: SYSTEM_DEFAULT_MODEL,
  reasoningEffort: 'medium',
  tavilyEnabled: false,
  reviewPolicy: 'default',
  sortOrder: 0,
  enabled: true,
}

function readTavilyEnabled(template: AssistantTemplateView): boolean {
  if (typeof template.defaultToolConfig?.tavilyEnabled === 'boolean') {
    return template.defaultToolConfig.tavilyEnabled
  }
  // Backward-compatible read for templates saved before alignment with backend defaultToolConfig.tavilyEnabled.
  if (typeof template.defaultModelConfig?.webSearchEnabled === 'boolean') {
    return template.defaultModelConfig.webSearchEnabled
  }
  return false
}

function defaultsFromTemplate(t: AssistantTemplateView | null): TemplateFormInput {
  if (!t) return EMPTY_DEFAULTS
  const rawEffort =
    typeof t.defaultModelConfig?.reasoningEffort === 'string' &&
    t.defaultModelConfig.reasoningEffort
      ? t.defaultModelConfig.reasoningEffort
      : 'medium'
  return {
    name: t.name,
    avatarUrl: t.avatarUrl ?? '',
    bio: t.bio ?? '',
    systemPrompt: t.systemPrompt ?? '',
    defaultModelName: t.defaultModelName?.trim() || SYSTEM_DEFAULT_MODEL,
    reasoningEffort: rawEffort === 'off' ? 'none' : rawEffort,
    tavilyEnabled: readTavilyEnabled(t),
    reviewPolicy:
      typeof t.defaultToolConfig?.reviewPolicy === 'string' && t.defaultToolConfig.reviewPolicy
        ? t.defaultToolConfig.reviewPolicy
        : 'default',
    sortOrder: t.sortOrder ?? 0,
    enabled: t.enabled,
  }
}

export function TemplatesPage() {
  const queryClient = useQueryClient()
  const { canWrite, isReadOnly } = useAuth()
  const [drawerOpen, setDrawerOpen] = useState(false)
  const [editing, setEditing] = useState<AssistantTemplateView | null>(null)
  const [deleteTarget, setDeleteTarget] = useState<AssistantTemplateView | null>(null)

  const form = useForm<TemplateFormInput, unknown, TemplateFormValues>({
    resolver: zodResolver(templateSchema),
    defaultValues: EMPTY_DEFAULTS,
  })

  useEffect(() => {
    if (drawerOpen) {
      form.reset(defaultsFromTemplate(editing))
    }
  }, [drawerOpen, editing, form])

  const templatesQuery = useQuery({
    queryKey: queryKeys.templates.all,
    queryFn: () => adminApi.listTemplates(),
    staleTime: 30_000,
  })

  const modelsQuery = useQuery({
    queryKey: queryKeys.catalog.modelsByType('chat'),
    queryFn: () => adminApi.listModels({ modelType: 'chat' }),
    staleTime: 60_000,
  })

  const templates = templatesQuery.data?.items ?? []

  const chatModelOptions = useMemo(() => {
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
    const current = editing?.defaultModelName?.trim()
    if (current && !seen.has(current)) {
      list.push({ value: current, label: `${current}（未启用）` })
    }
    return list
  }, [modelsQuery.data, editing])

  const saveMutation = useMutation({
    mutationFn: (vars: { id?: string; payload: UpsertTemplatePayload }) =>
      vars.id
        ? adminApi.updateTemplate(vars.id, vars.payload)
        : adminApi.createTemplate(vars.payload),
    onSuccess: (_, vars) => {
      void queryClient.invalidateQueries({ queryKey: queryKeys.templates.all })
      toast.success(vars.id ? '已更新助手模板' : '已创建助手模板')
      setDrawerOpen(false)
      setEditing(null)
    },
    onError: (err) => toast.error(getErrorMessage(err)),
  })

  const toggleMutation = useMutation({
    mutationFn: (vars: { id: string; enabled: boolean }) =>
      adminApi.updateTemplate(vars.id, { enabled: vars.enabled }),
    onSuccess: (updated) => {
      void queryClient.invalidateQueries({ queryKey: queryKeys.templates.all })
      toast.success(
        updated.enabled ? `已启用模板「${updated.name}」` : `已停用模板「${updated.name}」`,
      )
    },
    onError: (err) => toast.error(getErrorMessage(err)),
  })

  const deleteMutation = useMutation({
    mutationFn: (id: string) => adminApi.deleteTemplate(id),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: queryKeys.templates.all })
      toast.success('已删除助手模板')
      setDeleteTarget(null)
    },
    onError: (err) => toast.error(getErrorMessage(err)),
  })

  const handleSubmit = (values: TemplateFormValues) => {
    const restModelCfg = { ...(editing?.defaultModelConfig ?? {}) }
    delete restModelCfg.webSearchEnabled
    const payload: UpsertTemplatePayload = {
      name: values.name,
      avatarUrl: values.avatarUrl,
      bio: values.bio,
      systemPrompt: values.systemPrompt,
      defaultModelName:
        values.defaultModelName === SYSTEM_DEFAULT_MODEL ? '' : values.defaultModelName,
      defaultModelConfig: {
        ...restModelCfg,
        reasoningEffort: values.reasoningEffort,
      },
      defaultToolConfig: {
        ...(editing?.defaultToolConfig ?? {}),
        tavilyEnabled: values.tavilyEnabled,
        reviewPolicy: values.reviewPolicy,
      },
      sortOrder: values.sortOrder,
      enabled: values.enabled,
    }
    saveMutation.mutate({ id: editing?.id, payload })
  }

  return (
    <div className="mx-auto max-w-7xl space-y-5">
      <PageHeader
        title="助手模板"
        badge={
          !templatesQuery.isLoading ? (
            <Badge variant="secondary" className="tabular-nums">
              共 {templates.length} 个
            </Badge>
          ) : null
        }
        actions={
          <>
            <Button
              type="button"
              variant="outline"
              size="sm"
              disabled={templatesQuery.isFetching}
              onClick={() => void templatesQuery.refetch()}
            >
              <RefreshCw
                className={`size-3.5 ${templatesQuery.isFetching ? 'animate-spin' : ''}`}
                strokeWidth={1.75}
              />
              刷新
            </Button>
            {canWrite ? (
              <Button
                type="button"
                size="sm"
                onClick={() => {
                  setEditing(null)
                  setDrawerOpen(true)
                }}
              >
                <Plus className="size-4" strokeWidth={1.75} />
                新建模板
              </Button>
            ) : null}
          </>
        }
      />

      {isReadOnly ? <ReadonlyNotice /> : null}

      {templatesQuery.isError ? (
        <QueryErrorCard error={templatesQuery.error} onRetry={() => void templatesQuery.refetch()} />
      ) : null}

      <Card>
        <CardContent className="p-0">
          {templatesQuery.isLoading ? (
            <div className="space-y-2.5 p-5">
              <Skeleton className="h-12 w-full rounded-[10px]" />
              <Skeleton className="h-12 w-full rounded-[10px]" />
            </div>
          ) : templates.length === 0 ? (
            <EmptyState
              icon={<Bot className="size-5" />}
              title="尚未配置官方助手模板"
              action={
                canWrite ? (
                  <Button
                    type="button"
                    size="sm"
                    onClick={() => {
                      setEditing(null)
                      setDrawerOpen(true)
                    }}
                  >
                    <Plus className="size-4" strokeWidth={1.75} />
                    新建模板
                  </Button>
                ) : undefined
              }
            />
          ) : (
            <Table caption="官方助手模板列表">
              <TableHeader>
                <TableRow>
                  <TableHead>模板名称</TableHead>
                  <TableHead>默认模型与思考</TableHead>
                  <TableHead>工具策略</TableHead>
                  <TableHead className="text-right">排序</TableHead>
                  <TableHead>启用状态</TableHead>
                  <TableHead>最近更新</TableHead>
                  <TableHead className="text-right">操作</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {templates.map((tpl) => {
                  const tavily = readTavilyEnabled(tpl)
                  return (
                    <TableRow
                      key={tpl.id}
                      selected={editing?.id === tpl.id && drawerOpen}
                      className="cursor-pointer"
                      onClick={() => {
                        setEditing(tpl)
                        setDrawerOpen(true)
                      }}
                    >
                      <TableCell>
                        <div className="flex flex-col">
                          <span className="font-medium text-foreground">{tpl.name}</span>
                          {tpl.bio ? (
                            <span className="max-w-64 truncate text-xs text-muted-foreground">
                              {tpl.bio}
                            </span>
                          ) : null}
                        </div>
                      </TableCell>
                      <TableCell>
                        <div className="flex flex-col">
                          <span className="font-mono text-xs font-medium text-foreground">
                            {tpl.defaultModelName || '跟随系统默认'}
                          </span>
                          <span className="text-xs text-muted-foreground">
                            {formatReasoningEffort(tpl.defaultModelConfig?.reasoningEffort)}
                          </span>
                        </div>
                      </TableCell>
                      <TableCell>
                        <div className="flex flex-wrap items-center gap-1.5">
                          <StatusBadge
                            label={formatReviewPolicy(tpl.defaultToolConfig?.reviewPolicy)}
                            tone="secondary"
                          />
                          {tavily ? (
                            <Badge variant="outline" className="gap-1 text-[11px]">
                              <Globe className="size-3" strokeWidth={1.75} aria-hidden="true" />
                              联网
                            </Badge>
                          ) : null}
                        </div>
                      </TableCell>
                      <TableCell className="text-right text-xs tabular-nums text-muted-foreground">
                        {tpl.sortOrder}
                      </TableCell>
                      <TableCell onClick={(e) => e.stopPropagation()}>
                        <Switch
                          aria-label={`切换模板 ${tpl.name} 启用状态`}
                          checked={tpl.enabled}
                          disabled={!canWrite || toggleMutation.isPending}
                          onCheckedChange={(checked) =>
                            toggleMutation.mutate({ id: tpl.id, enabled: checked })
                          }
                        />
                      </TableCell>
                      <TableCell className="text-xs tabular-nums text-muted-foreground">
                        {formatDateTime(tpl.updatedAt)}
                      </TableCell>
                      <TableCell className="text-right" onClick={(e) => e.stopPropagation()}>
                        <div className="flex items-center justify-end gap-1">
                          <Button
                            type="button"
                            variant="ghost"
                            size="xs"
                            aria-label={canWrite ? `编辑模板 ${tpl.name}` : `查看模板 ${tpl.name}`}
                            onClick={() => {
                              setEditing(tpl)
                              setDrawerOpen(true)
                            }}
                          >
                            <Pencil className="size-3.5" strokeWidth={1.75} />
                            {canWrite ? '编辑' : '查看'}
                          </Button>
                          {canWrite ? (
                            <Button
                              type="button"
                              variant="ghost"
                              size="xs"
                              className="text-(--status-danger-fg)"
                              aria-label={`删除模板 ${tpl.name}`}
                              onClick={() => setDeleteTarget(tpl)}
                            >
                              <Trash2 className="size-3.5" strokeWidth={1.75} />
                              删除
                            </Button>
                          ) : null}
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
        <SheetContent className="flex flex-col sm:max-w-lg">
          <SheetHeader>
            <SheetTitle>
              {editing ? (canWrite ? '编辑助手模板' : '查看助手模板') : '新建助手模板'}
            </SheetTitle>
            <SheetDescription>配置用户从模板创建助手时的默认人格、模型与工具策略。</SheetDescription>
          </SheetHeader>

          <form
            id="template-editor-form"
            onSubmit={form.handleSubmit(handleSubmit)}
            className="flex-1 space-y-4 overflow-y-auto px-5 py-4"
            noValidate
          >
            <FormField
              htmlFor="tpl-name"
              label="模板名称"
              error={form.formState.errors.name?.message}
              required
            >
              <Input
                id="tpl-name"
                disabled={!canWrite}
                placeholder="例如：代码架构师"
                aria-invalid={Boolean(form.formState.errors.name)}
                {...form.register('name')}
              />
            </FormField>

            <FormField htmlFor="tpl-bio" label="模板简介" error={form.formState.errors.bio?.message}>
              <Input
                id="tpl-bio"
                disabled={!canWrite}
                placeholder="一句话说明该助手擅长解决什么问题"
                {...form.register('bio')}
              />
            </FormField>

            <FormField htmlFor="tpl-prompt" label="系统提示词（System Prompt）">
              <Textarea
                id="tpl-prompt"
                disabled={!canWrite}
                rows={5}
                placeholder="定义助手的角色、语气与工作准则…"
                {...form.register('systemPrompt')}
              />
            </FormField>

            <div className="grid gap-3 sm:grid-cols-2">
              <FormField htmlFor="tpl-model" label="默认对话模型">
                <Controller
                  control={form.control}
                  name="defaultModelName"
                  render={({ field }) => (
                    <Select value={field.value} onValueChange={field.onChange} disabled={!canWrite}>
                      <SelectTrigger id="tpl-model">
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

              <FormField htmlFor="tpl-effort" label="默认思考深度">
                <Controller
                  control={form.control}
                  name="reasoningEffort"
                  render={({ field }) => (
                    <Select value={field.value} onValueChange={field.onChange} disabled={!canWrite}>
                      <SelectTrigger id="tpl-effort">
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

            <div className="grid gap-3 sm:grid-cols-2">
              <FormField htmlFor="tpl-review" label="高危工具审核策略">
                <Controller
                  control={form.control}
                  name="reviewPolicy"
                  render={({ field }) => (
                    <Select value={field.value} onValueChange={field.onChange} disabled={!canWrite}>
                      <SelectTrigger id="tpl-review">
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
                  )}
                />
              </FormField>

              <FormField htmlFor="tpl-sort" label="展示排序（越小越靠前）">
                <Input id="tpl-sort" type="number" disabled={!canWrite} {...form.register('sortOrder')} />
              </FormField>
            </div>

            <div className="divide-y divide-border/60 overflow-hidden rounded-[12px] bg-(--fill-2)">
              <div className="flex items-center justify-between px-3.5 py-2.5">
                <Label htmlFor="tpl-tavily" className="text-[13px]">
                  默认启用 Tavily 联网检索
                </Label>
                <Controller
                  control={form.control}
                  name="tavilyEnabled"
                  render={({ field }) => (
                    <Switch
                      id="tpl-tavily"
                      size="sm"
                      disabled={!canWrite}
                      checked={field.value}
                      onCheckedChange={field.onChange}
                    />
                  )}
                />
              </div>
              <div className="flex items-center justify-between px-3.5 py-2.5">
                <Label htmlFor="tpl-enabled" className="text-[13px]">
                  对用户可见并启用
                </Label>
                <Controller
                  control={form.control}
                  name="enabled"
                  render={({ field }) => (
                    <Switch
                      id="tpl-enabled"
                      size="sm"
                      disabled={!canWrite}
                      checked={field.value}
                      onCheckedChange={field.onChange}
                    />
                  )}
                />
              </div>
            </div>

            {editing ? (
              <>
                <Separator />
                <DiagnosticSection
                  fields={[
                    { label: '模板编号', value: editing.id },
                    { label: '创建时间', value: formatDateTime(editing.createdAt) },
                  ]}
                  rawJson={{
                    defaultModelConfig: editing.defaultModelConfig,
                    defaultToolConfig: editing.defaultToolConfig,
                  }}
                />
              </>
            ) : null}
          </form>

          {canWrite ? (
            <SheetFooter>
              <Button type="button" variant="outline" onClick={() => setDrawerOpen(false)}>
                取消
              </Button>
              <Button type="submit" form="template-editor-form" disabled={saveMutation.isPending}>
                {saveMutation.isPending ? <Loader2 className="size-4 animate-spin" /> : null}
                {editing ? '保存模板' : '创建模板'}
              </Button>
            </SheetFooter>
          ) : null}
        </SheetContent>
      </Sheet>

      <ConfirmDialog
        open={Boolean(deleteTarget)}
        onOpenChange={(open) => {
          if (!open) setDeleteTarget(null)
        }}
        title={`删除助手模板「${deleteTarget?.name}」`}
        description="删除后不会影响用户已经创建的助手，但新用户将无法再从该模板创建助手。"
        confirmLabel="确认删除"
        loading={deleteMutation.isPending}
        onConfirm={() => {
          if (deleteTarget) deleteMutation.mutate(deleteTarget.id)
        }}
      />
    </div>
  )
}
