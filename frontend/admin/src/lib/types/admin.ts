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
