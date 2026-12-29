import { useState } from 'react'
import type { FormEvent } from 'react'
import { FormField } from '@/components/common/form-field'
import { Button } from '@/components/ui/button'
import {
  Sheet,
  SheetContent,
  SheetDescription,
  SheetFooter,
  SheetHeader,
  SheetTitle,
} from '@/components/ui/sheet'
import { Input } from '@/components/ui/input'
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from '@/components/ui/select'
import { Textarea } from '@/components/ui/textarea'
import { TOOL_PATTERN_PRESETS } from '@/lib/formatters/labels'
import type { RiskRule, RiskRuleAction } from '@/lib/types/admin'

const ACTION_OPTIONS: Array<{ value: RiskRuleAction; label: string }> = [
  { value: 'DENY', label: '强制拦截' },
  { value: 'REQUIRE_USER_APPROVAL', label: '需用户确认' },
  { value: 'REQUIRE_REVIEW', label: '自动安全审核' },
  { value: 'ALLOW', label: '直接放行' },
]

interface RuleDraft {
  id: string
  action: RiskRuleAction
  toolPreset: string
  customToolPattern: string
  argsPattern: string
  minCallsInRun: string
  reason: string
}

function validateJavaCompatibleRegex(pattern: string): string | null {
  const trimmed = pattern.trim()
  if (!trimmed) return null
  const normalized = trimmed.replace(/^\(\?[imsux]+\)/, '')
  try {
    new RegExp(normalized)
    return null
  } catch {
    return '匹配表达式语法不正确'
  }
}

function toDraft(rule: RiskRule | null): RuleDraft {
  if (!rule) {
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

interface RuleEditorDialogProps {
  open: boolean
  initialRule: RiskRule | null
  onOpenChange: (open: boolean) => void
  onSave: (rule: RiskRule) => void
}

export function RuleEditorDialog({
  open,
  initialRule,
  onOpenChange,
  onSave,
}: RuleEditorDialogProps) {
  return (
    <Sheet open={open} onOpenChange={onOpenChange}>
      <SheetContent className="flex flex-col sm:max-w-lg">
        {open ? (
          <RuleEditorForm
            key={initialRule?.id ?? '__new__'}
            initialRule={initialRule}
            onClose={() => onOpenChange(false)}
            onSave={onSave}
          />
        ) : null}
      </SheetContent>
    </Sheet>
  )
}

function RuleEditorForm({
  initialRule,
  onClose,
  onSave,
}: {
  initialRule: RiskRule | null
  onClose: () => void
  onSave: (rule: RiskRule) => void
}) {
  const [draft, setDraft] = useState<RuleDraft>(() => toDraft(initialRule))
  const [reasonError, setReasonError] = useState('')
  const [customError, setCustomError] = useState('')

  const effectiveToolPattern =
    draft.toolPreset === '__custom__' ? draft.customToolPattern.trim() : draft.toolPreset
  const toolRegexError =
    draft.toolPreset === '__custom__' ? validateJavaCompatibleRegex(draft.customToolPattern) : null
  const argsRegexError = validateJavaCompatibleRegex(draft.argsPattern)

  const handleSubmit = (e: FormEvent<HTMLFormElement>) => {
    e.preventDefault()
    if (!effectiveToolPattern) {
      setCustomError('请填写自定义工具匹配表达式')
      return
    }
    if (toolRegexError) {
      setCustomError(toolRegexError)
      return
    }
    if (argsRegexError) {
      return
    }
    if (!draft.reason.trim()) {
      setReasonError('请填写简短的拦截或审批说明')
      return
    }
    const minCalls = draft.minCallsInRun.trim()
      ? Math.max(0, Number.parseInt(draft.minCallsInRun.trim(), 10) || 0)
      : 0

    onSave({
      id: draft.id.trim() || `rule-${Date.now().toString(36)}`,
      action: draft.action,
      toolPattern: effectiveToolPattern,
      ...(draft.argsPattern.trim() ? { argsPattern: draft.argsPattern.trim() } : {}),
      ...(minCalls > 0 ? { minCallsInRun: minCalls } : {}),
      reason: draft.reason.trim(),
    })
    onClose()
  }

  return (
    <>
      <SheetHeader>
        <SheetTitle>{initialRule ? '编辑风控规则' : '新增风控规则'}</SheetTitle>
        <SheetDescription>规则按列表顺序自上而下匹配，命中首条即执行对应动作。</SheetDescription>
      </SheetHeader>

      <form
        id="rule-editor-form"
        onSubmit={handleSubmit}
        className="flex-1 space-y-4 overflow-y-auto px-6 py-4"
        noValidate
      >
        <div className="grid gap-3 sm:grid-cols-2">
          <FormField htmlFor="rule-action" label="处置动作" required>
            <Select
              value={draft.action}
              onValueChange={(v) => {
                if (v) setDraft((prev) => ({ ...prev, action: v as RiskRuleAction }))
              }}
            >
              <SelectTrigger id="rule-action">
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
          </FormField>

          <FormField htmlFor="rule-tool" label="适用工具范围" required>
            <Select
              value={draft.toolPreset}
              onValueChange={(v) => {
                if (v) {
                  setDraft((prev) => ({ ...prev, toolPreset: v }))
                  setCustomError('')
                }
              }}
            >
              <SelectTrigger id="rule-tool">
                <SelectValue />
              </SelectTrigger>
              <SelectContent>
                {TOOL_PATTERN_PRESETS.map((opt) => (
                  <SelectItem key={opt.value} value={opt.value}>
                    {opt.label}
                  </SelectItem>
                ))}
                <SelectItem value="__custom__">自定义正则表达式…</SelectItem>
              </SelectContent>
            </Select>
          </FormField>
        </div>

        {draft.toolPreset === '__custom__' ? (
          <FormField
            htmlFor="rule-custom-tool"
            label="自定义工具正则"
            error={customError || toolRegexError || undefined}
            required
          >
            <Input
              id="rule-custom-tool"
              spellCheck={false}
              placeholder="例如 ^workspace_(write|delete)$"
              className="font-mono"
              value={draft.customToolPattern}
              aria-invalid={Boolean(customError || toolRegexError)}
              onChange={(e) => {
                setDraft((prev) => ({ ...prev, customToolPattern: e.target.value }))
                setCustomError('')
              }}
            />
          </FormField>
        ) : null}

        <div className="grid gap-3 sm:grid-cols-3">
          <FormField
            htmlFor="rule-args"
            label="参数内容匹配（可选正则）"
            error={argsRegexError || undefined}
            className="sm:col-span-2"
          >
            <Input
              id="rule-args"
              spellCheck={false}
              placeholder="例如 (?i)(rm\\s+-rf|/etc/passwd)"
              className="font-mono"
              value={draft.argsPattern}
              aria-invalid={Boolean(argsRegexError)}
              onChange={(e) => setDraft((prev) => ({ ...prev, argsPattern: e.target.value }))}
            />
          </FormField>

          <FormField htmlFor="rule-min-calls" label="单次运行最少调用">
            <Input
              id="rule-min-calls"
              type="number"
              min={0}
              placeholder="不限"
              value={draft.minCallsInRun}
              onChange={(e) => setDraft((prev) => ({ ...prev, minCallsInRun: e.target.value }))}
            />
          </FormField>
        </div>

        <FormField
          htmlFor="rule-reason"
          label="拦截或审批说明"
          error={reasonError || undefined}
          required
        >
          <Textarea
            id="rule-reason"
            rows={2}
            placeholder="简述触发该规则的原因，供审计与用户审批展示"
            value={draft.reason}
            aria-invalid={Boolean(reasonError)}
            onChange={(e) => {
              setDraft((prev) => ({ ...prev, reason: e.target.value }))
              if (reasonError) setReasonError('')
            }}
          />
        </FormField>

      </form>

      <SheetFooter>
        <Button type="button" variant="outline" onClick={onClose}>
          取消
        </Button>
        <Button type="submit" form="rule-editor-form">
          {initialRule ? '更新规则' : '加入草稿'}
        </Button>
      </SheetFooter>
    </>
  )
}
