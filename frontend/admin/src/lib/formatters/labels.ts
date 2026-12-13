import type { RiskRuleAction } from '@/lib/types/admin'

export type SemanticTone = 'default' | 'secondary' | 'destructive' | 'outline' | 'success' | 'warning'

export interface LabelMeta {
  label: string
  tone: SemanticTone
}

const RISK_ACTION_MAP: Record<RiskRuleAction, LabelMeta> = {
  ALLOW: { label: '直接放行', tone: 'success' },
  REQUIRE_REVIEW: { label: '自动安全审核', tone: 'secondary' },
  REQUIRE_USER_APPROVAL: { label: '需用户确认', tone: 'warning' },
  DENY: { label: '强制拦截', tone: 'destructive' },
}

const SEVERITY_MAP: Record<string, LabelMeta> = {
  info: { label: '常规', tone: 'secondary' },
  low: { label: '常规', tone: 'secondary' },
  warn: { label: '提醒', tone: 'warning' },
  medium: { label: '提醒', tone: 'warning' },
  high: { label: '高危', tone: 'warning' },
  critical: { label: '严重', tone: 'destructive' },
}

const OUTCOME_MAP: Record<string, LabelMeta> = {
  success: { label: '成功', tone: 'success' },
  allowed: { label: '已放行', tone: 'success' },
  denied: { label: '已拒绝', tone: 'warning' },
  blocked: { label: '已拦截', tone: 'warning' },
  failure: { label: '失败', tone: 'destructive' },
  error: { label: '失败', tone: 'destructive' },
}

const ACTOR_TYPE_MAP: Record<string, string> = {
  admin: '管理员',
  user: '普通用户',
  assistant: '助手',
  agent: '助手',
  subagent: '协作子任务',
  sandbox: '执行环境',
  system: '系统',
}

const CATEGORY_MAP: Record<string, string> = {
  risk_policy: '风控策略',
  risk_avc: '规则拦截',
  tool_reviewer: '自动审核',
  tool_approval: '用户审批',
  tool_security: '工具安全',
  auth: '账号安全',
  billing: '额度账务',
  general: '常规操作',
}

const ACTION_MAP: Record<string, string> = {
  publish: '发布新风控策略',
  deny: '拦截高危调用',
  fail_closed: '审核异常自动拦截',
  escalate_to_user: '发起用户确认审批',
  verify_mismatch: '审批参数校验不一致',
  'tool.blocked': '拦截高危工具调用',
  'admin.risk_policy.dispatched': '发布新风控策略',
  'admin.user.updated': '变更用户状态或权限',
  'admin.settings.updated': '修改系统配置',
}

const RESOURCE_TYPE_MAP: Record<string, string> = {
  risk_policy: '风控策略',
  tool: '助手工具',
  tool_call: '工具调用',
  provider: '模型服务商',
  user: '用户账号',
}

export const BUILTIN_TOOL_LABELS: Record<string, string> = {
  send_message: '发送回复消息',
  web_search: '联网检索',
  run_code: '代码编排执行',
  spawn_subagent: '派发协作子任务',
  memory_search: '检索长期记忆',
  conversation_detail_search: '回看历史细节',
  core_memory_upsert: '写入核心记忆',
  core_memory_delete: '删除核心记忆',
  workspace_tree: '浏览文件目录',
  workspace_read: '读取工作文件',
  workspace_write: '写入工作文件',
  workspace_mkdir: '新建文件夹',
  workspace_move: '移动或重命名文件',
  workspace_delete: '删除工作文件',
  workspace_search: '搜索工作文件',
}

export const TOOL_PATTERN_PRESETS: Array<{ value: string; label: string }> = [
  { value: '.*', label: '全部工具' },
  { value: 'run_code', label: '代码编排执行' },
  { value: 'web_search', label: '联网检索' },
  { value: 'workspace_delete', label: '删除工作文件' },
  { value: 'workspace_write', label: '写入工作文件' },
  { value: 'mcp_.*', label: '所有外部扩展工具' },
]

export const AUDIT_CATEGORY_OPTIONS: Array<{ value: string; label: string }> = [
  { value: 'all', label: '全部分类' },
  { value: 'risk_policy', label: '风控策略' },
  { value: 'risk_avc', label: '规则拦截' },
  { value: 'tool_reviewer', label: '自动审核' },
  { value: 'tool_approval', label: '用户审批' },
  { value: 'tool_security', label: '工具安全' },
]

export const AUDIT_SEVERITY_OPTIONS: Array<{ value: string; label: string }> = [
  { value: 'all', label: '全部级别' },
  { value: 'info', label: '常规' },
  { value: 'warn', label: '提醒' },
  { value: 'high', label: '高危' },
  { value: 'critical', label: '严重' },
]

export const AUDIT_OUTCOME_OPTIONS: Array<{ value: string; label: string }> = [
  { value: 'all', label: '全部结果' },
  { value: 'success', label: '成功' },
  { value: 'denied', label: '已拒绝' },
  { value: 'failure', label: '失败' },
]

export function formatRiskAction(action: RiskRuleAction): LabelMeta {
  return RISK_ACTION_MAP[action] ?? { label: '自动安全审核', tone: 'secondary' }
}

export function formatSeverity(severity: string): LabelMeta {
  return SEVERITY_MAP[severity.toLowerCase()] ?? { label: '常规', tone: 'secondary' }
}

export function formatOutcome(outcome: string): LabelMeta {
  return OUTCOME_MAP[outcome.toLowerCase()] ?? { label: '已完成', tone: 'secondary' }
}

export function formatActorType(actorType: string): string {
  return ACTOR_TYPE_MAP[actorType.toLowerCase()] ?? '系统'
}

export function formatCategory(category: string): string {
  return CATEGORY_MAP[category.toLowerCase()] ?? '其他分类'
}

export function formatAuditAction(category: string, action: string): string {
  const key = action.toLowerCase()
  if (ACTION_MAP[key]) {
    return ACTION_MAP[key]
  }
  if (category === 'risk_policy') {
    return '风控策略变更'
  }
  return '安全管控事件'
}

export function formatResourceLabel(resourceType: string, resourceId: string): string {
  const typeLower = resourceType.toLowerCase()
  if (typeLower === 'tool' || typeLower === 'tool_call') {
    return formatToolName(resourceId)
  }
  if (typeLower === 'risk_policy') {
    return '当前生效风控策略'
  }
  return RESOURCE_TYPE_MAP[typeLower] ?? '业务对象'
}

export function formatToolName(toolName: string): string {
  if (!toolName) {
    return '未知能力'
  }
  if (BUILTIN_TOOL_LABELS[toolName]) {
    return BUILTIN_TOOL_LABELS[toolName]
  }
  if (toolName.startsWith('mcp_')) {
    const parts = toolName.split('_')
    const shortName = parts.length > 2 ? parts.slice(2).join('_') : toolName.slice(4)
    return `外部扩展 · ${shortName}`
  }
  return toolName
}

export function formatToolPattern(pattern: string): string {
  if (!pattern || pattern === '.*') {
    return '全部工具'
  }
  if (pattern === 'mcp_.*') {
    return '所有外部扩展工具'
  }
  if (BUILTIN_TOOL_LABELS[pattern]) {
    return BUILTIN_TOOL_LABELS[pattern]
  }
  return `自定义匹配（${pattern}）`
}

export function formatProtocol(protocol: string): string {
  if (protocol === 'openai_responses') {
    return 'OpenAI 兼容接口'
  }
  return '标准模型接口'
}

export function formatUsdMicros(micros: number): string {
  const usd = micros / 1_000_000
  if (usd === 0) {
    return '$0.00'
  }
  if (Math.abs(usd) < 0.01) {
    return `$${usd.toFixed(4)}`
  }
  return `$${usd.toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`
}

export function formatCompactNumber(value: number): string {
  if (!Number.isFinite(value)) {
    return '0'
  }
  if (value >= 100_000_000) {
    return `${(value / 100_000_000).toFixed(2)} 亿`
  }
  if (value >= 10_000) {
    return `${(value / 10_000).toFixed(1)} 万`
  }
  return value.toLocaleString('zh-CN')
}

export function formatPercent(ratio: number): string {
  if (!Number.isFinite(ratio)) {
    return '0.0%'
  }
  return `${(ratio * 100).toFixed(1)}%`
}

export function formatLatencyMs(ms: number): string {
  if (!Number.isFinite(ms) || ms <= 0) {
    return '—'
  }
  if (ms >= 1000) {
    return `${(ms / 1000).toFixed(2)} s`
  }
  return `${Math.round(ms)} ms`
}

export function formatDateTime(iso: string | null | undefined): string {
  if (!iso) {
    return '—'
  }
  const date = new Date(iso)
  if (Number.isNaN(date.getTime())) {
    return '—'
  }
  return date.toLocaleString('zh-CN', {
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
    hour12: false,
  })
}

export function maskIdentifier(id: string): string {
  if (!id || id.length <= 8) {
    return id || '—'
  }
  return `助手 #${id.slice(0, 6).toUpperCase()}`
}

export function toneBadgeClass(tone: SemanticTone): string {
  switch (tone) {
    case 'success':
      return 'border-emerald-500/20 bg-emerald-500/10 text-emerald-700 dark:text-emerald-400'
    case 'warning':
      return 'border-amber-500/20 bg-amber-500/10 text-amber-700 dark:text-amber-400'
    case 'destructive':
      return 'border-destructive/20 bg-destructive/10 text-destructive'
    case 'outline':
      return 'border-border bg-transparent text-foreground'
    case 'default':
      return 'border-primary/20 bg-primary/10 text-primary'
    default:
      return 'border-transparent bg-secondary text-secondary-foreground'
  }
}
