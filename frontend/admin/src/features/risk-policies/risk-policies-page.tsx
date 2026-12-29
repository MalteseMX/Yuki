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
import { FormField } from '@/components/common/form-field'
import { PageHeader } from '@/components/common/page-header'
import { QueryErrorCard } from '@/components/common/query-error-card'
import { ReadonlyNotice } from '@/components/common/readonly-notice'
import { StatusBadge } from '@/components/common/status-badge'
import { UnsavedChangesDialog } from '@/components/common/unsaved-changes-dialog'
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
import { RuleEditorDialog } from '@/features/risk-policies/rule-editor-dialog'
import { useUnsavedGuard } from '@/hooks/use-unsaved-guard'
import { adminApi } from '@/lib/api/admin'
import { getErrorMessage } from '@/lib/api/error-map'
import { queryKeys } from '@/lib/api/query-keys'
import { formatDateTime, formatRiskAction, formatToolPattern } from '@/lib/formatters/labels'
import type { RiskPolicyView, RiskRule } from '@/lib/types/admin'
import { useAuth } from '@/stores/auth-context'

export function RiskPoliciesPage() {
  const queryClient = useQueryClient()
  const { canWrite, isReadOnly } = useAuth()

  const [draftRules, setDraftRules] = useState<RiskRule[] | null>(null)
  const [editingIndex, setEditingIndex] = useState<number | null>(null)
  const [ruleDialogOpen, setRuleDialogOpen] = useState(false)
  const [publishDialogOpen, setPublishDialogOpen] = useState(false)
  const [publishNote, setPublishNote] = useState('')
  const [publishError, setPublishError] = useState('')
  const [historyOpen, setHistoryOpen] = useState(false)

  const policyQuery = useQuery({
    queryKey: queryKeys.riskPolicy.active,
    queryFn: () => adminApi.getActiveRiskPolicy(),
  })

  const historyQuery = useQuery({
    queryKey: queryKeys.riskPolicy.history,
    queryFn: () => adminApi.listRiskPolicyHistory(20),
    enabled: historyOpen,
  })

  const serverRules = policyQuery.data?.spec?.rules ?? []
  const rules = draftRules ?? serverRules
  const isDirty =
    canWrite && draftRules !== null && JSON.stringify(draftRules) !== JSON.stringify(serverRules)

  const blocker = useUnsavedGuard(isDirty)

  const publishMutation = useMutation({
    mutationFn: ({ nextRules, note }: { nextRules: RiskRule[]; note: string }) =>
      adminApi.publishRiskPolicy({ rules: nextRules }, note),
    onSuccess: () => {
      toast.success('风控策略已发布并实时生效')
      setPublishDialogOpen(false)
      setPublishNote('')
      setPublishError('')
      setDraftRules(null)
      void queryClient.invalidateQueries({ queryKey: queryKeys.riskPolicy.active })
      void queryClient.invalidateQueries({ queryKey: queryKeys.riskPolicy.history })
    },
    onError: (err) => toast.error(getErrorMessage(err)),
  })

  const moveRule = (index: number, delta: -1 | 1) => {
    const target = index + delta
    if (target < 0 || target >= rules.length) return
    const next = [...rules]
    const [moved] = next.splice(index, 1)
    next.splice(target, 0, moved)
    setDraftRules(next)
  }

  const deleteRule = (index: number) => {
    setDraftRules(rules.filter((_, idx) => idx !== index))
  }

  const loadHistoryVersion = (version: RiskPolicyView) => {
    setDraftRules(version.spec?.rules ?? [])
    setPublishNote(`基于 v${version.version} 回滚调整`)
    setHistoryOpen(false)
    toast.success(`已载入 v${version.version} 到草稿，确认后点击「发布策略」生效`)
  }

  const handleSaveRule = (rule: RiskRule) => {
    const next = [...rules]
    if (editingIndex === null) {
      next.push(rule)
    } else {
      next[editingIndex] = rule
    }
    setDraftRules(next)
  }

  const handlePublish = (e: FormEvent<HTMLFormElement>) => {
    e.preventDefault()
    if (!publishNote.trim()) {
      setPublishError('请填写本次策略变更说明（将写入版本历史与审计日志）')
      return
    }
    publishMutation.mutate({ nextRules: rules, note: publishNote.trim() })
  }

  const historyItems = historyQuery.data?.items ?? []

  return (
    <div className="mx-auto max-w-7xl space-y-5">
      <PageHeader
        title="风控策略"
        badge={
          <div className="flex items-center gap-1.5">
            {policyQuery.data ? (
              <Badge variant="secondary" className="font-mono tabular-nums">
                v{policyQuery.data.version}
              </Badge>
            ) : null}
            <StatusBadge
              label={isDirty ? '草稿未发布' : '当前已生效'}
              tone={isDirty ? 'warning' : 'success'}
            />
          </div>
        }
        actions={
          <>
            <Button type="button" variant="outline" size="sm" onClick={() => setHistoryOpen(true)}>
              <History className="size-3.5" strokeWidth={1.75} />
              版本历史
            </Button>
            {canWrite ? (
              <>
                {isDirty ? (
                  <Button
                    type="button"
                    variant="outline"
                    size="sm"
                    onClick={() => setDraftRules(null)}
                  >
                    <RotateCcw className="size-3.5" strokeWidth={1.75} />
                    放弃草稿
                  </Button>
                ) : null}
                <Button
                  type="button"
                  variant="tinted"
                  size="sm"
                  onClick={() => {
                    setEditingIndex(null)
                    setRuleDialogOpen(true)
                  }}
                >
                  <Plus className="size-4" strokeWidth={1.75} />
                  新增规则
                </Button>
                <Button
                  type="button"
                  size="sm"
                  disabled={!isDirty}
                  onClick={() => {
                    setPublishError('')
                    setPublishDialogOpen(true)
                  }}
                >
                  <Send className="size-3.5" strokeWidth={1.75} />
                  发布策略
                </Button>
              </>
            ) : null}
          </>
        }
      />

      {isReadOnly ? <ReadonlyNotice /> : null}

      {policyQuery.isError ? (
        <QueryErrorCard error={policyQuery.error} onRetry={() => void policyQuery.refetch()} />
      ) : null}

      <Card>
        <CardContent className="p-0">
          {policyQuery.isLoading ? (
            <div className="space-y-2.5 p-5">
              <Skeleton className="h-12 w-full rounded-[10px]" />
              <Skeleton className="h-12 w-full rounded-[10px]" />
            </div>
          ) : rules.length === 0 ? (
            <EmptyState
              icon={<ShieldAlert className="size-5" />}
              title="当前无自定义风控规则"
              action={
                canWrite ? (
                  <Button
                    type="button"
                    size="sm"
                    onClick={() => {
                      setEditingIndex(null)
                      setRuleDialogOpen(true)
                    }}
                  >
                    <Plus className="size-4" strokeWidth={1.75} />
                    新增规则
                  </Button>
                ) : undefined
              }
            />
          ) : (
            <Table caption="风控优先级规则表">
              <TableHeader>
                <TableRow>
                  <TableHead className="w-16">顺位</TableHead>
                  <TableHead className="w-36">处置动作</TableHead>
                  <TableHead>适用工具</TableHead>
                  <TableHead>参数条件 / 频次</TableHead>
                  <TableHead>规则说明</TableHead>
                  {canWrite ? <TableHead className="w-40 text-right">操作</TableHead> : null}
                </TableRow>
              </TableHeader>
              <TableBody>
                {rules.map((rule, index) => {
                  const actionMeta = formatRiskAction(rule.action)
                  return (
                    <TableRow key={`${rule.id}-${index}`}>
                      <TableCell className="font-mono text-xs tabular-nums text-muted-foreground">
                        #{index + 1}
                      </TableCell>
                      <TableCell>
                        <StatusBadge label={actionMeta.label} tone={actionMeta.tone} />
                      </TableCell>
                      <TableCell className="font-medium text-foreground">
                        {formatToolPattern(rule.toolPattern)}
                      </TableCell>
                      <TableCell>
                        <div className="flex flex-col gap-0.5 text-xs">
                          {rule.argsPattern ? (
                            <span className="max-w-52 truncate font-mono text-muted-foreground">
                              {rule.argsPattern}
                            </span>
                          ) : null}
                          {rule.minCallsInRun ? (
                            <span className="tabular-nums text-muted-foreground">
                              调用 ≥ {rule.minCallsInRun} 次
                            </span>
                          ) : null}
                          {!rule.argsPattern && !rule.minCallsInRun ? (
                            <span className="text-muted-foreground">—</span>
                          ) : null}
                        </div>
                      </TableCell>
                      <TableCell className="max-w-64 truncate text-muted-foreground">
                        {rule.reason}
                      </TableCell>
                      {canWrite ? (
                        <TableCell className="text-right">
                          <div className="flex items-center justify-end gap-0.5">
                            <Button
                              type="button"
                              variant="ghost"
                              size="icon-xs"
                              disabled={index === 0}
                              aria-label={`上移规则 #${index + 1}`}
                              onClick={() => moveRule(index, -1)}
                            >
                              <ArrowUp className="size-3.5" strokeWidth={1.75} />
                            </Button>
                            <Button
                              type="button"
                              variant="ghost"
                              size="icon-xs"
                              disabled={index === rules.length - 1}
                              aria-label={`下移规则 #${index + 1}`}
                              onClick={() => moveRule(index, 1)}
                            >
                              <ArrowDown className="size-3.5" strokeWidth={1.75} />
                            </Button>
                            <Button
                              type="button"
                              variant="ghost"
                              size="icon-xs"
                              aria-label={`编辑规则 #${index + 1}`}
                              onClick={() => {
                                setEditingIndex(index)
                                setRuleDialogOpen(true)
                              }}
                            >
                              <Pencil className="size-3.5" strokeWidth={1.75} />
                            </Button>
                            <Button
                              type="button"
                              variant="ghost"
                              size="icon-xs"
                              className="text-(--status-danger-fg)"
                              aria-label={`删除规则 #${index + 1}`}
                              onClick={() => deleteRule(index)}
                            >
                              <Trash2 className="size-3.5" strokeWidth={1.75} />
                            </Button>
                          </div>
                        </TableCell>
                      ) : null}
                    </TableRow>
                  )
                })}
              </TableBody>
            </Table>
          )}
        </CardContent>
      </Card>

      <RuleEditorDialog
        open={ruleDialogOpen}
        initialRule={editingIndex !== null ? rules[editingIndex] ?? null : null}
        onOpenChange={setRuleDialogOpen}
        onSave={handleSaveRule}
      />

      <Dialog open={publishDialogOpen} onOpenChange={setPublishDialogOpen}>
        <DialogContent>
          <DialogHeader>
            <DialogTitle>发布新版本风控策略</DialogTitle>
            <DialogDescription>
              本次共包含 {rules.length} 条规则，发布后将实时广播至所有执行节点并生成新版本号。
            </DialogDescription>
          </DialogHeader>
          <form onSubmit={handlePublish} className="space-y-4" noValidate>
            <FormField
              htmlFor="publish-note"
              label="变更说明"
              error={publishError || undefined}
              required
            >
              <Input
                id="publish-note"
                value={publishNote}
                aria-invalid={Boolean(publishError)}
                onChange={(e) => {
                  setPublishNote(e.target.value)
                  if (publishError) setPublishError('')
                }}
                placeholder="例如：收紧外部 MCP 工具删除类操作需用户确认"
              />
            </FormField>
            <DialogFooter>
              <Button type="button" variant="outline" onClick={() => setPublishDialogOpen(false)}>
                取消
              </Button>
              <Button type="submit" disabled={publishMutation.isPending}>
                {publishMutation.isPending ? <Loader2 className="size-4 animate-spin" /> : null}
                确认发布
              </Button>
            </DialogFooter>
          </form>
        </DialogContent>
      </Dialog>

      <Sheet open={historyOpen} onOpenChange={setHistoryOpen}>
        <SheetContent className="flex flex-col sm:max-w-md">
          <SheetHeader>
            <SheetTitle>策略版本历史</SheetTitle>
            <SheetDescription>查看历史发布记录，可将任意版本载入草稿进行回滚。</SheetDescription>
          </SheetHeader>
          <div className="flex-1 space-y-2.5 overflow-y-auto px-5 py-4">
            {historyQuery.isLoading ? (
              <Skeleton className="h-20 w-full rounded-[12px]" />
            ) : historyItems.length === 0 ? (
              <EmptyState icon={<History className="size-5" />} title="暂无历史发布记录" />
            ) : (
              historyItems.map((ver) => (
                <div
                  key={ver.version}
                  className="apple-hairline space-y-2 rounded-[14px] bg-card p-3.5 text-xs"
                >
                  <div className="flex items-center justify-between gap-2">
                    <div className="flex items-center gap-2">
                      <span className="font-mono text-sm font-semibold tabular-nums">
                        v{ver.version}
                      </span>
                      {ver.active ? <StatusBadge label="当前生效" tone="success" /> : null}
                    </div>
                    <span className="tabular-nums text-muted-foreground">
                      {ver.spec?.rules?.length ?? 0} 条规则
                    </span>
                  </div>
                  <p className="text-foreground">{ver.note || '无变更说明'}</p>
                  <div className="flex items-center justify-between pt-1 text-[11px] text-muted-foreground">
                    <span className="tabular-nums">{formatDateTime(ver.createdAt)}</span>
                    {canWrite && !ver.active ? (
                      <Button
                        type="button"
                        variant="tinted"
                        size="xs"
                        onClick={() => loadHistoryVersion(ver)}
                      >
                        载入草稿
                      </Button>
                    ) : null}
                  </div>
                </div>
              ))
            )}
          </div>
        </SheetContent>
      </Sheet>

      <UnsavedChangesDialog blocker={blocker} />
    </div>
  )
}
