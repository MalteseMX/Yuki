import { useState } from 'react'
import type { FormEvent } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import {
  ArrowDown,
  ArrowUp,
  History,
  Loader2,
  Pencil,
  Plus,
  RotateCcw,
  Send,
  ShieldAlert,
  Trash2,
} from 'lucide-react'
import { toast } from 'sonner'
import { EmptyState } from '@/components/common/empty-state'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Card, CardContent } from '@/components/ui/card'
import {
  Dialog,
  DialogContent,
  DialogDescription,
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
import {
  Sheet,
  SheetContent,
  SheetDescription,
  SheetHeader,
  SheetTitle,
} from '@/components/ui/sheet'
import { Skeleton } from '@/components/ui/skeleton'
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
  TOOL_PATTERN_PRESETS,
  formatDateTime,
  formatRiskAction,
  formatToolPattern,
  toneBadgeClass,
} from '@/lib/formatters/labels'
import type { RiskPolicyView, RiskRule, RiskRuleAction } from '@/lib/types/admin'

interface RuleDraft {
  id: string
  action: RiskRuleAction
  toolPreset: string
  customToolPattern: string
  argsPattern: string
  minCallsInRun: string
  reason: string
}

const ACTION_OPTIONS: Array<{ value: RiskRuleAction; label: string }> = [
  { value: 'DENY', label: '强制拦截' },
  { value: 'REQUIRE_USER_APPROVAL', label: '需用户确认' },
  { value: 'REQUIRE_REVIEW', label: '自动安全审核' },
  { value: 'ALLOW', label: '直接放行' },
]

function validateRegex(pattern: string): string | null {
  const trimmed = pattern.trim()
  if (!trimmed) {
    return null
  }
  // Backend uses Java regex which supports inline (?i)/(?m)/(?s); strip leading flags for JS validation
  const normalized = trimmed.replace(/^\(\?[imsux]+\)/, '')
  try {
    new RegExp(normalized)
    return null
  } catch {
    return '匹配表达式语法不正确'
  }
}

function ruleToDraft(rule: RiskRule): RuleDraft {
  const isPreset = TOOL_PATTERN_PRESETS.some((p) => p.value === rule.toolPattern)
  return {
    id: rule.id,
    action: rule.action,
    toolPreset: isPreset ? rule.toolPattern : '__custom__',
    customToolPattern: isPreset ? '' : rule.toolPattern,
    argsPattern: rule.argsPattern ?? '',
    minCallsInRun: rule.minCallsInRun && rule.minCallsInRun > 0 ? String(rule.minCallsInRun) : '',
    reason: rule.reason,
  }
}

function createEmptyDraft(): RuleDraft {
  return {
    id: `rule-${Date.now().toString(36)}`,
    action: 'REQUIRE_USER_APPROVAL',
    toolPreset: '.*',
    customToolPattern: '',
    argsPattern: '',
    minCallsInRun: '',
    reason: '',
  }
}

export function RiskPoliciesPage() {
  const queryClient = useQueryClient()
  const [draftRules, setDraftRules] = useState<RiskRule[] | null>(null)
  const [editingIndex, setEditingIndex] = useState<number | null>(null)
  const [ruleDialogOpen, setRuleDialogOpen] = useState(false)
  const [ruleDraft, setRuleDraft] = useState<RuleDraft>(createEmptyDraft)
  const [publishDialogOpen, setPublishDialogOpen] = useState(false)
  const [publishNote, setPublishNote] = useState('')
  const [historyOpen, setHistoryOpen] = useState(false)

  const { data, isLoading } = useQuery({
    queryKey: ['admin', 'risk-policy'],
    queryFn: () => adminApi.getActiveRiskPolicy(),
  })

  const historyQuery = useQuery({
    queryKey: ['admin', 'risk-policy', 'history'],
    queryFn: () => adminApi.listRiskPolicyHistory(20),
    enabled: historyOpen,
  })

  const serverRules = data?.spec?.rules ?? []
  const rules = draftRules ?? serverRules
  const isDirty = draftRules !== null && JSON.stringify(draftRules) !== JSON.stringify(serverRules)

  const publishMutation = useMutation({
    mutationFn: ({ nextRules, note }: { nextRules: RiskRule[]; note: string }) =>
      adminApi.publishRiskPolicy({ rules: nextRules }, note),
    onSuccess: () => {
      toast.success('风控策略已发布并实时生效')
      setPublishDialogOpen(false)
      setPublishNote('')
      setDraftRules(null)
      void queryClient.invalidateQueries({ queryKey: ['admin', 'risk-policy'] })
    },
    onError: (err) => toast.error(getErrorMessage(err)),
  })

  const openAddDialog = () => {
    setEditingIndex(null)
    setRuleDraft(createEmptyDraft())
    setRuleDialogOpen(true)
  }

  const openEditDialog = (index: number) => {
    setEditingIndex(index)
    setRuleDraft(ruleToDraft(rules[index]))
    setRuleDialogOpen(true)
  }

  const handleMoveRule = (index: number, delta: -1 | 1) => {
    const target = index + delta
    if (target < 0 || target >= rules.length) {
      return
    }
    const next = [...rules]
    const [moved] = next.splice(index, 1)
    next.splice(target, 0, moved)
    setDraftRules(next)
  }

  const handleDeleteRule = (index: number) => {
    const next = rules.filter((_, idx) => idx !== index)
    setDraftRules(next)
  }

  const handleLoadVersion = (version: RiskPolicyView) => {
    setDraftRules(version.spec?.rules ?? [])
    setPublishNote(`基于 v${version.version} 回滚调整`)
    setHistoryOpen(false)
    toast.success(`已将 v${version.version} 规则载入草稿，确认后点击「发布策略」生效`)
  }

  const effectiveToolPattern =
    ruleDraft.toolPreset === '__custom__' ? ruleDraft.customToolPattern.trim() : ruleDraft.toolPreset
  const toolRegexError =
    ruleDraft.toolPreset === '__custom__' ? validateRegex(ruleDraft.customToolPattern) : null
  const argsRegexError = validateRegex(ruleDraft.argsPattern)

  const handleSaveRule = (e: FormEvent<HTMLFormElement>) => {
    e.preventDefault()
    if (!effectiveToolPattern) {
      toast.error('请指定适用工具或匹配表达式')
      return
    }
    if (toolRegexError || argsRegexError) {
      toast.error(toolRegexError ?? argsRegexError ?? '表达式格式有误')
      return
    }
    if (!ruleDraft.reason.trim()) {
      toast.error('请填写简短的拦截或审批说明')
      return
    }
    const minCalls = ruleDraft.minCallsInRun.trim()
      ? Math.max(0, Number.parseInt(ruleDraft.minCallsInRun.trim(), 10) || 0)
      : 0

    const nextRule: RiskRule = {
      id: ruleDraft.id.trim() || `rule-${Date.now().toString(36)}`,
      action: ruleDraft.action,
      toolPattern: effectiveToolPattern,
      ...(ruleDraft.argsPattern.trim() ? { argsPattern: ruleDraft.argsPattern.trim() } : {}),
      ...(minCalls > 0 ? { minCallsInRun: minCalls } : {}),
      reason: ruleDraft.reason.trim(),
    }

    const nextList = [...rules]
    if (editingIndex === null) {
      nextList.push(nextRule)
    } else {
      nextList[editingIndex] = nextRule
    }
    setDraftRules(nextList)
    setRuleDialogOpen(false)
  }

  const handlePublishConfirm = (e: FormEvent<HTMLFormElement>) => {
    e.preventDefault()
    if (!publishNote.trim()) {
      toast.error('请填写本次策略变更备注')
      return
    }
    publishMutation.mutate({ nextRules: rules, note: publishNote.trim() })
  }

  const historyItems = historyQuery.data?.items ?? []

  return (
    <div className="mx-auto max-w-7xl space-y-5">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex flex-wrap items-center gap-2.5">
          <h2 className="text-lg font-semibold tracking-tight">风控策略</h2>
          <Badge variant="outline" className={toneBadgeClass(isDirty ? 'warning' : 'success')}>
            {isDirty ? '有未发布修改' : data?.version ? `v${data.version} 生效中` : '当前生效'}
          </Badge>
          {data?.createdAt ? (
            <span className="text-xs tabular-nums text-muted-foreground">
              最近更新：{formatDateTime(data.createdAt)}
            </span>
          ) : null}
        </div>

        <div className="flex items-center gap-2">
          <Button type="button" variant="outline" size="sm" onClick={() => setHistoryOpen(true)}>
            <History className="size-3.5" />
            历史版本
          </Button>
          {isDirty ? (
            <Button
              type="button"
              variant="outline"
              size="sm"
              onClick={() => setDraftRules(null)}
            >
              <RotateCcw className="size-3.5" />
              放弃修改
            </Button>
          ) : null}
          <Button type="button" variant="outline" size="sm" onClick={openAddDialog}>
            <Plus className="size-3.5" />
            新增规则
          </Button>
          <Button
            type="button"
            size="sm"
            disabled={!isDirty || publishMutation.isPending}
            onClick={() => setPublishDialogOpen(true)}
          >
            <Send className="size-3.5" />
            发布策略
          </Button>
        </div>
      </div>

      <Card>
        <CardContent className="p-0">
          {isLoading ? (
            <div className="space-y-3 p-6">
              <Skeleton className="h-11 w-full rounded-xl" />
              <Skeleton className="h-11 w-full rounded-xl" />
              <Skeleton className="h-11 w-full rounded-xl" />
            </div>
          ) : rules.length === 0 ? (
            <div className="p-6">
              <EmptyState
                icon={<ShieldAlert className="size-5" />}
                title="暂无管控规则"
                action={
                  <Button type="button" size="sm" onClick={openAddDialog}>
                    <Plus className="size-3.5" />
                    新增规则
                  </Button>
                }
              />
            </div>
          ) : (
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead className="w-16">顺序</TableHead>
                  <TableHead className="w-32">管控动作</TableHead>
                  <TableHead className="w-48">适用工具</TableHead>
                  <TableHead>触发条件</TableHead>
                  <TableHead>说明文案</TableHead>
                  <TableHead className="w-36 text-right">操作</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {rules.map((rule, index) => {
                  const actionMeta = formatRiskAction(rule.action)
                  return (
                    <TableRow key={`${rule.id}-${index}`}>
                      <TableCell className="tabular-nums text-muted-foreground">
                        #{index + 1}
                      </TableCell>
                      <TableCell>
                        <Badge variant="outline" className={toneBadgeClass(actionMeta.tone)}>
                          {actionMeta.label}
                        </Badge>
                      </TableCell>
                      <TableCell className="font-medium">
                        {formatToolPattern(rule.toolPattern)}
                      </TableCell>
                      <TableCell className="max-w-72 space-y-1 text-xs text-muted-foreground">
                        {rule.argsPattern ? (
                          <div className="truncate font-mono text-[11px]" title={rule.argsPattern}>
                            参数：{rule.argsPattern}
                          </div>
                        ) : null}
                        {rule.minCallsInRun && rule.minCallsInRun > 0 ? (
                          <div className="tabular-nums">单轮调用 ≥ {rule.minCallsInRun} 次</div>
                        ) : null}
                        {!rule.argsPattern && (!rule.minCallsInRun || rule.minCallsInRun <= 0) ? (
                          <span>命中工具即触发</span>
                        ) : null}
                      </TableCell>
                      <TableCell className="max-w-80 truncate text-sm text-foreground">
                        {rule.reason || '—'}
                      </TableCell>
                      <TableCell className="text-right">
                        <div className="inline-flex items-center gap-0.5">
                          <Button
                            type="button"
                            variant="ghost"
                            size="icon-xs"
                            aria-label="上移优先级"
                            disabled={index === 0}
                            onClick={() => handleMoveRule(index, -1)}
                          >
                            <ArrowUp className="size-3.5" />
                          </Button>
                          <Button
                            type="button"
                            variant="ghost"
                            size="icon-xs"
                            aria-label="下移优先级"
                            disabled={index === rules.length - 1}
                            onClick={() => handleMoveRule(index, 1)}
                          >
                            <ArrowDown className="size-3.5" />
                          </Button>
                          <Button
                            type="button"
                            variant="ghost"
                            size="icon-xs"
                            aria-label="编辑规则"
                            onClick={() => openEditDialog(index)}
                          >
                            <Pencil className="size-3.5" />
                          </Button>
                          <Button
                            type="button"
                            variant="ghost"
                            size="icon-xs"
                            aria-label="删除规则"
                            className="text-destructive hover:text-destructive"
                            onClick={() => handleDeleteRule(index)}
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

      <Sheet open={historyOpen} onOpenChange={setHistoryOpen}>
        <SheetContent className="flex flex-col sm:max-w-lg">
          <SheetHeader>
            <SheetTitle>策略历史版本</SheetTitle>
            <SheetDescription>
              查看历史发布记录，可将任意版本载入当前草稿进行对比或回滚发布。
            </SheetDescription>
          </SheetHeader>

          <div className="flex-1 space-y-3 overflow-y-auto px-4 py-2">
            {historyQuery.isLoading ? (
              <div className="space-y-3">
                <Skeleton className="h-20 w-full rounded-xl" />
                <Skeleton className="h-20 w-full rounded-xl" />
              </div>
            ) : historyItems.length === 0 ? (
              <EmptyState icon={<History className="size-5" />} title="暂无历史策略版本" />
            ) : (
              historyItems.map((item) => {
                const count = item.spec?.rules?.length ?? 0
                return (
                  <div
                    key={item.version}
                    className="space-y-2 rounded-xl border border-border/70 p-3.5"
                  >
                    <div className="flex items-center justify-between gap-2">
                      <div className="flex items-center gap-2">
                        <span className="font-semibold tabular-nums">v{item.version}</span>
                        {item.active ? (
                          <Badge variant="outline" className={toneBadgeClass('success')}>
                            当前生效
                          </Badge>
                        ) : null}
                        <Badge variant="secondary" className="tabular-nums">
                          {count} 条规则
                        </Badge>
                      </div>
                      <span className="text-xs text-muted-foreground tabular-nums">
                        {formatDateTime(item.createdAt)}
                      </span>
                    </div>
                    <p className="text-xs text-muted-foreground">
                      {item.note || '未填写变更备注'}
                    </p>
                    {!item.active ? (
                      <div className="pt-1">
                        <Button
                          type="button"
                          variant="outline"
                          size="xs"
                          onClick={() => handleLoadVersion(item)}
                        >
                          <RotateCcw className="size-3" />
                          以此版本为基础编辑
                        </Button>
                      </div>
                    ) : null}
                  </div>
                )
              })
            )}
          </div>
        </SheetContent>
      </Sheet>

      <Dialog open={ruleDialogOpen} onOpenChange={setRuleDialogOpen}>
        <DialogContent className="sm:max-w-lg">
          <DialogHeader>
            <DialogTitle>{editingIndex === null ? '新增管控规则' : '编辑管控规则'}</DialogTitle>
          </DialogHeader>
          <form onSubmit={handleSaveRule} className="space-y-4">
            <div className="space-y-1.5">
              <Label>管控动作</Label>
              <Select
                value={ruleDraft.action}
                onValueChange={(value) => {
                  if (value) {
                    setRuleDraft((s) => ({ ...s, action: value as RiskRuleAction }))
                  }
                }}
              >
                <SelectTrigger className="w-full cursor-pointer">
                  <SelectValue />
                </SelectTrigger>
                <SelectContent>
                  {ACTION_OPTIONS.map((opt) => (
                    <SelectItem key={opt.value} value={opt.value}>
                      {opt.label}
                    </SelectItem>
                  ))}
                </SelectContent>
              </Select>
            </div>

            <div className="space-y-1.5">
              <Label>适用工具</Label>
              <Select
                value={ruleDraft.toolPreset}
                onValueChange={(value) => {
                  if (value) {
                    setRuleDraft((s) => ({ ...s, toolPreset: value }))
                  }
                }}
              >
                <SelectTrigger className="w-full cursor-pointer">
                  <SelectValue />
                </SelectTrigger>
                <SelectContent>
                  {TOOL_PATTERN_PRESETS.map((opt) => (
                    <SelectItem key={opt.value} value={opt.value}>
                      {opt.label}
                    </SelectItem>
                  ))}
                  <SelectItem value="__custom__">自定义匹配表达式</SelectItem>
                </SelectContent>
              </Select>

              {ruleDraft.toolPreset === '__custom__' ? (
                <div className="pt-1.5">
                  <Input
                    placeholder="例如：workspace_(write|delete)"
                    value={ruleDraft.customToolPattern}
                    onChange={(e) =>
                      setRuleDraft((s) => ({ ...s, customToolPattern: e.target.value }))
                    }
                    aria-invalid={Boolean(toolRegexError)}
                  />
                  {toolRegexError ? (
                    <p className="mt-1 text-xs text-destructive">{toolRegexError}</p>
                  ) : null}
                </div>
              ) : null}
            </div>

            <div className="space-y-1.5">
              <Label htmlFor="rule-args-pattern">高危参数匹配规则（可选）</Label>
              <Input
                id="rule-args-pattern"
                placeholder="留空表示不限参数内容，支持正则表达式"
                value={ruleDraft.argsPattern}
                onChange={(e) => setRuleDraft((s) => ({ ...s, argsPattern: e.target.value }))}
                aria-invalid={Boolean(argsRegexError)}
              />
              {argsRegexError ? (
                <p className="text-xs text-destructive">{argsRegexError}</p>
              ) : null}
            </div>

            <div className="space-y-1.5">
              <Label htmlFor="rule-min-calls">单轮调用次数阈值（次）</Label>
              <Input
                id="rule-min-calls"
                type="number"
                min={0}
                placeholder="不限"
                value={ruleDraft.minCallsInRun}
                onChange={(e) => setRuleDraft((s) => ({ ...s, minCallsInRun: e.target.value }))}
              />
            </div>

            <div className="space-y-1.5">
              <Label htmlFor="rule-reason">说明文案</Label>
              <Textarea
                id="rule-reason"
                rows={2}
                placeholder="触发本规则时展示的简短原因"
                value={ruleDraft.reason}
                onChange={(e) => setRuleDraft((s) => ({ ...s, reason: e.target.value }))}
              />
            </div>

            <DialogFooter>
              <Button type="button" variant="outline" onClick={() => setRuleDialogOpen(false)}>
                取消
              </Button>
              <Button type="submit">保存至草稿</Button>
            </DialogFooter>
          </form>
        </DialogContent>
      </Dialog>

      <Dialog open={publishDialogOpen} onOpenChange={setPublishDialogOpen}>
        <DialogContent className="sm:max-w-md">
          <DialogHeader>
            <DialogTitle>确认发布新风控策略</DialogTitle>
            <DialogDescription>
              发布后将立即应用于全站助手的工具调用与敏感操作管控，请确认规则顺序无误并填写变更备注。
            </DialogDescription>
          </DialogHeader>
          <form onSubmit={handlePublishConfirm} className="space-y-4">
            <div className="space-y-1.5">
              <Label htmlFor="policy-note">变更备注</Label>
              <Input
                id="policy-note"
                placeholder="例如：收紧外部写操作审批条件"
                value={publishNote}
                onChange={(e) => setPublishNote(e.target.value)}
                autoFocus
              />
            </div>
            <DialogFooter>
              <Button
                type="button"
                variant="outline"
                onClick={() => setPublishDialogOpen(false)}
                disabled={publishMutation.isPending}
              >
                取消
              </Button>
              <Button type="submit" variant="destructive" disabled={publishMutation.isPending}>
                {publishMutation.isPending ? (
                  <>
                    <Loader2 className="size-4 animate-spin" />
                    发布中…
                  </>
                ) : (
                  '确认发布并生效'
                )}
              </Button>
            </DialogFooter>
          </form>
        </DialogContent>
      </Dialog>
    </div>
  )
}
