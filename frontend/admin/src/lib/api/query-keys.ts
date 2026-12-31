export const queryKeys = {
  me: {
    profile: ['admin', 'me', 'profile'] as const,
    sessions: ['admin', 'me', 'sessions'] as const,
  },
  overview: {
    all: ['admin', 'overview'] as const,
    byRange: (range: string) => ['admin', 'overview', range] as const,
  },
  users: {
    all: ['admin', 'users'] as const,
    list: (params: { q: string; status: string; offset: number }) =>
      ['admin', 'users', params] as const,
  },
  admins: {
    all: ['admin', 'admins'] as const,
    list: (params: { q: string }) => ['admin', 'admins', params] as const,
  },
  credits: {
    all: ['admin', 'credits'] as const,
    accounts: (params: { q: string; status: string; offset: number }) =>
      ['admin', 'credits', 'accounts', params] as const,
    ledger: (userId: string) => ['admin', 'credits', 'ledger', userId] as const,
  },
  templates: {
    all: ['admin', 'templates'] as const,
  },
  runs: {
    all: ['admin', 'runs'] as const,
    list: (params: { status: string; minSteps: string; offset: number }) =>
      ['admin', 'runs', params] as const,
    trace: (runId: string) => ['admin', 'runs', 'trace', runId] as const,
  },
  toolCalls: {
    all: ['admin', 'tool-calls'] as const,
    list: (params: { status: string; decision: string; tool: string; offset: number }) =>
      ['admin', 'tool-calls', params] as const,
  },
  approvals: {
    all: ['admin', 'approvals'] as const,
    list: (params: { status: string; offset: number }) =>
      ['admin', 'approvals', params] as const,
  },
  webhooks: {
    all: ['admin', 'webhooks'] as const,
    list: (params: { q: string; offset: number }) => ['admin', 'webhooks', params] as const,
  },
  catalog: {
    providers: ['admin', 'providers'] as const,
    models: ['admin', 'models'] as const,
    modelsByType: (modelType: string) => ['admin', 'models', modelType] as const,
    prices: ['admin', 'prices'] as const,
  },
  settings: {
    all: ['admin', 'settings'] as const,
    authSecurity: ['admin', 'settings', 'auth-security'] as const,
    smtp: ['admin', 'settings', 'smtp'] as const,
  },
  riskPolicy: {
    active: ['admin', 'risk-policy'] as const,
    history: ['admin', 'risk-policy', 'history'] as const,
  },
  auditLogs: {
    all: ['admin', 'audit-logs'] as const,
    list: (params: {
      category: string
      severity: string
      outcome: string
      timeFilter: string
      keyword: string
      offset: number
    }) => ['admin', 'audit-logs', params] as const,
  },
} as const
