import { apiRequest } from '@/lib/api/client'
import type {
  AdjustCreditPayload,
  AdminAccountView,
  AdminApprovalSummary,
  AdminCreditAccountSummary,
  AdminLoginResult,
  AdminRole,
  AdminRunSummary,
  AdminRunTrace,
  AdminSessionView,
  AdminToolCallSummary,
  AdminUserSummary,
  AdminWebhookSummary,
  AssistantTemplateView,
  AuditEventView,
  AuditLogSearchParams,
  AuthSecuritySettingsView,
  UpdateAuthSecurityPayload,
  SmtpSettingsView,
  UpdateSmtpSettingsPayload,
  SmtpTestResult,
  CreatePricePayload,
  CreateProviderPayload,
  CreditLedgerView,
  ModelPriceView,
  PlatformOverviewMetrics,
  ProviderCategory,
  ProviderModelType,
  ProviderModelView,
  ProviderTestResult,
  ProviderView,
  SandboxTemplateBuildRefView,
  SandboxTemplateBuildStatusView,
  SandboxTemplateStatusView,
  BuildSandboxTemplatePayload,
  RiskPolicySpec,
  RiskPolicyView,
  SystemSettingsMap,
  TotpSetupView,
  UpdateCreditStatusPayload,
  UpdateProviderPayload,
  UpdateUserPayload,
  UpstreamModelView,
  UpsertModelPayload,
  UpsertTemplatePayload,
} from '@/lib/types/admin'

export const adminApi = {
  login(identifier: string, password: string): Promise<AdminLoginResult> {
    return apiRequest<AdminLoginResult>('/admin/auth/login', {
      method: 'POST',
      auth: false,
      body: { identifier, password },
    })
  },

  verifyMfa(mfaToken: string, code: string): Promise<AdminLoginResult> {
    return apiRequest<AdminLoginResult>('/admin/auth/mfa', {
      method: 'POST',
      auth: false,
      body: { mfaToken, code },
    })
  },

  getMyProfile(): Promise<{ admin: AdminAccountView }> {
    return apiRequest<{ admin: AdminAccountView }>('/admin/me')
  },

  changeMyPassword(currentPassword: string, newPassword: string): Promise<void> {
    return apiRequest<void>('/admin/me/password', {
      method: 'POST',
      body: { currentPassword, newPassword },
    })
  },

  setupMyTotp(): Promise<TotpSetupView> {
    return apiRequest<TotpSetupView>('/admin/me/totp/setup', {
      method: 'POST',
    })
  },

  enableMyTotp(code: string): Promise<{ recoveryCodes: string[] }> {
    return apiRequest<{ recoveryCodes: string[] }>('/admin/me/totp/enable', {
      method: 'POST',
      body: { code },
    })
  },

  disableMyTotp(password: string, code: string): Promise<void> {
    return apiRequest<void>('/admin/me/totp/disable', {
      method: 'POST',
      body: { password, code },
    })
  },

  listMySessions(): Promise<{ items: AdminSessionView[] }> {
    return apiRequest<{ items: AdminSessionView[] }>('/admin/me/sessions')
  },

  revokeMySession(sessionId: string): Promise<void> {
    return apiRequest<void>(`/admin/me/sessions/${encodeURIComponent(sessionId)}`, {
      method: 'DELETE',
    })
  },

  listAdmins(params?: {
    q?: string
    limit?: number
    offset?: number
  }): Promise<{ items: AdminAccountView[] }> {
    return apiRequest<{ items: AdminAccountView[] }>('/admin/admins', {
      query: {
        q: params?.q,
        limit: params?.limit ?? 50,
        offset: params?.offset ?? 0,
      },
    })
  },

  createAdmin(payload: {
    email: string
    password: string
    displayName?: string
    role: AdminRole
  }): Promise<AdminAccountView> {
    return apiRequest<AdminAccountView>('/admin/admins', {
      method: 'POST',
      body: payload,
    })
  },

  updateAdmin(
    adminId: string,
    payload: { displayName?: string; role?: AdminRole; status?: 'active' | 'suspended' },
  ): Promise<AdminAccountView> {
    return apiRequest<AdminAccountView>(`/admin/admins/${encodeURIComponent(adminId)}`, {
      method: 'PATCH',
      body: payload,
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

  listProviders(category?: ProviderCategory): Promise<{ items: ProviderView[] }> {
    return apiRequest<{ items: ProviderView[] }>('/admin/providers', {
      query: { category },
    })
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

  testProvider(providerId: string): Promise<ProviderTestResult> {
    return apiRequest<ProviderTestResult>(`/admin/providers/${encodeURIComponent(providerId)}/test`, {
      method: 'POST',
    })
  },

  listProviderUpstreamModels(providerId: string): Promise<{ items: UpstreamModelView[] }> {
    return apiRequest<{ items: UpstreamModelView[] }>(
      `/admin/providers/${encodeURIComponent(providerId)}/upstream-models`,
    )
  },

  checkSandboxTemplate(providerId: string): Promise<SandboxTemplateStatusView> {
    return apiRequest<SandboxTemplateStatusView>(
      `/admin/providers/${encodeURIComponent(providerId)}/sandbox-template`,
    )
  },

  buildSandboxTemplate(
    providerId: string,
    payload?: BuildSandboxTemplatePayload,
  ): Promise<SandboxTemplateBuildRefView> {
    return apiRequest<SandboxTemplateBuildRefView>(
      `/admin/providers/${encodeURIComponent(providerId)}/sandbox-template/build`,
      {
        method: 'POST',
        body: payload ?? {},
      },
    )
  },

  getSandboxTemplateBuildStatus(
    providerId: string,
    buildId: string,
    templateId?: string,
  ): Promise<SandboxTemplateBuildStatusView> {
    return apiRequest<SandboxTemplateBuildStatusView>(
      `/admin/providers/${encodeURIComponent(providerId)}/sandbox-template/builds/${encodeURIComponent(buildId)}`,
      {
        query: { templateId },
      },
    )
  },

  deleteProvider(providerId: string): Promise<void> {
    return apiRequest<void>(`/admin/providers/${encodeURIComponent(providerId)}`, {
      method: 'DELETE',
    })
  },

  listModels(params?: {
    providerId?: string
    modelType?: ProviderModelType
  }): Promise<{ items: ProviderModelView[] }> {
    return apiRequest<{ items: ProviderModelView[] }>('/admin/models', {
      query: {
        providerId: params?.providerId,
        modelType: params?.modelType,
      },
    })
  },

  createModel(payload: UpsertModelPayload): Promise<ProviderModelView> {
    return apiRequest<ProviderModelView>('/admin/models', {
      method: 'POST',
      body: payload,
    })
  },

  updateModel(id: string, payload: UpsertModelPayload): Promise<ProviderModelView> {
    return apiRequest<ProviderModelView>(`/admin/models/${encodeURIComponent(id)}`, {
      method: 'PATCH',
      body: payload,
    })
  },

  deleteModel(id: string): Promise<void> {
    return apiRequest<void>(`/admin/models/${encodeURIComponent(id)}`, {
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

  getSettings(): Promise<{ settings: SystemSettingsMap }> {
    return apiRequest<{ settings: SystemSettingsMap }>('/admin/settings')
  },

  updateSettings(payload: Partial<SystemSettingsMap>): Promise<{ settings: SystemSettingsMap }> {
    return apiRequest<{ settings: SystemSettingsMap }>('/admin/settings', {
      method: 'PATCH',
      body: payload,
    })
  },

  getAuthSecuritySettings(): Promise<AuthSecuritySettingsView> {
    return apiRequest<AuthSecuritySettingsView>('/admin/settings/auth-security')
  },

  updateAuthSecuritySettings(
    payload: UpdateAuthSecurityPayload,
  ): Promise<AuthSecuritySettingsView> {
    return apiRequest<AuthSecuritySettingsView>('/admin/settings/auth-security', {
      method: 'PATCH',
      body: payload,
    })
  },

  getSmtpSettings(): Promise<SmtpSettingsView> {
    return apiRequest<SmtpSettingsView>('/admin/settings/smtp')
  },

  updateSmtpSettings(payload: UpdateSmtpSettingsPayload): Promise<SmtpSettingsView> {
    return apiRequest<SmtpSettingsView>('/admin/settings/smtp', {
      method: 'PATCH',
      body: payload,
    })
  },

  testSmtpSettings(toEmail: string): Promise<SmtpTestResult> {
    return apiRequest<SmtpTestResult>('/admin/settings/smtp/test', {
      method: 'POST',
      body: { toEmail },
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
