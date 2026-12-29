import type {
  Assistant,
  AssistantDelta,
  AssistantSchedule,
  AssistantTemplate,
  AssistantWebhook,
  AuthTokens,
  BootstrapPayload,
  BrowserSandbox,
  BrowserStartResult,
  CoreMemoryTree,
  CreditAccount,
  CreditLedgerCategory,
  CreditLedgerEntry,
  CreditMonthlySummary,
  InterestTopic,
  McpServer,
  MediaAsset,
  MediaDownloadURLs,
  Message,
  MessagePart,
  ModelConfig,
  OAuthIdentity,
  ToolApproval,
  ToolConfig,
  ToolSpec,
  TotpSetupResult,
  User,
  UserSessionItem,
  UserSettings,
} from '../types/api.ts';
import type { DeviceInfoProvider, YukiHttpClient } from './http-client.ts';
import { uploadBlobMedia, type UploadFileInput, type UploadMediaOptions } from './media-upload.ts';

export function createYukiApi(client: YukiHttpClient, device: DeviceInfoProvider) {
  return {
    async login(identifier: string, password: string): Promise<AuthTokens> {
      const deviceId = await client.getOrCreateDeviceId();
      return client.request<AuthTokens>('/auth/login', {
        method: 'POST',
        auth: false,
        body: {
          identifier,
          password,
          deviceId,
          deviceName: device.getDeviceName(),
          platform: device.getPlatform(),
        },
      });
    },

    async register(input: {
      email: string;
      username: string;
      displayName?: string;
      password: string;
    }): Promise<AuthTokens> {
      const deviceId = await client.getOrCreateDeviceId();
      const tz = Intl.DateTimeFormat().resolvedOptions().timeZone || 'Asia/Shanghai';
      return client.request<AuthTokens>('/auth/register', {
        method: 'POST',
        auth: false,
        body: {
          ...input,
          deviceId,
          deviceName: device.getDeviceName(),
          platform: device.getPlatform(),
          timezone: tz,
        },
      });
    },

    logout: () => client.request<void>('/auth/logout', { method: 'POST' }),

    async verifyMfa(mfaToken: string, code: string): Promise<AuthTokens> {
      const deviceId = await client.getOrCreateDeviceId();
      return client.request<AuthTokens>('/auth/mfa/verify', {
        method: 'POST',
        auth: false,
        body: {
          mfaToken,
          code,
          deviceId,
          deviceName: device.getDeviceName(),
          platform: device.getPlatform(),
        },
      });
    },

    forgotPassword: (email: string) =>
      client.request<void>('/auth/password/forgot', {
        method: 'POST',
        auth: false,
        body: { email },
      }),

    resetPassword: (email: string, code: string, newPassword: string) =>
      client.request<void>('/auth/password/reset', {
        method: 'POST',
        auth: false,
        body: { email, code, newPassword },
      }),

    resendVerificationEmail: () =>
      client.request<void>('/auth/email/resend', { method: 'POST' }),

    verifyEmail: (code: string) =>
      client.request<User>('/auth/email/verify', { method: 'POST', body: { code } }),

    listOAuthProviders: () =>
      client.request<{ providers: string[] }>('/auth/oauth/providers', { auth: false }),

    startOAuthLogin: (provider: string, redirectUri: string) =>
      client.request<{ authorizeUrl: string }>(
        `/auth/oauth/${encodeURIComponent(provider)}/start`,
        {
          auth: false,
          query: { redirectUri },
        },
      ),

    async exchangeOAuthCode(code: string): Promise<AuthTokens> {
      const deviceId = await client.getOrCreateDeviceId();
      return client.request<AuthTokens>('/auth/oauth/exchange', {
        method: 'POST',
        auth: false,
        body: {
          code,
          deviceId,
          deviceName: device.getDeviceName(),
          platform: device.getPlatform(),
        },
      });
    },

    changePassword: (currentPassword: string, newPassword: string) =>
      client.request<void>('/me/password', {
        method: 'POST',
        body: { currentPassword, newPassword },
      }),

    setupTotp: () => client.request<TotpSetupResult>('/me/totp/setup', { method: 'POST' }),

    enableTotp: (code: string) =>
      client.request<{ recoveryCodes: string[] }>('/me/totp/enable', {
        method: 'POST',
        body: { code },
      }),

    disableTotp: (password: string, code: string) =>
      client.request<void>('/me/totp/disable', {
        method: 'POST',
        body: { password, code },
      }),

    listSessions: () => client.request<{ items: UserSessionItem[] }>('/me/sessions'),

    revokeSession: (sessionId: string) =>
      client.request<void>(`/me/sessions/${encodeURIComponent(sessionId)}`, { method: 'DELETE' }),

    revokeOtherSessions: () =>
      client.request<void>('/me/sessions/revoke-others', { method: 'POST' }),

    listOAuthIdentities: () => client.request<{ items: OAuthIdentity[] }>('/me/identities'),

    startBindOAuth: (provider: string, redirectUri: string) =>
      client.request<{ authorizeUrl: string }>(
        `/me/identities/${encodeURIComponent(provider)}/start`,
        { query: { redirectUri } },
      ),

    unlinkOAuthIdentity: (provider: string) =>
      client.request<void>(`/me/identities/${encodeURIComponent(provider)}`, {
        method: 'DELETE',
      }),

    deleteAccount: (payload: { password?: string; totpCode?: string; confirmation: 'DELETE' }) =>
      client.request<void>('/me', { method: 'DELETE', body: payload }),

    getLocalDbKey: () => client.request<{ localDbKey: string }>('/auth/local-key'),

    issueWsTicket: () =>
      client.request<{ ticket: string; expiresAt: string }>('/auth/ws-ticket', { method: 'POST' }),

    getMe: () => client.request<User>('/me'),

    updateMe: (payload: {
      displayName?: string;
      avatarAssetId?: string | null;
      settings?: UserSettings;
    }) => client.request<User>('/me', { method: 'PATCH', body: payload }),

    getCreditAccount: () => client.request<CreditAccount>('/credits/account'),

    getCreditSummary: (month: string, tzOffsetMinutes: number) =>
      client.request<CreditMonthlySummary>('/credits/summary', {
        query: { month, tzOffset: tzOffsetMinutes },
      }),

    listCreditLedger: (params: {
      month?: string;
      tzOffset?: number;
      category?: CreditLedgerCategory;
      limit?: number;
      offset?: number;
    }) =>
      client.request<{ items: CreditLedgerEntry[] }>('/credits/ledger', {
        query: {
          ...(params.month ? { month: params.month } : {}),
          ...(typeof params.tzOffset === 'number' ? { tzOffset: params.tzOffset } : {}),
          ...(params.category ? { category: params.category } : {}),
          limit: params.limit ?? 30,
          offset: params.offset ?? 0,
        },
      }),

    listInterests: () => client.request<{ items: InterestTopic[] }>('/interests'),

    async upsertPushToken(pushToken: string): Promise<void> {
      const deviceId = await client.getOrCreateDeviceId();
      await client.request<void>(`/devices/${encodeURIComponent(deviceId)}/push-token`, {
        method: 'PUT',
        body: { pushToken },
      });
    },

    syncBootstrap: () => client.request<BootstrapPayload>('/sync/bootstrap'),

    syncDelta: (cursors: Record<string, number>) => {
      const cursorStr = Object.entries(cursors)
        .map(([aid, seq]) => `${aid}:${seq}`)
        .join(',');
      return client.request<{ deltas: AssistantDelta[] }>('/sync/delta', {
        query: { cursors: cursorStr, limit: 100 },
      });
    },

    listTemplates: () => client.request<{ items: AssistantTemplate[] }>('/assistant-templates'),

    listAssistants: (includeArchived = false) =>
      client.request<{ items: Assistant[] }>('/assistants', {
        query: includeArchived ? { includeArchived: true } : undefined,
      }),

    getAssistant: (id: string) => client.request<Assistant>(`/assistants/${id}`),

    createAssistant: (payload: {
      templateId?: string;
      name?: string;
      bio?: string;
      systemPrompt?: string;
      modelConfig?: Partial<ModelConfig>;
      toolConfig?: Partial<ToolConfig>;
      pinned?: boolean;
    }) => client.request<Assistant>('/assistants', { method: 'POST', body: payload }),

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
    ) => client.request<Assistant>(`/assistants/${id}`, { method: 'PATCH', body: payload }),

    deleteAssistant: (id: string) => client.request<void>(`/assistants/${id}`, { method: 'DELETE' }),

    getBrowser: (assistantId: string) =>
      client.request<BrowserSandbox>(`/assistants/${assistantId}/browser`),

    startBrowser: (assistantId: string) =>
      client.request<BrowserStartResult>(`/assistants/${assistantId}/browser/start`, {
        method: 'POST',
      }),

    pauseBrowser: (assistantId: string) =>
      client.request<BrowserSandbox>(`/assistants/${assistantId}/browser/pause`, {
        method: 'POST',
      }),

    listMessages: (id: string, params?: { beforeSeq?: number; afterSeq?: number; limit?: number }) =>
      client.request<{ items: Message[] }>(`/assistants/${id}/messages`, { query: params }),

    sendMessage: (
      id: string,
      payload: {
        clientMsgId: string;
        contentText: string;
        parts?: MessagePart[];
        replyToSeq?: number;
      },
    ) => client.request<Message>(`/assistants/${id}/messages`, { method: 'POST', body: payload }),

    markRead: (id: string, lastReadSeq: number) =>
      client.request<{ lastReadSeq: number; unreadCount: number }>(`/assistants/${id}/read`, {
        method: 'POST',
        body: { lastReadSeq },
      }),

    cancelRun: (runId: string) => client.request<void>(`/runs/${runId}/cancel`, { method: 'POST' }),

    listPendingApprovals: (assistantId: string) =>
      client.request<{ items: ToolApproval[] }>(`/assistants/${assistantId}/approvals`),

    decideApproval: (
      approvalId: string,
      decision: 'approved' | 'rejected',
      note?: string,
    ) =>
      client.request<ToolApproval>(`/approvals/${encodeURIComponent(approvalId)}/decision`, {
        method: 'POST',
        body: { decision, note },
      }),

    listAllSchedules: () => client.request<{ items: AssistantSchedule[] }>('/schedules'),

    listSchedules: (assistantId: string) =>
      client.request<{ items: AssistantSchedule[] }>(`/assistants/${assistantId}/schedules`),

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
      client.request<AssistantSchedule>(`/assistants/${assistantId}/schedules`, {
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
    ) =>
      client.request<AssistantSchedule>(`/schedules/${scheduleId}`, {
        method: 'PATCH',
        body: payload,
      }),

    deleteSchedule: (scheduleId: string) =>
      client.request<void>(`/schedules/${scheduleId}`, { method: 'DELETE' }),

    listWebhooks: (assistantId: string) =>
      client.request<{ items: AssistantWebhook[] }>(`/assistants/${assistantId}/webhooks`),

    createWebhook: (
      assistantId: string,
      payload: { name: string; description?: string; enabled?: boolean },
    ) =>
      client.request<AssistantWebhook>(`/assistants/${assistantId}/webhooks`, {
        method: 'POST',
        body: payload,
      }),

    updateWebhook: (
      webhookId: string,
      payload: { name?: string; description?: string; enabled?: boolean },
    ) =>
      client.request<AssistantWebhook>(`/webhooks/${webhookId}`, {
        method: 'PATCH',
        body: payload,
      }),

    rotateWebhook: (webhookId: string) =>
      client.request<AssistantWebhook>(`/webhooks/${webhookId}/rotate`, { method: 'POST' }),

    deleteWebhook: (webhookId: string) =>
      client.request<void>(`/webhooks/${webhookId}`, { method: 'DELETE' }),

    getCoreMemory: (assistantId: string) =>
      client.request<CoreMemoryTree>(`/assistants/${assistantId}/core-memory`),

    deleteCoreMemoryEntry: (assistantId: string, entryId: string) =>
      client.request<void>(`/assistants/${assistantId}/core-memory/entries/${entryId}`, {
        method: 'DELETE',
      }),

    uploadMedia: (file: UploadFileInput, options?: UploadMediaOptions): Promise<MediaAsset> =>
      uploadBlobMedia(client, file, options),

    getMediaUrl: (assetId: string) => client.request<MediaDownloadURLs>(`/media/${assetId}/url`),

    listTools: () => client.request<{ items: ToolSpec[] }>('/tools'),

    listMcpServers: () => client.request<{ items: McpServer[] }>('/mcp-servers'),

    createMcpServer: (payload: {
      name: string;
      transport?: 'http';
      endpointOrCmd: string;
      headers?: Record<string, string>;
      enabled?: boolean;
    }) => client.request<McpServer>('/mcp-servers', { method: 'POST', body: payload }),

    updateMcpServer: (
      id: string,
      payload: {
        name?: string;
        endpointOrCmd?: string;
        headers?: Record<string, string>;
        enabled?: boolean;
      },
    ) => client.request<McpServer>(`/mcp-servers/${id}`, { method: 'PATCH', body: payload }),

    deleteMcpServer: (id: string) =>
      client.request<void>(`/mcp-servers/${id}`, { method: 'DELETE' }),
  };
}

export type YukiApi = ReturnType<typeof createYukiApi>;
