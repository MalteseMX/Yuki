import { apiRequest } from '@/lib/api/client'
import type {
  AuditEventView,
  AuditLogSearchParams,
  CreatePricePayload,
  CreateProviderPayload,
  ModelPriceView,
  PlatformOverviewMetrics,
  ProviderView,
  RiskPolicySpec,
  RiskPolicyView,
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

  listProviders(): Promise<{ items: ProviderView[] }> {
    return apiRequest<{ items: ProviderView[] }>('/admin/providers')
  },

  createProvider(payload: CreateProviderPayload): Promise<ProviderView> {
    return apiRequest<ProviderView>('/admin/providers', {
      method: 'POST',
      body: payload,
    })
  },

  toggleProviderEnabled(providerId: string, enabled: boolean): Promise<ProviderView> {
    return apiRequest<ProviderView>(`/admin/providers/${encodeURIComponent(providerId)}/enabled`, {
      method: 'PATCH',
      body: { enabled },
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
