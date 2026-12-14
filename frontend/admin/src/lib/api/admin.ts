import { apiRequest } from '@/lib/api/client'
import type {
  AdjustCreditPayload,
  AdminApprovalSummary,
  AdminCreditAccountSummary,
  AdminRunSummary,
  AdminRunTrace,
  AdminToolCallSummary,
  AdminUserSummary,
  AdminWebhookSummary,
  AssistantTemplateView,
  AuditEventView,
  AuditLogSearchParams,
  CreatePricePayload,
  CreateProviderPayload,
  CreditLedgerView,
  ModelPriceView,
  PlatformOverviewMetrics,
  ProviderView,
  RiskPolicySpec,
  RiskPolicyView,
  UpdateCreditStatusPayload,
  UpdateProviderPayload,
  UpdateUserPayload,
  UpsertTemplatePayload,
} from '@/lib/types/admin'

export const adminApi = {
  login(identifier: string, password: string): Promise<{ accessToken: string }> {
    return apiRequest<{ accessToken: string }>('/admin/auth/login', {
      method: 'POST',
      auth: false,
      body: { identifier, password },
    })
  },

  getOverview(params?: { from?: string; to?: string }): Promise<PlatformOverviewMetrics> {
    return apiRequest<PlatformOverviewMetrics>('/admin/overview', {
      query: {
        from: params?.from,
        to: params?.to,
      },
    })
  },

  listUsers(params?: {
    q?: string
    status?: string
    limit?: number
    offset?: number
  }): Promise<{ items: AdminUserSummary[] }> {
    return apiRequest<{ items: AdminUserSummary[] }>('/admin/users', {
      query: {
        q: params?.q,
        status: params?.status,
        limit: params?.limit ?? 50,
        offset: params?.offset ?? 0,
      },
    })
  },

  updateUser(userId: string, payload: UpdateUserPayload): Promise<AdminUserSummary> {
    return apiRequest<AdminUserSummary>(`/admin/users/${encodeURIComponent(userId)}`, {
      method: 'PATCH',
      body: payload,
    })
  },

  listCreditAccounts(params?: {
    q?: string
    status?: string
    limit?: number
    offset?: number
  }): Promise<{ items: AdminCreditAccountSummary[] }> {
    return apiRequest<{ items: AdminCreditAccountSummary[] }>('/admin/credits/accounts', {
      query: {
        q: params?.q,
        status: params?.status,
        limit: params?.limit ?? 50,
        offset: params?.offset ?? 0,
      },
    })
  },

  listUserCreditLedger(
    userId: string,
    params?: { beforeId?: number; limit?: number },
  ): Promise<{ items: CreditLedgerView[] }> {
    return apiRequest<{ items: CreditLedgerView[] }>(
      `/admin/credits/accounts/${encodeURIComponent(userId)}/ledger`,
      {
        query: {
          beforeId: params?.beforeId,
          limit: params?.limit ?? 50,
        },
      },
    )
  },

  updateCreditAccountStatus(
    userId: string,
    payload: UpdateCreditStatusPayload,
  ): Promise<AdminCreditAccountSummary> {
    return apiRequest<AdminCreditAccountSummary>(
      `/admin/credits/accounts/${encodeURIComponent(userId)}/status`,
      {
        method: 'PATCH',
        body: payload,
      },
    )
  },

  adjustUserCredits(userId: string, payload: AdjustCreditPayload): Promise<unknown> {
    return apiRequest(`/admin/credits/${encodeURIComponent(userId)}/adjust`, {
      method: 'POST',
      body: payload,
    })
  },

  listTemplates(): Promise<{ items: AssistantTemplateView[] }> {
    return apiRequest<{ items: AssistantTemplateView[] }>('/admin/assistant-templates')
  },

  createTemplate(payload: UpsertTemplatePayload): Promise<AssistantTemplateView> {
    return apiRequest<AssistantTemplateView>('/admin/assistant-templates', {
      method: 'POST',
      body: payload,
    })
  },

  updateTemplate(
    templateId: string,
    payload: UpsertTemplatePayload,
  ): Promise<AssistantTemplateView> {
    return apiRequest<AssistantTemplateView>(
      `/admin/assistant-templates/${encodeURIComponent(templateId)}`,
      {
        method: 'PATCH',
        body: payload,
      },
    )
  },

  deleteTemplate(templateId: string): Promise<void> {
    return apiRequest<void>(`/admin/assistant-templates/${encodeURIComponent(templateId)}`, {
      method: 'DELETE',
    })
  },

  listRuns(params?: {
    status?: string
    minSteps?: number
    limit?: number
    offset?: number
  }): Promise<{ items: AdminRunSummary[] }> {
    return apiRequest<{ items: AdminRunSummary[] }>('/admin/runs', {
      query: {
        status: params?.status,
        minSteps: params?.minSteps,
        limit: params?.limit ?? 50,
        offset: params?.offset ?? 0,
      },
    })
  },

  getRunTrace(runId: string): Promise<AdminRunTrace> {
    return apiRequest<AdminRunTrace>(`/admin/runs/${encodeURIComponent(runId)}/trace`)
  },

  listToolCalls(params?: {
    status?: string
    reviewDecision?: string
    toolName?: string
    limit?: number
    offset?: number
  }): Promise<{ items: AdminToolCallSummary[] }> {
    return apiRequest<{ items: AdminToolCallSummary[] }>('/admin/tool-calls', {
      query: {
        status: params?.status,
        reviewDecision: params?.reviewDecision,
        toolName: params?.toolName,
        limit: params?.limit ?? 50,
        offset: params?.offset ?? 0,
      },
    })
  },

  listApprovals(params?: {
    status?: string
    limit?: number
    offset?: number
  }): Promise<{ items: AdminApprovalSummary[] }> {
    return apiRequest<{ items: AdminApprovalSummary[] }>('/admin/approvals', {
      query: {
        status: params?.status,
        limit: params?.limit ?? 50,
        offset: params?.offset ?? 0,
      },
    })
  },

  listWebhooks(params?: {
    q?: string
    limit?: number
    offset?: number
  }): Promise<{ items: AdminWebhookSummary[] }> {
    return apiRequest<{ items: AdminWebhookSummary[] }>('/admin/webhooks', {
      query: {
        q: params?.q,
        limit: params?.limit ?? 50,
        offset: params?.offset ?? 0,
      },
    })
  },

  updateWebhookAdminDisabled(
    webhookId: string,
    disabledByAdmin: boolean,
  ): Promise<AdminWebhookSummary> {
    return apiRequest<AdminWebhookSummary>(`/admin/webhooks/${encodeURIComponent(webhookId)}`, {
      method: 'PATCH',
      body: { disabledByAdmin },
    })
  },

  listProviders(): Promise<{ items: ProviderView[] }> {
    return apiRequest<{ items: ProviderView[] }>('/admin/providers')
  },

  createProvider(payload: CreateProviderPayload): Promise<ProviderView> {
    return apiRequest<ProviderView>('/admin/providers', {
      method: 'POST',
      body: payload,
    })
  },

  updateProvider(providerId: string, payload: UpdateProviderPayload): Promise<ProviderView> {
    return apiRequest<ProviderView>(`/admin/providers/${encodeURIComponent(providerId)}`, {
      method: 'PATCH',
      body: payload,
    })
  },

  toggleProviderEnabled(providerId: string, enabled: boolean): Promise<ProviderView> {
    return apiRequest<ProviderView>(`/admin/providers/${encodeURIComponent(providerId)}/enabled`, {
      method: 'PATCH',
      body: { enabled },
    })
  },

  deleteProvider(providerId: string): Promise<void> {
    return apiRequest<void>(`/admin/providers/${encodeURIComponent(providerId)}`, {
      method: 'DELETE',
    })
  },

  listPrices(params?: { modelName?: string; limit?: number }): Promise<{ items: ModelPriceView[] }> {
    return apiRequest<{ items: ModelPriceView[] }>('/admin/prices', {
      query: {
        modelName: params?.modelName,
        limit: params?.limit ?? 100,
      },
    })
  },

  createPrice(payload: CreatePricePayload): Promise<ModelPriceView> {
    return apiRequest<ModelPriceView>('/admin/prices', {
      method: 'POST',
      body: payload,
    })
  },

  getActiveRiskPolicy(): Promise<RiskPolicyView> {
    return apiRequest<RiskPolicyView>('/admin/risk/policy')
  },

  listRiskPolicyHistory(limit = 20): Promise<{ items: RiskPolicyView[] }> {
    return apiRequest<{ items: RiskPolicyView[] }>('/admin/risk/policy/history', {
      query: { limit },
    })
  },

  publishRiskPolicy(spec: RiskPolicySpec, note: string): Promise<RiskPolicyView> {
    return apiRequest<RiskPolicyView>('/admin/risk/policy', {
      method: 'PUT',
      body: { spec, note },
    })
  },

  searchAuditLogs(params: AuditLogSearchParams): Promise<{ items: AuditEventView[] }> {
    return apiRequest<{ items: AuditEventView[] }>('/admin/audit/logs', {
      query: {
        category: params.category,
        action: params.action,
        severity: params.severity,
        outcome: params.outcome,
        q: params.q,
        from: params.from,
        to: params.to,
        limit: params.limit ?? 50,
        offset: params.offset ?? 0,
      },
    })
  },
}
