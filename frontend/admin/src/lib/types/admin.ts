export type AnalyticsSource = 'clickhouse' | 'disabled' | 'degraded' | string

export interface LatencyPercentiles {
  p50Ms: number
  p95Ms: number
  p99Ms: number
}

export interface ModelCostBreakdown {
  model: string
  requestCount: number
  inputTokens: number
  cachedTokens: number
  outputTokens: number
  reasoningTokens: number
  costMicros: number
}

export interface AssistantCostBreakdown {
  assistantId: string
  requestCount: number
  inputTokens: number
  cachedTokens: number
  outputTokens: number
  costMicros: number
}

export interface AdminOperationalStats {
  totalUsers: number
  activeUsers: number
  suspendedUsers: number
  totalAssistants: number
  totalCreditBalanceMicros: number
  frozenCreditAccounts: number
  runningRuns: number
  forceStoppedRuns: number
  pendingApprovals: number
}

export interface PlatformOverviewMetrics {
  from: string
  to: string
  totalRequests: number
  failedRequests: number
  totalInputTokens: number
  totalCachedTokens: number
  totalOutputTokens: number
  totalReasoningTokens: number
  promptCacheHitRate: number
  totalCostMicros: number
  ttft: LatencyPercentiles
  duration: LatencyPercentiles
  totalToolCalls: number
  blockedToolCalls: number
  modelBreakdowns: ModelCostBreakdown[]
  assistantBreakdowns: AssistantCostBreakdown[]
  analyticsSource: AnalyticsSource
  operational?: AdminOperationalStats
}

export interface AdminUserSummary {
  id: string
  email: string
  username: string
  displayName: string
  status: string
  totpEnabled: boolean
  assistantCount: number
  balanceUsdMicros: number
  reservedUsdMicros: number
  availableUsdMicros: number
  creditStatus: string
  createdAt: string
  updatedAt: string
}

export interface UpdateUserPayload {
  status?: 'active' | 'suspended'
  displayName?: string
}

export interface AdminCreditAccountSummary {
  userId: string
  email: string
  username: string
  displayName: string
  balanceUsdMicros: number
  reservedUsdMicros: number
  availableUsdMicros: number
  status: string
  frozenReason: string
  frozenAt: string | null
  updatedAt: string
}

export interface CreditLedgerView {
  id: number
  userId: string
  deltaUsdMicros: number
  balanceAfterUsdMicros: number
  kind: string
  sourceType: string
  reason: string
  productKey: string
  createdAt: string
}

export interface AdjustCreditPayload {
  idempotencyKey: string
  deltaUsdMicros: number
  reason: string
}

export interface UpdateCreditStatusPayload {
  status: 'active' | 'frozen'
  frozenReason?: string
}

export interface TemplateModelConfig {
  reasoningEffort?: string
  webSearchEnabled?: boolean
  [key: string]: unknown
}

export interface TemplateToolConfig {
  reviewPolicy?: string
  [key: string]: unknown
}

export interface AssistantTemplateView {
  id: string
  name: string
  avatarUrl: string
  bio: string
  systemPrompt: string
  defaultModelName: string
  defaultModelConfig: TemplateModelConfig
  defaultToolConfig: TemplateToolConfig
  sortOrder: number
  enabled: boolean
  createdAt: string
  updatedAt: string
}

export interface UpsertTemplatePayload {
  name?: string
  avatarUrl?: string
  bio?: string
  systemPrompt?: string
  defaultModelName?: string
  defaultModelConfig?: TemplateModelConfig
  defaultToolConfig?: TemplateToolConfig
  sortOrder?: number
  enabled?: boolean
}

export interface AdminRunSummary {
  id: string
  userId: string
  userDisplayName: string
  userEmail: string
  assistantId: string
  assistantName: string
  rootRunId: string | null
  parentRunId: string | null
  depth: number
  agentRole: string
  workflowId: string
  triggerType: string
  status: string
  stepCount: number
  inputTokens: number
  cachedTokens: number
  outputTokens: number
  reasoningTokens: number
  errorJson: string
  startedAt: string
  finishedAt: string | null
}

export interface AdminToolCallSummary {
  id: string
  userId: string
  userDisplayName: string
  assistantId: string
  assistantName: string
  runId: string
  epoch: number
  stepNo: number
  parentToolCallId: string | null
  programCallIndex: number | null
  toolName: string
  argumentsJson: string
  status: string
  reviewDecision: string
  reviewReason: string
  outputContent: string
  durationMs: number
  startedAt: string
  finishedAt: string | null
}

export interface AdminApprovalSummary {
  id: string
  userId: string
  userDisplayName: string
  assistantId: string
  assistantName: string
  runId: string
  toolCallId: string
  toolName: string
  argumentsJson: string
  riskLevel: string
  userSummary: string
  reason: string
  status: string
  decidedNote: string
  decidedAt: string | null
  expiresAt: string | null
  createdAt: string
}

export interface AdminRunTrace {
  run: AdminRunSummary
  toolCalls: AdminToolCallSummary[]
  childRuns: AdminRunSummary[]
  approvals: AdminApprovalSummary[]
}

export interface AdminWebhookSummary {
  id: string
  userId: string
  userDisplayName: string
  userEmail: string
  assistantId: string
  assistantName: string
  name: string
  description: string
  tokenPrefix: string
  enabled: boolean
  disabledByAdmin: boolean
  triggerCount: number
  lastTriggeredAt: string | null
  lastStatus: string
  lastError: string
  createdAt: string
  updatedAt: string
}

export interface ProviderView {
  id: string
  name: string
  protocol: string
  baseUrl: string
  weight: number
  priority: number
  enabled: boolean
  rpmLimit: number
  tpmLimit: number
  updatedAt: string
}

export interface CreateProviderPayload {
  name: string
  baseUrl: string
  apiKey: string
  weight: number
  priority: number
  enabled: boolean
  rpmLimit: number
  tpmLimit: number
}

export interface UpdateProviderPayload {
  name?: string
  baseUrl?: string
  apiKey?: string
  weight?: number
  priority?: number
  enabled?: boolean
  rpmLimit?: number
  tpmLimit?: number
}

export interface CreatePricePayload {
  modelName: string
  inputMicrosPer1M: number
  cachedInputMicrosPer1M: number
  outputMicrosPer1M: number
  effectiveFrom?: string
}

export interface ModelPriceView {
  id: string
  modelName: string
  inputMicrosPer1M: number
  cachedInputMicrosPer1M: number
  outputMicrosPer1M: number
  effectiveFrom: string
  createdAt: string
}

export type RiskRuleAction = 'ALLOW' | 'REQUIRE_REVIEW' | 'REQUIRE_USER_APPROVAL' | 'DENY'

export interface RiskRule {
  id: string
  action: RiskRuleAction
  toolPattern: string
  argsPattern?: string
  minCallsInRun?: number
  reason: string
}

export interface RiskPolicySpec {
  rules: RiskRule[]
}

export interface RiskPolicyView {
  version: number
  active: boolean
  spec: RiskPolicySpec
  note: string
  createdBy: string | null
  createdAt: string
}

export interface AuditEventView {
  id: string
  userId: string | null
  actorType: string
  actorId: string
  category: string
  action: string
  severity: string
  outcome: string
  resourceType: string
  resourceId: string
  metadata: Record<string, unknown>
  occurredAt: string
}

export interface AuditLogSearchParams {
  category?: string
  action?: string
  severity?: string
  outcome?: string
  q?: string
  from?: string
  to?: string
  limit?: number
  offset?: number
}

export interface ApiErrorBody {
  code?: string
  error?: string
}
