export type ReasoningEffort = 'none' | 'low' | 'medium' | 'high' | 'xhigh' | 'max';
export type AssistantStatus = 'idle' | 'typing' | 'running_tool' | 'compacting';

export interface UserSettings {
  timezone?: string;
  locale?: string;
  interests?: string[];
  onboarding_completed?: boolean;
  proactive_enabled?: boolean;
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
  display_name: string;
  avatar_asset_id?: string | null;
  status: string;
  has_password?: boolean;
  email_verified?: boolean;
  email_verified_at?: string | null;
  totp_enabled?: boolean;
  settings?: UserSettings;
  created_at: string;
  updated_at: string;
}

export interface UserSessionItem {
  id: string;
  user_id: string;
  device_id: string;
  device_name: string;
  platform: string;
  expires_at: string;
  last_seen_at: string;
  created_at: string;
  is_current?: boolean;
}

export interface OAuthIdentity {
  id: string;
  user_id: string;
  provider: 'github' | 'linuxdo' | string;
  provider_user_id: string;
  provider_username: string;
  provider_email?: string;
  avatar_url?: string;
  created_at: string;
}

export interface TOTPSetupResult {
  secret: string;
  otpauth_uri: string;
}

export interface CreditAccount {
  user_id: string;
  balance_usd_micros: number;
  reserved_usd_micros: number;
  available_usd_micros: number;
  status: 'active' | 'frozen' | string;
  frozen_reason?: string;
  frozen_at?: string | null;
  updated_at: string;
}

export interface CreditUsageLine {
  meter: string;
  quantity: number;
  unit_size: number;
  usd_micros_per_unit: number;
  usd_micros: number;
  dimensions?: Record<string, string>;
}

export interface CreditLedgerEntry {
  id: number;
  user_id: string;
  delta_usd_micros: number;
  balance_after_usd_micros: number;
  kind: 'grant' | 'usage' | 'adjustment' | 'reversal' | string;
  reason: string;
  reference_type?: string;
  reference_id?: string;
  reverses_entry_id?: number | null;
  created_at: string;
  assistant_id?: string | null;
  assistant_name?: string;
  source_type?: 'llm' | 'sandbox' | 'search' | string;
  product_key?: string;
  usage_lines?: CreditUsageLine[];
}

export interface CreditDailyBucket {
  date: string;
  spend_usd_micros: number;
  total_tokens: number;
  input_tokens: number;
  cached_input_tokens: number;
  output_tokens: number;
  sandbox_seconds: number;
  search_calls: number;
}

export interface CreditMonthlySummaryTotals {
  spend_usd_micros: number;
  total_tokens: number;
  input_tokens: number;
  cached_input_tokens: number;
  output_tokens: number;
  sandbox_seconds: number;
  search_calls: number;
}

export interface CreditMonthlySummary {
  month: string;
  account: CreditAccount;
  totals: CreditMonthlySummaryTotals;
  days: CreditDailyBucket[];
}

export type CreditLedgerCategory = '' | 'llm' | 'sandbox' | 'search' | 'adjustment';

export interface AuthTokens {
  access_token: string;
  refresh_token: string;
  expires_at: string;
  user: User;
  local_db_key?: string;
  mfa_required?: boolean;
  mfa_token?: string;
}

export interface ModelConfig {
  max_input_tokens: number;
  max_output_tokens: number;
  compact_ratio: number;
  reasoning_effort: ReasoningEffort;
  soft_step_warn: number;
  hard_step_grace: number;
  coalesce_ms: number;
}

export interface ToolConfig {
  tavily_enabled: boolean;
  mcp_ids: string[];
  review_policy: 'default' | 'strict';
}

export interface MessagePart {
  type: 'text' | 'image' | 'file' | 'audio' | 'web_sources' | 'desktop_entry' | 'context_boundary';
  text?: string;
  asset_id?: string;
  mime_type?: string;
  filename?: string;
  width?: number;
  height?: number;
  data?: unknown;
}

export interface Message {
  id: string;
  user_id: string;
  assistant_id: string;
  seq: number;
  client_msg_id?: string | null;
  role: 'user' | 'assistant' | 'system_event';
  sender_type: 'user' | 'send_message_tool' | 'system';
  run_id?: string | null;
  tool_call_id?: string | null;
  content_text: string;
  parts: MessagePart[];
  reply_to_seq?: number | null;
  created_at: string;
  updated_at: string;
  // 前端乐观态标记（非后端字段）
  _optimistic?: boolean;
  _failed?: boolean;
}

export interface Assistant {
  id: string;
  user_id: string;
  name: string;
  avatar_asset_id?: string | null;
  bio: string;
  system_prompt: string;
  model_name: string;
  model_config: ModelConfig;
  tool_config: ToolConfig;
  last_seq: number;
  last_read_seq: number;
  unread_count: number;
  current_epoch: number;
  core_memory_rev: number;
  pinned: boolean;
  archived: boolean;
  last_message_at?: string | null;
  status?: AssistantStatus;
  last_message?: Message | null;
  created_at: string;
  updated_at: string;
}

export interface DesktopSandbox {
  id: string;
  user_id: string;
  assistant_id: string;
  external_id?: string;
  template_id: string;
  status: 'cold' | 'creating' | 'initializing' | 'running' | 'pausing' | 'paused' | 'resuming' | 'destroying' | 'destroyed' | 'failed';
  error_message?: string;
  last_started_at?: string | null;
  paused_at?: string | null;
  last_backup_at?: string | null;
  created_at: string;
  updated_at: string;
}

export interface DesktopViewer {
  rfb_ws_url: string;
  control_ws_url: string;
  vnc_password: string;
  expires_at: string;
  runtime_remaining_sec: number;
}

export interface DesktopStartResult {
  desktop: DesktopSandbox;
  viewer: DesktopViewer;
}

export interface AssistantTemplate {
  id: string;
  name: string;
  avatar_url: string;
  bio: string;
  system_prompt: string;
  default_model_name: string;
  default_model_config: ModelConfig;
  default_tool_config: ToolConfig;
  sort_order: number;
}

export interface BootstrapPayload {
  server_time: string;
  assistants: Assistant[];
}

export interface AssistantDelta {
  assistant_id: string;
  last_seq: number;
  last_read_seq: number;
  unread_count: number;
  messages: Message[];
}

export interface AssistantSchedule {
  id: string;
  user_id: string;
  assistant_id: string;
  name: string;
  schedule_type: 'cron' | 'once' | 'interval';
  cron_expr?: string;
  interval_minutes?: number | null;
  run_at?: string | null;
  timezone: string;
  prompt_payload: string;
  enabled: boolean;
  last_triggered_at?: string | null;
  created_at: string;
  updated_at: string;
}

export interface MCPServer {
  id: string;
  user_id: string;
  name: string;
  transport: 'http';
  endpoint_or_cmd: string;
  args?: string[];
  has_auth: boolean;
  enabled: boolean;
  created_at: string;
  updated_at: string;
}

export interface ToolSpec {
  name: string;
  description: string;
  risk: 'safe' | 'review_required';
  source?: string;
}

export interface MediaAsset {
  id: string;
  mime_type: string;
  filename: string;
  size_bytes: number;
  upload_status: string;
}

export interface MediaDownloadURLs {
  asset_id: string;
  url: string;
  thumbnail_url?: string;
  expires_at: string;
}

export interface CoreMemoryEntry {
  id: string;
  section_id: string;
  entry_key: string;
  content: string;
  updated_at: string;
}

export interface CoreMemorySection {
  id: string;
  slug: string;
  title: string;
  description: string;
  entries?: CoreMemoryEntry[];
}

export interface CoreMemoryTree {
  assistant_id: string;
  latest_rev: number;
  sections: CoreMemorySection[];
}

export interface AssistantWebhook {
  id: string;
  user_id: string;
  assistant_id: string;
  name: string;
  description: string;
  token?: string;
  token_prefix: string;
  path?: string;
  enabled: boolean;
  disabled_by_admin: boolean;
  trigger_count: number;
  last_triggered_at?: string | null;
  last_status: string;
  last_error?: string;
  created_at: string;
  updated_at: string;
}

export interface WSEnvelope {
  id?: string;
  type: string;
  ts?: string;
  assistant_id?: string;
  data?: Record<string, unknown>;
}
