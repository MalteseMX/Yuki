import AsyncStorage from '@react-native-async-storage/async-storage';
import * as SecureStore from 'expo-secure-store';
import { Platform } from 'react-native';
import { translateClientError, type BackendErrorBody } from '@/lib/api/error-map';
import type { AuthTokens, User } from '@/lib/types/api';
import { translate as t } from '@/lib/i18n';

const KEY_ACCESS = 'yuki_client_access_token';
const KEY_REFRESH = 'yuki_client_refresh_token';
const KEY_LOCAL_DB_KEY = 'yuki_client_local_db_key';
const KEY_USER = 'yuki_client_user_profile';
const KEY_DEVICE = 'yuki_client_device_id';

const HEX_64_RE = /^[0-9a-fA-F]{64}$/;

export const DEFAULT_API_BASE_URL = 'https://yuki.maltese.app';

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

export function getApiBaseUrl(): string {
  return DEFAULT_API_BASE_URL;
}

export function getWsBaseUrl(): string {
  const http = getApiBaseUrl();
  if (http.startsWith('https://')) {
    return `wss://${http.slice(8)}`;
  }
  if (http.startsWith('http://')) {
    return `ws://${http.slice(7)}`;
  }
  return http;
}

async function secureGet(key: string): Promise<string | null> {
  if (Platform.OS === 'web') {
    return AsyncStorage.getItem(key);
  }
  return SecureStore.getItemAsync(key);
}

async function secureSet(key: string, value: string): Promise<void> {
  if (Platform.OS === 'web') {
    await AsyncStorage.setItem(key, value);
    return;
  }
  await SecureStore.setItemAsync(key, value);
}

async function secureDelete(key: string): Promise<void> {
  if (Platform.OS === 'web') {
    await AsyncStorage.removeItem(key);
    return;
  }
  await SecureStore.deleteItemAsync(key);
}

type RefreshOutcome =
  | { ok: true; tokens: AuthTokens }
  | { ok: false; fatal: boolean };

let accessTokenMem: string | null = null;
let refreshTokenMem: string | null = null;
let localDbKeyMem: string | null = null;
let refreshInflight: Promise<RefreshOutcome> | null = null;
let onSessionExpired: (() => void) | null = null;

export function registerSessionExpiredHandler(cb: (() => void) | null): void {
  onSessionExpired = cb;
}

export async function getLocalDbKey(): Promise<string | null> {
  if (localDbKeyMem && HEX_64_RE.test(localDbKeyMem)) {
    return localDbKeyMem;
  }
  const stored = await secureGet(KEY_LOCAL_DB_KEY);
  if (stored && HEX_64_RE.test(stored)) {
    localDbKeyMem = stored;
    return stored;
  }
  return null;
}

export async function saveLocalDbKey(hexKey: string): Promise<void> {
  const trimmed = hexKey.trim();
  if (!HEX_64_RE.test(trimmed)) return;
  localDbKeyMem = trimmed;
  await secureSet(KEY_LOCAL_DB_KEY, trimmed);
}

export async function getOrCreateDeviceId(): Promise<string> {
  const existing = await AsyncStorage.getItem(KEY_DEVICE);
  if (existing) return existing;
  const generated = `${Platform.OS}-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 10)}`;
  await AsyncStorage.setItem(KEY_DEVICE, generated);
  return generated;
}

export async function saveAuthSession(tokens: AuthTokens): Promise<void> {
  accessTokenMem = tokens.accessToken;
  refreshTokenMem = tokens.refreshToken;
  const tasks: Promise<void>[] = [
    secureSet(KEY_ACCESS, tokens.accessToken),
    secureSet(KEY_REFRESH, tokens.refreshToken),
    AsyncStorage.setItem(KEY_USER, JSON.stringify(tokens.user)),
  ];
  if (tokens.localDbKey && HEX_64_RE.test(tokens.localDbKey.trim())) {
    const cleanKey = tokens.localDbKey.trim();
    localDbKeyMem = cleanKey;
    tasks.push(secureSet(KEY_LOCAL_DB_KEY, cleanKey));
  }
  await Promise.all(tasks);
}

export async function saveCachedUser(user: User): Promise<void> {
  await AsyncStorage.setItem(KEY_USER, JSON.stringify(user));
}

export async function loadStoredSession(): Promise<{
  accessToken: string | null;
  refreshToken: string | null;
  localDbKey: string | null;
  user: User | null;
}> {
  const [access, refresh, localKeyRaw, userRaw] = await Promise.all([
    secureGet(KEY_ACCESS),
    secureGet(KEY_REFRESH),
    secureGet(KEY_LOCAL_DB_KEY),
    AsyncStorage.getItem(KEY_USER),
  ]);
  accessTokenMem = access;
  refreshTokenMem = refresh;
  const validLocalKey = localKeyRaw && HEX_64_RE.test(localKeyRaw.trim()) ? localKeyRaw.trim() : null;
  localDbKeyMem = validLocalKey;
  let user: User | null = null;
  if (userRaw) {
    try {
      user = JSON.parse(userRaw) as User;
    } catch {
      user = null;
    }
  }
  return { accessToken: access, refreshToken: refresh, localDbKey: validLocalKey, user };
}

export async function clearAuthSession(): Promise<void> {
  accessTokenMem = null;
  refreshTokenMem = null;
  localDbKeyMem = null;
  await Promise.all([
    secureDelete(KEY_ACCESS),
    secureDelete(KEY_REFRESH),
    secureDelete(KEY_LOCAL_DB_KEY),
    AsyncStorage.removeItem(KEY_USER),
  ]);
}

const DEFAULT_REQUEST_TIMEOUT_MS = 15_000;

async function fetchWithTimeout(
  url: string,
  init: RequestInit,
  timeoutMs: number,
): Promise<Response> {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs);
  try {
    return await fetch(url, { ...init, signal: controller.signal });
  } finally {
    clearTimeout(timer);
  }
}

async function rotateRefreshToken(): Promise<RefreshOutcome> {
  const token = refreshTokenMem ?? (await secureGet(KEY_REFRESH));
  if (!token) return { ok: false, fatal: true };

  if (!refreshInflight) {
    refreshInflight = fetchWithTimeout(
      `${getApiBaseUrl()}/api/v1/auth/refresh`,
      {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ refreshToken: token }),
      },
      DEFAULT_REQUEST_TIMEOUT_MS,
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
        await saveAuthSession(rotated);
        return { ok: true, tokens: rotated };
      })
      .catch((): RefreshOutcome => ({ ok: false, fatal: false }))
      .finally(() => {
        refreshInflight = null;
      });
  }

  return refreshInflight;
}

interface RequestOptions {
  method?: 'GET' | 'POST' | 'PATCH' | 'PUT' | 'DELETE';
  body?: unknown;
  query?: Record<string, string | number | boolean | undefined | null>;
  auth?: boolean;
  timeoutMs?: number;
}

function buildUrl(path: string, query?: RequestOptions['query']): string {
  const normalized = path.startsWith('/') ? path : `/${path}`;
  const base = `${getApiBaseUrl()}/api/v1${normalized}`;
  if (!query) return base;
  const params = new URLSearchParams();
  for (const [k, v] of Object.entries(query)) {
    if (v === undefined || v === null || v === '') continue;
    params.set(k, String(v));
  }
  const qs = params.toString();
  return qs ? `${base}?${qs}` : base;
}

export async function apiRequest<T>(path: string, options: RequestOptions = {}): Promise<T> {
  const {
    method = 'GET',
    body,
    query,
    auth = true,
    timeoutMs = DEFAULT_REQUEST_TIMEOUT_MS,
  } = options;
  const url = buildUrl(path, query);

  const perform = async (token: string | null) => {
    const headers: Record<string, string> = {};
    if (auth && token) {
      headers.Authorization = `Bearer ${token}`;
    }
    if (body !== undefined) {
      headers['Content-Type'] = 'application/json';
    }
    return fetchWithTimeout(
      url,
      {
        method,
        headers,
        body: body !== undefined ? JSON.stringify(body) : undefined,
      },
      timeoutMs,
    );
  };

  let token = auth ? (accessTokenMem ?? (await secureGet(KEY_ACCESS))) : null;
  let res: Response;
  try {
    res = await perform(token);
  } catch (err) {
    if (err instanceof Error && err.name === 'AbortError') {
      throw new ApiError(0, t('error.timeout'));
    }
    throw new ApiError(0, t('error.offline'));
  }

  let refreshTransientFailure = false;
  if (auth && res.status === 401) {
    const outcome = await rotateRefreshToken();
    if (outcome.ok) {
      token = outcome.tokens.accessToken;
      try {
        res = await perform(token);
      } catch (err) {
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
      await clearAuthSession();
      onSessionExpired?.();
    }
    const errBody = parsed as BackendErrorBody | null;
    throw new ApiError(
      res.status,
      translateClientError(res.status, errBody),
      errBody?.code,
    );
  }

  return parsed as T;
}
