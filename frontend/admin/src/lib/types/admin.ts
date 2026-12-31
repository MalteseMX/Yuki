export type AnalyticsSource = 'clickhouse' | 'disabled' | 'degraded' | string

export type AdminRole = 'super_admin' | 'admin' | 'auditor'

export interface AdminAccountView {
  id: string
  email: string
  displayName: string
  role: AdminRole
  status: 'active' | 'suspended' | string
  totpEnabled: boolean
  createdAt: string
  updatedAt: string
}

export interface AdminLoginResult {
  accessToken: string | null
  mfaRequired: boolean
  mfaToken: string | null
  admin: AdminAccountView | null
}

export interface AdminSessionView {
  id: string
  deviceName: string
  ipAddress: string
  userAgent: string
  expiresAt: string
  lastSeenAt: string
  createdAt: string
  isCurrent: boolean
}

export interface TotpSetupView {
  secret: string
  otpAuthUri: string
}

export interface LatencyPercentiles {
  p50Ms: number
  p95Ms: number
  p99Ms: number
}

export interface PreviousPeriodSummary {
  totalRequests: number
  failedRequests: number
  totalInputTokens: number
  totalCachedTokens: number
  promptCacheHitRate: number
  totalCostMicros: number
  totalToolCalls: number
  blockedToolCalls: number
  ttftP95Ms: number
  durationP95Ms: number
}

export interface OverviewTimeSeriesPoint {
  bucketStart: string
  requestCount: number
  failedRequests: number
  inputTokens: number
  cachedTokens: number
  outputTokens: number
  reasoningTokens: number
  costMicros: number
  ttftP50Ms: number
  ttftP95Ms: number
  durationP95Ms: number
  toolCalls: number
  blockedToolCalls: number
}

export interface RoleSourceBreakdown {
  agentRole: string
  source: string
  requestCount: number
  inputTokens: number
  cachedTokens: number
  outputTokens: number
  reasoningTokens: number
  costMicros: number
}

export interface ToolUsageBreakdown {
  toolName: string
  callCount: number
  failedCount: number
  blockedCount: number
  escalatedCount: number
  avgDurationMs: number
  p95DurationMs: number
}

export interface ErrorBreakdown {
  statusCode: number
  errorType: string
  count: number
}

export interface AvcRuleHit {
  rule: string
  count: number
}

export interface ReviewFunnelSummary {
  allowed: number
  denied: number
  escalated: number
  failClosed: number
  skipped: number
  topAvcRules: AvcRuleHit[]
}

export interface OverviewAlertItem {
  id: string
  occurredAt: string
  category: string
  action: string
  severity: string
  outcome: string
  resourceType: string
  resourceId: string
}

export interface ModelCostBreakdown {
  model: string
  requestCount: number
  failedRequests?: number
  inputTokens: number
  cachedTokens: number
  outputTokens: number
  reasoningTokens: number
  costMicros: number
  avgTtftMs?: number
  p95DurationMs?: number
}

export interface AssistantCostBreakdown {
  assistantId: string
  assistantName?: string
  userId?: string | null
  userDisplayName?: string
  userEmail?: string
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
  previous?: PreviousPeriodSummary
  timeSeries?: OverviewTimeSeriesPoint[]
  roleBreakdowns?: RoleSourceBreakdown[]
  toolBreakdowns?: ToolUsageBreakdown[]
  errorBreakdowns?: ErrorBreakdown[]
  reviewFunnel?: ReviewFunnelSummary
  recentAlerts?: OverviewAlertItem[]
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

export type ReasoningEffort = 'none' | 'low' | 'medium' | 'high' | 'xhigh' | 'max'

export interface TemplateModelConfig {
  reasoningEffort?: ReasoningEffort | string
  /** @deprecated legacy field kept for read-only backward compatibility; write to defaultToolConfig.tavilyEnabled */
  webSearchEnabled?: boolean
  [key: string]: unknown
}

export interface TemplateToolConfig {
  tavilyEnabled?: boolean
  mcpIds?: string[]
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

export type ProviderCategory = 'llm' | 'search' | 'sandbox'

export interface ProviderExtraConfig {
  timeoutSeconds?: number
  cacheTtlSeconds?: number
  templateId?: string
  sandboxDomain?: string
  cpuCount?: number
  memoryMB?: number
  sandboxTimeoutSeconds?: number
  daemonDownloadUrl?: string
  sourceImage?: string
  proxyUrl?: string
  allowPrivateNav?: boolean
  [key: string]: unknown
}

export interface ProviderView {
  id: string
  name: string
  category: ProviderCategory
  protocol: string
  baseUrl: string
  hasApiKey: boolean
  apiKeyHint: string
  weight: number
  priority: number
  enabled: boolean
  rpmLimit: number
  tpmLimit: number
  extraConfig: ProviderExtraConfig
  isDefault: boolean
  modelCount: number
  updatedAt: string
}

export interface CreateProviderPayload {
  name: string
  category?: ProviderCategory
  protocol?: string
  baseUrl: string
  apiKey?: string
  weight: number
  priority: number
  enabled: boolean
  rpmLimit: number
  tpmLimit: number
  extraConfig?: ProviderExtraConfig
  isDefault?: boolean
}

export interface UpdateProviderPayload {
  name?: string
  baseUrl?: string
  apiKey?: string
  clearApiKey?: boolean
  weight?: number
  priority?: number
  enabled?: boolean
  rpmLimit?: number
  tpmLimit?: number
  extraConfig?: ProviderExtraConfig
  isDefault?: boolean
}

export interface ProviderTestResult {
  ok: boolean
  latencyMs: number
  message: string
  modelsFound: number
}

export interface UpstreamModelView {
  modelId: string
  displayName: string
  modelType: ProviderModelType
  maxInputTokens: number
  maxOutputTokens: number
  supportsReasoning: boolean
  supportsVision: boolean
  inputUsdPer1M: number | null
  cachedInputUsdPer1M: number | null
  outputUsdPer1M: number | null
}

export interface SandboxTemplateStatusView {
  exists: boolean
  templateId: string
  buildId: string
  buildStatus: string
  cpuCount: number
  memoryMb: number
  updatedAt: string
  sourceImage: string
  daemonDownloadUrl: string
  message: string
}

export interface BuildSandboxTemplatePayload {
  force?: boolean
  registryUsername?: string
  registryPassword?: string
}

export interface SandboxTemplateBuildRefView {
  templateId: string
  buildId: string
  status: string
  fromImage: string
  usedCustomImage: boolean
}

export interface TemplateBuildLogEntry {
  timestamp: number
  level: string
  message: string
  source: string
}

export interface SandboxTemplateBuildStatusView {
  templateId: string
  buildId: string
  status: string
  reason: string
  logEntries: TemplateBuildLogEntry[]
}

export type ProviderModelType = 'chat' | 'embedding'

export interface OpenRouterProviderRouting {
  only?: string[]
  order?: string[]
  ignore?: string[]
  sort?: 'price' | 'throughput' | 'latency'
  quantizations?: string[]
  allow_fallbacks?: boolean
  data_collection?: 'allow' | 'deny'
  zdr?: boolean
  require_parameters?: boolean
}

export interface ProviderModelMetadata extends Record<string, unknown> {
  provider?: OpenRouterProviderRouting
  extraBody?: Record<string, unknown>
}

export interface ProviderModelView {
  id: string
  providerId: string
  providerName: string
  modelId: string
  displayName: string
  modelType: ProviderModelType
  maxInputTokens: number
  maxOutputTokens: number
  embeddingDimensions: number
  supportsReasoning: boolean
  supportsVision: boolean
  defaultReasoningEffort: string
  isDefault: boolean
  enabled: boolean
  sortOrder: number
  metadata?: ProviderModelMetadata
  createdAt: string
  updatedAt: string
}

export interface UpsertModelPayload {
  providerId?: string
  modelId?: string
  displayName?: string
  modelType?: ProviderModelType
  maxInputTokens?: number
  maxOutputTokens?: number
  embeddingDimensions?: number
  supportsReasoning?: boolean
  supportsVision?: boolean
  defaultReasoningEffort?: string
  isDefault?: boolean
  enabled?: boolean
  sortOrder?: number
  metadata?: ProviderModelMetadata
}

export interface SystemSettingsMap {
  defaultModel: string
  defaultReasoningEffort: string
  reviewerModel: string
  reviewerReasoningEffort: string
  compactModel: string
  compactReasoningEffort: string
  embeddingModel: string
  maxInputTokens: number
  maxOutputTokens: number
  compactRatio: number
  softStepWarn: number
  hardStepGrace: number
  coalesceMs: number
}

export interface AuthSecuritySettingsView {
  registrationEnabled: boolean
  turnstileEnabled: boolean
  turnstileSiteKey: string
  hasTurnstileSecretKey: boolean
  turnstileSecretKeyHint: string
  turnstileAllowedHostnames: string[]
  blockDisposableEmails: boolean
}

export interface UpdateAuthSecurityPayload {
  registrationEnabled?: boolean
  turnstileEnabled?: boolean
  turnstileSiteKey?: string
  turnstileSecretKey?: string
  clearTurnstileSecretKey?: boolean
  turnstileAllowedHostnames?: string[]
  blockDisposableEmails?: boolean
}

export type SmtpEncryption = 'ssl' | 'starttls' | 'none'

export interface SmtpSettingsView {
  emailVerificationRequired: boolean
  smtpConfigured: boolean
  smtpHost: string
  smtpPort: number
  smtpEncryption: SmtpEncryption
  smtpUsername: string
  hasSmtpPassword: boolean
  smtpPasswordHint: string
  smtpFromAddress: string
  smtpFromName: string
}

export interface UpdateSmtpSettingsPayload {
  emailVerificationRequired?: boolean
  smtpHost?: string
  smtpPort?: number
  smtpEncryption?: SmtpEncryption
  smtpUsername?: string
  smtpPassword?: string
  clearSmtpPassword?: boolean
  smtpFromAddress?: string
  smtpFromName?: string
}

export interface SmtpTestResult {
  ok: boolean
  latencyMs: number
  message: string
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
