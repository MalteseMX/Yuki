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
  BrowserSandbox,
  BrowserStartResult,
  BrowserTakeover,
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
  McpServer,
  MediaDownloadURLs,
  Message,
  MessagePart,
  ModelConfig,
  PublicAuthConfig,
  ToolApproval,
  ToolConfig,
  ToolSpec,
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
        deviceId,
        deviceName: Device.modelName ?? 'Yuki App',
        platform: getPlatformName(),
      },
    });
  },

  getAuthConfig: () =>
    apiRequest<PublicAuthConfig>('/auth/config', { auth: false }),

  sendRegisterEmailCode: (input: { email: string; turnstileToken?: string }) =>
    apiRequest<{ cooldownSeconds: number; expiresInSeconds: number }>('/auth/register/email-code', {
      method: 'POST',
      auth: false,
      body: input,
    }),

  requestPasswordReset: (input: { email: string; turnstileToken?: string }) =>
    apiRequest<{ cooldownSeconds: number; expiresInSeconds: number }>('/auth/password/forgot', {
      method: 'POST',
      auth: false,
      body: input,
    }),

  resetPassword: (input: { email: string; code: string; newPassword: string }) =>
    apiRequest<void>('/auth/password/reset', {
      method: 'POST',
      auth: false,
      body: input,
    }),

  async register(input: {
    email: string;
    username: string;
    displayName?: string;
    password: string;
    turnstileToken?: string;
    emailVerificationCode?: string;
  }): Promise<AuthTokens> {
    const deviceId = await getOrCreateDeviceId();
    const tz = Intl.DateTimeFormat().resolvedOptions().timeZone || 'Asia/Shanghai';
    return apiRequest<AuthTokens>('/auth/register', {
      method: 'POST',
      auth: false,
      body: {
        ...input,
        deviceId,
        deviceName: Device.modelName ?? 'Yuki App',
        platform: getPlatformName(),
        timezone: tz,
      },
    });
  },

  logout: () => apiRequest<void>('/auth/logout', { method: 'POST' }),

  listOAuthProviders: () =>
    apiRequest<{ providers: string[] }>('/auth/oauth/providers', { auth: false }),

  changePassword: (currentPassword: string, newPassword: string) =>
    apiRequest<void>('/me/password', {
      method: 'POST',
      body: { currentPassword, newPassword },
    }),

  listSessions: () => apiRequest<{ items: UserSessionItem[] }>('/me/sessions'),

  revokeSession: (sessionId: string) =>
    apiRequest<void>(`/me/sessions/${encodeURIComponent(sessionId)}`, { method: 'DELETE' }),

  revokeOtherSessions: () =>
    apiRequest<void>('/me/sessions/revoke-others', { method: 'POST' }),

  deleteAccount: (payload: { password?: string; totpCode?: string; confirmation: 'DELETE' }) =>
    apiRequest<void>('/me', { method: 'DELETE', body: payload }),

  getLocalDbKey: () => apiRequest<{ localDbKey: string }>('/auth/local-key'),

  issueWsTicket: () =>
    apiRequest<{ ticket: string; expiresAt: string }>('/auth/ws-ticket', { method: 'POST' }),

  getMe: () => apiRequest<User>('/me'),

  getCreditAccount: () => apiRequest<CreditAccount>('/credits/account'),

  getCreditSummary: (month: string, tzOffsetMinutes: number) =>
    apiRequest<CreditMonthlySummary>('/credits/summary', {
      query: { month, tzOffset: tzOffsetMinutes },
    }),

  listCreditLedger: (params: {
    month?: string;
    tzOffset?: number;
    category?: CreditLedgerCategory;
    limit?: number;
    offset?: number;
  }) =>
    apiRequest<{ items: CreditLedgerEntry[] }>('/credits/ledger', {
      query: {
        ...(params.month ? { month: params.month } : {}),
        ...(typeof params.tzOffset === 'number' ? { tzOffset: params.tzOffset } : {}),
        ...(params.category ? { category: params.category } : {}),
        limit: params.limit ?? 30,
        offset: params.offset ?? 0,
      },
    }),

  updateMe: (payload: {
    displayName?: string;
    avatarAssetId?: string | null;
    settings?: UserSettings;
  }) => apiRequest<User>('/me', { method: 'PATCH', body: payload }),

  listInterests: () => apiRequest<{ items: InterestTopic[] }>('/interests'),

  async upsertPushToken(pushToken: string): Promise<void> {
    const deviceId = await getOrCreateDeviceId();
    await apiRequest<void>(`/devices/${encodeURIComponent(deviceId)}/push-token`, {
      method: 'PUT',
      body: { pushToken },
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
      query: includeArchived ? { includeArchived: true } : undefined,
    }),

  getAssistant: (id: string) => apiRequest<Assistant>(`/assistants/${id}`),

  createAssistant: (payload: {
    templateId?: string;
    name?: string;
    bio?: string;
    systemPrompt?: string;
    modelConfig?: Partial<ModelConfig>;
    toolConfig?: Partial<ToolConfig>;
    pinned?: boolean;
  }) => apiRequest<Assistant>('/assistants', { method: 'POST', body: payload }),

  updateAssistant: (
    id: string,
    payload: {
      name?: string;
      bio?: string;
      systemPrompt?: string;
      avatarAssetId?: string | null;
      modelConfig?: Partial<ModelConfig>;
      toolConfig?: Partial<ToolConfig>;
      pinned?: boolean;
      archived?: boolean;
    },
  ) => apiRequest<Assistant>(`/assistants/${id}`, { method: 'PATCH', body: payload }),

  deleteAssistant: (id: string) => apiRequest<void>(`/assistants/${id}`, { method: 'DELETE' }),

  getBrowser: (assistantId: string) =>
    apiRequest<BrowserSandbox>(`/assistants/${assistantId}/browser`),

  startBrowser: (assistantId: string) =>
    apiRequest<BrowserStartResult>(`/assistants/${assistantId}/browser/start`, {
      method: 'POST',
    }),

  pauseBrowser: (assistantId: string) =>
    apiRequest<BrowserSandbox>(`/assistants/${assistantId}/browser/pause`, {
      method: 'POST',
    }),

  getPendingBrowserTakeover: (assistantId: string) =>
    apiRequest<{ takeover: BrowserTakeover | null }>(
      `/assistants/${assistantId}/browser/takeover/pending`,
    ),

  claimBrowserTakeover: (assistantId: string, note?: string) =>
    apiRequest<BrowserTakeover>(`/assistants/${assistantId}/browser/takeover/claim`, {
      method: 'POST',
      body: note ? { note } : {},
    }),

  resolveBrowserTakeover: (
    assistantId: string,
    takeoverId: string,
    action: 'completed' | 'cancelled',
    note?: string,
    resume?: boolean,
  ) =>
    apiRequest<BrowserTakeover>(
      `/assistants/${assistantId}/browser/takeover/${encodeURIComponent(takeoverId)}/resolve`,
      {
        method: 'POST',
        body: { action, note, ...(resume !== undefined ? { resume } : {}) },
      },
    ),

  listMessages: (id: string, params?: { beforeSeq?: number; afterSeq?: number; limit?: number }) =>
    apiRequest<{ items: Message[] }>(`/assistants/${id}/messages`, { query: params }),

  sendMessage: (
    id: string,
    payload: {
      clientMsgId: string;
      contentText: string;
      parts?: MessagePart[];
      replyToSeq?: number;
    },
  ) => apiRequest<Message>(`/assistants/${id}/messages`, { method: 'POST', body: payload }),

  markRead: (id: string, lastReadSeq: number) =>
    apiRequest<{ lastReadSeq: number; unreadCount: number }>(`/assistants/${id}/read`, {
      method: 'POST',
      body: { lastReadSeq },
    }),

  cancelRun: (runId: string) => apiRequest<void>(`/runs/${runId}/cancel`, { method: 'POST' }),

  listPendingApprovals: (assistantId: string) =>
    apiRequest<{ items: ToolApproval[] }>(`/assistants/${assistantId}/approvals`, {
      query: { status: 'pending' },
    }),

  decideApproval: (
    approvalId: string,
    decision: 'approved' | 'rejected',
    note?: string,
  ) =>
    apiRequest<ToolApproval>(`/approvals/${encodeURIComponent(approvalId)}/decide`, {
      method: 'POST',
      body: { decision, note },
    }),

  // 定时任务
  listAllSchedules: () =>
    apiRequest<{ items: AssistantSchedule[] }>('/schedules'),

  listSchedules: (assistantId: string) =>
    apiRequest<{ items: AssistantSchedule[] }>(`/assistants/${assistantId}/schedules`),

  createSchedule: (
    assistantId: string,
    payload: {
      name: string;
      scheduleType: 'cron' | 'once' | 'interval';
      cronExpr?: string;
      intervalMinutes?: number;
      runAt?: string;
      timezone?: string;
      promptPayload: string;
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
      cronExpr?: string;
      intervalMinutes?: number;
      runAt?: string;
      timezone?: string;
      promptPayload?: string;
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

  listMcpServers: () => apiRequest<{ items: McpServer[] }>('/mcp-servers'),

  createMcpServer: (payload: {
    name: string;
    transport?: 'http';
    endpointOrCmd: string;
    headers?: Record<string, string>;
    enabled?: boolean;
  }) => apiRequest<McpServer>('/mcp-servers', { method: 'POST', body: payload }),

  updateMcpServer: (
    id: string,
    payload: {
      name?: string;
      endpointOrCmd?: string;
      headers?: Record<string, string>;
      enabled?: boolean;
    },
  ) => apiRequest<McpServer>(`/mcp-servers/${id}`, { method: 'PATCH', body: payload }),

  deleteMcpServer: (id: string) => apiRequest<void>(`/mcp-servers/${id}`, { method: 'DELETE' }),
};
