import { translate as t } from '../i18n/index.ts';
import type { AuthTokens, User } from '../types/api.ts';
import { translateClientError, type BackendErrorBody } from './error-map.ts';

export const DEFAULT_API_BASE_URL = 'https://yuki-api.maltese.app';

export class ApiError extends Error {
  status: number;
  code?: string;
  constructor(status: number, message: string, code?: string) {
    super(message);
    this.name = 'ApiError';
    this.status = status;
    this.code = code;
  }
}

export function normalizeApiBaseUrl(
  raw: string,
): { ok: true; url: string } | { ok: false; error: string } {
  const trimmed = raw.trim();
  if (!trimmed) {
    return { ok: false, error: t('error.serverRequired') };
  }
  if (!/^https?:\/\//i.test(trimmed)) {
    return { ok: false, error: t('error.serverScheme') };
  }
  try {
    const parsed = new URL(trimmed);
    if (!parsed.hostname) {
      return { ok: false, error: t('error.serverInvalid') };
    }
    const cleanPath = parsed.pathname.replace(/\/+$/, '').replace(/\/api\/v1$/i, '');
    return { ok: true, url: `${parsed.origin}${cleanPath}` };
  } catch {
    return { ok: false, error: t('error.serverInvalid') };
  }
}

export async function testApiConnection(
  rawUrl: string,
  fetchImpl: typeof fetch = (input, init) => globalThis.fetch(input, init),
): Promise<{ ok: true; latencyMs: number; url: string } | { ok: false; error: string }> {
  const normalized = normalizeApiBaseUrl(rawUrl);
  if (!normalized.ok) {
    return normalized;
  }
  const target = `${normalized.url}/healthz`;
  const startedAt = Date.now();
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), 8_000);
  try {
    const res = await fetchImpl(target, { method: 'GET', signal: controller.signal });
    const latencyMs = Math.max(1, Date.now() - startedAt);
    if (!res.ok) {
      return { ok: false, error: translateClientError(res.status, null) };
    }
    return { ok: true, latencyMs, url: normalized.url };
  } catch (err) {
    if (err instanceof Error && err.name === 'AbortError') {
      return { ok: false, error: t('error.timeout') };
    }
    return { ok: false, error: t('error.offline') };
  } finally {
    clearTimeout(timer);
  }
}

export interface StoredAuthSession {
  accessToken: string | null;
  refreshToken: string | null;
  localDbKey: string | null;
  user: User | null;
}

export interface AuthStorageAdapter {
  loadSession(): Promise<StoredAuthSession>;
  saveSession(tokens: AuthTokens): Promise<void>;
  saveCachedUser(user: User): Promise<void>;
  saveLocalDbKey?(hexKey: string): Promise<void>;
  getRefreshToken(): Promise<string | null>;
  clearSession(): Promise<void>;
  getOrCreateDeviceId(): Promise<string>;
}

export interface DeviceInfoProvider {
  getDeviceName(): string;
  getPlatform(): 'web' | 'ios' | 'android';
}

export interface RequestOptions {
  method?: 'GET' | 'POST' | 'PATCH' | 'PUT' | 'DELETE';
  body?: unknown;
  query?: Record<string, string | number | boolean | undefined | null>;
  auth?: boolean;
  timeoutMs?: number;
  signal?: AbortSignal;
}

type RefreshOutcome =
  | { ok: true; tokens: AuthTokens }
  | { ok: false; fatal: boolean };

const DEFAULT_TIMEOUT_MS = 15_000;

export interface YukiHttpClientOptions {
  getApiBaseUrl: () => string;
  storage: AuthStorageAdapter;
  fetchImpl?: typeof fetch;
}

export class YukiHttpClient {
  private readonly getApiBaseUrlFn: () => string;
  private readonly storage: AuthStorageAdapter;
  private readonly fetchImpl: typeof fetch;

  private accessTokenMem: string | null = null;
  private refreshTokenMem: string | null = null;
  private refreshInflight: Promise<RefreshOutcome> | null = null;
  private onSessionExpired: (() => void) | null = null;

  constructor(options: YukiHttpClientOptions) {
    this.getApiBaseUrlFn = options.getApiBaseUrl;
    this.storage = options.storage;
    this.fetchImpl = options.fetchImpl ?? ((input, init) => globalThis.fetch(input, init));
  }

  getApiBaseUrl(): string {
    return this.getApiBaseUrlFn().replace(/\/+$/, '');
  }

  getWsBaseUrl(): string {
    const base = this.getApiBaseUrl();
    if (base.startsWith('https://')) return `wss://${base.slice(8)}`;
    if (base.startsWith('http://')) return `ws://${base.slice(7)}`;
    if (typeof window !== 'undefined' && window.location) {
      const proto = window.location.protocol === 'https:' ? 'wss:' : 'ws:';
      return `${proto}//${window.location.host}${base}`;
    }
    return base;
  }

  registerSessionExpiredHandler(cb: (() => void) | null): void {
    this.onSessionExpired = cb;
  }

  async hydrateSession(): Promise<StoredAuthSession> {
    const stored = await this.storage.loadSession();
    this.accessTokenMem = stored.accessToken;
    this.refreshTokenMem = stored.refreshToken;
    return stored;
  }

  async saveSession(tokens: AuthTokens): Promise<void> {
    this.accessTokenMem = tokens.accessToken;
    this.refreshTokenMem = tokens.refreshToken;
    await this.storage.saveSession(tokens);
  }

  async saveCachedUser(user: User): Promise<void> {
    await this.storage.saveCachedUser(user);
  }

  async saveLocalDbKey(hexKey: string): Promise<void> {
    await this.storage.saveLocalDbKey?.(hexKey);
  }

  async clearSession(): Promise<void> {
    this.accessTokenMem = null;
    this.refreshTokenMem = null;
    await this.storage.clearSession();
  }

  async getOrCreateDeviceId(): Promise<string> {
    return this.storage.getOrCreateDeviceId();
  }

  buildUrl(path: string, query?: RequestOptions['query']): string {
    const normalized = path.startsWith('/') ? path : `/${path}`;
    const prefix = this.getApiBaseUrl();
    const base = `${prefix}/api/v1${normalized}`;
    if (!query) return base;
    const params = new URLSearchParams();
    for (const [k, v] of Object.entries(query)) {
      if (v === undefined || v === null || v === '') continue;
      params.set(k, String(v));
    }
    const qs = params.toString();
    return qs ? `${base}?${qs}` : base;
  }

  rawFetch(input: RequestInfo | URL, init?: RequestInit): Promise<Response> {
    return this.fetchImpl(input, init);
  }

  private async fetchWithTimeout(
    url: string,
    init: RequestInit,
    timeoutMs: number,
    externalSignal?: AbortSignal,
  ): Promise<Response> {
    const controller = new AbortController();
    const onExternalAbort = () => controller.abort();
    if (externalSignal) {
      if (externalSignal.aborted) {
        controller.abort();
      } else {
        externalSignal.addEventListener('abort', onExternalAbort, { once: true });
      }
    }
    const timer = setTimeout(() => controller.abort(), timeoutMs);
    try {
      return await this.fetchImpl(url, { ...init, signal: controller.signal });
    } finally {
      clearTimeout(timer);
      externalSignal?.removeEventListener('abort', onExternalAbort);
    }
  }

  private async rotateRefreshToken(): Promise<RefreshOutcome> {
    const token = this.refreshTokenMem ?? (await this.storage.getRefreshToken());
    if (!token) return { ok: false, fatal: true };

    if (!this.refreshInflight) {
      const url = this.buildUrl('/auth/refresh');
      this.refreshInflight = this.fetchWithTimeout(
        url,
        {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({ refreshToken: token }),
        },
        DEFAULT_TIMEOUT_MS,
      )
        .then(async (res): Promise<RefreshOutcome> => {
          if (res.status === 401 || res.status === 403) {
            return { ok: false, fatal: true };
          }
          if (!res.ok) {
            return { ok: false, fatal: false };
          }
          const rotated = (await res.json()) as AuthTokens;
          if (!rotated.accessToken) {
            return { ok: false, fatal: false };
          }
          await this.saveSession(rotated);
          return { ok: true, tokens: rotated };
        })
        .catch((): RefreshOutcome => ({ ok: false, fatal: false }))
        .finally(() => {
          this.refreshInflight = null;
        });
    }

    return this.refreshInflight;
  }

  async request<T>(path: string, options: RequestOptions = {}): Promise<T> {
    const {
      method = 'GET',
      body,
      query,
      auth = true,
      timeoutMs = DEFAULT_TIMEOUT_MS,
      signal,
    } = options;
    const url = this.buildUrl(path, query);

    const perform = async (token: string | null) => {
      const headers: Record<string, string> = {};
      if (auth && token) {
        headers.Authorization = `Bearer ${token}`;
      }
      if (body !== undefined) {
        headers['Content-Type'] = 'application/json';
      }
      return this.fetchWithTimeout(
        url,
        {
          method,
          headers,
          body: body !== undefined ? JSON.stringify(body) : undefined,
        },
        timeoutMs,
        signal,
      );
    };

    let token = auth ? this.accessTokenMem : null;
    if (auth && !token) {
      const refreshAvailable = this.refreshTokenMem ?? (await this.storage.getRefreshToken());
      if (refreshAvailable) {
        const outcome = await this.rotateRefreshToken();
        if (outcome.ok) {
          token = outcome.tokens.accessToken;
        } else if (outcome.fatal) {
          await this.clearSession();
          this.onSessionExpired?.();
          throw new ApiError(401, translateClientError(401, null));
        } else {
          throw new ApiError(0, t('error.offline'));
        }
      }
    }

    let res: Response;
    try {
      res = await perform(token);
    } catch (err) {
      if (signal?.aborted) throw err;
      if (err instanceof Error && err.name === 'AbortError') {
        throw new ApiError(0, t('error.timeout'));
      }
      throw new ApiError(0, t('error.offline'));
    }

    let refreshTransientFailure = false;
    if (auth && res.status === 401) {
      const outcome = await this.rotateRefreshToken();
      if (outcome.ok) {
        token = outcome.tokens.accessToken;
        try {
          res = await perform(token);
        } catch (err) {
          if (signal?.aborted) throw err;
          if (err instanceof Error && err.name === 'AbortError') {
            throw new ApiError(0, t('error.timeout'));
          }
          throw new ApiError(0, t('error.offline'));
        }
      } else if (!outcome.fatal) {
        refreshTransientFailure = true;
      }
    }

    if (refreshTransientFailure) {
      throw new ApiError(0, t('error.offline'));
    }

    if (res.status === 204) {
      return undefined as T;
    }

    const parsed = (await res.json().catch(() => null)) as BackendErrorBody | T | null;

    if (!res.ok) {
      if (auth && res.status === 401) {
        await this.clearSession();
        this.onSessionExpired?.();
      }
      const errBody = parsed as BackendErrorBody | null;
      throw new ApiError(res.status, translateClientError(res.status, errBody), errBody?.code);
    }

    return parsed as T;
  }
}
