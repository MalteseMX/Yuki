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
  low: { label: '低风险', tone: 'secondary' },
  warn: { label: '提醒', tone: 'warning' },
  medium: { label: '中风险', tone: 'warning' },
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

const USER_STATUS_MAP: Record<string, LabelMeta> = {
  active: { label: '正常', tone: 'success' },
  suspended: { label: '已停用', tone: 'destructive' },
}

const CREDIT_STATUS_MAP: Record<string, LabelMeta> = {
  active: { label: '正常', tone: 'success' },
  frozen: { label: '已冻结', tone: 'destructive' },
}

const CREDIT_LEDGER_KIND_MAP: Record<string, LabelMeta> = {
  grant: { label: '发放额度', tone: 'success' },
  purchase: { label: '充值购入', tone: 'success' },
  refund: { label: '消费退回', tone: 'success' },
  usage: { label: '模型消耗', tone: 'secondary' },
  deduct: { label: '扣减消耗', tone: 'secondary' },
  adjustment: { label: '人工调账', tone: 'warning' },
  expire: { label: '到期清零', tone: 'outline' },
}

const CREDIT_SOURCE_MAP: Record<string, string> = {
  admin: '管理员操作',
  llm: '模型调用',
  chat: '助手对话',
  purchase: '在线充值',
  promo: '活动赠送',
  system: '系统结算',
  refund: '失败退回',
}

const RUN_STATUS_MAP: Record<string, LabelMeta> = {
  queued: { label: '排队中', tone: 'secondary' },
  running: { label: '执行中', tone: 'default' },
  waiting_approval: { label: '待用户审批', tone: 'warning' },
  completed: { label: '已完成', tone: 'success' },
  failed: { label: '执行失败', tone: 'destructive' },
  cancelled: { label: '已取消', tone: 'outline' },
  force_stopped: { label: '超步强停', tone: 'destructive' },
}

const RUN_TRIGGER_MAP: Record<string, string> = {
  chat: '用户对话',
  message: '用户消息',
  webhook: '外部触发器',
  cron: '定时计划',
  schedule: '定时计划',
  subagent: '协作派生',
  api: '接口调用',
}

const AGENT_ROLE_MAP: Record<string, string> = {
  assistant: '主助手',
  main: '主助手',
  subagent: '协作子任务',
  worker: '协作子任务',
  reviewer: '安全审核员',
}

const TOOL_CALL_STATUS_MAP: Record<string, LabelMeta> = {
  pending: { label: '待执行', tone: 'secondary' },
  running: { label: '执行中', tone: 'default' },
  awaiting_approval: { label: '待用户审批', tone: 'warning' },
  waiting_approval: { label: '待用户审批', tone: 'warning' },
  succeeded: { label: '已成功', tone: 'success' },
  completed: { label: '已成功', tone: 'success' },
  failed: { label: '执行失败', tone: 'destructive' },
  denied: { label: '已拒绝', tone: 'warning' },
  blocked: { label: '已拦截', tone: 'destructive' },
  cancelled: { label: '已取消', tone: 'outline' },
}

const REVIEW_DECISION_MAP: Record<string, LabelMeta> = {
  allow: { label: '审核放行', tone: 'success' },
  allowed: { label: '审核放行', tone: 'success' },
  approved: { label: '审核放行', tone: 'success' },
  auto_approved: { label: '自动放行', tone: 'success' },
  deny: { label: '审核拒绝', tone: 'destructive' },
  denied: { label: '审核拒绝', tone: 'destructive' },
  blocked: { label: '规则拦截', tone: 'destructive' },
  fail_closed: { label: '异常拦截', tone: 'destructive' },
  escalate_to_user: { label: '升级用户确认', tone: 'warning' },
  require_user_approval: { label: '升级用户确认', tone: 'warning' },
  not_required: { label: '免审直通', tone: 'outline' },
}

const APPROVAL_STATUS_MAP: Record<string, LabelMeta> = {
  pending: { label: '待审批', tone: 'warning' },
  approved: { label: '已同意', tone: 'success' },
  rejected: { label: '已拒绝', tone: 'destructive' },
  denied: { label: '已拒绝', tone: 'destructive' },
  expired: { label: '已过期', tone: 'outline' },
  cancelled: { label: '已取消', tone: 'outline' },
}

const WEBHOOK_STATUS_MAP: Record<string, LabelMeta> = {
  ok: { label: '成功', tone: 'success' },
  success: { label: '成功', tone: 'success' },
  accepted: { label: '已受理', tone: 'success' },
  failed: { label: '失败', tone: 'destructive' },
  error: { label: '异常', tone: 'destructive' },
  rate_limited: { label: '触发限流', tone: 'warning' },
  disabled: { label: '已禁用', tone: 'outline' },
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
  user: '用户管理',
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
  'admin.user.updated': '变更用户状态或昵称',
  'admin.credits.status_updated': '冻结或解冻额度账户',
  'admin.template.created': '新建助手模板',
  'admin.template.updated': '修改助手模板',
  'admin.template.deleted': '删除助手模板',
  'admin.webhook.updated': '调整触发器禁用状态',
  'admin.provider.updated': '更新模型或搜索服务商配置',
  'admin.provider.deleted': '删除服务商',
  'admin.model.created': '新增可用模型',
  'admin.model.updated': '更新可用模型配置',
  'admin.model.deleted': '删除可用模型',
  'admin.settings.updated': '修改系统运行参数',
}

const RESOURCE_TYPE_MAP: Record<string, string> = {
  risk_policy: '风控策略',
  tool: '助手工具',
  tool_call: '工具调用',
  provider: '模型/搜索服务商',
  provider_model: '可用模型',
  system_settings: '系统参数',
  assistant_template: '助手模板',
  webhook: '入站触发器',
  user: '用户账号',
}

const ADMIN_ROLE_MAP: Record<string, LabelMeta> = {
  super_admin: { label: '超级管理员', tone: 'default' },
  admin: { label: '管理员', tone: 'secondary' },
  auditor: { label: '审计员', tone: 'outline' },
}

const MODEL_TYPE_MAP: Record<string, LabelMeta> = {
  chat: { label: '对话模型', tone: 'default' },
  embedding: { label: '向量模型', tone: 'secondary' },
}

export const BUILTIN_TOOL_LABELS: Record<string, string> = {
  send_message: '发送回复消息',
  web_search: '联网检索',
  run_code: '代码编排执行',
  spawn_subagent: '派发协作子任务',
  memory_graph_search: '检索记忆图谱',
  memory_graph_upsert: '写入记忆图谱',
  memory_graph_invalidate: '废弃或合并记忆',
  memory_record_episode: '记录话题里程碑',
  context_history_fetch: '回溯历史上下文',
  context_item_read: '精读上下文条目',
  context_grep: '精确检索上下文',
  core_memory_upsert: '写入核心记忆',
  core_memory_delete: '删除核心记忆',
  workspace_tree: '浏览文件目录',
  workspace_read: '读取工作文件',
  workspace_write: '写入工作文件',
  workspace_mkdir: '新建文件夹',
  workspace_move: '移动或重命名文件',
  workspace_delete: '删除工作文件',
  workspace_search: '搜索工作文件',
  browser_open: '打开浏览器视图',
  browser_navigate: '浏览器页面导航',
  browser_snapshot: '读取网页结构与截图',
  browser_act: '浏览器页面交互',
  browser_eval: '浏览器脚本求值',
  sandbox_shell: '沙箱 Shell 数据处理',
  sandbox_sync: '同步工作区文件',
}

export const REASONING_EFFORT_OPTIONS: Array<{ value: string; label: string }> = [
  { value: 'none', label: '关闭深度思考' },
  { value: 'low', label: '轻度思考' },
  { value: 'medium', label: '标准思考' },
  { value: 'high', label: '深度思考' },
  { value: 'xhigh', label: '超深度思考' },
  { value: 'max', label: '极致深度思考' },
]

export const REVIEW_POLICY_OPTIONS: Array<{ value: string; label: string }> = [
  { value: 'default', label: '系统默认审核（推荐）' },
  { value: 'auto', label: '标准自动审核' },
  { value: 'strict', label: '严格审核（高危均需确认）' },
  { value: 'always_ask', label: '高敏感操作全部询问用户' },
  { value: 'permissive', label: '宽松模式（仅拦截禁令规则）' },
]

export const TOOL_PATTERN_PRESETS: Array<{ value: string; label: string }> = [
  { value: '.*', label: '全部工具' },
  { value: 'run_code', label: '代码编排执行' },
  { value: 'web_search', label: '联网检索' },
  { value: 'workspace_delete', label: '删除工作文件' },
  { value: 'workspace_write', label: '写入工作文件' },
  { value: 'browser_.*', label: '所有浏览器控制工具' },
  { value: 'sandbox_shell', label: '沙箱 Shell 数据处理' },
  { value: 'mcp_.*', label: '所有外部扩展工具' },
]

export const AUDIT_CATEGORY_OPTIONS: Array<{ value: string; label: string }> = [
  { value: 'all', label: '全部分类' },
  { value: 'risk_policy', label: '风控策略' },
  { value: 'risk_avc', label: '规则拦截' },
  { value: 'tool_reviewer', label: '自动审核' },
  { value: 'tool_approval', label: '用户审批' },
  { value: 'tool_security', label: '工具安全' },
  { value: 'user', label: '用户管理' },
  { value: 'billing', label: '额度账务' },
  { value: 'general', label: '常规操作' },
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

export function formatUserStatus(status: string): LabelMeta {
  return USER_STATUS_MAP[status.toLowerCase()] ?? { label: '正常', tone: 'secondary' }
}

export function formatCreditStatus(status: string): LabelMeta {
  return CREDIT_STATUS_MAP[status.toLowerCase()] ?? { label: '正常', tone: 'secondary' }
}

export function formatCreditLedgerKind(kind: string): LabelMeta {
  return CREDIT_LEDGER_KIND_MAP[kind.toLowerCase()] ?? { label: '余额变动', tone: 'secondary' }
}

export function formatCreditSource(source: string): string {
  return CREDIT_SOURCE_MAP[source.toLowerCase()] ?? '平台账务'
}

export function formatRunStatus(status: string): LabelMeta {
  return RUN_STATUS_MAP[status.toLowerCase()] ?? { label: '运行记录', tone: 'secondary' }
}

export function formatRunTrigger(trigger: string): string {
  return RUN_TRIGGER_MAP[trigger.toLowerCase()] ?? '会话触发'
}

export function formatAgentRole(role: string): string {
  return AGENT_ROLE_MAP[role.toLowerCase()] ?? '主助手'
}

export function formatToolCallStatus(status: string): LabelMeta {
  return TOOL_CALL_STATUS_MAP[status.toLowerCase()] ?? { label: '已记录', tone: 'secondary' }
}

export function formatReviewDecision(decision: string | null | undefined): LabelMeta {
  if (!decision) {
    return { label: '免审直通', tone: 'outline' }
  }
  return REVIEW_DECISION_MAP[decision.toLowerCase()] ?? { label: '已审核', tone: 'secondary' }
}

export function formatApprovalStatus(status: string): LabelMeta {
  return APPROVAL_STATUS_MAP[status.toLowerCase()] ?? { label: '已记录', tone: 'secondary' }
}

export function formatWebhookLastStatus(status: string | null | undefined): LabelMeta {
  if (!status) {
    return { label: '未触发', tone: 'outline' }
  }
  return WEBHOOK_STATUS_MAP[status.toLowerCase()] ?? { label: '已执行', tone: 'secondary' }
}

export function formatReasoningEffort(effort: string | null | undefined): string {
  const normalized = effort === 'off' ? 'none' : effort
  const found = REASONING_EFFORT_OPTIONS.find((o) => o.value === normalized)
  return found ? found.label : '标准思考'
}

export function formatReviewPolicy(policy: string | null | undefined): string {
  const found = REVIEW_POLICY_OPTIONS.find((o) => o.value === policy)
  return found ? found.label : '系统默认审核（推荐）'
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

export function formatAdminRole(role: string): LabelMeta {
  return ADMIN_ROLE_MAP[role.toLowerCase()] ?? { label: '管理员', tone: 'secondary' }
}

export function formatModelType(modelType: string): LabelMeta {
  return MODEL_TYPE_MAP[modelType.toLowerCase()] ?? { label: '对话模型', tone: 'secondary' }
}

export function formatProtocol(protocol: string): string {
  if (protocol === 'openai_responses') {
    return 'OpenAI 兼容接口'
  }
  if (protocol === 'tavily') {
    return 'Tavily 联网搜索'
  }
  if (protocol === 'e2b') {
    return 'E2B 云端沙箱'
  }
  return '标准服务接口'
}

export function translateProbeError(message: string): string {
  const lower = (message || '').toLowerCase()
  if (lower.includes('not configured')) {
    return '请先配置 API 密钥后再测试连接'
  }
  if (lower.includes('template not found')) {
    return 'E2B 密钥有效，但目标沙箱模板尚未构建，请点击「检测与构建」创建模板'
  }
  if (lower.includes('build failed')) {
    return 'E2B 沙箱模板最近一次构建失败，请点击「检测与构建」查看并重建'
  }
  if (lower.includes('401') || lower.includes('403') || lower.includes('unauthorized')) {
    return 'API 密钥鉴权失败，请检查密钥是否有效'
  }
  if (lower.includes('timeout')) {
    return '连接上游服务超时，请检查接口地址与网络连通性'
  }
  return '连接测试未通过，请检查接口地址与密钥是否正确'
}

export function formatUsdMicros(micros: number): string {
  const usd = micros / 1_000_000
  if (usd === 0) {
    return '$0.00'
  }
  if (Math.abs(usd) < 0.01) {
    return `${usd < 0 ? '-' : ''}$${Math.abs(usd).toFixed(4)}`
  }
  return `${usd < 0 ? '-' : ''}$${Math.abs(usd).toLocaleString('en-US', {
    minimumFractionDigits: 2,
    maximumFractionDigits: 2,
  })}`
}

export function formatSignedUsdMicros(micros: number): string {
  if (micros === 0) {
    return '$0.00'
  }
  const prefix = micros > 0 ? '+' : '-'
  const abs = Math.abs(micros) / 1_000_000
  if (abs < 0.01) {
    return `${prefix}$${abs.toFixed(4)}`
  }
  return `${prefix}$${abs.toLocaleString('en-US', {
    minimumFractionDigits: 2,
    maximumFractionDigits: 2,
  })}`
}

export function formatUsdPer1M(microsPer1M: number): string {
  const usd = microsPer1M / 1_000_000
  if (usd === 0) {
    return '$0.00'
  }
  if (usd < 0.01) {
    return `$${usd.toFixed(4)}`
  }
  return `$${usd.toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 4 })}`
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

export function formatRunDuration(startedAt: string | null | undefined, finishedAt: string | null | undefined): string {
  if (!startedAt) {
    return '—'
  }
  if (!finishedAt) {
    return '进行中'
  }
  const start = new Date(startedAt).getTime()
  const end = new Date(finishedAt).getTime()
  if (Number.isNaN(start) || Number.isNaN(end) || end < start) {
    return '—'
  }
  const ms = end - start
  if (ms < 1000) {
    return `${ms} ms`
  }
  if (ms < 60_000) {
    return `${(ms / 1000).toFixed(1)} s`
  }
  const mins = Math.floor(ms / 60_000)
  const secs = Math.round((ms % 60_000) / 1000)
  return `${mins} 分 ${secs} 秒`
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

/** Middle-truncation preserves both prefix and suffix of UUIDs/tokens (Apple HIG lists-and-tables.md). */
export function middleTruncate(value: string, head = 8, tail = 6): string {
  if (!value) {
    return '—'
  }
  if (value.length <= head + tail + 1) {
    return value
  }
  return `${value.slice(0, head)}…${value.slice(-tail)}`
}

export function toneBadgeClass(tone: SemanticTone): string {
  switch (tone) {
    case 'success':
      return 'border-transparent bg-(--status-success-bg) text-(--status-success-fg)'
    case 'warning':
      return 'border-transparent bg-(--status-warning-bg) text-(--status-warning-fg)'
    case 'destructive':
      return 'border-transparent bg-(--status-danger-bg) text-(--status-danger-fg)'
    case 'outline':
      return 'border-transparent bg-(--fill-2) text-muted-foreground'
    case 'default':
      return 'border-transparent bg-(--status-info-bg) text-(--status-info-fg)'
    default:
      return 'border-transparent bg-secondary text-foreground'
  }
}
