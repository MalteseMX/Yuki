import * as Device from 'expo-device';
import { Platform } from 'react-native';
import {
  apiRequest,
  getOrCreateDeviceId,
} from '@/lib/api/client';
import { uploadMedia } from '@/lib/api/media-upload';
import type {
  Assistant,
  AssistantDelta,
  DesktopSandbox,
  DesktopStartResult,
  AssistantSchedule,
  AssistantTemplate,
  AssistantWebhook,
  AuthTokens,
  BootstrapPayload,
  CreditAccount,
  CreditLedgerCategory,
  CreditLedgerEntry,
  CreditMonthlySummary,
  InterestTopic,
  MCPServer,
  MediaDownloadURLs,
  Message,
  MessagePart,
  ModelConfig,
  OAuthIdentity,
  ToolConfig,
  ToolSpec,
  TOTPSetupResult,
  User,
  UserSessionItem,
  UserSettings,
  CoreMemoryTree,
} from '@/lib/types/api';

function getPlatformName(): string {
  if (Platform.OS === 'ios') return 'ios';
  if (Platform.OS === 'android') return 'android';
  return 'web';
}

export const yukiApi = {
  async login(identifier: string, password: string): Promise<AuthTokens> {
    const deviceId = await getOrCreateDeviceId();
    return apiRequest<AuthTokens>('/auth/login', {
      method: 'POST',
      auth: false,
      body: {
        identifier,
        password,
        device_id: deviceId,
        device_name: Device.modelName ?? 'Yuki App',
        platform: getPlatformName(),
      },
    });
  },

  async register(input: {
    email: string;
    username: string;
    display_name?: string;
    password: string;
  }): Promise<AuthTokens> {
    const deviceId = await getOrCreateDeviceId();
    const tz = Intl.DateTimeFormat().resolvedOptions().timeZone || 'Asia/Shanghai';
    return apiRequest<AuthTokens>('/auth/register', {
      method: 'POST',
      auth: false,
      body: {
        ...input,
        device_id: deviceId,
        device_name: Device.modelName ?? 'Yuki App',
        platform: getPlatformName(),
        timezone: tz,
      },
    });
  },

  logout: () => apiRequest<void>('/auth/logout', { method: 'POST' }),

  async verifyMfa(mfaToken: string, code: string): Promise<AuthTokens> {
    const deviceId = await getOrCreateDeviceId();
    return apiRequest<AuthTokens>('/auth/mfa/verify', {
      method: 'POST',
      auth: false,
      body: {
        mfa_token: mfaToken,
        code,
        device_id: deviceId,
        device_name: Device.modelName ?? 'Yuki App',
        platform: getPlatformName(),
      },
    });
  },

  forgotPassword: (email: string) =>
    apiRequest<void>('/auth/password/forgot', { method: 'POST', auth: false, body: { email } }),

  resetPassword: (email: string, code: string, newPassword: string) =>
    apiRequest<void>('/auth/password/reset', {
      method: 'POST',
      auth: false,
      body: { email, code, new_password: newPassword },
    }),

  resendVerificationEmail: () =>
    apiRequest<void>('/auth/email/resend', { method: 'POST' }),

  verifyEmail: (code: string) =>
    apiRequest<User>('/auth/email/verify', { method: 'POST', body: { code } }),

  listOAuthProviders: () =>
    apiRequest<{ providers: string[] }>('/auth/oauth/providers', { auth: false }),

  startOAuthLogin: (provider: string, redirectUri: string) =>
    apiRequest<{ authorize_url: string }>(`/auth/oauth/${encodeURIComponent(provider)}/start`, {
      auth: false,
      query: { redirect_uri: redirectUri },
    }),

  async exchangeOAuthCode(code: string): Promise<AuthTokens> {
    const deviceId = await getOrCreateDeviceId();
    return apiRequest<AuthTokens>('/auth/oauth/exchange', {
      method: 'POST',
      auth: false,
      body: {
        code,
        device_id: deviceId,
        device_name: Device.modelName ?? 'Yuki App',
        platform: getPlatformName(),
      },
    });
  },

  changePassword: (currentPassword: string, newPassword: string) =>
    apiRequest<void>('/me/password', {
      method: 'POST',
      body: { current_password: currentPassword, new_password: newPassword },
    }),

  setupTotp: () => apiRequest<TOTPSetupResult>('/me/totp/setup', { method: 'POST' }),

  enableTotp: (code: string) =>
    apiRequest<{ recovery_codes: string[] }>('/me/totp/enable', {
      method: 'POST',
      body: { code },
    }),

  disableTotp: (password: string, code: string) =>
    apiRequest<void>('/me/totp/disable', {
      method: 'POST',
      body: { password, code },
    }),

  listSessions: () => apiRequest<{ items: UserSessionItem[] }>('/me/sessions'),

  revokeSession: (sessionId: string) =>
    apiRequest<void>(`/me/sessions/${encodeURIComponent(sessionId)}`, { method: 'DELETE' }),

  revokeOtherSessions: () =>
    apiRequest<void>('/me/sessions/revoke-others', { method: 'POST' }),

  listOAuthIdentities: () => apiRequest<{ items: OAuthIdentity[] }>('/me/identities'),

  startBindOAuth: (provider: string, redirectUri: string) =>
    apiRequest<{ authorize_url: string }>(`/me/identities/${encodeURIComponent(provider)}/start`, {
      query: { redirect_uri: redirectUri },
    }),

  unlinkOAuthIdentity: (provider: string) =>
    apiRequest<void>(`/me/identities/${encodeURIComponent(provider)}`, { method: 'DELETE' }),

  deleteAccount: (payload: { password?: string; totp_code?: string; confirmation: 'DELETE' }) =>
    apiRequest<void>('/me', { method: 'DELETE', body: payload }),

  getLocalDbKey: () => apiRequest<{ local_db_key: string }>('/auth/local-key'),

  issueWsTicket: () =>
    apiRequest<{ ticket: string; expires_at: string }>('/auth/ws-ticket', { method: 'POST' }),

  getMe: () => apiRequest<User>('/me'),

  getCreditAccount: () => apiRequest<CreditAccount>('/credits/account'),

  getCreditSummary: (month: string, tzOffsetMinutes: number) =>
    apiRequest<CreditMonthlySummary>('/credits/summary', {
      query: { month, tz_offset: tzOffsetMinutes },
    }),

  listCreditLedger: (params: {
    month?: string;
    tz_offset?: number;
    category?: CreditLedgerCategory;
    limit?: number;
    offset?: number;
  }) =>
    apiRequest<{ items: CreditLedgerEntry[] }>('/credits/ledger', {
      query: {
        ...(params.month ? { month: params.month } : {}),
        ...(typeof params.tz_offset === 'number' ? { tz_offset: params.tz_offset } : {}),
        ...(params.category ? { category: params.category } : {}),
        limit: params.limit ?? 30,
        offset: params.offset ?? 0,
      },
    }),

  updateMe: (payload: {
    display_name?: string;
    avatar_asset_id?: string | null;
    settings?: UserSettings;
  }) => apiRequest<User>('/me', { method: 'PATCH', body: payload }),

  listInterests: () => apiRequest<{ items: InterestTopic[] }>('/interests'),

  async upsertPushToken(pushToken: string): Promise<void> {
    const deviceId = await getOrCreateDeviceId();
    await apiRequest<void>(`/devices/${encodeURIComponent(deviceId)}/push-token`, {
      method: 'PUT',
      body: { push_token: pushToken },
    });
  },

  syncBootstrap: () => apiRequest<BootstrapPayload>('/sync/bootstrap'),

  syncDelta: (cursors: Record<string, number>) => {
    const cursorStr = Object.entries(cursors)
      .map(([aid, seq]) => `${aid}:${seq}`)
      .join(',');
    return apiRequest<{ deltas: AssistantDelta[] }>('/sync/delta', {
      query: { cursors: cursorStr, limit: 100 },
    });
  },

  listTemplates: () => apiRequest<{ items: AssistantTemplate[] }>('/assistant-templates'),

  listAssistants: (includeArchived = false) =>
    apiRequest<{ items: Assistant[] }>('/assistants', {
      query: includeArchived ? { include_archived: true } : undefined,
    }),

  getAssistant: (id: string) => apiRequest<Assistant>(`/assistants/${id}`),

  createAssistant: (payload: {
    template_id?: string;
    name?: string;
    bio?: string;
    system_prompt?: string;
    model_config?: Partial<ModelConfig>;
    tool_config?: Partial<ToolConfig>;
    pinned?: boolean;
  }) => apiRequest<Assistant>('/assistants', { method: 'POST', body: payload }),

  updateAssistant: (
    id: string,
    payload: {
      name?: string;
      bio?: string;
      system_prompt?: string;
      avatar_asset_id?: string | null;
      model_config?: Partial<ModelConfig>;
      tool_config?: Partial<ToolConfig>;
      pinned?: boolean;
      archived?: boolean;
    },
  ) => apiRequest<Assistant>(`/assistants/${id}`, { method: 'PATCH', body: payload }),

  deleteAssistant: (id: string) => apiRequest<void>(`/assistants/${id}`, { method: 'DELETE' }),

  getDesktop: (assistantId: string) =>
    apiRequest<DesktopSandbox>(`/assistants/${assistantId}/desktop`),

  startDesktop: (assistantId: string) =>
    apiRequest<DesktopStartResult>(`/assistants/${assistantId}/desktop/start`, {
      method: 'POST',
    }),

  pauseDesktop: (assistantId: string) =>
    apiRequest<DesktopSandbox>(`/assistants/${assistantId}/desktop/pause`, {
      method: 'POST',
    }),

  listMessages: (id: string, params?: { before_seq?: number; after_seq?: number; limit?: number }) =>
    apiRequest<{ items: Message[] }>(`/assistants/${id}/messages`, { query: params }),

  sendMessage: (
    id: string,
    payload: {
      client_msg_id: string;
      content_text: string;
      parts?: MessagePart[];
      reply_to_seq?: number;
    },
  ) => apiRequest<Message>(`/assistants/${id}/messages`, { method: 'POST', body: payload }),

  markRead: (id: string, lastReadSeq: number) =>
    apiRequest<{ last_read_seq: number; unread_count: number }>(`/assistants/${id}/read`, {
      method: 'POST',
      body: { last_read_seq: lastReadSeq },
    }),

  cancelRun: (runId: string) => apiRequest<void>(`/runs/${runId}/cancel`, { method: 'POST' }),

  // 定时任务
  listAllSchedules: () =>
    apiRequest<{ items: AssistantSchedule[] }>('/schedules'),

  listSchedules: (assistantId: string) =>
    apiRequest<{ items: AssistantSchedule[] }>(`/assistants/${assistantId}/schedules`),

  createSchedule: (
    assistantId: string,
    payload: {
      name: string;
      schedule_type: 'cron' | 'once' | 'interval';
      cron_expr?: string;
      interval_minutes?: number;
      run_at?: string;
      timezone?: string;
      prompt_payload: string;
      enabled?: boolean;
    },
  ) =>
    apiRequest<AssistantSchedule>(`/assistants/${assistantId}/schedules`, {
      method: 'POST',
      body: payload,
    }),

  updateSchedule: (
    scheduleId: string,
    payload: {
      name?: string;
      cron_expr?: string;
      interval_minutes?: number;
      run_at?: string;
      timezone?: string;
      prompt_payload?: string;
      enabled?: boolean;
    },
  ) => apiRequest<AssistantSchedule>(`/schedules/${scheduleId}`, { method: 'PATCH', body: payload }),

  deleteSchedule: (scheduleId: string) =>
    apiRequest<void>(`/schedules/${scheduleId}`, { method: 'DELETE' }),

  // 入站 Webhook（每个助手支持多个）
  listWebhooks: (assistantId: string) =>
    apiRequest<{ items: AssistantWebhook[] }>(`/assistants/${assistantId}/webhooks`),

  createWebhook: (
    assistantId: string,
    payload: {
      name: string;
      description?: string;
      enabled?: boolean;
    },
  ) =>
    apiRequest<AssistantWebhook>(`/assistants/${assistantId}/webhooks`, {
      method: 'POST',
      body: payload,
    }),

  updateWebhook: (
    webhookId: string,
    payload: {
      name?: string;
      description?: string;
      enabled?: boolean;
    },
  ) => apiRequest<AssistantWebhook>(`/webhooks/${webhookId}`, { method: 'PATCH', body: payload }),

  rotateWebhook: (webhookId: string) =>
    apiRequest<AssistantWebhook>(`/webhooks/${webhookId}/rotate`, { method: 'POST' }),

  deleteWebhook: (webhookId: string) =>
    apiRequest<void>(`/webhooks/${webhookId}`, { method: 'DELETE' }),

  // 助手记忆（仅保留轻列表查看与删除）
  getCoreMemory: (assistantId: string) =>
    apiRequest<CoreMemoryTree>(`/assistants/${assistantId}/core-memory`),

  deleteCoreMemoryEntry: (assistantId: string, entryId: string) =>
    apiRequest<void>(`/assistants/${assistantId}/core-memory/entries/${entryId}`, {
      method: 'DELETE',
    }),

  // 媒体上传与展示地址
  uploadMedia,

  getMediaUrl: (assetId: string) => apiRequest<MediaDownloadURLs>(`/media/${assetId}/url`),

  // 自定义 MCP 与扩展能力
  listTools: () => apiRequest<{ items: ToolSpec[] }>('/tools'),

  listMCPServers: () => apiRequest<{ items: MCPServer[] }>('/mcp-servers'),

  createMCPServer: (payload: {
    name: string;
    transport?: 'http';
    endpoint_or_cmd: string;
    headers?: Record<string, string>;
    enabled?: boolean;
  }) => apiRequest<MCPServer>('/mcp-servers', { method: 'POST', body: payload }),

  updateMCPServer: (
    id: string,
    payload: {
      name?: string;
      endpoint_or_cmd?: string;
      headers?: Record<string, string>;
      enabled?: boolean;
    },
  ) => apiRequest<MCPServer>(`/mcp-servers/${id}`, { method: 'PATCH', body: payload }),

  deleteMCPServer: (id: string) => apiRequest<void>(`/mcp-servers/${id}`, { method: 'DELETE' }),
};
