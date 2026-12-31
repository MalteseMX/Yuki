export type ReasoningEffort = 'none' | 'low' | 'medium' | 'high' | 'xhigh' | 'max';
export type AssistantStatus = 'idle' | 'typing' | 'running_tool' | 'compacting';

export type AppIconName =
  | 'chat'
  | 'chat-filled'
  | 'compass'
  | 'compass-filled'
  | 'person'
  | 'person-filled'
  | 'plus'
  | 'search'
  | 'back'
  | 'chevron-right'
  | 'send'
  | 'attach'
  | 'image'
  | 'camera'
  | 'document'
  | 'pin'
  | 'pin-filled'
  | 'clock'
  | 'clock-filled'
  | 'sparkles'
  | 'globe'
  | 'extension'
  | 'bell'
  | 'sun'
  | 'moon'
  | 'contrast'
  | 'trash'
  | 'edit'
  | 'check'
  | 'close'
  | 'stop'
  | 'refresh'
  | 'logout'
  | 'lock'
  | 'mail'
  | 'key'
  | 'brain'
  | 'more'
  | 'link'
  | 'reply'
  | 'copy'
  | 'chevron-down'
  | 'chevron-up'
  | 'code'
  | 'phone'
  | 'trending'
  | 'flame'
  | 'game'
  | 'film'
  | 'planet'
  | 'browser'
  | 'cafe'
  | 'wallet'
  | 'eye'
  | 'eye-off'
  | 'share'
  | 'keyboard'
  | 'expand'
  | 'contract'
  | 'pause'
  | 'hand'
  | 'cursor'
  | 'rotate'
  | 'sidebar';

export interface UserSettings {
  timezone?: string;
  locale?: string;
  interests?: string[];
  onboardingCompleted?: boolean;
  proactiveEnabled?: boolean;
}

export interface InterestTopic {
  id: string;
  label: string;
  subtitle: string;
  icon: string;
}

export interface User {
  id: string;
  email: string;
  username: string;
  displayName: string;
  avatarAssetId?: string | null;
  status: string;
  hasPassword?: boolean;
  emailVerified?: boolean;
  emailVerifiedAt?: string | null;
  totpEnabled?: boolean;
  settings?: UserSettings;
  createdAt: string;
  updatedAt: string;
}

export interface UserSessionItem {
  id: string;
  userId: string;
  deviceId: string;
  deviceName: string;
  platform: string;
  expiresAt: string;
  lastSeenAt: string;
  createdAt: string;
  isCurrent?: boolean;
}

export interface OAuthIdentity {
  id: string;
  userId: string;
  provider: 'github' | 'linuxdo' | string;
  providerUserId: string;
  providerUsername: string;
  providerEmail?: string;
  avatarUrl?: string;
  createdAt: string;
}

export interface TotpSetupResult {
  secret: string;
  otpAuthUri: string;
}

export interface CreditAccount {
  userId: string;
  balanceUsdMicros: number;
  reservedUsdMicros: number;
  availableUsdMicros: number;
  status: 'active' | 'frozen' | string;
  frozenReason?: string;
  frozenAt?: string | null;
  updatedAt: string;
}

export interface CreditUsageLine {
  meter: string;
  quantity: number;
  unitSize: number;
  usdMicrosPerUnit: number;
  usdMicros: number;
  dimensions?: Record<string, string>;
}

export interface CreditLedgerEntry {
  id: number;
  userId: string;
  deltaUsdMicros: number;
  balanceAfterUsdMicros: number;
  kind: 'grant' | 'usage' | 'adjustment' | 'reversal' | string;
  reason: string;
  referenceType?: string;
  referenceId?: string;
  reversesEntryId?: number | null;
  createdAt: string;
  assistantId?: string | null;
  assistantName?: string;
  sourceType?: 'llm' | 'sandbox' | 'search' | string;
  productKey?: string;
  usageLines?: CreditUsageLine[];
}

export interface CreditDailyBucket {
  date: string;
  spendUsdMicros: number;
  totalTokens: number;
  inputTokens: number;
  cachedInputTokens: number;
  outputTokens: number;
  sandboxSeconds: number;
  searchCalls: number;
}

export interface CreditMonthlySummaryTotals {
  spendUsdMicros: number;
  totalTokens: number;
  inputTokens: number;
  cachedInputTokens: number;
  outputTokens: number;
  sandboxSeconds: number;
  searchCalls: number;
}

export interface CreditMonthlySummary {
  month: string;
  account: CreditAccount;
  totals: CreditMonthlySummaryTotals;
  days: CreditDailyBucket[];
}

export type CreditLedgerCategory = '' | 'llm' | 'sandbox' | 'search' | 'adjustment';

export interface PublicAuthConfig {
  registrationEnabled: boolean;
  turnstileEnabled: boolean;
  turnstileSiteKey: string;
  emailVerificationRequired: boolean;
  passwordResetEnabled?: boolean;
}

export interface AuthTokens {
  accessToken: string;
  refreshToken: string;
  expiresAt: string;
  user: User;
  localDbKey?: string;
  mfaRequired?: boolean;
  mfaToken?: string;
}

export interface ModelConfig {
  maxInputTokens: number;
  maxOutputTokens: number;
  compactRatio: number;
  reasoningEffort: ReasoningEffort;
  softStepWarn: number;
  hardStepGrace: number;
  coalesceMs: number;
}

export interface ToolConfig {
  tavilyEnabled: boolean;
  mcpIds: string[];
  reviewPolicy: 'default' | 'strict';
}

export interface MessagePart {
  type:
    | 'text'
    | 'image'
    | 'file'
    | 'audio'
    | 'web_sources'
    | 'browser_entry'
    | 'browser_takeover'
    | 'context_boundary'
    | 'approval_request';
  text?: string;
  assetId?: string;
  mimeType?: string;
  filename?: string;
  width?: number;
  height?: number;
  label?: string;
  assistantId?: string;
  takeoverId?: string;
  reason?: string;
  instructions?: string;
  status?: string;
  expiresAt?: string;
  data?: unknown;
}

export interface Message {
  id: string;
  userId: string;
  assistantId: string;
  seq: number;
  clientMsgId?: string | null;
  role: 'user' | 'assistant' | 'system_event';
  senderType: 'user' | 'send_message_tool' | 'system';
  runId?: string | null;
  toolCallId?: string | null;
  contentText: string;
  parts: MessagePart[];
  replyToSeq?: number | null;
  createdAt: string;
  updatedAt: string;
  _optimistic?: boolean;
  _failed?: boolean;
}

export interface Assistant {
  id: string;
  userId: string;
  name: string;
  avatarAssetId?: string | null;
  bio: string;
  systemPrompt: string;
  modelName: string;
  modelConfig: ModelConfig;
  toolConfig: ToolConfig;
  lastSeq: number;
  lastReadSeq: number;
  unreadCount: number;
  currentEpoch: number;
  coreMemoryRev: number;
  pinned: boolean;
  archived: boolean;
  lastMessageAt?: string | null;
  status?: AssistantStatus;
  lastMessage?: Message | null;
  createdAt: string;
  updatedAt: string;
}

export interface BrowserSandbox {
  id: string;
  userId: string;
  assistantId: string;
  externalId?: string;
  templateId: string;
  status:
    | 'cold'
    | 'creating'
    | 'initializing'
    | 'running'
    | 'pausing'
    | 'paused'
    | 'resuming'
    | 'destroying'
    | 'destroyed'
    | 'failed';
  errorMessage?: string;
  lastStartedAt?: string | null;
  lastActiveAt?: string | null;
  pausedAt?: string | null;
  lastBackupAt?: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface BrowserViewer {
  rfbWsUrl: string;
  controlWsUrl: string;
  vncPassword: string;
  expiresAt: string;
  runtimeRemainingSec: number;
}

export interface BrowserTakeover {
  id: string;
  assistantId: string;
  runId: string;
  initiatedBy?: 'user' | 'agent';
  reason: string;
  instructions: string;
  status: 'pending' | 'completed' | 'cancelled' | 'expired';
  resolutionNote?: string;
  expiresAt: string;
  resolvedAt?: string | null;
  createdAt: string;
}

export interface BrowserControlTab {
  targetId: string;
  title: string;
  url: string;
  active: boolean;
}

export interface BrowserStartResult {
  browser: BrowserSandbox;
  viewer: BrowserViewer;
  pendingTakeover?: BrowserTakeover | null;
}

export interface AssistantTemplate {
  id: string;
  name: string;
  avatarUrl: string;
  bio: string;
  systemPrompt: string;
  defaultModelName: string;
  defaultModelConfig: ModelConfig;
  defaultToolConfig: ToolConfig;
  sortOrder: number;
}

export interface BootstrapPayload {
  serverTime: string;
  assistants: Assistant[];
}

export interface AssistantDelta {
  assistantId: string;
  lastSeq: number;
  lastReadSeq: number;
  unreadCount: number;
  messages: Message[];
}

export interface AssistantSchedule {
  id: string;
  userId: string;
  assistantId: string;
  name: string;
  scheduleType: 'cron' | 'once' | 'interval';
  cronExpr?: string;
  intervalMinutes?: number | null;
  runAt?: string | null;
  timezone: string;
  promptPayload: string;
  enabled: boolean;
  lastTriggeredAt?: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface McpServer {
  id: string;
  userId: string;
  name: string;
  transport: 'http';
  endpointOrCmd: string;
  args?: string[];
  hasAuth: boolean;
  enabled: boolean;
  createdAt: string;
  updatedAt: string;
}

export interface ToolSpec {
  name: string;
  description: string;
  risk: 'safe' | 'review_required';
  source?: string;
}

export interface MediaAsset {
  id: string;
  mimeType: string;
  filename: string;
  sizeBytes: number;
  uploadStatus: string;
}

export interface MediaDownloadURLs {
  assetId: string;
  url: string;
  thumbnailUrl?: string;
  expiresAt: string;
}

export interface CoreMemoryEntry {
  id: string;
  sectionId: string;
  entryKey: string;
  content: string;
  updatedAt: string;
}

export interface CoreMemorySection {
  id: string;
  slug: string;
  title: string;
  description: string;
  entries?: CoreMemoryEntry[];
}

export interface CoreMemoryTree {
  assistantId: string;
  latestRev: number;
  sections: CoreMemorySection[];
}

export interface AssistantWebhook {
  id: string;
  userId: string;
  assistantId: string;
  name: string;
  description: string;
  token?: string;
  tokenPrefix: string;
  path?: string;
  enabled: boolean;
  disabledByAdmin: boolean;
  triggerCount: number;
  lastTriggeredAt?: string | null;
  lastStatus: string;
  lastError?: string;
  createdAt: string;
  updatedAt: string;
}

export interface ToolApproval {
  id: string;
  userId?: string;
  assistantId: string;
  runId: string;
  toolCallId?: string;
  toolName: string;
  arguments?: unknown;
  argumentsJson?: string;
  argumentsSha256?: string;
  riskLevel?: string;
  userSummary?: string;
  summary?: string;
  reason?: string;
  status: 'pending' | 'approved' | 'rejected' | 'expired';
  decidedNote?: string | null;
  decidedAt?: string | null;
  expiresAt?: string | null;
  createdAt?: string;
  updatedAt?: string;
}

export interface DraftAttachment {
  assetId: string;
  type: 'image' | 'file';
  filename: string;
  mimeType: string;
  localUri?: string;
  width?: number;
  height?: number;
}

export interface ChatDraft {
  text: string;
  attachments: DraftAttachment[];
  replyToSeq?: number | null;
  updatedAt: string;
}

export interface MessageSearchHit {
  assistantId: string;
  seq: number;
  message: Message;
  snippet: string;
}

export interface WSEnvelope {
  id?: string;
  type: string;
  ts?: string;
  assistantId?: string;
  data?: Record<string, unknown>;
}
