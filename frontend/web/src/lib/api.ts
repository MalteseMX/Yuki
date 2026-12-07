import type {
  ApiEnvelope,
  ContextStatus,
  Conversation,
  CreditAccountView,
  Folder,
  Message,
  PostMessageResult,
  ReasoningEffort,
  TokenPair,
  UserProfile,
  WorkspaceFileView,
  WorkspaceSearchHit,
  WorkspaceTreeNode,
} from './types';

export class ApiClientError extends Error {
  readonly code: string;
  readonly status: number;

  constructor(code: string, message: string, status: number) {
    super(message);
    this.code = code;
    this.status = status;
  }
}

const ACCESS_KEY = 'yuki.access_token';
const REFRESH_KEY = 'yuki.refresh_token';

export function getAccessToken(): string | null {
  return localStorage.getItem(ACCESS_KEY);
}

export function getRefreshToken(): string | null {
  return localStorage.getItem(REFRESH_KEY);
}

export function setTokens(pair: TokenPair): void {
  localStorage.setItem(ACCESS_KEY, pair.accessToken);
  localStorage.setItem(REFRESH_KEY, pair.refreshToken);
}

export function clearTokens(): void {
  localStorage.removeItem(ACCESS_KEY);
  localStorage.removeItem(REFRESH_KEY);
}

let refreshInFlight: Promise<string | null> | null = null;

async function tryRefreshAccessToken(): Promise<string | null> {
  if (refreshInFlight) {
    return refreshInFlight;
  }
  const refreshToken = getRefreshToken();
  if (!refreshToken) {
    return null;
  }
  refreshInFlight = (async () => {
    try {
      const res = await fetch('/api/v1/auth/refresh', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ refreshToken }),
      });
      if (!res.ok) {
        clearTokens();
        return null;
      }
      const env = (await res.json()) as ApiEnvelope<TokenPair>;
      if (env.data?.accessToken) {
        setTokens(env.data);
        return env.data.accessToken;
      }
      clearTokens();
      return null;
    } catch {
      return null;
    } finally {
      refreshInFlight = null;
    }
  })();
  return refreshInFlight;
}

async function request<T>(
  path: string,
  options: RequestInit = {},
  retryOnUnauthorized = true,
): Promise<T> {
  const headers = new Headers(options.headers);
  const token = getAccessToken();
  if (token && !headers.has('Authorization')) {
    headers.set('Authorization', `Bearer ${token}`);
  }
  if (options.body && !(options.body instanceof FormData) && !headers.has('Content-Type')) {
    headers.set('Content-Type', 'application/json');
  }

  const res = await fetch(path, { ...options, headers });

  if (res.status === 401 && retryOnUnauthorized) {
    const renewed = await tryRefreshAccessToken();
    if (renewed) {
      headers.set('Authorization', `Bearer ${renewed}`);
      return request<T>(path, { ...options, headers }, false);
    }
  }

  let env: ApiEnvelope<T> | null = null;
  try {
    env = (await res.json()) as ApiEnvelope<T>;
  } catch {
    if (!res.ok) {
      throw new ApiClientError('HTTP_ERROR', `Request failed (${res.status})`, res.status);
    }
    return undefined as T;
  }

  if (!res.ok || env?.error) {
    throw new ApiClientError(
      env?.error?.code ?? 'HTTP_ERROR',
      env?.error?.message ?? `Request failed (${res.status})`,
      res.status,
    );
  }
  return env.data as T;
}

export const api = {
  // Auth & Account
  register: (email: string, password: string, displayName: string) =>
    request<TokenPair>(
      '/api/v1/auth/register',
      {
        method: 'POST',
        body: JSON.stringify({
          email,
          password,
          displayName,
          timezone: Intl.DateTimeFormat().resolvedOptions().timeZone || 'Asia/Shanghai',
        }),
      },
      false,
    ),
  login: (email: string, password: string) =>
    request<TokenPair>(
      '/api/v1/auth/login',
      { method: 'POST', body: JSON.stringify({ email, password }) },
      false,
    ),
  logout: () => request<{ revoked: boolean }>('/api/v1/auth/logout', { method: 'POST' }),
  me: () => request<UserProfile>('/api/v1/me'),
  creditAccount: () => request<CreditAccountView>('/api/v1/credits/account'),

  // Folders
  listFolders: () => request<Folder[]>('/api/v1/folders'),
  createFolder: (name: string, icon = '', sortOrder = 0) =>
    request<Folder>('/api/v1/folders', {
      method: 'POST',
      body: JSON.stringify({ name, icon, sortOrder }),
    }),
  updateFolder: (folderId: string, patch: { name?: string; icon?: string; sortOrder?: number }) =>
    request<Folder>(`/api/v1/folders/${folderId}`, {
      method: 'PATCH',
      body: JSON.stringify(patch),
    }),
  deleteFolder: (folderId: string) =>
    request<{ deleted: boolean }>(`/api/v1/folders/${folderId}`, { method: 'DELETE' }),

  // Conversations & Messages
  listConversations: (params?: { folderId?: string; q?: string; archived?: boolean; limit?: number }) => {
    const sp = new URLSearchParams();
    if (params?.folderId) sp.set('folder_id', params.folderId);
    if (params?.q) sp.set('q', params.q);
    if (params?.archived !== undefined) sp.set('archived', String(params.archived));
    if (params?.limit) sp.set('limit', String(params.limit));
    const qs = sp.toString();
    return request<Conversation[]>(`/api/v1/conversations${qs ? `?${qs}` : ''}`);
  },
  createConversation: (body?: {
    folderId?: string | null;
    title?: string;
    modelName?: string;
    reasoningEffort?: ReasoningEffort;
  }) =>
    request<Conversation>('/api/v1/conversations', {
      method: 'POST',
      body: JSON.stringify(body ?? {}),
    }),
  getConversation: (id: string) => request<Conversation>(`/api/v1/conversations/${id}`),
  updateConversation: (
    id: string,
    patch: {
      folderId?: string | null;
      clearFolder?: boolean;
      title?: string;
      modelName?: string;
      reasoningEffort?: ReasoningEffort;
      pinned?: boolean;
      archived?: boolean;
    },
  ) =>
    request<Conversation>(`/api/v1/conversations/${id}`, {
      method: 'PATCH',
      body: JSON.stringify(patch),
    }),
  deleteConversation: (id: string) =>
    request<{ deleted: boolean }>(`/api/v1/conversations/${id}`, { method: 'DELETE' }),
  listMessages: (conversationId: string, limit = 100) =>
    request<Message[]>(`/api/v1/conversations/${conversationId}/messages?limit=${limit}`),
  getContextStatus: (conversationId: string) =>
    request<ContextStatus>(`/api/v1/conversations/${conversationId}/context/status`),
  triggerCompact: (conversationId: string) =>
    request<{ accepted: boolean }>(`/api/v1/conversations/${conversationId}/context/compact`, {
      method: 'POST',
    }),
  postMessage: (
    conversationId: string,
    body: {
      content: string;
      mediaAssetIds?: string[];
      modelName?: string;
      reasoningEffort?: ReasoningEffort;
    },
  ) =>
    request<PostMessageResult>(`/api/v1/conversations/${conversationId}/messages`, {
      method: 'POST',
      body: JSON.stringify(body),
    }),
  cancelRun: (conversationId: string, runId: string) =>
    request<{ cancelled: boolean }>(`/api/v1/conversations/${conversationId}/runs/${runId}/cancel`, {
      method: 'POST',
    }),

  // Workspace File Tree
  workspaceTree: (path = '', depth = 2) => {
    const sp = new URLSearchParams({ path, depth: String(depth) });
    return request<WorkspaceTreeNode[]>(`/api/v1/workspace/tree?${sp.toString()}`);
  },
  workspaceReadFile: (path: string) =>
    request<WorkspaceFileView>(`/api/v1/workspace/file?path=${encodeURIComponent(path)}`),
  workspaceWriteFile: (path: string, content: string, etag?: string) =>
    request<WorkspaceTreeNode>('/api/v1/workspace/file', {
      method: 'PUT',
      headers: etag ? { 'If-Match': `"${etag}"` } : undefined,
      body: JSON.stringify({ path, content }),
    }),
  workspaceMkdir: (path: string) =>
    request<WorkspaceTreeNode>('/api/v1/workspace/mkdir', {
      method: 'POST',
      body: JSON.stringify({ path }),
    }),
  workspaceMove: (fromPath: string, toPath: string) =>
    request<WorkspaceTreeNode>('/api/v1/workspace/move', {
      method: 'POST',
      body: JSON.stringify({ fromPath, toPath }),
    }),
  workspaceDelete: (path: string, recursive = false) =>
    request<{ path: string; deleted_count: number }>(
      `/api/v1/workspace/node?path=${encodeURIComponent(path)}&recursive=${recursive}`,
      { method: 'DELETE' },
    ),
  workspaceSearch: (q: string, limit = 30) =>
    request<WorkspaceSearchHit[]>(
      `/api/v1/workspace/search?q=${encodeURIComponent(q)}&limit=${limit}`,
    ),
  workspaceUpload: (path: string, file: File) => {
    const form = new FormData();
    form.append('path', path);
    form.append('file', file);
    return request<WorkspaceTreeNode>('/api/v1/workspace/upload', {
      method: 'POST',
      body: form,
    });
  },
  workspaceDownloadUrl: (path: string) =>
    `/api/v1/workspace/download?path=${encodeURIComponent(path)}`,
};
